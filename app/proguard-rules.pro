# 默认使用 proguard-android-optimize.txt；这里只放项目级补充规则。
# PDFBox 的 JPEG2000 解码器是可选依赖，Android 构建不引入。
-dontwarn com.gemalto.jp2.**

# Jakarta Mail / Angus Mail 的 Provider 表用类名字符串做反射加载
# （Session.getStore("imaps") -> Class.forName("org.eclipse.angus.mail.imap.IMAPSSLStore")）。
# R8 把这些类改名后字符串不会跟着变，release 包会在 getStore 阶段直接失败，debug 正常。
-keep class jakarta.mail.** { *; }
-keep class jakarta.activation.** { *; }
-keep class org.eclipse.angus.mail.** { *; }

# Angus 里引用了桌面 JDK / 可选的 SASL / GraalVM 入口，Android 上不存在，只忽略告警。
-dontwarn java.awt.**
-dontwarn javax.security.auth.callback.**
-dontwarn javax.security.sasl.**
-dontwarn org.graalvm.**
