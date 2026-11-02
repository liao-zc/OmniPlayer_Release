# OmniPlayer
## v0.4.23 候选更新（等待 CI 与 Release）

包含 v0.4.21 的更新安装协调、源站分页、任务暂停/继续和完整缓存本地复播修复；本轮追加直播控制栏嵌入播放器、移除美剧迷搜索引擎、修正背景色样例及字体导入返回路径；并修复缓存、下载及设置/收藏在升级重装后保留的问题；已完成的缓存/下载可从播放器页取消图标确认删除。当前待 GitHub CI 与 Release 验证，结果见 [v0.4.23 修复与验收报告](docs/recent-fixes-v0.4.23.md)。


OmniPlayer 是面向 Android 手机、平板和电视的本地媒体播放器，包含 IPTV 直播与 BitTorrent 磁力播放功能。应用保留本地数据；是否能获取公网 BT 资源取决于种子、Peer、Tracker、网络和设备解码能力。

## 功能模块

- **电视直播**：添加多个 M3U/M3U8 地址或导入本地播放列表，按分组查看频道，收藏、观看历史、全屏和画中画。
- **磁力播放**：在应用内搜索或粘贴 magnet，查看文件列表，播放、缓存、下载并管理收藏/历史；完整缓存重播使用本地文件，主页不提供独立本地视频入口。
- **搜索和任务管理**：搜索结果按源站翻页并去重显示磁力链接；下载与缓存集中在任务页，搜索/播放/任务历史分开管理。
- **通用设置**：字体、背景、存储访问与软件更新入口。

## 架构和验收文档

- [软件架构图与包职责](docs/architecture.md)
- [完整历史需求清单和逐项点检报告](docs/requirements-checklist.md)
- [本轮重构报告](docs/report.md)
- [当前主界面截图](docs/screenshots/current-ui/01-home.png)
- [本轮 CI 实际验证截图](docs/screenshots/current-ci/library-stored-queue.png)
- [界面使用说明](docs/usage-zh.md)
- [v0.4.1 播放器交互点检报告](docs/player-ui-v0.4.1.md)
- [本轮本地修改审阅与点检状态](docs/local-fixes-current-turn.md)
- [v0.4.18 磁力搜索真实文件名、大小与来源对照点检报告](docs/search-adapters-current.md)
- [v0.4.10 搜索适配历史报告](docs/search-adapters-v0.4.10.md)
- [v0.4.11 本地播放、任务列表与目录选择点检](docs/recent-fixes-v0.4.11.md)

## 构建信息

- Android application ID：`com.freemangnetplayer`（为覆盖旧版安装并保留数据而保留）
- 显示名称：OmniPlayer
- 当前远程 Release 版本暂不可核验；本地候选版本为 `v0.4.23`。CI 通过并完成发布后将在此补充 Release 下载链接。
- v0.4.20 全量 CI run [41407938028](https://github.com/liao-zc/OmniPlayer/actions/runs/41407938028) 通过。dobt 实站第二页独立访问超时，限制和逐项结果见[本轮报告](docs/recent-fixes-v0.4.20.md)。
- 完整历史需求点检见[需求清单](docs/requirements-checklist.md)，自动化回归入口为 `scripts/run_full_ci.ps1`。
- v0.4.10 修复 dobt 内嵌搜索页请求遗漏 Cookie、Referer、Origin，以及提交搜索后状态门未复位导致的“搜索未完成”；继续展示来源提供的添加时间、热度、文件数、大小和格式，排序规则可再次点击切换方向。
- v0.4.10 Android 仿真器用 dobt 搜索“中文字幕”实测返回 15 条，大小、日期、热度和文件数均提取 15/15；更新说明为中文。
- [v0.4.10 APK 下载与更新说明](https://github.com/liao-zc/OmniPlayer/releases/tag/v0.4.10)
- [搜索适配、验证结果与限制](docs/search-adapters-current.md)。
- v0.4.11 改进已下载/缓存文件的快速复播和多文件切换、下载任务稳定排序、任务列表信息密度、全屏播放器布局和目录选择器导航；59 项 CI 检查通过，详见[本轮报告](docs/recent-fixes-v0.4.11.md)。
- v0.4.12 修正 dobt 搜索把“磁力链接”按钮当作文件名、文章型搜索用文章标题代替磁力资源名、Pomo 漏抓和文章资源大小丢失等问题；以每条磁力对应的资源行提取名称、大小和链接，并补四站 WebView 夹具回归。
- v0.4.13 修复文件名方括号误删、Pomo/高清族大小字段漏读，以及把“4K”误判为文件大小；新增多处复制控件重复同一磁力时的回归验证。
- v0.4.14 修复 dobt 结果把复制控件标题误读为文件名，并兼容高清族搜索列表容器变化、排除分页链接；新增相应 WebView 回归，实测结果见本轮报告。
- v0.4.15 增加高清族 HTTP 403 有限重试，并让配置了搜索 URL 模板的自定义引擎保留源站结果；修正 Pomo 文件名回归样本。
- v0.4.16 区分源站搜索页直接结果与详情页抓取链接；源站匹配结果不会二次过滤，详情页无关磁力仍会过滤，并新增对应分页回归。
- v0.4.17 修正 BT 搜索、BD、Pomo、高清族四站的磁力文件名/大小关联；更新真实资源名验收和播放器控件回归。发布状态见本报告。
- v0.4.18 修复 dobt 将 `[]` 显示成文件名的问题；Android 35 实搜 dobt“中文字幕”15 条、BD/Pomo/高清族“蜘蛛侠”66/44/20 条，名称、大小和 magnet 字段全部通过。BD/Pomo/高清族浏览器与 App 哈希对照一致；dobt 独立 Chromium 对照因源站 iframe 被分离无法完成，详见[报告](docs/search-adapters-current.md)。
- v0.4.20 移除主页本地视频入口；修正下载状态切换和停止下载后播放；下载/缓存任务提供暂停与继续；修正 dobt 搜索分页采集；完整缓存再次打开时优先使用本地文件并跳过 BT 节点重连。验收状态见本轮报告。
- Gradle 模块：`:app`（应用组合壳）、`:core`（共享能力）、`:magnet`（磁力播放）、`:live`（电视直播）、`:ui-inspector`（独立 UI 回归应用）。`:magnet` 与 `:live` 均为 Android library module，只依赖 `:core`，互不依赖。
- 核心技术：Kotlin、Jetpack Compose、Media3、LibVLC、libtorrent4j

## 模块扩展方式

应用壳 `:app` 组合各功能；`:core` 管理跨功能可复用的偏好、媒体信息、更新和导航能力。磁力业务按搜索、BT 引擎、播放器、内容库和设置组织在 `:magnet`；直播按播放列表解析、频道、播放器和设置组织在 `:live`。未来网站视频和音乐可以分别加入新的 Android library modules，由应用壳组合，并按稳定接口复用 `:core`，不需要改动其他 feature 的内部实现。

独立 UI 检查应用 `:ui-inspector` 只由 CI 构建，用于验证实际安装的播放器界面。
## 重要说明

磁力文件列表出现并不代表已连接 Peer 或已经取得可播放视频分片。不同种子的首帧等待和速度可能差异很大；本项目不保证公网种子均可播放、不保证固定下载速度，也不声称支持所有编码组合。完整实测证据与未通过项请看全量点检报告。

## 开源组件

第三方组件与许可证见 [THIRD_PARTY_NOTICES.md](THIRD_PARTY_NOTICES.md)。
## 一键回归与 APK 构建

在已安装 GitHub CLI、登录有仓库写入权限并能访问 GitHub 的 PowerShell 中运行：

```powershell
.\scripts\run_full_ci.ps1
```

脚本会无限退避重试推送当前分支，启动 `library.yml` 全量 Android/媒体库/偏好/搜索分页回归并等待完成；通用 CI APK 提取至 `dist/OmniPlayer-debug.apk`，逐项 CI 报告保存至 `artifacts/ci/<run-id>/`。发布时可加 `-PublishRelease`：CI 全部通过后会自动创建版本 Release 并上传四种 ABI APK、体积和 SHA-256 清单。失败测试的截图和状态文件保留在 Actions artifact 中。

### 软件更新

更新下载支持 HTTP Range 断点续传，并可在设置中暂停或继续。下载完成后，应用会保留安装包并提供系统安装确认入口；若暂不安装，可重新打开应用或在软件说明页选择“立即安装”。更新说明随版本发布并在更新确认页显示。Android 系统仍要求用户确认安装。
