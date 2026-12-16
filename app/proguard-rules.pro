# Regras R8 / ProGuard — GTSTORE Cliente (Etapa 2)
-repackageclasses 'gt.o'
-allowaccessmodification
-optimizationpasses 3
-dontwarn okhttp3.**
-dontwarn okio.**
-dontwarn org.jsoup.**
-dontwarn fi.iki.elonen.**
-dontwarn javax.annotation.**
-dontwarn org.conscrypt.**
-dontwarn org.bouncycastle.**
-dontwarn org.openjsse.**

# Mantém Entry Points Android e FileProvider / Service / Activity / ViewModel
-keep public class * extends android.app.Activity
-keep public class * extends android.app.Service
-keep public class * extends androidx.core.content.FileProvider
-keep class com.gontijotech.gtstore.client.ui.MainActivity { *; }
-keep class com.gontijotech.gtstore.client.service.LocalBridgeService { *; }
-keep class com.gontijotech.gtstore.client.ui.StoreViewModel { <init>(...); }

# Remove logs de debug do Android em builds Release
-assumenosideeffects class android.util.Log {
    public static boolean isLoggable(java.lang.String, int);
    public static int v(...);
    public static int i(...);
    public static int w(...);
    public static int d(...);
}

# Coroutines & DataStore
-keepnames class kotlinx.coroutines.internal.MainDispatcherFactory {}
-keepnames class kotlinx.coroutines.CoroutineExceptionHandler {}
-keepclassmembers class kotlinx.coroutines.** { volatile <fields>; }

# OkHttp / Jsoup / NanoHTTPD
-keepattributes Signature,InnerClasses,EnclosingMethod,*Annotation*
-keep class fi.iki.elonen.** { *; }
-keep class org.jsoup.** { *; }
