# Samoyed Music

**Samoyed Music** 是一款面向 Android 手机与平板的独立第三方音乐客户端，使用 Kotlin、Jetpack Compose 与 AndroidX Media3 开发。

> **v1.0.0 Beta 1（测试版候选）** · Android 13+ · 非酷狗官方产品
> 本页面仍在发布前审核中。Beta 标识不代表未经测试；正式发行状态以 GitHub Release 页面为准。

An independent Android music client for phones and tablets. **Beta/pre-release**; not affiliated with or endorsed by KuGou or its related services.

## 功能概览

- **双后端**：支持酷狗音乐 Standard 与酷狗概念版 Lite 的相关搜索、账号及音乐能力；可用范围受第三方接口、账号权限和网络环境影响。
- **音乐与播放**：歌曲播放、歌词、播放队列、后台媒体会话、音质选项，以及可用时的 MV 视频播放。
- **音乐管理**：本地音频导入、下载、收藏、歌单和部分云盘功能；具体能力取决于后端和设备。
- **界面**：Phone 与 Pad 响应式界面、Mini Player 和多种播放呈现方式。
- **音效**：提供多种本地音频处理预设，包含 HRTF 与混响相关实现。

本项目不会因为安装而授予任何第三方服务的 VIP 或其他内容使用权益。服务功能可能发生变化。

## 下载安装

正式的 Beta 测试包将在本仓库的 **GitHub Releases** 中提供。请仅从项目发布页下载，并核对发布说明中的 APK SHA-256 与签名信息。当前 README 草稿尚不提供正式下载链接。

- 最低支持：Android 13（API 33）
- 包名：`com.wenking.samoyedmusic`
- 预计首版：`1.0.0-beta.1`，Git Tag `v1.0.0-beta.1`

**重要：** 已安装的 Debug 开发包与正式 Release 包如果使用不同签名，不能直接覆盖升级。请先备份需要保留的数据；是否支持原地升级以实际签名核对为准。

## 本地构建

开发环境以仓库的 Gradle 配置为准：JDK 21、Android SDK 36.1、Build Tools 36.0.0、Gradle Wrapper（9.3.1）。联网解析依赖可能需要 Google Maven、Maven Central 与 JitPack。

```powershell
.\gradlew.bat :app:assembleDebug
```

Linux/macOS：

```bash
bash ./gradlew :app:assembleDebug
```

Debug APK 只供本地开发测试；**不要将 Debug 签名包作为正式 Release 发布。** 发行流程与校验要求参见 [发布维护指南](docs/release/RELEASE_GUIDE.md)。

## 测试与限制

在第七轮 UI Polish 的冻结源码 `fcc3dabf` 上，交付记录包含 **81/81 项聚焦测试通过**、另有 **1/1 项补充截图测试通过**，以及 Debug APK 构建成功。上述结果是特定范围的测试，并非全部自动化或所有实体机型的完整验收。首版公开 Beta 的实际构建、签名和设备验收结果须以最终 Release Notes 为准。

## 隐私、安全与开源说明

- [隐私政策](PRIVACY.md) · [安全问题报告](SECURITY.md) · [第三方许可与致谢](THIRD_PARTY_NOTICES.md)
- [贡献指南](CONTRIBUTING.md) · [发布维护指南](docs/release/RELEASE_GUIDE.md)
- 项目原创代码依据 [Apache License 2.0](LICENSE) 授权；第三方组件遵循各自许可。**品牌名称、商标、Logo 和指定原创视觉素材不因代码开源自动获得 Apache-2.0 授权**，详见 [品牌与视觉资产说明](BRAND_ASSETS.md)。

## 贡献与致谢

本项目由 **[Samoyed0107](https://github.com/Samoyed0107)** 维护。感谢相关开源项目的作者、参与测试和提供反馈的人员。实际使用的第三方源码和数据来源及许可证见 [THIRD_PARTY_NOTICES.md](THIRD_PARTY_NOTICES.md)。

开发过程中使用过 AI 辅助工具帮助代码实现、设计和审查；这些工具不是具有独立 GitHub 身份的真人贡献者。未来接受的贡献以实际作者及其提交记录为准。

## 开发者的话

*本节留待项目维护者亲自审阅和补充；不会擅自编写个人经历或感言。*

---

**免责声明：** Samoyed Music 是独立第三方项目，并非酷狗音乐、酷狗概念版及相关公司的官方应用。歌曲、专辑封面、歌词、视频等第三方内容的权利归其各自权利人所有，开源许可证不授予第三方内容或服务的访问权限。
