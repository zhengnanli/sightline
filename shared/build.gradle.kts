plugins {
    alias(libs.plugins.kotlin.multiplatform)
    alias(libs.plugins.kotlin.serialization)
    alias(libs.plugins.compose)
    alias(libs.plugins.compose.compiler)
    alias(libs.plugins.android.library)
}

/** Tells the app what it is. */
val writeBuild by tasks.registering {
    val version = version.toString()
    val commit = providers.exec {
        commandLine("git", "describe", "--always", "--dirty", "--abbrev=7", "--exclude=*")
        isIgnoreExitValue = true // the sources came without git
    }.standardOutput.asText.map { it.trim() }
    val folder = layout.buildDirectory.dir("generated/build")
    inputs.property("version", version)
    inputs.property("commit", commit)
    outputs.dir(folder)
    doLast {
        folder.get().file("Build.kt").asFile.writeText("package sightline\n\nconst val VERSION = \"$version\"\nconst val COMMIT = \"${commit.get()}\"\n")
    }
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
        commonMain.configure { kotlin.srcDir(writeBuild) }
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
    mustRunAfter(":brands:nikon:jvmTest", ":brands:canon:jvmTest", ":brands:sony:jvmTest") // those measure seconds with a real clock
    systemProperty("root", rootDir.path)
    systemProperty("java.awt.headless", "true") // the screenshots need no display
    testLogging { exceptionFormat = org.gradle.api.tasks.testing.logging.TestExceptionFormat.FULL } // GitHub keeps only the log
}
