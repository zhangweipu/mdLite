import java.util.Properties

plugins {
    alias(libs.plugins.android.application)
    alias(libs.plugins.kotlin.android)
    alias(libs.plugins.kotlin.compose)
    alias(libs.plugins.kotlin.serialization)
    alias(libs.plugins.hilt.android)
    alias(libs.plugins.ksp)
}

// Release 签名信息来自仓库外的 keystore.properties（已加入 .gitignore）。
// 文件缺失时仍能正常 assembleRelease，只是产出未签名包——CI 用它校验 R8，
// 本地/CI 需要可安装的正包时按 keystore.properties.example 补齐即可。
val keystorePropertiesFile = rootProject.file("keystore.properties")
val keystoreProperties = Properties()
if (keystorePropertiesFile.isFile) {
    keystorePropertiesFile.inputStream().use { keystoreProperties.load(it) }
}
val releaseKeystoreReady = listOf(
    "storeFile", "storePassword", "keyAlias", "keyPassword",
).all { keystoreProperties.getProperty(it)?.isNotBlank() == true }

android {
    namespace = "com.example.mviapp"
    // SDK 版本集中在 gradle/libs.versions.toml 的 [versions]，升级只改一处
    compileSdk = libs.versions.compileSdk.get().toInt()

    defaultConfig {
        applicationId = "com.example.mviapp"
        minSdk = libs.versions.minSdk.get().toInt()
        targetSdk = libs.versions.targetSdk.get().toInt()
        versionCode = 2
        versionName = "V2.0"

        testInstrumentationRunner = "androidx.test.runner.AndroidJUnitRunner"
        vectorDrawables {
            useSupportLibrary = true
        }
    }

    signingConfigs {
        if (releaseKeystoreReady) {
            create("release") {
                storeFile = rootProject.file(keystoreProperties.getProperty("storeFile"))
                storePassword = keystoreProperties.getProperty("storePassword")
                keyAlias = keystoreProperties.getProperty("keyAlias")
                keyPassword = keystoreProperties.getProperty("keyPassword")
            }
        }
    }

    buildTypes {
        debug {
            // 与 release 共用 applicationId，方便同机安装调试包
            isMinifyEnabled = false
            // 真机回归时用 -PverifySuffix=true 生成独立包名，避免覆盖设备上已装的旧签名包
            if (providers.gradleProperty("verifySuffix").orNull == "true") {
                applicationIdSuffix = ".verify"
            }
        }
        release {
            // R8：代码压缩 + 资源收缩。规则见 app/proguard-rules.pro
            isMinifyEnabled = true
            isShrinkResources = true
            proguardFiles(
                getDefaultProguardFile("proguard-android-optimize.txt"),
                "proguard-rules.pro",
            )
            signingConfigs.findByName("release")?.let { signingConfig = it }
        }
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }

    kotlinOptions {
        jvmTarget = "17"
    }

    // lintVital 会在 assembleRelease 里拉起额外依赖并让离线构建失败，
    // 发布检查统一交给 CI 的 :app:lintDebug（见 .github/workflows/android.yml）。
    lint {
        checkReleaseBuilds = false
        abortOnError = true
        // SDK 版本策略由 gradle/libs.versions.toml 统一控制，
        // 版本提示类规则不参与 CI 判定，避免与升级节奏耦合。
        disable += "OldTargetApi"
        disable += "ExpiredTargetSdkVersion"
    }

    buildFeatures {
        compose = true
    }

    applicationVariants.all {
        outputs.all {
            val apk = this as com.android.build.gradle.internal.api.ApkVariantOutputImpl
            apk.outputFileName = "MviApp-${defaultConfig.versionName}-${defaultConfig.versionCode}-${name}.apk"
        }
    }
}

dependencies {
    // AndroidX Core
    implementation(libs.androidx.core.ktx)
    implementation(libs.androidx.activity.compose)

    // Compose
    implementation(platform(libs.androidx.compose.bom))
    implementation(libs.androidx.ui)
    implementation(libs.androidx.ui.graphics)
    implementation(libs.androidx.ui.tooling.preview)
    implementation(libs.androidx.material3)
    implementation(libs.androidx.material.icons.extended)
    debugImplementation(libs.androidx.ui.tooling)

    // Lifecycle
    implementation(libs.androidx.lifecycle.runtime.ktx)
    implementation(libs.androidx.lifecycle.viewmodel.compose)
    implementation(libs.androidx.lifecycle.runtime.compose)

    // Navigation
    implementation(libs.androidx.navigation.compose)

    // Hilt
    implementation(libs.hilt.android)
    ksp(libs.hilt.compiler)
    implementation(libs.androidx.hilt.navigation.compose)

    // Coroutines
    implementation(libs.kotlinx.coroutines.android)

    // Serialization
    implementation(libs.kotlinx.serialization.json)

    // Network
    implementation(libs.retrofit.core)
    implementation(libs.retrofit.kotlinx.serialization)
    implementation(libs.okhttp)
    implementation(libs.okhttp.logging)

    // ML Kit 二维码扫描
    implementation(libs.mlkit.barcode.scanning)

    // Testing
    testImplementation(libs.junit)
    testImplementation(libs.kotlinx.coroutines.test)
    androidTestImplementation(libs.androidx.junit)
    androidTestImplementation(libs.androidx.espresso.core)
    androidTestImplementation(platform(libs.androidx.compose.bom))
    androidTestImplementation(libs.androidx.ui.test.junit4)
    debugImplementation(libs.androidx.ui.test.manifest)
}
