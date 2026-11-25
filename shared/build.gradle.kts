import org.jetbrains.kotlin.gradle.dsl.JvmTarget

plugins {
    alias(libs.plugins.kotlin.multiplatform)
    alias(libs.plugins.android.kotlin.multiplatform.library)
    alias(libs.plugins.compose.multiplatform)
    alias(libs.plugins.compose.compiler)
    alias(libs.plugins.kotlin.serialization)
    alias(libs.plugins.sqldelight)
}

val appVersionName = providers.gradleProperty("proxmie.versionName").get()
val appVersionCode = providers.gradleProperty("proxmie.versionCode").get().toInt()
val generatedMetadataDir = layout.buildDirectory.dir("generated/proxmie/commonMain/kotlin")

// The application's own notice is the repository's LICENSE at the root; the
// rest are the third-party notices kept in LICENSES/.
val licenceSources = listOf(
    "LICENSE" to "proxmie",
    "LICENSES/apache-2.0.txt" to "apache",
    "LICENSES/lucide-isc.txt" to "lucide",
    "LICENSES/ofl-archivo.txt" to "oflArchivo",
    "LICENSES/ofl-bricolage-grotesque.txt" to "oflBricolage",
    "LICENSES/ofl-hanken-grotesk.txt" to "oflHanken",
    "LICENSES/ofl-ibm-plex-mono.txt" to "oflIbmPlexMono",
    "LICENSES/omarchy.txt" to "omarchy",
    "LICENSES/community-scripts.txt" to "communityScripts",
)

val generateMetadata = tasks.register("generateMetadata") {
    inputs.property("versionName", appVersionName)
    inputs.property("versionCode", appVersionCode)
    inputs.files(licenceSources.map { rootProject.layout.projectDirectory.file(it.first) })
    outputs.dir(generatedMetadataDir)
    doLast {
        val packageDir = generatedMetadataDir.get().asFile.resolve("com/prady/proxmie/domain/about")
        packageDir.mkdirs()
        packageDir.resolve("AppVersion.kt").writeText(
            """
            package com.prady.proxmie.domain.about

            /** Generated from gradle.properties; Android and desktop share this version. */
            object AppVersion {
                const val name: String = "$appVersionName"
                const val code: Int = $appVersionCode
            }
            """.trimIndent() + "\n",
        )
        val noticeTexts = licenceSources.joinToString("\n\n") { (file, property) ->
            val text = rootProject.file(file).readText()
                .replace("$", "\${'$'}")
                .replace("\"\"\"", "\\\"\\\"\\\"")
            "    val $property: String = \"\"\"$text\"\"\""
        }
        packageDir.resolve("LicenceTexts.kt").writeText(
            """
            package com.prady.proxmie.domain.about

            /** Generated from the LICENSES text files; do not edit. */
            internal object LicenceTexts {
            """.trimIndent() + "\n" + noticeTexts + "\n}\n",
        )
    }
}

kotlin {
    android {
        namespace = "com.prady.proxmie.shared"
        compileSdk = 37
        minSdk = 24
        compilerOptions {
            jvmTarget.set(JvmTarget.JVM_11)
        }
        // The Android-KMP plugin disables resource processing by default;
        // Compose Multiplatform resources (fonts and the icon catalog) need it.
        androidResources { enable = true }
    }

    // Desktop (macOS). Windows/Linux packaging works but must run on its own OS.
    jvm()

    listOf(iosArm64(), iosSimulatorArm64()).forEach { iosTarget ->
        iosTarget.binaries.framework {
            baseName = "shared"
            isStatic = true
        }
    }

    sourceSets {
        commonMain {
            kotlin.srcDir(generatedMetadataDir)
        }
        commonMain.dependencies {
            // Compose Multiplatform
            implementation(libs.compose.runtime)
            implementation(libs.compose.foundation)
            implementation(libs.compose.ui)
            implementation(libs.compose.ui.tooling.preview)
            implementation(libs.compose.material3)
            implementation(libs.compose.resources)

            // Navigation + ViewModels
            implementation(libs.nav.compose)
            implementation(libs.lifecycle.viewmodel)
            implementation(libs.lifecycle.runtime.compose)
            implementation(libs.lifecycle.viewmodel.compose)

            // Network
            implementation(libs.ktor.client.core)
            implementation(libs.ktor.client.websockets)
            implementation(libs.ktor.client.content.negotiation)
            implementation(libs.ktor.serialization.kotlinx.json)
            implementation(libs.ktor.client.logging)

            // DI
            implementation(libs.koin.core)
            implementation(libs.koin.core.viewmodel)
            implementation(libs.koin.compose)
            implementation(libs.koin.compose.viewmodel)

            // Database (offline cache)
            implementation(libs.sqldelight.runtime)

            // Session storage
            implementation(libs.datastore.core)
            implementation(libs.datastore.preferences.core)

            // Image loading
            implementation(libs.coil.compose)
            implementation(libs.coil.network.ktor3)

            // Async + serialization
            implementation(libs.kotlinx.coroutines.core)
            implementation(libs.kotlinx.serialization.json)
        }
        androidMain.dependencies {
            // Android Studio inspection only; ui-tooling has no iOS/JVM artifacts,
            // so it cannot live in commonMain.
            implementation(libs.compose.ui.tooling)
            implementation(libs.androidx.security.crypto)
            implementation(libs.androidx.work.runtime)
            // Google Play's in-app update service (release builds only; see PlayAppUpdateGateway).
            implementation(libs.play.app.update)
            implementation(libs.ktor.client.okhttp)
            implementation(libs.kotlinx.coroutines.android)
            implementation(libs.koin.android)
            implementation(libs.sqldelight.android.driver)
        }
        iosMain.dependencies {
            implementation(libs.ktor.client.darwin)
            implementation(libs.sqldelight.native.driver)
        }
        jvmMain.dependencies {
            implementation(libs.ktor.client.okhttp)
            implementation(libs.kotlinx.coroutines.swing)
            implementation(libs.sqldelight.jvm.driver)
        }
        jvmTest.dependencies {
            // The icon renderer needs Skiko's natives to rasterise in a plain test JVM.
            implementation(compose.desktop.currentOs)
        }
        commonTest.dependencies {
            implementation(kotlin("test"))
            implementation(libs.kotlinx.coroutines.test)
            implementation(libs.ktor.client.mock)
        }
    }
}

tasks.configureEach {
    if (name.startsWith("compile")) {
        dependsOn(generateMetadata)
    }
}

compose.resources {
    // Stable package for the generated `Res`, shared by every target.
    packageOfResClass = "com.prady.proxmie.resources"
}

sqldelight {
    databases {
        create("AppDatabase") {
            packageName.set("com.prady.proxmie.cache")
        }
    }
}
