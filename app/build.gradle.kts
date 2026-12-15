plugins {
    alias(libs.plugins.android.application)
    alias(libs.plugins.compose.compiler)
    alias(libs.plugins.kotlin.serialization)
}

fun escapeBuildConfigString(value: String): String =
    value.replace("\\", "\\\\").replace("\"", "\\\"")

fun resolvePropOrEnv(key: String, default: String): String =
    (project.findProperty(key) as String?)?.takeIf { it.isNotBlank() }
        ?: System.getenv(key)?.takeIf { it.isNotBlank() }
        ?: default

fun normalizeRpcUrlList(raw: String): String =
    raw.split(',')
        .map { it.trim().trimEnd('/') }
        .filter { it.isNotEmpty() }
        .distinct()
        .joinToString(",")

val workerBaseUrl = resolvePropOrEnv(
    key = "GATOLANA_WORKER_BASE_URL",
    default = "https://gatolana-worker.hiehie3829.workers.dev",
)

val devnetRpcUrl = resolvePropOrEnv(
    key = "GATOLANA_DEVNET_RPC_URL",
    default = "https://api.devnet.solana.com,https://devnet.rpcpool.com",
)

val mainnetRpcUrl = resolvePropOrEnv(
    key = "GATOLANA_MAINNET_RPC_URL",
    default = "https://api.mainnet-beta.solana.com,https://api.mainnet.solana.com,https://solana-rpc.publicnode.com",
)

val dappIdentityUri = resolvePropOrEnv(
    key = "GATOLANA_IDENTITY_URI",
    default = workerBaseUrl,
)

val enableAbiSplits = (project.findProperty("enableAbiSplits") as String?)
    ?.toBooleanStrictOrNull()
    ?: true

fun resolveConfigValue(envKeys: List<String>, propKeys: List<String>): String? {
    for (envKey in envKeys) {
        val v = System.getenv(envKey)?.takeIf { it.isNotBlank() }
        if (v != null) return v
    }
    for (propKey in propKeys) {
        val v = (project.findProperty(propKey) as String?)?.takeIf { it.isNotBlank() }
        if (v != null) return v
    }
    return null
}

val releaseStoreFile = resolveConfigValue(
    envKeys = listOf("RELEASE_STORE_FILE", "GATOLANA_KEYSTORE_PATH"),
    propKeys = listOf("RELEASE_STORE_FILE", "GATOLANA_KEYSTORE_PATH"),
)
val releaseStorePassword = resolveConfigValue(
    envKeys = listOf("RELEASE_STORE_PASSWORD", "GATOLANA_KEYSTORE_PASSWORD"),
    propKeys = listOf("RELEASE_STORE_PASSWORD", "GATOLANA_KEYSTORE_PASSWORD"),
)
val releaseKeyAlias = resolveConfigValue(
    envKeys = listOf("RELEASE_KEY_ALIAS", "GATOLANA_KEY_ALIAS"),
    propKeys = listOf("RELEASE_KEY_ALIAS", "GATOLANA_KEY_ALIAS"),
)
val releaseKeyPassword = resolveConfigValue(
    envKeys = listOf("RELEASE_KEY_PASSWORD", "GATOLANA_KEY_PASSWORD"),
    propKeys = listOf("RELEASE_KEY_PASSWORD", "GATOLANA_KEY_PASSWORD"),
)

val hasReleaseSigning = !releaseStoreFile.isNullOrBlank() &&
    file(releaseStoreFile).exists() &&
    !releaseStorePassword.isNullOrBlank() &&
    !releaseKeyAlias.isNullOrBlank() &&
    !releaseKeyPassword.isNullOrBlank()

android {
    namespace = "app.gatolana.mobile"
    compileSdk = 37

    defaultConfig {
        applicationId = "app.gatolana.mobile"
        minSdk = 26
        targetSdk = 35
        versionCode = 4
        versionName = "2.2.0"

        testInstrumentationRunner = "androidx.test.runner.AndroidJUnitRunner"

        val escapedWorkerUrl = escapeBuildConfigString(workerBaseUrl.trim().trimEnd('/'))
        val escapedDevnetRpc = escapeBuildConfigString(normalizeRpcUrlList(devnetRpcUrl))
        val escapedMainnetRpc = escapeBuildConfigString(normalizeRpcUrlList(mainnetRpcUrl))
        val escapedIdentityUri = escapeBuildConfigString(dappIdentityUri.trim().trimEnd('/'))

        buildConfigField("String", "GATOLANA_WORKER_BASE_URL", "\"$escapedWorkerUrl\"")
        buildConfigField("String", "WORKER_BASE_URL", "\"$escapedWorkerUrl\"")
        buildConfigField("String", "SOLANA_DEVNET_RPC_URL", "\"$escapedDevnetRpc\"")
        buildConfigField("String", "SOLANA_MAINNET_RPC_URL", "\"$escapedMainnetRpc\"")
        buildConfigField("String", "DAPP_IDENTITY_URI", "\"$escapedIdentityUri\"")
    }

    if (hasReleaseSigning) {
        signingConfigs {
            create("release") {
                storeFile = file(releaseStoreFile!!)
                storePassword = releaseStorePassword
                keyAlias = releaseKeyAlias
                keyPassword = releaseKeyPassword
            }
        }
    }

    buildTypes {
        release {
            isMinifyEnabled = true
            isShrinkResources = true
            if (hasReleaseSigning) {
                signingConfig = signingConfigs.getByName("release")
            }
            proguardFiles(
                getDefaultProguardFile("proguard-android-optimize.txt"),
                "proguard-rules.pro"
            )
        }
    }

    splits {
        abi {
            isEnable = enableAbiSplits
            reset()
            include("arm64-v8a", "x86_64")
            isUniversalApk = true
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
        unitTests.isReturnDefaultValues = true
    }

    sourceSets {
        getByName("test") {
            resources.directories.add(rootProject.file("test-vectors").absolutePath)
        }
    }
}

dependencies {
    implementation(platform(libs.androidx.compose.bom))
    implementation(libs.androidx.activity.compose)
    implementation(libs.androidx.compose.material3)
    implementation("androidx.compose.material:material-icons-extended")
    implementation(libs.androidx.compose.ui)
    implementation(libs.androidx.compose.ui.graphics)
    implementation(libs.androidx.compose.ui.tooling.preview)
    implementation(libs.androidx.core.ktx)
    implementation("androidx.core:core-splashscreen:1.0.1")
    implementation("androidx.browser:browser:1.8.0")
    implementation(libs.androidx.lifecycle.runtime.compose)
    implementation(libs.androidx.lifecycle.runtime.ktx)
    implementation(libs.androidx.lifecycle.viewmodel.compose)
    implementation(libs.androidx.webkit)
    implementation(libs.kotlinx.serialization.json)
    implementation(libs.multimult)
    implementation(libs.seeker.connect)
    implementation(libs.seeker.connect.compose)

    // CameraX + pure-JVM ZXing QR decoding (no Play Services required, works on Seeker & emulators)
    val cameraxVersion = "1.4.2"
    implementation("androidx.camera:camera-core:$cameraxVersion")
    implementation("androidx.camera:camera-camera2:$cameraxVersion")
    implementation("androidx.camera:camera-lifecycle:$cameraxVersion")
    implementation("androidx.camera:camera-view:$cameraxVersion")
    implementation("com.google.zxing:core:3.5.3")

    testImplementation(libs.junit)
    androidTestImplementation(platform(libs.androidx.compose.bom))
    androidTestImplementation(libs.androidx.compose.ui.test.junit4)
    androidTestImplementation(libs.androidx.espresso.core)
    androidTestImplementation(libs.androidx.junit)
    debugImplementation(libs.androidx.compose.ui.test.manifest)
    debugImplementation(libs.androidx.compose.ui.tooling)
}
