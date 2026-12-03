# Keep line numbers & source file names for crash diagnostics
-keepattributes SourceFile,LineNumberTable
-renamesourcefileattribute SourceFile

# Native JNI bridge methods (Retrofit 2.12, Room 2.7, Moshi 1.15, Coroutines, and WorkManager
# ship their own embedded consumer R8 rules and do not need manual keeps here)
-keepclasseswithmembernames,includedescriptorclasses class * {
    native <methods>;
}

# Fallback reflection constructor for CoroutineWorkers if instantiated without custom WorkerFactory
-keepclassmembers class * extends androidx.work.CoroutineWorker {
    public <init>(android.content.Context, androidx.work.WorkerParameters);
}
