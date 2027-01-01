# AI控制台图标重设计 — Prompt Spark（指令火花）

版本：0.21.1（versionCode 48）

![Prompt Spark icon preview](icon-preview.png)

## 设计概念

**一个会思考和执行的终端提示符。**

- **`>` + `_`**：白色指令提示符 + 冰青色光标，代表“控制台”——用一句目标驱动手机执行。
- **琥珀色四角星**：AI 火花，代表模型的理解与主动执行；不让图标看起来只是一个普通终端。
- **电光蓝圆角控制台面板**：继承 App 的蓝色主色，同时比旧版的纯蓝圆底手机更有“产品标识”。
- **深海军蓝底色 + 细轨道弧线 + 稀疏点阵**：暗示系统控制、观察与循环执行；在 48px 以下自动退成背景纹理。

旧图标是“蓝色圆 + 白色手机 + 蓝点”，通用且缺少 AI / 控制台语义；新图标用一句可识别的 `>_` 作为核心符号，即使只看 32px 也成立。

## 视觉规范

| 角色 | 色值 |
|---|---|
| 深夜蓝背景起点 | `#06182F` |
| 钴蓝背景终点 | `#0A49B7` |
| 控制台面板起始蓝 | `#2EB5FF` |
| 控制台面板深蓝 | `#0B52CF` |
| AI 火花琥珀 | `#FFC857`（高光 `#FFF2C5`） |
| 光标冰青 | `#9CEBFF` |
| 指令白 | `#F8FCFF` |

- 108dp 自适应画布；主面板约 62×62dp，内容全部落在 66dp 安全区。
- 不使用文字，不依赖极细线条；小尺寸下核心读法仍是 **白色 `>` + 青色 `_` + 金色星点**。
- 圆角面板有轻微高光边、柔和投影；星星有一层淡琥珀光晕，深色和浅色启动器背景上都能保持识别度。

## 文件结构

- `mipmap-anydpi/ic_launcher.xml`、`ic_launcher_round.xml`：自适应图标描述（background / foreground / monochrome）。
- `mipmap-{mdpi,hdpi,xhdpi,xxhdpi,xxxhdpi}/`：
  - `ic_launcher_background.png`：108dp 背景层（全出血）
  - `ic_launcher_foreground.png`：108dp 透明前景层
  - `ic_launcher_monochrome.png`：Android 13+ 主题图标用单色 alpha 层
  - `ic_launcher.png`、`ic_launcher_round.png`：旧式启动器 PNG 回退
- `drawable/ic_stat_console.xml`：通知栏 / 悬浮球 / QS 磁贴共用的 24dp 纯白状态栏图标（`>_`）。原来的全彩 app 图标不再当 small icon 使用。
- `AndroidManifest.xml`：`android:icon="@mipmap/ic_launcher"`、`android:roundIcon="@mipmap/ic_launcher_round"`；QS 磁贴图标改用 `ic_stat_console`。

## 适配

- Android 8+ 自适应图标；minSdk 30，因此描述文件放在 `mipmap-anydpi`。
- 支持圆形、squircle、圆角矩形等启动器遮罩（预览页展示 circle / squircle 两种）。
- Android 13+ 支持主题图标（monochrome）。
- 通知栏小图标改成纯白透明底，修复原来把彩色 `ic_launcher` 当 small icon 导致的显示不一致。
- 保留 5 套 density 的 legacy PNG，便于不读自适应图标的启动器/工具回退。

## 预览图说明

`icon-preview.png` 是一张 1600×940 的设计板：

- 左上：1024 主图；
- 右上：圆形遮罩、圆角遮罩、主题单色预览；
- 下方：background / foreground 分解、合成图、160→32px 尺寸阶梯和调色板。

主图原文件：`icon-1024.png`；单色预览：`icon-monochrome-preview.png`。
