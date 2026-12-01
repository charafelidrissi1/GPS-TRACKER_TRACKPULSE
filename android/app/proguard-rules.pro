# TrackPulse release rules: R8 full mode is on (see gradle.properties).
# Keep everything the app touches via reflection below.

# Our models are parsed by Gson through Retrofit — keep fields + names.
-keep class com.trackpulse.app.data.** { *; }
-keepclassmembers class com.trackpulse.app.data.** { *; }

# Retrofit / OkHttp / Gson internals.
-keep class retrofit2.** { *; }
-keep interface retrofit2.** { *; }
-keep class com.google.gson.** { *; }
-keep class okhttp3.** { *; }
-keep interface okhttp3.** { *; }
-dontwarn okhttp3.**
-dontwarn okio.**

# Google Maps SDK + Compose wrapper (markers created via reflection).
-keep class com.google.android.gms.maps.** { *; }
-keep class com.google.maps.android.compose.** { *; }

# osmdroid creates overlays/tiles via reflection.
-keep class org.osmdroid.** { *; }
-dontwarn org.osmdroid.**

# DataStore / coroutines / lifecycle — keep signatures R8 might strip.
-keep class androidx.datastore.** { *; }
-keep class kotlinx.coroutines.** { *; }
