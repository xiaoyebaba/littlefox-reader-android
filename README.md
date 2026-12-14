# 小狐英语点读

## 发布 Android 更新

每次发版前修改 `android/AndroidManifest.xml` 中的 `versionName` 和 `versionCode`。版本名称采用 `主版本.次版本.修订号`，版本代码必须高于上一版。沿用已发布 APK 的签名密钥。

运行 `build.ps1` 后，将 `LittleFox.apk` 和 `build/update.json` 一起附到 GitHub Release。标签使用 `v` 加版本名称（例如 `v1.1.0`）。先上传两个文件，再将该 Release 发布为最新版。应用从最新版 Release 读取更新信息，并在交给系统安装器前验证 APK 的大小、SHA-256、包名、版本代码和签名。

持续开发中：原生 Android 点读体验。

原生 Android 英语课本点读机原型，使用 Java 和系统 TextToSpeech 实现。

## 当前功能

- 原生 Android 主界面，不依赖 WebView
- 6 个示例课时
- 逐句点读和整课连续播放
- 单句循环、语速切换、中文显示开关
- 教材切换入口
- 最低 Android 版本：26

## 构建

工作区提供了离线构建工具链，执行：

```powershell
.\\build.ps1
```

构建结果为 `LittleFox.apk`。构建脚本会生成本地 `build/` 目录和签名文件，这些内容不会提交到 Git。

## 目录

- `android/MainActivity.java`：原生 Android 主界面和点读逻辑
- `android/AndroidManifest.xml`：应用清单
- `android/res/drawable/fox.xml`：应用图标
- `web/`：原有网页版本及课本资源，后续可用于迁移 OCR、教材导入等能力
- `build.ps1`：离线 APK 构建脚本
