# v0.4.12 磁力资源名称、大小与链接提取点检

更新日期：2026-11-01

## 本轮修复

本轮针对截图中的三类解析错误修改搜索适配器：

1. **BT 搜索（mg.dobt.cc）**：结果卡片中的“磁力链接”“格式待解析”是操作/状态文案，不再当作资源名。优先从当前磁力所在结果行提取文件标题，没有标题时再取 magnet 的 `dn`；不再使用搜索页标题填充文件名。
2. **BD 电影首发站**：文章标题只用于搜索结果文章分页；进入文章后按每条磁力所在的资源行提取实际文件名、大小和链接，不将文章标题用作磁力文件名。
3. **Pomo**：解析 `data-url`、复制按钮上的磁力属性及 `onclick` 中的磁力链接；名称从磁力链接文字读取，大小从同一下载条目及其相邻文件大小字段读取。每条链接独立处理，避免文章中的多条资源只取到部分结果。
4. **高清族（HDzu）**：解析资源表格每一行的磁力、标题属性/显示名称和方括号大小；同一行中的“复制”按钮链接会去重，不会遗漏或错配大小。

四个来源均按各自页面结构解析。文章型来源仍按文章映射应用分页；磁力资源名称不再受文章标题或搜索关键词二次过滤。仅当源站提供了大小或 magnet 的 `xl` 字段时才报告实际大小，不推算或伪造数值。

## 点检

| 项目 | 结果 | 验证方式 |
|---|---|---|
| dobt 不显示“磁力链接 / 格式待解析”作为文件名 | 待 CI | Android WebView 结果夹具含操作文案与独立文件名；同时运行 dobt“中文字幕”实搜 |
| dobt 文件名取自结果行或 `dn` | 待 CI | 夹具不提供 `dn`，验证从真实结果行读取文件名 |
| BD 不把文章标题当磁力文件名 | 待 CI | 搜索页夹具含文章标题，详情页夹具含两条不同资源名和大小 |
| Pomo 读取 `data-url`/复制属性并保留多条磁力 | 待 CI | 夹具使用 `.download-item`、`.file-size`、`data-url` 和 `onclick`，要求两条资源都提取成功 |
| 高清族提取资源行标题和大小 | 待 CI | 夹具使用真实结构的 `<tr>`、`.open-url[title]`、`data-clipboard-text` 与 `[93.76GB]` 样式 |
| 四站资源名、大小和 magnet 均关联到同一结果 | 待 CI | 新增 Android WebView 仪器测试，逐条断言标题、大小文本、字节数及磁力条数 |
| 四站公网 App 实测 | 待 CI | `scripts/verify_live_search_metadata.py` 搜索 dobt“中文字幕”及 BD/Pomo/高清族“蜘蛛侠”，保存截图和逐项 JSON；外部站点拦截或无结果会记录为未通过/不可验，不记作通过 |

已核对的公网页面结构：Pomo 搜索页及详情页可读取到 `.download-item`、`.x-dbjs-download-link[data-url]`、`.file-size` 和复制控件；高清族详情页使用含 magnet 和 `[大小]标题` 的表格行。当前执行环境对 BD 详情页请求返回 403，因此不会把该次请求描述为完成公网验收；CI Android 夹具仍会验证 BD 的逐资源提取逻辑。

## 可复用检查

```powershell
python scripts/verify_search_adapters.py
.\gradlew.bat :app:connectedDebugAndroidTest
```

完整 Android CI 还会运行新加的 `SearchAdapterWebViewTest`。真实公网结果和截图由 `scripts/verify_live_search_metadata.py` 写入 `manual-shots/live-search-metadata.json` 及 `metadata-*.png`。

## Release

本轮版本为 OmniPlayer v0.4.12。只有全量构建、仪器测试及模拟器回归通过后，才将测试 APK 发布到 GitHub Release；资产链接和最终点检状态以本文件的后续 CI 更新为准。
