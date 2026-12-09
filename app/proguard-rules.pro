# NEMOTRADE AI ProGuard / R8 Keep Rules

# Preserve Firestore data models (toObject / PropertyName reflection)
-keepattributes Signature,InnerClasses,EnclosingMethod
-keepattributes SourceFile,LineNumberTable
-keep class com.example.data.model.** { *; }
-keepclassmembers class com.example.data.model.** { *; }

# Preserve Moshi & Retrofit API DTOs
-keep class com.example.data.remote.** { *; }
-keepclassmembers class com.example.data.remote.** { *; }
-keep @com.squareup.moshi.JsonClass class * { *; }

# Preserve Room entities and DAOs
-keep class com.example.data.local.** { *; }

# Preserve Firebase AI Logic & Kotlin Coroutines / Serialization metadata
-keep class com.google.firebase.ai.** { *; }
-keep class kotlinx.serialization.** { *; }
-dontwarn kotlinx.serialization.**
-dontwarn okhttp3.**
-dontwarn retrofit2.**
