// The framework: PTP, what the app asks of a camera, and what the drivers share. It knows no brand
plugins { alias(libs.plugins.kotlin.multiplatform) }

kotlin {
    jvm() // Android takes this one, too
    iosArm64()
    iosSimulatorArm64()
    sourceSets.commonMain.dependencies {
        api(libs.coroutines.core)
        implementation(libs.ktor.network)
    }
}
