<!doctype html>
<html lang="zh-CN">
<head><meta charset="utf-8"><meta name="viewport" content="width=device-width, initial-scale=1"><title>OmniPlayer v0.4.35</title></head>
<body>
<h1>OmniPlayer v0.4.35</h1>
<p>OmniPlayer 提供电视直播、磁力搜索、下载与播放。共享能力位于 core；magnet 和 live 是独立 Gradle library feature。</p>
<p><a href="https://github.com/liao-zc/OmniPlayer/releases/tag/v0.4.35">OmniPlayer v0.4.35 Release</a> · <a href="https://github.com/liao-zc/OmniPlayer/actions/workflows/library.yml">完整 CI</a> · <a href="docs/usage-zh.html">使用说明</a> · <a href="docs/report.html">v0.4.35 点检报告</a></p>
<h2>本次更新</h2>
<ul>
<li>旧版默认下载路径迁移到 OmniPlayer，并保留已有下载文件。</li>
<li>任务列表用红色下载图标标示下载中，用黑色暂停图标标示已暂停，与播放图标区分。</li>
<li>恢复任务时校验资源身份并清理孤立、重复的下载记录。</li>
<li>更新检查和 APK 传输增加网络重试、断点续传与失败原因提示。</li>
<li>启动存储恢复和下载目录迁移移至后台，避免播放器退出或冷启动期间阻塞界面。</li>
<li>任务删除后立即从下载列表移除，并避免后台同步在清理结束前将其加回。</li>
<li>API 35 模拟器完成 65 项 Android 仪器测试和 3 项数据保留测试；播放器退出、主页重建与任务删除刷新回归通过。</li>
</ul>
<h2>项目资料</h2>
<ul>
<li><a href="docs/requirements-checklist.html">需求与 CI 测试索引</a></li>
<li><a href="docs/需求清单与CI测试集.xlsx">按功能模块拆分的需求与测试用例</a></li>
<li><a href="docs/code-test-traceability.html">代码与测试映射</a></li>
<li><a href="docs/architecture.html">软件架构</a></li>
<li><a href="docs/report.html">v0.4.35 功能点检报告</a></li>
</ul>
</body></html>
