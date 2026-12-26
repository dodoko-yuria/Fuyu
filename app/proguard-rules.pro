# R8 rules for Sakura release builds.

# QuickJS JNI looks up classes by name; preserve these names.
-keep class com.dokar.quickjs.** { *; }
-keep class io.github.dokar3.quickjs.** { *; }
-dontwarn com.dokar.quickjs.**

# Optional dependencies unavailable on Android.
-dontwarn org.conscrypt.**
-dontwarn org.bouncycastle.**
-dontwarn org.openjsse.**
-dontwarn okhttp3.internal.platform.**
-dontwarn com.google.re2j.**

# WorkManager 2.10.5 / Room: generated database implementation is instantiated by reflection.
# Retain both database class names and no-arg constructors (R8 full mode).
-keep class * extends androidx.room.RoomDatabase {
    <init>();
}
-keep class androidx.work.impl.WorkDatabase_Impl {
    <init>();
}

# Input mergers and workers are reconstructed by class name from persisted WorkSpecs.
-keep class * extends androidx.work.InputMerger {
    <init>();
}
-keep class * extends androidx.work.ListenableWorker {
    <init>(android.content.Context, androidx.work.WorkerParameters);
}

# AndroidX Startup discovers the WorkManager initializer through manifest metadata.
-keep class androidx.work.WorkManagerInitializer {
    <init>();
}

# Sakura data is parsed through org.json; other classes can be optimized.
# Decode release stack traces with app/build/outputs/mapping/release/mapping.txt.
-keepattributes SourceFile,LineNumberTable
