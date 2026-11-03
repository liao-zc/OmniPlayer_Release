# OmniPlayer 本轮需求清单、CI 审阅与点检报告

## 版本

候选版本：`0.4.25`（versionCode `66`）。本轮变更是历史需求与 CI 测试矩阵整理、校验强化和缺失静态 UI runner 接线。

## 需求清单

Excel 文件：[需求清单与 CI 测试集.xlsx](需求清单与CI测试集.xlsx)

- “需求清单”：66 个最新有效功能点，按产品通用、直播、磁力搜索/解析/播放、任务、内容管理、架构和发布分类。
- “CI测试集”：86 条用例（66 条逐功能点用例 + 20 条集成回归），逐条记录需求映射、测试入口、验收检查和执行边界。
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
| Excel 重新生成 | 已生成：66 个需求点、86 条测试用例（66 条逐项 + 20 条集成） |
| Excel/CI 映射校验 | 通过：PowerShell 核对工作表、66/86 数量、需求与用例一对一关系及测试脚本/类引用；Python 校验器已加入远端 CI，尚未运行 |
| 静态回归脚本 | 待执行；需要 CI Python 环境 |
| Android 构建、instrumentation、模拟器点检 | 待远程 CI |
| GitHub 推送与 Release | 未完成：前次 2 次及本轮追加 1 次推送均 TLS 连接重置；`gh auth status` 显示令牌无效，未触发远端 CI/Release |

不能将待执行项记为通过。发布前应由 GitHub Actions 完成全量回归，并在成功后附上 run、APK 和 Release 链接。

## 执行方式

```powershell
powershell.exe -NoProfile -ExecutionPolicy Bypass -File scripts/build_requirements_workbook.ps1
.\scripts\run_full_ci.ps1 -PublishRelease
```
## 远端尝试记录

- 本地提交：`e4c5478`（基线矩阵）、`3d9ad09`（逐需求拆分为 86 条用例）、`5fd01c4`（清单格式修正）。
- GitHub HTTPS 端口 TCP 可达，但 `curl`/`git push` 的 TLS 会话被重置；前次两次及本轮再次推送均失败。当前提交仍只在本地分支。
- `gh auth status` 报告账户令牌无效。未通过远端动作，故 Android CI、APK 构建和 `v0.4.25` Release 均尚未发生。
- 要继续远端发布，需要 GitHub HTTPS 连接恢复并通过 `gh auth refresh -h github.com` 重新认证；随后执行 `scripts/run_full_ci.ps1 -PublishRelease`。