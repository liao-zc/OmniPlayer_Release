# 影视播放模块

`:movie` 管理影视接口源、推荐和搜索结果、详情线路、任务片单、收藏与历史。它只依赖 `:core`，不导入直播、磁力或网播包，也不读取其他 feature 的 SharedPreferences。

播放通过 `:core` 的 `PlaybackGatewayRegistry` 发给宿主。当前 OmniPlayer 宿主把请求交给既有 `NetworkPlayerActivity`；独立 app 可注册自己的播放器适配器。功能模块不选择或持有播放器实现。

组合关系：

```text
app (组合入口)
├── live
├── magnet
├── network ── core
└── movie ──── core
```

影视接口配置保存在 `movie-player-settings`，影视片单/收藏/历史保存在 `movie-player-library`。标准 JSON CMS 与 TVBox `type=1` API 可直接查询；TVBox spider/JS 类型需要独立运行时，目前不会执行源脚本。

影视解析单测运行：`gradlew :movie:testDebugUnitTest`。指定在线源验收运行：`gradlew :movie:testDebugUnitTest --tests com.omniplayer.movie.MovieCatalogOnlineAcceptanceTest -PnetworkOnlineAcceptance=true`。
