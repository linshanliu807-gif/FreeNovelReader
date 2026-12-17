# FreeNovelReader

无广告 Android 小说阅读器（开发版 1.6.0）。

## 本轮改进
- EPUB 按 OPF spine 指定的阅读顺序提取章节，不再按 ZIP 文件顺序拼接。
- EPUB 章节生成可点击目录；TXT 尝试识别常见中文章节标题并生成目录。
- 系统 TTS 改为分段连续朗读，支持停止；中文语音数据缺失时提示检查手机语音服务。
- 网页阅读继续使用 Jsoup 静态 HTML 提取，扩展常见正文区域和下一章链接识别逻辑。

## 当前能力边界
- TXT 编码识别支持 UTF-8、UTF-8 BOM、UTF-16 LE/BE，并在无法按 UTF-8 解码时回退 GB18030/GBK。
- EPUB 目录依赖文件内 OPF spine；部分非标准 EPUB 仍可能无法正确识别。
- TXT 目录只识别常见章节标题格式，不保证识别所有自定义标题。
- 网页抓取目前仍是静态 HTML 解析，不执行 JavaScript；需要登录、付费墙、DRM 或强反爬的网站可能无法读取。下一章链接识别依赖网页结构，需用具体网站逐一验证。
- 语音朗读依赖 Android 系统已安装并启用中文 TTS 引擎；设备未安装中文语音数据时无法保证朗读。
- 在线书架当前展示 Gutendex 公版书目，尚未实现直接下载。
- 桌面图标素材需要重新打包并在目标手机桌面确认显示效果；Android 构建成功不等于手机端已实测。

## 获取 APK
打开仓库 Actions，选择最新的 Build Android APK 运行记录，在 Artifacts 下载 FreeNovelReader-debug-apk，解压后安装 app-debug.apk。

构建环境：JDK 17、Gradle 8.7、Android Gradle Plugin 8.6.1。
