# 第三方许可与致谢 / Third-party notices

本清单记录 **Samoyed Music v1.0.0 Beta** 当前源码直接使用、移植或打包的数据/组件。它不替代完整的 Gradle 解析依赖报告；首次正式 APK 分发前仍应确认直接与传递依赖的许可证义务。

| 组件 / 数据 | 来源及说明 | 许可与注意事项 |
| --- | --- | --- |
| [SuperLyricApi](https://github.com/HChenX/SuperLyricApi) 4.0 | 作为 Gradle 依赖接入歌词与 OEM 能力 | **LGPL-2.1**；正式 APK 发行前须核对实际库源码、修改、再链接/替换路径和相应版权声明。仓库内保留原始许可文本。 |
| [HyperNotification](https://github.com/xzakota/HyperNotification) `focus-api:1.4` | 通知与焦点相关适配 | **Apache-2.0**；最终构件和上游来源映射待二进制检查 |
| [ColorOS Live Lyrics Providers](https://github.com/Andrea-lyz/ColorOS-Live-Lyrics-Providers) | 应用内适配的四份 Kotlin 源码 | **Apache-2.0**；保留版权头与上游 NOTICE |
| [originos-toolkit](https://github.com/cameleonnbss/originos-toolkit) | OriginOS 音乐模板相关实现参考/移植 | **MIT**；保留上游许可及原有标注 |
| [MIT KEMAR HRTF](https://sound.media.mit.edu/resources/KEMAR.html) | 用于 HRTF 音效的数据集；引用 Gardner / Martin | 按原资料的使用与作者引用要求保留来源；参见 `app/src/main/assets/licenses/SAMOYED_DSP.txt` |
| [Freeverb](https://github.com/sinshu/freeverb) | Jezar 的混响算法 Kotlin 改编 | 上游声明 **public domain（公有领域）**；原始声明保留于 App 资产中 |
| [Unlock Music CLI](https://pkg.go.dev/unlock-music.dev/cli@v0.2.12) v0.2.12 | 本地音乐格式兼容实现的算法参考；源 Commit 61fba401c7ba83e6a0e69a528460f08b9f0f707c | **MIT**；Copyright (c) 2020-2021 Unlock Music，原始许可全文见 app/src/main/assets/licenses/unlock_music_cli_MIT.txt |
| [TuneWeave](https://github.com/MOPELotus/TuneWeave) | KuGou 会员/媒体/视频协议与授权分离实现移植参考；源 Commit `2197acdb87ab884345580da07752376ccc426e37` | **MIT OR Apache-2.0**；Copyright (c) 2026 MOPELotus，许可全文见 `app/src/main/assets/licenses/tuneweave_MIT_APACHE2.txt` |
| [kugouapi](https://github.com/hglcode/kugouapi) | KuGou 设备 DFID 占位、音频/MV 接口与签名协议参考；源 Commit `30850d222b347adeaebddbd6b03a200e4fb87f33` | **MIT**；Copyright (c) 2026 kugou-api contributors，许可全文见 `app/src/main/assets/licenses/kugouapi_MIT.txt` |
| AndroidX / Compose / Media3 / OkHttp / Gson / Coil / ZXing 及其他依赖 | Gradle 声明与解析依赖 | 各自许可证；发布时复查完整 SBOM（Software Bill of Materials，软件物料清单）及相应 NOTICE |

相关上游许可文本保存在 `app/src/main/assets/licenses/`；部分代码内也包含原作者版权信息。

## 接口与协议研究参考

- [KuGouMusicApi](https://github.com/MakcRe/KuGouMusicApi) — 酷狗音乐 Node.js API，Standard/Lite 接口研究与协议实现参考。
- [KugouMusic.NET](https://github.com/Linsxyx/KugouMusic.NET) — 酷狗协议及响应数据模型参考。

这两项属于协议研究参考，不代表将其作为 Android App 的运行依赖，也不代表第三方音乐服务与本项目存在官方合作关系。

## 开发与设计工具

- [WebCodex](https://github.com/yyjeqhc/webcodex) — 工程开发、执行、测试与审查协作。
- [Figwright](https://github.com/awdr74100/figwright) — Figma 设计与代码的双向协作。

以上工具参与项目开发流程，不属于 Android APK 随包分发的依赖。

品牌视觉素材适用单独的 [BRAND_ASSETS.md](BRAND_ASSETS.md) 说明。
