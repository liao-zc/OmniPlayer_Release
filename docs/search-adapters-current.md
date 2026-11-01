# v0.4.10 磁力搜索适配与点检报告

> 后续复核：CI [run 41280250487](https://github.com/liao-zc/OmniPlayer/actions/runs/41280250487) 已完成。dobt App 查询“中文字幕”成功返回 15 条且四类元数据均为 15/15；独立 Chromium 页面返回空正文（0 条），因此 dobt 的浏览器集合对照不可比较，原下方“进行中”状态现更新为“源站浏览器基线不可用”。不得将这个结果写成 App 搜索失败，也不能声称该源已完成集合一致性验收。

## 本轮修改

- **BT 搜索（dobt）**：外层页面发现搜索 iframe 后，导航时转发外层 Cookie、Referer 和 Origin。每次搜索只导航一次，避免重复请求。
- **搜索状态**：在 iframe 页面检测到搜索框并提交关键词后，清除“等待表单提交”状态。进度回调与页面完成回调都可能先后发现搜索框，现两处都复位状态，避免扫描完成后仍等待超时。
- **dobt 结果筛选**：站点已按关键词筛选后，App 不再用资源标题做第二次关键词过滤；资源名优先取条目标题或 magnet 的 `dn`，不把外层“BT搜索”页面标题误当作文件名。
- **独立对照**：真实搜索工作流增加 Chromium 对照搜索“中文字幕”，并要求源站和 App 去重后的 BTIH 集合一致；保存浏览器网页、截图、源站/应用结果数和差集。
- **站点适配**：dobt 仍按其实际结果页抓取；BD、Pomo、高清族仍按文章详情逐篇抓取并按文章映射 App 页码，不共用 dobt 的页面解析方式。
- **排序**：匹配度、时间、热度、大小四类排序继续支持重复点选同一规则切换升序/降序。
- **更新说明**：Release notes 使用中文。

## 点检表

| 项目 | 结果 | 证据/限制 |
|---|---|---|
| dobt iframe 请求带上 Cookie、Referer、Origin | 通过 | API 35 仿真器诊断三项均为 true；真实搜索不再出现之前的代理协议错误 |
| dobt 搜索提交后能退出等待状态 | 通过 | 进度回调和页面完成回调都复位状态；搜索正常完成 |
| App 内搜索“中文字幕”并提取磁力 | 通过 | Android WebView 返回 15 条有效 magnet；截图与完整 JSON 在 [CI run 41277605315](https://github.com/liao-zc/OmniPlayer/actions/runs/41277605315) artifact |
| 添加时间、热度、文件数、大小均显示 | 通过（15/15） | 实测大小、日期、热度、文件数分别 15/15；来源未给字段时显示“—”而不伪造数值 |
| 资源文件名 | 通过 | 优先使用条目标题；没有标题时取 magnet 的 `dn`，不把“BT搜索”外层标题当文件名 |
| BD / Pomo / 高清族按各自文章结构映射 App 分页 | 静态与受控分页通过；公网逐源对照待补 | 与 dobt 直接结果适配分开；Android fixture 已过，实时网页核对仍在真实搜索 CI 中 |
| 四种排序再次点选切换方向 | 通过（代码/CI 回归） | 匹配度、时间、热度、大小共用升降序切换；静态检查与完整搜索分页回归通过 |
| 更新说明为中文 | 通过 | [v0.4.10 Release](https://github.com/liao-zc/OmniPlayer/releases/tag/v0.4.10) 正文已核对为中文 |
| Android 构建及完整 CI | 通过 | [CI run 41277605315](https://github.com/liao-zc/OmniPlayer/actions/runs/41277605315) 成功；API 35 构建、仪器测试、回归和 Release 完成 |
| Chromium 与 App 的 dobt BTIH 集合逐项对照 | 进行中 | Chromium 网络未自动创建 dobt iframe；备用代理/Cookie 路径已加入最新真实搜索 CI，结果出来后再更新 |

## 可复用验证命令

```powershell
python scripts/verify_search_adapters.py
python scripts/verify_dobt_subtitle_search.py
```

完整 CI 的 `scripts/run_android_regressions.sh` 已包含真实公网搜索；当前通过证据和截图/JSON artifact 链接在表格中。独立 Chromium 对照额外构造代理 iframe 和 Cookie，避免把静态检查误称为源站端到端通过。
