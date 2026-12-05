# Keep JNI native methods and callback classes
-keepclasseswithmembernames class * {
    native <methods>;
}
-keep class com.localcodeagent.inference.LlamaBridge { *; }
-keep class com.localcodeagent.inference.TokenCallback { *; }
