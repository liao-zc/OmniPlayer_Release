# OmniPlayer 本轮需求清单、CI 审阅与点检报告

## 版本

候选版本：`0.4.25`（versionCode `66`）。本轮变更是历史需求与 CI 测试矩阵整理、校验强化和缺失静态 UI runner 接线。

## 需求清单

Excel 文件：[需求清单与 CI 测试集.xlsx](需求清单与CI测试集.xlsx)

- “需求清单”：66 个最新有效功能点，按产品通用、直播、磁力搜索/解析/播放、任务、内容管理、架构和发布分类。
- “CI测试集”：20 组测试，记录入口、覆盖内容、执行位置和验证边界。
- 用户指定的 10 条磁力链接专项测试不纳入需求点、测试数据或自动化验证。

## 本轮 CI 修正

- 将 `verify_local_player_ui.py` 加入 `run_ui_regressions.sh`，使播放器 UI 矩阵声明和实际执行一致。
- 将 IPTV 测试描述限定为直播页面静态断言和 `IptvPlaylistParserTest` 仪器测试；当前 CI 不执行真实直播源端到端播放，因此不报告为通过。
- 移除未进入当前工作流的 `verify_video_formats.py` 作为自动测试入口；媒体兼容性点检只描述实际执行的 `ResourceFormatTest`。
- 工作簿校验器新增文件引用、Android 测试类存在性、CI runner 调用关系检查。
- Release 说明新增 `0.4.25` 中文变更摘要，版本号已递增。

## 本地校验状态

| 检查 | 结果 |
|---|---|
| Excel 重新生成 | 已生成：66 个需求点、20 组测试 |
| Excel/CI 映射校验 | 待执行；当前 Windows 环境无可用 Python 运行时 |
| 静态回归脚本 | 待执行；需要 CI Python 环境 |
| Android 构建、instrumentation、模拟器点检 | 待远程 CI |
| GitHub 推送与 Release | 待提交后执行；本轮需要验证 GitHub CLI 认证与连接 |

不能将待执行项记为通过。发布前应由 GitHub Actions 完成全量回归，并在成功后附上 run、APK 和 Release 链接。

## 执行方式

```powershell
powershell.exe -NoProfile -ExecutionPolicy Bypass -File scripts/build_requirements_workbook.ps1
.\scripts\run_full_ci.ps1 -PublishRelease
```