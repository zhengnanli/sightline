plugins {
    alias(libs.plugins.kotlin.multiplatform)
    alias(libs.plugins.kotlin.serialization)
    alias(libs.plugins.compose)
    alias(libs.plugins.compose.compiler)
    alias(libs.plugins.android.library)
}

kotlin {
    android {
        namespace = "sightline.shared"
        compileSdk { version = release(37) { minorApiLevel = 2 } }
        minSdk = 33 // RuntimeShader
        androidResources { enable = true } // the collection of recipes
    }
    jvm() // Linux, macOS and Windows: for development, and for the tests against the software cameras in tools
    listOf(iosArm64(), iosSimulatorArm64()).forEach {
        it.binaries.framework {
            baseName = "Shared"
            isStatic = true
        }
    }

    compilerOptions { freeCompilerArgs.add("-Xexpect-actual-classes") }

    applyDefaultHierarchyTemplate {
        common {
            group("skia") { // Compose draws with Skia on the iPhone and on a computer
                withJvm()
                group("ios")
            }
        }
    }

    sourceSets {
        commonMain.dependencies {
            implementation(libs.compose.runtime)
            implementation(libs.compose.foundation)
            implementation(libs.compose.ui)
            implementation(libs.compose.resources)
            implementation(libs.coroutines.core)
            implementation(libs.serialization.json)
            implementation(libs.datetime)
            api(project(":camera"))
            implementation(project(":brands:nikon"))
            implementation(project(":brands:canon"))
            implementation(project(":brands:sony"))
            implementation(libs.filekit)
        }
        commonTest.dependencies { implementation(kotlin("test")) }
        androidMain.dependencies { implementation(libs.androidx.activity.compose) }
        jvmTest.configure { kotlin.srcDir(rootDir.resolve("tools/test")) } // starts the software cameras
        jvmTest.dependencies { implementation(libs.compose.ui.test) }
        jvmMain.dependencies {
            implementation(compose.desktop.currentOs)
            implementation(libs.coroutines.swing)
        }
    }
}

compose.resources { packageOfResClass = "sightline.resources" }

compose.desktop.application { mainClass = "sightline.MainKt" }

tasks.withType<Test> {
    maxParallelForks = 4
    systemProperty("root", rootDir.path)
    systemProperty("java.awt.headless", "true") // the screenshots need no display
}
