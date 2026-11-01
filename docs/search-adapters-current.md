# v0.4.18 搜索结果字段修复与实站点检报告

更新日期：2026-11-01

## 本轮修复

- **BT 搜索（mg.dobt.cc）**：将复制按钮的 `title="[]"` 视为控件占位符，不再把它显示为资源名；优先从同一搜索结果行提取实际文件名，再使用 magnet 的 `dn` 作为后备。搜索结果不再用“磁力链接”等操作文案充当文件名。
- **BD 电影首发站**：文章标题只用于搜索文章和映射结果页。进入文章后逐条提取磁力资源行中的真实文件名、文件大小和磁力地址，不再把文章标题用作资源文件名。
- **Pomo**：逐个处理详情页的磁力项，从复制属性/事件属性提取 magnet，从同一下载项提取名称和大小；复制按钮、下载按钮重复出现时按 BTIH 去重并保留大小。
- **高清族（HDzu）**：从资源表格/同一行复制控件提取真实文件名、大小和 magnet，避免遗漏大小或将分辨率“4K”误当成容量。

## 实际验证

GitHub Actions 使用 Android 35 模拟器安装 APK 并访问真实搜索源。字段完整性按每个返回结果逐项统计。

| 搜索源 | 搜索词 | App 结果数 | 真实文件名 | 有大小 | 有 magnet | 浏览器对照 |
|---|---:|---:|---:|---:|---:|---|
| BT 搜索（mg.dobt.cc） | 中文字幕 | 15 | 15/15 | 15/15 | 15/15 | App 搜索通过；独立 Chromium 被源站代理 iframe 分离，无法取得浏览器结果，未声称哈希对照通过 |
| BD 电影首发站 | 蜘蛛侠 | 66 | 66/66 | 66/66 | 66/66 | 通过，浏览器与 App 磁力哈希对照一致 |
| Pomo | 蜘蛛侠 | 44 | 44/44 | 44/44 | 44/44 | 通过，浏览器与 App 磁力哈希对照一致 |
| 高清族（HDzu） | 蜘蛛侠 | 20 | 20/20 | 20/20 | 20/20 | 通过，浏览器与 App 磁力哈希对照一致 |

dobt 15 条还都含有来源提供的时间、热度和文件数。独立浏览器失败原因是源站的代理 iframe 在自动化 Chromium 导航期间被分离/重定向至错误页；Android App 的内嵌搜索则实际返回 15 条结果。本报告只把 App 实搜记为通过，不把无法取得的浏览器数据算作对照通过。

## 截图和 CI 证据

- dobt App 实测截图：[dobt-subtitle-search-v0.4.18.png](screenshots/current-ci/dobt-subtitle-search-v0.4.18.png)
- 全量构建、模拟器回归和 Release：[Actions run 41311045967](https://github.com/liao-zc/OmniPlayer/actions/runs/41311045967)，59/59 项通过，发布 v0.4.18 四种 ABI APK。
- 四站实搜和浏览器对照：[Actions run 41311764768](https://github.com/liao-zc/OmniPlayer/actions/runs/41311764768)，四站 Android 字段校验通过；BD/Pomo/高清族浏览器对照通过；dobt Chromium 对照受源站 iframe 限制。
- 本轮代码和文档：[OmniPlayer v0.4.18](https://github.com/liao-zc/OmniPlayer/releases/tag/v0.4.18)

## 当前验收表

| 验收项 | 结果 | 证据 |
|---|---|---|
| dobt 不显示“磁力链接”或 `[]` 作为文件名 | 通过 | App 实搜 15/15 有真实名称；截图与 `verify_dobt_subtitle_search.py` |
| BD 使用文章中的磁力名称和大小，不使用文章标题 | 通过 | App 66/66 字段完整，浏览器/App 哈希一致 |
| Pomo 不漏文章中的磁力，名称和大小来自对应资源项 | 通过 | App 44/44 字段完整，浏览器/App 哈希一致 |
| 高清族逐条提取文件大小、名称和磁力 | 通过 | App 20/20 字段完整，浏览器/App 哈希一致 |
| dobt 搜索结果与独立浏览器逐哈希对照 | 未完成 | 源站代理 iframe 在 Chromium 中被分离；App 实搜正常，不能据此判断两端哈希一致 |

## 本地复核

```powershell
python scripts/verify_search_adapters.py
python scripts/verify_live_search_metadata.py
python scripts/verify_dobt_subtitle_search.py
python scripts/verify_real_search_revision.py
```
