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
| AndroidX / Compose / Media3 / OkHttp / Gson / Coil / ZXing 及其他依赖 | Gradle 声明与解析依赖 | 各自许可证；发布时复查完整 SBOM（Software Bill of Materials，软件物料清单）及相应 NOTICE |

相关上游许可文本保存在 `app/src/main/assets/licenses/`；部分代码内也包含原作者版权信息。

有关第三方音乐服务协议的研究可能参考过 [KuGouMusicApi](https://github.com/MakcRe/KuGouMusicApi) 及 [KugouMusic.NET](https://github.com/Linsxyx/KugouMusic.NET)。公开引用不意味着第三方服务授权，也不应解释为对任何音频、视频、封面、歌词或服务凭据授予再分发权利。

**品牌视觉素材是独立范围：** [BRAND_ASSETS.md](BRAND_ASSETS.md)。正式 APK 的 LGPL 义务、运行时依赖及资源归属，须在分发前另行审计。
