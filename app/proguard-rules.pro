# Release shrinking rules. Most libraries ship their own (Room, WorkManager, OkHttp,
# kotlinx.serialization); these cover what this app does on top.

# kotlinx.serialization: keep the generated serializers of the app's @Serializable models
# (MVG, OSRM and Overpass responses, stored departure alerts).
-keepattributes *Annotation*, InnerClasses, Signature
-keepclassmembers @kotlinx.serialization.Serializable class de.mvvroute.app.** {
    *** Companion;
    *** INSTANCE;
    kotlinx.serialization.KSerializer serializer(...);
}
-keepclasseswithmembers class de.mvvroute.app.** {
    kotlinx.serialization.KSerializer serializer(...);
}
-keep,includedescriptorclasses class de.mvvroute.app.**$$serializer { *; }

# Room entities and DAOs are generated against by name.
-keep class de.mvvroute.app.data.db.** { *; }

# Classes the system creates by name from the manifest or WorkManager.
-keep class de.mvvroute.app.widget.RouteWidgetWorker { <init>(...); }

# osmdroid references optional classes it doesn't need on Android.
-dontwarn org.osmdroid.**
-keep class org.osmdroid.** { *; }

# OkHttp's optional TLS providers.
-dontwarn org.conscrypt.**
-dontwarn org.bouncycastle.**
-dontwarn org.openjsse.**
