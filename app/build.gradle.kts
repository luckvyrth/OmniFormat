import org.gradle.api.provider.Property
import org.gradle.api.provider.ValueSource
import org.gradle.api.provider.ValueSourceParameters
import java.io.File
import java.util.Properties

abstract class FileExistsValueSource : ValueSource<Boolean, FileExistsValueSource.Parameters> {
    interface Parameters : ValueSourceParameters {
        val filePath: Property<String>
    }

    override fun obtain(): Boolean = File(parameters.filePath.get()).isFile
}

plugins {
    alias(libs.plugins.android.application)
    alias(libs.plugins.kotlin.compose)
    alias(libs.plugins.hilt.android)
    alias(libs.plugins.ksp)
    alias(libs.plugins.detekt)
    alias(libs.plugins.roborazzi)
}

android {
    namespace = "com.omniformat.app"
    compileSdk = 36

    defaultConfig {
        applicationId = "com.omniformat.app"
        minSdk = 28
        targetSdk = 36
        // SemVer encoded: MAJOR * 10000 + MINOR * 100 + PATCH (e.g. 1.5.0 -> 10500)
        versionCode = 10500
        versionName = "1.5.0"

        testInstrumentationRunner = "androidx.test.runner.AndroidJUnitRunner"
    }

    dependenciesInfo {
        // Strip Google Play encrypted dependency metadata block for clean
        // open-source distribution (IzzyOnDroid / Obtainium).
        includeInApk = false
        includeInBundle = false
    }

    splits {
        abi {
            isEnable = true
            reset()
            include("arm64-v8a", "x86_64")
            isUniversalApk = true
        }
    }

    val keystorePropsFile = rootProject.layout.projectDirectory.file("keystore.properties")
    val keystorePropsText = providers.fileContents(keystorePropsFile).asText.orNull
    val keystoreProps = Properties().apply {
        if (!keystorePropsText.isNullOrBlank()) {
            keystorePropsText.reader().use { load(it) }
        }
    }
    val releaseStorePath = keystoreProps.getProperty("storeFile")
        ?: providers.environmentVariable("OMNI_KEYSTORE_PATH").orNull
    val releaseStorePassword = keystoreProps.getProperty("storePassword")
        ?: providers.environmentVariable("OMNI_KEYSTORE_PASSWORD").orNull
    val releaseKeyAlias = keystoreProps.getProperty("keyAlias")
        ?: providers.environmentVariable("OMNI_KEY_ALIAS").orNull
    val releaseKeyPassword = keystoreProps.getProperty("keyPassword")
        ?: providers.environmentVariable("OMNI_KEY_PASSWORD").orNull
    val resolvedStoreFile = releaseStorePath?.takeIf { it.isNotBlank() }?.let {
        rootProject.layout.projectDirectory.file(it).asFile
    }
    val storeFileExists = resolvedStoreFile?.let { candidate ->
        providers.of(FileExistsValueSource::class) {
            parameters.filePath.set(candidate.absolutePath)
        }.orNull == true
    } == true
    val hasReleaseSigning = resolvedStoreFile != null &&
        !releaseStorePassword.isNullOrBlank() &&
        !releaseKeyAlias.isNullOrBlank() &&
        !releaseKeyPassword.isNullOrBlank() &&
        storeFileExists
    val allowDebugReleaseSign =
        providers.gradleProperty("allowDebugReleaseSign").orNull.equals("true", ignoreCase = true) ||
            providers.environmentVariable("OMNI_ALLOW_DEBUG_RELEASE_SIGN").orNull.equals("true", ignoreCase = true)

    signingConfigs {
        if (hasReleaseSigning) {
            create("release") {
                storeFile = resolvedStoreFile
                storePassword = releaseStorePassword
                keyAlias = releaseKeyAlias
                keyPassword = releaseKeyPassword
                // minSdk = 28 supports APK Signature Scheme v2/v3; legacy JAR v1 signing is unneeded.
                enableV1Signing = false
                enableV2Signing = true
                enableV3Signing = true
            }
        }
    }

    buildTypes {
        release {
            isMinifyEnabled = true
            isShrinkResources = true
            signingConfig = when {
                hasReleaseSigning -> signingConfigs.getByName("release")
                allowDebugReleaseSign -> signingConfigs.getByName("debug")
                else -> null
            }
            proguardFiles(
                getDefaultProguardFile("proguard-android-optimize.txt"),
                "proguard-rules.pro"
            )
        }
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }

    buildFeatures {
        compose = true
        buildConfig = true
    }

    testOptions {
        unitTests {
            isIncludeAndroidResources = true
            all {
                it.maxHeapSize = "1024m"
            }
        }
    }

    packaging {
        jniLibs {
            // Exclude 32-bit ABIs missing FFmpegKit native libraries to prevent
            // runtime crashes on 32-bit installs and shrink universal APKs.
            excludes += "lib/x86/**"
            excludes += "lib/armeabi-v7a/**"
        }
        resources {
            excludes += "/META-INF/{AL2.0,LGPL2.1}"
            // Strip 3.95 MB compressed (7.79 MB raw) unused BouncyCastle post-quantum
            // Picnic/SIKE lookup tables pulled in transitively by pdfbox-android;
            // AES-128/256 PDF encryption & decryption remain 100% intact.
            excludes += "org/bouncycastle/pqc/**"
            excludes += "org/bouncycastle/x509/CertPathReviewerMessages*.properties"
            excludes += "META-INF/*.version"
            // Strip unused Apache Commons Codec Beider-Morse phonetic tables and
            // kotlinx.coroutines debugger probe metadata.
            excludes += "org/apache/commons/codec/language/bm/**"
            excludes += "DebugProbesKt.bin"
        }
    }
}

dependencies {
    implementation(libs.androidx.core.ktx)
    implementation(libs.androidx.lifecycle.runtime.ktx)
    implementation(libs.androidx.lifecycle.runtime.compose)
    implementation(libs.androidx.lifecycle.viewmodel.compose)
    implementation(libs.androidx.activity.compose)

    implementation(platform(libs.androidx.compose.bom))
    implementation(libs.androidx.compose.ui)
    implementation(libs.androidx.compose.ui.graphics)
    implementation(libs.androidx.compose.ui.tooling.preview)
    implementation(libs.androidx.compose.material3)
    debugImplementation(libs.androidx.compose.ui.tooling)

    implementation(libs.hilt.android)
    ksp(libs.hilt.compiler)
    implementation(libs.androidx.hilt.work)
    ksp(libs.androidx.hilt.compiler)

    implementation(libs.androidx.work.runtime.ktx)
    implementation(libs.androidx.exifinterface)
    implementation(libs.androidx.heifwriter)
    implementation(libs.commons.compress)
    implementation(libs.tukaani.xz)
    implementation(libs.zip4j)
    implementation(libs.junrar)
    implementation(libs.kotlinx.coroutines.android)
    implementation(libs.commonmark)
    implementation(libs.androidsvg)
    implementation(libs.pdfbox.android)
    implementation(libs.ffmpeg.kit.full.gpl)
    implementation(libs.mlkit.text.recognition.chinese)
    implementation(libs.mlkit.text.recognition.japanese)
    implementation(libs.mlkit.text.recognition.korean)
    implementation(libs.brotli.dec)
    implementation(libs.zxing.core)

    detektPlugins(libs.compose.rules.detekt)

    testImplementation(libs.junit)
    testImplementation(libs.konsist)
    testImplementation(libs.robolectric)
    testImplementation(libs.roborazzi)
    testImplementation(libs.roborazzi.compose)
    testImplementation(libs.roborazzi.junit.rule)
    testImplementation(platform(libs.androidx.compose.bom))
    testImplementation(libs.androidx.compose.ui.test.junit4)
    androidTestImplementation(libs.androidx.test.ext.junit)
    androidTestImplementation(libs.androidx.test.runner)
    androidTestImplementation(platform(libs.androidx.compose.bom))
    androidTestImplementation(libs.androidx.compose.ui.test.junit4)
    debugImplementation(libs.androidx.compose.ui.test.manifest)
}

detekt {
    config.setFrom(rootProject.layout.projectDirectory.file("config/detekt/detekt.yml"))
    buildUponDefaultConfig.set(true)
    baseline.set(rootProject.layout.projectDirectory.file("config/detekt/baseline.xml"))
}

roborazzi {
    outputDir.set(file("src/test/snapshots/images"))
}
