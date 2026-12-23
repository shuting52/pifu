# 淑婷制作机 release keep rules (isMinifyEnabled is currently false; these are
# here so a future R8-enabled release does not strip reflection targets).

# --- AndroidX Security / Tink (EncryptedSharedPreferences, MasterKey) ---
-keep class androidx.security.crypto.** { *; }
-keep class com.google.crypto.tink.** { *; }
-dontwarn com.google.crypto.tink.**
-dontwarn com.google.errorprone.annotations.**
-dontwarn javax.annotation.**

# --- OkHttp / Okio ---
-dontwarn okhttp3.**
-dontwarn okio.**
-dontwarn org.conscrypt.**
-dontwarn org.bouncycastle.**
-dontwarn org.openjsse.**

# --- Kotlin coroutines ---
-keepclassmembers class kotlinx.coroutines.** { volatile <fields>; }
-keep class kotlinx.coroutines.android.** { *; }

# --- Application / Activity / lifecycle entry points ---
-keep class shuting.top.pifu.PifuApp { *; }
-keep class shuting.top.pifu.MainActivity { *; }
-keep class shuting.top.pifu.platform.NativeMuseAuthActivity { *; }
-keep class shuting.top.pifu.CrashGuard { *; }
