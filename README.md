<!doctype html>
<html lang="zh-CN">
<head><meta charset="utf-8"><meta name="viewport" content="width=device-width, initial-scale=1"><title>OmniPlayer v0.4.33</title></head>
<body>
<h1>OmniPlayer v0.4.33</h1>
<p>OmniPlayer 提供电视直播、磁力搜索、下载与播放。共享能力位于 core；magnet 和 live 是独立 Gradle library feature。</p>
<p><a href="https://github.com/liao-zc/OmniPlayer/releases/tag/v0.4.33">OmniPlayer v0.4.33 Release</a> · <a href="https://github.com/liao-zc/OmniPlayer/actions/workflows/library.yml">完整 CI</a> · <a href="docs/usage-zh.html">使用说明</a> · <a href="docs/report.html">v0.4.33 点检报告</a></p>
<h2>本次更新</h2>
<ul>
<li>直播页保留每个直播源最近一次成功解析的频道列表；只有手动刷新或切换源时才重新加载，失败时保留旧列表。</li>
<li>M3U、字体和目录浏览提供应用内返回上级与取消操作。</li>
<li>磁力全屏控制条在停止操作后自动隐藏；首帧显示前播放时间保持 00:00。</li>
<li>任务列表支持名称、大小、下载时间和下载速度排序，可切换升序与降序；删除文件默认勾选，也可取消。</li>
<li>移除面向用户的缓存入口；历史保存数据合并到下载列表，旧文件迁移到 OmniPlayer 下载目录并保留。</li>
<li>增加对应的原子需求和 CI 用例；逐条验收标准见 Excel 与点检报告。</li>
</ul>
<h2>项目资料</h2>
<ul>
<li><a href="docs/requirements-checklist.html">需求与 CI 测试索引</a></li>
<li><a href="docs/需求清单与CI测试集.xlsx">按功能模块拆分的需求与测试用例</a></li>
<li><a href="docs/code-test-traceability.html">代码与测试映射</a></li>
<li><a href="docs/architecture.html">软件架构</a></li>
<li><a href="docs/report.html">v0.4.33 功能点检报告</a></li>
</ul>
</body></html>