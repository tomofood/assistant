# 默认使用 proguard-android-optimize.txt；这里只放项目级补充规则。
# PDFBox 的 JPEG2000 解码器是可选依赖，Android 构建不引入。
-dontwarn com.gemalto.jp2.**
