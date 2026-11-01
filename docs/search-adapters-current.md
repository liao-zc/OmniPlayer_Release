# v0.4.10 磁力搜索适配与点检报告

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
| dobt iframe 请求带上 Cookie、Referer、Origin | 已加入代码及静态回归 | GitHub CI 待运行；真实站点行为取决于站点响应策略 |
| dobt 搜索提交后能退出等待状态 | 已加入代码及静态回归 | 修复状态位未复位导致搜索必然等待超时的问题；仿真器搜索待运行 |
| 搜索“中文字幕”可完成并提取磁力 | 待公网 Android 验收 | 使用 `scripts/verify_dobt_subtitle_search.py` 安装 APK 并从 App 内搜索；只有返回磁力结果才判通过 |
| 添加时间、热度、文件数、大小、格式可见 | 部分通过 | 结果模型和列表有字段；缺失字段由来源页面未提供或站点结构变化造成，不伪造数值。真实 dobt 字段覆盖率待公网仿真器 artifact |
| BD / Pomo / 高清族按文章详情分 App 页 | 静态实现；公网验收待补 | 详情页结构适配各自独立；仅 fixture/实际站点回归通过后才能标为端到端通过 |
| 四种排序再次点选切换方向 | 已有代码；CI 待运行 | 排序菜单 UI 和 comparator 静态回归检查已加入 |
| 更新说明为中文 | 已配置 | Release 创建成功后需复核 GitHub Release 正文 |
| Android 构建及 APK | 待 CI | 当前工作站没有 Java、Gradle、Android SDK、ADB，不能本地构建或模拟器验收 |

## 可复用验证命令

```powershell
python scripts/verify_search_adapters.py
python scripts/verify_dobt_subtitle_search.py
```

第二条命令要求 Android API 35 仿真器运行、`adb` 可用且当前构建 APK 已安装到 CI 输出路径。完整的 `scripts/run_android_regressions.sh` 已将这条真实公网搜索放入每次 UI 回归。静态检查不能替代真实网页与 Android WebView 搜索闭环。报告会在 CI 结束后补充实际 run 地址和通过/失败结果。
