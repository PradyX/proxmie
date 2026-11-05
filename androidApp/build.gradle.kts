// AGP 9 ships built-in Kotlin: no kotlin-android plugin. The compose
// compiler plugin hooks AGP's built-in Kotlin compilation.
plugins {
    alias(libs.plugins.android.application)
    alias(libs.plugins.compose.compiler)
}

val appVersionName = providers.gradleProperty("proxmie.versionName").get()
val appVersionCode = providers.gradleProperty("proxmie.versionCode").get().toInt()

android {
    namespace = "com.prady.proxmie"
    compileSdk = 37

    defaultConfig {
        applicationId = "com.prady.proxmie"
        minSdk = 24
        targetSdk = 35
        versionCode = appVersionCode
        versionName = appVersionName
    }

    buildTypes {
        release {
            isMinifyEnabled = false
            proguardFiles(
                getDefaultProguardFile("proguard-android-optimize.txt"),
                "proguard-rules.pro",
            )
        }
    }
    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_11
        targetCompatibility = JavaVersion.VERSION_11
    }
    buildFeatures {
        compose = true
    }
}

dependencies {
    implementation(project(":shared"))
    implementation(libs.androidx.core.ktx)
    implementation(libs.androidx.activity)
    implementation(libs.androidx.activity.compose)
    implementation(libs.compose.ui)
    debugImplementation(libs.compose.ui.tooling)
    implementation(libs.compose.ui.tooling.preview)
    implementation(libs.compose.material3)
    implementation(libs.koin.core)

    testImplementation(libs.junit)
}
