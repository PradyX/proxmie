package com.prady.proxmie.domain.about

/**
 * The build the running app reports. Android's versionName/versionCode, the
 * desktop packageVersion and this value all come from the same Gradle
 * properties, so the About page cannot drift from the packaged build.
 */
data class AppBuild(
    val versionName: String,
    val buildNumber: Int,
) {
    val versionLine: String get() = "Version $versionName · build $buildNumber"

    /** Desktop packaging uses the version name; there is no separate desktop build number. */
    val packageVersionLine: String get() = "Desktop package $versionName"
}

val currentAppBuild: AppBuild get() = AppBuild(AppVersion.name, AppVersion.code)
