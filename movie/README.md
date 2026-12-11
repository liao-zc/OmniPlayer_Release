# 影视播放模块

`:movie` 管理影视接口源、推荐和搜索结果、详情线路、任务片单、收藏与历史。它只依赖 `:core` 和隔离的 `:movie-runtime`，不导入直播、磁力或网播包，也不读取其他 feature 的 SharedPreferences。独立 App 可只组合 `:movie` 及其传递依赖。

播放通过 `:core` 的 `PlaybackGatewayRegistry` 发给宿主。当前 OmniPlayer 宿主把请求交给既有 `NetworkPlayerActivity`；独立 app 可注册自己的播放器适配器。功能模块不选择或持有播放器实现。

组合关系：

```text
app (组合入口)
├── live
├── magnet
├── network ── core
└── movie ──── core
     └──────── movie-runtime (TVBox Java/JS runtime)
```

影视接口配置保存在 `movie-player-settings`，影视片单/收藏/历史保存在 `movie-player-library`。标准 JSON CMS 与 TVBox `type=1` API 可直接查询；Java spider JAR 和 JavaScript/Drpy 规则由 `:movie-runtime` 加载，JAR 按来源隔离缓存。播放请求通过 `:core` 的 gateway 交给宿主播放器。

影视单测运行：`gradlew :movie:testDebugUnitTest`。TVBox runtime 模拟器验收：`gradlew :app:connectedDebugAndroidTest -Pandroid.testInstrumentationRunnerArguments.class=com.omniplayer.MovieTvBoxJsRuntimeTest`。在线双单仓/双多仓播放地址验收：`gradlew :app:connectedDebugAndroidTest -Pandroid.testInstrumentationRunnerArguments.movieSourcesOnlineAcceptance=true -Pandroid.testInstrumentationRunnerArguments.class=com.omniplayer.MovieSourcesOnlineAcceptanceTest`。
