# OmniPlayer v0.4.21 本轮修复与验收

本轮内容围绕六项反馈：自动更新后重复启动安装器、旧 APK 残留、dobt/clg63 分页映射、任务暂停/继续按钮、选择框对齐，以及完整缓存二次播放速度。

| 需求 | 实现/验收点 | 当前结果 |
|---|---|---|
| 安装完成后停止重复启动安装器 | 统一按已安装版本协调更新状态；协调入口覆盖启动恢复、更新检查、排队安装和包替换广播 | 代码已改；待 Android instrumentation 验证 |
| 已安装最新版后清理安装包/“立即安装”状态 | 删除 APK、`.part` 和待安装路径；清除目标版本/下载 URL/更新说明并将状态置为 `installed`；若版本偏好缺失则从 OmniPlayer APK 文件名恢复目标版本 | 代码已改；待 instrumentation 验证 |
| dobt 与 clg63 按源站页码翻页 | 扩展分页容器识别（含 `fenye/pagebar/pagenav`）、提取源站下一页，并将源站页映射到 App 页；每页只解析有 magnet 的资源 | 新增 dobt/clg63 WebView 受控夹具；待 CI Android WebView 验证 |
| 下载/缓存任务暂停与继续 | 持久化任务也显示单一暂停/继续图标；按 source 还原任务；复选框和同行文字垂直居中 | 静态回归项已加入；待 CI/仿真器验证 |
| 已完成缓存再次播放偏慢 | 完整且本地文件长度通过校验时，打开任务不启动前台 BT 下载服务；播放器用本地文件源，不再扫描/重新连接节点 | 静态检查和既有本地播放回归待 CI 执行；尚无该磁力实测计时数据 |
| 需求表、CI 与报告同步 | 更新版本号、检查脚本、Android instrumentation、需求清单和本报告；工作流发布 v0.4.21 APK | 待 CI 与 Release 完成 |

## 可重复检查

- `scripts/verify_update_flow.py`：更新下载、安装、安装后协调及 instrumentation 覆盖检查。
- `scripts/verify_task_replay_controls.py`：任务状态按钮、下载缓存行对齐、dobt/clg 分页映射、完整缓存本地复播检查。
- `scripts/verify_current_turn.py`：本轮相关 UI、安装、完整本地复播静态回归。
- `.github/workflows/library.yml`：全量 Android build、instrumentation、模拟器 UI、受控分页 fixture 和多 ABI APK 发布。

## 验证边界

受控 WebView fixture 只能验证解析器对给定 HTML 页码结构的处理，不能代替 dobt/clg63 实站翻页验收。此前 dobt 实站第 2 页请求超时；clg63 也可能被源站验证页阻断。若本轮 CI 实站检查仍受源站/代理阻断，报告将保留为未验证，不把夹具结果描述成实站成功。

完整缓存“秒播”受设备存储读取性能、播放器解码器、文件完整性及任务元数据状态影响。本轮改动消除重新启动 BT 服务这一额外等待源，但最终启动耗时需以 CI 受控资源和设备实测记录为准。

本报告的最终状态、CI 链接及 Release 下载链接将在成功运行后补齐。