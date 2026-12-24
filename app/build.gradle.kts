plugins {
    id("com.android.application")
    id("com.chaquo.python")
}
android {
    namespace = "com.flickerflow.companion"
    compileSdk = 36
    defaultConfig {
        applicationId = "com.flickerflow.companion"
        minSdk = 24
        targetSdk = 35
        versionCode = 1
        versionName = "0.1.0"
        ndk { abiFilters += listOf("arm64-v8a", "x86_64") }
    }
    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
}
chaquopy {
    defaultConfig {
        version = "3.13"
        pip {
            options("--extra-index-url", "https://chaquo.com/pypi-13.1")
            install("aiohttp==3.10.10")
            install("opencync==0.8.0")
        }
    }
}