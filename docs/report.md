# OmniPlayer 本轮需求清单、CI 审阅与点检报告

## 版本

候选版本：`0.4.26`（versionCode `67`）。本轮按复合需求拆分验收子点，加入磁力播放器全屏手势控制及相应 instrumentation 回归。

## 需求清单

Excel 文件：[需求清单与 CI 测试集.xlsx](需求清单与CI测试集.xlsx)

- “需求清单”：67 个最新有效功能点，按产品通用、直播、磁力搜索/解析/播放、任务、内容管理、架构和发布分类。
- “CI测试集”：266 条用例（246 条逐个需求子点用例 + 20 条集成回归），逐条记录需求映射、测试入口、验收检查和执行边界。
- 用户指定的 10 条磁力链接专项测试不纳入需求点、测试数据或自动化验证。

## 本轮 CI 修正

- 将 `verify_local_player_ui.py` 加入 `run_ui_regressions.sh`，使播放器 UI 矩阵声明和实际执行一致。
- 将 IPTV 测试描述限定为直播页面静态断言和 `IptvPlaylistParserTest` 仪器测试；当前 CI 不执行真实直播源端到端播放，因此不报告为通过。
- 移除未进入当前工作流的 `verify_video_formats.py` 作为自动测试入口；媒体兼容性点检只描述实际执行的 `ResourceFormatTest`。
- 工作簿生成器将复合描述拆成独立验收动作；校验器逐项核对每个子项的唯一 TC 编号、验收文本、需求 ID 和 CI 入口引用。
- 新增代码函数/测试点映射文档，按单一职责记录 M08、M18 的生产子函数、测试方法和验收边界；纯手势判断从 Activity 事件处理中分离，Activity 仅负责调用策略并执行播放跳转。
- 新增全屏手势：横向左滑后退 15 秒，横向右滑前进 15 秒，快退不越过起点、快进不越过终点；单击暂停或恢复；短滑和垂直滑动不跳转。增加 7 条独立用例（TC-053.1 至 TC-053.7）。滑动既检查慢拖动也检查快速甩动路径。
- Release 说明新增 `0.4.26` 中文变更摘要，版本号已递增。

## 本地校验状态

| 检查 | 结果 |
|---|---|
| Excel 重新生成 | 已生成：67 个需求点、266 条测试用例（246 个原子验收子点 + 20 条集成） |
| Excel/CI 映射校验 | PowerShell 独立读取生成后的 Excel XML 并通过 67 条需求、246 个子项与 266 条用例的逐项映射检查；Python 工作簿校验器已加入远端 CI，本机缺少可运行的 Python 安装，因此尚未执行 |
| 静态回归脚本 | 待执行；需要 CI Python 环境 |
| Android 构建、instrumentation、模拟器点检 | 待远程 CI；新增 7 个手势策略用例已接入 instrumentation suite |
| GitHub 推送与 Release | 未完成：本轮推送遇到 TLS 重置，gh auth status 显示令牌无效，未触发远端 CI/Release |

不能将待执行项记为通过。发布前应由 GitHub Actions 完成全量回归，并在成功后附上 run、APK 和 Release 链接。

## 执行方式

```powershell
powershell.exe -NoProfile -ExecutionPolicy Bypass -File scripts/build_requirements_workbook.ps1
.\scripts\run_full_ci.ps1 -PublishRelease
```
## 远端尝试记录

- 本地提交：e21a4ba（需求用例子项拆分、播放器策略函数和函数级映射）；提交已创建，工作区代码可复现。
- 本轮执行 scripts/run_full_ci.ps1 -PushAttempts 1 -PublishRelease 时，GitHub HTTPS TLS 连接被重置，提交未能推送；远端 CI 和 Release 流程未触发。
- 后续尝试 GitHub SSH-over-443 也在密钥交换阶段被重置；当前仍无法建立到 GitHub 的可用连接。
- gh auth status 报告账户令牌无效；本机也没有可用 Python/JDK。故静态 Python 回归、Android 构建/模拟器测试、APK 和 v0.4.26 Release 均未完成。
- 恢复 GitHub HTTPS 连接并重新认证后，执行 scripts/run_full_ci.ps1 -PublishRelease；只有远端全量 CI 通过时才会生成并发布 APK。