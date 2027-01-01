# AI控制台（PhonePilot）

AI控制台（原 PhonePilot）是一款运行在 Android 手机上的本地 AI 自动化助手：用对话描述目标，Agent 观察屏幕、调用工具并持续推进任务。包名为 `com.phonepilot.android`。

> **注意**：完全权限下 AI 会直接执行界面操作、文件修改和 Shell 命令；请先备份数据，不需要修改时切到「只读」。

## 当前版本

- **0.31.0**（versionCode 64）
- `minSdk 30`，`targetSdk 35`（Android 15）
- 仅打包 `arm64-v8a`

## 下载

- [GitHub Releases v0.31.0](https://github.com/1342gh/PhonePilot/releases/tag/v0.31.0)
- [AI-Console-0.31.0.apk](https://github.com/1342gh/PhonePilot/releases/download/v0.31.0/AI-Console-0.31.0.apk)
- SHA-256：`4F5207C6D884CBA6BD482896AEC6EBA3D63D6E5B87EFB69128169A1899523B81`

## 主要功能

- **AI 对话 / Agent**：多会话、上下文记忆、工具调用、任务板、计划审查、运行中插话、确认/只读/完全权限。
- **手机自动化**：读取屏幕节点、点击、滑动、输入文字、启动应用、打开设置，优先无障碍，也支持 Root/Shizuku 回退。
- **应用与设备工具**：应用管理、设备控制、硬件/环境检测、LSPosed 模块查询与 Hook、受控 Shell。
- **文件与文本**：
  - 文件管理：A/B 双面板、多选、复制/移动、回收站、排序、当前目录筛选（支持正则）、书签、批量重命名、属性与 SHA-256。
  - 文件编辑器：UTF-8 文本编辑与十六进制查看/字节修补。
  - 压缩包：查看、解压、创建（ZIP、tar、tar.gz、tar.bz2、CPIO）。
  - APK 信息：应用名、包名、版本、SDK、ABI、权限、签名 SHA-256。
  - `file_docx`：读取 .docx 正文，或把纯文本写入模板生成新 .docx。
- **网络**：内置 WebView 浏览器（地址栏搜索、前进后退、刷新、下载）；Agent 工具 `web_search`、`web_download`。
- **附件**：照片、视频、文本、PDF 等附件；图片/视频帧/PDF 页面可随消息发送给支持视觉的模型。
- **工具感知**：每次模型请求都会收到当前可用工具的定义；系统提示会列出全部内置工具以及已停用/不可用名单。工具管理中的启用/停用会在下一次模型请求生效。
- **其他**：内置 FFmpeg 音视频处理、Android 镜像工具、联网工具管理与逐工具说明。

## 环境要求

- 手机：Android 11（API 30）及以上；已适配 Android 15。
- ABI：仅 `arm64-v8a`。
- 构建：JDK 17、Android SDK 35（platform 35、build-tools 35）。
- 模型：支持工具调用的 OpenAI 兼容接口。

## 构建

```powershell
.\build.ps1 assembleRelease
.\build.ps1 testDebugUnitTest
.\build.ps1 lintDebug
```

签名材料通过 `PHONEPILOT_SIGN_DIR` 指定；不要提交 keystore 或密码。构建产物为：

```text
app/build/outputs/apk/release/app-release.apk
```

本地签名副本另存为 `dist/AI控制台-0.31.0.apk`；发布 APK 上传在 GitHub Releases 的 Assets 中。

## 使用步骤

1. 安装 APK，打开 AI控制台。
2. 设置 → AI 模型：填写接口地址、模型名、API Key。
3. 设置 → 能力与授权：按需开启无障碍，或授权 Root / Shizuku。
4. 在“更多”中打开文件管理、文件编辑器、浏览器、工具管理等页面。
5. 回到对话，输入目标；运行中谨慎授予“完全权限”或“本任务允许”。

## 目录结构

```text
app/src/main/java/com/phonepilot/android/
  access/       无障碍、ADB/Root 回退与屏幕节点解析
  agent/        Agent 引擎、权限、运行时与任务状态
  attachments/  附件导入、预览、图片/视频/PDF 处理
  data/         设置（DataStore）、对话与运行记录（Room）
  files/        文件访问、路径安全与文件查找
  llm/          OpenAI 兼容客户端
  shell/        Root / Shizuku / Shell 相关
  tools/        内置工具实现
  ui/           Compose 界面
  web/          搜索 HTML 解析
  docx/         DOCX 段落转换
fixture/        UI 自动化测试目标应用
```

## 已知限制

- 不支持 32 位及 x86 模拟器。
- 图片/视频/PDF 附件需要模型支持视觉输入。
- Root/Shizuku 未授权时，部分系统目录和界面自动化能力不可用。
- 文件管理暂未实现压缩包内直接编辑、7z/RAR 完整支持、APK 签名/反编译/拆分包合并、递归内容搜索和重复文件查找。
