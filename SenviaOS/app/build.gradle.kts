import java.io.File
import java.util.Properties
import org.gradle.api.GradleException

plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
}

val candidateKeystorePropsFiles = listOf(
    rootProject.file("keystore.properties"),
    rootProject.file("../keystore.properties"),
    rootProject.file("keystone.properties"),
    rootProject.file("../keystone.properties"),
)
val activeKeystorePropsFile: File? = candidateKeystorePropsFiles.firstOrNull { it.isFile }
val keystoreProps = Properties().apply {
    if (activeKeystorePropsFile != null) {
        activeKeystorePropsFile.inputStream().use { load(it) }
    }
}

fun resolveSigningProp(propKey: String, envKey: String): String =
    keystoreProps.getProperty(propKey)?.trim()?.takeIf { it.isNotEmpty() }
        ?: System.getenv(envKey)?.trim().orEmpty()

val rawStoreFilePath: String = resolveSigningProp("storeFile", "SENVIA_RELEASE_STORE_FILE")
val resolvedStoreFile: File? = if (rawStoreFilePath.isNotBlank()) {
    val direct = File(rawStoreFilePath)
    when {
        direct.isAbsolute -> direct
        activeKeystorePropsFile != null -> File(activeKeystorePropsFile.parentFile, rawStoreFilePath)
        else -> rootProject.file(rawStoreFilePath)
    }
} else {
    null
}
val resolvedStorePassword: String = resolveSigningProp("storePassword", "SENVIA_RELEASE_STORE_PASSWORD")
val resolvedKeyAlias: String = resolveSigningProp("keyAlias", "SENVIA_RELEASE_KEY_ALIAS")
val resolvedKeyPassword: String = resolveSigningProp("keyPassword", "SENVIA_RELEASE_KEY_PASSWORD")

val missingOrInvalidSigningFields = buildList {
    if (rawStoreFilePath.isBlank()) {
        add("storeFile (blank)")
    } else if (resolvedStoreFile == null || !resolvedStoreFile.isFile) {
        add("storeFile (file not found)")
    }
    if (resolvedStorePassword.isBlank()) add("storePassword")
    if (resolvedKeyAlias.isBlank()) add("keyAlias")
    if (resolvedKeyPassword.isBlank()) add("keyPassword")
}
val hasValidReleaseSigning: Boolean = missingOrInvalidSigningFields.isEmpty()

val requestedTaskLeaves = gradle.startParameter.taskNames.map { it.substringAfterLast(':') }
val requiresProductionReleaseSigning = requestedTaskLeaves.any { leaf ->
    val low = leaf.lowercase()
    (low.contains("release") &&
        !low.startsWith("compile") &&
        !low.startsWith("lint") &&
        !low.startsWith("test") &&
        !low.startsWith("extract")) ||
        low == "assemble" ||
        low == "bundle"
}

if (requiresProductionReleaseSigning && !hasValidReleaseSigning) {
    throw GradleException(
        "SenviaOS production release build requires a valid release keystore configuration " +
            "(configure SenviaShellApp/keystore.properties or SENVIA_RELEASE_* environment variables). " +
            "Missing or invalid fields: ${missingOrInvalidSigningFields.joinToString(", ")}. " +
            "Silent fallback to debug signing is disabled."
    )
}

val localSdkProps = Properties().apply {
    val lp = rootProject.file("local.properties")
    if (lp.isFile) lp.inputStream().use { load(it) }
}
val configuredSdkRoot: File? = (
    localSdkProps.getProperty("sdk.dir")?.trim()?.takeIf { it.isNotEmpty() }
        ?: System.getenv("ANDROID_HOME")?.trim()?.takeIf { it.isNotEmpty() }
        ?: System.getenv("ANDROID_SDK_ROOT")?.trim()?.takeIf { it.isNotEmpty() }
    )?.let { File(it) }

val resolvedCompileSdk: Int = providers.gradleProperty("senviaCompileSdk").orNull?.toIntOrNull()
    ?: when {
        configuredSdkRoot != null && File(configuredSdkRoot, "platforms/android-36").isDirectory -> 36
        configuredSdkRoot != null && File(configuredSdkRoot, "platforms/android-35").isDirectory -> 35
        configuredSdkRoot != null && File(configuredSdkRoot, "platforms/android-34").isDirectory -> 34
        else -> 36
    }

android {
    namespace = "com.senvia.workspace"
    compileSdk = resolvedCompileSdk
    ndkVersion = "27.0.12077973"

    defaultConfig {
        applicationId = "com.senvia.workspace"
        minSdk = 28
        targetSdk = 35
        versionCode = 216
        versionName = "1.8.6"

        ndk {
            abiFilters += listOf("arm64-v8a", "armeabi-v7a", "x86_64")
        }

        externalNativeBuild {
            cmake {
                cFlags += listOf("-Wall", "-Wextra", "-Werror", "-O2")
            }
        }
    }

    signingConfigs {
        // SenviaOS dev builds: sign with the same persistent local key that build_apk_cli.sh created for
        // v1.7.8 so a dev build updates the installed app in place and the fallback APK can be reinstalled.
        val senviaLocalKs = File(System.getProperty("user.home"), ".senvia-android-sdk/keystore/senvia-local-release.p12")
        if (senviaLocalKs.isFile) {
            create("senviaLocal") {
                storeFile = senviaLocalKs
                storePassword = "senviaos-local-key"
                keyAlias = "senvia-local"
                keyPassword = "senviaos-local-key"
            }
        }
        if (hasValidReleaseSigning && resolvedStoreFile != null) {
            create("releaseSigned") {
                storeFile = resolvedStoreFile
                storePassword = resolvedStorePassword
                keyAlias = resolvedKeyAlias
                keyPassword = resolvedKeyPassword
            }
        }
    }

    externalNativeBuild {
        cmake {
            path = file("src/main/cpp/CMakeLists.txt")
            version = "3.22.1"
        }
    }

    buildTypes {
        debug {
            isMinifyEnabled = false
            if (signingConfigs.findByName("senviaLocal") != null) {
                signingConfig = signingConfigs.getByName("senviaLocal")
            }
        }
        release {
            isMinifyEnabled = false
            if (hasValidReleaseSigning) {
                signingConfig = signingConfigs.getByName("releaseSigned")
            }
        }
        create("rom") {
            initWith(getByName("debug"))
            isDebuggable = false
            isJniDebuggable = false
            isMinifyEnabled = false
            ndk {
                abiFilters.clear()
                abiFilters += "arm64-v8a"
            }
            externalNativeBuild {
                cmake {
                    cFlags += listOf("-O3", "-DNDEBUG")
                }
            }
            if (signingConfigs.findByName("senviaLocal") != null) {
                signingConfig = signingConfigs.getByName("senviaLocal")
            }
        }
    }

    packaging {
        jniLibs {
            useLegacyPackaging = true
        }
    }

    androidResources {
        noCompress += listOf("ogg", "wav")
    }

    lint {
        baseline = file("lint-baseline.xml")
        checkReleaseBuilds = true
        abortOnError = false
        warningsAsErrors = false
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }

    kotlinOptions {
        jvmTarget = "17"
    }

    testOptions {
        unitTests.isReturnDefaultValues = true
        unitTests.all {
            it.maxHeapSize = "2g"
        }
    }
}

dependencies {
    implementation("androidx.core:core:1.15.0")
    // Pure Android SDK + Kotlin stdlib + NDK C11 — zero external cloud dependencies
    testImplementation("junit:junit:4.13.2")
}
