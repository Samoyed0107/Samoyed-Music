# 第三方许可与致谢 / Third-party notices

本清单记录 **Samoyed Music v1.0.0 Beta** 当前源码直接使用、移植或打包的数据/组件；完整的直接与传递依赖清单以 Gradle 构建配置（`app/build.gradle.kts`）解析结果为准。

| 组件 / 数据 | 来源及说明 | 许可与注意事项 |
| --- | --- | --- |
| [SuperLyricApi](https://github.com/HChenX/SuperLyricApi/tree/eb8d91dbf7dcda6225338dbe9064149315e32e6a) 4.0 | 作为 Gradle 依赖接入歌词与 OEM 能力；JitPack AAR | 上游根许可证为 **LGPL-2.1**，该版本 API 源码版权头声明 **LGPL-3.0-or-later**（Copyright © 2025–2026 HChenX）；仓库随附原始根许可证（`superlyricapi_LGPL_root_license.txt`）及 `LGPL-3.0.txt`、`GPL-3.0.txt`，详见下方说明。 |
| [HyperNotification](https://github.com/xzakota/HyperNotification) `focus-api:1.4` | 通知与焦点相关适配 | **Apache-2.0**；许可全文见 `app/src/main/assets/licenses/hypernotification_APACHE_2_0.txt` |
| [ColorOS Live Lyrics Providers](https://github.com/Andrea-lyz/ColorOS-Live-Lyrics-Providers) | 应用内适配的四份 Kotlin 源码；本地 Apache-2.0 `ColorOSLyricJsonEncoder.kt` 已补充 `includeWords` 与 `includeTranslation` 分级降级参数（关闭或缺失逐字时间时省略 `rawLyric`） | **Apache-2.0**；保留版权头与上游 `NOTICE`（见 `app/src/main/assets/licenses/coloros_live_lyrics_providers_APACHE_2_0.txt` 与 `coloros_live_lyrics_providers_NOTICE.txt`） |
| [ColorOS Live Lyrics Bridge](https://github.com/Andrea-lyz/ColorOS-Live-Lyrics-Bridge) (`main`, commit `2a578c4a`, tag `v5.1.3`) | ColorOS 实况歌词协议与接入契约参考（`docs/PLAYER_INTEGRATION.zh-CN.md`、`lyricInfo` 数据格式、`OPLUS_MEDIA_HISTORY` 清单 `<meta-data>` 声明） | **Apache-2.0**；仅作协议与契约参考，无上游代码复制 |
| [Halcyon](https://github.com/Kifranei/Halcyon) (`main`, commit `8aaca37f`, tag `v1.3.1`) | OEM 与 MediaSession 兼容性模式参考（`LegacyArtworkCompat.java` 启发 `PlatformLyricsMetadataBridge.java`、`OPlusLyricPublishPolicy.kt` 的 800ms 有界 ColorOS 重发时机、`LyricRomanizationScript.kt` 的非拉丁字符判定；均为 Samoyed 原创 Kotlin/Java 实现，零逐文件/逐段原样复制） | **Apache-2.0**；仅参考工程兼容模式，无逐文件复制 |
| [originos-toolkit](https://github.com/cameleonnbss/originos-toolkit) | OriginOS 音乐模板相关实现参考/移植 | **MIT**；保留上游许可及原有标注 |
| [MIT KEMAR HRTF](https://sound.media.mit.edu/resources/KEMAR.html) | 用于 HRTF 音效的数据集；引用 Gardner / Martin | 按原资料的使用与作者引用要求保留来源；参见 `app/src/main/assets/licenses/SAMOYED_DSP.txt` |
| [Freeverb](https://github.com/sinshu/freeverb) | Jezar 的混响算法 Kotlin 改编 | 上游声明 **public domain（公有领域）**；原始声明保留于 App 资产中 |
| [Unlock Music CLI](https://pkg.go.dev/unlock-music.dev/cli@v0.2.12) v0.2.12 | 本地音乐格式兼容实现的算法参考；源 Commit 61fba401c7ba83e6a0e69a528460f08b9f0f707c | **MIT**；Copyright (c) 2020-2021 Unlock Music，原始许可全文见 app/src/main/assets/licenses/unlock_music_cli_MIT.txt |
| [TuneWeave](https://github.com/MOPELotus/TuneWeave) | KuGou 会员/媒体/视频协议与授权分离实现移植参考；源 Commit `2197acdb87ab884345580da07752376ccc426e37` | **MIT OR Apache-2.0**；Copyright (c) 2026 MOPELotus，许可全文见 `app/src/main/assets/licenses/tuneweave_MIT_APACHE2.txt` |
| [kugouapi](https://github.com/hglcode/kugouapi) | KuGou 设备 DFID 占位、音频/MV 接口与签名协议参考；源 Commit `30850d222b347adeaebddbd6b03a200e4fb87f33` | **MIT**；Copyright (c) 2026 kugou-api contributors，许可全文见 `app/src/main/assets/licenses/kugouapi_MIT.txt` |
| AndroidX / Compose / Media3 / OkHttp / Gson / Coil / ZXing 及其他依赖 | Gradle 声明与解析依赖 | 各自遵循其上游开源许可证与 NOTICE 声明 |

相关上游许可文本保存在 `app/src/main/assets/licenses/`；部分代码内也包含原作者版权信息。

## SuperLyricApi 4.0 源码与许可说明

实际使用的构件为 `com.github.HChenX:SuperLyricApi:4.0`，上游 Tag 对应 Commit `eb8d91dbf7dcda6225338dbe9064149315e32e6a`。实际解析的 AAR 与 JitPack 同版本构件 SHA-256 一致：`251298c537ecc9eb1429a0f78e20c248d5944040d229e7e5283bdf9283d48493`。

对应上游源码：[精确版本源码 ZIP](https://github.com/HChenX/SuperLyricApi/archive/eb8d91dbf7dcda6225338dbe9064149315e32e6a.zip)。该版本上游仓库根目录 `LICENSE` 为 **LGPL-2.1**，而 API 源文件版权头声明为 **LGPL-3.0-or-later**（Copyright © 2025–2026 HChenX）。因此本仓库在 `app/src/main/assets/licenses/` 下同时随附了上游原始根许可证（`superlyricapi_LGPL_root_license.txt`）以及完整的 `LGPL-3.0.txt` 与 `GPL-3.0.txt` 许可文本。

Samoyed Music 以开源形式提供完整的 Gradle 构建配置（`app/build.gradle.kts`）。用户可将 `com.github.HChenX:SuperLyricApi:4.0` 替换为自行修改后的本地 AAR 或源码模块，并重新构建与签名 APK。

## 接口与协议研究参考

- [KuGouMusicApi](https://github.com/MakcRe/KuGouMusicApi) — 酷狗音乐 Node.js API，Standard/Lite 接口研究与协议实现参考。
- [KugouMusic.NET](https://github.com/Linsxyx/KugouMusic.NET) — 酷狗协议及响应数据模型参考。
- [HoH-music](https://github.com/Huomnh/HoH-music)（commit `3da9ee42`，**GPL-3.0**）— 仅用于研究标准 Android `MediaMetadata` `METADATA_KEY_DISPLAY_DESCRIPTION` 的系统/桌面兼容行为；**Samoyed Music 零复制任何 GPL-3.0 源码**。

以上条目均仅属于协议或平台行为研究参考，不代表将其作为 Android App 的运行依赖或代码复制来源，也不代表第三方音乐服务与本项目存在官方合作关系。

## 开发与设计工具

- [WebCodex](https://github.com/yyjeqhc/webcodex) — 工程开发、执行、测试与审查协作。
- [Figwright](https://github.com/awdr74100/figwright) — Figma 设计与代码的双向协作。

以上工具参与项目开发流程，不属于 Android APK 随包分发的依赖。

品牌视觉素材适用单独的 [BRAND_ASSETS.md](BRAND_ASSETS.md) 说明。
