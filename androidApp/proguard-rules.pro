# Keep rules for the release build (R8 is on: isMinifyEnabled + isShrinkResources).
# Libraries normally ship their own consumer rules; the entries below cover the
# reflective lookups they perform through generated code.

# kotlinx.serialization resolves serializers reflectively from companion objects.
-keepattributes *Annotation*, InnerClasses, Signature, Exceptions
-keep,includedescriptorclasses class com.prady.proxmie.**$$serializer { *; }
-keepclassmembers class com.prady.proxmie.** {
    *** Companion;
}
-keepclasseswithmembers class com.prady.proxmie.** {
    kotlinx.serialization.KSerializer serializer(...);
}
-keepclassmembers class kotlinx.serialization.json.** {
    *** Companion;
}
-keepclasseswithmembers class kotlinx.serialization.json.** {
    kotlinx.serialization.KSerializer serializer(...);
}

# Koin resolves definitions by type at runtime.
-keep class org.koin.** { *; }
-dontwarn org.koin.**

# SQLDelight generated queries are called by name through the driver.
-keep class app.cash.sqldelight.** { *; }
-dontwarn app.cash.sqldelight.**

# Room-generated databases (including WorkManager's WorkDatabase_Impl) are created
# reflectively by class name, so their constructors must survive shrinking.
-keep class * extends androidx.room.RoomDatabase { <init>(); }
-keepclassmembers class * extends androidx.room.RoomDatabase { <init>(); }
-keep @androidx.room.Entity class *
-dontwarn androidx.room.paging.**

# Compose preview/tooling classes are absent from release builds.
-dontwarn androidx.compose.ui.tooling.**
