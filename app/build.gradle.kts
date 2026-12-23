import java.util.Properties

plugins {
    alias(libs.plugins.android.application)
    alias(libs.plugins.kotlin.compose)
    alias(libs.plugins.kotlin.serialization)
}

// Release signing is read from keystore.properties (never committed). See README.
val signing = Properties().apply {
    rootProject.file("keystore.properties").takeIf { it.exists() }?.inputStream()?.use(::load)
}

// Updates come from this GitHub repository. GitHub Actions fills it in by itself. Empty builds an app without internet access.
val updateRepo = (providers.gradleProperty("bettercam.updateRepo").orNull?.takeIf { it.isNotBlank() }
    ?: providers.environmentVariable("GITHUB_REPOSITORY").orNull).orEmpty().trim()
require(updateRepo.isEmpty() || Regex("[\\w.-]+/[\\w.-]+").matches(updateRepo)) { "bettercam.updateRepo must look like owner/name" }
val appVersion = providers.gradleProperty("bettercam.version").get()

android {
    namespace = "com.bettercam.app"
    compileSdk { version = release(37) { minorApiLevel = 1 } }

    defaultConfig {
        applicationId = "com.bettercam.app"
        minSdk = 26
        targetSdk = 37
        // 1.2.3 becomes 10203, so every release counts up by itself.
        versionCode = appVersion.split('.').map(String::toInt).let { (major, minor, patch) -> major * 10000 + minor * 100 + patch }
        versionName = appVersion
        buildConfigField("String", "UPDATE_REPO", "\"$updateRepo\"")
        buildConfigField("String", "UPDATE_API", "\"${providers.gradleProperty("bettercam.updateApi").getOrElse("https://api.github.com")}\"")
    }

    signingConfigs {
        if (signing.isNotEmpty()) create("release") {
            storeFile = rootProject.file(signing.getProperty("storeFile"))
            storePassword = signing.getProperty("storePassword")
            keyAlias = signing.getProperty("keyAlias")
            keyPassword = signing.getProperty("keyPassword")
        }
    }

    buildTypes {
        debug { applicationIdSuffix = ".debug" }
        release {
            isMinifyEnabled = true
            isShrinkResources = true
            proguardFiles(getDefaultProguardFile("proguard-android-optimize.txt"), "proguard-rules.pro")
            // Without a private key the build still installs, but it is not fit for a store.
            signingConfig = signingConfigs.findByName("release") ?: signingConfigs.getByName("debug")
        }
    }

    // One small APK per CPU type, plus a universal one that runs everywhere.
    splits {
        abi {
            isEnable = true
            reset()
            include("arm64-v8a", "armeabi-v7a", "x86_64")
            isUniversalApk = true
        }
    }

    // The internet permission is only there when there is something to ask for.
    for (type in listOf("debug", "release")) sourceSets.getByName(type).manifest.srcFile("src/${if (updateRepo.isEmpty()) "offline" else "ota"}/AndroidManifest.xml")

    buildFeatures {
        compose = true
        buildConfig = true
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }

    androidResources { generateLocaleConfig = true }

    packaging { resources.excludes += "/META-INF/{AL2.0,LGPL2.1}" }

    lint {
        warningsAsErrors = false
        abortOnError = true
    }
}

kotlin {
    compilerOptions {
        jvmTarget.set(org.jetbrains.kotlin.gradle.dsl.JvmTarget.JVM_17)
        optIn.addAll(
            "androidx.compose.foundation.ExperimentalFoundationApi",
            "androidx.compose.foundation.layout.ExperimentalLayoutApi",
        )
    }
}

dependencies {
    implementation(project(":imaging"))
    implementation(libs.core.ktx)
    implementation(libs.activity.compose)
    implementation(libs.lifecycle.runtime.compose)
    implementation(libs.lifecycle.viewmodel.compose)
    implementation(platform(libs.compose.bom))
    implementation(libs.compose.ui)
    implementation(libs.compose.foundation)
    implementation(libs.compose.animation)
    implementation(libs.camera.core)
    implementation(libs.camera.camera2)
    implementation(libs.camera.lifecycle)
    implementation(libs.camera.video)
    implementation(libs.camera.view)
    implementation(libs.media3.exoplayer)
    implementation(libs.media3.effect)
    implementation(libs.media3.transformer)
    implementation(libs.exifinterface)
    implementation(libs.coroutines.android)
    implementation(libs.zxing.core)
    implementation(libs.mlkit.selfie)
    testImplementation(libs.junit)
}
