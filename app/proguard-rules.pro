# The native WebRTC library looks up Java callbacks and enums by name via JNI.
-keep class org.webrtc.** { *; }
-keep class org.jni_zero.** { *; }
# Upstream's optional class-loader override references a generated class absent
# from the Android AAR. The normal JniZero.init() path uses the app class loader.
-dontwarn org.jni_zero.JniZeroJni
