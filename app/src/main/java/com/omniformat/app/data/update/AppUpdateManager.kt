package com.omniformat.app.data.update

import android.content.Context
import android.content.Intent
import android.content.pm.PackageInfo
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.provider.Settings
import androidx.core.content.FileProvider
import com.omniformat.app.domain.model.AppDistribution
import com.omniformat.app.domain.model.AppUpdateErrorReason
import com.omniformat.app.domain.model.AppUpdateReleaseInfo
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.TimeoutCancellationException
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.IOException
import java.io.InputStream
import java.net.SocketTimeoutException
import java.net.URI
import java.net.URL
import java.security.MessageDigest
import java.util.Locale
import javax.inject.Inject
import javax.inject.Singleton
import javax.net.ssl.HttpsURLConnection

/**
 * Zero-third-party in-app update engine backed solely by system [HttpsURLConnection]
 * and [MessageDigest] ("SHA-256").
 *
 * Security invariants:
 * - Strict HTTPS host + repository path allowlist ([ALLOWED_HOSTS]).
 * - Manual redirect handling (`instanceFollowRedirects = false`) re-validating every hop (max 5).
 * - Mandatory SHA-256 integrity verification (release asset digest or `SHA256SUMS.txt` <= 64 KB);
 *   missing checksums always fail closed with [AppUpdateErrorReason.HASH_MISMATCH].
 * - Package archive verification via [PackageManager.getPackageArchiveInfo] checking exact
 *   application package name and strictly newer `longVersionCode`.
 * - Bounded downloads capped at [MAX_UPDATE_APK_BYTES] with immediate cleanup on any failure.
 */
@Singleton
class AppUpdateManager @Inject constructor(
    @param:ApplicationContext private val context: Context
) {
    sealed interface CheckResult {
        data class UpdateAvailable(val release: AppUpdateReleaseInfo) : CheckResult
        data object UpToDate : CheckResult
        data class Failure(val reason: AppUpdateErrorReason) : CheckResult
    }

    sealed interface DownloadResult {
        data class Success(val apkFile: File, val verifiedSha256: String) : DownloadResult
        data class Failure(val reason: AppUpdateErrorReason) : DownloadResult
    }

    suspend fun checkLatestRelease(currentVersionName: String): CheckResult = withContext(Dispatchers.IO) {
        if (!AppDistribution.hasInAppUpdater) {
            return@withContext CheckResult.Failure(AppUpdateErrorReason.UNKNOWN)
        }
        var conn: HttpsURLConnection? = null
        try {
            conn = openValidatedConnection(
                initialUrl = LATEST_RELEASE_API_URL,
                acceptHeader = GITHUB_API_ACCEPT,
                readTimeoutMs = READ_TIMEOUT_MS
            )
            val code = conn.responseCode
            if (code !in 200..299) {
                return@withContext CheckResult.Failure(classifyHttpFailure(code))
            }
            val bodyBytes = readBoundedBytes(conn.inputStream, MAX_JSON_BYTES)
            val jsonText = bodyBytes.toString(Charsets.UTF_8)
            val release = parseReleaseJson(jsonText, Build.SUPPORTED_ABIS.toList())
            if (release == null) {
                val reason = classifyNullRelease(jsonText, currentVersionName)
                return@withContext CheckResult.Failure(reason)
            }
            if (isNewerVersion(currentVersionName, release.versionName)) {
                CheckResult.UpdateAvailable(release)
            } else {
                CheckResult.UpToDate
            }
        } catch (ce: CancellationException) {
            throw ce
        } catch (_: SocketTimeoutException) {
            CheckResult.Failure(AppUpdateErrorReason.NETWORK_TIMEOUT)
        } catch (_: IOException) {
            CheckResult.Failure(AppUpdateErrorReason.STORAGE_OR_IO)
        } catch (_: Throwable) {
            CheckResult.Failure(AppUpdateErrorReason.UNKNOWN)
        } finally {
            runCatching { conn?.disconnect() }
        }
    }

    suspend fun downloadAndVerifyApk(
        release: AppUpdateReleaseInfo,
        currentVersionCode: Long,
        onProgress: (Long, Long) -> Unit,
        onVerifying: () -> Unit
    ): DownloadResult = withContext(Dispatchers.IO) {
        if (!AppDistribution.hasInAppUpdater) {
            return@withContext DownloadResult.Failure(AppUpdateErrorReason.UNKNOWN)
        }
        if (!isAllowedUpdateUrl(release.apkDownloadUrl) || !isSafeApkAssetName(release.apkAssetName)) {
            return@withContext DownloadResult.Failure(AppUpdateErrorReason.UNKNOWN)
        }
        if (release.apkSizeBytes !in 0L..MAX_UPDATE_APK_BYTES) {
            return@withContext DownloadResult.Failure(AppUpdateErrorReason.STORAGE_OR_IO)
        }
        if (currentVersionCode < 0L) {
            return@withContext DownloadResult.Failure(AppUpdateErrorReason.INVALID_PACKAGE)
        }

        cleanupStaleUpdateApks()
        val updatesDir = updatesDir()
        if (!updatesDir.exists() && !updatesDir.mkdirs()) {
            return@withContext DownloadResult.Failure(AppUpdateErrorReason.STORAGE_OR_IO)
        }

        val dirCanon = runCatching { updatesDir.canonicalPath.trimEnd(File.separatorChar) + File.separator }
            .getOrNull() ?: return@withContext DownloadResult.Failure(AppUpdateErrorReason.STORAGE_OR_IO)
        val targetFile = File(updatesDir, release.apkAssetName)
        val targetCanon = runCatching { targetFile.canonicalPath }.getOrNull()
            ?: return@withContext DownloadResult.Failure(AppUpdateErrorReason.STORAGE_OR_IO)
        if (!targetCanon.startsWith(dirCanon)) {
            return@withContext DownloadResult.Failure(AppUpdateErrorReason.UNKNOWN)
        }

        val deadlineNanos = System.nanoTime() + DOWNLOAD_TOTAL_TIMEOUT_MS * 1_000_000L
        var conn: HttpsURLConnection? = null
        var keepFile = false
        try {
            withTimeout(DOWNLOAD_TOTAL_TIMEOUT_MS) {
                val expectedSha256 = try {
                    resolveExpectedSha256(release)
                } catch (ce: CancellationException) {
                    throw ce
                } catch (_: RateLimitException) {
                    return@withTimeout DownloadResult.Failure(AppUpdateErrorReason.RATE_LIMITED)
                } catch (_: ServerUnavailableException) {
                    return@withTimeout DownloadResult.Failure(AppUpdateErrorReason.NETWORK_TIMEOUT)
                } catch (_: SocketTimeoutException) {
                    return@withTimeout DownloadResult.Failure(AppUpdateErrorReason.NETWORK_TIMEOUT)
                } catch (_: Throwable) {
                    null
                }
                if (expectedSha256.isNullOrBlank()) {
                    return@withTimeout DownloadResult.Failure(AppUpdateErrorReason.HASH_MISMATCH)
                }

                val remainingBeforeConnectMs = remainingTimeoutMs(deadlineNanos)
                if (remainingBeforeConnectMs <= 0L) {
                    return@withTimeout DownloadResult.Failure(AppUpdateErrorReason.NETWORK_TIMEOUT)
                }
                conn = openValidatedConnection(
                    initialUrl = release.apkDownloadUrl,
                    acceptHeader = null,
                    readTimeoutMs = minOf(DOWNLOAD_READ_TIMEOUT_MS.toLong(), remainingBeforeConnectMs)
                        .toInt()
                        .coerceAtLeast(1)
                )
                val activeConn = conn!!
                val code = activeConn.responseCode
                if (code !in 200..299) {
                    return@withTimeout DownloadResult.Failure(classifyHttpFailure(code))
                }
                val contentLength = activeConn.contentLengthLong
                if (contentLength > MAX_UPDATE_APK_BYTES) {
                    return@withTimeout DownloadResult.Failure(AppUpdateErrorReason.STORAGE_OR_IO)
                }
                val totalBytes = if (contentLength > 0L) contentLength else release.apkSizeBytes.coerceAtLeast(0L)

                val digest = MessageDigest.getInstance("SHA-256")
                val buffer = ByteArray(STREAM_BUFFER_BYTES)
                var downloadedBytes = 0L
                var lastReportedBytes = -1L

                activeConn.inputStream.use { input ->
                    targetFile.outputStream().buffered().use { output ->
                        while (true) {
                            currentCoroutineContext().ensureActive()
                            val remMs = remainingTimeoutMs(deadlineNanos)
                            if (remMs <= 0L) {
                                throw SocketTimeoutException("Total update download timeout exceeded")
                            }
                            runCatching {
                                activeConn.readTimeout = minOf(DOWNLOAD_READ_TIMEOUT_MS.toLong(), remMs)
                                    .toInt()
                                    .coerceAtLeast(1)
                            }
                            val read = input.read(buffer)
                            if (read < 0) break
                            if (read == 0) continue
                            downloadedBytes += read
                            if (downloadedBytes > MAX_UPDATE_APK_BYTES) {
                                return@withTimeout DownloadResult.Failure(AppUpdateErrorReason.STORAGE_OR_IO)
                            }
                            output.write(buffer, 0, read)
                            digest.update(buffer, 0, read)
                            if (lastReportedBytes < 0L ||
                                downloadedBytes - lastReportedBytes >= PROGRESS_REPORT_STEP_BYTES ||
                                (totalBytes > 0L && downloadedBytes == totalBytes)
                            ) {
                                lastReportedBytes = downloadedBytes
                                onProgress(downloadedBytes, totalBytes)
                            }
                        }
                        output.flush()
                    }
                }

                if (downloadedBytes <= 0L) {
                    return@withTimeout DownloadResult.Failure(AppUpdateErrorReason.STORAGE_OR_IO)
                }
                onProgress(downloadedBytes, totalBytes.coerceAtLeast(downloadedBytes))

                currentCoroutineContext().ensureActive()
                onVerifying()

                val actualSha256 = toLowerHex(digest.digest())
                val hashesMatch = MessageDigest.isEqual(
                    actualSha256.toByteArray(Charsets.US_ASCII),
                    expectedSha256.toByteArray(Charsets.US_ASCII)
                )
                if (!hashesMatch) {
                    targetFile.delete()
                    return@withTimeout DownloadResult.Failure(AppUpdateErrorReason.HASH_MISMATCH)
                }

                if (!isValidNewerApkArchive(targetFile, currentVersionCode)) {
                    targetFile.delete()
                    return@withTimeout DownloadResult.Failure(AppUpdateErrorReason.INVALID_PACKAGE)
                }

                keepFile = true
                DownloadResult.Success(apkFile = targetFile, verifiedSha256 = actualSha256)
            }
        } catch (_: TimeoutCancellationException) {
            DownloadResult.Failure(AppUpdateErrorReason.NETWORK_TIMEOUT)
        } catch (ce: CancellationException) {
            throw ce
        } catch (_: SocketTimeoutException) {
            DownloadResult.Failure(AppUpdateErrorReason.NETWORK_TIMEOUT)
        } catch (_: IOException) {
            DownloadResult.Failure(AppUpdateErrorReason.STORAGE_OR_IO)
        } catch (_: Throwable) {
            DownloadResult.Failure(AppUpdateErrorReason.UNKNOWN)
        } finally {
            runCatching { conn?.disconnect() }
            if (!keepFile) {
                runCatching { targetFile.delete() }
            }
        }
    }

    fun cleanupStaleUpdateApks() {
        runCatching {
            val dir = updatesDir()
            if (dir.exists()) {
                dir.deleteRecursively()
            }
        }
    }

    fun canInstallPackages(): Boolean = context.packageManager.canRequestPackageInstalls()

    fun buildUnknownSourcesSettingsIntent(): Intent =
        Intent(
            Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES,
            Uri.parse("package:${context.packageName}")
        ).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)

    fun buildInstallApkIntent(apkFile: File): Intent {
        val apkUri = FileProvider.getUriForFile(
            context,
            "${context.packageName}.fileprovider",
            apkFile
        )
        return Intent(Intent.ACTION_VIEW).apply {
            setDataAndType(apkUri, APK_MIME_TYPE)
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        }
    }

    private fun updatesDir(): File = File(context.cacheDir, UPDATE_CACHE_SUBDIR)

    private suspend fun resolveExpectedSha256(release: AppUpdateReleaseInfo): String? {
        normalizeSha256(release.expectedSha256)?.let { return it }
        val sumsUrl = release.sha256SumsUrl?.trim().orEmpty()
        if (sumsUrl.isEmpty() || !isAllowedUpdateUrl(sumsUrl)) return null

        var conn: HttpsURLConnection? = null
        return try {
            conn = openValidatedConnection(
                initialUrl = sumsUrl,
                acceptHeader = "text/plain",
                readTimeoutMs = READ_TIMEOUT_MS
            )
            when (conn.responseCode) {
                403, 429 -> throw RateLimitException()
                in 500..599 -> throw ServerUnavailableException()
                !in 200..299 -> return null
            }
            val bytes = readBoundedBytes(conn.inputStream, MAX_SHA256SUMS_BYTES)
            parseSha256Sums(bytes.toString(Charsets.UTF_8), release.apkAssetName)
        } finally {
            runCatching { conn?.disconnect() }
        }
    }

    private suspend fun openValidatedConnection(
        initialUrl: String,
        acceptHeader: String?,
        readTimeoutMs: Int
    ): HttpsURLConnection {
        var currentUrl = initialUrl
        var redirects = 0
        while (true) {
            currentCoroutineContext().ensureActive()
            if (!isAllowedUpdateUrl(currentUrl)) {
                throw SecurityException("Disallowed update URL")
            }
            val conn = (URL(currentUrl).openConnection() as? HttpsURLConnection)
                ?: throw IOException("Expected HTTPS connection")
            conn.instanceFollowRedirects = false
            conn.requestMethod = "GET"
            conn.connectTimeout = CONNECT_TIMEOUT_MS
            conn.readTimeout = readTimeoutMs
            conn.useCaches = false
            conn.setRequestProperty("User-Agent", USER_AGENT)
            if (!acceptHeader.isNullOrBlank()) {
                conn.setRequestProperty("Accept", acceptHeader)
            }

            val code = try {
                conn.responseCode
            } catch (t: Throwable) {
                runCatching { conn.disconnect() }
                throw t
            }

            if (code in REDIRECT_CODES) {
                val location = conn.getHeaderField("Location")?.trim()
                runCatching { conn.disconnect() }
                if (location.isNullOrEmpty() || redirects >= MAX_REDIRECTS) {
                    throw IOException("Invalid or excessive redirects ($code)")
                }
                val resolved = try {
                    URI(currentUrl).resolve(location).toString()
                } catch (_: Throwable) {
                    throw SecurityException("Malformed redirect location")
                }
                if (!isAllowedUpdateUrl(resolved)) {
                    throw SecurityException("Redirect target is not allowed")
                }
                currentUrl = resolved
                redirects++
                continue
            }

            return conn
        }
    }

    private suspend fun readBoundedBytes(input: InputStream, maxBytes: Int): ByteArray {
        val out = ByteArrayOutputStream()
        val buf = ByteArray(8 * 1024)
        var total = 0
        input.use { stream ->
            while (true) {
                currentCoroutineContext().ensureActive()
                val read = stream.read(buf)
                if (read < 0) break
                if (read == 0) continue
                total += read
                if (total > maxBytes) {
                    throw IOException("Response body exceeded $maxBytes byte safety limit")
                }
                out.write(buf, 0, read)
            }
        }
        return out.toByteArray()
    }

    private fun isValidNewerApkArchive(apkFile: File, currentVersionCode: Long): Boolean {
        if (!apkFile.isFile || apkFile.length() <= 0L) return false
        val pm = context.packageManager
        val archiveInfo = getPackageArchiveInfoWithSignatures(pm, apkFile.absolutePath) ?: return false
        if (archiveInfo.packageName != context.packageName) return false
        val installedInfo = getInstalledPackageInfoWithSignatures(pm, context.packageName) ?: return false
        if (!isStrictlyNewerVersionCode(archiveInfo.longVersionCode, currentVersionCode, installedInfo.longVersionCode)) {
            return false
        }
        val installedDigests = extractSigningCertificateDigests(installedInfo, useCurrentSignersOnly = true)
        val archiveDigests = extractSigningCertificateDigests(archiveInfo, useCurrentSignersOnly = false)
        val installedMultiSigner = installedInfo.signingInfo?.hasMultipleSigners() == true
        val archiveMultiSigner = archiveInfo.signingInfo?.hasMultipleSigners() == true
        return hasMatchingSigningCertificate(
            installedDigests = installedDigests,
            archiveDigests = archiveDigests,
            requireExactSetMatch = installedMultiSigner || archiveMultiSigner
        )
    }

    private fun getPackageArchiveInfoWithSignatures(pm: PackageManager, archivePath: String): PackageInfo? =
        runCatching {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                pm.getPackageArchiveInfo(
                    archivePath,
                    PackageManager.PackageInfoFlags.of(PackageManager.GET_SIGNING_CERTIFICATES.toLong())
                )
            } else {
                @Suppress("DEPRECATION")
                pm.getPackageArchiveInfo(archivePath, PackageManager.GET_SIGNING_CERTIFICATES)
            }
        }.getOrNull()

    private fun getInstalledPackageInfoWithSignatures(pm: PackageManager, packageName: String): PackageInfo? =
        runCatching {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                pm.getPackageInfo(
                    packageName,
                    PackageManager.PackageInfoFlags.of(PackageManager.GET_SIGNING_CERTIFICATES.toLong())
                )
            } else {
                @Suppress("DEPRECATION")
                pm.getPackageInfo(packageName, PackageManager.GET_SIGNING_CERTIFICATES)
            }
        }.getOrNull()

    private fun extractSigningCertificateDigests(
        pkgInfo: PackageInfo,
        useCurrentSignersOnly: Boolean
    ): Set<String> {
        val signingInfo = pkgInfo.signingInfo ?: return emptySet()
        val signatures = when {
            useCurrentSignersOnly || signingInfo.hasMultipleSigners() -> signingInfo.apkContentsSigners
            !signingInfo.hasPastSigningCertificates() ->
                signingInfo.signingCertificateHistory ?: signingInfo.apkContentsSigners
            else -> signingInfo.signingCertificateHistory
        } ?: return emptySet()
        val digests = HashSet<String>(signatures.size)
        for (signature in signatures) {
            val bytes = signature?.toByteArray() ?: continue
            if (bytes.isEmpty()) continue
            val digest = runCatching {
                toLowerHex(MessageDigest.getInstance("SHA-256").digest(bytes))
            }.getOrNull() ?: continue
            digests += digest
        }
        return digests
    }

    private fun classifyNullRelease(jsonText: String, currentVersionName: String): AppUpdateErrorReason {
        val root = runCatching { MiniJsonParser(jsonText).parse() as? Map<*, *> }.getOrNull()
            ?: return AppUpdateErrorReason.UNKNOWN
        if (root["draft"] == true || root["prerelease"] == true) {
            return AppUpdateErrorReason.UNKNOWN
        }
        val tagName = (root["tag_name"] as? String)?.trim().orEmpty()
        return if (parseSemVer(tagName) != null && isNewerVersion(currentVersionName, tagName)) {
            AppUpdateErrorReason.NO_COMPATIBLE_ASSET
        } else {
            AppUpdateErrorReason.UNKNOWN
        }
    }

    private class RateLimitException : IOException("GitHub API rate limit exceeded")
    private class ServerUnavailableException : IOException("GitHub update server unavailable")

    private fun remainingTimeoutMs(deadlineNanos: Long): Long =
        (deadlineNanos - System.nanoTime()) / 1_000_000L

    data class SemVer(val major: Int, val minor: Int, val patch: Int) : Comparable<SemVer> {
        override fun compareTo(other: SemVer): Int {
            val majorCmp = major.compareTo(other.major)
            if (majorCmp != 0) return majorCmp
            val minorCmp = minor.compareTo(other.minor)
            if (minorCmp != 0) return minorCmp
            return patch.compareTo(other.patch)
        }
    }

    companion object {
        const val LATEST_RELEASE_API_URL =
            "https://api.github.com/repos/luckvyrth/OmniFormat/releases/latest"
        private const val DEFAULT_RELEASES_LATEST_URL =
            "https://github.com/luckvyrth/OmniFormat/releases/latest"

        val ALLOWED_HOSTS: Set<String> = setOf(
            "api.github.com",
            "github.com",
            "objects.githubusercontent.com",
            "release-assets.githubusercontent.com"
        )

        const val MAX_UPDATE_APK_BYTES = 256L * 1024L * 1024L
        const val MAX_REDIRECTS = 5
        const val CONNECT_TIMEOUT_MS = 10_000
        const val READ_TIMEOUT_MS = 15_000
        const val DOWNLOAD_READ_TIMEOUT_MS = 30_000
        const val DOWNLOAD_TOTAL_TIMEOUT_MS = 5L * 60L * 1000L

        internal fun classifyHttpFailure(statusCode: Int): AppUpdateErrorReason = when (statusCode) {
            403, 429 -> AppUpdateErrorReason.RATE_LIMITED
            404 -> AppUpdateErrorReason.NO_COMPATIBLE_ASSET
            in 500..599 -> AppUpdateErrorReason.NETWORK_TIMEOUT
            else -> AppUpdateErrorReason.UNKNOWN
        }

        internal fun isStrictlyNewerVersionCode(
            archiveVersionCode: Long,
            currentVersionCode: Long,
            installedVersionCode: Long = currentVersionCode
        ): Boolean {
            val baseline = maxOf(currentVersionCode, installedVersionCode)
            return baseline > 0L && archiveVersionCode > baseline
        }

        private const val MAX_JSON_BYTES = 2 * 1024 * 1024
        private const val MAX_SHA256SUMS_BYTES = 64 * 1024
        private const val STREAM_BUFFER_BYTES = 32 * 1024
        private const val PROGRESS_REPORT_STEP_BYTES = 64L * 1024L
        private const val UPDATE_CACHE_SUBDIR = "export_temp/updates"
        private const val APK_MIME_TYPE = "application/vnd.android.package-archive"
        private const val GITHUB_API_ACCEPT = "application/vnd.github+json"
        private const val USER_AGENT = "OmniFormat-Android-Updater"
        private const val API_REPO_PATH_PREFIX = "/repos/luckvyrth/OmniFormat/"
        private const val WEB_REPO_PATH_PREFIX = "/luckvyrth/OmniFormat/"
        private const val SHA256SUMS_ASSET_NAME = "SHA256SUMS.txt"

        private val REDIRECT_CODES = setOf(301, 302, 303, 307, 308)
        private val SUPPORTED_RELEASE_ABIS = setOf("arm64-v8a", "x86_64")
        private val SEMVER_REGEX = Regex("""^[vV]?(\d+)\.(\d+)\.(\d+)$""")
        private val HEX_64_REGEX = Regex("""^[0-9a-fA-F]{64}$""")
        private val SHA256SUMS_LINE_REGEX = Regex("""^([0-9a-fA-F]{64})\s+\*?(.+)$""")
        private val HEX_CHARS = "0123456789abcdef".toCharArray()

        fun parseSemVer(raw: String): SemVer? {
            val match = SEMVER_REGEX.matchEntire(raw.trim()) ?: return null
            val major = match.groupValues[1].toIntOrNull() ?: return null
            val minor = match.groupValues[2].toIntOrNull() ?: return null
            val patch = match.groupValues[3].toIntOrNull() ?: return null
            return SemVer(major, minor, patch)
        }

        fun isNewerVersion(currentRaw: String, remoteRaw: String): Boolean {
            val current = parseSemVer(currentRaw) ?: return false
            val remote = parseSemVer(remoteRaw) ?: return false
            return remote > current
        }

        fun isAllowedUpdateUrl(rawUrl: String): Boolean {
            if (rawUrl.isEmpty()) return false
            if (rawUrl.any { it.isWhitespace() || it.isISOControl() || it == '\\' }) return false

            val uri = runCatching { URI(rawUrl) }.getOrNull() ?: return false
            val url = runCatching { URL(rawUrl) }.getOrNull() ?: return false

            if (!"https".equals(uri.scheme, ignoreCase = true)) return false
            if (!"https".equals(url.protocol, ignoreCase = true)) return false
            if (!url.userInfo.isNullOrEmpty() || !uri.rawUserInfo.isNullOrEmpty()) return false

            val uriHost = uri.host?.lowercase(Locale.ROOT) ?: return false
            val urlHost = url.host?.lowercase(Locale.ROOT) ?: return false
            if (uriHost != urlHost || uriHost !in ALLOWED_HOSTS) return false

            val uriPort = uri.port
            val urlPort = url.port
            if ((uriPort != -1 && uriPort != 443) || (urlPort != -1 && urlPort != 443)) return false

            val rawPath = uri.rawPath.orEmpty()
            if (rawPath.contains("..") ||
                rawPath.contains("%2e", ignoreCase = true) ||
                rawPath.contains("%2f", ignoreCase = true) ||
                rawPath.contains("%5c", ignoreCase = true)
            ) return false

            return when (uriHost) {
                "api.github.com" -> rawPath.startsWith(API_REPO_PATH_PREFIX)
                "github.com" -> rawPath.startsWith(WEB_REPO_PATH_PREFIX)
                else -> rawPath.startsWith("/")
            }
        }

        fun parseReleaseJson(jsonText: String, supportedAbis: List<String>): AppUpdateReleaseInfo? {
            if (jsonText.isBlank()) return null
            val root = runCatching { MiniJsonParser(jsonText).parse() as? Map<*, *> }.getOrNull()
                ?: return null

            if (root["draft"] == true || root["prerelease"] == true) return null

            val tagName = (root["tag_name"] as? String)?.trim().orEmpty()
            val semVer = parseSemVer(tagName) ?: return null
            val versionName = "${semVer.major}.${semVer.minor}.${semVer.patch}"
            val releaseNotes = (root["body"] as? String)?.trim().orEmpty()

            val rawHtmlUrl = (root["html_url"] as? String)?.trim().orEmpty()
            val htmlUrl = when {
                rawHtmlUrl.isEmpty() -> DEFAULT_RELEASES_LATEST_URL
                isAllowedUpdateUrl(rawHtmlUrl) -> rawHtmlUrl
                else -> return null
            }

            val rawAssets = root["assets"] as? List<*> ?: return null
            val parsedAssets = mutableListOf<ParsedAsset>()
            var sha256SumsUrl: String? = null

            for (entry in rawAssets) {
                val asset = entry as? Map<*, *> ?: continue
                val name = (asset["name"] as? String)?.trim().orEmpty()
                val downloadUrl = (asset["browser_download_url"] as? String)?.trim().orEmpty()
                if (name.isEmpty() || downloadUrl.isEmpty()) continue

                if (name == SHA256SUMS_ASSET_NAME) {
                    if (isAllowedUpdateUrl(downloadUrl)) {
                        sha256SumsUrl = downloadUrl
                    }
                    continue
                }

                val sizeBytes = (asset["size"] as? Number)?.toLong()?.coerceAtLeast(0L) ?: 0L
                val digest = parseDigestSha256(asset["digest"] as? String)
                parsedAssets += ParsedAsset(
                    name = name,
                    downloadUrl = downloadUrl,
                    sizeBytes = sizeBytes,
                    expectedSha256 = digest
                )
            }

            val flavorToken = if (AppDistribution.isFossFlavor) "-foss-" else "-full-"
            var matchedAsset: ParsedAsset? = null
            var matchedAbi = ""
            for (rawAbi in supportedAbis) {
                val abi = rawAbi.trim().lowercase(Locale.ROOT)
                if (abi !in SUPPORTED_RELEASE_ABIS) continue
                val flavorSuffix = "$flavorToken$abi-release.apk"
                val legacySuffix = "-$abi-release.apk"
                val candidate = parsedAssets.firstOrNull {
                    isSafeApkAssetName(it.name) && it.name.endsWith(flavorSuffix)
                } ?: parsedAssets.firstOrNull {
                    isSafeApkAssetName(it.name) &&
                        !it.name.contains("-foss-") &&
                        !it.name.contains("-full-") &&
                        it.name.endsWith(legacySuffix)
                }
                if (candidate != null) {
                    matchedAsset = candidate
                    matchedAbi = abi
                    break
                }
            }

            if (matchedAsset == null) {
                val flavorUniversalSuffix = "${flavorToken}universal-release.apk"
                val fallback = parsedAssets.firstOrNull {
                    isSafeApkAssetName(it.name) && it.name.endsWith(flavorUniversalSuffix)
                } ?: parsedAssets.firstOrNull {
                    isSafeApkAssetName(it.name) &&
                        !it.name.contains("-foss-") &&
                        !it.name.contains("-full-") &&
                        it.name.endsWith("-universal-release.apk")
                }
                if (fallback != null) {
                    matchedAsset = fallback
                    matchedAbi = "universal"
                }
            }

            val chosen = matchedAsset ?: return null
            if (!isAllowedUpdateUrl(chosen.downloadUrl)) return null
            if (chosen.sizeBytes > MAX_UPDATE_APK_BYTES) return null

            return AppUpdateReleaseInfo(
                tagName = tagName,
                versionName = versionName,
                releaseNotes = releaseNotes,
                htmlUrl = htmlUrl,
                apkAssetName = chosen.name,
                apkDownloadUrl = chosen.downloadUrl,
                apkSizeBytes = chosen.sizeBytes,
                matchedAbi = matchedAbi,
                expectedSha256 = chosen.expectedSha256,
                sha256SumsUrl = sha256SumsUrl
            )
        }

        fun parseSha256Sums(content: String, targetAssetName: String): String? {
            if (content.isBlank() || targetAssetName.isBlank()) return null
            for (line in content.lineSequence()) {
                val trimmed = line.trim()
                if (trimmed.isEmpty() || trimmed.startsWith("#")) continue
                val match = SHA256SUMS_LINE_REGEX.matchEntire(trimmed) ?: continue
                val assetName = match.groupValues[2].trim().removePrefix("./")
                if (assetName == targetAssetName) {
                    return match.groupValues[1].lowercase(Locale.ROOT)
                }
            }
            return null
        }

        internal fun hasMatchingSigningCertificate(
            installedDigests: Set<String>,
            archiveDigests: Set<String>,
            requireExactSetMatch: Boolean = false
        ): Boolean {
            if (installedDigests.isEmpty() || archiveDigests.isEmpty()) return false
            val normalizedInstalled = installedDigests.mapNotNull(::normalizeSha256).toSet()
            val normalizedArchive = archiveDigests.mapNotNull(::normalizeSha256).toSet()
            if (normalizedInstalled.isEmpty() || normalizedArchive.isEmpty()) return false
            if (requireExactSetMatch) {
                if (normalizedInstalled.size != normalizedArchive.size) return false
                return normalizedInstalled.all { installed ->
                    normalizedArchive.any { candidate ->
                        MessageDigest.isEqual(
                            installed.toByteArray(Charsets.US_ASCII),
                            candidate.toByteArray(Charsets.US_ASCII)
                        )
                    }
                }
            }
            return normalizedInstalled.any { installed ->
                normalizedArchive.any { candidate ->
                    MessageDigest.isEqual(
                        installed.toByteArray(Charsets.US_ASCII),
                        candidate.toByteArray(Charsets.US_ASCII)
                    )
                }
            }
        }

        private fun parseDigestSha256(rawDigest: String?): String? {
            val trimmed = rawDigest?.trim().orEmpty()
            if (!trimmed.startsWith("sha256:", ignoreCase = true)) return null
            val hex = trimmed.substringAfter(':').trim()
            return if (HEX_64_REGEX.matches(hex)) hex.lowercase(Locale.ROOT) else null
        }

        private fun normalizeSha256(raw: String?): String? {
            val trimmed = raw?.trim().orEmpty()
            if (trimmed.isEmpty()) return null
            val hex = if (trimmed.startsWith("sha256:", ignoreCase = true)) {
                trimmed.substringAfter(':').trim()
            } else {
                trimmed
            }
            return if (HEX_64_REGEX.matches(hex)) hex.lowercase(Locale.ROOT) else null
        }

        private fun isSafeApkAssetName(name: String): Boolean {
            if (name.isBlank() || !name.endsWith(".apk")) return false
            if (name.contains('/') || name.contains('\\') || name.contains("..")) return false
            return name.none { it.isISOControl() || it.isWhitespace() }
        }

        private fun toLowerHex(bytes: ByteArray): String {
            val chars = CharArray(bytes.size * 2)
            for (i in bytes.indices) {
                val v = bytes[i].toInt() and 0xFF
                chars[i * 2] = HEX_CHARS[v ushr 4]
                chars[i * 2 + 1] = HEX_CHARS[v and 0x0F]
            }
            return String(chars)
        }

        private data class ParsedAsset(
            val name: String,
            val downloadUrl: String,
            val sizeBytes: Long,
            val expectedSha256: String?
        )

        /**
         * Minimal strict RFC 8259 JSON parser so [parseReleaseJson] runs cleanly on pure JVM
         * unit tests without mocking Android's stubbed `org.json.JSONObject`.
         */
        private class MiniJsonParser(private val src: String) {
            private var pos = 0

            fun parse(): Any? {
                skipWhitespace()
                val value = parseValue(depth = 0)
                skipWhitespace()
                require(pos == src.length) { "Trailing data in JSON at index $pos" }
                return value
            }

            private fun parseValue(depth: Int): Any? {
                require(depth <= MAX_JSON_DEPTH) { "JSON nesting depth exceeded" }
                skipWhitespace()
                require(pos < src.length) { "Unexpected end of JSON" }
                return when (val ch = src[pos]) {
                    '{' -> parseObject(depth + 1)
                    '[' -> parseArray(depth + 1)
                    '"' -> parseString()
                    't' -> parseLiteral("true", true)
                    'f' -> parseLiteral("false", false)
                    'n' -> parseLiteral("null", null)
                    '-', in '0'..'9' -> parseNumber()
                    else -> throw IllegalArgumentException("Unexpected character '$ch' at index $pos")
                }
            }

            private fun parseObject(depth: Int): Map<String, Any?> {
                expect('{')
                val map = LinkedHashMap<String, Any?>()
                skipWhitespace()
                if (peek() == '}') {
                    pos++
                    return map
                }
                while (true) {
                    skipWhitespace()
                    val key = parseString()
                    skipWhitespace()
                    expect(':')
                    val value = parseValue(depth)
                    map[key] = value
                    skipWhitespace()
                    when (val sep = nextChar()) {
                        ',' -> continue
                        '}' -> return map
                        else -> throw IllegalArgumentException("Expected ',' or '}' in object, got '$sep'")
                    }
                }
            }

            private fun parseArray(depth: Int): List<Any?> {
                expect('[')
                val list = ArrayList<Any?>()
                skipWhitespace()
                if (peek() == ']') {
                    pos++
                    return list
                }
                while (true) {
                    list.add(parseValue(depth))
                    skipWhitespace()
                    when (val sep = nextChar()) {
                        ',' -> continue
                        ']' -> return list
                        else -> throw IllegalArgumentException("Expected ',' or ']' in array, got '$sep'")
                    }
                }
            }

            private fun parseString(): String {
                expect('"')
                val sb = StringBuilder()
                while (pos < src.length) {
                    val ch = src[pos++]
                    when {
                        ch == '"' -> return sb.toString()
                        ch == '\\' -> {
                            require(pos < src.length) { "Unterminated escape sequence" }
                            when (val esc = src[pos++]) {
                                '"' -> sb.append('"')
                                '\\' -> sb.append('\\')
                                '/' -> sb.append('/')
                                'b' -> sb.append('\b')
                                'f' -> sb.append('\u000C')
                                'n' -> sb.append('\n')
                                'r' -> sb.append('\r')
                                't' -> sb.append('\t')
                                'u' -> {
                                    require(pos + 4 <= src.length) { "Truncated unicode escape" }
                                    val hex = src.substring(pos, pos + 4)
                                    pos += 4
                                    val code = hex.toIntOrNull(16)
                                        ?: throw IllegalArgumentException("Invalid unicode escape \\u$hex")
                                    sb.append(code.toChar())
                                }
                                else -> throw IllegalArgumentException("Invalid escape '\\$esc'")
                            }
                        }
                        ch.code < 0x20 -> throw IllegalArgumentException("Unescaped control char in JSON string")
                        else -> sb.append(ch)
                    }
                }
                throw IllegalArgumentException("Unterminated JSON string")
            }

            private fun parseNumber(): Number {
                val start = pos
                if (peek() == '-') pos++
                when (val first = peek()) {
                    '0' -> pos++
                    in '1'..'9' -> {
                        pos++
                        while (pos < src.length && src[pos] in '0'..'9') pos++
                    }
                    else -> throw IllegalArgumentException("Invalid number starting with '$first'")
                }
                var isFloat = false
                if (pos < src.length && src[pos] == '.') {
                    isFloat = true
                    pos++
                    require(pos < src.length && src[pos] in '0'..'9') { "Expected digit after decimal point" }
                    while (pos < src.length && src[pos] in '0'..'9') pos++
                }
                if (pos < src.length && (src[pos] == 'e' || src[pos] == 'E')) {
                    isFloat = true
                    pos++
                    if (pos < src.length && (src[pos] == '+' || src[pos] == '-')) pos++
                    require(pos < src.length && src[pos] in '0'..'9') { "Expected digit in exponent" }
                    while (pos < src.length && src[pos] in '0'..'9') pos++
                }
                val token = src.substring(start, pos)
                return if (isFloat) {
                    token.toDouble()
                } else {
                    token.toLongOrNull() ?: token.toDouble()
                }
            }

            private fun parseLiteral(expected: String, value: Any?): Any? {
                require(src.startsWith(expected, pos)) { "Invalid literal at index $pos" }
                pos += expected.length
                return value
            }

            private fun skipWhitespace() {
                while (pos < src.length) {
                    when (src[pos]) {
                        ' ', '\t', '\r', '\n' -> pos++
                        else -> return
                    }
                }
            }

            private fun peek(): Char = if (pos < src.length) src[pos] else '\u0000'

            private fun expect(expected: Char) {
                val actual = nextChar()
                require(actual == expected) { "Expected '$expected' but got '$actual' at index ${pos - 1}" }
            }

            private fun nextChar(): Char {
                require(pos < src.length) { "Unexpected end of JSON" }
                return src[pos++]
            }

            companion object {
                private const val MAX_JSON_DEPTH = 32
            }
        }
    }
}
