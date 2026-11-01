# 本地修改审阅与本轮修复点检

## 对本地 BT 改动的判断

| 修改 | 判断与处理 |
|---|---|
| 以已校验 piece 作为可读取条件 | 方向正确，可避免等待旧缓存回调；按需读取失败仍必须返回清楚的错误。保留。 |
| 预取当前 piece 后的 4 个 piece | 可减少连续播放停顿，但会增加预取流量和磁盘读写，并可能影响其他任务；不能称为速度提升保证。保留并监测。 |
| 将最大缓冲提高到 60 秒 | 提供更多缓冲余量，不提升 Peer 吞吐；可能增加内存使用或起播等待。保留，不作为提速承诺。 |
| 从已保存的媒体时长恢复 duration | 有效回退；需避免 UI 定时刷新中反复读盘/解析元数据。保留缓存后的实现。 |

用户提到的图 4 原图没有出现在本轮工作区，因此这部分判断依据是源码和现有测试，而非图像本身。

## 本轮需求点检

| # | 要求 | 结果 | 证据/范围 |
|---:|---|---|---|
| 1 | 全屏进出后控制条、时间、播放/暂停、快进/后退、倍速和拖动 seek 正常 | 通过（模拟器） | CI run 41270953157 逐项记录 `all-player-controls-inside-video`、`embedded-pause-play-speed-and-seek`、`playback-time-duration-and-scrubbable-progress`、`fullscreen-embedded-small-icons` 均通过。截图见下方。此播放器专项在后续缓存保留步骤失败，不把整份专项报告记为全通过。 |
| 2 | 横屏旋转后主页布局不裁切，两项入口并排 | 通过（模拟器） | 全量 CI run 41271661430 的 `verify_home_rotation_and_magnet_settings.py` 通过，使用 Android API 35 模拟器锁定横屏检查边界和并排顺序。非厂商真机。 |
| 3 | 磁播设置只显示磁播选项，主页设置保留全局类别 | 通过（模拟器） | run 41271661430 的运行时页面检查通过；磁播设置中未出现通用、直播或软件说明类别。 |
| 4 | 更新后启动安装器、重开应用并删除旧安装包 | 代码与 CI 通过；系统安装确认未做真机端到端 | v0.4.8 构建通过；仅当替换后的版本与待更新版本相同才清理 APK；尝试重开应用，并保留点击通知回退。Android 安装器仍要求用户确认，Android 后台启动限制也可能要求用户点击通知。 |
| 5 | README、需求清单和本轮报告可在 GitHub 正常阅读 | 通过 | 全量 CI run 41271661430 的 UTF-8 / Git object 检查通过。README 与点检报告已同步 v0.4.8。 |
| 6 | 本地 APK 与远端 Release 保持一致 | 部分 | 远端 Release v0.4.8 已正式发布；当前 Windows 环境没有可用 JDK/Android SDK，下载 GitHub Release 的 115 MB APK 时 HTTPS GET 在连接阶段超时，因此无法生成本地新 APK 或核对本地文件哈希。不要把旧 APK 当成本轮版本。 |

### 实际截图

播放器普通窗口控制条与缓存范围：

![播放器控制条回归截图](screenshots/current-ci/player-controls-v0.4.7.png)

播放器全屏控制条：

![全屏控制条回归截图](screenshots/current-ci/player-fullscreen-v0.4.7.png)

截图来自 v0.4.7 Android API 35 受控视频回归；图像测试视频为白色画面，截图用于核对控制条位置和按钮，不代表真实影片画面。

### CI 与未通过项

- v0.4.8 全量构建、Android instrumentation、架构/文本检查、播放器偏好/存储、主页旋转、磁播设置隔离、分页和近期需求 UI 回归全部通过：[run 41271661430](https://github.com/liao-zc/OmniPlayer/actions/runs/41271661430)。Release 已发布：[v0.4.8](https://github.com/liao-zc/OmniPlayer/releases/tag/v0.4.8)。
- 较广的播放器专题 run [41270953157](https://github.com/liao-zc/OmniPlayer/actions/runs/41270953157) 在缓存保留按钮步骤超时。该 run 在失败之前，播放控制层、倍速、快进/后退、拖动 seek、全屏和文件切换检查通过；失败步骤是后续“缓存保留”UI 状态，不能据此宣称该附加步骤通过。全量 CI 中的缓存策略 instrumentation 已通过。
- 自动更新实际覆盖安装需 Android 系统安装器交互；CI 没有自动确认系统弹窗。系统要求用户确认，应用不能静默安装。
- 本地构建工具不齐全；本轮 APK 由 CI 构建并上传 Release。远端下载地址可用，但当前环境无法完成本地下载。