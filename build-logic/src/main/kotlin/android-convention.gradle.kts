plugins {
    id("com.android.library")
}

// Android SDK levels of the keymap runtime. The library supports Android and
// JVM Desktop only, so a single API level pair is enough for every module.
android {
    compileSdk = 36

    defaultConfig {
        minSdk = 24
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
}
