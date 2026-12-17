# Add project specific ProGuard rules here.
# You can control the set of applied configuration files using the
# proguardFiles setting in build.gradle.
#
# For more details, see
#   http://developer.android.com/guide/developing/tools/proguard.html

# If your project uses WebView with JS, uncomment the following
# and specify the fully qualified class name to the JavaScript interface
# class:
#-keepclassmembers class fqcn.of.javascript.interface.for.webview {
#   public *;
#}

# Uncomment this to preserve the line number information for
# debugging stack traces.
#-keepattributes SourceFile,LineNumberTable

# If you keep the line number information, uncomment this to
# hide the original source file name.
#-renamesourcefileattribute SourceFile

-keeppackagenames org.jsoup.nodes
-keep class com.RobinNotBad.BiliClient.** {*;}
-keep class tv.danmaku.ijk.media.** {*;}
-keep class com.netease.hearttouch.brotlij.** {*;}
-keep class master.flame.danmaku.** {*;}

# Conscrypt（老设备崩溃上报 TLS 回移，见 NetWorkUtil.applyCrashUploadTls）：
# JNI 静态注册的回调方法与反射入口不能被混淆/裁剪
-keep class org.conscrypt.** { *; }
-dontwarn org.conscrypt.**

-keepattributes *Annotation*
-keepclassmembers class * {
    @org.greenrobot.eventbus.Subscribe <methods>;
}
-keep enum org.greenrobot.eventbus.ThreadMode { *; }
# Only required if you use AsyncExecutor
-keepclassmembers class * extends org.greenrobot.eventbus.util.ThrowableFailureEvent {
    <init>(java.lang.Throwable);
}

# Gson
-keepattributes Signature
-keepattributes *Annotation*
-dontwarn sun.misc.**
-keep class com.google.gson.** { *; }
-keep class * extends com.google.gson.TypeAdapter
-keep class * implements com.google.gson.TypeAdapterFactory
-keep class * implements com.google.gson.JsonSerializer
-keep class * implements com.google.gson.JsonDeserializer

# 抛出异常时保留代码行号 
-keepattributes SourceFile,LineNumberTable

# 联动按键/快捷面板刷新：反射调用 SwipeRefreshLayout 的 OnRefreshListener.onRefresh()
# 以真正触发页面数据加载。保护字段名与接口方法不被 R8 改写/剥离。
-keep class androidx.swiperefreshlayout.widget.SwipeRefreshLayout {
    androidx.swiperefreshlayout.widget.SwipeRefreshLayout$OnRefreshListener mListener;
}
-keep interface androidx.swiperefreshlayout.widget.SwipeRefreshLayout$OnRefreshListener {
    void onRefresh();
}

# Reproducibility and release instrumentation: preserve IJK JNI, telemetry
# boundaries and the exact methods exercised by the same-cert test package.
-keep class tv.biliclassic.** { *; }
-keep class tv.danmaku.ijk.** { *; }
-keep class com.RobinNotBad.BiliClient.classic.** { *; }
-keep class com.RobinNotBad.BiliClient.activity.settings.ClassicDiagnosticsActivity { *; }
-keep class com.RobinNotBad.BiliClient.activity.video.JumpToPlayerActivity { *; }
-keep class com.RobinNotBad.BiliClient.model.PlayerData { *; }
-keep class com.RobinNotBad.BiliClient.api.PlayerApi { public static void startGettingUrl(com.RobinNotBad.BiliClient.model.PlayerData); }

# The same-signer release instrumentation uses the target APK's shared AndroidX
# tracing dependency. Keep its entry points in the minified target APK.
-keep class androidx.tracing.** { *; }

# The instrumented APK does not package dependencies already present on the
# target runtime classpath. Preserve its actual executable shared references
# after R8: AndroidX test storage/callbacks and its MockWebServer fixture.
-keep class kotlin.Lazy* { *; }
-keep class kotlin.Unit { *; }
-keep class kotlin.io.CloseableKt { *; }
-keep class kotlin.jvm.internal.StringCompanionObject { *; }
-keep class androidx.concurrent.futures.** { *; }
-keep interface com.google.common.util.concurrent.ListenableFuture { *; }
-keep class okhttp3.Headers$Builder { *; }
-keep class okhttp3.internal.Internal { *; }
-keep class okhttp3.internal.http.HttpMethod { *; }
-keep class okhttp3.internal.http2.ErrorCode { *; }
-keep class okhttp3.internal.http2.Settings { *; }
-keep class okhttp3.internal.ws.RealWebSocket$Streams { *; }
-keep class okhttp3.internal.ws.WebSocketProtocol { *; }
