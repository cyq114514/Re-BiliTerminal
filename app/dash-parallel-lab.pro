# Release instrumentation uses reflection on Dalvik. Production variants do not use this file.
-keep class androidx.multidex.MultiDex { public static void installInstrumentation(android.content.Context, android.content.Context); }
-keep class okhttp3.** { *; }
-keep class okio.** { *; }
