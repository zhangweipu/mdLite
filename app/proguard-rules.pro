# ============================================================
# Release (R8 full mode) 规则
# 依赖库自带的 consumer rules 已覆盖 Hilt / Compose / Retrofit / ML Kit 的大头，
# 这里只补项目自身需要的部分与可选依赖的告警消除。
# ============================================================

# 崩溃堆栈保留类名行号，SourceFile 统一改名避免泄露源码路径
-keepattributes SourceFile,LineNumberTable
-renamesourcefileattribute SourceFile
-keepattributes *Annotation*,Signature,InnerClasses,EnclosingMethod,Exceptions
-keepattributes RuntimeVisibleAnnotations,RuntimeVisibleParameterAnnotations

# ---- kotlinx.serialization ----
# @Serializable 类的 $$serializer 由编译插件生成，若被回收，
# JsonListStore 里的 xxx.serializer() 会在运行时抛 SerializationException。
-keepclasseswithmembers class com.example.mviapp.** {
    kotlinx.serialization.KSerializer serializer(...);
}
-keep,includedescriptorclasses class com.example.mviapp.**$$serializer { *; }
-keepclassmembers class com.example.mviapp.** {
    *** Companion;
    *** INSTANCE;
}
-dontnote kotlinx.serialization.**
-dontwarn kotlinx.serialization.**

# ---- Retrofit ----
# 接口方法注解与泛型签名决定请求怎么构造，不能裁
-keepclassmembers,allowshrinking,allowobfuscation,allowoptimization interface * {
    @retrofit2.http.* <methods>;
}

# ---- WebView 子类 ----
# 自定义 WebView 可能由系统按 (Context, AttributeSet) 反射构造
-keepclassmembers class * extends android.webkit.WebView {
    public <init>(android.content.Context);
    public <init>(android.content.Context, android.util.AttributeSet);
}

# ---- 可选平台依赖：库会探测这些类是否存在，缺失属正常情况 ----
-dontwarn javax.annotation.**
-dontwarn org.conscrypt.**
-dontwarn org.bouncycastle.**
-dontwarn org.openjsse.**
-dontwarn org.codehaus.mojo.animal_sniffer.IgnoreJRERequirement
-dontwarn java.lang.instrument.**

