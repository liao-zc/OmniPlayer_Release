# OmniPlayer 重构与全功能点检报告

## 最新状态：v0.4.20（2026-11-02，已发布）

本轮修复并发布磁力任务控制、dobt 分页和完整缓存复播：下载/缓存按钮按任务状态切换；取消下载后保留已有数据供播放；任务列表提供暂停/继续；修复 dobt 后续页采集；完整缓存再次播放优先走本地文件，并跳过 BT 节点重连。

全量 GitHub Actions [run 41407938028](https://github.com/liao-zc/OmniPlayer/actions/runs/41407938028) 成功，Android 构建、instrumentation、模拟器回归及四 ABI APK 检查通过。CI 报告与截图 artifact：[OmniPlayer CI report](https://github.com/liao-zc/OmniPlayer/actions/runs/41407938028)。Release [v0.4.20](https://github.com/liao-zc/OmniPlayer/releases/tag/v0.4.20) 已发布四种 ABI APK。arm64-v8a APK：114,803,910 bytes，SHA-256 `f01dd777e5cc13f238217d946a9f1f14a7a8f75a66506b37d74a999b3a2c44d7`。

受控回归通过：下载按钮状态切换、取消下载后播放、暂停/继续、dobt 五页 fixture 翻页及完整缓存重播（本地复播启动断言小于 8 秒）。Android 35 实站 App 搜索对照 run [41410648926](https://github.com/liao-zc/OmniPlayer/actions/runs/41410648926)：dobt 15/15、BD 66/66、Pomo 44/44、高清族 20/20 的名称/大小/magnet 全部通过。独立 Chromium 对照被 clg.im 连接拒绝及 dobt iframe 跳转阻断；dobt 实站第二页代理访问超时，仍未验收。

完整逐项结果见[本轮报告](recent-fixes-v0.4.20.md)和[需求点检清单](requirements-checklist.md#2026-11-02-v0420-新增需求点检)。固定公网投种的节点可用性、实际起播速度及真机长时后台下载不在本轮 CI 可证明范围内。
## 最新状态：v0.4.18（2026-11-01，已发布）

v0.4.17 的 dobt 实测曾把复制按钮的 `title="[]"` 错当成文件名。本轮已修复：读取同一结果行的实际文件名，并将空方括号识别为控件占位符。Android 35 模拟器实搜“中文字幕”返回 15 条，真实名称、大小、日期、热度、文件数和 magnet 均为 15/15；标题均不再是 `[]` 或“磁力链接”。

同一轮 Android 实搜“蜘蛛侠”：BD 返回 66 条、Pomo 44 条、高清族 20 条，各站的文件名、大小和 magnet 字段逐条完整。BD/Pomo/高清族的浏览器与 App 磁力哈希对照通过。dobt 的独立 Chromium 对照因源站代理 iframe 被分离/重定向而无法取得浏览器结果，因此明确记为未完成；App 实搜本身通过。详情和截图见[搜索适配点检报告](search-adapters-current.md)。

全量 CI run [41311045967](https://github.com/liao-zc/OmniPlayer/actions/runs/41311045967) 完成 59/59 项模拟器回归并发布 [v0.4.18](https://github.com/liao-zc/OmniPlayer/releases/tag/v0.4.18) 四种 ABI APK。四站实搜 run [41311764768](https://github.com/liao-zc/OmniPlayer/actions/runs/41311764768) 中四站 Android 字段检查全部通过。

本轮最新的四项用户验收：dobt 名称通过；BD 文章内名称/大小通过；Pomo 名称/大小和磁力数量通过；高清族名称/大小通过。唯一未完成项是 dobt 的独立 Chromium 哈希对照，不影响 App 内实搜验收。

之前的 v0.4.17 dobt 文件名失败记录保留作历史背景；本报告当前结论以 v0.4.18 实测为准。

v0.4.14 公网 App 测试中，dobt“中文字幕”15 条、BD“蜘蛛侠”66 条、Pomo“蜘蛛侠”44 条均成功提取名称/大小/magnet；高清族在 App 中遇到访问错误。全量 CI 另外发现两个回归夹具问题：Pomo 期望名中的点号与源站真实连字符不一致；配置 URL 模板的自定义引擎不应二次按标题过滤源站结果。v0.4.15 已分别修正重试、测试期望和自定义源结果信任规则，等待重跑确认。

v0.4.15 实站复测四源均返回有效名称、大小与 magnet：dobt 15、BD 66、Pomo 44、高清族 20。完整回归随后发现自定义源的信任范围也包含详情页额外链接。本轮改为仅标记搜索结果页直接提取项；详情页抓取项仍执行相关性过滤，等待 v0.4.16 全量 CI。

更新日期：2026-10-31

## v0.3.5 本轮改动

本轮新增并在 `docs/requirements-checklist.md` M 节逐项登记了用户提出的 13 项需求。代码已实现缓存片段范围显示、播放器内嵌可拖动控制层、播放任务调度优先、观看位置/时长保存、系统目录与 M3U 文件选择取消、频道选择器缩放、更新下载进度，以及 ABI 拆分发布流程。播放器将 seek 与播放控制绘制在视频 Surface 上，缓存区间由已校验 piece 映射并以不同颜色显示。新增 instrumentation 覆盖分片区间计算、播放位置按文件恢复、播放优先级策略。以下项目在本轮 GitHub Actions 完成前不提前记为通过。

### 本轮验收状态

| 项目 | 状态 | 验证边界 |
|---|---|---|
| 13 条需求清单 | 已同步 | 每项及验收方法见 `docs/requirements-checklist.md` M 节。 |
| Android 构建、instrumentation、模拟器 UI 与分页回归 | 待本轮 Actions | 需成功执行 `scripts/run_full_ci.ps1 -PublishRelease`。 |
| 缓存片段条 | 逻辑测试待 CI | 基于 libtorrent 的已校验 piece 显示分段；时间位置为按字节比例估算，VBR 时间轴精度有限。 |
| 指定 Spider-Man magnet | 本轮未联网下载或播放 | 该公网 torrent 是否存活、能否起播取决于做种与节点。本轮使用受控素材验证代码，不能报告公网播放通过。 |
| 本地与远端 APK | 待 v0.3.5 发布 | 发布工作流生成四种 ABI APK，并检查包内 JNI ABI 集合、保存文件大小和 SHA-256。 |

### APK 体积说明

之前的通用 APK 同时装入 arm64-v8a、armeabi-v7a、x86、x86_64 的 libtorrent 原生库，且 LibVLC 也包含多个 ABI，因此单个 APK 会包含多个设备用不到的 native payload。v0.3.5 发布流程按 ABI 分别构建，并检查每个 APK 的 `lib/` 目录只包含目标 ABI；实际体积以 Release 的 `APK-SIZES.txt` 为准。应用 ID 与签名配置保持不变，设计上支持覆盖安装并保留本地偏好和任务数据；本轮仍需 CI 确认包签名和 ABI 检查后才能作最终结论。

本轮已把磁力播放、IPTV 直播、通用能力和全局设置按职责拆分，并按历史需求建立了逐项功能清单。完整架构见 [架构说明](architecture.md)，逐项结果与证据边界见 [全量功能点检清单](requirements-checklist.md)。

## 本轮重构

- `core`：共用偏好、字体/背景、存储路径、更新、媒体格式和大小显示。
- `magnet`：搜索模型/UI/链接处理/网页桥接、BT 任务与 Peer、播放器、下载缓存和内容管理。
- `live`：播放列表读取、M3U 解析/频道数据、直播列表、源设置、播放器与直播历史收藏；三个 Activity 分文件维护。
- `settings`：全局设置页面。
- `MainActivity` 保留应用入口、导航和搜索 WebView 会话生命周期；持久化键、包名和外部 magnet 入口保持兼容。

## 本轮验证结果

| 检查 | 结果 |
|---|---|
| Manifest 与分域组件路径检查 | 通过，10 个 Android 组件路径由 CI 静态脚本核对 |
| Android APK 编译 | 通过，GitHub Actions `41162201200` |
| Android instrumentation 编译 | 通过，同一 Actions run |
| API 35 Android 模拟器 instrumentation | 通过，同一 Actions run：`connectedDebugAndroidTest` 成功 |
| GitHub Markdown UTF-8/渲染检查 | 通过，Actions `41162201204`；README 和使用说明成功渲染 |
| 工作区与远端内容核对 | 通过，54 个本轮变更路径逐文件 blob SHA 比对，0 个不一致；远端分支 `b90d974f` 后追加解码回退修复提交 `c26378e7` |
| `git diff --check` | 通过；保留既有 CRLF/LF 换行提示 |
| 本机 Gradle | 未启动：该 Windows 环境没有 JDK；使用远端 Java 17 + Android SDK 完成构建与测试 |

## 仍未通过的产品验收项

指定公网磁力的边下边播仍有明显首帧延迟。历史 Actions `41158983146` 测得一个指定资源约 0.1% 下载量时出首帧，但等待约 107 秒，有效速度约 175–736 KB/s。因此这不满足“快速起播”，也不能证明用户提供的十条资源达到 90% 成功率或最低 2 MB/s。可用 Peer/Tracker、做种状态、路由器和网络质量会改变结果，客户端无法凭算法为无种/无可用节点资源制造数据。

全功能表将每项标成通过、部分或未通过，并注明本轮实测、历史证据或尚缺的设备/公网条件。重构后的编译与 instrumentation 已通过，但这不代表所有历史 UI、所有直播源、真实公网种子和多机型体验均在本轮逐项实测通过。

## v0.3.1 APK 发布核验

| 项目 | 结果 |
|---|---|
| APK 构建与模拟器回归 | 通过：GitHub Actions [41183135730](https://github.com/liao-zc/OmniPlayer/actions/runs/41183135730)，API 35 回归全部完成 |
| GitHub Release | 已发布：[OmniPlayer v0.3.1](https://github.com/liao-zc/OmniPlayer/releases/tag/v0.3.1) |
| 远端 APK | [OmniPlayer-0.3.1.apk](https://github.com/liao-zc/OmniPlayer/releases/download/v0.3.1/OmniPlayer-0.3.1.apk)，307,441,494 bytes |
| 本地 APK | `dist/OmniPlayer-debug.apk`，307,441,494 bytes，与远端一致 |
| SHA-256 | `23AB8726EB0B33B83F5D886089C853A32157D9EBD60DA388F2D6981D474B7A12`（本地计算值与 GitHub Release asset digest 一致） |
## 2026-10-31 当前分支复核补记

| 检查 | 结果 |
|---|---|
| 最新架构拆分代码构建与 API 35 instrumentation | 通过：Actions [41162813195](https://github.com/liao-zc/OmniPlayer/actions/runs/41162813195) |
| GitHub Markdown 渲染 | 通过：Actions [41165205364](https://github.com/liao-zc/OmniPlayer/actions/runs/41165205364) |
| 当前分支全量媒体库/设置/搜索分页回归 | 前六轮媒体库综合回归分别在画质控件检测处停止。Actions `41167470912` 的播放器截图和 Android 视图树已确认控件实际显示，失败原因为测试脚本误把缺少 `visible-to-user` 字段当作不可见。截图见 [播放器控制条](screenshots/current-ui/16-player-controls.png)。已改为对 Android 原生控件按可见状态与有效边界判断，第七轮媒体库 Actions `41168057232`、播放器细项 Actions `41168059729` 正在重跑。 |
| 当前分支截图采集 | 通过：Actions [41164612904](https://github.com/liao-zc/OmniPlayer/actions/runs/41164612904)，14 张手机模拟器截图已更新到 `docs/screenshots/current-ui/`。该截图任务与最新播放器控制条顺序调整只差一行，不影响截图中的设置和直播页面。 |
| 最新播放器控制条回归 | 进行中：Actions [41168057232](https://github.com/liao-zc/OmniPlayer/actions/runs/41168057232)，验证修正后的原生控件可见性判定；之前失败源于自动化错误判定，后续偏好/分页检查未执行。 |
| 公网磁力快速起播 | 未通过：历史受控/公网证据仍显示启动慢，无法证明十条用户磁力达到 90% 成功或 2 MB/s。 |

`41163294809` 已通过编译和 instrumentation 单元/组件测试，但后续综合脚本在播放器画质控件检查处停止，因此后续偏好与搜索分页阶段未执行。修复后的完整结果应以新的 CI run 为准。本地项目文件夹仍名为 `FreeMagnetPlayer`，安装包 ID `com.freemangnetplayer` 为兼容旧安装而保留；界面和仓库名称为 OmniPlayer。
## 一键 CI 和当前续检状态

- `scripts/run_full_ci.ps1` 会带退避重试推送当前分支，启动 `.github/workflows/library.yml`，等待 Actions，并把 APK 与报告下载到 `artifacts/ci/<run-id>/`。
- 工作流执行包边界与文本编码检查、APK/instrumentation 构建、Android 模拟器测试、缓存/下载媒体库 UI 回归、偏好回归和搜索分页回归；子套件失败时继续运行其余套件。
- `scripts/summarize_ci_results.py` 汇总逐项 JSON 检查结果为 Markdown，报告、测试截图、状态 JSON 和 APK 一并成为 Actions artifact。
- 缓存和偏好 UI 测试脚本现采用精确按钮文本及可点击祖先定位，修正状态说明被误点的问题。修复仍待新的 CI run 验证。
- 本机没有 Java/Python，APK 由 CI 构建后下载。GitHub API 明文文档修复已发布，当前本地与远端分支同步到 `6d3457049f247248f38527ead1f9cbdf836a3bd1`。

## Markdown 明文修复与最新 CI

- Actions run [41170874885](https://github.com/liao-zc/OmniPlayer/actions/runs/41170874885) 发现提交对象中的 README 被 SafeNet 过滤加密，失败在仓库编码检查。
- 已从 `.gitattributes` 删除错误 `fmp-plaintext` 清理过滤规则，并通过 GitHub Contents API 发布 README、报告和完整需求表单的 UTF-8 明文版本；本地 Fetch 后 `HEAD` 与远端 ref 一致，提交 `6d3457049f247248f38527ead1f9cbdf836a3bd1`。
- 下一次 `scripts/run_full_ci.ps1` 将重新验证仓库所有文本对象；只有其编码检查与后续 Android/模拟器套件完成后，才把 Markdown 和 APK 构建记为通过。

## 2026-10-31 后续回归与交付

本次修正了媒体库回归脚本在多文件缓存后重新打开播放器时的步骤：它现在通过单个磁力 `VIEW` Intent 重开，并确认 `PlayerActivity` 位于前台且播放位置有效，再检查未完成视频的队列切换。此修复是测试稳定性修正；应用播放实现本身未因这次回归错误而变更。

| 检查 | 结果 |
|---|---|
| 架构边界、文本/UTF-8 检查、Python 脚本语法 | 通过：Actions [41176052615](https://github.com/liao-zc/OmniPlayer/actions/runs/41176052615) |
| APK 与 Android instrumentation 构建 | 通过：同一 Actions run |
| API 35 instrumentation 与受控媒体库回归 | 通过：真实启动 APK；播放器 Intent 重开、缓存跨重启恢复、多文件队列和下一条播放等 19 项均通过 |
| 字体/播放历史/收藏回归 | 通过：同一模拟器 run，11 项检查通过 |
| 搜索源分页、上一页/跳页与排序 | 通过：受控 fixture，6 项检查通过；每页 10 条、来源分页按本次模拟器验证 |
| CI 汇总报告 | 36 项通过，0 项失败；完整报告见 `artifacts/ci/41176052615/OmniPlayer-CI-Report.md` |
| 最新 APK | 从此 run 的 Actions artifact 提取至 `dist/OmniPlayer-debug.apk`；SHA-256：`B8E3A1BD7F165EDD083E87FAF0713AAA4F53290A801C176CAB83A31C86D94557` |

本次按用户要求排除了那 10 条指定公网磁力的专项验收，报告没有把它们写成通过。当前 CI 使用本地受控做种素材；公网种子可用性、首帧速度、真实频道播放/画中画、所有电视设备适配和搜索源逐站结果对照仍未由本次模拟器 run 验证。无源站大小/发布日期字段时，客户端也不能生成“精准”元数据；对应未通过项保持未通过，详见需求表。

`scripts/run_full_ci.ps1` 现在默认无限退避重试 GitHub 推送，成功后执行 `.github/workflows/library.yml`；它从 Actions artifact 按 ZIP 条目提取 APK 与 CI Markdown 报告，避免为取得 APK 下载整包截图数据。`scripts/download_ci_artifact.ps1` 是该提取脚本。完整截图仍保留在 Actions run artifact，当前点检用的截图也存于 `docs/screenshots/current-ci/`。

### 当前 run 的模拟器截图

![缓存文件队列](screenshots/current-ci/library-stored-queue.png)

![从已缓存队列切换到部分下载的视频](screenshots/current-ci/library-partial-next-video.png)

![应用重启后仍可找到缓存视频](screenshots/current-ci/library-cache-restored.png)

![显示与字体设置](screenshots/current-ci/font-settings.png)

![搜索结果分页](screenshots/current-ci/search-pagination.png)

![搜索结果排序选项](screenshots/current-ci/search-sort-options.png)

## 2026-10-31 全量 CI 与交付更新

- 最新成功 CI：[41179560907](https://github.com/liao-zc/OmniPlayer/actions/runs/41179560907)，提交 3f7df41151644ac6d127d025cd1532f92521a5a7；36 项通过、0 项失败。报告见 [CI 报告与 APK artifact](https://github.com/liao-zc/OmniPlayer/actions/runs/41179560907)。
- 本地 APK：`dist/OmniPlayer-debug.apk` (历史 CI 本地文件；当前公开下载请使用本报告中的 GitHub Release 链接)，307,441,494 bytes，SHA-256 B8E3A1BD7F165EDD083E87FAF0713AAA4F53290A801C176CAB83A31C86D94557。它取自 CI run 41176052615；当前成功 run 和该 run 的 app/ 树逐文件相同，因此 APK 对应当前应用源码。
- 无 Peer 行为：策略级 instrumentation 通过，真实 3 分钟 BT/UI 端到端未验证。
- 用户提供的十条公网磁力验收按要求排除；未写成通过。

## v0.3.6 控件可达性修复与本轮 CI 记录

- 本轮发现：Actions run `41194980834` 的 APK 构建、instrumentation 编译、搜索分页/去重/跳页用例通过；媒体库回归未通过。截图显示控制条主体可见，但收藏按钮放在视频预览上沿，未被自动化定位，故该 run 未创建 Release。
- 修复：将收藏图标放到播放器底部控制条，并明确设为无障碍可聚焦控件。该修改尚未由新 CI 证明，不能标为通过。
- 版本改为 `v0.3.6` / versionCode `34`。按要求，全量 CI 成功后才发布 Release；失败 run 不发布 APK。
- 缓存覆盖区间的时刻标签按已校验 piece 的字节范围映射到播放时间估算，VBR 文件可能存在时间轴误差；这是范围估算，不能视为精确解码时间戳。
- APK 体积原因及 ABI 拆分方案见“APK 体积说明”；每个 ABI 包体积和 SHA-256 需以成功 Release 的 `APK-SIZES.txt`、`SHA256SUMS` 为准。
## v0.3.6 全量 CI 结果与 v0.3.7 点检

GitHub Actions [run 41196718330](https://github.com/liao-zc/OmniPlayer/actions/runs/41196718330) 已成功。报告列出 36/36 UI 检查通过，Android instrumentation、模拟器回归和 APK 构建通过。Release [v0.3.6](https://github.com/liao-zc/OmniPlayer/releases/tag/v0.3.6) 已发布四种 ABI 包。

| ABI | 文件大小 |
|---|---:|
| arm64-v8a | 114,734,853 bytes |
| armeabi-v7a | 99,896,591 bytes |
| x86 | 111,119,479 bytes |
| x86_64 | 120,894,934 bytes |

版本 0.3.7 增加了 CI 的真实拖动进度条检查：拖动后应改变播放位置，并把 BT 顺序下载起点切换到所选分片。该检查随下一次全量 CI 运行，成功前不作通过声明。
## v0.3.8 最终回归结果与 v0.3.8 发布

GitHub Actions [run 41198324776](https://github.com/liao-zc/OmniPlayer/actions/runs/41198324776) 全部通过：37/37 UI 点检、Android instrumentation、模拟器回归、APK 构建均成功。新增真实进度条拖动测试 `manual-timebar-seek-reprioritizes-cache-range` 通过，拖动后播放位置变化，BT 顺序下载起始分片同步变化。

Release [OmniPlayer v0.3.8](https://github.com/liao-zc/OmniPlayer/releases/tag/v0.3.8) 已发布。四包体积：arm64-v8a 114,734,853 bytes；armeabi-v7a 99,896,591 bytes；x86 111,119,479 bytes；x86_64 120,894,934 bytes。具体 SHA-256 见 Release 的 `SHA256SUMS`。

本轮清理 `dist/`、`artifacts/` 和临时文件的本地删除操作被执行环境自动审核拦截，因此没有删除；该项保持未完成并在需求表注明。v0.3.8 / versionCode 36 用于同步本报告及再次发布。
### v0.3.8 发布核验

GitHub Actions [run 41199169525](https://github.com/liao-zc/OmniPlayer/actions/runs/41199169525) 已成功完成：37/37 UI 点检、Android instrumentation、API 35 模拟器回归和 APK 构建通过。新增手动拖动进度条用例确认播放位置变化，并确认 BT 顺序下载起始分片同步重排。

GitHub Release [v0.3.8](https://github.com/liao-zc/OmniPlayer/releases/tag/v0.3.8) 已发布四种 ABI APK 与 SHA-256 清单。ARM64 APK 大小为 114,734,853 bytes，SHA-256 为 `def1f210684aa535f15f758315171ae77799c9978165ed4d0f009a806999b276`。本报告不把用户给出的公网磁力记为通过；SAF 文件选择器跨厂商返回行为、真实更新服务器下载、真实 IPTV 源外观仍需设备或服务端验证。

本地 ARM64 Release APK 的下载在本次会话内未完成，原因是 GitHub 资产下载速率很低；不得将已有旧版本地 APK 当作 v0.3.8。需求清单中的公网 magnet 验收仍按用户排除的十条资源处理。
## 2026-10-31 搜索、任务、播放器和直播交互更新

本轮实现了新增的12项需求：底部导航移除重复搜索并把下载/缓存合并为“任务”；搜索框旁新增搜索历史菜单，搜索动作只显示图标；历史页按搜索、播放、任务三类显示和管理，支持复制、单项删除与分类/全部清空；搜索结果去重并显示 magnet，结果数不再经客户端10条分页，页码跟随搜索源，增加大小排序；播放器增加上一个已缓存/下载文件快捷键，移除缓存区间文字，将缓存区间色带叠入时间进度条；从直播收藏播放时仍使用完整频道列表切换。

验证状态：新需求已逐条登记在 `docs/requirements-checklist.md` N 节，并纳入 UI 回归脚本。待本轮 Gradle/Android instrumentation 与 GitHub Actions 完成后再填最终通过/失败证据。自动化受控搜索 fixture 验证源站页码、无本地10条分页、磁力去重、大小排序；它不代替真实公网搜索源或物理设备播放验证。

### 首轮 CI 反馈

CI run [41204349316](https://github.com/liao-zc/OmniPlayer/actions/runs/41204349316) 的资源检查、需求脚本编译均通过；Kotlin 编译发现播放器布局删除缓存文字控件后仍引用旧 ID。已删除残余引用，版本保持 v0.3.10，修复后重新运行全量 CI，未将本次失败标为通过。

### v0.3.10 全量 CI 与发布结果

CI run [41204663746](https://github.com/liao-zc/OmniPlayer/actions/runs/41204663746) 全部通过：仓库/UTF-8 检查、Android APK 与 instrumentation 构建、API 35 模拟器回归、受控 BitTorrent fixture、搜索分页 fixture，以及本轮新增需求自动检查均通过。v0.3.10 已发布四种 ABI APK，见 [GitHub Release](https://github.com/liao-zc/OmniPlayer/releases/tag/v0.3.10)。新增需求的代码级点检均通过；真实公网直播源、多厂家遥控器/电视和真实磁力资源的播放体验未在这次受控 CI 中覆盖，不据此声称已在所有设备实测。
## 2026-10-31 软件更新流程修复（v0.3.11）

本轮将应用更新下载从 DownloadManager 改为应用可控的 HTTP Range 下载：数据先写入 `.part`，暂停、连接中断或进程退出时保留文件，继续时从当前长度请求后续字节；服务端不支持 Range 时会丢弃不连续临时内容并安全重下。设置页增加暂停、继续、立即安装操作，并显示实时字节进度。下载完成后保存 APK 路径和 ready 状态，发出“下载完成，点击打开系统安装确认”通知；设置页也显示安装确认弹窗。APK 在系统安装成功广播到达前保留，App 重启后会重新尝试打开安装确认，不会重新下载完成包。安装成功后再清理安装包和临时更新状态。

更新检查弹窗与软件说明页展示 Release 简短更新说明；软件说明只显示用户可读的版本名，不展示 versionCode 或版本来源。发布工作流的 Release notes 已改为本版本更新摘要，版本升至 v0.3.11。

| 检查项 | 本地结果 |
|---|---|
| Range / `.part` 续传实现 | CI 静态检查通过；未完成真实更新服务器断点传输演练 |
| 暂停与继续按钮、状态持久化 | 静态检查通过；真机暂停后继续传输未演练 |
| 安装确认通知、按钮与 APK 保留 | 构建与通知/安装入口代码检查通过；实体系统安装器交互未验证 |
| 已下载 APK 启动恢复 | 持久化 APK 路径与启动恢复代码检查通过；未做真实覆盖安装重启演练 |
| Release notes、隐藏 versionCode/来源描述 | 通过：Release notes 已发布；更新界面显示版本名，不显示 versionCode 或来源 |
| Android APK 构建及模拟器回归 | 通过：Actions 41208267640；49/49 UI/静态检查、instrumentation、API 35 模拟器通过 |
| 本地 JDK/Gradle 可用性 | 本机无 JDK/Gradle；已下载并校验 CI 发布的 arm64-v8a APK |

安装本身受 Android 未知来源权限与系统确认页控制；App 可以主动打开系统流程，但不能绕过用户确认。CI 的静态更新检查脚本：`scripts/verify_update_flow.py`。
### v0.3.11 更新功能 CI 验收

GitHub Actions [run 41208267640](https://github.com/liao-zc/OmniPlayer/actions/runs/41208267640) 成功：更新流程静态回归、仓库与架构检查、APK/instrumentation 构建、API 35 模拟器测试全部通过。模拟器报告记录 49 项检查全部通过，其中 `verify_update_flow.py` 专项检查通过；见 [CI 报告 artifact](https://github.com/liao-zc/OmniPlayer/actions/runs/41208267640)。GitHub Release [OmniPlayer v0.3.11](https://github.com/liao-zc/OmniPlayer/releases/tag/v0.3.11) 已发布 arm64-v8a、armeabi-v7a、x86、x86_64 APK 与 SHA-256 清单，Release notes 已写明续传、暂停/继续和安装确认变更。本地 ARM64 APK：`dist/OmniPlayer-0.3.11-arm64-v8a.apk`，114,751,755 bytes，SHA-256 `3a776011c771cc73e8c2804bcb0ebe05afc536cfdffacd2aca56e059a955efaa`。

CI 验证覆盖编译、instrumentation 和静态更新流程检查；未在模拟器中对真实更新服务器进行限速/断网续传实传，也未实际安装自身更新包验证系统安装器交互。系统要求用户确认安装；这些未做的设备级动作没有标为通过。Android 更新 UI 只显示版本名，不显示 versionCode 或版本来源。
### 本地旧产物清理状态

本轮尝试清理 `dist/` 中旧版本 APK 和历史临时产物，但执行环境的自动审核拦截了删除命令，因此这些旧文件仍保留；没有把清理标为完成。当前 v0.3.11 ARM64 APK 已单独校验并保留在 `dist/OmniPlayer-0.3.11-arm64-v8a.apk`。
## v0.3.12 第一阶段变更与验收

- 磁力底部导航调整为播放、任务、收藏、历史；搜索页不再出现重复的首页/设置底部入口，历史管理从播放内容区移入独立导航页。
- 搜索栏操作图标顺序调整为搜索、搜索历史、引擎设置；磁力顶栏设置文字和播放器设置图标显式使用黑色。
- 完整已校验的缓存/下载文件改为 Media3 和 LibVLC 直接从本地文件读取，避免再次通过 BT 网络读取完整文件。未完成缓存仍通过 BT verified-piece 数据源等待校验块；文件预分配长度本身不被视为缓存完成。
- 代码级验收已纳入 `scripts/verify_recent_requirements.py`。GitHub Actions 模拟器/受控种子回归尚未运行；未运行前不得将本轮标为通过或创建 Release。
## 2026-10-31 两阶段 Release 计划与模块重构

### 第一阶段：导航与缓存读取修复

- 目标版本：v0.3.12，versionCode 40。
- 更新点：底部导航改为“播放 / 任务 / 收藏 / 历史”；搜索动作改为搜索、历史、引擎设置；完整且已校验的缓存文件从本地直读，部分缓存仍读取通过校验的 BT 分片；设置字样改为黑色，右上角入口打开直播/磁播/通用/软件说明分类，保持全局设置可达。
- 测试证据：GitHub Actions run `41214499167` 编译通过，但模拟器偏好设置用例在主页寻找不存在的“设置”按钮时失败，因此未发布。已修正产品设置入口，使磁力页顶栏进入设置分类（而非直接进入磁播子页）；偏好脚本改为从磁力页进入设置分类再打开通用设置。首个修复 run `41215602860` 因仍只打开磁播子页而失败；本次包含产品入口修正的 run `41216388591` 正在执行。重跑结果记录在下方。

### 第二阶段：Gradle 模块重构

- `:core` 管理跨功能共享设置、显示/字体、存储路径、更新、媒体信息和导航。
- `:magnet` 为 Android library module，按 search、engine、player、library、settings 归档。
- `:live` 为 Android library module，按 source、channels、player、settings 归档。
- `:app` 作为组合根依赖 `:core`、`:magnet`、`:live`；两个 feature 只依赖 `:core` 且互不依赖。未来 web-video、music 可作为独立 feature 由应用壳组合。
- `:ui-inspector` 是独立回归应用，不是 `:app` 依赖。
- 模块化目标版本：v0.4.0，versionCode 41；全量 CI 通过后正式发布。

### Release 与本地点检

第一阶段模拟器失败的直接原因是偏好 UI 脚本沿用旧主页设置入口。产品主页当前只显示直播/磁力卡片，磁力页顶栏提供设置入口。脚本已调整为先进入磁力播放，再进入设置和通用设置。不得把该次失败当作产品功能回归通过；新 run 的最终状态、截图、APK、Release URL 和 SHA-256 应在本节补记。

第二阶段的 Gradle 编译、模块 Manifest 合并、仪器测试、API 35 模拟器和完整历史需求点检应全部通过后再发布；未通过项和公网上游限制需如实记录。
## 本轮最终结果：两阶段发布与重构验收

此节为前面标注“待验证/计划”的阶段记录提供最终结论。

### Release 1：v0.3.12 导航与缓存读取

- 正式 Release：[v0.3.12](https://github.com/liao-zc/OmniPlayer/releases/tag/v0.3.12)，含四 ABI 安装包。
- 完整 CI：[run 41218292844](https://github.com/liao-zc/OmniPlayer/actions/runs/41218292844)，结论 success。
- 内容：磁力底栏为“播放 / 任务 / 收藏 / 历史”；搜索区图标为搜索、历史、三点设置；缓存完整并通过校验后由播放器读取本地文件，部分缓存继续使用 BT 分片读取；移除磁力页重复的首页/设置底栏入口，设置文字改为黑色。

### Release 2：v0.4.0 模块化

- 正式 Release：[v0.4.0](https://github.com/liao-zc/OmniPlayer/releases/tag/v0.4.0)，含 arm64-v8a、armeabi-v7a、x86、x86_64 四个 APK；每个拆分 APK 只包含目标 ABI 的 JNI 库。
- 完整 CI：[run 41220234864](https://github.com/liao-zc/OmniPlayer/actions/runs/41220234864)，结论 success；包括仓库架构边界与 UTF-8 检查、APK 和 instrumentation 构建、Android API 35 模拟器、BT 多文件 fixture、搜索分页 fixture、仪器测试及 UI 回归。
- UI 回归逐项成功：`verify_library_revision.py`、`verify_preferences_revision.py`、`verify_search_pages.py`、`verify_recent_requirements.py`、`verify_update_flow.py`；更新流程 10/10，搜索 fixture 验证源站分页、无客户端结果数上限、BTIH 去重、大小排序、上一页/下一页和返回导航。
- 验收范围：模拟器和受控做种环境验证应用行为；不据此声称用户提供的任意公网磁力均有可用 Peer 或达到某一播放速度。

### 架构边界

`:app` 作为应用组合壳依赖 `:core`、`:magnet`、`:live`；`:magnet` 与 `:live` 是独立 Android library modules，二者只依赖共享的 `:core`，互不依赖。播放器、磁力搜索与 BT 引擎、直播源和频道、内容管理、各 feature 设置分别归属对应模块。未来网站视频和音乐可新增 feature library，由 `:app` 组合，并复用 `:core` 的媒体、存储、导航和通用设置能力。

### 本轮点检结果

| 项目 | 结果 | 证据 |
|---|---|---|
| 磁力底栏顺序与移除首页/设置按钮 | 通过 | v0.3.12 UI 回归和 CI |
| 缓存完成后从本地文件读取 | 通过 | v0.3.12 缓存读取修复及受控多文件 BT/播放器回归；未完成缓存仍只读取已校验分片 |
| 历史入口在底栏而非播放页内容区 | 通过 | v0.3.12 导航回归 |
| 搜索右侧操作图标顺序 | 通过 | v0.3.12 搜索 UI 回归 |
| 磁力页右上“设置”文字黑色 | 通过 | v0.3.12 UI 检查 |
| `:core`、`:magnet`、`:live` 模块依赖边界 | 通过 | v0.4.0 架构 CI 与 Gradle 构建 |
| 搜索分页和 BTIH 去重等回归 | 通过 | v0.4.0 受控分页 fixture |
| Android API 35 编译、仪器测试、模拟器回归 | 通过 | CI run 41220234864 |
| 四 ABI Release APK | 通过 | v0.4.0 Release 附件、ABI 检查与 SHA256SUMS |

CI 生成的逐项截图与状态文件保存在 run 41220234864 的 `OmniPlayer-CI-report-and-debug-APK` artifact；仓库内脚本 `scripts/run_android_regressions.sh`、`scripts/run_ui_regressions.sh` 和 `scripts/summarize_ci_results.py` 可重复运行同一回归流程。

### 本地 v0.4.0 ARM64 APK 校验

已下载并校验 Release 中的正式 APK：`dist/OmniPlayer-0.4.0-arm64-v8a.apk`，大小 114,751,818 bytes；SHA-256 `59fe9abc10d2b2b23dad49e10a448d8081422bf365ae33ec4ca24bb72f4759d6`，与 GitHub Release 资产摘要一致。
# 本次发行更新

此前 v0.4.9 的搜索适配状态以[搜索适配报告](search-adapters-current.md)和[完整需求点检表](requirements-checklist.md)中的最新复核节为准；公网页面 HTTP 可访问不等于 App 解析通过。

## 2026-11-01 v0.4.10 搜索修复状态

修复 dobt 搜索 WebView iframe 导航请求：向嵌入搜索页转发外层 Cookie、Referer、Origin，并在提交关键词后清除等待表单状态。此前状态未清除会让搜索扫描完成后仍等待 40 秒超时，最终显示“搜索未完成”。站点元数据和文章型搜索来源也已列入本轮点检。

最终验证：CI run [41277605315](https://github.com/liao-zc/OmniPlayer/actions/runs/41277605315) 全部通过，并发布 [OmniPlayer v0.4.10](https://github.com/liao-zc/OmniPlayer/releases/tag/v0.4.10)。Android API 35 仿真器通过 App 内 dobt 搜索“中文字幕”，返回 15 条磁力；大小、添加时间、热度、文件数均为 15/15。CI artifact 含搜索截图和逐条结果 JSON。独立 Chromium 与 App 的哈希集合对照另行跟进，不把它与已通过的 App 内搜索混为一项。详见[搜索适配报告](search-adapters-current.md)与[需求清单](requirements-checklist.md)。

## 2026-11-01 v0.4.12 搜索资源名与大小修复

按用户截图定位并修正四种来源的字段抽取：dobt 把磁力操作文案识别成文件名；BD、Pomo 详情磁力复用了文章标题；Pomo 的复制控件/相邻大小字段解析不完整；高清族需从单条资源表格行读取磁力和方括号大小。现在对 magnet 所在资源行单独提取名称、大小、磁力 URI；Pomo 支持 `data-url`、`data-clipboard-text` 和 `onclick`。收到搜索结果后，若先显示的是通用按钮文案，后续有效资源名会替换它。

增加 Android WebView 仪器夹具，覆盖 dobt、BD、Pomo、高清族的 DOM 结构与文件名/大小对应关系；增加可复跑公网检查，搜索 dobt“中文字幕”和其余三站“蜘蛛侠”，每站保留结果 JSON 与截图。公网访问失败单独标记，不当作解析通过。详情见[当前搜索适配点检报告](search-adapters-current.md)和[历史需求清单](requirements-checklist.md)。全量 CI 与 Release 完成后，在本节补充运行链接和实际结果。

## v0.4.21 更新安装、分页、任务控制与缓存复播

本轮修复自动更新后的版本协调与安装包清理；补充 dobt/clg63 非标准分页识别和源站页码映射；持久化下载/缓存任务始终提供暂停/继续操作并统一行内垂直对齐；完整缓存重播绕过前台 BT 服务启动。新增更新协调 instrumentation 和 dobt/clg63 WebView fixture，并将需求纳入点检清单。当前代码和受控 fixture 结果不代表实站翻页或用户设备秒播已通过；最终 CI、模拟器与 Release 结论待本轮 GitHub Actions 完成后更新。详见 [v0.4.21 报告](recent-fixes-v0.4.21.md) 与 [需求清单](requirements-checklist.md)。

## v0.4.22 候选变更

追加电视直播内嵌控制栏、美剧迷引擎移除及旧设置迁移、背景色示例修正、自定义字体选择器取消/返回。相关静态检查和 instrumentation 已加入测试集，版本号与中文发布说明已更新。当前 GitHub 访问失败且本机缺少 Java/Python，构建、设备回归、架构 CI 和 Release 均未完成；验收状态见 [v0.4.22 报告](recent-fixes-v0.4.22.md)。
## v0.4.23 候选变更：卸载重装数据保留

BT 下载/缓存默认目录迁移至卸载后仍保留的 Android media 区域；旧目录首次启动时迁移，持久任务路径同步映射。收藏、历史、搜索引擎和设置增加外部恢复副本及 Android 系统备份规则，自定义字体和导入的 M3U 文件也纳入恢复。新增数据保留静态 CI 与 instrumentation 测试。CI、卸载重装设备闭环和 Release 尚未执行，详见[报告](recent-fixes-v0.4.23.md)。
## v0.4.24 播放器显示与任务清理

缓存区间现叠加到播放器唯一可拖动时间条，信息行展示缓存速度；任务列表排除已完成数量，完成缓存不占用缓存任务配额；任务文件删除时会清理任务根目录内的空子目录。控制图标略微放大，未知媒体属性会及时显示为读取中。CI 已补充静态点检，完整构建和 Android 回归待远端执行。详情见 [报告](recent-fixes-v0.4.24.md) 和 [需求清单](requirements-checklist.md)。