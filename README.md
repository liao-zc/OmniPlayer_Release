<!doctype html>
<html lang="zh-CN">
<head><meta charset="utf-8"><meta name="viewport" content="width=device-width, initial-scale=1"><title>OmniPlayer v0.4.31</title></head>
<body>
<h1>OmniPlayer v0.4.31</h1>
<p>OmniPlayer combines IPTV live playback with magnet search, download, cache, and playback. Shared app services live in core; magnet and live are independent Gradle library features.</p>
<p><a href="https://github.com/liao-zc/OmniPlayer/releases/tag/v0.4.31">下载 OmniPlayer v0.4.31</a> · <a href="https://github.com/liao-zc/OmniPlayer/actions/workflows/library.yml">完整构建、Android 回归与发布 CI</a> · <a href="docs/usage-zh.html">使用说明</a> · <a href="docs/report.html">v0.4.31 点检报告</a></p>
<h2>本次更新</h2>
<ul>
<li>电视直播控制栏按视频画面比例居中贴合，限制在实际显示画面内并缩小高度。</li>
<li>字体导入改为应用内文件夹浏览，文件夹层级提供返回和取消操作。</li>
<li>背景色样本使用更易区分、与颜色名称一致的淡色色值；删除过时的绝对路径快捷项。</li>
<li>更新下载在 Wi-Fi 短暂中断或服务器临时错误时续传；校验 HTTP Range、APK 包名和版本，并在 Release 提供 SHA-256 时验证安装包。</li>
</ul>
<p>全量 CI 与 Android 模拟器回归已通过；<a href="https://github.com/liao-zc/OmniPlayer/actions/runs/41638847168">运行记录</a> · <a href="https://github.com/liao-zc/OmniPlayer/releases/tag/v0.4.31">v0.4.31 Release（四种 ABI APK）</a>。</p>
<h2>项目资料</h2>
<ul>
<li><a href="docs/requirements-checklist.html">需求与 CI 测试索引</a></li>
<li><a href="docs/需求清单与CI测试集.xlsx">按功能模块拆分的需求与原子测试</a></li>
<li><a href="docs/code-test-traceability.html">代码与测试映射</a></li>
<li><a href="docs/architecture.html">软件架构</a></li>
</ul>
</body>
</html>