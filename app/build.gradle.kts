plugins {
    alias(libs.plugins.android.application)
    alias(libs.plugins.compose.compiler)
    alias(libs.plugins.kotlin.serialization)
}

fun escapeBuildConfigString(value: String): String =
    value.replace("\\", "\\\\").replace("\"", "\\\"")

val workerBaseUrl = (project.findProperty("GATOLANA_WORKER_BASE_URL") as String?)
    ?.takeIf { it.isNotBlank() }
    ?: System.getenv("GATOLANA_WORKER_BASE_URL")?.takeIf { it.isNotBlank() }
    ?: "https://gatolana-worker.hiehie3829.workers.dev"

val devnetRpcUrl = (project.findProperty("GATOLANA_DEVNET_RPC_URL") as String?)
    ?.takeIf { it.isNotBlank() }
    ?: "https://api.devnet.solana.com"

val mainnetRpcUrl = (project.findProperty("GATOLANA_MAINNET_RPC_URL") as String?)
    ?.takeIf { it.isNotBlank() }
    ?: "https://api.mainnet-beta.solana.com"

val dappIdentityUri = (project.findProperty("GATOLANA_IDENTITY_URI") as String?)
    ?.takeIf { it.isNotBlank() }
    ?: workerBaseUrl

val enableAbiSplits = (project.findProperty("enableAbiSplits") as String?)?.toBoolean() == true

val releaseKeystorePath = (project.findProperty("GATOLANA_KEYSTORE_PATH") as String?)
    ?.takeIf { it.isNotBlank() }
    ?: System.getenv("GATOLANA_KEYSTORE_PATH")?.takeIf { it.isNotBlank() }

android {
    namespace = "app.gatolana.mobile"
    compileSdk = 37

    defaultConfig {
        applicationId = "app.gatolana.mobile"
        minSdk = 26
        targetSdk = 35
        versionCode = 1
        versionName = "0.1.0"

        testInstrumentationRunner = "androidx.test.runner.AndroidJUnitRunner"

        val escapedWorkerUrl = escapeBuildConfigString(workerBaseUrl.trimEnd('/'))
        val escapedDevnetRpc = escapeBuildConfigString(devnetRpcUrl.trimEnd('/'))
        val escapedMainnetRpc = escapeBuildConfigString(mainnetRpcUrl.trimEnd('/'))
        val escapedIdentityUri = escapeBuildConfigString(dappIdentityUri.trimEnd('/'))

        buildConfigField("String", "GATOLANA_WORKER_BASE_URL", "\"$escapedWorkerUrl\"")
        buildConfigField("String", "WORKER_BASE_URL", "\"$escapedWorkerUrl\"")
        buildConfigField("String", "SOLANA_DEVNET_RPC_URL", "\"$escapedDevnetRpc\"")
        buildConfigField("String", "SOLANA_MAINNET_RPC_URL", "\"$escapedMainnetRpc\"")
        buildConfigField("String", "DAPP_IDENTITY_URI", "\"$escapedIdentityUri\"")
    }

    if (releaseKeystorePath != null) {
        signingConfigs {
            create("release") {
                storeFile = file(releaseKeystorePath)
                storePassword = (project.findProperty("GATOLANA_KEYSTORE_PASSWORD") as String?)
                    ?: System.getenv("GATOLANA_KEYSTORE_PASSWORD")
                    ?: ""
                keyAlias = (project.findProperty("GATOLANA_KEY_ALIAS") as String?)
                    ?: System.getenv("GATOLANA_KEY_ALIAS")
                    ?: ""
                keyPassword = (project.findProperty("GATOLANA_KEY_PASSWORD") as String?)
                    ?: System.getenv("GATOLANA_KEY_PASSWORD")
                    ?: ""
            }
        }
    }

    buildTypes {
        release {
            isMinifyEnabled = true
            isShrinkResources = true
            if (releaseKeystorePath != null) {
                signingConfig = signingConfigs.getByName("release")
            }
            proguardFiles(
                getDefaultProguardFile("proguard-android-optimize.txt"),
                "proguard-rules.pro"
            )
        }
    }

    if (enableAbiSplits) {
        splits {
            abi {
                isEnable = true
                reset()
                include("arm64-v8a", "x86_64")
                isUniversalApk = false
            }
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
    implementation(libs.androidx.lifecycle.runtime.compose)
    implementation(libs.androidx.lifecycle.runtime.ktx)
    implementation(libs.androidx.lifecycle.viewmodel.compose)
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
