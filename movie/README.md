# 影视播放模块

`:movie` 是影视播放唯一的 feature 模块，包含接口源管理、推荐、搜索、详情、任务片单、收藏、历史，以及 TVBox Java spider 和 JavaScript/Drpy runtime。它只依赖 `:core`，不依赖磁力、直播或网络播放模块。独立 App 可组合 `:movie` 与 `:core`，并为共享播放网关注册自己的播放器适配器。

runtime 源码位于 `movie/src/main/java/com/omniplayer/movie/runtime`；TVBox Java spider 兼容实现位于 `movie/src/main/java/tvboxcompat`。兼容类保留外部 Spider JAR 要求的 Java 包名，但文件和目录不使用上游仓库的命名路径。

影视 feature 的单测与 runtime 验收均归 `movie` 模块：

- 单测：`gradlew :movie:testDebugUnitTest`
- JS runtime：`gradlew :movie:connectedDebugAndroidTest -Pandroid.testInstrumentationRunnerArguments.class=com.omniplayer.movie.MovieTvBoxJsRuntimeTest`
- 双单仓/双多仓在线搜索：`gradlew :movie:connectedDebugAndroidTest -Pandroid.testInstrumentationRunnerArguments.movieSourcesOnlineAcceptance=true -Pandroid.testInstrumentationRunnerArguments.class=com.omniplayer.movie.MovieSourcesOnlineAcceptanceTest`

需要启动 OmniPlayer 宿主播放器的组合验收留在 `app/src/androidTest`，用于验证 app composition 和共享播放器网关，不构成额外的影视 feature 模块。
