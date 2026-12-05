# ---- SBT release rules ----
# Keep line numbers for readable crash reports; hide the original file names.
-keepattributes SourceFile,LineNumberTable,Signature,*Annotation*,InnerClasses,EnclosingMethod
-renamesourcefileattribute SourceFile

# Firestore / RTDB: the app maps documents field-by-field (data/mappers), but keep the domain and Room models
# intact in case any is serialised reflectively (toObject/getValue) and to keep stack traces meaningful.
-keep class com.schoolbustracker.icc.domain.models.** { *; }
-keep class com.schoolbustracker.icc.data.local.** { *; }
-keepclassmembers class * {
    @com.google.firebase.firestore.PropertyName <fields>;
    @com.google.firebase.firestore.PropertyName <methods>;
    @com.google.firebase.database.PropertyName <fields>;
    @com.google.firebase.database.PropertyName <methods>;
}
-keepclassmembers class * {
    @com.google.firebase.firestore.Exclude *;
    @com.google.firebase.database.Exclude *;
}

# Navigation instantiates fragments by class name from the nav graphs.
-keepnames class * extends androidx.fragment.app.Fragment

# WorkManager workers are created by class name.
-keep class * extends androidx.work.ListenableWorker { <init>(android.content.Context, androidx.work.WorkerParameters); }

# Credential Manager + Sign in with Google.
-if class androidx.credentials.CredentialManager
-keep class androidx.credentials.playservices.** { *; }
-keep class androidx.credentials.** { *; }
-keep class com.google.android.libraries.identity.googleid.** { *; }
-dontwarn androidx.credentials.**
-dontwarn com.google.android.libraries.identity.googleid.**

# Google Maps / Play services location.
-keep class com.google.android.gms.maps.** { *; }
-keep interface com.google.android.gms.maps.** { *; }
-dontwarn com.google.android.gms.**

# Coroutines / Kotlin metadata.
-dontwarn kotlinx.coroutines.**
-keepclassmembers class kotlinx.coroutines.** { volatile <fields>; }
