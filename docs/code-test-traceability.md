# 代码函数与验收用例映射

## 约定

一个可独立验收的行为应落在一个有名称、边界明确的函数中。界面和 Activity 负责收集 Android 事件、调用业务函数并更新 UI；规则计算放在可独立调用的策略函数；持久化、网络和 BT I/O 留在各自 feature 的数据/引擎层。一个函数可以支撑多个用例，但每条用例应明确调用或断言哪个函数。避免为凑一对一而复制同一业务逻辑。

需求和用例编号写在策略函数注释及测试方法名中。Excel 的逐项 TC 仍是验收清单；CI 静态检查应验证编号、测试方法和实际函数引用一致。带 Android 生命周期或设备 I/O 的行为仍需要 instrumentation/设备回归，静态引用检查不等于运行通过。

## 本轮播放器映射

| 功能点/用例 | 生产代码子函数 | 独立测试入口 | 验收边界 |
|---|---|---|---|
| M08 全屏铺满、播放态保留（TC-043.1、TC-043.2） | `PlayerActivity.changeFullscreen()`、`updateSystemBars()` | `scripts/verify_player_ui.py` | 全屏布局/系统栏；退出全屏不释放播放器 |
| M08 时间、总时长与拖动（TC-043.3） | `PlayerActivity.refreshProgress()`、进度条 `OnScrubListener.onScrubStop()` | `scripts/verify_player_ui.py` | 时间文本、时长和 seek 目标绑定同一播放器 |
| M08 旋转后控制条（TC-043.4） | `PlayerActivity.onConfigurationChanged()` | `scripts/verify_player_ui.py` | 旋转后恢复覆盖层并刷新进度 |
| M18 横向滑动及方向（TC-053.1、TC-053.2） | `FullscreenPlaybackGesture.seekForSwipe()`、`PlayerActivity.applyFullscreenSwipe()` | `FullscreenPlaybackGestureTest.tc053_1_swipeLeftRewinds()`、`tc053_2_swipeRightForwards()` | 左滑减 15 秒、右滑加 15 秒并优先下载目标位置 |
| M18 单击暂停/恢复（TC-053.3、TC-053.4） | `FullscreenPlaybackGesture.tap()`、`PlayerActivity.requestPlayback()` | `tc053_3_tapWhilePlayingPauses()`、`tc053_4_tapWhilePausedResumes()` | 单击依据当前播放意图切换状态 |
| M18 短滑/竖滑过滤（TC-053.5） | `FullscreenPlaybackGesture.isHorizontalSwipe()` | `tc053_5_shortOrVerticalSwipeDoesNotSeek()` | 小于阈值或以纵向为主的手势不触发 seek |
| M18 起点/终点保护（TC-053.6、TC-053.7） | `FullscreenPlaybackGesture.rewindTarget()`、`forwardTarget()` | `tc053_6_rewindClampsAtVideoStart()`、`tc053_7_forwardClampsAtVideoEnd()` | 目标时间不越过零点或已知总时长 |

应用结构继续按 Gradle feature 分层：`app` 组合入口，`core` 提供共享能力，`magnet` 和 `live` 分别维护各自业务。磁力播放器的纯手势决策不依赖 Android View；Activity 只把手势事件转成策略输入，再执行 seek。后续拆分复杂行为时沿用此模式，并在同一变更中同步更新功能点、TC、测试入口和本映射表。

## 验证边界

本机已用 PowerShell 检查 Excel 中每个需求子项都有唯一 TC、验收文本和需求映射。Python 静态回归、Gradle 编译和 Android instrumentation 需要 CI 的 Python/JDK/模拟器环境；只有相应 CI 运行通过后，才能把这些运行时检查标记为通过。
