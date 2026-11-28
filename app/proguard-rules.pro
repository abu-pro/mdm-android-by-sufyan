# rustls-platform-verifier Android component is only reached via JNI; keep it.
-keep, includedescriptorclasses class org.rustls.platformverifier.** { *; }
# JNI bridge entry points.
-keep class com.sufyan.mdmbridge.NativeBridge { *; }
