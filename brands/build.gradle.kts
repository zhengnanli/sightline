// Each folder here is the driver of one brand. It sees the framework, but neither the app nor another brand
plugins { alias(libs.plugins.kotlin.multiplatform) apply false }

subprojects {
    apply(plugin = "org.jetbrains.kotlin.multiplatform")
    configure<org.jetbrains.kotlin.gradle.dsl.KotlinMultiplatformExtension> {
        jvm() // Android takes this one, too
        iosArm64()
        iosSimulatorArm64()
        sourceSets.commonMain.dependencies { api(project(":camera")) }
        sourceSets.commonTest.dependencies {
            implementation(kotlin("test"))
            implementation(rootProject.libs.coroutines.test)
        }
        sourceSets.jvmTest.configure { kotlin.srcDir(rootDir.resolve("tools/test")) } // starts the software cameras
    }
    tasks.withType<Test> {
        systemProperty("root", rootDir.path)
        testLogging { exceptionFormat = org.gradle.api.tasks.testing.logging.TestExceptionFormat.FULL } // GitHub keeps only the log
    }
}
