# Kaktarua WeatherBird — Production R8 / ProGuard Rules
# Preserves Firestore POJOs, Gson/Retrofit models, Room entities, OSMDroid, Glide,
# Credential Manager, Firebase SDKs, ViewBinding, and Home-Screen Widgets cleanly.

-keepattributes SourceFile,LineNumberTable
-keepattributes Signature,InnerClasses,EnclosingMethod
-keepattributes *Annotation*

# App Models (Firestore toObject(), Gson serialization, Serializable Intent extras)
-keep class com.example.data.model.** { *; }
-keep class com.example.data.remote.** { *; }
-keep class com.example.data.local.** { *; }
-keep class com.example.data.ai.** { *; }

# Keep Home-Screen Widgets & BroadcastReceivers & Services
-keep class com.example.widget.** { *; }
-keep class com.example.notifications.** { *; }

# ViewBinding classes
-keep class com.example.databinding.** { *; }

# Gson TypeTokens & Reflection
-keep class com.google.gson.reflect.TypeToken { *; }
-keep class * extends com.google.gson.reflect.TypeToken
-keepclassmembers class * {
    @com.google.gson.annotations.SerializedName <fields>;
}

# Retrofit / OkHttp
-keepattributes RuntimeVisibleAnnotations, RuntimeVisibleParameterAnnotations
-keepclassmembers,allowshrinking,allowobfuscation interface * {
    @retrofit2.http.* <methods>;
}
-dontwarn org.codehaus.mojo.animal_sniffer.IgnoreJRERequirement
-dontwarn javax.annotation.**
-dontwarn kotlin.Unit
-dontwarn retrofit2.KotlinExtensions
-dontwarn okhttp3.**
-dontwarn okio.**

# Firebase Firestore / Auth / Messaging / AppCheck / AI Logic
-keepclassmembers class * {
    @com.google.firebase.firestore.DocumentId <fields>;
    @com.google.firebase.firestore.ServerTimestamp <fields>;
    @com.google.firebase.firestore.PropertyName <fields>;
    @com.google.firebase.firestore.PropertyName <methods>;
}
-keep class com.google.firebase.** { *; }
-dontwarn com.google.firebase.**

# OSMDroid map tiles & overlays
-keep class org.osmdroid.** { *; }
-dontwarn org.osmdroid.**

# Glide
-keep public class * implements com.bumptech.glide.module.GlideModule
-keep class * extends com.bumptech.glide.module.AppGlideModule {
    <init>(...);
}
-keep public enum com.bumptech.glide.load.ImageHeaderParser$** {
    **[] $VALUES;
    public *;
}

# Jetpack Credential Manager & Google Identity
-keep class androidx.credentials.** { *; }
-keep class com.google.android.libraries.identity.googleid.** { *; }
-dontwarn androidx.credentials.**
-dontwarn com.google.android.libraries.identity.googleid.**

# Reactive Streams (used by Firebase AI Logic)
-keep class org.reactivestreams.** { *; }
-dontwarn org.reactivestreams.**
