<div align="center">

# OmniPlayer

### 电视直播、影视播放、磁力播放和网络视频，一站浏览、播放与管理

[![Latest release](https://img.shields.io/github/v/release/liao-zc/OmniPlayer_Release?display_name=tag&label=最新版)](https://github.com/liao-zc/OmniPlayer_Release/releases)
[![Android](https://img.shields.io/badge/Android-7.0%2B-3DDC84?logo=android&logoColor=white)](https://github.com/liao-zc/OmniPlayer)
[![License: MIT](https://img.shields.io/badge/License-MIT-blue.svg)](LICENSE)

**当前版本：v0.7.12** · 支持 Android 7.0 及以上

找频道、搜视频、看剧集、管理下载……OmniPlayer 将电视直播、影视内容、磁力资源和网络视频入口整合在一个 Android App 中。从内容浏览、视频播放到收藏、历史记录和下载任务管理，都可在应用内完成。

</div>

<p align="center">
  <img src="https://mmbiz.qpic.cn/sz_mmbiz_png/icYHlkoca4vZ6WcMvWoYjjq1K7OECicC2JUvTvEkUbFNjHhNVxR0HjkY24FoexndU36ibt27eia7QFnoCnJDCT5ffF1CaeiaZXkpVLwFngF4YdAs/640?wx_fmt=png&amp;from=appmsg&amp;watermark=1#imgIndex=0" alt="OmniPlayer 首页，按内容类型进入电视直播、影视、磁力和网络视频" width="720">
</p>

## 电视直播：导入频道列表，分类浏览

添加在线直播列表，或导入设备中的直播源文件。频道可按分类浏览和搜索，也能切换不同直播源。若直播源提供台标或节目单，应用会在频道列表或播放页面显示相应信息。切换频道时会复用播放器并及时释放卡顿线路，避免播放卡住影响操作。

<p align="center">
  <img src="https://mmbiz.qpic.cn/sz_mmbiz_png/icYHlkoca4vbBA73tojbgicZWlgySD2wgLU09zPQicrOSRcUkypCFkVHMWB9dxa5ZaBicAcTKVfttSZN4uwuiaTBrGTJFcWBae4sYHsF3ELoAaB4/640?wx_fmt=png&amp;from=appmsg&amp;watermark=1#imgIndex=1" alt="电视直播页面，展示频道分类、频道列表和节目单入口" width="720">
  <img src="docs/images/tv-source-editor.png" alt="直播源管理与编辑界面，可添加在线地址或导入本地文件" width="720">
  <img src="docs/images/tv-route-picker.png" alt="电视直播频道线路选择界面，展示线路及响应时间" width="720">
  <img src="docs/images/tv-live-player.png" alt="电视直播播放器、频道列表与分类浏览界面" width="720">
</p>

## 影视播放：浏览海报，搜索片名，选择剧集

影视首页以海报展示推荐内容，可手动刷新推荐列表，也可搜索片名、查看影片详情并选择剧集和播放线路。收藏和观看记录方便之后继续查找。播放已下载一部分的影片时会优先读取本机已下载内容，仅通过网络补取缺失部分。

<p align="center">
  <img src="https://mmbiz.qpic.cn/sz_mmbiz_png/icYHlkoca4vavgS8LrXuymXxTgdmq7tWRwaAbUBelJ2wFugTib1Pd8REMlAl3uXiaXufhvEU7P3WkEgN3gF4H2C34ntxia7bahicQRSjkl6D84Pg/640?wx_fmt=png&amp;from=appmsg&amp;watermark=1#imgIndex=3" alt="影视播放首页，以海报展示推荐影片" width="720">
  <img src="https://mmbiz.qpic.cn/sz_mmbiz_png/icYHlkoca4va4cLyVH0hZia8J0tdPjGgpnAqOtPkUwCS0JlkriaADh53CPIGMQDXCG2ML1PxO4lTgcEDvtP5yTIWDTaQa53OyNic9n6OFTsjUR8/640?wx_fmt=png&amp;from=appmsg&amp;watermark=1#imgIndex=4" alt="影视播放中的剧集选择界面" width="720">
</p>

## 磁力播放：搜索资源，选择播放或下载

输入关键词搜索资源，也可粘贴磁力链接或电驴链接。结果会展示文件名、格式、大小等信息，可按需播放、收藏或加入下载任务；排序选择会在翻页、切换引擎和下次搜索时保留。播放器实时诊断信息支持“复制”和“关闭”同排操作，播放页不再提供磁力与电驴互相跳转搜索入口。一个资源含多个文件时，可以选择要下载的文件。

<p align="center">
  <img src="docs/images/magnet-search-results.jpg" alt="磁力搜索结果，可查看资源并选择播放或下载" width="720">
  <img src="docs/images/magnet-player-controls.png" alt="磁力资源播放器界面与播放控制" width="720">
  <img src="docs/images/magnet-task-list.jpg" alt="磁力下载任务列表与任务状态管理" width="720">
</p>

## 网络视频：浏览站点，集中搜索

浏览已配置的网站内容，搜索视频并选择剧集。优酷、爱奇艺、腾讯视频、芒果TV、哔哩哔哩分别按各自官网返回搜索结果，站内无结果时不填充其他来源；全网视频入口使用自身站点结果，接口无数据时自动补用备用目录，与五个视频站点互不影响。搜索响应更快并保留加载提示，避免白屏。剧集列表显示原始分集名称；可在脚本配置中管理解析源，并为五个视频站点分别设置已启用的默认解析源。收藏、下载任务以及按搜索、播放、下载分段管理的历史记录也可在应用内查看和清理。磁力、网络、影视的搜索历史下拉列表样式统一，单次最多显示 8 条，超出可上下滑动查看。播放已下载一部分的视频时会优先读取本机已下载内容，仅通过网络补取缺失部分。

<p align="center">
  <img src="https://mmbiz.qpic.cn/mmbiz_png/icYHlkoca4vYo6huZvzXVICe9na8ONZ9Sia9BNKHsOxR6J9n6BDHqKKqa5avm1ibJibc7PQU79rbrQaay1vgZWw7t0RjiaRgsVN97zmb6kU5NZg8/640?wx_fmt=png&amp;from=appmsg&amp;watermark=1#imgIndex=5" alt="网络视频搜索入口与结果浏览" width="720">
  <img src="https://mmbiz.qpic.cn/mmbiz_png/icYHlkoca4vZsQiahbIicX48zTILbs2DB3UuGTacVFHz414aAvv5DgWeuw8EzeEQhffjfSnOI0ZoRIFdRx46jn6o9h2Pjqay4TzKPlCv2Eiaf3A/640?wx_fmt=png&amp;from=appmsg&amp;watermark=1#imgIndex=8" alt="网络视频搜索结果页面" width="720">
</p>

## 播放器与下载任务：常用操作集中处理

播放器提供播放暂停、进度拖动、快退快进、倍速、字幕或音轨选择、选集和全屏控制。下载任务页集中显示任务状态，可暂停、继续、排序和批量管理；历史记录与收藏便于找回内容。

<p align="center">
  <img src="https://mmbiz.qpic.cn/sz_mmbiz_png/icYHlkoca4vaJXLVgcX8ccZ1yebPr8CVbLNW0HImx6V5dzzLBEXO3kBRTutLbqf6icd3UiazcVibtzhwCvBtiaqg7FQLa4PO7GDNdk3KLvZGVdXc/640?wx_fmt=png&amp;from=appmsg&amp;watermark=1#imgIndex=14" alt="播放器中的播放控制和选集" width="720">
  <img src="https://mmbiz.qpic.cn/mmbiz_jpg/icYHlkoca4vYyKqq7ibiaYYaF2ZkKprmNkvXQI8nt7oAVMjZcsHFmU2ib09Z8oDEE0Vp3EzY7PFxfMCtmnxVmwfQWlgKKUhcsMVSNJ1v0icMoiaBk/640?wx_fmt=jpeg&amp;from=appmsg&amp;watermark=1#imgIndex=15" alt="OmniPlayer 功能与设备使用说明图片" width="720">
</p>

## 手机、平板与 Android TV

OmniPlayer 支持 Android 7.0 及以上设备，并提供手机、平板和 Android TV 启动入口。实际显示和遥控操作会因设备及系统版本而异。

不同来源提供的频道、影片、剧集和播放线路各有差异。部分播放或下载操作会按应用当前使用规则要求激活，具体以应用内提示为准；电视直播不受此限制。

## 开始使用

1. 前往 [Releases 下载最新版](https://github.com/liao-zc/OmniPlayer_Release/releases)。
2. 打开应用，选择电视直播、磁力播放、网站播放或影视播放。
3. 选择内容或配置自己的来源；之后可在对应功能中管理任务、收藏和历史。

OmniPlayer 不托管视频文件或第三方网站内容。播放结果取决于所选来源、网络状况和对应服务的可用性。请遵守所在地法律及内容来源的使用规则。

## 项目信息

- **平台：** Android 7.0 及以上
- **开源协议：** [MIT License](https://github.com/liao-zc/OmniPlayer/blob/main/LICENSE)
- **使用说明：** [中文使用指南](docs/usage-zh.md)
- **版本下载：** [OmniPlayer Releases](https://github.com/liao-zc/OmniPlayer_Release/releases)

如果 OmniPlayer 对你有帮助，欢迎在 GitHub 点星，也欢迎提交建议和改进。
