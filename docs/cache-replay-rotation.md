# 缓存重播、节点收敛与屏幕旋转点检

本记录对应 2026-11-02 新增的四项要求。每次 CI 都运行 `scripts/verify_cache_replay_rotation.py`；播放器与任务代码变更还会编译 APK 并执行 Android instrumentation/UI 回归。

| # | 需求 | 实现与点检规则 | 当前结果 |
|---:|---|---|---|
| 1 | 缓存完成后再次打开应直接从本地文件播放 | 完成缓存的已选文件可由持久化完成状态和本地文件长度恢复为本地数据源；播放器先检查已下载/缓存文件，再考虑 torrent 流读取。 | 源码及 CI 静态回归已加入；需等待 GitHub Android CI 实际通过。 |
| 2 | 缓存完成后停止持续寻找节点、节点数不再跳动 | 完成时暂停对应 torrent handle；重连 peer pool 的轮询跳过已完成任务；完成任务显示节点数清零。选择未完成的其他文件时恢复会话。 | 源码及 CI 静态回归已加入；需等待 GitHub Android CI 实际通过。 |
| 3 | 精简播放器布局和任务操作 | 去掉重复标题；文件进度区仅保留缓存覆盖条；解析状态区去掉第二条总任务进度条并压缩为状态、重试和诊断操作；缓存/下载/清理改为播放器下方图标；暂停/继续放到缓存和下载任务列表。 | 源码及 CI 静态回归已加入；需等待 GitHub Android CI 实际通过。 |
| 4 | 所有页面随屏幕旋转自适应 | 检查主界面方向分栏、直播播放器方向布局、磁力播放器配置变更处理和清单中没有固定屏幕方向；旋转时由 Compose 根据当前配置重新布局。 | 源码及 CI 静态回归已加入；需等待 Android 模拟器横竖屏回归结果。 |

## 自动点检

```sh
python3 scripts/verify_cache_replay_rotation.py
python3 scripts/verify_current_turn.py
python3 scripts/verify_player_ui.py
```

GitHub 工作流 `Architecture refactor Android regression` 和完整 `library.yml` 均运行新增脚本。静态点检通过只证明代码结构符合回归条件；本地当前环境没有可用的 Python/Android SDK 构建链，因此不能把模拟器实测标为通过。最终状态以对应 GitHub Actions run 的模拟器步骤为准。
