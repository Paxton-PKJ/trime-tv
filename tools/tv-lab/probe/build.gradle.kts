// SPDX-License-Identifier: GPL-3.0-or-later
plugins {
    id("com.android.application") version "9.3.0"
}
android {
    namespace = "io.github.paxtonpkj.trime.tv.probe"
    compileSdk = 36
    buildToolsVersion = "36.0.0"
    defaultConfig {
        applicationId = "io.github.paxtonpkj.trime.tv.probe"
        minSdk = 21
        targetSdk = 29
        versionCode = 1
        versionName = "1.0"
    }
    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_11
        targetCompatibility = JavaVersion.VERSION_11
    }
}
