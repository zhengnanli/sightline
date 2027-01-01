plugins {
    alias(libs.plugins.android.application)
    alias(libs.plugins.compose.compiler)
}

android {
    namespace = "io.github.zhengnanli.sightline"
    compileSdk { version = release(37) { minorApiLevel = 2 } }
    defaultConfig {
        applicationId = "io.github.zhengnanli.sightline"
        minSdk = 33
        targetSdk = 36
        versionCode = 3
        versionName = version.toString()
    }
    buildTypes {
        // For one's own phone: as fast as from a store, but with the key of the development tools
        release { signingConfig = signingConfigs.getByName("debug") }
    }
}

dependencies {
    implementation(project(":shared"))
    implementation(libs.androidx.activity.compose)
    implementation(libs.coroutines.core)
    implementation(libs.filekit)
}
