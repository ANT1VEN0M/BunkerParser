import java.net.URL
import java.security.MessageDigest

plugins {
    alias(libs.plugins.android.application)
    alias(libs.plugins.kotlin.compose)
}

android {
    namespace = "com.bunker.parser"
    compileSdk = 37

    defaultConfig {
        applicationId = "com.bunker.parser"
        minSdk = 26
        targetSdk = 37
        versionCode = 16
        versionName = "1.3.3"

        testInstrumentationRunner = "androidx.test.runner.AndroidJUnitRunner"

        ndk {
            abiFilters.addAll(listOf("arm64-v8a", "armeabi-v7a", "x86_64"))
        }
    }

    val keystoreFile = file("${rootProject.projectDir}/keystore/bunker.jks")
    signingConfigs {
        create("release") {
            if (keystoreFile.exists()) {
                storeFile = keystoreFile
                storePassword = "bunkerparser"
                keyAlias = "bunkerparser"
                keyPassword = "bunkerparser"
            }
        }
    }

    buildTypes {
        release {
            isMinifyEnabled = false
            if (keystoreFile.exists()) {
                signingConfig = signingConfigs.getByName("release")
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

    kotlin {
        jvmToolchain(17)
    }

    buildFeatures {
        compose = true
        buildConfig = true
    }

    packaging {
        jniLibs {
            useLegacyPackaging = true
        }
        resources {
            excludes += "/META-INF/{AL2.0,LGPL2.1}"
        }
    }
}


// Pinned native Mihomo Android core. SHA-256 is checked before Gradle consumes the AAR.
val mihomoVersion = "0.3.14"
val mihomoAar = layout.projectDirectory.file("libs/libmihomo-android-v$mihomoVersion.aar")
val downloadMihomoAar = tasks.register("downloadMihomoAar") {
    outputs.file(mihomoAar)
    doLast {
        val target = mihomoAar.asFile
        if (!target.exists() || target.length() == 0L) {
            target.parentFile.mkdirs()
            val url = "https://github.com/oviron/libmihomo-android/releases/download/v$mihomoVersion/libmihomo-android-v$mihomoVersion.aar"
            URL(url).openStream().use { input ->
                target.outputStream().use { output -> input.copyTo(output) }
            }
        }
        val digest = MessageDigest.getInstance("SHA-256")
            .digest(target.readBytes()).joinToString("") { "%02x".format(it) }
        check(digest == "7c3a68a4ef9afcb5018e167dc70fba7485652d0a0e29ba006703cf00fed9e230") {
            "Mihomo AAR SHA-256 mismatch; refusing to build"
        }
    }
}

dependencies {
    implementation(fileTree(mapOf("dir" to "libs", "include" to listOf("libv2ray.aar", "*.jar"))))
    implementation(files(mihomoAar).builtBy(downloadMihomoAar))
    implementation(libs.androidx.core.ktx)
    implementation(libs.androidx.appcompat)
    implementation(platform(libs.androidx.compose.bom))
    implementation(libs.androidx.activity.compose)
    implementation(libs.androidx.compose.ui)
    implementation(libs.androidx.compose.foundation)
    implementation(libs.androidx.compose.material3)
    implementation(libs.androidx.compose.material.icons.extended)
    implementation(libs.androidx.compose.ui.tooling.preview)
    implementation(libs.lifecycle.runtime.compose)
    implementation(libs.lifecycle.viewmodel.ktx)
    implementation(libs.okhttp)
    implementation(libs.gson)
    implementation(libs.kotlinx.coroutines.android)
    implementation(libs.coil.compose)
}

// Ensure the verified native AAR exists before Android resolves the app dependencies.
tasks.named("preBuild") { dependsOn(downloadMihomoAar) }
