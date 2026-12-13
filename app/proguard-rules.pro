# Giữ các hàm @JavascriptInterface (EdgeBridge): WebView gọi chúng qua reflection theo tên.
-keepclassmembers class * {
    @android.webkit.JavascriptInterface <methods>;
}
-keepattributes *Annotation*

# Giữ số dòng để đọc được stack trace khi crash ở bản release.
-keepattributes SourceFile,LineNumberTable
-renamesourcefileattribute SourceFile

# Đăng nhập Google: Credential Manager và googleid nạp provider/parse token bằng reflection,
# R8 đổi tên hoặc cắt bỏ thì đăng nhập thất bại ở bản release.
-keep class androidx.credentials.** { *; }
-keep interface androidx.credentials.** { *; }
-keep class com.google.android.libraries.identity.googleid.** { *; }
-dontwarn androidx.credentials.**
-dontwarn com.google.android.libraries.identity.googleid.**

# WorkManager persists worker class names across app upgrades.
-keep class com.example.webedge.NotifyReleaseWorker {
    public <init>(android.content.Context, androidx.work.WorkerParameters);
}

# Room 2.6 resolves WorkDatabase_Impl by name and calls its no-argument constructor.
-keep class androidx.work.impl.WorkDatabase_Impl {
    public <init>();
}

-keep class com.example.webedge.NotifySyncWorker {
    public <init>(android.content.Context, androidx.work.WorkerParameters);
}

# ML Kit uses Firebase component discovery to instantiate registrars by name.
# R8 full mode can strip the no-arg constructors from older consumer rules.
-keep class * implements com.google.firebase.components.ComponentRegistrar {
    public <init>();
}
-keep,allowshrinking interface com.google.firebase.components.ComponentRegistrar

# Temporary Reader Immersive Lab 3: retain diagnostic entry points in minified release.
-keep class com.example.webedge.ReaderLabTrace { *; }
-keep class com.example.webedge.ReaderLabTrace$Companion { *; }
