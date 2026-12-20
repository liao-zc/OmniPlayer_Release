# 测试分层与执行规则

## 目标

测试验证改动本身，不为纯逻辑改动启动应用、构建 APK 或启动模拟器。每个代码变更按最小依赖层运行测试。只有发版需要 APK；只有 Android 平台行为需要设备。

## 测试层级

| 层级 | 验证内容 | 执行方式 | 是否构建 APK |
| --- | --- | --- | --- |
| L0 静态验证 | 编码、架构边界、脚本契约、资源格式 | Python/PowerShell 验证脚本 | 否 |
| L1 纯逻辑 | 输入输出规则、解析、排序、策略、迁移决策 | JUnit 本地 JVM 测试，或 Node/Python fixture 测试 | 否 |
| L2 模块集成 | 模块内部网络请求、文件流、缓存接口和错误恢复 | 模块 JVM 测试；网络通过可控 fixture 或本地 HTTP server | 否 |
| L3 Android 运行时 | Activity/Compose 布局、WebView 执行、SAF/权限、进程生命周期、Media3/LibVLC 解码与音画 | 定向 instrumentation/UI 测试 | 是 |
| L4 外部站点验收 | 当前站点内容、公开剧集链接、真实媒体地址及真实首帧 | 独立、显式触发的在线验收 | 只在需要验证实际播放器时构建 |

公网验收分成两条独立路径：`network/src/test/.../NetworkOnlineAcceptanceTest.kt` 通过 `:network:testDebugUnitTest` 在线检查 5 个站点×3 个关键词的搜索归属、剧集身份、官方集数链接、VIP 限制，以及直接公开媒体结果或官方解析器接续条件；显式开启时不构建 app APK，也不启动模拟器。`app/src/androidTest/.../NetworkSearchParityAcceptanceTest.kt#selectedOfficialEpisodeRendersAndAdvances` 只接收已确认的站点、剧集、集数和官方页面地址，验证内置播放器首帧与播放进度。它不重复搜索和详情爬取。登录、VIP、DRM 内容始终作为受限结果处理。

设备测试参数：`networkSite`、`seriesTitle`、`episodeTitle`、`episodeUrl`；可选 `seriesUrl`、`posterUrl`。只有在线验收确认的公开非 VIP 集数才能作为播放器测试输入。

在线 JVM 验收命令：`gradlew :network:testDebugUnitTest --tests com.omniplayer.network.NetworkOnlineAcceptanceTest -PnetworkOnlineAcceptance=true`。不带该属性时测试跳过公网请求。

## 功能与测试归属

| 功能 | 默认验证 | 设备测试保留范围 |
| --- | --- | --- |
| 五站点搜索、剧集/分页解析、VIP 分类、普通媒体候选和线路决策 | `:network:testDebugUnitTest`：喂入 JSON/HTML fixture；纯 HTTP 测试可用本地 server | WebView 动态脚本执行；真实内置播放器首帧验收 |
| 网播任务队列、进度状态、缓存键和删除策略 | JVM 状态/策略测试，临时目录与伪造响应 | SAF 权限及系统文档提供器交互 |
| 磁力搜索适配器、分页、磁力 URL/结果解析 | fixture 测试；无 DOM 依赖的 JavaScript 用 Node 测试 | Android WebView 的 JS bridge/真实 DOM 兼容性 |
| 磁力排序、任务车道、缓存覆盖、播放选择、重试与迁移策略 | `:magnet:testDebugUnitTest`；把策略从 Activity、SharedPreferences、libtorrent 对象中拆出 | libtorrent JNI/DHT 实际连接、设备存储权限 |
| 下载任务增删、回收站与恢复 | repository/persistence 接口测试：临时目录 + fake store；删除真实文件时检查隔离目录 | SAF 提供器与 Android 生命周期 |
| Live 播放列表、频道排序、布局计算 | 纯解析与布局策略 JUnit 测试 | Activity、方向变化和实际播放器 |
| 共用进度策略、媒体格式、更新下载重试、任务排序 | `:core:testDebugUnitTest` 或所属模块 JVM 测试 | 系统安装器和真实解码器 |
| Compose/XML 显示、可访问性、触控、沉浸模式 | 不尝试用源码断言代替；只测策略部分可放 L1 | 仅对受影响屏幕运行定向 L3 |
| 原生播放器音频、视频首帧、seek、旋转 | 策略和请求范围放 L1/L2 | 必须用目标解码器/设备验收 |

## 当前套件审计

已有 L1/L2：

- `core/src/test`：全屏播放策略、共享排序、更新传输策略。
- `magnet/src/test`：缓存覆盖、缓存播放决策、下载状态、删除路径、恢复身份、任务排序和 lane 策略。
- `live/src/test`：M3U 解析、频道有效性、缓存刷新决策、文件 URL 导入和横屏布局计算。
- `network/src/test`：五站点×三关键词离线搜索矩阵、目录与解析规则、剧集展示、媒体解析、解析源和脚本元数据。
- `scripts/verify_*.py`：可确定的代码结构、发布元数据、网络 CI 契约和格式检查。

### 模块归属与 App 组合验收

- 纯逻辑测试放在模块 `src/test`；功能模块自己的 Android、Activity、WebView 测试放在对应模块 `src/androidTest`。
- `app/src/androidTest` 只保留需要真实 App 包名、跨功能注册、App 导航或多个模块协作的组合测试。用户数据路径、共同设置、App 更新、跨模块存储注册也依赖 App 运行环境，因此留在这里。
- `PublishedSearchRouteResolver` 和测试已归到 Magnet 模块；路由规则用 JVM 测试覆盖。`SearchAdapterWebViewTest` 留在 Magnet 的 Android 测试，覆盖真实 WebView bridge 与搜索结果解析。
- `MovieFeatureUiTest` 等会调用共享 `NetworkPlayerActivity` 或跨模块下载、收藏网关的测试仍留在 App；Movie 自己的首页、设置和源列表测试归到 Movie 模块。
- App 的单功能入口会组合所属模块测试和该功能所需的 App 集成测试。例如 `:app:magnetAcceptanceTest` 同时跑 Core、Magnet JVM 测试、Magnet 设备测试及磁播 App 组合测试。`:app:liveAcceptanceTest`、`:app:movieAcceptanceTest`、`:app:networkAcceptanceTest` 同理。
- `:app:fullAcceptanceTest` 跑所有模块测试和全部 App 组合测试；`:app:connectedFullAcceptanceTest` 跑 App 与所有功能模块的模拟器测试。

每个混合测试类仍按方法拆分；不要只因类名包含 `Test` 就自动触发 instrumentation。

## CI 路由规则

1. 默认先执行受影响模块的 JVM 测试和静态检查。模块测试命令如 `:network:testDebugUnitTest` 不会打包 app APK，也不需要模拟器。
2. 仅屏幕/Activity、WebView bridge、SAF、系统服务或原生解码改动选择相应 instrumentation 测试。避免全量 `:app:connectedDebugAndroidTest`。
3. `assembleDebug` 属于打包，不属于通用逻辑 CI。只在发布、APK 专项交付或 instrumentation 明确依赖安装包时运行。
4. 在线站点验收与本地 fixture 测试分开。网络不可达时，不得把在线验收记为通过；它也不应阻塞无关的纯逻辑改动。
5. CI 规划器修改需验证分类、测试选择、指纹缓存和 workflow 合约；发布签名与双仓发布检查只在发布流程变更时执行。

## 已实施路由调整

- 网播目录、站点搜索适配器、媒体候选、普通/VIP 路由和剧集展示逻辑改动，默认运行 network 模块 JVM 测试，不再自动选择 app 仪器测试。
- 网播 Activity、WebView renderer 和原生播放器界面仍保留定向运行时测试。
- 本地定向 CI 入口不再无条件传入 `-BuildApk`。纯逻辑变更只运行规划器选中的模块测试；发布任务仍由独立发布步骤构建 APK。
