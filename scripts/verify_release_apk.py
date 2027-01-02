#!/usr/bin/env python3
"""Automated release APK quality gate for OmniFormat.

Validates:
1. All three 64-bit release APK artifacts exist (arm64-v8a, x86_64, universal),
   supporting both *-release.apk and *-release-unsigned.apk, with no 32-bit APKs.
2. ABI layouts and required native libraries (libffmpegkit.so, libavcodec.so) are intact.
3. Every .so entry in every APK is uncompressed (STORED), 16 KB Zip-aligned based on
   the local file header data offset, and has all ELF64 PT_LOAD segments with
   p_align >= 16384.
4. ART Baseline Profile (assets/dexopt/baseline.prof) is present and non-empty.
5. Merged release AndroidManifest.xml declares only allowlisted permissions,
   strips datatransport components (TransportBackendDiscovery, TransportRuntime,
   JobInfoSchedulerService, AlarmManagerSchedulerBroadcastReceiver), keeps
   android:allowBackup="false", targets SDK >= 36, enables Predictive Back, and
   declares mediaProcessing foregroundServiceType.
6. With --require-release-cert, verifies a valid signing block exists and the
   signing certificate subject does not contain CN=Android Debug via apksigner
   or keytool.
"""

import argparse
import glob
import os
import re
import struct
import subprocess
import sys
import xml.etree.ElementTree as ET
import zipfile

PAGE_SIZE_16K = 16384
ZIP_LOCAL_HEADER_SIG = 0x04034B50
ZIP_LOCAL_HEADER_FIXED_SIZE = 30
ZIP_EOCD_SIG = b"PK\x05\x06"
APK_SIG_BLOCK_MAGIC = b"APK Sig Block 42"

ELF_MAGIC = b"\x7fELF"
ELFCLASS64 = 2
ELFDATA2LSB = 1
ELFDATA2MSB = 2
PT_LOAD = 1
ELF64_EHDR_SIZE = 64
ELF64_PHDR_MIN_SIZE = 56

EXPECTED_ABIS = {"arm64-v8a", "x86_64"}
FORBIDDEN_ABIS = {"armeabi-v7a", "x86"}
EXPECTED_ROLES = EXPECTED_ABIS | {"universal"}
REQUIRED_SO = {"libffmpegkit.so", "libavcodec.so"}
BASELINE_PROFILE_PATH = "assets/dexopt/baseline.prof"

ANDROID_NS = "{http://schemas.android.com/apk/res/android}"
ALLOWED_PERMISSIONS = {
    "android.permission.FOREGROUND_SERVICE",
    "android.permission.FOREGROUND_SERVICE_MEDIA_PROCESSING",
    "android.permission.FOREGROUND_SERVICE_DATA_SYNC",
    "android.permission.POST_NOTIFICATIONS",
    "android.permission.WRITE_EXTERNAL_STORAGE",
    "android.permission.ACCESS_NETWORK_STATE",
    "android.permission.WAKE_LOCK",
    "android.permission.RECEIVE_BOOT_COMPLETED",
    "android.permission.INTERNET",
    "android.permission.REQUEST_INSTALL_PACKAGES",
    "com.omniformat.app.DYNAMIC_RECEIVER_NOT_EXPORTED_PERMISSION",
}
FORBIDDEN_MANIFEST_SYMBOLS = (
    "TransportBackendDiscovery",
    "TransportRuntime",
    "JobInfoSchedulerService",
    "AlarmManagerSchedulerBroadcastReceiver",
)

LIB_ENTRY_RE = re.compile(r"^lib/([^/]+)/([^/]+\.so)$")
RELEASE_APK_RE = re.compile(r"-release(?:-unsigned)?\.apk$")
X86_32_NAME_RE = re.compile(r"(?:^|-)x86(?!_64)(?:-|$)")


def _version_sort_key(path):
    parts = re.findall(r"\d+", os.path.basename(path))
    return tuple(int(p) for p in parts) if parts else (0,)


def _find_in_path(names):
    path_env = os.environ.get("PATH", "")
    for directory in path_env.split(os.pathsep):
        if not directory:
            continue
        for name in names:
            candidate = os.path.join(directory, name)
            if os.path.isfile(candidate):
                return candidate
    return None


def find_apksigner():
    exe_names = ("apksigner.bat", "apksigner") if os.name == "nt" else ("apksigner",)
    for env_var in ("ANDROID_HOME", "ANDROID_SDK_ROOT"):
        sdk_root = os.environ.get(env_var)
        if not sdk_root:
            continue
        build_tools_dirs = sorted(
            glob.glob(os.path.join(sdk_root, "build-tools", "*")),
            key=_version_sort_key,
            reverse=True,
        )
        for bt_dir in build_tools_dirs:
            if not os.path.isdir(bt_dir):
                continue
            for name in exe_names:
                candidate = os.path.join(bt_dir, name)
                if os.path.isfile(candidate):
                    return candidate
    return _find_in_path(exe_names)


def find_keytool():
    exe_names = ("keytool.exe", "keytool") if os.name == "nt" else ("keytool",)
    java_home = os.environ.get("JAVA_HOME")
    if java_home:
        for name in exe_names:
            candidate = os.path.join(java_home, "bin", name)
            if os.path.isfile(candidate):
                return candidate
    return _find_in_path(exe_names)


def has_apk_sig_block_v2(apk_path, file_size):
    """Return True if the APK contains an APK Signing Block (v2/v3) magic marker."""
    max_tail = min(file_size, 65536 + 22)
    with open(apk_path, "rb") as fh:
        fh.seek(file_size - max_tail)
        tail = fh.read(max_tail)
        eocd_pos = tail.rfind(ZIP_EOCD_SIG)
        if eocd_pos < 0 or eocd_pos + 22 > len(tail):
            return False
        cd_offset = struct.unpack_from("<I", tail, eocd_pos + 16)[0]
        if cd_offset < 24 or cd_offset > file_size:
            return False
        fh.seek(cd_offset - 16)
        magic = fh.read(16)
        return magic == APK_SIG_BLOCK_MAGIC


def has_jar_signature_entry(zf):
    for name in zf.namelist():
        upper = name.upper()
        if upper.startswith("META-INF/") and upper.endswith((".RSA", ".DSA", ".EC")):
            return True
    return False


def classify_apk_role(filename):
    if "armeabi-v7a" in filename or X86_32_NAME_RE.search(filename):
        return None, f"Unexpected 32-bit split APK emitted: {filename}"
    if not RELEASE_APK_RE.search(filename):
        return None, f"Unexpected non-release APK artifact name: {filename}"

    if re.search(r"(?:^|-)universal-release(?:-unsigned)?\.apk$", filename):
        return "universal", None

    matched = [abi for abi in sorted(EXPECTED_ABIS) if re.search(rf"(?:^|-){re.escape(abi)}-release(?:-unsigned)?\.apk$", filename)]
    if len(matched) == 1:
        return matched[0], None

    return None, f"Unexpected release APK artifact name: {filename}"


def verify_elf64_pt_load_alignment(apk_name, entry_name, read_slice):
    """Verify an ELF64 shared object has at least one PT_LOAD with all p_align >= 16384."""
    errors = []
    ehdr = read_slice(0, ELF64_EHDR_SIZE)
    if len(ehdr) < ELF64_EHDR_SIZE:
        return [f"{apk_name}: {entry_name} truncated ELF header ({len(ehdr)} bytes)"]

    if ehdr[0:4] != ELF_MAGIC:
        return [f"{apk_name}: {entry_name} is not a valid ELF binary"]

    ei_class = ehdr[4]
    if ei_class != ELFCLASS64:
        return [f"{apk_name}: {entry_name} expected ELF64 (class=2), got class={ei_class}"]

    ei_data = ehdr[5]
    if ei_data == ELFDATA2LSB:
        endian = "<"
    elif ei_data == ELFDATA2MSB:
        endian = ">"
    else:
        return [f"{apk_name}: {entry_name} invalid ELF endianness ({ei_data})"]

    _e_type, _e_machine, _e_version, _e_entry, e_phoff, _e_shoff, _e_flags, _e_ehsize, e_phentsize, e_phnum = (
        struct.unpack_from(endian + "HHIQQQIHHH", ehdr, 16)
    )
    if e_phnum == 0:
        return [f"{apk_name}: {entry_name} contains no ELF program headers"]
    if e_phentsize < ELF64_PHDR_MIN_SIZE:
        return [f"{apk_name}: {entry_name} invalid ELF64 e_phentsize={e_phentsize} (< {ELF64_PHDR_MIN_SIZE})"]

    ph_table_size = e_phnum * e_phentsize
    ph_table = read_slice(e_phoff, ph_table_size)
    if len(ph_table) < ph_table_size:
        return [f"{apk_name}: {entry_name} truncated ELF64 program header table"]

    pt_load_count = 0
    for idx in range(e_phnum):
        offset = idx * e_phentsize
        p_type, _p_flags, _p_offset, _p_vaddr, _p_paddr, _p_filesz, _p_memsz, p_align = struct.unpack_from(
            endian + "IIQQQQQQ", ph_table, offset
        )
        if p_type == PT_LOAD:
            pt_load_count += 1
            if p_align < PAGE_SIZE_16K:
                errors.append(
                    f"{apk_name}: {entry_name} PT_LOAD[{idx}] p_align={p_align} (< {PAGE_SIZE_16K})"
                )

    if pt_load_count == 0:
        errors.append(f"{apk_name}: {entry_name} contains no PT_LOAD segments")
    return errors


def verify_apk_archive(apk_path, role):
    errors = []
    name = os.path.basename(apk_path)
    file_size = os.path.getsize(apk_path)
    abis = {}
    so_count = 0

    with zipfile.ZipFile(apk_path, "r") as zf, open(apk_path, "rb") as raw_fh:
        for info in zf.infolist():
            if info.is_dir():
                continue

            m = LIB_ENTRY_RE.match(info.filename)
            if m:
                abi, so_name = m.group(1), m.group(2)
                abis.setdefault(abi, set()).add(so_name)

            if info.filename.endswith(".so"):
                so_count += 1
                is_stored = info.compress_type == zipfile.ZIP_STORED
                if not is_stored:
                    errors.append(
                        f"{name}: {info.filename} compress_type={info.compress_type} (expected 0/STORED)"
                    )

                if is_stored:
                    if info.header_offset + ZIP_LOCAL_HEADER_FIXED_SIZE > file_size:
                        errors.append(f"{name}: {info.filename} local header offset out of bounds")
                        continue
                    raw_fh.seek(info.header_offset)
                    lhdr = raw_fh.read(ZIP_LOCAL_HEADER_FIXED_SIZE)
                    if len(lhdr) < ZIP_LOCAL_HEADER_FIXED_SIZE:
                        errors.append(f"{name}: {info.filename} truncated zip local file header")
                        continue
                    sig = struct.unpack_from("<I", lhdr, 0)[0]
                    if sig != ZIP_LOCAL_HEADER_SIG:
                        errors.append(f"{name}: {info.filename} invalid local file header signature 0x{sig:08x}")
                        continue
                    fname_len, extra_len = struct.unpack_from("<HH", lhdr, 26)
                    data_offset = info.header_offset + ZIP_LOCAL_HEADER_FIXED_SIZE + fname_len + extra_len
                    if data_offset + info.file_size > file_size:
                        errors.append(f"{name}: {info.filename} payload extends past end of APK")
                        continue
                    if data_offset % PAGE_SIZE_16K != 0:
                        errors.append(
                            f"{name}: {info.filename} zip data_offset={data_offset} is not {PAGE_SIZE_16K}-byte aligned "
                            f"(rem={data_offset % PAGE_SIZE_16K})"
                        )

                    def _read_raw_slice(rel_offset, length, _base=data_offset, _size=info.file_size, _fh=raw_fh):
                        if rel_offset < 0 or rel_offset >= _size:
                            return b""
                        to_read = min(length, _size - rel_offset)
                        _fh.seek(_base + rel_offset)
                        return _fh.read(to_read)

                    errors.extend(verify_elf64_pt_load_alignment(name, info.filename, _read_raw_slice))
                else:
                    blob = zf.read(info)

                    def _read_mem_slice(rel_offset, length, _blob=blob):
                        if rel_offset < 0 or rel_offset >= len(_blob):
                            return b""
                        return _blob[rel_offset : rel_offset + length]

                    errors.extend(verify_elf64_pt_load_alignment(name, info.filename, _read_mem_slice))

        # Check ART Baseline Profile
        try:
            prof_info = zf.getinfo(BASELINE_PROFILE_PATH)
        except KeyError:
            errors.append(f"{name}: missing ART Baseline Profile '{BASELINE_PROFILE_PATH}'")
        else:
            if prof_info.file_size <= 0:
                errors.append(f"{name}: ART Baseline Profile '{BASELINE_PROFILE_PATH}' is empty")

    abi_summary = ", ".join(f"{abi}({len(sos)} .so)" for abi, sos in sorted(abis.items()))
    print(f"{name} [{role}]: {abi_summary}; total .so checked={so_count}")

    bad_abis = sorted(set(abis) & FORBIDDEN_ABIS)
    if bad_abis:
        errors.append(f"{name}: contains forbidden 32-bit ABI libraries: {bad_abis}")

    expected_for_role = EXPECTED_ABIS if role == "universal" else {role}
    if set(abis) != expected_for_role:
        errors.append(f"{name}: expected ABIs {sorted(expected_for_role)}, got {sorted(abis)}")

    for abi in sorted(expected_for_role):
        missing = sorted(REQUIRED_SO - abis.get(abi, set()))
        if missing:
            errors.append(f"{name} ({abi}): missing required native libs: {missing}")

    if so_count == 0:
        errors.append(f"{name}: no .so native libraries found")

    return errors


def verify_merged_manifest(manifest_path):
    if not os.path.isfile(manifest_path):
        return [f"Merged release manifest not found: {manifest_path}"]

    try:
        tree = ET.parse(manifest_path)
    except ET.ParseError as exc:
        return [f"Failed to parse merged release manifest '{manifest_path}': {exc}"]

    root = tree.getroot()
    errors = []

    for tag in ("uses-permission", "uses-permission-sdk-23"):
        for elem in root.findall(tag):
            perm_name = elem.get(ANDROID_NS + "name", "")
            if perm_name not in ALLOWED_PERMISSIONS:
                errors.append(
                    f"Merged release manifest declares non-allowlisted permission '{perm_name}' (<{tag}>)"
                )

    for elem in root.iter():
        for attr_name, attr_val in elem.attrib.items():
            for symbol in FORBIDDEN_MANIFEST_SYMBOLS:
                if symbol in attr_val:
                    errors.append(
                        f"Merged release manifest retains forbidden datatransport reference '{symbol}' "
                        f"in <{elem.tag} {attr_name}=\"{attr_val}\">"
                    )

    app_elems = root.findall("application")
    if len(app_elems) != 1:
        errors.append(
            f"Merged release manifest must contain exactly one <application> element, found {len(app_elems)}"
        )
    else:
        app_elem = app_elems[0]
        allow_backup = app_elem.get(ANDROID_NS + "allowBackup")
        if allow_backup != "false":
            errors.append(
                f"Merged release manifest must set android:allowBackup=\"false\", got {allow_backup!r}"
            )
        on_back = app_elem.get(ANDROID_NS + "enableOnBackInvokedCallback")
        if on_back != "true":
            errors.append(
                f"Merged release manifest must set android:enableOnBackInvokedCallback=\"true\", got {on_back!r}"
            )
        for tag in ("activity", "activity-alias"):
            for act in app_elem.findall(tag):
                act_name = act.get(ANDROID_NS + "name", "<unnamed>")
                if act.get(ANDROID_NS + "enableOnBackInvokedCallback") == "false":
                    errors.append(
                        f"<{tag} {act_name}> disables android:enableOnBackInvokedCallback=\"false\""
                    )
                if act.get(ANDROID_NS + "screenOrientation") is not None:
                    errors.append(
                        f"<{tag} {act_name}> locks android:screenOrientation"
                    )
                if act.get(ANDROID_NS + "resizeableActivity") == "false":
                    errors.append(
                        f"<{tag} {act_name}> sets android:resizeableActivity=\"false\""
                    )
                for forbidden_attr in ("maxAspectRatio", "minAspectRatio", "windowOptOutEdgeToEdgeEnforcement"):
                    if act.get(ANDROID_NS + forbidden_attr) is not None:
                        errors.append(
                            f"<{tag} {act_name}> declares forbidden android:{forbidden_attr}"
                        )
        fgs_service = next(
            (
                svc
                for svc in app_elem.findall("service")
                if svc.get(ANDROID_NS + "name") == "androidx.work.impl.foreground.SystemForegroundService"
            ),
            None,
        )
        if fgs_service is None:
            errors.append(f"Merged release manifest missing SystemForegroundService declaration")
        else:
            fgs_types = {t.strip() for t in (fgs_service.get(ANDROID_NS + "foregroundServiceType") or "").split("|") if t.strip()}
            if "mediaProcessing" not in fgs_types:
                errors.append(
                    f"SystemForegroundService must include mediaProcessing in foregroundServiceType, got {sorted(fgs_types)}"
                )

    uses_sdk_elems = root.findall("uses-sdk")
    if len(uses_sdk_elems) != 1:
        errors.append(
            f"Merged release manifest must contain exactly one <uses-sdk> element, found {len(uses_sdk_elems)}"
        )
    else:
        target_sdk_raw = uses_sdk_elems[0].get(ANDROID_NS + "targetSdkVersion")
        try:
            target_sdk_val = int(target_sdk_raw or "")
        except ValueError:
            errors.append(
                f"Merged release manifest invalid android:targetSdkVersion={target_sdk_raw!r}"
            )
        else:
            if target_sdk_val < 36:
                errors.append(
                    f"Merged release manifest android:targetSdkVersion={target_sdk_val} (< 36)"
                )

    if not errors:
        print(f"Merged manifest check passed: {manifest_path}")
    return errors


def verify_release_cert(apk_path, apksigner, keytool):
    name = os.path.basename(apk_path)
    file_size = os.path.getsize(apk_path)
    has_v2_block = has_apk_sig_block_v2(apk_path, file_size)
    with zipfile.ZipFile(apk_path, "r") as zf:
        has_v1_sig = has_jar_signature_entry(zf)

    if not has_v2_block and not has_v1_sig:
        return [f"{name}: missing signing block (no APK Signing Block v2/v3 and no META-INF signature entry)"]

    if apksigner:
        cmd = [apksigner, "verify", "--verbose", "--print-certs", apk_path]
        try:
            proc = subprocess.run(cmd, capture_output=True, text=True, check=False)
        except OSError as exc:
            return [f"{name}: failed to run apksigner ({apksigner}): {exc}"]

        output = (proc.stdout or "") + "\n" + (proc.stderr or "")
        if proc.returncode != 0:
            return [f"{name}: apksigner verify failed (exit {proc.returncode}): {output.strip()}"]
        if not re.search(r"Verified using v2 scheme \(APK Signature Scheme v2\):\s*true", output) and not re.search(
            r"Verified using v3 scheme \(APK Signature Scheme v3\):\s*true", output
        ):
            return [f"{name}: apksigner did not confirm v2 or v3 signing scheme verification"]
        if not re.search(r"Signer #\d+ certificate DN:", output):
            return [f"{name}: apksigner output did not report any signer certificate DN"]
        if "cn=android debug" in output.lower():
            return [f"{name}: signed with forbidden debug certificate (CN=Android Debug)"]
        print(f"{name}: release certificate check passed via apksigner (v2/v3)")
        return []

    if keytool:
        if not has_v1_sig:
            return [
                f"{name}: V2/V3-only APK requires 'apksigner' for certificate verification "
                "(keytool only inspects V1 JAR signatures)"
            ]
        cmd = [keytool, "-printcert", "-jarfile", apk_path]
        try:
            proc = subprocess.run(cmd, capture_output=True, text=True, check=False)
        except OSError as exc:
            return [f"{name}: failed to run keytool ({keytool}): {exc}"]

        output = (proc.stdout or "") + "\n" + (proc.stderr or "")
        lower_out = output.lower()
        if proc.returncode != 0:
            return [f"{name}: keytool -printcert failed (exit {proc.returncode}): {output.strip()}"]
        if "not a signed jar file" in lower_out:
            return [f"{name}: keytool reports APK is not a signed jar file"]
        if not re.search(r"(?:Owner:|Signer #)", output):
            return [f"{name}: keytool output did not report any certificate Owner/Signer"]
        if "cn=android debug" in lower_out:
            return [f"{name}: signed with forbidden debug certificate (CN=Android Debug)"]
        print(f"{name}: release certificate check passed via keytool")
        return []

    return [
        f"{name}: --require-release-cert requested, but neither 'apksigner' "
        "(from ANDROID_HOME/build-tools/* or PATH) nor 'keytool' was found"
    ]


def default_apk_dir():
    return os.path.join("app", "build", "outputs", "apk", "release")


def default_merged_manifest():
    return os.path.join(
        "app",
        "build",
        "intermediates",
        "merged_manifest",
        "release",
        "processReleaseMainManifest",
        "AndroidManifest.xml",
    )


def verify_release(apk_dir, manifest_path, require_release_cert, apksigner, keytool):
    errors = []
    apk_paths = sorted(glob.glob(os.path.join(apk_dir, "*.apk")))
    if not apk_paths:
        return [f"No release APKs found in {apk_dir}"]

    seen_roles = {}
    for apk_path in apk_paths:
        filename = os.path.basename(apk_path)
        role, role_error = classify_apk_role(filename)
        if role_error:
            errors.append(role_error)
            continue
        if role in seen_roles:
            errors.append(
                f"Duplicate release APK for role '{role}': {seen_roles[role]} and {filename}"
            )
            continue
        seen_roles[role] = filename

        errors.extend(verify_apk_archive(apk_path, role))
        if require_release_cert:
            errors.extend(verify_release_cert(apk_path, apksigner, keytool))

    if set(seen_roles) != EXPECTED_ROLES:
        errors.append(
            f"Expected release APK roles {sorted(EXPECTED_ROLES)}, got {sorted(seen_roles)}"
        )

    errors.extend(verify_merged_manifest(manifest_path))
    return errors


def main():
    parser = argparse.ArgumentParser(description="Verify OmniFormat release APKs.")
    parser.add_argument(
        "--apk-dir",
        default=default_apk_dir(),
        help="Directory containing release APK artifacts.",
    )
    parser.add_argument(
        "--merged-manifest",
        default=default_merged_manifest(),
        help="Path to the merged release AndroidManifest.xml.",
    )
    parser.add_argument(
        "--require-release-cert",
        action="store_true",
        help="Require a valid non-debug signing certificate (reject CN=Android Debug).",
    )
    args = parser.parse_args()

    apksigner = None
    keytool = None
    if args.require_release_cert:
        apksigner = find_apksigner()
        if not apksigner:
            keytool = find_keytool()

    errors = verify_release(
        apk_dir=args.apk_dir,
        manifest_path=args.merged_manifest,
        require_release_cert=args.require_release_cert,
        apksigner=apksigner,
        keytool=keytool,
    )

    if errors:
        print("\nRelease APK verification FAILED:", file=sys.stderr)
        for err in errors:
            print(f"  - {err}", file=sys.stderr)
        sys.exit(1)

    print(
        "Release APK verification passed "
        "(64-bit ABIs, 16KB Zip+ELF64, Baseline Profile, privacy manifest)."
    )


if __name__ == "__main__":
    main()
