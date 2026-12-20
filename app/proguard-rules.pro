# HyperVN R8 / ProGuard keep rules (v2.1.0)
-dontwarn org.bouncycastle.**
-dontwarn org.conscrypt.**
-dontwarn io.github.muntashirakon.adb.**
-dontwarn rikka.shizuku.**
-dontwarn javax.naming.**
-dontwarn java.lang.invoke.**

# Keep Shizuku AIDL & UserService
-keep class com.hypervi.app.shizuku.** { *; }
-keep interface com.hypervi.app.shizuku.** { *; }
-keep class rikka.shizuku.** { *; }
-keep class moe.shizuku.** { *; }

# Keep Built-in Wireless ADB (libadb-android + Conscrypt + BouncyCastle + Spake2 JNI)
-keep class io.github.muntashirakon.adb.** { *; }
-keep class io.github.muntashirakon.crypto.** { *; }
-keep class org.conscrypt.** { *; }
-keep class org.bouncycastle.jcajce.** { *; }
-keep class org.bouncycastle.jce.** { *; }
-keep class org.bouncycastle.operator.** { *; }
-keep class org.bouncycastle.cert.** { *; }
-keep class org.bouncycastle.asn1.** { *; }
-keep class org.bouncycastle.crypto.** { *; }
-keep class org.bouncycastle.math.** { *; }
-keep class org.bouncycastle.util.** { *; }
-keep class org.bouncycastle.x509.** { *; }
-keep class org.bouncycastle.pkix.** { *; }

# Keep dynamic launcher aliases, ADB helpers & BroadcastReceivers
-keep class com.hypervi.app.MainActivity { *; }
-keep class com.hypervi.app.adb.** { *; }
-keep class com.hypervi.app.protect.** { *; }
