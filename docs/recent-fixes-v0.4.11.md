# v0.4.11 本地播放与任务管理点检

更新日期：2026-11-01

本轮针对已下载/缓存内容复播、全屏布局、下载排序、任务行信息和存储路径选择进行修改。全量 GitHub Actions [run 41287612854](https://github.com/liao-zc/OmniPlayer/actions/runs/41287612854) 已通过，Android 编译、instrumentation 和模拟器 UI 回归均成功；报告记录 59 项检查，59 项通过。

## 需求逐项点检

| # | 用户要求 | 实现与检查方式 | 当前结果 |
|---:|---|---|---|
| 1 | 已下载或完整缓存文件第二次打开应尽量秒播 | 播放入口验证 BT 完整性和本地文件长度，并在任务目录与下载目标目录读取本地文件；多文件时优先播放用户当前选择的文件，避免回退到目录中其他已缓存文件。 | 通过：模拟器完整下载、进程重启后再次播放，走本地文件路径；启动耗时断言低于 8 秒。不同设备的实际时长可能不同。 |
| 2 | 全屏时移除左上角返回箭头 | 删除全屏覆盖层左上角箭头；Android 返回键仍退出全屏。 | 通过：静态检查及全屏模拟器回归。 |
| 3 | 下载任务按首次下载时间稳定排序 | 首次下载时间保存在任务记录；进度刷新沿用原时间，列表按时间升序并以来源稳定排序。 | 通过：Android instrumentation 与任务 UI 回归。 |
| 4 | 下载/缓存列表只显示名称、已下/总大小、百分比和速度 | 任务条目单行显示核心进度数据；不可播放原因和必要操作仍可见。 | 通过：静态检查及模拟器 UI 回归。 |
| 5 | 文件夹选择须能返回上级及取消 | 应用内目录浏览提供“返回上级”“取消”“选择此文件夹”及应用内返回键。 | 通过：静态检查及模拟器 UI 回归；受限存储、SD 卡和厂商文件管理器仍需真机验收。 |

## 本轮回归摘要

- 编译：APK 与 Android instrumentation APK 构建成功。
- 模拟器套件：8 个专项脚本、安装检查、instrumentation、UI 回归全部通过。
- 受控种子速率：回归夹具限制设为 1 MiB/s，以便在 CI 时间内完成完整缓存和二次播放；这是测试端做种限制，不是 App 的下载限速。
- 两次失败的中间 CI 运行分别暴露了夹具完成下载时间与“下一视频”播放选择假设，已修正回归断言和播放器当前文件优先级；最终通过 run 为 41287612854。

## 相关搜索验收状态

搜索回归 CI [run 41280250487](https://github.com/liao-zc/OmniPlayer/actions/runs/41280250487) 已完成。App 在 API 35 仿真器使用 dobt 搜索“中文字幕”，返回 15 条，大小/日期/热度/文件数均为 15/15。Chromium 的 dobt 页面正文为空（0 条），所以本次不能计算该站浏览器与 App 的结果差异；这属于外部对照不可用，不代表 App 搜索失败。其它站点对照结果需按 artifact 中逐站可比标记解释，不能用不可比较的空页面得出一致性结论。

## CI 和发布

- 可复用检查脚本：`python scripts/verify_current_turn.py`、`python scripts/verify_search_adapters.py`、`python scripts/check_repository.py`、`python scripts/check_docs.py`；Android 仿真器回归由 `scripts/run_full_ci.ps1 -PublishRelease` 一键推送、构建、测试、下载 APK/报告并在成功后发布。
- v0.4.11 的中文 Release notes 已写入 `.github/workflows/library.yml`。Release 发布状态以 GitHub Releases 页面为准。
- 可复用 CI 命令：`powershell.exe -NoProfile -ExecutionPolicy Bypass -File scripts/run_full_ci.ps1 -PublishRelease`。

