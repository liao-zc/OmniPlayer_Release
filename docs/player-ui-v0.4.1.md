# OmniPlayer v0.4.1 播放器交互点检

日期：2026-11-01

本轮处理全屏退出、播放器控制条、PiP 图标、搜索弹窗、App 内返回和屏幕旋转适配。

| # | 要求 | 实现 | 验证结果 |
|---:|---|---|---|
| 1 | 退出全屏后恢复当前时间、总时长和可拖动进度条 | 全屏切换后等待布局稳定再刷新控制层；Activity 收到方向变化时也刷新时间轴 | 通过：全量 CI build、instrumentation、API 35 模拟器回归及播放器控制静态检查通过。全屏恢复/拖动由源码检查验证；本轮受控播放素材验证另见 CI 报告。 |
| 2 | 控制条图标尺寸统一 | 两份磁力控制布局的图标按钮统一 44dp 高、12dp 内边距、fitCenter | 通过：CI 检查两份控制布局的按钮高度、内边距和缩放方式一致。 |
| 3 | 下方仅有一条进度条 | 移除控制条上独立缓存区间视图，只保留 Media3 可拖动时间轴及其缓冲显示 | 通过：CI 确认两份控制布局各只有一条 DefaultTimeBar，且不再叠加独立缓存覆盖条。 |
| 4 | 移除失效的 PiP 图标 | 磁力和 IPTV 控制条均删除 PiP 按钮 | 通过：CI 确认磁力与直播控制布局均没有 PiP 图标；系统级 PiP 能力未由图标触发。 |
| 5 | 广告弹窗不阻断搜索抓取 | WebView 自动处理 JS alert/confirm；搜索扫描脚本关闭明确标为广告的固定遮罩和关闭按钮 | 部分通过：CI 确认广告遮罩关闭逻辑及 JS 对话框自动处理；第三方搜索站广告会变化，本轮没有可重复的真实广告弹窗 fixture，未声称覆盖所有广告形式。 |
| 6 | 文件/频道选择使用 App 内返回 | 磁力全屏、文件选择和直播频道选择均提供 App 内返回图标 | 通过：播放器、文件选择和频道选择均提供 App 内返回入口，CI 静态校验通过；API 35 模拟器返回栈回归通过。 |
| 7 | 主页底部保留首页与全局设置；磁力设置仅保留本地功能 | 主页增加首页、设置导航；磁力设置入口仍进入 magnet 分类，不添加更新和首页入口 | 通过：主页首页/全局设置与磁力局部设置分类通过源码检查；API 35 模拟器设置页与字体偏好流程回归通过。 |
| 8 | 横竖屏均完整显示 | 直播视频、控制区、频道列表依据当前方向调整位置和高度；磁力内嵌预览横屏缩短；全屏旋转后刷新进度 | 实现并通过静态回归：磁力、直播按方向调整布局，播放器配置变化后刷新控制层。本轮未执行真机重力感应旋转。 |

## API 35 模拟器截图

磁力受控多文件素材实际播放与控制条画面：

![播放器、单条播放进度和缓存任务](screenshots/v0.4.1/player-controls-and-cache.png)

播放画质菜单：

![播放器画质选择菜单](screenshots/v0.4.1/player-quality-menu.png)

全局设置页：

![全局显示与字体设置](screenshots/v0.4.1/global-settings.png)

## CI、截图与 APK

- 全量 Android 审核：通过，[GitHub Actions run 41253597632](https://github.com/liao-zc/OmniPlayer/actions/runs/41253597632)。API 35 Android instrumentation、搜索分页/BT 受控 fixture、播放器静态检查与模拟器偏好设置回归均通过。
- 该 run 的 `OmniPlayer-CI-report-and-debug-APK` artifact 附有完整模拟器截图、55 项逐项 JSON 检查和调试 APK；本报告保留了代表性播放、画质和设置截图，其他截图/日志可从上方 Actions 链接的 Artifacts 下载。
- v0.4.1 已发布四种 ABI APK：[Release 页面](https://github.com/liao-zc/OmniPlayer/releases/tag/v0.4.1)。本地 ARM64 包：`dist/OmniPlayer-0.4.1-arm64-v8a.apk`；SHA-256：`8bbde2d05a5a39c1df2f8df265bfdf043a113934190d56ccc3c0f07cef96b71c`。
- 受控 CI 验证不是对每个公网搜索站广告、每种设备旋转传感器或真实磁力种子可用性的保证；这些外部场景应按表中限制理解。

