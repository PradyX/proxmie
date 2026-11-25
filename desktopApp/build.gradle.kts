import org.jetbrains.compose.desktop.application.dsl.TargetFormat
import org.jetbrains.kotlin.gradle.dsl.JvmTarget

plugins {
    alias(libs.plugins.kotlin.jvm)
    alias(libs.plugins.compose.multiplatform)
    alias(libs.plugins.compose.compiler)
}

val appVersionName = providers.gradleProperty("proxmie.versionName").get()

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
            packageVersion = appVersionName
            description = "Proxmie (desktop)"
            // The SQLDelight cache runs on the JDBC driver, which needs
            // java.sql in the jlink'd runtime image; without it the packaged
            // app crashes the moment it touches the database.
            modules("java.sql")
            vendor = "prady"
            macOS {
                bundleID = "com.prady.proxmie.desktop"
                // Brand icon for Finder, Notification settings and the dock at rest;
                // generated from the same vector tile the app draws at runtime.
                iconFile.set(project.file("icons/proxmie.icns"))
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
    // The menu bar panel draws with the shared Material 3 theme.
    implementation(compose.material3)
    // initKoinDesktop exposes KoinApplication — keep it on this module's classpath.
    implementation(libs.koin.core)
    // The menu bar panel talks to the macOS window server to keep itself from
    // activating the app when it is clicked.
    implementation(libs.jna)
}
