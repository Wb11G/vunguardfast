-keepattributes *Annotation*
-keep class com.vendguard.sdk.model.** { *; }
-keep class com.vendguard.sdk.privileged.VendGuardPrivilegedServer {
    public static void main(java.lang.String[]);
}

