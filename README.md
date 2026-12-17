# FreeNovelReader

无广告 Android 小说阅读器（开发版 1.7.0）。

## 本轮改进
- 桌面图标改为用户提供的黑白素描照片，加入标准 ic_launcher / ic_launcher_round 资源以及 Android 8.0 以上自适应图标引用。
- 阅读页将字体大小、自动阅读和语音朗读集中在“阅读设置”面板；阅读页面只保留目录、下一章和阅读设置入口。
- EPUB 按 OPF spine 阅读顺序提取章节并生成目录；TXT 尝试识别常见中文章节标题。
- 系统 TTS 分段连续朗读，支持停止，优先尝试简体中文语音。

## 当前能力边界
- TXT 编码识别支持 UTF-8、UTF-8 BOM、UTF-16 LE/BE，并在无法按 UTF-8 解码时回退 GB18030/GBK。
- TXT 目录依赖常见章节标题格式；自定义标题可能无法识别。
- EPUB 依赖 OPF spine，部分非标准文件仍可能无法正确解析。
- 网页阅读仍基于静态 HTML，不能执行 JavaScript；需要动态加载、登录、付费墙、DRM 或反爬处理的网页可能无法读取。腾讯阅读页面仍需实机测试抓取效果和下一章链接。
- 语音朗读依赖 Android 已安装并启用的中文 TTS 引擎。
- 在线书架目前展示 Gutendex 公版书目，尚未实现直接下载。
- GitHub Actions 编译成功不等于已在具体手机型号上完成安装和功能测试。

## 获取 APK
打开仓库 Actions，选择最新的 Build Android APK 运行记录，在 Artifacts 下载 FreeNovelReader-debug-apk，解压后安装 app-debug.apk。

构建环境：JDK 17、Gradle 8.7、Android Gradle Plugin 8.6.1。
