// DeepSeek Assist: one-module Android build. Run ./build.sh (it calls Gradle and copies the
// APK to build/DeepSeekAssist.apk). Sources keep their original layout (src/, res/, assets/, jni/).
buildscript {
    dependencies {
        // AGP 9 has built-in Kotlin; this classpath entry pins its Kotlin compiler to 2.4.x.
        classpath("org.jetbrains.kotlin:kotlin-gradle-plugin:2.4.21")
    }
}

plugins {
    id("com.android.application") version "9.5.1"
}

android {
    namespace = "com.deepseek.assist"
    compileSdk = 36

    defaultConfig {
        applicationId = "com.deepseek.assist"
        minSdk = 26
        targetSdk = 36
        versionCode = 10
        versionName = "1.0.0"
        ndk { abiFilters += "arm64-v8a" }
    }

    sourceSets {
        getByName("main") {
            manifest.srcFile("AndroidManifest.xml")
            java.directories.apply { clear(); add("src") }
            kotlin.directories.apply { clear(); add("src") }
            res.directories.apply { clear(); add("res") }
            assets.directories.apply { clear(); add("assets") }
            jniLibs.directories.apply { clear(); add("jni") }
        }
    }

    // ./build.sh --for NAME signs with keys/NAME.keystore instead, so that person's copy has its own
    // SHA-1 and they can register it in their own Google Cloud project (Google Home APIs).
    val personKeystore = providers.gradleProperty("personKeystore").orNull
    val personAlias = providers.gradleProperty("personAlias").orNull
    signingConfigs {
        if (personKeystore != null && personAlias != null) {
            create("person") {
                storeFile = file(personKeystore)
                storePassword = "android"
                keyAlias = personAlias
                keyPassword = "android"
            }
        }
    }

    buildFeatures { buildConfig = true }

    buildTypes {
        getByName("debug") {
            // Signed with ~/.android/debug.keystore (or the person's key), not debuggable.
            isDebuggable = false
            isJniDebuggable = false
            val shared = personKeystore != null && personAlias != null
            if (shared) signingConfig = signingConfigs.getByName("person")
            // A shared copy (./build.sh --for NAME) has nothing tied to the owner: no adb test hooks,
            // no DeepSeek Harness login, and Google Home set up in the recipient's own Cloud project.
            buildConfigField("boolean", "OWNER_BUILD", if (shared) "false" else "true")
            buildConfigField("String", "COPY_NAME", "\"" + (if (shared) personAlias else "") + "\"")
        }
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }

    androidResources {
        // The speech models are memory-mapped from the APK, so they must stay uncompressed.
        noCompress += listOf("onnx")
    }

    packaging {
        jniLibs { useLegacyPackaging = true } // matches android:extractNativeLibs="true"
    }

    lint {
        abortOnError = false
        checkReleaseBuilds = false
    }
}

dependencies {
    implementation(files(
        "libs/vosk.jar",
        "libs/jna.jar",
        "libs/shizuku-api.jar",
        "libs/shizuku-provider.jar",
        "libs/shizuku-aidl.jar",
        "libs/sherpa-onnx.jar",
    ))
    implementation("org.jetbrains.kotlin:kotlin-stdlib:2.4.21") // sherpa-onnx is written in Kotlin
    implementation("org.jetbrains.kotlinx:kotlinx-coroutines-android:1.11.0")
    implementation("org.jetbrains.kotlinx:kotlinx-coroutines-play-services:1.11.0")

    // Google Home APIs: headless smart-home control (HomeApi.kt, HomeSetupActivity.kt).
    implementation("com.google.android.gms:play-services-home:17.1.0")
    implementation("com.google.android.gms:play-services-home-types:17.1.0")
    implementation("androidx.activity:activity-ktx:1.13.0")
    implementation("androidx.lifecycle:lifecycle-runtime-ktx:2.11.0")
}
