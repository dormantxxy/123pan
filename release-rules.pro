# ============================================================================
# PanNative 正式版 2.0 — R8 混淆规则（release-rules.pro）
# ----------------------------------------------------------------------------
# 策略：
#   · 只混淆/压缩我方代码（com.pan.mobile.**）；
#   · 第三方库整体保留原样（库内存在 XML 按类名实例化、ServiceLoader、
#     反射等用法，手工流水线不引入资源/库收缩风险）；
#   · 我方必须保留：Manifest 组件类名（Notify.kt 里还有按字符串构造的
#     "com.pan.mobile.MainActivity"）、JNI 契约（libpansec.so 用
#     FindClass / GetMethodID / RegisterNatives 全按名字访问 BaiduPan）、
#     WebView JS 注入方法（@JavascriptInterface）。
# ============================================================================

# ---- 0) 基础 ----
-dontwarn **
-keepattributes *Annotation*,Signature,InnerClasses,EnclosingMethod,Exceptions
-keepattributes SourceFile,LineNumberTable
-renamesourcefileattribute SourceFile

# ---- 1) 第三方库整体保留（类名 + 成员都不动）----
# 1.1 通用取反规则：除 com.pan.mobile.** 外全部保留
-keep class !com.pan.mobile.**, ** { *; }
# 1.2 显式列表兜底（防止取反写法行为差异导致库被改名）
-keep class androidx.** { *; }
-keep class android.support.** { *; }
-keep class com.google.** { *; }
-keep class com.example.** { *; }
-keep class kotlin.** { *; }
-keep class kotlinx.** { *; }
-keep class org.jetbrains.** { *; }
-keep class org.intellij.** { *; }
-keep class jxl.** { *; }
-keep class _COROUTINE.** { *; }

# ---- 2) 组件类名保留（AndroidManifest / Intent(Class) / setClassName 按名引用）----
-keep public class * extends android.app.Activity { public <init>(...); }
-keep public class * extends android.app.Application { public <init>(...); }
-keep public class * extends android.app.Service { public <init>(...); }
-keep public class * extends android.content.ContentProvider { public <init>(...); }
-keep public class * extends android.content.BroadcastReceiver { public <init>(...); }
-keep public class * extends android.app.backup.BackupAgentHelper { public <init>(...); }
# 自定义 View 从 XML 实例化（防御性，含 android:onClick 场景）
-keepclasseswithmembers class * {
    public <init>(android.content.Context, android.util.AttributeSet);
}
-keepclasseswithmembers class * {
    public <init>(android.content.Context, android.util.AttributeSet, int);
}
-keepclassmembers class * extends android.app.Activity { public void *(android.view.View); }

# ---- 3) JNI 契约（libpansec.so：按名字 FindClass / GetMethodID / RegisterNatives）----
-keep class com.pan.mobile.net.BaiduPan { *; }
-keepclasseswithmembernames class * { native <methods>; }

# ---- 4) WebView 注入接口（验证码网页按方法名调用 NativeCaptchaBridge.dispatch）----
-keepclassmembers class * { @android.webkit.JavascriptInterface <methods>; }

# ---- 5) Android 惯例 ----
-keepclassmembers enum * {
    public static **[] values();
    public static ** valueOf(java.lang.String);
}
-keep class * implements android.os.Parcelable {
    public static final android.os.Parcelable$Creator *;
}
-keepclassmembers class * implements java.io.Serializable {
    private static final java.io.ObjectStreamField[] serialPersistentFields;
    private void writeObject(java.io.ObjectOutputStream);
    private void readObject(java.io.ObjectInputStream);
    java.lang.Object writeReplace();
    java.lang.Object readResolve();
}
