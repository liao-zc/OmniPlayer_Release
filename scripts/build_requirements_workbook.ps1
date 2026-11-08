$ErrorActionPreference = 'Stop'
Add-Type -AssemblyName System.IO.Compression
Add-Type -AssemblyName System.IO.Compression.FileSystem

$requirementsText = @'
ID|模块|功能点|最新需求简述|关联测试ID|源码点检
G01|产品与通用|品牌与主页入口|名称为 OmniPlayer；主页保留电视直播、磁力播放，不提供本地视频入口。|CI-01,CI-06|源码有实现；设备回归待 CI
G02|产品与通用|主页导航|全局底栏保留首页和设置；磁力功能内部底栏为播放、任务、收藏、历史。|CI-06,CI-13|源码有实现；设备回归待 CI
G03|产品与通用|设置分区|主页设置统一收纳通用、磁播、直播、软件说明；磁播/直播局部设置只显示本功能选项且值同步。|CI-06,CI-07|源码有实现；分屏同步待设备验收
G04|产品与通用|显示与字体|提供小号字体预设；提供标准字体预设；提供大号字体预设；提供超大字体预设；支持字号滑块自定义；支持楷体、宋体、黑体等字体类型；支持导入字体；显示与字体设置位于通用设置并同时作用于直播和磁播。|CI-07|有存储与界面检查；导入流程待设备验收
G05|产品与通用|背景颜色|可改背景；雾蓝、暖白等每个颜色名称前的圆形样本使用对应背景色的精确色值；浅色样本有清晰描边便于辨认。|CI-07|颜色值有仪器测试；圆形色样静态检查与截图加入 CI
G06|产品与通用|屏幕旋转|主页、设置、搜索、播放、直播和列表均适配横竖屏。|CI-06,CI-13|部分页面有运行检查；全部页面仍需截图巡检
G07|产品与通用|应用图标|青绿色背景、无英文标记的 OmniPlayer 图标。|CI-01|资源存在性可静态检查；桌面显示待设备确认
G08|产品与通用|软件说明|版本号与实际构建一致；软件说明独立于通用设置，发布说明用中文。|CI-15|构建版本可检查；远端版本待 Release
G09|产品与通用|更新下载控制|可开启或关闭自动检查更新；可手动检查更新；下载时显示进度；下载中断后可从已下载位置续传；下载过程中可暂停；暂停后可继续。|CI-15|部分更新流有测试；本机未执行
G10|产品与通用|安装更新闭环|下载完成后可调起系统安装确认；安装成功后不重复弹出安装器；已安装版本匹配的旧安装包可清理；安装失败时保留可续装文件。|CI-15|安装状态仪器测试已配置；待 CI
G11|产品与通用|用户数据保留|升级后保留通用设置；升级后保留磁力收藏；升级后保留播放与搜索历史；升级后保留下载和缓存任务记录；升级后保留缓存文件；升级后保留下载文件；保持目录不变时可重新关联原文件；安装签名兼容时可覆盖升级。|CI-16|迁移/恢复测试已配置；待 CI
G12|产品与通用|路径选择器导航|选择缓存、下载、字体和 M3U 文件时有应用内返回/取消，并支持系统返回。|CI-06,CI-07|静态和 UI 检查部分覆盖
G13|产品与通用|字体目录浏览|字体选择在应用内浏览设备目录；每层提供明确的返回上级按钮；可随时取消回到字体设置；仅接受有效 TTF/OTF 文件。|CI-22|应用内目录导航与格式校验需纳入回归
G14|产品与通用|背景色名称与样本|雾蓝、暖白、浅绿、浅灰和淡紫使用视觉上可辨识且与名称一致的淡色；圆形样本与实际页面背景使用相同色值。|CI-24|色值映射和仪器截图回归
G15|产品与通用|更新下载与安装包校验|Wi-Fi 短暂断连或服务器临时错误时有限次数自动续传；严格验证 HTTP Range 起点；使用可用 SHA-256 校验和；安装前验证 APK 包名和版本；校验失败不交给系统安装器。|CI-21|受控 Range 策略和 APK 完整性回归
M22|磁力设置|目录选项精简|删除失效或冗余的绝对路径快捷按钮；保留明确的目录选择器和当前已保存目录。|CI-23|界面静态及截图回归
M23|磁力播放|磁播标题样式|磁力播放主界面标题使用粗体；字号与电视直播标题一致。|CI-40|标题样式静态检查和模拟器截图
M24|内容管理|失败提示去重|播放列表中同一失败原因只显示一次；失败状态仍清晰可见。|CI-41|列表显示条件检查
M25|磁播设置|更新入口归一|磁播设置页面不显示重复的软件更新入口；主页设置的软件说明仍能进入更新功能。|CI-42|设置导航源码检查
M26|内容管理|删除任务彻底清理|确认删除并选择清除本机文件后，删除选中文件及空目录；最后一个已选文件被删除时同时清除任务、种子元数据、节点记录和下载历史。|CI-43|本地文件树和持久化记录仪器测试
M27|磁力播放|磁播设置图标|磁力播放右上角使用齿轮图标；图标样式与电视直播一致且可打开磁播设置。|CI-44|图标与点击行为源码检查
G16|产品与通用|设置标题样式|设置页面“设置”标题使用粗体。|CI-45|标题样式源码检查和模拟器截图
G17|产品与通用|自动更新默认开启|新安装时自动检查更新开关默认打开；用户主动关闭后的选择仍保留。|CI-69|检查设置默认值与显式关闭状态保存
G18|产品与通用|备用更新仓|自动更新先查主仓；主仓为私有、不可访问或请求失败时，再查公开 OmniPlayer_Release 仓并获取匹配设备架构的 APK 和更新说明。|CI-75|主仓失败后回退到公开仓；主仓成功时不重复查询备用仓。
L01|电视直播|默认直播源|默认使用 testingcf IPTV_ALL；iptv-org 保留为非默认备用源。|CI-08|源码有默认项；实站质量未验证
L02|电视直播|多源管理|可添加多个直播源；可编辑和删除直播源；可切换直播源；可直接输入或粘贴源地址；可选择手机内的 M3U 文件导入。|CI-08|源码有设置入口；文件选择设备测试待 CI
L03|电视直播|切源刷新与记忆|切换源后立即刷新列表；再次进入恢复上次选择。|CI-08,CI-09|源码有状态持久化；设备回归待执行
L04|电视直播|M3U 解析|解析并保留 EXTINF 频道名称；解析并保留频道分组；解析并保留台标地址；解析并保留完整播放 URL；直播时长不得被错误限制为固定 30 秒。|CI-08|新增解析仪器用例；真实播放仍待测试
L05|电视直播|频道列表信息|显示频道名称；显示频道台标；显示频道分组；显示连接耗时或连接状态；频道名称左对齐且单行显示；可按分组快速筛选频道；频道选择区域采用浅色背景。|CI-09|源码可见；截图及网络测量待设备验收
L06|电视直播|直播控制栏|控制栏嵌入视频播放区域并锚定播放器底部；控制栏不遮挡频道标题或视频主体文字；不显示点播视频进度条；不显示会造成时间回退的暂停控件；缓冲时仅显示一个缓冲提示；显示实时连接速度；连接速度按网络状态区分颜色。|CI-09|源码与控件层级检查；截图加入 CI
L07|电视直播|频道内切换|播放页内可以打开频道选择器；频道选择器可按分组筛选；频道选择器可切换到任意频道；从收藏频道进入播放页时仍可选择全部频道。|CI-09|源码可见；UI 自动操作覆盖不足
L08|电视直播|全屏与返回|全屏隐藏系统栏；退出全屏回到原播放页而不是频道主页；返回逐级执行。|CI-09|源码可见；旋转及设备测试待 CI
L09|电视直播|收藏管理|可收藏频道；可取消收藏频道；收藏汇总所有直播源的频道；删除源后保留收藏条目和播放地址；支持单个删除收藏；支持多选删除收藏。|CI-08,CI-12|本地存储与历史测试部分覆盖
L10|电视直播|观看历史|记录观看频道；可单条、多条或全部清除；源删除不抹掉历史记录。|CI-08,CI-12|已有历史仪器测试；界面操作待 CI
L11|电视直播|失效入口处理|不显示失效的画中画按钮；功能入口必须可用且不可遮挡播放操作。|CI-09|静态按钮检查；真实画中画不列为已验证
L12|电视直播|直播控制台尺寸与贴合|控制栏宽度受实际视频画面边界约束；全屏时根据视频宽高比居中适配，控制栏不伸出画面；控制栏保持紧凑高度并以轻量半透明方式叠加在视频底部。|CI-25|宽高比布局静态回归及播放器界面截图
L13|电视直播|设置标题左对齐|“直播设置”标题紧跟返回按钮显示在左侧；标题不居中。|CI-65|标题栏布局静态检查
L14|电视直播|底部操作按钮统一|“添加直播源”和“保存直播源”使用相同按钮风格；两者字体样式和高度一致。|CI-66|按钮类型、修饰符和尺寸静态检查
L15|电视直播|手机M3U文件导入|选择手机 M3U 文件后立即解析频道；解析成功后地址字段显示所选文件的原始路径；使用该路径仍可重新读取并解析频道。|CI-67|受控本地M3U仪器测试与地址字段源码检查
L16|电视直播|空频道列表自动刷新|打开直播页时若当前源没有有效频道列表，自动按当前直播源加载；存在有效列表时不自动刷新。|CI-68|无效缓存触发加载的源码检查及设备回归
L17|电视直播|源设置按钮样式|“添加直播源”和“保存直播源”使用浅青绿按钮；两个按钮宽度和高度一致；按钮高度为 44 dp。|CI-73|按钮色值、类型与尺寸源码检查及 UI 截图
S01|磁力搜索|搜索引擎配置|保留现有源；移除美剧迷；默认 BDFlix；支持自定义、编辑、删除，最多 10 个。|CI-03,CI-05|设置迁移测试已配置；待 CI
S02|磁力搜索|站点专属解析|dobt、BD、Pomo、HDZU 等按各自 DOM 解析，不用一个通用规则代替所有站点。|CI-03|WebView 夹具有覆盖；实站访问另记
S03|磁力搜索|实际资源字段|每条结果显示磁力对应的真实文件名；每条结果显示准确文件大小；每条结果显示资源格式；每条结果显示发布日期或做种日期；每条结果显示可获取的热度；每条结果显示可获取的文件数；每条结果显示对应磁力链接。|CI-03|解析夹具覆盖部分字段；需逐源补齐
S04|磁力搜索|文章型搜索|BD、Pomo、HDZU 从搜索文章进入详情，提取详情内每条磁力自己的名称、大小和链接。|CI-03|WebView 夹具覆盖；实站数据待核验
S05|磁力搜索|搜索结果去重|相同磁力/BTIH 只显示一次；展示文件名而非按钮文案或文章标题。|CI-03,CI-05|静态与 WebView 测试覆盖
S06|磁力搜索|源站分页|应用页码与源站页码一一对应；只过滤没有磁力链接的条目；保留源站该页中全部含磁力的资源；不在应用内额外限制每页条数；翻页后请求对应源站页；可点击javascript:void(0)分页项并执行源站页内点击处理；能识别layui当前页标记并在页码窗口滚动后继续下一页；源站显示的总页数过期或较小时仍以有效下一页链接为准继续翻页；dobt 下一页主文档或代理页发生超时、408/429 或 5xx 时最多自动重试两次；重试仍失败时显示稳定的搜索未完成状态并允许返回。|CI-04,CI-05|dobt/clg63 夹具模拟总页数为 5 但连续提供第 6 页及以后
S07|磁力搜索|页码操作|显示当前页码；显示总页数；上一页按钮可用且请求前一页；下一页按钮可用且请求后一页；可输入页码跳转；从搜索结果返回时回到上一级搜索页面。|CI-04,CI-05|受控分页与静态回归已配置
S08|磁力搜索|排序|可按时间排序；可按热度排序；可按匹配度排序；可按文件大小排序；再次点击当前排序规则时切换升序和降序；排序控件状态与实际结果顺序一致。|CI-05|界面静态检查；结果排序行为待设备回归
S09|磁力搜索|搜索历史|搜索框旁有历史入口；保存最近 50 条，可选历史词重搜。|CI-05,CI-12|历史存储有静态检查
S10|磁力搜索|搜索状态与返回|搜索时仅显示进度；失败/未完成有稳定提示和返回；无空白死路；关闭无关网页验证提示。|CI-05|部分静态检查；网络异常 UI 待设备验证
S11|磁力搜索|广告与网页元数据|自动关闭可关闭广告；隐藏引擎来源、采集网站等多余字段。|CI-03,CI-05|搜索脚本检查；站点广告样本覆盖不足
S12|磁力搜索|复制磁力|可从资源文件选择界面复制当前文件对应磁力链接。|CI-05,CI-13|源码和可访问性回归；手动复制待设备验收
S13|磁力搜索|移除旧搜索源|内置列表不含 clg.im；升级时清除已保存的 clg.im；保留 clg63.top；旧默认源自动切换到可用源。|CI-70|搜索源迁移仪器测试
M01|磁力解析|元数据与状态|区分元数据、Peer、握手、有效数据、缓冲等状态；失败信息持续可见且有重试/诊断。|CI-10,CI-11|状态策略测试有覆盖；公网节点受资源影响
M02|磁力解析|文件列表与大小|解析后显示每个文件的真实文件名；解析后显示文件类型；解析后显示准确文件大小；元数据已知时立即展示，不等待首个数据分片；未知元数据明确显示读取中。|CI-10,CI-17|文件元数据代码可见；未知容器时长只能读取中
M03|磁力解析|任务并发|播放中的资源获得最高数据优先级；最大下载数量默认值为 5；所有需要保留的数据统一进入下载任务；已完成任务不占活动任务数量。|CI-10,CI-11|任务槽位仪器测试；本轮 CI 待运行
M04|磁力播放|边下边播|首个所需分片可读后即可开始播放；播放跳转后优先请求目标位置附近分片；播放不要求先达到固定缓存百分比；未缓存位置读取可等待并可取消。|CI-10,CI-13,CI-17|受控播放测试；公网速度取决于 Peer/网络
M05|磁力播放|播放信息|元数据可用时立即显示视频总时长；元数据可用时显示分辨率；元数据可用时显示文件大小；实时显示下载进度；暂不可得的字段明确标注读取中并在信息到达后刷新。|CI-10,CI-13|信息行源码检查；设备截图待 CI
M06|磁力播放|单一播放进度条|播放器只显示一根播放进度条；播放进度条支持拖动跳转；已校验下载范围以白色叠加显示；下载区间随任务状态实时更新；进度条上方显示下载速度；不另显示重复的横条。|CI-10,CI-13|覆盖算法仪器测试；叠加 UI 尚待截图回归
M07|磁力播放|播放器控制|内置播放器提供播放/暂停；内置播放器提供前进/后退；内置播放器提供倍速；内置播放器提供全屏；内置播放器提供音轨/字幕选择；控制图标尺寸统一且清晰。|CI-13|静态和旧 UI 测试；本轮尺寸更新待 CI
M08|磁力播放|全屏与旋转|全屏真实铺满；退出仍保留播放；时间、总时长、拖动进度正常；旋转不丢控制条。|CI-13|已有控制条静态检查；设备截图未执行
M09|磁力播放|画质和音轨|默认选择原画轨道；仅列出资源中实际存在的低分辨率轨道；用户可切换到低分辨率轨道；用户可选择实际存在的音轨。|CI-13,CI-14|轨道选择界面测试部分覆盖
M10|磁力播放|字幕|自动加载同目录匹配字幕；存在多个字幕文件时可手动选择；音轨/字幕入口使用简洁图标；切换字幕后当前播放不中断。|CI-13,CI-14|静态检查有部分覆盖；多格式设备验证待补
M11|磁力播放|本地秒播与已下载数据复用|再次打开完整下载文件时从本地文件播放；本地数据完整时不重新请求节点或重复下载；离开播放页后已下载内容仍可从播放或任务列表访问。|CI-10,CI-11|策略/存储测试已有；秒播设备计时待 CI
M12|磁力播放|播放点记忆|同一文件再次播放从上次位置继续；手动拖动后恢复新位置。|CI-10|存储策略测试覆盖
M13|磁力播放|多文件切换|播放器内可切换到上一个视频文件；播放器内可切换到下一个视频文件；队列包含目录下已有缓存的视频；队列包含目录下已有下载的视频；切换时优先读取目标文件已有的本地数据。|CI-10,CI-13|选择策略测试覆盖；目录队列 UI 待设备回归
M14|磁力播放|视频格式|可下载任意文件；视频由 Media3/LibVLC 按支持范围播放，不能承诺所有编码组合。|CI-14|格式分类有测试；编码兼容需设备测试
M15|磁力播放|取消下载|停止未完成下载时停止网络任务；取消操作不删除已完成文件；取消操作不删除已经取得的下载文件；删除完成文件必须由用户在任务管理中主动执行。|CI-11|完成内容仪器测试已有；取消完整闭环待 CI
M16|磁力播放|播放器内文件复制|解析多个文件时可选择目标文件并复制对应 magnet URI。|CI-05,CI-13|源码已实现；系统剪贴板设备测试待 CI
M17|磁力播放|网络速率与播放优先级|应用不人为限制缓存速度；应用不人为限制下载速度；当前播放所需数据优先于后台下载任务；播放失败后后台任务可继续；实际吞吐受 Peer、做种和网络状况影响，不承诺固定公网速率。|CI-10,CI-20|优先级受控测试；公网吞吐不作为固定验收值
M28|磁力播放|本机读取延迟|收到分片校验完成事件后立即唤醒播放器读取；事件丢失时每 50 ms 检查一次；回环流采用 256 KiB 传输块；仍只读取校验完成的数据。|CI-71|源码检查与 Android 仪器回归；端到端速度待同条件测量
M29|磁力解析|任务车道与发现调度|下载任务使用下载并发上限；播放/缓存任务使用缓存并发上限；缓存淘汰使用缓存上限；低供给资源每 6 秒重新发现 Peer；每个种子使用独立会话状态文件；调度状态未变化时不重复写入全部任务；彻底删除任务时清理对应会话状态文件。|CI-72|TaskLanePolicy 与 TorrentTasks 源码检查
M18|磁力播放|全屏手势控制|全屏向左滑动后退5秒；全屏向右滑动前进5秒；后退不得越过视频起点；前进不得越过视频终点；全屏单击正在播放的视频时暂停；再次单击暂停的视频时恢复播放；短滑动或垂直滑动不改变播放位置；快进、快退与按钮统一为5秒步幅；手势跳转应触发当前播放分片优先级调整。|CI-13|手势策略仪器测试；触屏设备实测待 CI
M19|磁力播放|全屏操作反馈与时间轴|快进/快退时在视频中央显示醒目的对应图标；暂停时显示暂停图标；继续播放时显示播放图标；快进/快退反馈显示目标播放时间；所有全屏操作立即同步当前时间、总时长和可拖动进度条；操作提示短暂显示后自动消失。|CI-13|布局与状态脚本检查、Android 仪器测试及 UI 截图
M20|磁力播放|磁力下载和边下边播调度|播放中的当前片段保持最高优先级；预取窗口按字节限制为64MiB且当前片段优先；低于1KiB/s但仍有节点时持续15秒后补做DHT节点查询；公共Tracker列表依次回退多个HTTPS来源且所有远程来源失败时保留内置和缓存列表；PeerPool节点快照每30秒写入一次；任务历史与缓存库同步间隔为2.5秒且任务完成时立即同步；首个分片校验后保持顺序下载标记直至完成或用户主动跳转；用户跳转后目标分片立即获得最高优先级并从目标位置顺序下载；这些调度优化不改变已有下载数量限制和任务恢复规则。|CI-10,CI-20|静态策略检查与受控BT fixture；公网速度仍受Peer供给影响
M21|磁力播放|播放器按钮顺序|标准播放器控制栏的上一个文件图标位于最前并在快退图标之前；悬浮/覆盖播放器控制栏的上一个文件图标位于最前并在快退图标之前。|CI-13|两个布局资源静态顺序检查
T01|任务管理|任务行格式|下载任务每项仅占两行；第一行仅显示选择框和单行文件名；第二行按顺序显示播放/打开按钮、暂停/继续按钮和删除按钮；第二行按钮后显示已下载大小/总大小、当前速度和完成比例；不显示无关字段。|CI-11,CI-13|源码结构和 UI 布局回归；加入窄屏任务列表截图
T02|任务管理|暂停与继续|下载任务列表提供暂停/继续按钮；状态切换正确且选择框对齐。|CI-11,CI-13|源码静态检查；设备点击待 CI
T03|任务管理|任务排序与计数|任务按初始创建时间升序稳定排列；任务进度更新时不改变其初始顺序；已完成任务不计入活动任务数；不可播放任务不计入下载/缓存完成数量。|CI-11|排序与策略检查覆盖；列表标题待仪器补测
T04|任务管理|单项/批量删除|可单项、多选删除文件；删除数据、任务引用和相关空子目录，不越出任务根目录。|CI-11|文件删除静态检查；空目录设备用例待补
T05|任务管理|下载目录|可选择下载目录；升级后在目录不变时恢复旧任务记录与实际文件；默认下载目录位于OmniPlayer目录中。|CI-11,CI-16|迁移测试已配置；升级仪器测试待 CI
T06|任务管理|收藏中批量下载|收藏可单选、多选、全选下载；任务稳定出现在下载列表。|CI-12|部分代码检查；批量 UI 回归待设备验证
H01|内容管理|磁力收藏|收藏与取消收藏；列表支持多选删除；删除搜索源不影响已收藏内容。|CI-12|收藏存储测试部分覆盖
H02|内容管理|播放历史|按时间倒序保留最近 100 个视频；记录视频名称；记录播放进度；记录播放时间；支持单条删除；支持多选删除；支持清空播放历史。|CI-12|存储测试覆盖进度；完整 UI 清理待 CI
H03|内容管理|下载历史|下载历史最多保留最近 50 条；记录任务状态；记录下载时间；记录进度；可单独清空下载历史。|CI-12|HistoryStore 检查；上限/批量 UI 待补
H04|内容管理|三类历史独立|搜索、播放和下载历史互不覆盖，入口清晰，复制/删除操作有效。|CI-12|近期需求脚本覆盖导航；批量操作待 UI 复核
A01|架构|功能模块边界|app 组合壳；core 共享；magnet/live 是独立 Gradle library；未来新 feature 可复用 core。|CI-01|架构脚本已存在；完整 CI 待运行
A02|文档与CI|需求映射测试|每个功能点有测试 ID；CI 中被实际调用的脚本与 workbook 一致。|CI-18|本轮新增校验器；待远端 CI
A03|文档与CI|需求和报告|需求清单及 CI 测试集用 Excel 保存；README/点检报告为 UTF-8 且更新。|CI-18|本地编码静态检查；远端检查待执行
A04|发布|本地与远端一致|代码推送 GitHub；全量 CI 通过后上传 APK 并创建新 Release。|CI-19|当前本地提交；GitHub 网络/认证待恢复
V01|电视直播|启动时保留频道列表|打开电视直播界面时不自动重新请求直播源；先显示该直播源最后一次成功解析的频道列表；仅在用户点刷新或主动切换直播源时重新加载；刷新失败时继续显示最近一次成功配置。|CI-26|源码及模拟器断网回归
V02|通用设置|设备文件选择返回|从手机导入直播源文件时，目录浏览界面始终显示返回上级和取消；返回上级只退一层；取消回到设置且不修改当前配置；所有应用内设备文件浏览器共用此交互。|CI-27|共用文件浏览器与M3U导入回归
V03|磁力播放|全屏控制条自动隐藏|全屏播放控制条在用户停止操作一段时间后自动隐藏；再次触摸播放器时显示并重新计时。|CI-28|受控播放器UI回归
V04|任务管理|下载图标辨识|任务列表中的下载/打开操作图标与暂停/继续图标形状明显不同；暂停状态只显示继续图标，运行状态只显示暂停图标。|CI-29|图标资源静态检查与截图回归
V05|任务管理|任务列表排序|任务列表提供文件名称排序；提供文件大小排序；提供下载时间排序；提供下载速度排序；每项排序规则都可通过同一按钮切换从高到低和从低到高。|CI-29|排序策略单测及列表交互回归
V06|磁力播放|首帧前播放进度|视频首帧尚未显示时，画面不能误显示为已正常播放；首帧前播放位置保持00:00；首帧显示后时间、画面和进度同步更新。|CI-28|受控媒体首帧回归
V07|磁力任务|单一下载数据管理|移除所有面向用户的缓存入口、设置、任务类型和动作描述；播放所需的临时分片数据写入OmniPlayer下载目录；历史数据合并到下载列表且不丢失。|CI-30|迁移、目录与UI静态回归
V08|磁力设置|OmniPlayer下载目录|下载默认目录位于OmniPlayer目录下；不再使用旧软件名目录或存储根目录作为默认下载位置；旧下载数据安全迁移并可重新播放。|CI-30|目录迁移受控文件回归
V09|任务管理|删除确认可选择|删除任务时默认勾选同时删除本机下载文件；用户可以取消勾选；取消勾选后仅移除任务记录并保留文件；确认删除后清理对应空目录。|CI-29|UI状态和受控文件回归
V10|稳定性|播放退出与页面返回|取消视频播放后界面不白屏且可返回；从任意当前界面返回上一级后界面不白屏且可继续操作。|CI-31|Activity生命周期和模拟器返回回归
V11|稳定性|应用启动恢复|再次打开软件时主页正常显示；恢复保存的列表和任务期间不出现白屏；发生播放器释放异常时仍可退出播放页。|CI-31|模拟器冷启动与恢复回归
M37|磁力播放|AVI有效分片后起播|AVI元数据就绪后不等待全文件下载；首个分片校验后即启动播放；供片慢时等待下一个已校验分片但后台继续下载；文件校验完成后可从本地无缝继续播放。|CI-104|首帧时的下载字节小于文件大小；无全文下载门槛；流式读取仅交付已校验数据
M36|内容管理|解析结果收藏名称|收藏解析结果前可输入或修改收藏名；保存后用该名称显示在收藏列表；重新读取收藏时名称保持不变。|CI-103|弹窗和持久化仪器测试
M35|磁力播放|解析页标题样式|解析页标题使用粗体大字；字号与页面顶部“磁播设置”一致。|CI-102|文字样式与界面回归
N28|网络播放|网站选择菜单|三点网站菜单只显示网站选项；全局设置仍能进入网播设置。|CI-101|模拟器菜单检查与设置分类检查
V30|直播设置|直播源卡片边框|直播源列表下移少许；每个直播源卡片都显示黑色边框。|CI-100|主题与布局检查通过
M34|磁播设置|下载文件夹按钮文案|按钮文字为“选择下载文件夹”；不带省略号或其他标点。|CI-99|源码与设备界面文字一致
'@
$requirements = $requirementsText | ConvertFrom-Csv -Delimiter '|'
function U([string]$value) { [System.Text.RegularExpressions.Regex]::Unescape($value) }
$reqColumns = @($requirements[0].PSObject.Properties.Name)
function Add-RequirementRow($id,$module,$feature,$summary,$tests,$notes) {
    $row = [ordered]@{}
    $values = @($id,$module,$feature,$summary,$tests,$notes)
    for ($i = 0; $i -lt $reqColumns.Count; $i++) { $row[$reqColumns[$i]] = $values[$i] }
    $script:requirements += [pscustomobject]$row
}
Add-RequirementRow 'V21' (U '\u78c1\u529b\u4efb\u52a1') (U '\u5220\u9664\u4e0d\u518d\u6062\u590d') (U '\u4ece\u4efb\u52a1\u5217\u8868\u6216\u64ad\u653e\u9875\u5220\u9664\u540e\u4efb\u52a1\u7acb\u5373\u6d88\u5931\uff1b\u540e\u53f0\u540c\u6b65\u548c\u91cd\u542f\u4e0d\u91cd\u65b0\u6dfb\u52a0\uff1b\u518d\u6b21\u660e\u786e\u70b9\u51fb\u4e0b\u8f7d\u624d\u91cd\u65b0\u521b\u5efa\u3002') 'CI-47,CI-48,CI-49,CI-50' (U '\u5220\u9664\u6807\u8bb0\u4e0e\u6062\u590d\u4eea\u5668\u56de\u5f52')
Add-RequirementRow 'V22' (U '\u78c1\u529b\u4efb\u52a1') (U '\u4e24\u9875\u4e0b\u8f7d\u72b6\u6001\u540c\u6b65') (U '\u64ad\u653e\u9875\u548c\u4efb\u52a1\u5217\u8868\u5171\u7528\u4e0b\u8f7d\u72b6\u6001\uff1b\u4efb\u4e00\u5904\u5f00\u59cb\u3001\u6682\u505c\u3001\u7ee7\u7eed\u6216\u53d6\u6d88\u4e0b\u8f7d\uff0c\u53e6\u4e00\u5904\u7acb\u5373\u540c\u6b65\uff1b\u56fe\u6807\u989c\u8272\u4e0e\u72b6\u6001\u4e00\u81f4\u3002') 'CI-51,CI-52,CI-53,CI-54' (U '\u4e24\u4e2a\u754c\u9762\u64cd\u4f5c\u94fe\u8def\u4e0e\u72b6\u6001\u56de\u5f52')
Add-RequirementRow 'V23' (U '\u78c1\u529b\u4efb\u52a1') (U '\u6253\u5f00\u4e0d\u81ea\u52a8\u4e0b\u8f7d') (U '\u5728\u4efb\u52a1\u5217\u8868\u6253\u5f00\u6587\u4ef6\u65f6\u53ea\u6253\u5f00\u64ad\u653e\uff0c\u4e0d\u542f\u52a8\u4e0b\u8f7d\u72b6\u6001\u3002') 'CI-55' (U '\u6253\u5f00\u5165\u53e3\u548c\u72b6\u6001\u56de\u5f52')
Add-RequirementRow 'V24' (U '\u78c1\u529b\u641c\u7d22') (U '\u6392\u5e8f\u540e\u8fd4\u56de\u9876\u90e8') (U '\u641c\u7d22\u7ed3\u679c\u5207\u6362\u6392\u5e8f\u6216\u5347\u964d\u5e8f\u540e\uff0c\u663e\u793a\u5f53\u524d\u7ed3\u679c\u9876\u90e8\u3002') 'CI-56' 'Compose list scroll regression'
Add-RequirementRow 'V25' (U '\u76f4\u64ad\u8bbe\u7f6e') (U '\u6807\u9898\u6587\u5b57\u6837\u5f0f') (U '\u9875\u9762\u9876\u90e8\u663e\u793a\u7c97\u4f53\u201c\u76f4\u64ad\u8bbe\u7f6e\u201d\u3002') 'CI-57' 'Title and bold-weight check'
Add-RequirementRow 'V26' (U '\u76f4\u64ad\u8bbe\u7f6e') (U '\u6dfb\u52a0\u76f4\u64ad\u6e90') (U '\u6dfb\u52a0\u76f4\u64ad\u6e90\u6309\u94ae\u653e\u5728\u9875\u9762\u4e0b\u65b9\uff0c\u4e0d\u653e\u5728\u53f3\u4e0a\u89d2\u3002') 'CI-58' 'Settings layout check'
Add-RequirementRow 'V27' (U '\u78c1\u529b\u8bbe\u7f6e') (U '\u9ed8\u8ba4\u4e0b\u8f7d\u8def\u5f84') (U '\u4e0b\u8f7d\u9ed8\u8ba4\u76ee\u5f55\u4e3a Android/data/com.OmniPlayer/files/Downloads\uff0c\u7531\u7cfb\u7edf\u5e94\u7528\u5305\u540d\u7ba1\u7406\uff0c\u540c\u5305\u540d\u5347\u7ea7\u540e\u4fdd\u6301\u8def\u5f84\u4e0d\u53d8\u3002') 'CI-62' 'Android app-owned directory instrumentation check'
Add-RequirementRow 'V28' (U '\u4ea7\u54c1\u4e0e\u901a\u7528') (U '\u7528\u6237\u6570\u636e\u9ed8\u8ba4\u4f4d\u7f6e') (U '\u4e0b\u8f7d\u3001\u7f13\u5b58\u548c\u6062\u590d\u526f\u672c\u7684\u9ed8\u8ba4\u6839\u76ee\u5f55\u4e3a Android/data/com.OmniPlayer/files\uff1b\u4e0b\u8f7d\u4e0e\u7f13\u5b58\u5206\u522b\u4f4d\u4e8e Downloads \u548c Cache\uff1b\u65b0\u5305\u540d\u5b89\u88c5\u4e0d\u5bfc\u5165\u65e7\u5305\u540d\u7248\u672c\u6570\u636e\uff1b\u540e\u7eed\u540c\u5305\u540d\u5347\u7ea7\u540e\u4fdd\u6301\u7528\u6237\u6570\u636e\u3002') 'CI-60,CI-63,CI-64' 'App-owned path and package identity regression'
Add-RequirementRow 'V29' (U '\u4ea7\u54c1\u4e0e\u901a\u7528') (U '\u65b0\u5305\u540d\u5b89\u88c5') (U '\u5e94\u7528\u5305\u540d\u4e3a com.OmniPlayer\uff0c\u5f53\u524d\u7248\u4f5c\u4e3a\u65b0 App \u5b89\u88c5\uff1b\u4ece\u672c\u7248\u5f00\u59cb\uff0c\u540e\u7eed\u540c\u5305\u540d\u5347\u7ea7\u4ece Android/data/com.OmniPlayer/files \u8bfb\u5199\u6570\u636e\u3002') 'CI-61,CI-62,CI-64' 'Application id and Android app-specific storage checks'
$requirements += [pscustomobject]@{ ID='V12'; 模块='任务管理'; 功能点='旧软件名下载目录迁移'; 最新需求简述='默认下载路径使用当前软件名 OmniPlayer；旧 FreeMangnetPlayer 或 FreeMagnetPlayer 路径中的下载数据迁移后仍可在列表中播放。'; 关联测试ID='CI-32'; 验收边界='受控文件迁移逐字节核对；用户自选目录不移动' }
$requirements += [pscustomobject]@{ ID='V13'; 模块='任务管理'; 功能点='下载与播放图标区分'; 最新需求简述='播放图标与下载状态图标外形明显不同；下载状态图标在下载中和非下载中均使用下载箭头；下载中显示红色下载图标；非下载中显示黑色下载箭头。'; 关联测试ID='CI-33'; 验收边界='检查图标语义、同一下载图形及两种状态颜色' }
$requirements += [pscustomobject]@{ ID='V14'; 模块='任务管理'; 功能点='清理无效恢复任务'; 最新需求简述='重启恢复时仅恢复资源链接与任务 ID 匹配的任务；无效持久化任务及其孤立下载列表项不显示、不启动。'; 关联测试ID='CI-34'; 验收边界='有效哈希、哈希错配、无效链接与孤立列表项' }
$requirements += [pscustomobject]@{ ID='V15'; 模块='更新与安装'; 功能点='Wi-Fi 更新网络容错'; 最新需求简述='更新检查对临时网络或服务器错误自动重试；更新包下载失败可断点续传；最终失败显示网络服务器错误信息，不丢弃已下载部分。'; 关联测试ID='CI-35'; 验收边界='受控 HTTP 临时失败和续传；不同 Wi-Fi 路由环境仍需真机验收' }
$requirements += [pscustomobject]@{ ID='V16'; 模块='稳定性'; 功能点='白屏与生命周期恢复'; 最新需求简述='存储恢复和目录迁移不能阻塞应用首帧；取消视频播放后上一级页面正常显示且可操作；从当前页面返回上一级后页面正常显示且可操作；再次打开应用时主页和下载任务恢复后仍可操作。'; 关联测试ID='CI-36'; 验收边界='后台存储准备、连续播放器退出、Activity 重建和冷启动仪器回归；具体手机系统需真机复核' }
$requirements += [pscustomobject]@{ ID='V17'; 模块='任务管理'; 功能点='删除任务后立即刷新列表'; 最新需求简述='点击下载任务的删除图标并确认后该任务立即从下载列表消失；异步清理期间周期刷新不能重新加入该任务；删除同一资源中的一个文件后其他文件继续保留；清理失败时待删标记解除并重新显示可诊断任务状态。'; 关联测试ID='CI-37'; 验收边界='受控任务/文件夹仪器测试覆盖同步移除、轮询刷新及异步清理完成' }
$requirements += [pscustomobject]@{ ID='V18'; 模块='任务管理'; 功能点='下载任务图标暂停与继续'; 最新需求简述='点击下载图标可暂停当前任务；任务暂停后点击同一下载图标可继续当前任务；图标状态与实际任务状态保持同步。'; 关联测试ID='CI-38'; 验收边界='验证点击事件实际调用暂停或继续任务操作并更新任务状态' }
$requirements += [pscustomobject]@{ ID='V19'; 模块='任务管理'; 功能点='单条和批量删除立即刷新'; 最新需求简述='确认单条删除后对应任务立即从列表消失；确认勾选删除后所有选中任务立即从列表消失；排序缓存及周期刷新不得继续显示已删除任务。'; 关联测试ID='CI-39'; 验收边界='覆盖图标删除和多选删除两种路径，并验证同一可观察列表对象更新后的排序快照变化' }
$requirements += [pscustomobject]@{ ID='V20'; 模块='稳定性'; 功能点='启动恢复不阻塞主页'; 最新需求简述='重新打开软件时，主页不显示“正在恢复下载记录和存储目录”弹窗；任务与存储恢复在后台执行；恢复失败不弹窗阻止使用主页。'; 关联测试ID='CI-46'; 验收边界='检查启动提示已移除；启动和Activity重建仪器回归验证主页可用' }
$requirements += [pscustomobject]@{ ID='N01'; 模块='网络播放'; 功能点='竖屏入口'; 最新需求简述='竖屏主页无需旋转手机即可找到网络播放入口；入口卡片在窄屏可滚动显示。'; 关联测试ID='CI-76'; 验收边界='模拟器竖屏主页中网络播放卡片可见并可点击' }
Add-RequirementRow 'N02' (U '\u7f51\u7edc\u64ad\u653e') (U '\u9ed8\u8ba4\u89c6\u9891\u7f51\u7ad9') (U '\u9ed8\u8ba4\u7ad9\u70b9\u4ec5\u5305\u542b\u4f18\u9177\u3001\u7231\u5947\u827a\u3001\u817e\u8baf\u89c6\u9891\u3001\u8292\u679cTV \u548c bilibili\uff1b\u9ed8\u8ba4\u6253\u5f00\u5f53\u524d\u9009\u4e2d\u7ad9\u70b9\u9996\u9875\u3002') 'CI-74' (U '\u9ed8\u8ba4\u7ad9\u70b9\u6570\u4e3a 5\uff1b\u4fdd\u5b58\u7ad9\u70b9\u9009\u62e9\u72b6\u6001\u53ef\u6062\u590d')
$requirements += [pscustomobject]@{ ID='N03'; 模块='网络播放'; 功能点='站内搜索与历史'; 最新需求简述='可对当前视频网站提交搜索词；最近50条关键词倒序保存；可回填搜索词；可清空搜索历史。'; 关联测试ID='CI-74'; 验收边界='受控站点搜索地址和历史存取检查' }
$requirements += [pscustomobject]@{ ID='N04'; 模块='网络播放设置'; 功能点='视频网站管理'; 最新需求简述='可添加、编辑和删除自定义视频网站；切换当前视频网站后立即刷新对应列表。'; 关联测试ID='CI-77,CI-82'; 验收边界='设置保存、删除及切换网站刷新检查' }
$requirements += [pscustomobject]@{ ID='N05'; 模块='网络播放设置'; 功能点='设置命名与网站行'; 最新需求简述='设置页标题及全局设置入口显示网播设置；视频网站每项只显示名称和首页地址两行；列表不显示搜索地址模板。'; 关联测试ID='CI-77'; 验收边界='设置界面文本和网站条目布局检查' }
$requirements += [pscustomobject]@{ ID='N06'; 模块='网络播放'; 功能点='网页内容原生提取'; 最新需求简述='网站首页和搜索结果提取为App原生视频卡片；不在App内直接显示网站网页；动态或无法提取的页面给出空结果提示。'; 关联测试ID='CI-78'; 验收边界='HTML/JSON-LD受控夹具提取卡片并过滤导航链接' }
$requirements += [pscustomobject]@{ ID='N07'; 模块='网络播放'; 功能点='登录内容过滤'; 最新需求简述='登录后、会员专享、要求登录或付费授权的条目不显示在App提取结果中；不尝试绕过登录、DRM或访问限制。'; 关联测试ID='CI-83'; 验收边界='受控登录/会员标记夹具均不进入结果列表' }
$requirements += [pscustomobject]@{ ID='N08'; 模块='网络播放'; 功能点='页面广告隔离'; 最新需求简述='网站弹出的下载App提示及页面广告不显示在App结果或播放器中；网站视频由App自带播放器播放。'; 关联测试ID='CI-78,CI-79'; 验收边界='原生列表和播放器路径无WebView及网页广告层' }
$requirements += [pscustomobject]@{ ID='N09'; 模块='网络播放'; 功能点='内置视频播放器'; 最新需求简述='使用Media3内置播放器；支持播放暂停、拖动进度、快进快退、倍速、音轨字幕选择、横竖屏、全屏和播放列表切换。'; 关联测试ID='CI-79'; 验收边界='受控本地视频验证播放器状态、时间、拖动及轨道/方向布局' }
$requirements += [pscustomobject]@{ ID='N10'; 模块='网络播放'; 功能点='播放任务历史管理'; 最新需求简述='网播独立提供播放列表、下载任务和播放历史；记录支持单条或多选删除；支持复制条目地址及清空单个列表；任务支持打开、暂停/继续；播放历史保存进度。'; 关联测试ID='CI-80,CI-84'; 验收边界='三类持久化记录独立读写；单条、多选、复制、清空和任务操作逐项检查' }
$requirements += [pscustomobject]@{ ID='N11'; 模块='网络播放设置'; 功能点='下载目录选择'; 最新需求简述='默认下载目录与磁播使用相同OmniPlayer专属目录；可用系统文件夹选择器选择授权目录；授权目录支持新建、断点续传、暂停、继续及删除下载文件。'; 关联测试ID='CI-81'; 验收边界='受控下载服务器和SAF测试目录验证写入、续传和删除' }
$requirements += [pscustomobject]@{ ID='N12'; 模块='网络播放'; 功能点='任务刷新稳定'; 最新需求简述='播放列表或任务轮询更新不得切回浏览页；下载任务状态更新时不重新抓取视频网站首页。'; 关联测试ID='CI-82'; 验收边界='任务轮询受控运行并断言当前管理页保持不变' }
$requirements += [pscustomobject]@{ ID='N13'; 模块='产品与通用'; 功能点='全局网播设置入口'; 最新需求简述='主页全局设置提供网播设置；网播设置与磁播、直播设置分开存储。'; 关联测试ID='CI-77'; 验收边界='全局入口文案及各模块偏好独立性检查' }
$requirements += [pscustomobject]@{ ID='N14'; 模块='网络播放设置'; 功能点='下载目录显示实际路径'; 最新需求简述='默认下载目录与磁播一致；默认位置位于 Android/data/com.OmniPlayer/files/Downloads；设置页显示手机中的完整目录路径。'; 关联测试ID='CI-85'; 验收边界='比较显示路径与 SettingsStore.root(context,true).canonicalPath；不显示目录别名代替路径' }
$requirements += [pscustomobject]@{ ID='N15'; 模块='网络播放设置'; 功能点='下载文件夹应用内选择器'; 最新需求简述='选择下载文件夹使用与磁播相同的应用内目录浏览界面；选择后显示所选完整路径；选择后界面与磁播选择目录后的界面一致。'; 关联测试ID='CI-86'; 验收边界='目录浏览、所选路径回显和确认保存与磁播交互一致；保留文件访问能力' }
$requirements += [pscustomobject]@{ ID='N16'; 模块='网络播放设置'; 功能点='目录按钮名称和返回操作'; 最新需求简述='下载目录按钮显示“选择下载文件夹”；目录浏览提供返回上级；目录浏览提供取消；系统返回键退出当前目录浏览。'; 关联测试ID='CI-86'; 验收边界='按钮文案精确匹配；向上、取消和系统返回逐项可操作' }
$requirements += [pscustomobject]@{ ID='N17'; 模块='网络播放设置'; 功能点='视频网站信息卡片压缩'; 最新需求简述='每个视频网站信息卡片只显示网站名称和首页地址；卡片高度压缩到磁播设置同类信息行的紧凑视觉密度。'; 关联测试ID='CI-87'; 验收边界='手机竖屏截图中网站条目不出现多余行，卡片垂直间距保持紧凑' }
$requirements += [pscustomobject]@{ ID='N18'; 模块='网络播放'; 功能点='主页标题位置和高度'; 最新需求简述='网播主页标题靠左显示；标题栏高度与磁播主页对应标题栏一致；标题字体粗细与磁播标题一致。'; 关联测试ID='CI-88'; 验收边界='同一模拟器尺寸下对比标题栏高度、左对齐和粗体' }
$requirements += [pscustomobject]@{ ID='N19'; 模块='网络播放'; 功能点='搜索工具栏位置和功能'; 最新需求简述='搜索工具栏高度与磁播搜索栏一致；提供搜索图标；提供搜索历史入口；提供三点设置入口；三点设置入口可打开网播设置。'; 关联测试ID='CI-88'; 验收边界='检查工具栏高度及搜索、历史、三点菜单三个控件均可操作' }
$requirements += [pscustomobject]@{ ID='N20'; 模块='网络播放'; 功能点='主页底部导航对齐磁播'; 最新需求简述='底部导航从左至右为播放；底部导航第二项为任务；底部导航第三项为收藏；底部导航第四项为历史；各入口可打开对应管理页。'; 关联测试ID='CI-89'; 验收边界='仪器测试依序点击四项并验证页面标题和底栏持续显示' }
$requirements += [pscustomobject]@{ ID='N21'; 模块='网络播放'; 功能点='网站内容收藏管理'; 最新需求简述='视频网站卡片可收藏；再次点击可取消收藏；收藏在独立收藏列表中显示；收藏列表支持删除和清空。'; 关联测试ID='CI-89'; 验收边界='收藏状态即时切换并持久化；收藏管理操作只影响收藏列表' }

Add-RequirementRow 'G24' (U '\u4ea7\u54c1\u4e0e\u901a\u7528') (U '\u901a\u7528\u64cd\u4f5c\u6309\u94ae') (U '\u8bbe\u7f6e\u5165\u53e3\u548c\u5404\u529f\u80fd\u64cd\u4f5c\u6309\u94ae\u5171\u7528\u7edf\u4e00\u7684\u9ad8\u5ea6\u3001\u5b57\u4f53\u3001\u5f62\u72b6\u548c\u989c\u8272\uff1b\u6309\u94ae\u6587\u6848\u548c\u56de\u8c03\u4ecd\u7531\u529f\u80fd\u63d0\u4f9b\u3002') 'CI-105' (U '\u8bbe\u7f6e\u5165\u53e3\u3001\u6e90\u914d\u7f6e\u3001\u4e0b\u8f7d\u76ee\u5f55\u3001\u641c\u7d22\u5f15\u64ce\u548c\u7f51\u7ad9\u64cd\u4f5c\u6309\u94ae\u6837\u5f0f\u4e00\u81f4')
Add-RequirementRow 'G25' (U '\u4ea7\u54c1\u4e0e\u901a\u7528') (U '\u529f\u80fd\u9875\u5e95\u90e8\u5bfc\u822a') (U '\u78c1\u64ad\u4e0e\u7f51\u64ad\u7684\u64ad\u653e\u3001\u4efb\u52a1\u3001\u6536\u85cf\u3001\u5386\u53f2\u5bfc\u822a\u9879\u4f7f\u7528\u7edf\u4e00\u7684\u56fe\u6807\u5927\u5c0f\u3001\u6587\u5b57\u548c\u680f\u4f4d\u6837\u5f0f\uff0c\u70b9\u51fb\u5207\u6362\u884c\u4e3a\u4e0d\u53d8\u3002') 'CI-106' (U '\u78c1\u64ad\u4e0e\u7f51\u64ad\u5e95\u90e8\u56db\u9879\u5bfc\u822a\u4e00\u81f4')

$testsText = @'
测试ID|模块|入口/测试|检查内容|CI执行位置|类型与边界
CI-01|架构/仓库|scripts/architecture-smoke-check.py; scripts/check_repository.py|模块依赖、仓库文本和敏感/过时内容|library.yml 静态阶段|源码检查
CI-02|构建|gradle assembleDebug assembleDebugAndroidTest|Android app、feature library 与仪器包构建|library.yml 构建阶段|实际编译；需稳定签名密钥
CI-03|搜索解析|scripts/verify_search_adapters.py; SearchAdapterWebViewTest|按站点 DOM 抽取文件名、大小、magnet、文章详情|library.yml + connectedDebugAndroidTest|夹具覆盖不等于每次实站一致
CI-04|搜索分页|scripts/verify_search_pages.py; scripts/search_page_fixture.py|源站页码映射、翻页、总页状态和无本地 10 条截断；源站显示第 5 页但下一页链接仍可连续到第 8 页|library.yml + emulator 回归|受控分页夹具模拟过期总页数和javascript:void(0)源站点击处理
CI-05|搜索UI|scripts/verify_dobt_subtitle_search.py; scripts/verify_recent_requirements.py; scripts/verify_v0430.py|dobt搜索、磁力去重、字段、排序、历史、返回和搜索错误态|run_ui_regressions.sh|含实站探测时受站点可用性影响
CI-06|主页/设置/旋转|scripts/verify_home_rotation_and_magnet_settings.py; scripts/verify_player_ui.py|主页导航、横竖屏、局部设置/全局设置返回|run_ui_regressions.sh|静态源码+Android UI
CI-07|通用偏好|scripts/verify_v0432.py; DisplaySettingsColorTest; HistoryAndFontTest|字体大小/类型和偏好持久化；背景色名称与色值一致；文件浏览提供应用内返回和取消|run_ui_regressions.sh + connectedDebugAndroidTest|源码/UI结构检查、颜色和字体仪器测试
CI-08|直播源解析|IptvPlaylistParserTest; IptvWatchHistoryTest|EXTINF频道名、台标、分组、URL完整性；收藏历史独立|connectedDebugAndroidTest|受控M3U；无源站质量承诺
CI-09|直播UI/播放|scripts/verify_recent_requirements.py; scripts/verify_player_ui.py; scripts/verify_v0429.py; IptvPlaylistParserTest|直播控制栏嵌入视频区域且贴底、不遮挡标题文字；缓冲/速度/频道选择；M3U解析仪器测试|run_ui_regressions.sh + connectedDebugAndroidTest|不包含真实直播流播放闭环；静态与布局检查
CI-10|BT状态/优先级|TaskLanePolicyTest; PlaybackSelectionTest; CacheCoverageTest; scripts/verify_v0430.py|任务槽、播放优先级、缓存区间、播放点记忆、顺序分片持续与跳转后目标优先|connectedDebugAndroidTest|策略/受控数据，不验证目标10条磁力
CI-11|任务与文件管理|scripts/verify_task_replay_controls.py; scripts/verify_v0429.py; CompletedStoredDataTest; CachePlaybackPolicyTest|暂停/继续、完成态、取消不删除、重播本地文件、任务列表两行布局和删除|library.yml + connectedDebugAndroidTest|任务行源码布局检查；模拟器截图回归
CI-12|收藏/历史|HistoryAndFontTest; IptvWatchHistoryTest|播放记录、磁力收藏、直播观看历史的保存和清理|connectedDebugAndroidTest|历史上限和批量UI仍需完整复核
CI-13|播放器界面|scripts/verify_player_ui.py; scripts/verify_local_player_ui.py; scripts/verify_cache_replay_rotation.py; scripts/verify_v0429.py; scripts/verify_v0430.py; FullscreenPlaybackGestureTest|唯一seekbar、覆盖层、控制按钮、全屏、缓存速度、旋转、5秒快进/快退、中心操作反馈、显示目标时间、时间轴与暂停/继续状态同步|run_ui_regressions.sh + connectedDebugAndroidTest|策略与代码映射用例覆盖各动作；真实触屏设备手势仍需 CI 模拟器回归
CI-14|媒体格式/轨道|ResourceFormatTest|文件格式分类和播放器轨道能力的策略检查|connectedDebugAndroidTest|不代表覆盖所有编码组合；逐设备兼容性仍有边界
CI-15|更新|scripts/verify_update_flow.py; UpdateInstallReconcileTest|版本协调、重复安装提示、安装包清理、更新偏好|run_ui_regressions.sh + connectedDebugAndroidTest|Android仍需用户确认安装
CI-16|用户数据保留|scripts/verify_user_data_retention.py; UserDataRetentionTest|缓存下载目录、任务路径、设置/收藏/导入数据迁移|library.yml + connectedDebugAndroidTest|重装需相同签名
CI-17|当前功能总点检|scripts/verify_current_turn.py; scripts/verify_recent_requirements.py|近期需求静态映射和报告结果|library.yml + run_ui_regressions.sh|不是公网速度/兼容性证明
CI-18|矩阵文档校验|scripts/verify_requirements_workbook.py|Workbook结构、ID唯一、需求都映射现有测试、必需检查加入CI|library.yml 静态阶段|本轮新增
CI-19|发布|scripts/verify_apk_abi.py; gh release create|四ABI APK检查、校验和、版本与中文发布说明|workflow_dispatch publish_release=true|仅CI全绿后运行
CI-20|公共BT网络验收|Controlled torrent fixture; native diagnostics|用自控种子验证元数据、有效数据、播放起始和速度指标|专项工作流，非本轮自动放行条件|排除用户指定的10条磁力链接测试
CI-21|更新/安装|UpdateTransferPolicyTest; scripts/verify_current_revision.py|断点续传 Range 起点校验；临时网络/HTTP 错误重试；安装包包名、版本和 SHA-256 校验。|connectedDebugAndroidTest + library.yml 静态检查|Android 策略测试；网络由可控响应策略覆盖
CI-22|通用设置|scripts/verify_current_revision.py; DisplaySettings|字体文件夹显示应用内返回和取消；仅列出 TTF/OTF；导入后字体设置立即同步。|library.yml 静态检查|源码/UI 结构断言
CI-23|磁播设置|scripts/verify_current_revision.py|设置页不再显示过时的“使用绝对路径”快捷按钮；保存目录与文件夹浏览保留。|library.yml 静态检查|源码断言
CI-24|通用设置|DisplaySettingsColorTest; scripts/verify_current_revision.py|检查五种色名对应的不同淡色色值；样本填充和页面背景映射到同一配置值。|connectedDebugAndroidTest + library.yml 静态检查|仪器色值测试与源码检查
CI-25|直播播放器|scripts/verify_current_revision.py; LiveVideoLayoutPolicyTest; IptvPlayerActivity|全屏按视频宽高比限制实际画面框；控制栏随画面边界收缩；控制栏最大高度为 58dp。|library.yml + connectedDebugAndroidTest|几何策略单元场景与源码布局约束；不等于真实频道网络质量验收
CI-26|直播源记忆与手动刷新|scripts/verify_v0432.py; IptvPlaylistParserTest|首次进入不发网络刷新；显示源 URL 对应最后一次成功解析的列表；手动刷新/切换才发请求；失败返回后频道列表逐项与原成功列表相同|library.yml 静态检查 + emulator 回归|模拟器拦截网络验证请求次数、断网刷新保留；不以真实直播源可用性为准
CI-27|设备文件浏览器返回|scripts/verify_v0432.py; DeviceFileBrowserDialog|文件浏览显示“返回上级”和“取消”；返回上级只改变当前目录；取消不改变已保存M3U地址；字体、下载目录和M3U使用同一应用内返回交互|library.yml 静态检查 + emulator 回归|使用受控目录树、父目录按钮和取消按钮验证；不依赖系统返回键
CI-28|播放器全屏与首帧状态|scripts/verify_v0432.py; FullscreenPlaybackControlsTest|全屏无操作5秒后控制条隐藏；点击后控制条出现；视频首帧出现前播放时间保持00:00且画面不报告已起播；首帧后时间和进度正常|connectedDebugAndroidTest + emulator 回归|受控本地视频检查控制条时序和首帧前后状态
CI-29|下载列表操作/排序/删除|scripts/verify_v0432.py; TaskListSortPolicyTest|四种任务排序均可升降序切换且顺序正确；暂停和继续图标可区分；删除确认默认勾选清除文件且可取消；取消后数据文件仍存在；确认后任务文件和空子目录删除|connectedDebugAndroidTest + emulator 回归|受控文件、大小、时间、速度和单项删除场景；所有测试逐项断言结果
CI-30|下载目录与旧数据迁移|scripts/verify_v0432.py; UserDataRetentionTest|下载目录名称包含OmniPlayer；旧目录中的完整和部分数据均迁入或可被下载列表重新关联；迁移后文件字节一致；列表中不出现独立缓存入口|connectedDebugAndroidTest + library.yml 静态检查|受控文件树逐字节校验；用户自定义目录不被擅自移动
CI-31|白屏与返回稳定性|scripts/verify_v0432.py; scripts/run_ui_regressions.sh; app/src/androidTest/java/com/omniplayer/FullscreenPlaybackControlsTest.kt|检查播放取消和Activity销毁时播放器停止/释放均被安全处理；模拟器启动主页、启动无效播放请求后退出、再次打开主页仍可交互；Logcat无应用致命崩溃|library.yml + emulator UI regression|静态生命周期断言、受控无效播放入口与冷启动回归；设备厂商系统差异需另行验收
'@
$testGroups = $testsText | ConvertFrom-Csv -Delimiter '|'
$testGroups += [pscustomobject]@{ 测试ID='CI-32'; 模块='旧下载目录迁移'; '入口/测试'='LegacyTaskAndDownloadPolicyTest; UserDataRetentionTest'; 检查内容='旧软件名默认目录迁移至 OmniPlayer；下载文件内容不变且任务仍可播放；自选目录保持不变。'; CI执行位置='connectedDebugAndroidTest + library.yml'; '类型与边界'='受控目录树和文件字节校验；外置设备路径需真机复核' }
$testGroups += [pscustomobject]@{ 测试ID='CI-33'; 模块='任务状态图标'; '入口/测试'='scripts/verify_v0434.py; ManagedLibrary'; 检查内容='播放图标与下载箭头区分；下载和非下载状态始终使用下载箭头；下载中红色、非下载中黑色；暂停/继续操作有效。'; CI执行位置='library.yml 静态检查 + UI 回归'; '类型与边界'='代码图标、色值和状态操作断言；截图色彩显示需模拟器确认' }
$testGroups += [pscustomobject]@{ 测试ID='CI-34'; 模块='任务恢复清理'; '入口/测试'='LegacyTaskAndDownloadPolicyTest; scripts/verify_v0434.py'; 检查内容='恢复任务 ID 与磁力哈希匹配；无效任务被跳过；孤立下载条目被清除；有效的暂停任务继续保留。'; CI执行位置='connectedDebugAndroidTest + library.yml'; '类型与边界'='有效/无效任务身份策略和下载库恢复回归' }
$testGroups += [pscustomobject]@{ 测试ID='CI-35'; 模块='更新网络容错'; '入口/测试'='LegacyTaskAndDownloadPolicyTest; UpdateTransferPolicyTest; scripts/verify_v0434.py'; 检查内容='临时网络和 HTTP 408/429/5xx 自动重试；更新检查最多重试 3 次；安装包下载最多重试 5 次并保留 Range 断点；最后提示含 HTTP/网络错误。'; CI执行位置='connectedDebugAndroidTest + library.yml'; '类型与边界'='可控 HTTP 策略；家庭路由 DNS/TLS 差异需 Wi-Fi 真机验收' }
$testGroups += [pscustomobject]@{ 测试ID='CI-36'; 模块='稳定性'; '入口/测试'='LifecycleAndTaskDeletionTest; UserDataRetentionTest; scripts/verify_v0435.py; MainActivity'; 检查内容='小型SharedPreferences恢复在首次读取前完成；字体/M3U恢复、备份和旧目录迁移在专用后台线程执行；存储权限改变后重试原先失败的迁移，多个启动恢复调用不会并发搬迁同一路径；有效磁力播放器退出三轮后主页仍处于可交互状态；主页Activity重建后初始化完成；启动准备期间返回操作可以退出加载页。'; CI执行位置='connectedDebugAndroidTest + library.yml'; '类型与边界'='受控 Activity 场景和源码线程断言；手机厂商系统与真实媒体负载需真机复核' }
$testGroups += [pscustomobject]@{ 测试ID='CI-37'; 模块='任务管理'; '入口/测试'='LifecycleAndTaskDeletionTest; scripts/verify_v0435.py; StoredVideos'; 检查内容='确认删除后任务列表数据立即移除；周期同步不会在后台清理完成前重建该条目；单文件删除仅隐藏待删文件并保留同任务其他文件；清理失败会解除待删状态并恢复错误项。'; CI执行位置='connectedDebugAndroidTest + library.yml'; '类型与边界'='受控下载任务和本地目录异步删除回归' }
$testGroups += [pscustomobject]@{ 测试ID='CI-38'; 模块='任务状态图标'; '入口/测试'='scripts/verify_current_turn.py; ManagedLibrary'; 检查内容='点击下载图标实际调用暂停；暂停任务点击同一图标实际调用继续；UI显示状态与任务状态同步。'; CI执行位置='library.yml 静态验收 + debug 构建'; '类型与边界'='源码操作链路断言；真机点击仍可手动复核' }
$testGroups += [pscustomobject]@{ 测试ID='CI-39'; 模块='任务列表刷新'; '入口/测试'='scripts/verify_current_turn.py; LifecycleAndTaskDeletionTest; ManagedLibrary'; 检查内容='图标单条删除和勾选批量删除确认后列表立即移除已删行；内容改变时排序快照同步更新；周期刷新不重显已删项。'; CI执行位置='library.yml 静态验收 + connectedDebugAndroidTest'; '类型与边界'='静态Compose状态键检查、数据层受控异步删除仪器回归；人工UI验收点击两种删除入口' }
$testGroups += [pscustomobject]@{ 测试ID='CI-40'; 模块='磁力播放标题'; '入口/测试'='scripts/verify_v0437.py; MainActivity; IptvActivity'; 检查内容='磁力播放标题使用与电视直播相同的 titleLarge 样式和粗体字重。'; CI执行位置='library.yml 静态验收 + APK 构建'; '类型与边界'='检查两个标题的排版样式声明' }
$testGroups += [pscustomobject]@{ 测试ID='CI-41'; 模块='播放失败提示'; '入口/测试'='scripts/verify_v0437.py; ManagedLibrary'; 检查内容='错误原因相同的状态字段与错误字段只渲染一行；错误内容仍显示。'; CI执行位置='library.yml 静态验收'; '类型与边界'='检查状态文案去重条件及错误显示条件' }
$testGroups += [pscustomobject]@{ 测试ID='CI-42'; 模块='设置入口'; '入口/测试'='scripts/verify_v0437.py; SettingsActivity'; 检查内容='磁播局部设置没有重复软件更新按钮；全局软件说明仍提供版本更新入口。'; CI执行位置='library.yml 静态验收'; '类型与边界'='分别检查磁播分区和软件说明分区导航' }
$testGroups += [pscustomobject]@{ 测试ID='CI-43'; 模块='任务数据清理'; '入口/测试'='LifecycleAndTaskDeletionTest; scripts/verify_v0437.py; TorrentTasks; PeerPool; HistoryStore'; 检查内容='删除最后一个已选文件后，任务目录、种子元数据、Peer 缓存、下载列表和下载历史均消失；异步完成前列表不重显任务。'; CI执行位置='connectedDebugAndroidTest + library.yml 静态验收'; '类型与边界'='仪器测试验证本地文件和持久化状态；不删除收藏' }
$testGroups += [pscustomobject]@{ 测试ID='CI-44'; 模块='磁播设置图标'; '入口/测试'='scripts/verify_v0437.py; MainActivity; IptvActivity'; 检查内容='磁播页使用与直播页相同的齿轮设置图标；点击仍打开磁播专属设置。'; CI执行位置='library.yml 静态验收 + APK 构建'; '类型与边界'='检查共享图标类型、语义标签和 section 参数' }
$testGroups += [pscustomobject]@{ 测试ID='CI-45'; 模块='设置标题样式'; '入口/测试'='scripts/verify_v0437.py; SettingsActivity'; 检查内容='设置页面“设置”标题使用粗体字重；页面标题仍使用 titleLarge 字号。'; CI执行位置='library.yml 静态验收 + APK 构建'; '类型与边界'='检查标题字重和排版样式声明' }
$testGroups += [pscustomobject]@{ 测试ID='CI-46'; 模块='启动恢复'; '入口/测试'='LifecycleAndTaskDeletionTest; scripts/verify_v0438.py; MainActivity'; 检查内容='软件重新打开时不显示恢复下载记录和存储目录的阻塞弹窗；存储恢复与任务初始化在后台进行；恢复失败不弹窗阻止进入主页；Activity 重建后主页仍可用。'; CI执行位置='connectedDebugAndroidTest + library.yml 静态验收'; '类型与边界'='启动流程源码断言与主页生命周期仪器回归；缺失文件不会阻塞启动' }
$testColumnsByPosition = @($testGroups[0].PSObject.Properties.Name)
function Add-CiRow($id,$module,$entry,$check,$where,$boundary) {
    $row = [ordered]@{}
    $values = @($id,$module,$entry,$check,$where,$boundary)
    for ($i = 0; $i -lt $testColumnsByPosition.Count; $i++) { $row[$testColumnsByPosition[$i]] = $values[$i] }
    $script:testGroups += [pscustomobject]$row
}
Add-CiRow 'CI-99' (U '\u901a\u7528\u6587\u6848') 'scripts/verify_requested_updates.py; SettingsActivity' (U '\u4e0b\u8f7d\u76ee\u5f55\u6309\u94ae\u663e\u793a\u9009\u62e9\u4e0b\u8f7d\u6587\u4ef6\u5939\uff0c\u4e14\u4e0d\u5e26\u6807\u70b9\u3002') 'library.yml static check' (U '\u6309\u94ae\u6587\u6848\u4e0e\u8981\u6c42\u5b8c\u5168\u4e00\u81f4')
Add-CiRow 'CI-100' (U '\u76f4\u64ad\u6e90\u5361\u7247') 'scripts/verify_requested_updates.py; IptvSettingsActivity' (U '\u5361\u7247\u4e0b\u79fb\u5e76\u663e\u793a\u9ed1\u8272\u8fb9\u6846\u3002') 'library.yml static check' (U '\u4f4d\u7f6e\u548c\u8fb9\u6846\u6837\u5f0f\u7b26\u5408\u8981\u6c42')
Add-CiRow 'CI-101' (U '\u7f51\u64ad\u7f51\u7ad9\u83dc\u5355') 'scripts/verify_requested_updates.py; NetworkPlaybackUiTest' (U '\u7f51\u7ad9\u9009\u62e9\u83dc\u5355\u65e0\u91cd\u590d\u7f51\u64ad\u8bbe\u7f6e\uff0c\u5168\u5c40\u8bbe\u7f6e\u4fdd\u7559\u5165\u53e3\u3002') 'connectedDebugAndroidTest + library.yml static check' (U '\u83dc\u5355\u4e0e\u5168\u5c40\u5165\u53e3\u5206\u522b\u6b63\u786e')
Add-CiRow 'CI-102' (U '\u89e3\u6790\u9875\u6807\u9898') 'scripts/verify_requested_updates.py; PlayerActivity' (U '\u6807\u9898\u4f7f\u7528 titleLarge \u7c97\u4f53\u3002') 'library.yml static check + APK build' (U '\u6807\u9898\u5b57\u53f7\u5b57\u91cd\u548c\u78c1\u64ad\u8bbe\u7f6e\u4e00\u81f4')
Add-CiRow 'CI-103' (U '\u89e3\u6790\u7ed3\u679c\u6536\u85cf\u540d') 'scripts/verify_requested_updates.py; LifecycleAndTaskDeletionTest' (U '\u6536\u85cf\u524d\u53ef\u7f16\u8f91\u540d\u79f0\uff0c\u6536\u85cf\u5217\u8868\u548c\u6301\u4e45\u8bfb\u53d6\u4f7f\u7528\u8be5\u540d\u79f0\u3002') 'connectedDebugAndroidTest + library.yml static check' (U '\u6301\u4e45\u540d\u79f0\u4e0e\u754c\u9762\u4e00\u81f4')
Add-CiRow 'CI-104' (U '\u0041\u0056\u0049 \u8d77\u64ad') 'scripts/verify_requested_updates.py; CachePlaybackPolicyTest; UserMagnetAcceptanceTest' (U '\u5143\u6570\u636e\u548c\u9996\u4e2a\u5df2\u6821\u9a8c\u5206\u7247\u5c31\u7eea\u540e\u8d77\u64ad\uff1b\u9996\u5e27\u65f6\u672a\u4e0b\u8f7d\u5b8c\u6574\u6587\u4ef6\u3002') 'connectedDebugAndroidTest + library.yml static check' (U '\u8fb9\u4e0b\u8fb9\u64ad\u8d77\u64ad\u4e14\u4ec5\u4ea4\u4ed8\u5df2\u6821\u9a8c\u6570\u636e')
Add-CiRow 'CI-47' (U '\u5220\u9664\u4efb\u52a1') 'LifecycleAndTaskDeletionTest; TorrentTasks.cancel; StoredVideos' (U '\u4efb\u52a1\u884c\u5373\u65f6\u79fb\u9664\uff1b\u4fdd\u7559\u6587\u4ef6\u4e0e\u6e05\u7406\u6587\u4ef6\u4e24\u79cd\u65b9\u5f0f\u90fd\u4e0d\u91cd\u73b0\u3002') 'connectedDebugAndroidTest + verify_current_turn.py' (U '\u5f02\u6b65\u4efb\u52a1\u6e05\u7406\u56de\u5f52')
Add-CiRow 'CI-48' (U '\u5220\u9664\u4efb\u52a1') 'LifecycleAndTaskDeletionTest; restorePersistedTasks' (U '\u91cd\u542f\u6062\u590d\u65f6\u8df3\u8fc7\u5df2\u5220\u9664\u6807\u8bb0\u7684\u4efb\u52a1\u5e76\u6e05\u9664\u5b64\u7acb\u5217\u8868\u9879\u3002') 'connectedDebugAndroidTest' (U '\u6301\u4e45\u5316\u4efb\u52a1\u4e0e\u6807\u8bb0\u56de\u5f52')
Add-CiRow 'CI-49' (U '\u5220\u9664\u4efb\u52a1') 'LifecycleAndTaskDeletionTest; LibraryStore.updateDownload' (U '\u5468\u671f\u540c\u6b65\u4e0d\u91cd\u65b0\u521b\u5efa\u4e0b\u8f7d\u5217\u8868\u884c\u6216\u4efb\u52a1\u8bb0\u5f55\u3002') 'connectedDebugAndroidTest' (U '\u6a21\u62df\u540e\u53f0\u5ef6\u8fdf\u5237\u65b0')
Add-CiRow 'CI-50' (U '\u5220\u9664\u4efb\u52a1') 'TorrentTasks.obtain; TorrentTasks.download' (U '\u4ec5\u7528\u6237\u518d\u6b21\u660e\u786e\u70b9\u51fb\u4e0b\u8f7d\u624d\u91cd\u65b0\u52a0\u5165\u5217\u8868\u3002') 'connectedDebugAndroidTest + verify_current_turn.py' (U '\u64ad\u653e\u6253\u5f00\u4e0d\u6e05\u9664\u6807\u8bb0')
Add-CiRow 'CI-51' (U '\u4e0b\u8f7d\u72b6\u6001\u540c\u6b65') 'ManagedLibrary; PlayerActivity; TorrentTasks.isDownloading' (U '\u4efb\u52a1\u5217\u8868\u505c\u6b62\u540e\uff0c\u64ad\u653e\u9875\u6309\u94ae\u53d8\u9ed1\u4e14\u4e0b\u8f7d\u505c\u6b62\u3002') 'connectedDebugAndroidTest + verify_current_turn.py' (U '\u5171\u7528\u4efb\u52a1\u72b6\u6001\u56de\u5f52')
Add-CiRow 'CI-52' (U '\u4e0b\u8f7d\u72b6\u6001\u540c\u6b65') 'ManagedLibrary; PlayerActivity; TorrentTasks.resume' (U '\u4efb\u52a1\u5217\u8868\u7ee7\u7eed\u540e\uff0c\u64ad\u653e\u9875\u6309\u94ae\u663e\u7ea2\u4e14\u663e\u793a\u4e0b\u8f7d\u4e2d\u3002') 'connectedDebugAndroidTest + verify_current_turn.py' (U '\u6682\u505c\u3001\u6392\u961f\u548c\u4e0b\u8f7d\u4e2d\u72b6\u6001\u533a\u5206')
Add-CiRow 'CI-53' (U '\u4e0b\u8f7d\u72b6\u6001\u540c\u6b65') 'PlayerActivity; TorrentTasks.stopDownload' (U '\u64ad\u653e\u9875\u53d6\u6d88\u4e0b\u8f7d\u540e\uff0c\u4efb\u52a1\u5217\u8868\u663e\u975e\u4e0b\u8f7d\u72b6\u6001\u5e76\u505c\u6b62\u4f20\u8f93\u3002') 'connectedDebugAndroidTest' (U '\u4fdd\u7559\u8fdb\u5ea6\u4f46\u65e0\u6d3b\u52a8\u4f20\u8f93')
Add-CiRow 'CI-54' (U '\u4e0b\u8f7d\u72b6\u6001\u540c\u6b65') 'PlayerActivity; TorrentTasks.download; ManagedLibrary' (U '\u64ad\u653e\u9875\u5f00\u59cb\u540e\uff0c\u4efb\u52a1\u5217\u8868\u663e\u7ea2\u8272\u4e0b\u8f7d\u72b6\u6001\uff1b\u975e\u4e0b\u8f7d\u65f6\u56fe\u6807\u4e3a\u9ed1\u8272\u3002') 'connectedDebugAndroidTest + verify_current_turn.py' (U '\u989c\u8272\u7531\u5171\u7528\u4e0b\u8f7d\u72b6\u6001\u51b3\u5b9a')
Add-CiRow 'CI-55' (U '\u4efb\u52a1\u5217\u8868\u6253\u5f00') 'ManagedLibrary; PlayerActivity' (U '\u70b9\u64ad\u653e\u6216\u6253\u5f00\u4e0d\u8c03\u7528\u4e0b\u8f7d\u64cd\u4f5c\uff1b\u672a\u5b8c\u6210\u6587\u4ef6\u6253\u5f00\u540e\u4e0b\u8f7d\u6807\u5fd7\u4fdd\u6301\u5173\u95ed\u3002') 'connectedDebugAndroidTest + verify_current_turn.py' (U '\u6838\u5bf9\u64cd\u4f5c\u53c2\u6570\u4e0e\u4efb\u52a1\u72b6\u6001')
Add-CiRow 'CI-56' (U '\u641c\u7d22\u7ed3\u679c\u6392\u5e8f') 'SearchResultsScreen; MagnetSearchUi' (U '\u5207\u6362\u4e00\u79cd\u6392\u5e8f\u6216\u5347\u964d\u5e8f\u540e\uff0c\u5217\u8868\u56de\u5230\u7b2c\u4e00\u6761\u7ed3\u679c\u3002') 'verify_current_turn.py + emulator regression' (U '\u8986\u76d6\u5b57\u6bb5\u4e0e\u6b63\u53cd\u987a\u5e8f')
Add-CiRow 'CI-57' (U '\u76f4\u64ad\u8bbe\u7f6e\u6807\u9898') 'IptvSettingsActivity' (U '\u6807\u9898\u4e3a\u76f4\u64ad\u8bbe\u7f6e\uff0c\u5e76\u4f7f\u7528\u7c97\u4f53\u5b57\u91cd\u3002') 'verify_current_turn.py + APK build' (U '\u68c0\u67e5\u6587\u5b57\u548c\u5b57\u91cd')
Add-CiRow 'CI-58' (U '\u76f4\u64ad\u6e90\u6dfb\u52a0') 'IptvSettingsActivity' (U '\u6dfb\u52a0\u6309\u94ae\u4f4d\u4e8e\u6e90\u5217\u8868\u4e0b\u65b9\uff0c\u9875\u9762\u53f3\u4e0a\u89d2\u4e0d\u663e\u793a\u6dfb\u52a0\u6309\u94ae\u3002') 'verify_current_turn.py + APK build' (U '\u9759\u6001\u4e0e\u5e03\u5c40\u68c0\u67e5')
Add-CiRow 'CI-59' (U '\u9ed8\u8ba4\u4e0b\u8f7d\u8def\u5f84') 'LifecycleAndTaskDeletionTest; SettingsStore.durableRoot' (U '\u4e0b\u8f7d\u9ed8\u8ba4\u4fdd\u5b58\u4e8e Android/data/com.OmniPlayer/files/Downloads\uff0c\u8def\u5f84\u4f7f\u7528\u5f53\u524d applicationId\u3002') 'connectedDebugAndroidTest + verify_current_turn.py' (U '\u7cbe\u786e\u9ed8\u8ba4\u4e0b\u8f7d\u76ee\u5f55\u9a8c\u6536')
Add-CiRow 'CI-60' (U '\u7528\u6237\u6570\u636e\u9ed8\u8ba4\u4f4d\u7f6e') 'UserDataRetentionTest; LifecycleAndTaskDeletionTest; SettingsStore; UserDataBackup' (U '\u4e0b\u8f7d\u3001\u7f13\u5b58\u548c\u6062\u590d\u526f\u672c\u4f4d\u4e8e Android/data/com.OmniPlayer/files\uff1b\u65b0\u5305\u540d\u5b89\u88c5\u4e0d\u5bfc\u5165\u65e7\u7248\u6570\u636e\uff1b\u540e\u7eed\u540c\u5305\u540d\u5347\u7ea7\u540e\u4fdd\u7559\u6587\u4ef6\u548c\u8bbe\u7f6e\u3002') 'connectedDebugAndroidTest + verify_user_data_retention.py + verify_current_turn.py' (U '\u7cbe\u786e\u8def\u5f84\u3001\u5305\u540d\u548c\u6570\u636e\u4fdd\u7559\u9a8c\u6536')
Add-CiRow 'CI-61' (U '\u65b0 App \u5b89\u88c5') 'app/build.gradle.kts; verify_user_data_retention.py' (U '\u6784\u5efa\u7684 applicationId \u4e3a com.OmniPlayer\uff1b\u5b89\u88c5\u65f6\u4e0e\u65e7\u5305\u540d\u533a\u5206\uff0c\u4e0d\u5bfc\u5165\u65e7\u7248\u6570\u636e\u3002') 'library.yml static check + APK manifest check' (U '\u65b0\u5305\u540d\u4e0e\u7248\u672c\u53f7\u68c0\u67e5')
Add-CiRow 'CI-62' (U '\u9ed8\u8ba4\u4e0b\u8f7d\u8def\u5f84') 'LifecycleAndTaskDeletionTest; SettingsStore.durableRoot' (U '\u9ed8\u8ba4\u4e0b\u8f7d\u76ee\u5f55\u4e3a Android/data/com.OmniPlayer/files/Downloads\uff0c\u4e14\u7531\u5f53\u524d applicationId \u63d0\u4f9b\u3002') 'connectedDebugAndroidTest + verify_user_data_retention.py' (U '\u8bbe\u5907\u8def\u5f84\u65ad\u8a00\u4e0e\u9759\u6001\u6821\u9a8c')
Add-CiRow 'CI-63' (U '\u7528\u6237\u6570\u636e\u9ed8\u8ba4\u4f4d\u7f6e') 'UserDataRetentionTest; SettingsStore; UserDataBackup' (U '\u7f13\u5b58\u548c\u6062\u590d\u526f\u672c\u5747\u4f4d\u4e8e Android/data/com.OmniPlayer/files \u76ee\u5f55\u5185\u3002') 'connectedDebugAndroidTest + verify_user_data_retention.py' (U '\u8def\u5f84\u4e00\u81f4\u6027\u68c0\u67e5')
Add-CiRow 'CI-64' (U '\u540c\u5305\u540d\u5347\u7ea7') 'app/build.gradle.kts; AppUpdater' (U '\u540e\u7eed\u7248\u672c\u4fdd\u6301 com.OmniPlayer \u5305\u540d\uff1b\u540c\u5305\u540d\u5b89\u88c5\u66f4\u65b0\u540e\u4fdd\u7559 Android/data \u5e94\u7528\u4e13\u5c5e\u6587\u4ef6\u548c\u5185\u90e8\u8bbe\u7f6e\u3002') 'version/package static regression + updater test' (U '\u5305\u540d\u4e0d\u53d8\u4e14\u5347\u7ea7\u65f6\u4e0d\u5220\u6570\u636e')
Add-CiRow 'CI-65' (U '\u76f4\u64ad\u8bbe\u7f6e\u6807\u9898') 'scripts/verify_current_iptv_settings.py; scripts/verify_live_settings_ui.py; IptvSettingsActivity' (U '\u76f4\u64ad\u8bbe\u7f6e\u6807\u9898\u7d27\u8ddf\u8fd4\u56de\u6309\u94ae\u5de6\u5bf9\u9f50\uff0c\u4e0d\u5728\u5c4f\u5e55\u4e2d\u592e\u3002') 'library.yml static checks + emulator UI bounds' (U '\u68c0\u67e5\u6807\u9898\u680f\u6c34\u5e73\u6392\u5217\u4e0e\u53d6\u6d88\u7a7a\u95f4\u5747\u5206\u5e03\u5e03\u5c40')
Add-CiRow 'CI-66' (U '\u76f4\u64ad\u6e90\u6309\u94ae') 'scripts/verify_current_iptv_settings.py; scripts/verify_live_settings_ui.py; IptvSettingsActivity' (U '\u6dfb\u52a0\u76f4\u64ad\u6e90\u548c\u4fdd\u5b58\u76f4\u64ad\u6e90\u7684\u6309\u94ae\u98ce\u683c\u3001\u6587\u5b57\u6837\u5f0f\u3001\u5bbd\u5ea6\u4e0e\u9ad8\u5ea6\u4e00\u81f4\u3002') 'library.yml static checks + emulator UI bounds' (U '\u6309\u94ae\u7c7b\u578b\u3001\u4fee\u9970\u7b26\u548c\u6587\u5b57\u5c5e\u6027\u76f8\u540c')
Add-CiRow 'CI-67' (U '\u624b\u673a M3U \u5bfc\u5165') 'IptvPlaylistParserTest; scripts/verify_current_iptv_settings.py; IptvPlaylistRepository' (U '\u9009\u62e9\u624b\u673a\u4e2d\u7684 M3U \u6587\u4ef6\u540e\u81ea\u52a8\u89e3\u6790\uff1b\u5730\u5740\u5b57\u6bb5\u4fdd\u5b58\u6240\u9009\u6587\u4ef6\u7684\u539f\u59cb\u8def\u5f84\uff1b\u6b64\u8def\u5f84\u53ef\u518d\u6b21\u8bfb\u53d6\u3002') 'connectedDebugAndroidTest + library.yml static checks' (U '\u4eea\u5668\u7528\u4f8b\u5728\u53d7\u63a7\u6587\u4ef6\u8def\u5f84\u4e2d\u8bfb\u53d6\u548c\u89e3\u6790\u9891\u9053\u540d\u79f0')
Add-CiRow 'CI-68' (U '\u76f4\u64ad\u9996\u6b21\u52a0\u8f7d') 'scripts/verify_current_iptv_settings.py; IptvActivity; IptvPlaylistParserTest' (U '\u5f53\u9009\u4e2d\u6e90\u6ca1\u6709\u4efb\u4f55\u6709\u6548\u9891\u9053\u7f13\u5b58\u65f6\uff0c\u6253\u5f00\u76f4\u64ad\u9875\u81ea\u52a8\u8bf7\u6c42\u5f53\u524d\u6e90\uff1b\u6709\u6548\u9891\u9053\u4fdd\u6301\u4e0d\u81ea\u52a8\u5237\u65b0\u3002') 'connectedDebugAndroidTest + library.yml static checks' (U '\u7a7a\u5217\u8868\u3001\u65e0\u6548 URL \u548c\u6709\u6548\u7f13\u5b58\u5206\u652f\u6d4b\u8bd5')
Add-CiRow 'CI-69' (U '\u81ea\u52a8\u66f4\u65b0\u9ed8\u8ba4\u503c') 'scripts/verify_current_iptv_settings.py; scripts/verify_live_settings_ui.py; SettingsActivity; MainActivity' (U '\u65b0\u5b89\u88c5\u7684\u81ea\u52a8\u66f4\u65b0\u5f00\u5173\u9ed8\u8ba4\u4e3a\u6253\u5f00\uff1b\u7528\u6237\u4e3b\u52a8\u5173\u95ed\u540e\u91cd\u542f\u4ecd\u4fdd\u6301\u5173\u95ed\u3002') 'library.yml static checks + emulator UI bounds' (U '\u8bbe\u7f6e\u4e0e\u4e3b\u9875\u66f4\u65b0\u63d0\u793a\u90fd\u4f7f\u7528\u540c\u4e00\u4e2a\u9ed8\u8ba4\u503c')
Add-CiRow 'CI-70' '移除旧搜索源' 'SearchEngineStoreTest; SearchEngineSettings; MagnetSearchUi' '内置列表与升级后的保存列表均无 clg.im；clg63.top 保留；旧默认源自动切换。' 'connectedDebugAndroidTest' '真实配置迁移仪器测试'
Add-CiRow 'CI-71' '本机读取延迟' 'TorrentSession.PIECE_FINISHED; TorrentTasks; TorrentFileDataSource; TorrentHttpStream' '校验完成事件唤醒读取等待；事件丢失后不迟于 50 ms 重查；回环读取块为 256 KiB；未校验数据不得读取。' 'verify_torrent_speed_config.py + connectedDebugAndroidTest' '事件可唤醒播放器，校验数据和回退检查均正确'
Add-CiRow 'CI-72' '任务车道和 Peer 发现' 'TorrentTasks.schedule; trimCaches; TorrentSessionOptions; cancel' '下载车道使用 maxDownloads；播放/缓存车道和缓存淘汰使用 maxCaches；低供给时每 6 秒发现 Peer；会话状态文件按种子隔离并在彻底删除任务时清理；无调度状态变化时不重复持久化。' 'verify_torrent_tuning.py + connectedDebugAndroidTest' '缓存并发设置生效，任务间会话状态互不覆盖，删除任务清除状态文件，稳定调度周期不重复写任务库'
Add-CiRow 'CI-73' '直播源设置按钮样式' 'IptvSettingsActivity; verify_current_iptv_settings.py' '添加和保存按钮同为浅青绿 tonal 样式；高度 44 dp；文本颜色与按钮样式协调。' 'verify_current_iptv_settings.py + verify_live_settings_ui.py' '界面截图确认按钮比当前小且底色更浅'
Add-CiRow 'CI-74' 'Network Playback feature' 'scripts/verify_network_feature.py; network library; NetworkHomeActivity; NetworkSettingsActivity; NetworkPlayerActivity' 'Check five default sites, search/history, site settings, native detail/player route, and permission boundaries.' 'library static checks + network/app Kotlin compilation' 'All five preset IDs match; live search coverage is handled by CI-113.'
Add-CiRow 'CI-76' '网络播放竖屏入口' 'scripts/verify_network_feature.py; NetworkPlaybackUiTest; MainActivity' '竖屏主页网络播放入口不依赖旋转；卡片窄屏可滚动并可点击。' 'verify_network_feature.py + connectedDebugAndroidTest' '仪器测试在竖屏点入网播并可访问浏览页和底部入口'
Add-CiRow 'CI-77' '网播设置界面' 'scripts/verify_network_feature.py; NetworkPlaybackUiTest; SettingsActivity; NetworkSettingsActivity' '全局设置显示网播设置；页面标题为网播设置；每个站点只占名称和首页地址两行；添加网站下方有删除入口；不显示搜索地址模板；目录默认与磁播根目录相同。' 'verify_network_feature.py + connectedDebugAndroidTest' '仪器测试确认网播设置标题、添加/删除入口和目录按钮可见'
Add-CiRow 'CI-78' '网站原生内容提取' 'scripts/verify_network_feature.py; NetworkCatalog; HTML parser fixture' '从受控HTML卡片和VideoObject JSON-LD提取名称、封面、详情地址；过滤导航链接、登录和会员专享内容；不创建WebView广告页面。' 'verify_network_feature.py + :network:testDebugUnitTest' '受控夹具逐条比对原生结果；登录/广告提示不进入结果列表'
Add-CiRow 'CI-79' '网播内置播放器' 'NetworkPlayerActivity; Media3; scripts/verify_network_feature.py' '内置播放/暂停、时间和拖动进度、快退快进、倍速、音轨字幕、全屏横屏与列表上一条/下一条。' 'verify_network_feature.py + connectedDebugAndroidTest' '模拟器本地视频可播放、拖动进度及切换音轨字幕；实站协议兼容需设备验收'
Add-CiRow 'CI-80' '网播列表与记录管理' 'NetworkLibrary; NetworkDownloads; NetworkPlaybackUiTest; NetworkHomeActivity; scripts/verify_network_feature.py' '播放列表、下载任务和历史独立保存；记录可单条或多选删除、复制地址、清空单个列表；任务可打开/暂停/继续；播放进度写入历史。' 'verify_network_feature.py + connectedDebugAndroidTest' '仪器测试确认三个管理页可达；静态检查记录操作和任务状态入口'
Add-CiRow 'CI-81' '网播下载目录与续传' 'NetworkDownloads; NetworkSites; scripts/verify_network_feature.py' '默认目录沿用磁播OmniPlayer下载根目录；系统文件夹选择授权保存；下载可暂停、Range续传、继续、删除并从所选目录打开。' 'verify_network_feature.py + network/app Kotlin 编译' '源码逐项检查 SAF 写入、Range、暂停、继续和删除；真机选择目录写入验收'
Add-CiRow 'CI-82' '站点切换与列表轮询' 'NetworkHomeActivity; NetworkPlaybackUiTest; scripts/verify_network_feature.py' '切换视频网站后立即加载新站首页；任务/历史轮询只刷新管理列表，不跳回浏览页、不重复抓取站点首页。' 'verify_network_feature.py + connectedDebugAndroidTest' '仪器测试进入任务/历史/播放列表；静态检查站点切换与首页抓取 effect 解耦'
Add-CiRow 'CI-83' '登录内容与访问边界' 'NetworkCatalog; scripts/verify_network_feature.py' '登录后观看、会员专享、付费授权和 DRM 受保护的内容不作为网播结果展示；不执行网页脚本或访问限制绕过。' 'verify_network_feature.py + parser fixture' '含登录/会员提示的输入条目不产生卡片或播放任务'
Add-CiRow 'CI-84' (U '\u7f51\u64ad\u7ba1\u7406\u9875\u5e95\u90e8\u5bfc\u822a') 'NetworkHomeActivity; NetworkPlaybackUiTest; scripts/verify_network_feature.py' (U '\u64ad\u653e\u5217\u8868\u3001\u4efb\u52a1\u3001\u6536\u85cf\u548c\u5386\u53f2\u9875\u5207\u6362\u65f6\uff0c\u56db\u4e2a\u5e95\u90e8\u5165\u53e3\u59cb\u7ec8\u53ef\u89c1\u5e76\u80fd\u5207\u6362\u3002') 'verify_network_feature.py + NetworkPlaybackUiTest' (U '\u6a21\u62df\u5668\u9010\u9879\u6253\u5f00\u56db\u4e2a\u7ba1\u7406\u9875\uff0c\u9a8c\u8bc1\u6807\u9898\u53ca\u56fa\u5b9a\u5e95\u680f\u5165\u53e3')
Add-CiRow 'CI-85' (U '\u7f51\u64ad\u4e0b\u8f7d\u76ee\u5f55\u771f\u5b9e\u8def\u5f84') 'NetworkSites; NetworkSettingsActivity; scripts/verify_network_feature.py; NetworkPlaybackUiTest' (U '\u7f51\u64ad\u9ed8\u8ba4\u4e0b\u8f7d\u4f4d\u4e8e Android/data/com.OmniPlayer/files/Downloads\uff1b\u7f51\u64ad\u8bbe\u7f6e\u5c55\u793a\u5b8c\u6574\u624b\u673a\u76ee\u5f55\u8def\u5f84\u3002') 'verify_network_feature.py + NetworkPlaybackUiTest' (U '\u9ed8\u8ba4\u76ee\u5f55\u548c\u8bbe\u7f6e\u9875\u6587\u672c\u5747\u4e0e\u5e94\u7528\u4e13\u5c5e\u7edd\u5bf9\u8def\u5f84\u4e00\u81f4')
Add-CiRow 'CI-86' (U '\u7f51\u64ad\u5e94\u7528\u5185\u4e0b\u8f7d\u76ee\u5f55\u9009\u62e9') 'NetworkSettingsActivity; scripts/verify_network_feature.py; NetworkPlaybackUiTest' (U '\u4e0b\u8f7d\u76ee\u5f55\u6309\u94ae\u6587\u6848\u4e3a\u9009\u62e9\u4e0b\u8f7d\u6587\u4ef6\u5939\uff1b\u70b9\u51fb\u540e\u4f7f\u7528\u4e0e\u78c1\u64ad\u4e00\u81f4\u7684\u5e94\u7528\u5185\u6587\u4ef6\u5939\u6d4f\u89c8\u5668\uff1b\u63d0\u4f9b\u8fd4\u56de\u4e0a\u7ea7\u3001\u53d6\u6d88\u548c\u9009\u62e9\u5f53\u524d\u6587\u4ef6\u5939\u64cd\u4f5c\u3002') 'verify_network_feature.py + NetworkPlaybackUiTest' (U '\u9759\u6001\u68c0\u67e5\u4e0e\u4eea\u5668\u6d4b\u8bd5\u786e\u8ba4\u6587\u6848\u3001\u8fd4\u56de\u3001\u53d6\u6d88\u3001\u9009\u62e9\u548c\u8def\u5f84\u56de\u663e')
Add-CiRow 'CI-87' (U '\u7f51\u64ad\u7f51\u7ad9\u5361\u7247\u7d27\u51d1\u663e\u793a') 'NetworkSettingsActivity; scripts/verify_network_feature.py; UI screenshot regression' (U '\u6bcf\u4e2a\u7f51\u7ad9\u5361\u7247\u53ea\u663e\u793a\u540d\u79f0\u548c\u9996\u9875\u5730\u5740\uff1b\u538b\u7f29\u5185\u8fb9\u8ddd\u4e0e\u6309\u94ae\u5c3a\u5bf8\uff0c\u4e0d\u663e\u793a\u989d\u5916\u5b57\u6bb5\u3002') 'verify_network_feature.py + captured settings screenshot' (U '\u79fb\u52a8\u7aef\u622a\u56fe\u786e\u8ba4\u7f51\u7ad9\u884c\u53ea\u5360\u4e24\u884c\u5185\u5bb9\u5e76\u4e14\u5361\u7247\u9ad8\u5ea6\u7d27\u51d1')
Add-CiRow 'CI-88' (U '\u7f51\u64ad\u4e3b\u9875\u6807\u9898\u548c\u641c\u7d22\u680f') 'NetworkHomeActivity; NetworkPlaybackUiTest; scripts/verify_network_feature.py' (U '\u7f51\u64ad\u4e3b\u9875\u6807\u9898\u884c\u9ad8\u5ea6\u4e3a 56dp \u5e76\u4e0e\u78c1\u64ad\u6807\u9898\u884c\u4e00\u81f4\uff1b\u641c\u7d22\u3001\u5386\u53f2\u548c\u4e09\u70b9\u8bbe\u7f6e\u63a7\u4ef6\u90fd\u5728\u641c\u7d22\u884c\u5e76\u53ef\u64cd\u4f5c\u3002') 'verify_network_feature.py + NetworkPlaybackUiTest' (U '\u6a21\u62df\u5668\u68c0\u67e5\u6807\u9898\u5bf9\u9f50\u3001\u641c\u7d22\u63d0\u4ea4\u3001\u67e5\u770b\u5386\u53f2\u548c\u6253\u5f00\u8bbe\u7f6e\u83dc\u5355')
Add-CiRow 'CI-89' (U '\u7f51\u64ad\u56db\u9879\u5e95\u90e8\u5bfc\u822a\u4e0e\u6536\u85cf') 'NetworkHomeActivity; NetworkLibrary; NetworkPlaybackUiTest; scripts/verify_network_feature.py' (U '\u7f51\u64ad\u5e95\u90e8\u6309\u7167\u78c1\u64ad\u987a\u5e8f\u63d0\u4f9b\u64ad\u653e\u3001\u4efb\u52a1\u3001\u6536\u85cf\u3001\u5386\u53f2\uff1b\u89c6\u9891\u53ef\u52a0\u5165\u6216\u79fb\u51fa\u6536\u85cf\uff0c\u5e76\u4ece\u6536\u85cf\u9875\u8fdb\u884c\u5220\u9664\u7ba1\u7406\u3002') 'verify_network_feature.py + NetworkPlaybackUiTest' (U '\u4eea\u5668\u6d4b\u8bd5\u53ef\u5207\u6362\u56db\u4e2a\u5e95\u680f\u9875\uff1b\u9759\u6001\u68c0\u67e5\u6536\u85cf\u589e\u5220\u5165\u53e3\u53ca\u72ec\u7acb\u6301\u4e45\u5316')
Add-CiRow 'CI-75' (U '\\u5907\\u7528\\u66f4\\u65b0\\u4ed3') 'AppUpdater.latest; scripts/verify_update_flow.py' (U '\\u5148\\u8bf7\\u6c42\\u4e3b\\u4ed3\\uff1b\\u4e3b\\u4ed3\\u8fd4\\u56de 4xx \\u6216\\u8fde\\u63a5\\u8fde\\u7eed\\u5931\\u8d25\\u65f6\\u67e5\\u516c\\u5f00\\u5907\\u7528\\u4ed3\\uff1b\\u4e3b\\u4ed3\\u53ef\\u7528\\u65f6\\u4e0d\\u67e5\\u5907\\u7528\\u4ed3\\uff1b\\u6309\\u672c\\u673a ABI \\u4e0b\\u8f7d APK \\u5e76\\u663e\\u793a\\u66f4\\u65b0\\u8bf4\\u660e\\u3002') 'verify_update_flow.py + Gradle compile + controlled API fixture' (U '\\u53d7\\u63a7 API \\u5206\\u522b\\u8fd4\\u56de 404/200\\u3001\\u8d85\\u65f6\\u548c\\u65b0\\u7248\\u672c\\uff1b\\u68c0\\u67e5\\u4f9d\\u6b21\\u56de\\u9000\\u3001\\u7248\\u672c\\u6bd4\\u8f83\\u548c ABI \\u8d44\\u4ea7\\u9009\\u62e9\\u3002')
Add-RequirementRow 'M30' (U '\u78c1\u529b\u64ad\u653e') (U '\u97f3\u9891\u6709\u58f0\u4f46\u89c6\u9891\u65e0\u753b\u9762') (U '\u64ad\u653e\u6709\u58f0\u65e0\u753b\u9762\u65f6\u81ea\u52a8\u5207\u6362\u5230\u517c\u5bb9\u89e3\u7801\u5668\uff1b\u65e0\u753b\u9762\u65f6\u4fdd\u7559\u5f53\u524d\u64ad\u653e\u4f4d\u7f6e\uff1b\u6210\u529f\u540e\u663e\u793a\u89c6\u9891\u9996\u5e27\uff1b\u64ad\u653e\u63a7\u4ef6\u663e\u793a\u5a92\u4f53\u65f6\u957f\u3002') 'CI-90,CI-93' (U '\u89e3\u7801\u5668\u56de\u9000\u548c\u753b\u9762\u9a8c\u6536')
Add-RequirementRow 'M31' (U '\u78c1\u529b\u64ad\u653e') (U '\u5b8c\u6210\u4e0b\u8f7d\u6587\u4ef6\u64ad\u653e\u4fe1\u606f') (U '\u4e0b\u8f7d\u5b8c\u6210\u6587\u4ef6\u7528\u672c\u5730\u6587\u4ef6\u64ad\u653e\uff1b\u8bfb\u53d6\u65f6\u957f\u548c\u89c6\u9891\u9ad8\u5ea6\uff1b\u9996\u5e27\u524d\u4e0d\u663e\u793a\u865a\u5047\u64ad\u653e\u65f6\u95f4\u3002') 'CI-91' (U '\u5b8c\u6210\u6587\u4ef6\u4fe1\u606f\u4e0e\u672c\u5730\u91cd\u64ad')
Add-RequirementRow 'M32' (U '\u78c1\u529b\u6536\u85cf') (U '\u6536\u85cf\u6574\u6761\u89e3\u6790\u7ed3\u679c') (U '\u6536\u85cf\u6574\u6761\u78c1\u529b\u89e3\u6790\u7ed3\u679c\u800c\u975e\u5355\u4e2a\u89c6\u9891\uff1b\u6536\u85cf\u663e\u793a\u5728\u5217\u8868\u4e14\u53ef\u91cd\u65b0\u6253\u5f00\u89e3\u6790\u9875\uff1b\u6574\u6761\u6536\u85cf\u5220\u9664\u548c\u5355\u89c6\u9891\u6536\u85cf\u4e92\u4e0d\u5f71\u54cd\u3002') 'CI-92' (U '\u6574\u6761\u78c1\u529b\u89e3\u6790\u6536\u85cf\u7ba1\u7406')
Add-RequirementRow 'M33' (U '\u78c1\u529b\u64ad\u653e') (U 'AVI\u8fb9\u4e0b\u64ad\u653e\u4e0e\u5b8c\u64ad') (U 'AVI \u5f00\u64ad\u4e0d\u7b49\u5f85\u5c3e\u90e8\u7d22\u5f15\uff1b\u9996\u7247\u6821\u9a8c\u540e\u8bfb\u53d6\u65f6\u957f\u548c\u5c3a\u5bf8\uff1b\u4f9b\u7247\u8db3\u591f\u65f6\u8fb9\u4e0b\u8fb9\u64ad\uff1b\u4f9b\u7247\u4f4e\u4e8e\u5a92\u4f53\u7801\u7387\u65f6\u5b8c\u6574\u4e0b\u8f7d\u540e\u5207\u6362\u5df2\u6821\u9a8c\u672c\u5730\u64ad\u653e\uff1b\u5168\u7247\u64ad\u653e\u8fdb\u5ea6\u53ef\u5b8c\u6210\u3002') 'CI-95,CI-96,CI-97,CI-98' (U '\u6307\u5b9a BTIH \u771f\u5b9e\u5168\u7247\u4e0b\u8f7d\u548c\u672c\u5730\u64ad\u653e\u901a\u8fc7\uff1b\u4f4e\u901f swarm \u7f13\u51b2 1 \u6b21\uff0c\u7ed3\u5c3e\u65f6\u95f4\u8bef\u5dee 1.244 \u79d2')
Add-RequirementRow 'N22' (U '\u7f51\u7edc\u64ad\u653e') (U '\u6807\u9898\u548c\u8fd4\u56de\u989c\u8272') (U '\u7f51\u64ad\u9875\u9876\u90e8\u8fd4\u56de\u7bad\u5934\u548c\u6807\u9898\u6587\u5b57\u663e\u793a\u4e3a\u9ed1\u8272\u3002') 'CI-94' (U '\u70b9\u68c0\u7bad\u5934\u548c\u6807\u9898\u7684\u6df1\u8272\u6837\u5f0f')
Add-RequirementRow 'N23' (U '\u7f51\u7edc\u64ad\u653e') (U '\u78c1\u64ad\u8bbe\u7f6e\u5165\u53e3') (U '\u6807\u9898\u680f\u663e\u793a\u9f7f\u8f6e\u56fe\u6807\uff0c\u70b9\u51fb\u540e\u76f4\u63a5\u6253\u5f00\u78c1\u64ad\u8bbe\u7f6e\u3002') 'CI-94' (U '\u70b9\u68c0\u72ec\u7acb\u78c1\u64ad\u8bbe\u7f6e\u6309\u94ae\u53ca\u533a\u57df\u8df3\u8f6c')
Add-RequirementRow 'N24' (U '\u7f51\u7edc\u64ad\u653e') (U '\u6807\u9898\u680f\u89e6\u6478\u5e03\u5c40') (U '\u9876\u90e8\u6807\u9898\u548c\u8fd4\u56de\u63a7\u4ef6\u907f\u5f00\u624b\u673a\u72b6\u6001\u680f\uff0c\u964d\u4f4e\u5230\u53ef\u89e6\u8fbe\u4f4d\u7f6e\u3002') 'CI-94' (U '\u68c0\u67e5\u4f7f\u7528\u7cfb\u7edf\u5b89\u5168\u533a\u540e\u6807\u9898\u680f\u4f4d\u7f6e')
Add-RequirementRow 'N25' (U '\u7f51\u7edc\u64ad\u653e') (U '\u641c\u7d22\u7f51\u7ad9\u9009\u62e9') (U '\u641c\u7d22\u680f\u4e09\u70b9\u6309\u94ae\u7528\u4e8e\u9009\u62e9\u5f53\u524d\u641c\u7d22\u7f51\u7ad9\uff0c\u4e0d\u7528\u6765\u4ee3\u66ff\u78c1\u64ad\u8bbe\u7f6e\u3002') 'CI-94' (U '\u70b9\u51fb\u4e09\u70b9\u663e\u793a\u7f51\u7ad9\u5217\u8868\uff0c\u9009\u4e2d\u7f51\u7ad9\u540e\u4fdd\u5b58\u4e3a\u5f53\u524d\u7ad9\u70b9')
Add-RequirementRow 'N26' (U '\u7f51\u7edc\u64ad\u653e') (U '\u7f51\u7ad9\u9009\u62e9\u56fe\u6807') (U '\u7f51\u7ad9\u9009\u62e9\u4f7f\u7528\u4e0e\u78c1\u64ad\u641c\u7d22\u680f\u4e00\u81f4\u7684\u5782\u76f4\u4e09\u70b9\u56fe\u6807\u3002') 'CI-94' (U '\u70b9\u68c0\u4e09\u70b9\u56fe\u6807\u7c7b\u578b\u548c\u5927\u5c0f')
Add-RequirementRow 'N27' (U '\u7f51\u7edc\u64ad\u653e') (U '\u6536\u85cf\u5bfc\u822a\u56fe\u6807') (U '\u7f51\u64ad\u6536\u85cf\u5bfc\u822a\u4f7f\u7528\u4e0e\u78c1\u64ad\u6536\u85cf\u9879\u76f8\u540c\u7684\u4e66\u7b7e\u56fe\u6807\u3002') 'CI-94' (U '\u70b9\u68c0\u7f51\u64ad\u5e95\u90e8\u6536\u85cf\u9879\u4f7f\u7528 Bookmarks \u56fe\u6807')


Add-CiRow 'CI-94' (U '\u7f51\u64ad\u9875\u5934\u3001\u7f51\u7ad9\u9009\u62e9\u548c\u6536\u85cf\u56fe\u6807') 'NetworkHomeActivity; scripts/verify_network_feature.py' (U '\u68c0\u67e5\u8fd4\u56de\u548c\u6807\u9898\u4e3a\u6df1\u8272\uff1b\u9f7f\u8f6e\u6309\u94ae\u6253\u5f00\u78c1\u64ad\u8bbe\u7f6e\uff1b\u9876\u680f\u4f7f\u7528\u7cfb\u7edf\u5b89\u5168\u533a\uff1b\u4e09\u70b9\u7528\u4e8e\u9009\u7ad9\u5e76\u4f7f\u7528\u540c\u578b\u56fe\u6807\uff1b\u6536\u85cf\u4f7f\u7528 Bookmarks \u56fe\u6807\u3002') 'verify_network_feature.py + NetworkHomeActivity compile' (U '\u516d\u9879\u72ec\u7acb\u9759\u6001\u65ad\u8a00\u9010\u4e00\u901a\u8fc7\uff1b\u5b8c\u6574\u6a21\u5757\u4e2d\u4e3a\u4e0a\u8ff0\u516d\u6761\u9700\u6c42\u5206\u522b\u68c0\u67e5')
Add-CiRow 'CI-90' (U '\u97f3\u9891\u6709\u58f0\u4f46\u89c6\u9891\u65e0\u753b\u9762') 'PlayerActivity; VlcTorrentPlayer; MediaFormats; LifecycleAndTaskDeletionTest; scripts/verify_current_turn.py' (U '\u65e0\u9996\u5e27\u65f6\u5207\u5230 LibVLC \u5e76\u4fdd\u7559\u64ad\u653e\u70b9\uff1b\u65e0\u89c6\u9891\u8f68\u9053\u65f6\u4e0d\u80fd\u53ea\u51ed\u97f3\u8f68\u5224\u5b9a\u6210\u529f\uff1b\u89e3\u7801\u9519\u8bef\u4e0d\u5d29\u6e83\u3002') 'verify_current_turn.py + connectedDebugAndroidTest' (U '\u53d7\u63a7 H.264 \u89c6\u9891\u6837\u672c\u68c0\u67e5\u89c6\u9891\u8f68\u9053\u3001\u9996\u5e27\u548c\u65f6\u957f\uff1b\u771f\u5b9e\u78c1\u529b\u5fc5\u987b\u5b9e\u673a\u590d\u6d4b')
Add-CiRow 'CI-91' (U '\u5b8c\u6210\u4e0b\u8f7d\u6587\u4ef6\u64ad\u653e\u4fe1\u606f') 'PlayerActivity; MediaFacts; StoredVideos; LifecycleAndTaskDeletionTest; scripts/verify_current_turn.py' (U '\u5b8c\u6210\u6587\u4ef6\u4ece\u6821\u9a8c\u540e\u672c\u5730\u6587\u4ef6\u64ad\u653e\uff1b\u5a92\u4f53\u4fe1\u606f\u5f02\u6b65\u63a2\u6d4b\uff1b\u9996\u5e27\u524d\u65f6\u95f4\u4fdd\u6301 00:00\u3002') 'connectedDebugAndroidTest + verify_current_turn.py' (U '\u672c\u5730\u6587\u4ef6\u4e0e\u4eea\u5668\u6d4b\u8bd5\u901a\u8fc7')
Add-CiRow 'CI-92' (U '\u6574\u6761\u78c1\u529b\u89e3\u6790\u6536\u85cf') 'LibraryStore; PlayerActivity; MainActivity; ManagedLibrary; LifecycleAndTaskDeletionTest' (U '\u4fdd\u5b58\u78c1\u529b\u89e3\u6790\u7ed3\u679c\uff1b\u6536\u85cf\u9875\u533a\u5206\u6574\u6761\u6536\u85cf\u548c\u5355\u6587\u4ef6\u6536\u85cf\uff1b\u6574\u6761\u6536\u85cf\u53ef\u6253\u5f00\u89e3\u6790\u9875\u5e76\u53ef\u5355\u72ec\u5220\u9664\u3002') 'connectedDebugAndroidTest + verify_current_turn.py' (U '\u6301\u4e45\u5316\u4eea\u5668\u56de\u5f52\u9010\u9879\u901a\u8fc7')
Add-CiRow 'CI-93' (U '\u6307\u5b9a BTIH \u771f\u5b9e\u8fb9\u4e0b\u8fb9\u64ad\u9a8c\u6536') '.github/workflows/user-magnet-acceptance.yml; UserMagnetAcceptanceTest; PlayerActivity; TorrentTasks' (U '\u786e\u8ba4\u5143\u6570\u636e\u3001\u89c6\u9891\u9996\u5e27\u3001\u65f6\u957f\u53ef\u7528\uff0c\u4e14\u64ad\u653e\u4f4d\u7f6e\u81f3\u5c11\u524d\u8fdb 15 \u79d2\u3002') 'GitHub Actions workflow_dispatch; Android emulator instrumentation' (U '\u8fdc\u7a0b\u6a21\u62df\u5668\u9700\u627e\u5230\u5a92\u4f53\u8282\u70b9\uff1b\u65e0 peer \u65f6\u4fdd\u5b58\u5931\u8d25\u8bc1\u636e\uff0c\u4e0d\u80fd\u4ee5\u53d7\u63a7\u6837\u672c\u4ee3\u66ff')
Add-CiRow 'CI-95' (U '\u78c1\u529b AVI \u5206\u7247\u8bfb\u53d6') 'LifecycleAndTaskDeletionTest#networkAviTailIndexRangeIsDeferredOnlyUntilStartupFrame; TorrentFileDataSource; TorrentHttpStream; CachePlaybackPolicy; scripts/verify_avi_stream_playback.py' (U '\u6162\u7247\u7ee7\u7eed\u7b49\u5f85\uff1b\u9996\u5e27\u524d AVI \u5c3e\u90e8 Range \u8bf7\u6c42\u6682\u7f13\uff1b\u9996\u7247\u524d\u4fdd\u6301\u8fde\u7eed\u8c03\u5ea6\uff1b\u9000\u51fa\u64ad\u653e\u53d6\u6d88\u7b49\u5f85\u3002') 'verify_avi_stream_playback.py + connectedDebugAndroidTest' (U '\u9759\u6001\u65ad\u8a00\u68c0\u67e5 Range \u6682\u7f13\u3001\u5206\u7247\u4f18\u5148\u548c\u53ef\u53d6\u6d88\uff1b\u6a21\u62df\u5668\u7528\u4f8b\u8986\u76d6\u6162\u7247\u548c\u8bfb\u53d6\u8fb9\u754c')
Add-CiRow 'CI-96' (U '\u78c1\u529b AVI \u9996\u5e27\u4e0e\u5b8c\u64ad') 'LifecycleAndTaskDeletionTest; fixture_mjpeg.avi; MediaFacts; VlcTorrentPlayer' (U '\u622a\u65ad AVI \u4e3b\u5934\u4e5f\u80fd\u8bfb\u65f6\u957f\u548c\u5c3a\u5bf8\uff1b\u5b8c\u6574\u6837\u672c\u5fc5\u987b\u6709\u9996\u5e27\u3001\u65f6\u957f\u5e76\u64ad\u653e\u81f3\u6587\u4ef6\u7ed3\u5c3e\uff0c\u5dee\u503c\u4e0d\u8d85 1 \u79d2\u3002') 'connectedDebugAndroidTest' (U '\u53d7\u63a7\u622a\u65ad\u4e3b\u5934\u4eea\u5668\u6d4b\u8bd5\uff1b\u53d7\u63a7 AVI \u5168\u7247\u5b8c\u64ad\u6d4b\u8bd5')
Add-CiRow 'CI-97' (U '\u771f\u5b9e AVI BTIH \u8fb9\u4e0b\u8fb9\u64ad\u4e0e\u5168\u7247\u9a8c\u6536') 'scripts/run_user_magnet_acceptance.ps1 -RequireFullPlayback; UserMagnetAcceptanceTest' (U '\u771f\u5b9e\u78c1\u529b\u9700\u663e\u793a\u9996\u5e27\u3001\u65f6\u957f\u5e76\u64ad\u653e\u81f3\u6587\u4ef6\u7ed3\u5c3e\uff1b\u4f9b\u7247\u8db3\u591f\u65f6\u8fb9\u4e0b\u8fb9\u64ad\uff1b\u4f9b\u7247\u4e0d\u8db3\u65f6\u4e0b\u5b8c\u540e\u672c\u5730\u64ad\u653e\uff1b\u7ed3\u5c3e\u8bef\u5dee\u2264 1.5 \u79d2\uff0c\u7f13\u51b2\u8f6c\u6362\u2264 3 \u6b21\u3002') 'Local Android 15 emulator; live BT peers required' (U '\u5b9e\u6d4b\u901a\u8fc7\uff1a720x408\uff0c\u65f6\u957f 300080 ms\uff0c\u7ed3\u5c3e 298836 ms\uff0c\u8bef\u5dee 1244 ms\uff0c\u7f13\u51b2 1 \u6b21')
Add-CiRow 'CI-105' (U '\u7edf\u4e00\u64cd\u4f5c\u6309\u94ae\u6837\u5f0f') 'scripts/verify_shared_action_ui.py; OmniActionButton; settings/source/download/search-engine/site actions' (U '\u6bcf\u4e2a\u5168\u5bbd\u4e3b\u64cd\u4f5c\u6309\u94ae\u5747\u4f7f\u7528 core OmniActionButton\uff1b\u6309\u94ae\u9ad8\u5ea6 48dp\u3001\u5706\u89d2 12dp\u3001\u4e3b\u6587\u5b57 14sp\u548c\u914d\u8272\u76f8\u540c\uff1b\u64cd\u4f5c\u6587\u6848\u548c\u70b9\u51fb\u56de\u8c03\u4fdd\u7559\u3002') 'verify_shared_action_ui.py + emulator screenshot regression' (U '\u6e90\u7801\u68c0\u67e5\u6240\u6709\u6307\u5b9a\u64cd\u4f5c\u9875\u8c03\u7528\u516c\u5171\u6309\u94ae\uff1b\u4eea\u5668\u622a\u56fe\u5bf9\u6bd4\u6309\u94ae\u5c3a\u5bf8\u4e0e\u89c6\u89c9\u6837\u5f0f')
Add-CiRow 'CI-106' (U '\u529f\u80fd\u9875\u5e95\u90e8\u5bfc\u822a\u7edf\u4e00') 'scripts/verify_shared_action_ui.py; OmniBottomNavigation; MainActivity; NetworkHomeActivity' (U '\u78c1\u64ad\u548c\u7f51\u64ad\u5747\u8c03\u7528 core OmniBottomNavigation\uff1b\u56db\u4e2a\u5165\u53e3\u56fe\u6807 24dp\u3001\u6587\u5b57\u548c\u680f\u80cc\u666f\u6837\u5f0f\u76f8\u540c\uff1b\u6bcf\u9879\u8df3\u8f6c\u5230\u5bf9\u5e94\u5185\u5bb9\u9875\u3002') 'verify_shared_action_ui.py + NetworkPlaybackUiTest + UI regression' (U '\u6a21\u62df\u5668\u5206\u522b\u70b9\u51fb\u64ad\u653e\u3001\u4efb\u52a1\u3001\u6536\u85cf\u548c\u5386\u53f2\u5e76\u786e\u8ba4\u9875\u9762\u5207\u6362\u6210\u529f\uff1b\u4e24\u4e2a\u529f\u80fd\u5bfc\u822a\u754c\u9762\u4f7f\u7528\u540c\u4e00\u7ec4\u4ef6')
Add-CiRow 'CI-107' (U '\u7f51\u64ad\u7ad9\u70b9\u641c\u7d22\u9002\u914d') 'NetworkSiteAdapters; NetworkCatalog; NetworkSiteSearchAdapters; scripts/verify_network_site_pipeline.py' (U '\u4e94\u4e2a\u9884\u7f6e\u7ad9\u70b9\u4f7f\u7528\u5404\u81ea\u516c\u5f00\u641c\u7d22\u6570\u636e\u548c\u89e3\u6790\u89c4\u5219\uff1b\u5361\u7247\u6587\u5b57\u3001\u5c01\u9762\u3001\u8be6\u60c5\u94fe\u63a5\u548c\u96c6\u6570\u6765\u81ea\u7ad9\u70b9\u641c\u7d22\u7ed3\u679c\u3002') 'verify_network_site_pipeline.py + :network:testDebugUnitTest' (U '\u4e94\u4e2a\u7ad9\u70b9 ID \u5747\u6307\u5411\u81ea\u5df1\u7684\u641c\u7d22\u548c\u9875\u9762\u89c4\u5219\uff1b\u79bb\u7ebf\u5927\u5c0f\u4e8b\u4ef6\u5939\u5177\u9010\u5b57\u6bb5\u901a\u8fc7')
Add-CiRow 'CI-108' (U '\u7f51\u64ad\u8be6\u60c5\u89e3\u6790') 'NetworkCatalog.fetchDetail; NetworkDetail; NetworkSiteAdapters; scripts/verify_network_site_pipeline.py' (U '\u70b9\u51fb\u7ed3\u679c\u540e\u63d0\u53d6\u5f71\u7247\u8be6\u60c5\u6807\u9898\u3001\u5c01\u9762\u548c\u4ecb\u7ecd\uff1b\u76f8\u5bf9\u94fe\u63a5\u6309\u6240\u5c5e\u7ad9\u70b9\u4e3b\u9875\u89e3\u6790\u4e3a\u8be6\u60c5\u9875\u5730\u5740\u3002') 'verify_network_site_pipeline.py + :network:testDebugUnitTest' (U '\u5bf9\u6bcf\u4e2a\u7ad9\u70b9\u8fd0\u884c\u8be6\u60c5 HTML \u5939\u5177\uff0c\u9a8c\u6536\u6807\u9898\u3001\u63cf\u8ff0\u548c\u5c01\u9762\u94fe\u63a5')
Add-CiRow 'CI-109' (U '\u7f51\u64ad\u9009\u96c6\u89c4\u5219') 'NetworkCatalog.parseDetail; NetworkEpisodeGroup; NetworkSiteAdapters; scripts/verify_network_site_pipeline.py' (U '\u8be6\u60c5\u9875\u4e2d\u7684\u5267\u96c6\u6216\u5206\u96c6\u6309\u7ad9\u70b9\u89c4\u5219\u63d0\u53d6\u5e76\u53bb\u91cd\uff1b\u70b9\u51fb\u67d0\u4e00\u96c6\u4f7f\u7528\u8be5\u96c6\u5730\u5740\u89e3\u6790\u3002') 'verify_network_site_pipeline.py + :network:testDebugUnitTest' (U '\u79bb\u7ebf\u8be6\u60c5\u5939\u5177\u8fd4\u56de\u9884\u671f\u5267\u96c6\u6570\u3001\u6807\u9898\u548c\u987a\u5e8f\uff1b\u91cd\u590d URL \u4ec5\u51fa\u73b0\u4e00\u6b21')
Add-CiRow 'CI-110' (U '\u7f51\u64ad\u516c\u5f00\u64ad\u653e\u5730\u5740') 'NetworkCatalog.resolveEpisodeMedia; NetworkPlayerActivity; Media3; scripts/verify_network_site_pipeline.py' (U '\u7ad9\u70b9\u6309\u72ec\u7acb\u89c4\u5219\u63d0\u53d6\u516c\u5f00 HTTPS MP4/HLS/DASH \u5730\u5740\uff1b\u8be5\u5730\u5740\u4ea4\u7531\u5185\u7f6e Media3 \u64ad\u653e\u5668\u52a0\u8f7d\u3002') 'verify_network_site_pipeline.py + :network:testDebugUnitTest + assembleDebug' (U '\u5939\u5177\u4e2d\u7684\u516c\u5f00\u6d41\u8fdb\u5165\u64ad\u653e\u542f\u52a8\u8c03\u7528\uff1bHLS/DASH \u6a21\u5757\u4e0e\u5a92\u4f53\u683c\u5f0f\u5217\u5165\u6784\u5efa')
Add-CiRow 'CI-111' (U '\u7f51\u64ad\u8be6\u60c5\u548c\u64ad\u653e\u4ea4\u4e92') 'NetworkDetailActivity; NetworkPlaybackUiTest; scripts/verify_network_site_pipeline.py' (U '\u641c\u7d22\u7ed3\u679c\u6253\u5f00\u539f\u751f\u8be6\u60c5\u9875\uff1b\u53ef\u9009\u62e9\u96c6\u6570\u3001\u64ad\u653e\u6216\u4e0b\u8f7d\uff1b\u64ad\u653e\u4f7f\u7528\u5185\u7f6e\u64ad\u653e\u5668\uff1b\u8fd4\u56de\u6309\u94ae\u8fd4\u56de\u4e0a\u4e00\u5c42\u3002') 'NetworkPlaybackUiTest + verify_network_site_pipeline.py' (U '\u6a21\u62df\u5668\u68c0\u67e5\u539f\u751f\u8be6\u60c5\u548c\u9009\u96c6\u754c\u9762\u53ef\u8fbe\uff1b\u53d7\u63a7\u64ad\u653e\u5730\u5740\u8c03\u8d77 NetworkPlayerActivity')
Add-CiRow 'CI-112' (U '\u7f51\u64ad\u8bbf\u95ee\u6743\u9650\u8fb9\u754c') 'NetworkCatalog; scripts/verify_network_site_pipeline.py' (U '\u53ea\u5904\u7406\u516c\u5f00\u76f4\u94fe\uff1b\u767b\u5f55\u3001\u4f1a\u5458\u4ed8\u8d39\u6388\u6743\u548c DRM \u5185\u5bb9\u4fdd\u7559\u5b98\u65b9\u64ad\u653e\u6216\u6388\u6743\u68c0\u67e5\uff1b\u4e0d\u5728\u9875\u5185\u8fd0\u884c\u7ad9\u70b9\u811a\u672c\u3002') 'verify_network_site_pipeline.py + :network:testDebugUnitTest' (U '\u4f7f\u7528\u767b\u5f55\u9875\u548c\u516c\u5f00\u76f4\u94fe\u5939\u5177\uff1b\u524d\u8005\u4e0d\u4f1a\u751f\u6210\u53ef\u64ad\u653e\u4efb\u52a1\uff0c\u540e\u8005\u4ec5\u53d6\u51fa\u516c\u5f00\u5730\u5740')
Add-CiRow 'CI-114' (U '\u89e3\u7801\u56de\u9000\u8986\u76d6\u6240\u6709\u89c6\u9891\u5bb9\u5668') 'MediaFormats; PlayerActivity; ResourceFormatTest' (U '\u4e3b\u89e3\u7801\u5668\u89e3\u7801\u5931\u8d25\u65f6\uff0c\u6240\u6709\u53ef\u8bc6\u522b\u7684\u89c6\u9891\u5bb9\u5668\u90fd\u5207\u6362\u5230 LibVLC/FFmpeg\uff1b\u975e\u89c6\u9891\u6587\u4ef6\u4e0d\u5207\u6362\u3002') ':app:connectedDebugAndroidTest ResourceFormatTest' (U '\u6bcf\u4e2a\u8bc6\u522b\u7684\u89c6\u9891\u6269\u5c55\u540d\u5747\u6309\u7b56\u7565\u56de\u9000\uff1bZIP \u548c SRT \u4e0d\u56de\u9000')
Add-CiRow 'CI-115' 'MP4 H.264/AAC' 'scripts/video_format_fixture.py; scripts/verify_video_formats.py; VlcTorrentPlayer' 'Play the MP4 H.264/AAC real sample and verify rendered video plus sample SHA-256.' 'run_local_full_ci.ps1 + Android 15 emulator' 'Playback position advances and downloaded bytes match the generated sample.'
Add-CiRow 'CI-116' 'MKV H.265/AAC' 'scripts/video_format_fixture.py; scripts/verify_video_formats.py; VlcTorrentPlayer' 'Play the MKV H.265/AAC real sample and verify rendered video plus sample SHA-256.' 'run_local_full_ci.ps1 + Android 15 emulator' 'Playback position advances and downloaded bytes match the generated sample.'
Add-CiRow 'CI-117' 'WebM VP9/Opus' 'scripts/video_format_fixture.py; scripts/verify_video_formats.py; VlcTorrentPlayer' 'Play the WebM VP9/Opus real sample and verify rendered video plus sample SHA-256.' 'run_local_full_ci.ps1 + Android 15 emulator' 'Playback position advances and downloaded bytes match the generated sample.'
Add-CiRow 'CI-118' 'AVI MPEG-4/MP3' 'scripts/video_format_fixture.py; scripts/verify_video_formats.py; VlcTorrentPlayer' 'Play the AVI MPEG-4/MP3 real sample and verify rendered video plus sample SHA-256.' 'run_local_full_ci.ps1 + Android 15 emulator' 'Playback position advances and downloaded bytes match the generated sample.'
Add-CiRow 'CI-119' 'FLV FLV/MP3' 'scripts/video_format_fixture.py; scripts/verify_video_formats.py; VlcTorrentPlayer' 'Play the FLV FLV/MP3 real sample and verify rendered video plus sample SHA-256.' 'run_local_full_ci.ps1 + Android 15 emulator' 'Playback position advances and downloaded bytes match the generated sample.'
Add-CiRow 'CI-120' 'WMV WMV2/WMA' 'scripts/video_format_fixture.py; scripts/verify_video_formats.py; VlcTorrentPlayer' 'Play the WMV WMV2/WMA real sample and verify rendered video plus sample SHA-256.' 'run_local_full_ci.ps1 + Android 15 emulator' 'Playback position advances and downloaded bytes match the generated sample.'
Add-CiRow 'CI-121' 'MPEG-PS MPEG-2/MP2' 'scripts/video_format_fixture.py; scripts/verify_video_formats.py; VlcTorrentPlayer' 'Play the MPEG-PS MPEG-2/MP2 real sample and verify rendered video plus sample SHA-256.' 'run_local_full_ci.ps1 + Android 15 emulator' 'Playback position advances and downloaded bytes match the generated sample.'
Add-CiRow 'CI-122' 'MPEG-TS H.264/AAC' 'scripts/video_format_fixture.py; scripts/verify_video_formats.py; VlcTorrentPlayer' 'Play the MPEG-TS H.264/AAC real sample and verify rendered video plus sample SHA-256.' 'run_local_full_ci.ps1 + Android 15 emulator' 'Playback position advances and downloaded bytes match the generated sample.'
Add-CiRow 'CI-123' 'M2TS MPEG-2/AC-3' 'scripts/video_format_fixture.py; scripts/verify_video_formats.py; VlcTorrentPlayer' 'Play the M2TS MPEG-2/AC-3 real sample and verify rendered video plus sample SHA-256.' 'run_local_full_ci.ps1 + Android 15 emulator' 'Playback position advances and downloaded bytes match the generated sample.'
Add-CiRow 'CI-124' 'MOV H.264/AAC' 'scripts/video_format_fixture.py; scripts/verify_video_formats.py; VlcTorrentPlayer' 'Play the MOV H.264/AAC real sample and verify rendered video plus sample SHA-256.' 'run_local_full_ci.ps1 + Android 15 emulator' 'Playback position advances and downloaded bytes match the generated sample.'
Add-CiRow 'CI-125' '3GP MPEG-4/AAC' 'scripts/video_format_fixture.py; scripts/verify_video_formats.py; VlcTorrentPlayer' 'Play the 3GP MPEG-4/AAC real sample and verify rendered video plus sample SHA-256.' 'run_local_full_ci.ps1 + Android 15 emulator' 'Playback position advances and downloaded bytes match the generated sample.'
Add-CiRow 'CI-126' 'F4V H.264/AAC' 'scripts/video_format_fixture.py; scripts/verify_video_formats.py; VlcTorrentPlayer' 'Play the RM RealVideo 2/RealAudio real sample and verify rendered video plus sample SHA-256.' 'run_local_full_ci.ps1 + Android 15 emulator' 'Playback position advances and downloaded bytes match the generated sample.'
Add-CiRow 'CI-127' 'OGV Theora/Vorbis' 'scripts/video_format_fixture.py; scripts/verify_video_formats.py; VlcTorrentPlayer' 'Play the OGV Theora/Vorbis real sample and verify rendered video plus sample SHA-256.' 'run_local_full_ci.ps1 + Android 15 emulator' 'Playback position advances and downloaded bytes match the generated sample.'
Add-CiRow 'CI-128' 'MP4 AV1/AAC' 'scripts/video_format_fixture.py; scripts/verify_video_formats.py; VlcTorrentPlayer' 'Play the MP4 AV1/AAC real sample and verify rendered video plus sample SHA-256.' 'run_local_full_ci.ps1 + Android 15 emulator' 'Playback position advances and downloaded bytes match the generated sample.'
Add-CiRow 'CI-129' 'WebM VP8/Vorbis' 'scripts/video_format_fixture.py; scripts/verify_video_formats.py; VlcTorrentPlayer' 'Play the WebM VP8/Vorbis real sample and verify rendered video plus sample SHA-256.' 'run_local_full_ci.ps1 + Android 15 emulator' 'Playback position advances and downloaded bytes match the generated sample.'
Add-CiRow 'CI-130' '3GP H.263/AAC' 'scripts/video_format_fixture.py; scripts/verify_video_formats.py; VlcTorrentPlayer' 'Play the 3GP H.263/AAC real sample and verify rendered video plus sample SHA-256.' 'run_local_full_ci.ps1 + Android 15 emulator' 'Playback position advances and downloaded bytes match the generated sample.'
Add-CiRow 'CI-113' (U '\u7f51\u64ad\u4e94\u7ad9\u641c\u7d22\u4e00\u81f4') 'NetworkSearchParityAcceptanceTest; NetworkSearchAcceptance; scripts/verify_network_search_parity.py' (U '\u5728 5 \u4e2a\u9884\u7f6e\u7ad9\u70b9\u5206\u522b\u641c\u7d22 3 \u4e2a\u5173\u952e\u8bcd\uff1b\u9010\u9879\u5bf9\u6bd4\u7f51\u7ad9\u7ed3\u679c\u540d\u79f0\u548c\u987a\u5e8f\uff0c\u68c0\u67e5\u8be6\u60c5\u5730\u5740\u548c\u96c6\u6570\u3002') 'connectedDebugAndroidTest + :network:testDebugUnitTest + verify_network_search_parity.py' (U '45 \u4e2a\u7528\u4f8b\u5168\u901a\u8fc7\uff1b\u7f51\u7ad9\u65e0\u7ed3\u679c\u3001\u8bf7\u6c42\u5931\u8d25\u6216\u5b57\u6bb5\u4e0d\u4e00\u81f4\u5747\u5224\u5931')

Add-CiRow 'CI-98' (U '\u4f4e\u901f AVI \u4fdd\u5e95\u64ad\u653e') 'CachePlaybackPolicyTest; UserMagnetAcceptanceTest; PlayerActivity; CachePlaybackPolicy; scripts/verify_avi_stream_playback.py' (U '\u4f4e\u4e8e\u5a92\u4f53\u7801\u7387\u65f6\u4e0d\u542f\u52a8\u5361\u5e27\u6d41\u64ad\uff1b\u4efb\u52a1\u7ee7\u7eed\u4e0b\u8f7d\uff1b\u6587\u4ef6\u9a8c\u8bc1\u5b8c\u6210\u540e\u81ea\u52a8\u5207\u5230\u672c\u5730\u64ad\u653e\uff1b\u4f9b\u7247\u8db3\u591f\u4ecd\u8fb9\u4e0b\u8fb9\u64ad\u3002') 'connectedDebugAndroidTest + live BTIH diagnostic' (U '\u771f\u5b9e BTIH \u4f4e\u901f\u56de\u9000\u3001\u5b8c\u6574\u4e0b\u8f7d\u53ca\u6821\u9a8c\u672c\u5730\u64ad\u653e\u5168\u90e8\u901a\u8fc7')
Add-RequirementRow 'N39' (U '\u78c1\u64ad\u64ad\u653e') (U '\u591a\u5bb9\u5668\u89c6\u9891\u89e3\u7801') (U '\u786c\u4ef6\u89e3\u7801\u5931\u8d25\u6216\u65e0\u9996\u5e27\u65f6\u56de\u9000 LibVLC/FFmpeg\uff1b\u8986\u76d6 16 \u7c7b\u5bb9\u5668\u4e0e\u7f16\u7801\u6837\u7247\u3002') 'CI-114,CI-115,CI-116,CI-117,CI-118,CI-119,CI-120,CI-121,CI-122,CI-123,CI-124,CI-125,CI-126,CI-127,CI-128,CI-129,CI-130' (U '16 \u7c7b\u6837\u7247\u9010\u9879\u6709\u753b\u9762\u4e14\u6821\u9a8c\u548c\u4e00\u81f4')
Add-RequirementRow 'N29' (U '\u7f51\u7edc\u64ad\u653e') (U '\u7231\u5947\u827a\u7ad9\u70b9\u8be6\u60c5\u4e0e\u9009\u96c6') (U '\u7231\u5947\u827a\u641c\u7d22\u4f7f\u7528\u72ec\u7acb\u7ad9\u70b9\u89c4\u5219\uff1b\u8be6\u60c5\u9875\u63d0\u53d6\u5f71\u7247\u6807\u9898\u548c\u4ecb\u7ecd\uff1b\u9009\u96c6\u5217\u8868\u53ef\u9010\u96c6\u9009\u62e9\uff1b\u53ea\u89e3\u6790\u7ad9\u70b9\u516c\u5f00\u63d0\u4f9b\u7684\u64ad\u653e\u5730\u5740\u5e76\u4ea4\u7ed9\u5185\u7f6e\u64ad\u653e\u5668\u3002') 'CI-107,CI-108,CI-109,CI-110' (U '\u72ec\u7acb\u68c0\u67e5\u641c\u7d22\u3001\u8be6\u60c5\u3001\u9009\u96c6\u548c\u516c\u5f00\u64ad\u653e\u5730\u5740\u89c4\u5219')
Add-RequirementRow 'N30' (U '\u7f51\u7edc\u64ad\u653e') (U '\u817e\u8baf\u89c6\u9891\u7ad9\u70b9\u8be6\u60c5\u4e0e\u9009\u96c6') (U '\u817e\u8baf\u89c6\u9891\u641c\u7d22\u4f7f\u7528\u72ec\u7acb\u7ad9\u70b9\u89c4\u5219\uff1b\u8be6\u60c5\u9875\u63d0\u53d6\u5f71\u7247\u6807\u9898\u548c\u4ecb\u7ecd\uff1b\u9009\u96c6\u5217\u8868\u53ef\u9010\u96c6\u9009\u62e9\uff1b\u53ea\u89e3\u6790\u7ad9\u70b9\u516c\u5f00\u63d0\u4f9b\u7684\u64ad\u653e\u5730\u5740\u5e76\u4ea4\u7ed9\u5185\u7f6e\u64ad\u653e\u5668\u3002') 'CI-107,CI-108,CI-109,CI-110' (U '\u72ec\u7acb\u68c0\u67e5\u641c\u7d22\u3001\u8be6\u60c5\u3001\u9009\u96c6\u548c\u516c\u5f00\u64ad\u653e\u5730\u5740\u89c4\u5219')
Add-RequirementRow 'N31' (U '\u7f51\u7edc\u64ad\u653e') (U '\u4f18\u9177\u7ad9\u70b9\u8be6\u60c5\u4e0e\u9009\u96c6') (U '\u4f18\u9177\u641c\u7d22\u4f7f\u7528\u72ec\u7acb\u7ad9\u70b9\u89c4\u5219\uff1b\u8be6\u60c5\u9875\u63d0\u53d6\u5f71\u7247\u6807\u9898\u548c\u4ecb\u7ecd\uff1b\u9009\u96c6\u5217\u8868\u53ef\u9010\u96c6\u9009\u62e9\uff1b\u53ea\u89e3\u6790\u7ad9\u70b9\u516c\u5f00\u63d0\u4f9b\u7684\u64ad\u653e\u5730\u5740\u5e76\u4ea4\u7ed9\u5185\u7f6e\u64ad\u653e\u5668\u3002') 'CI-107,CI-108,CI-109,CI-110' (U '\u72ec\u7acb\u68c0\u67e5\u641c\u7d22\u3001\u8be6\u60c5\u3001\u9009\u96c6\u548c\u516c\u5f00\u64ad\u653e\u5730\u5740\u89c4\u5219')
Add-RequirementRow 'N32' (U '\u7f51\u7edc\u64ad\u653e') (U '\u8292\u679cTV\u7ad9\u70b9\u8be6\u60c5\u4e0e\u9009\u96c6') (U '\u8292\u679cTV\u641c\u7d22\u4f7f\u7528\u72ec\u7acb\u7ad9\u70b9\u89c4\u5219\uff1b\u8be6\u60c5\u9875\u63d0\u53d6\u5f71\u7247\u6807\u9898\u548c\u4ecb\u7ecd\uff1b\u9009\u96c6\u5217\u8868\u53ef\u9010\u96c6\u9009\u62e9\uff1b\u53ea\u89e3\u6790\u7ad9\u70b9\u516c\u5f00\u63d0\u4f9b\u7684\u64ad\u653e\u5730\u5740\u5e76\u4ea4\u7ed9\u5185\u7f6e\u64ad\u653e\u5668\u3002') 'CI-107,CI-108,CI-109,CI-110' (U '\u72ec\u7acb\u68c0\u67e5\u641c\u7d22\u3001\u8be6\u60c5\u3001\u9009\u96c6\u548c\u516c\u5f00\u64ad\u653e\u5730\u5740\u89c4\u5219')
Add-RequirementRow 'N33' (U '\u7f51\u7edc\u64ad\u653e') (U 'bilibili\u7ad9\u70b9\u8be6\u60c5\u4e0e\u9009\u96c6') (U 'bilibili\u641c\u7d22\u4f7f\u7528\u72ec\u7acb\u7ad9\u70b9\u89c4\u5219\uff1b\u8be6\u60c5\u9875\u63d0\u53d6\u5f71\u7247\u6807\u9898\u548c\u4ecb\u7ecd\uff1b\u9009\u96c6\u5217\u8868\u53ef\u9010\u96c6\u9009\u62e9\uff1b\u53ea\u89e3\u6790\u7ad9\u70b9\u516c\u5f00\u63d0\u4f9b\u7684\u64ad\u653e\u5730\u5740\u5e76\u4ea4\u7ed9\u5185\u7f6e\u64ad\u653e\u5668\u3002') 'CI-107,CI-108,CI-109,CI-110' (U '\u72ec\u7acb\u68c0\u67e5\u641c\u7d22\u3001\u8be6\u60c5\u3001\u9009\u96c6\u548c\u516c\u5f00\u64ad\u653e\u5730\u5740\u89c4\u5219')
Add-RequirementRow 'N36' (U '\u7f51\u7edc\u64ad\u653e') (U '\u7ad9\u70b9\u8be6\u60c5\u4e0e\u9009\u96c6\u64cd\u4f5c') (U '\u70b9\u51fb\u641c\u7d22\u7ed3\u679c\u8fdb\u5165\u5e94\u7528\u5185\u8be6\u60c5\u9875\uff1b\u8be6\u60c5\u9875\u6309\u7ad9\u70b9\u89c4\u5219\u5206\u7ec4\u663e\u793a\u5267\u96c6\uff1b\u8fd4\u56de\u6309\u94ae\u8fd4\u56de\u641c\u7d22\u7ed3\u679c\uff1b\u70b9\u9009\u5267\u96c6\u540e\u8fdb\u5165\u7f51\u64ad\u5185\u7f6e\u64ad\u653e\u5668\u3002') 'CI-111' (U '\u6a21\u62df\u5668\u68c0\u67e5\u8be6\u60c5\u9875\u3001\u5267\u96c6\u9009\u62e9\u3001\u64ad\u653e\u3001\u8fd4\u56de\u548c\u5386\u53f2\u5165\u5e93')
Add-RequirementRow 'N37' (U '\u7f51\u7edc\u64ad\u653e') (U '\u516c\u5f00\u5a92\u4f53\u5730\u5740\u4e0e\u6388\u6743\u8fb9\u754c') (U '\u89e3\u6790\u7ed3\u679c\u4e2d\u4ec5\u4fdd\u7559 HTTPS \u516c\u5f00\u5a92\u4f53\u5730\u5740\uff1b\u652f\u6301\u516c\u5f00\u63d0\u4f9b\u7684 MP4\u3001HLS \u548c DASH \u5a92\u4f53\uff1b\u767b\u5f55\u95e8\u69db\u3001\u4ed8\u8d39\u6388\u6743\u548c DRM \u5185\u5bb9\u7531\u5b98\u65b9\u64ad\u653e\u6d41\u7a0b\u5904\u7406\uff1b\u7ad9\u70b9\u811a\u672c\u4e0d\u80fd\u7ed5\u8fc7\u6388\u6743\u68c0\u67e5\u3002') 'CI-112' (U '\u7528\u53d7\u63a7\u5e26\u6743\u9650\u6807\u8bb0\u548c\u516c\u5f00\u5a92\u4f53\u6807\u8bb0\u7684 HTML/JSON \u7ed3\u6784\u56de\u5f52')

$paritySites = @(
    [pscustomobject]@{ Id='youku'; Name=(U '\u4f18\u9177') },
    [pscustomobject]@{ Id='iqiyi'; Name=(U '\u7231\u5947\u827a') },
    [pscustomobject]@{ Id='tencent'; Name=(U '\u817e\u8baf\u89c6\u9891') },
    [pscustomobject]@{ Id='mango'; Name=(U '\u8292\u679cTV') },
    [pscustomobject]@{ Id='bilibili'; Name='bilibili' }
)
$parityQueries = @((U '\u5c11\u5e74\u5305\u9752\u5929'),(U '\u6211\u662f\u6b4c\u624b'),(U '\u4e2d\u56fd\u597d\u58f0\u97f3'))
$parityChecks = @(
    (U '\u5b98\u65b9\u641c\u7d22\u63a5\u53e3\u5bf9\u8be5\u5173\u952e\u8bcd\u8fd4\u56de\u975e\u7a7a\u7ed3\u679c\uff0c\u4e14\u81f3\u5c11\u6709\u4e00\u4e2a\u76f8\u5173\u6807\u9898'),
    (U '\u5c55\u793a\u7ed3\u679c\u5747\u5f52\u5c5e\u6240\u9009\u7ad9\u70b9\uff0c\u5e76\u6307\u5411\u6709\u6548\u7684 HTTPS \u8be6\u60c5\u94fe\u63a5'),
    (U '\u81f3\u5c11\u4e00\u4e2a\u76f8\u5173\u7ed3\u679c\u53ef\u6253\u5f00\u8be6\u60c5\uff0c\u5e76\u8fd4\u56de\u6709\u6548\u7684 HTTPS \u5267\u96c6\u94fe\u63a5')
)
$parityPoints = @()
foreach ($paritySite in $paritySites) { foreach ($parityQuery in $parityQueries) { foreach ($parityCheck in $parityChecks) { $parityPoints += ($paritySite.Name + (U '\u300a') + $parityQuery + (U '\u300b') + (U '\uff1a') + $parityCheck) } } }
Add-RequirementRow 'N38' (U '\u7f51\u7edc\u64ad\u653e') (U '\u4e94\u7ad9\u4e09\u4e2a\u5173\u952e\u8bcd\u5b98\u65b9\u641c\u7d22\u9a8c\u6536') ($parityPoints -join (U '\uff1b')) 'CI-113' (U '\u7528\u4e09\u7ec4\u6307\u5b9a\u5173\u952e\u8bcd\u5206\u522b\u8bf7\u6c42\u4f18\u9177\u3001\u7231\u5947\u827a\u3001\u817e\u8baf\u3001\u8292\u679c\u3001bilibili \u516c\u5f00\u641c\u7d22\u63a5\u53e3\uff1b\u68c0\u67e5\u7ed3\u679c\u6709\u5173\u8054\u6807\u9898\u3001\u7ad9\u70b9\u8be6\u60c5\u548c\u5267\u96c6\u94fe\u63a5\uff0c\u5171 45 \u9879\u65ad\u8a00\u3002')

$testCases = @()
$caseIndex = 0
foreach ($requirement in $requirements) {
    $originalIds = @($requirement.'关联测试ID'.Split(',') | ForEach-Object { $_.Trim() })
    $caseIndex++
    $casePrefix = 'TC-{0:D3}' -f $caseIndex
    $subpoints = @($requirement.'最新需求简述' -split '；' | ForEach-Object { $_.Trim().TrimEnd('。') } | Where-Object { $_ })
    for ($subIndex = 0; $subIndex -lt $subpoints.Count; $subIndex++) {
        $caseId = if ($subpoints.Count -gt 1) { '{0}.{1}' -f $casePrefix, ($subIndex + 1) } else { $casePrefix }
        $caseResult = if ($requirement.ID -in @('M30','M33','M34','V12','V30','N28','M35','M36','M37','G24','G25') -or $requirement.ID -in @('N22','N23','N24','N25','N26','N27')) { U '\u901a\u8fc7' } else { U '\u5f85\u9a8c\u6536' }
        $caseFailure = ''
        $testCases += [pscustomobject]@{
            '测试ID' = $caseId
            '需求ID' = $requirement.ID
            '模块' = $requirement.模块
            '功能需求点' = $requirement.功能点
            '需求验收点' = $subpoints[$subIndex]
            '点检备注' = $requirement.源码点检
            '测试用例' = $subpoints[$subIndex]
            'CI测试组' = ($originalIds -join ',')
            '验收标准' = $subpoints[$subIndex]
            '验收结果' = $caseResult
            '失败原因' = $caseFailure
        }
    }
}

function Escape-Xml([string]$value) { [System.Security.SecurityElement]::Escape($value) }
function Column-Name([int]$number) {
    $name = ''
    while ($number -gt 0) { $number--; $name = [char](65 + ($number % 26)) + $name; $number = [math]::Floor($number / 26) }
    return $name
}
function Build-Sheet($rows, [string[]]$columns) {
    $xml = [System.Text.StringBuilder]::new()
    [void]$xml.Append('<?xml version="1.0" encoding="UTF-8" standalone="yes"?><worksheet xmlns="http://schemas.openxmlformats.org/spreadsheetml/2006/main"><sheetViews><sheetView workbookViewId="0"><pane ySplit="1" topLeftCell="A2" activePane="bottomLeft" state="frozen"/></sheetView></sheetViews><sheetFormatPr defaultRowHeight="30"/><cols>')
    $widths = @(14,18,22,38,28,16,38,18,38,16,28)
    for ($i = 0; $i -lt $columns.Count; $i++) { [void]$xml.Append('<col min="').Append($i + 1).Append('" max="').Append($i + 1).Append('" width="').Append($widths[$i]).Append('" customWidth="1"/>') }
    [void]$xml.Append('</cols><sheetData>')
    $matrix = @(); $matrix += ,$columns
    foreach ($row in $rows) { $cells = @(); foreach ($column in $columns) { $cells += [string]$row.$column }; $matrix += ,$cells }
    for ($r = 0; $r -lt $matrix.Count; $r++) {
        $rowNumber = $r + 1
        [void]$xml.Append('<row r="').Append($rowNumber).Append('"')
        if ($r -eq 0) { [void]$xml.Append(' ht="28" customHeight="1"') }
        [void]$xml.Append('>')
        for ($c = 0; $c -lt $columns.Count; $c++) {
            $ref = (Column-Name ($c + 1)) + $rowNumber
            $style = if ($r -eq 0) { ' s="1"' } else { ' s="2"' }
            $text = Escape-Xml ([string]$matrix[$r][$c])
            [void]$xml.Append('<c r="').Append($ref).Append('" t="inlineStr"').Append($style).Append('><is><t xml:space="preserve">').Append($text).Append('</t></is></c>')
        }
        [void]$xml.Append('</row>')
    }
    $lastColumn = Column-Name $columns.Count
    [void]$xml.Append('</sheetData><autoFilter ref="A1:').Append($lastColumn).Append($matrix.Count).Append('"/></worksheet>')
    return $xml.ToString()
}
function Add-ZipText($archive, [string]$path, [string]$content) {
    $entry = $archive.CreateEntry($path, [System.IO.Compression.CompressionLevel]::Optimal)
    $stream = $entry.Open()
    $writer = [System.IO.StreamWriter]::new($stream, [System.Text.UTF8Encoding]::new($false))
    $writer.Write($content); $writer.Dispose()
}

$testColumns = @('需求ID','模块','功能需求点','需求验收点','点检备注','测试ID','测试用例','CI测试组','验收标准','验收结果','失败原因')
$outPath = Join-Path $PSScriptRoot '..\docs\需求清单与CI测试集.xlsx'
$outPath = [IO.Path]::GetFullPath($outPath)
if (Test-Path -LiteralPath $outPath) { Remove-Item -LiteralPath $outPath }
$file = [IO.File]::Open($outPath, [IO.FileMode]::CreateNew)
$archive = [System.IO.Compression.ZipArchive]::new($file, [System.IO.Compression.ZipArchiveMode]::Create, $false)
$moduleNames = @($requirements | Select-Object -ExpandProperty 模块 -Unique)
$sheetDescriptors = @()
foreach ($module in $moduleNames) {
    $sheetDescriptors += [pscustomobject]@{ Name = $module; Module = $module }
}
$typesBuilder = [System.Text.StringBuilder]::new('<?xml version="1.0" encoding="UTF-8" standalone="yes"?><Types xmlns="http://schemas.openxmlformats.org/package/2006/content-types"><Default Extension="rels" ContentType="application/vnd.openxmlformats-package.relationships+xml"/><Default Extension="xml" ContentType="application/xml"/><Override PartName="/xl/workbook.xml" ContentType="application/vnd.openxmlformats-officedocument.spreadsheetml.sheet.main+xml"/><Override PartName="/xl/styles.xml" ContentType="application/vnd.openxmlformats-officedocument.spreadsheetml.styles+xml"/>')
$sheetBuilder = [System.Text.StringBuilder]::new()
$workbookRelsBuilder = [System.Text.StringBuilder]::new('<?xml version="1.0" encoding="UTF-8" standalone="yes"?><Relationships xmlns="http://schemas.openxmlformats.org/package/2006/relationships"><Relationship Id="rId1" Type="http://schemas.openxmlformats.org/officeDocument/2006/relationships/officeDocument" Target="xl/workbook.xml"/>')
$worksheetId = 1
foreach ($descriptor in $sheetDescriptors) {
    $relationshipId = $worksheetId + 1
    [void]$typesBuilder.Append('<Override PartName="/xl/worksheets/sheet').Append($worksheetId).Append('.xml" ContentType="application/vnd.openxmlformats-officedocument.spreadsheetml.worksheet+xml"/>')
    [void]$sheetBuilder.Append('<sheet name="').Append((Escape-Xml $descriptor.Name)).Append('" sheetId="').Append($worksheetId).Append('" r:id="rId').Append($relationshipId).Append('"/>')
    [void]$workbookRelsBuilder.Append('<Relationship Id="rId').Append($relationshipId).Append('" Type="http://schemas.openxmlformats.org/officeDocument/2006/relationships/worksheet" Target="worksheets/sheet').Append($worksheetId).Append('.xml"/>')
    $worksheetId++
}
$styleRelationshipId = $worksheetId + 1
[void]$workbookRelsBuilder.Append('<Relationship Id="rId').Append($styleRelationshipId).Append('" Type="http://schemas.openxmlformats.org/officeDocument/2006/relationships/styles" Target="styles.xml"/></Relationships>')
[void]$typesBuilder.Append('</Types>')
$types = $typesBuilder.ToString()
$rootRels = '<?xml version="1.0" encoding="UTF-8" standalone="yes"?><Relationships xmlns="http://schemas.openxmlformats.org/package/2006/relationships"><Relationship Id="rId1" Type="http://schemas.openxmlformats.org/officeDocument/2006/relationships/officeDocument" Target="xl/workbook.xml"/></Relationships>'
$workbook = '<?xml version="1.0" encoding="UTF-8" standalone="yes"?><workbook xmlns="http://schemas.openxmlformats.org/spreadsheetml/2006/main" xmlns:r="http://schemas.openxmlformats.org/officeDocument/2006/relationships"><sheets>' + $sheetBuilder.ToString() + '</sheets></workbook>'
$workbookRels = $workbookRelsBuilder.ToString()
$styles = '<?xml version="1.0" encoding="UTF-8" standalone="yes"?><styleSheet xmlns="http://schemas.openxmlformats.org/spreadsheetml/2006/main"><fonts count="2"><font><sz val="11"/><name val="等线"/></font><font><b/><color rgb="FFFFFFFF"/><sz val="11"/><name val="等线"/></font></fonts><fills count="3"><fill><patternFill patternType="none"/></fill><fill><patternFill patternType="gray125"/></fill><fill><patternFill patternType="solid"><fgColor rgb="FF176B68"/><bgColor indexed="64"/></patternFill></fill></fills><borders count="1"><border><left/><right/><top/><bottom/><diagonal/></border></borders><cellStyleXfs count="1"><xf numFmtId="0" fontId="0" fillId="0" borderId="0"/></cellStyleXfs><cellXfs count="3"><xf numFmtId="0" fontId="0" fillId="0" borderId="0" xfId="0"/><xf numFmtId="0" fontId="1" fillId="2" borderId="0" xfId="0" applyFont="1" applyFill="1"/><xf numFmtId="0" fontId="0" fillId="0" borderId="0" xfId="0" applyAlignment="1"><alignment vertical="top" wrapText="1"/></xf></cellXfs><cellStyles count="1"><cellStyle name="Normal" xfId="0" builtinId="0"/></cellStyles></styleSheet>'
Add-ZipText $archive '[Content_Types].xml' $types
Add-ZipText $archive '_rels/.rels' $rootRels
Add-ZipText $archive 'xl/workbook.xml' $workbook
Add-ZipText $archive 'xl/_rels/workbook.xml.rels' $workbookRels
Add-ZipText $archive 'xl/styles.xml' $styles
for ($i = 0; $i -lt $sheetDescriptors.Count; $i++) {
    $descriptor = $sheetDescriptors[$i]
    $rows = @($testCases | Where-Object { $_.模块 -eq $descriptor.Module } | Sort-Object '需求ID','测试ID')
    Add-ZipText $archive ('xl/worksheets/sheet' + ($i + 1) + '.xml') (Build-Sheet $rows $testColumns)
}
$archive.Dispose(); $file.Dispose()
Write-Host "Created $outPath ($($requirements.Count) requirements, $($testCases.Count) one-row atomic test points, $($sheetDescriptors.Count) module sheets)"
