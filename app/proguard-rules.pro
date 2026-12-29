# LiteRT 的原生代码按名称回调 Java 类，不能改名或裁掉
-keep class com.google.ai.edge.litertlm.** { *; }
-keep class com.google.ai.edge.litert.** { *; }
-keep class com.k2fsa.sherpa.onnx.** { *; }

# 已在依赖中排除的组件
-dontwarn com.google.android.**
-dontwarn androidx.work.**
