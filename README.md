<!doctype html>
<html lang="zh-CN"><head><meta charset="utf-8"><meta name="viewport" content="width=device-width,initial-scale=1"><title>OmniPlayer</title><style>body{font:16px/1.65 system-ui,sans-serif;max-width:1000px;margin:2rem auto;padding:0 1.25rem;color:#222}h1,h2{line-height:1.3}a{color:#075d9c}li{margin:.35rem 0}</style></head><body>
<h1>OmniPlayer</h1>
<p>OmniPlayer 是 Android 磁力资源与 IPTV 直播播放器。应用由 <code>app</code> 组合 <code>core</code>、<code>magnet</code> 和 <code>live</code> 模块。</p>
<h2>功能模块</h2><ul><li><strong>磁力播放：</strong>站点搜索与分页、磁力解析、播放、缓存与下载、收藏和历史记录；全屏时支持左滑快退、右滑快进及点按暂停或恢复。</li><li><strong>电视直播：</strong>多 M3U/M3U8 源、分组频道、直播播放、收藏与观看历史。</li><li><strong>通用功能：</strong>显示与字体、背景、路径、软件更新和用户数据保留。</li></ul>
<h2>架构与需求</h2><ul><li><a href="docs/architecture.html">软件架构说明</a></li><li><a href="docs/requirements-checklist.html">功能需求与点检清单</a></li><li><a href="docs/code-test-traceability.html">功能点与代码函数、CI 用例映射</a></li><li><a href="docs/report.html">点检报告</a></li><li><a href="docs/usage-zh.html">使用说明</a></li><li><a href="THIRD_PARTY_NOTICES.html">第三方许可证说明</a></li></ul>
<h2>验证与发布</h2><p>运行 <code>scripts/run_full_ci.ps1</code> 可推送当前代码、启动 GitHub Actions 并下载 CI 报告和 APK；全部检查通过后可用 <code>-PublishRelease</code> 发布版本。公网磁力资源可用性和速度受做种、Tracker、网络与设备影响，测试报告会分别记录可验证的结果。</p>
</body></html>
