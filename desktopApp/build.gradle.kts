import org.jetbrains.compose.desktop.application.dsl.TargetFormat
import org.jetbrains.kotlin.gradle.dsl.JvmTarget

plugins {
    alias(libs.plugins.kotlin.jvm)
    alias(libs.plugins.compose.multiplatform)
    alias(libs.plugins.compose.compiler)
}

kotlin {
    compilerOptions {
        jvmTarget.set(JvmTarget.JVM_17)
    }
}

// Match Kotlin's target so the JVM-target validation passes (Gradle runs on 21).
java {
    sourceCompatibility = JavaVersion.VERSION_17
    targetCompatibility = JavaVersion.VERSION_17
}

compose.desktop {
    application {
        mainClass = "com.prady.proxmie.MainKt"
        nativeDistributions {
            // Each OS packages on its own machine; *ForCurrentOS tasks pick the right one.
            targetFormats(TargetFormat.Dmg, TargetFormat.Msi, TargetFormat.Deb)
            packageName = "Proxmie"
            packageVersion = "1.0.0"
            description = "App Base template (desktop)"
            vendor = "prady"
            macOS {
                bundleID = "com.prady.proxmie.desktop"
            }
            windows {
                // Requires WiX Toolset 3.x on the Windows build machine.
                menuGroup = "Proxmie"
            }
            linux {
                // Requires fakeroot on the Linux build machine.
            }
        }
    }
}

dependencies {
    implementation(project(":shared"))
    implementation(compose.desktop.currentOs)
    // initKoinDesktop exposes KoinApplication — keep it on this module's classpath.
    implementation(libs.koin.core)
}
