# FreeNovelReader

无广告 Android 小说阅读器（当前开发版 1.1.0）。

## 已实现
- 导入 TXT：识别 UTF-8、UTF-8 BOM、UTF-16 LE/BE；无法按 UTF-8 解码时回退 GB18030/GBK。
- 导入 EPUB：提取 HTML/XHTML 正文文本（暂不支持 DRM，章节排序仍为基础实现）。
- 按阅读区域实际宽高排版分页，支持上一页、下一页和点击屏幕左右区域翻页。
- 记忆阅读位置、分页历史、字体大小和夜间模式。
- 自动翻页、系统语音朗读、阅读时长统计。
- 在线书架展示 Gutendex 公版书目；当前版本只展示目录，未实现在线下载。

## 获取 APK
打开仓库 Actions，选择最新的 Build Android APK 运行记录，在 Artifacts 下载 FreeNovelReader-debug-apk，解压后安装 app-debug.apk。

构建环境：JDK 17、Gradle 8.7、Android Gradle Plugin 8.6.1。
