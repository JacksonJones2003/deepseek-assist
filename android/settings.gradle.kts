pluginManagement {
    repositories {
        google()
        mavenCentral()
        gradlePluginPortal()
    }
}

dependencyResolutionManagement {
    repositories {
        google()
        mavenCentral()
        // Google Home APIs SDK (not on public Maven; copied from home.android.sdk_1_11_1.zip).
        maven { url = uri("libs/home-sdk-repo") }
    }
}

rootProject.name = "DeepSeekAssist"
