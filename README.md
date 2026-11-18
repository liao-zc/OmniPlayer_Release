<!doctype html>
<html lang="zh-CN">
<head><meta charset="utf-8"><meta name="viewport" content="width=device-width,initial-scale=1"><title>OmniPlayer 0.5.49</title></head>
<body>
<h1>OmniPlayer 0.5.49</h1>
<p>OmniPlayer 是一款 Android 视频应用，提供磁力播放、电视直播和网络播放三项独立功能，并通过共享播放器、文件选择和设置能力保持一致体验。</p>
<h2>主要功能</h2>
<h3>磁力播放</h3>
<ul>
<li>搜索多个磁力资源站点（包含 clg.im、ciliduo.org），通过站点公布页动态取得磁力多中转地址和当前搜索站点，入口页 WebView 协议失败时也可继续进入搜索，并等待站点提交脚本就绪后再提交关键词；支持站点原生分页、排序、去重、历史和收藏管理，站点不可达时提示搜索未完成。</li>
<li>添加磁力下载任务，支持后台继续下载、播放优先调度、暂停、继续、排序和删除；选择删除文件时清理任务文件及专属文件夹，已完成且保留文件的任务可在回收站恢复或清空。</li>
<li>边下边播按已校验的分片读取，播放所需的尾部索引也可等待下载完成后继续读取；播放器提供进度拖动、倍速、音轨与字幕、全屏和播放记忆等控制。</li>
<li>&#x64AD;&#x653E;&#x63A7;&#x5236;&#x6761;&#x6839;&#x636E;&#x5C4F;&#x5E45;&#x7D27;&#x51D1;&#x9002;&#x914D;&#xFF0C;&#x4E00;&#x884C;&#x5B8C;&#x6574;&#x663E;&#x793A;&#x64CD;&#x4F5C;&#x56FE;&#x6807;&#xFF1B;&#x8FDB;&#x5EA6;&#x6761;&#x767D;&#x8272;&#x4EE3;&#x8868;&#x5DF2;&#x4E0B;&#x8F7D;&#x6216;&#x7F13;&#x51B2;&#x7684;&#x533A;&#x95F4;&#xFF0C;&#x7070;&#x8272;&#x4EE3;&#x8868;&#x672A;&#x52A0;&#x8F7D;&#x533A;&#x95F4;&#xFF0C;&#x5706;&#x5F62;&#x6ED1;&#x5757;&#x4EE3;&#x8868;&#x5F53;&#x524D;&#x64AD;&#x653E;&#x4F4D;&#x7F6E;&#xFF1B;&#x4E0B;&#x8F7D;&#x65F6;&#x663E;&#x793A;&#x8FDE;&#x63A5;&#x8282;&#x70B9;&#x6570;&#x3002;</li>
</ul>
<h3>电视直播</h3>
<ul>
<li>导入、保存、刷新和管理 M3U 直播源及频道列表。</li>
<li>使用应用内播放器播放频道，并管理频道收藏与观看历史。</li>
</ul>
<h3>网络播放</h3>
<ul>
<li>搜索优酷、爱奇艺、腾讯视频、芒果 TV 和 bilibili 的公开视频内容；网页搜索回退从开始加载起有 25 秒总超时。</li>
<li>查看站点详情和逐集列表；统一剧集名称显示，并在 VIP 剧集末尾标注 VIP。</li>
<li>优酷、爱奇艺、腾讯和芒果优先使用站点脚本；12 秒内没有提交公开媒体时，恢复媒体探测和已启用的备用解析线路；脚本下载保留 jsDelivr、GitHub 原源和本地缓存回退。</li>
<li>剧集详情收藏统一汇总到任务收藏列表；播放器提供下载和取消下载入口。</li>
<li>网播下载在后台继续运行，应用再次打开时自动恢复未完成任务；选择删除文件时清理媒体、临时文件和专属目录，已完成且保留文件的下载可在回收站恢复或清空。</li>
<li>网播设置包含网站管理、下载位置、脚本配置和解析源设置。</li>
<li>VIP、登录或 DRM 限制内容按站点权限提示，不绕过访问限制。</li>
<li>解析线路在主页面或内嵌播放器报告有声播放时保持；停止播放并经过宽限期后继续切换；单独媒体请求不会卡住解析等待界面。</li>
</ul>
<h3>通用功能</h3>
<ul>
<li>独立的磁播、直播、网播设置以及统一的通用设置。</li>
<li>应用内文件和文件夹选择、主题与字体设置、软件更新（支持断点续传，进度轻量刷新）。</li>
<li>下载、收藏、设置和历史保存在应用数据目录；同一应用身份升级时保留用户数据。</li>
</ul>
<h2>下载与项目资料</h2>
<p>最新 APK、SHA-256 校验文件和中文版本说明：<a href="https://github.com/liao-zc/OmniPlayer_Release/releases">OmniPlayer_Release Releases</a>。发布包包含 arm64-v8a、armeabi-v7a、x86 和 x86_64 架构。</p>
<p><a href="docs/architecture.html">软件架构</a> | <a href="docs/usage-zh.html">使用说明</a> | <a href="docs/requirements-checklist.html">需求与 CI 点检表</a> | <a href="docs/report.html">点检报告</a> | <a href="docs/delivery-rules.html">交付规则</a></p>
</body></html>
