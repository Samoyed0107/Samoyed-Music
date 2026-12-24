# Samoyed Music

**Samoyed Music** 是一款基于 Kotlin 和 Jetpack Compose 开发的 Android 音乐播放器。

项目整合了酷狗音乐（Standard）与酷狗概念版（Lite）双后端，支持在线音乐搜索、播放、歌词、下载、本地音乐管理、私人音乐云盘及 MV 等功能，同时针对 Phone 和 Pad 设计了不同的界面布局。

**当前版本：v1.0.0 Beta 6 (Hotfix R1)** · **支持系统：Android 13 及以上**

**[下载 Beta 6 Hotfix R1 APK](https://github.com/Samoyed0107/Samoyed-Music/releases/download/v1.0.0-beta.6.1/Samoyed-Music-v1.0.0-beta.6-NAV-BACK-OVERLAP-R1.apk)** · [Release 详情](https://github.com/Samoyed0107/Samoyed-Music/releases/tag/v1.0.0-beta.6.1) · [全部版本](https://github.com/Samoyed0107/Samoyed-Music/releases)

## Features · 功能特性

### 音乐服务

- **双后端支持**：集成 Standard 与 Lite 两套音乐服务，支持切换使用。
- **Lite 每日 VIP 自动领取**：登录酷狗概念版账号后，在应用前台自动尝试领取符合条件的每日 VIP 福利，无需手动签到，实际权益以平台发放为准。
- **音乐搜索**：搜索歌曲、歌手、专辑、歌单及视频。
- **在线音乐**：歌曲播放、音质选择、歌词显示、收藏与歌单管理。
- **私人音乐云盘**：浏览、搜索、上传与播放云盘音乐。
- **听歌识曲**：通过音频识别查找歌曲。

### 播放体验

- 基于 Media3 的共享播放会话，支持后台播放、播放队列及媒体通知控制。
- Mini Player、完整播放器和沉浸式歌词页面。
- 歌词同步、逐字歌词及相关显示设置。
- MV 播放与全屏切换。
- 音效预设、HRTF 空间音频处理及混响效果。
- 支持部分 Android 定制系统的歌词显示能力。

### 本地音乐

- 扫描和导入设备中的音频文件。
- 管理已下载歌曲与本地音乐。
- 查看最近播放、收藏内容及听歌记录。

## UI Design · 界面设计

Samoyed Music 使用以浅蓝、白色为主的视觉风格，在 Jetpack Compose 和 Material 3 的基础上构建自己的 UI 组件。

界面主要采用柔和的立体卡片、浅色渐变、边缘高光和轻阴影。弹出菜单与操作浮层使用乳白色材质和圆角设计，使不同页面的视觉效果保持统一。

悬浮 Mini Player 在页面切换时持续提供播放控制。

主要设计元素：

- **Soft Material**：柔和立体的卡片、按钮和操作区域。
- **Milky Popover**：乳白色弹出菜单、选择器及操作浮层。
- **Adaptive Layout**：适配手机和平板的内容布局。
- **Floating Mini Player**：跨页面持续显示的迷你播放器。

### Adaptive Layout · 响应式布局

Samoyed Music 针对 Android 手机（Phone）与平板电脑（Pad）分别进行了响应式布局设计，而非简单地将同一套界面等比例缩放。

| 设备形态 | 界面适配 |
| --- | --- |
| **Phone · 手机端** | 紧凑型页面布局、单列内容组织、适配手机触控操作的播放器，以及针对较大系统字体的布局优化。 |
| **Pad · 平板端** | 充分利用大屏空间的多列内容布局、宽屏双栏播放器，以及针对横屏和竖屏的页面适配。 |

两端共享核心业务逻辑、播放会话与设计组件，并根据可用窗口尺寸调整内容布局、组件间距和交互区域。两端均支持 Native 与 Apple Music 风格的播放器外观，以及标准播放页面和沉浸式歌词模式。

## Screenshots · 界面预览

以下为实际应用截图，部分个人资料、歌单名称与封面及系统状态栏信息已作脱敏处理。

### Pad · 平板端

| 发现首页 · Discover | 我的音乐 · My Library |
| :---: | :---: |
| <img src="docs/screenshots/pad-discover.png" alt="Pad 发现首页" width="480"> | <img src="docs/screenshots/pad-my-logged-in.png" alt="Pad 已登录音乐库（脱敏）" width="480"> |
| **Apple Music 风格播放器** | **未登录界面** |
| <img src="docs/screenshots/pad-apple-music-landscape.png" alt="Pad 横屏 Apple Music 风格播放器" width="480"> | <img src="docs/screenshots/pad-my-logged-out.png" alt="Pad 未登录音乐库" width="480"> |

### Phone · 手机端

| Apple Music 风格 · 标准播放 | Native 风格 · 沉浸式歌词 |
| :---: | :---: |
| <img src="docs/screenshots/phone-apple-standard-portrait.jpg" alt="Phone 竖屏 Apple Music 标准播放器" width="280"> | <img src="docs/screenshots/phone-native-immersive-portrait.jpg" alt="Phone 竖屏 Native 沉浸式歌词" width="280"> |

**横屏沉浸式播放器 · Landscape Immersive**

<p align="center">
  <img src="docs/screenshots/phone-apple-immersive-landscape.jpg" alt="Phone 横屏 Apple Music 沉浸式播放器" width="780">
</p>

### Dual Backends & Personalization · 双后端与个性化

| 音乐服务切换 | 个性化设置 |
| :---: | :---: |
| <img src="docs/screenshots/backend-switch.jpg" alt="Standard 与 Lite 双后端切换" width="420"> | <img src="docs/screenshots/phone-personalization.jpg" alt="主题、背景与播放器外观设置" width="420"> |

<details>
<summary>更多平板界面 · More Pad Screenshots</summary>

| 账号登录 | 双栏设置 |
| :---: | :---: |
| <img src="docs/screenshots/pad-login.png" alt="Pad 账号登录" width="480"> | <img src="docs/screenshots/pad-settings.png" alt="Pad 双栏设置" width="480"> |

</details>

## Tech Stack · 技术栈

| 分类 | 技术 |
| --- | --- |
| 开发语言 | Kotlin |
| UI 框架 | Jetpack Compose、Material 3 |
| 页面导航 | Navigation Compose |
| 音乐播放 | AndroidX Media3、ExoPlayer、MediaSession |
| 网络通信 | OkHttp、Gson |
| 图片加载 | Coil 3 |
| 后台任务 | WorkManager |
| 本地媒体 | Android MediaStore |
| 数据安全 | Android Keystore |
| 音频处理 | 自定义 DSP、HRTF、Freeverb |
| 测试 | JUnit、Robolectric、Compose UI Test |
| 构建工具 | Gradle Kotlin DSL |

项目采用单 Gradle App 模块，按照功能和职责组织内部代码。

## Architecture · 项目架构

Samoyed Music 通过独立的后端协议与数据处理逻辑接入 Standard 和 Lite 服务，并在应用内部使用共享播放系统处理不同来源的音乐。

下图概括主要功能模块、双后端和共享播放系统之间的关系。

```mermaid
flowchart TB
    UI["Compose UI<br/>Phone · Pad · Mini Player"]
    FEATURE["页面功能与导航<br/>Feature / Navigation"]
    AUTH["账号与本地状态"]
    REMOTE["网络数据与协议层"]
    STANDARD["Standard 后端"]
    LITE["Lite 后端"]
    LOCAL["本地音乐与下载"]
    SOURCE["播放源解析"]
    PLAYER["共享播放系统<br/>Media3 · MediaSession"]
    OUTPUT["音频输出<br/>DSP · 系统媒体控制 · OEM 歌词"]

    UI <--> FEATURE
    FEATURE <--> AUTH
    FEATURE --> REMOTE
    REMOTE --> STANDARD
    REMOTE --> LITE
    FEATURE --> LOCAL
    FEATURE <--> PLAYER
    STANDARD --> SOURCE
    LITE --> SOURCE
    LOCAL --> SOURCE
    SOURCE --> PLAYER
    PLAYER --> OUTPUT
```

核心代码目录：

```text
app/src/main/java/com/wenking/samoyedmusic/
├── core/        # 通用模型、设计组件、导航与后端基础能力
├── data/        # 网络协议及数据访问
├── feature/     # 搜索、发现、账号、歌单、云盘等业务功能
└── playback/    # 播放控制、媒体会话与音效处理
```

## Installation · 下载安装

Android 安装包通过 [GitHub Releases](https://github.com/Samoyed0107/Samoyed-Music/releases) 发布。

- **最低 Android 版本**：Android 13（API 33）
- **当前发行系列**：v1.0.0 Beta
- **应用包名**：`com.wenking.samoyedmusic`

选择对应版本的 APK 下载并安装即可。

### 版本更新清单维护

应用启动后（12 小时自动检查节流）及「设置 → 关于 → 检查更新」会读取仓库中的 `update/version.json`，通过数字 `versionCode` 判断是否有新版本，并引导前往 [GitHub Releases](https://github.com/Samoyed0107/Samoyed-Music/releases) 下载。

正式发布新版本时请按以下顺序维护：

1. 修改实际 APK 的 `versionCode` 与 `versionName`。
2. 构建正式签名 APK。
3. 上传 APK 到对应的 GitHub Release。
4. 确认 Release 可正常下载后，再更新仓库中的 `update/version.json`（建议填写 1–3 条简洁更新说明）。

## Build · 本地构建

环境要求：

- JDK 21
- Android SDK 36.1
- Android SDK Build Tools 36.0.0
- Gradle Wrapper（随仓库提供）

Windows：

```powershell
.\gradlew.bat :app:assembleDebug
```

Linux / macOS：

```bash
bash ./gradlew :app:assembleDebug
```

构建完成后，可以在 `app/build/outputs/apk/debug/` 找到 Debug APK。

## Credits · 致谢

Samoyed Music 由 [Samoyed0107](https://github.com/Samoyed0107) 开发和维护。

### Open Source

感谢以下开源项目、资料及其作者为 Samoyed Music 提供的实现参考与技术支持：

**音乐服务与协议研究**

- [KuGouMusicApi](https://github.com/MakcRe/KuGouMusicApi) — 酷狗音乐 Node.js API，Standard/Lite 接口研究与协议实现参考。
- [KugouMusic.NET](https://github.com/Linsxyx/KugouMusic.NET) — 酷狗协议及响应数据模型参考。
- [TuneWeave](https://github.com/MOPELotus/TuneWeave) — 音乐服务授权分离、媒体及视频协议的实现参考与移植。
- [kugouapi](https://github.com/hglcode/kugouapi) — 酷狗设备标识、接口签名及音频与 MV 协议参考。

**系统歌词与设备厂商适配**

- [SuperLyricApi](https://github.com/HChenX/SuperLyricApi) — 系统歌词接口与相关厂商适配能力。
- [HyperNotification](https://github.com/xzakota/HyperNotification) — 系统通知与焦点相关适配。
- [ColorOS Live Lyrics Providers](https://github.com/Andrea-lyz/ColorOS-Live-Lyrics-Providers) — ColorOS 实时歌词适配实现参考与移植。
- [originos-toolkit](https://github.com/cameleonnbss/originos-toolkit) — OriginOS 音乐模板相关实现参考与移植。

**本地音乐格式兼容**

- [Unlock Music CLI](https://pkg.go.dev/unlock-music.dev/cli@v0.2.12) — 本地音乐格式兼容的算法参考。

**数字信号处理与音效**

- [Freeverb](https://github.com/sinshu/freeverb) — Jezar 混响算法的 Kotlin 改编。
- [MIT KEMAR HRTF](https://sound.media.mit.edu/resources/KEMAR.html) — Gardner 与 Martin 的头部相关传递函数数据，用于空间音频处理。

具体来源、使用方式和许可证见 [THIRD_PARTY_NOTICES.md](THIRD_PARTY_NOTICES.md)。

### Development & Design Tools

项目开发和设计过程中使用了以下工具：

- **[WebCodex](https://github.com/yyjeqhc/webcodex)** — 本地工程执行、代码开发、测试与审查协作。
- **[Figwright](https://github.com/awdr74100/figwright)** — Figma 设计与代码之间的双向协作。

感谢所有为这些工具和开源项目作出贡献的开发者。

### AI-assisted Development · AI 辅助开发

Samoyed Music 在开发过程中采用多模型协作的 AI 辅助开发工作流，结合 OpenAI ChatGPT / Codex 与 Google Gemini，辅助完成架构设计、界面实现、功能开发、测试验证及代码审查。

| 协作工具 | 主要参与方向 |
| --- | --- |
| **OpenAI ChatGPT / Codex** | 应用架构设计、双后端协议适配、核心功能开发、问题诊断、测试验证与独立代码审查 |
| **Google Gemini** | UI/UX 设计、界面实现与响应式布局优化 |

项目由开发者负责产品设计决策、技术方案选择、代码验收及版本发布。

感谢这些工具与模型在不同开发阶段提供的支持。

## License · 开源许可

Samoyed Music 的原创代码采用 [Apache License 2.0](LICENSE) 开源。

品牌名称、Logo 与部分视觉素材另有使用范围说明，详见 [BRAND_ASSETS.md](BRAND_ASSETS.md)。

其他文档：

[隐私政策](PRIVACY.md) · [安全政策](SECURITY.md) · [贡献指南](CONTRIBUTING.md)

---

Samoyed Music 是独立开发的第三方客户端，与酷狗音乐及相关服务的官方运营方无关联。第三方音乐内容及服务遵循相应权利人的规定。
