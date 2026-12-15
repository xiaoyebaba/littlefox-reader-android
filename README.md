# 小狐英语点读

原生 Android 英语课本点读应用，面向家长导入或下载教材、孩子离线点读的使用方式。最低支持 Android 8.0（API 26）。

## 当前功能

- 书架启动页：保存已下载或导入的课本，按页打开。
- 电子教材目录：检索、下载、断点续传和删除。
- 家长导入：支持 PDF 与课本照片，教材保存在本机。
- 原页点读：在课本原页上识别英文并点按朗读，支持页码跳转、重试和查看本页文字。
- 内置离线 OCR：Tesseract 4 英文模型随 APK 打包，在禁止联网加载的 WebView 中识别原页。
- 内置离线英语语音：Sherpa-ONNX 和 Piper VITS（`en_US-ljspeech-medium`）随 APK 打包，用 `AudioTrack` 直接播放，不依赖手机预装 TTS。
- 六课原创示例：整课连续播放、单句点读、单句循环、语速切换、中文开关和生词本。
- 软件更新：检查 GitHub Release、应用内下载、校验并调起系统安装器。
- 主题界面：包括独立更新页面和确认弹窗。

## 构建

在 Windows PowerShell 中运行：

```powershell
.\build.ps1
```

脚本使用工作区 `build/` 中的 JDK、Android 构建工具和以下固定版本依赖：

- Sherpa-ONNX Android AAR `1.12.20`，打包 `arm64-v8a` 和 `armeabi-v7a` 原生库。
- Kotlin 标准库 `1.9.25`。
- `vits-piper-en_US-ljspeech-medium` 模型及其词典。

初次构建时，如果 `build/` 中缺少依赖，`prepare-voice.ps1` 会从固定 URL 下载并校验 SHA-256；模型全部打进 APK，运行应用时不需要下载模型。脚本会拒绝包含反斜杠路径或缺少关键资源的 APK。构建结果为 `LittleFox.apk` 与 `build/update.json`。`build/` 中的工具、模型缓存和签名文件不提交到 Git。

## 发布

每次发版前同时提高 `android/AndroidManifest.xml` 中的 `versionName` 和 `versionCode`。创建同名标签（例如 `v1.3.0`）的 GitHub Release，上传 `LittleFox.apk` 和 `build/update.json` 后发布为最新版。应用更新时会验证安装包大小、SHA-256、包名、版本号以及签名证书。

## 目录

- `android/BookLibraryActivity.java`：启动页、教材目录、导入、书架与点读界面。
- `android/OfflineVoice.java`：内置离线英语语音的模型加载、合成与流式播放。
- `android/MainActivity.java`：示例课文与生词本。
- `android/TextbookActivity.java`：保留的教材识别页面，同样使用内置语音。
- `android/AppUpdater.java`、`android/UpdateActivity.java`：应用内更新。
- `android/FoxTheme.java`：界面主题与弹窗。
- `web/`：离线 OCR、教材阅读逻辑和网页版原型。
- `prepare-voice.ps1`、`build.ps1`：依赖准备、APK 打包与发布文件生成。
- `android-tester/`：用于连接已授权 ADB 设备的测试辅助工具。
