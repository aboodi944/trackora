# Trackora Release Keep Rules
-keep @com.getcapacitor.annotation.CapacitorPlugin public class * {
    @com.getcapacitor.annotation.PluginMethod public <methods>;
}
-keep class com.trackora.itassets.** { *; }

# Android Credential Manager & Google Identity
-keep class androidx.credentials.** { *; }
-keep class * extends androidx.credentials.CredentialProvider
-keep class com.google.android.libraries.identity.googleid.** { *; }

# Keep source file names and line numbers for readable stack traces
-keepattributes SourceFile,LineNumberTable
