# v0.4.22 候选版本修复与验收报告

## 本轮改动

| 需求 | 实现 | 当前验收状态 |
|---|---|---|
| 电视直播非全屏控制栏嵌入播放器 | 控制栏叠加在播放器画面底边，频道列表从画面下方开始布局 | 源码检查已纳入 CI；需 GitHub Android 构建和设备截图确认 |
| 删除美剧迷内置搜索引擎 | 删除默认项；旧配置读取时清除 `mjf2020.com`，若旧默认被移除则迁移到有效默认引擎；更新搜索引擎迁移测试与截图期望 | instrumentation 已纳入 CI；尚未运行 |
| 背景色文字与色圆一致 | 主题背景和色圆统一用 ARGB Int 创建 Compose Color，新增各预设颜色逐项断言 | instrumentation 已纳入 CI；尚未运行 |
| 自定义字体导入可返回 | 打开系统文件选择器前先显示说明对话框，支持显式“取消并返回”和系统返回；M3U 选择继续沿用已有确认/取消流程 | 源码静态检查已纳入 CI；需 UI/设备验证取消路径 |
| 架构复检 | CI 继续执行 library module 边界、依赖方向和职责目录检查 | 本地尚无 Python/Java，且 GitHub CI 尚未运行；不能判定通过 |

## 本地验证

- `git diff --check`：待本轮收尾后执行。
- Android 构建与 instrumentation：未运行；当前环境未发现 Java/JDK。
- Python 静态及架构脚本：未运行；当前 `python.exe` 是 Windows Store 执行别名，没有可用解释器。
- GitHub 远端：当前 HTTPS 请求遭到 TLS 连接重置；GitHub CLI 凭据检查显示 token 无效，因此没有推送、CI 或 Release 结果。

本报告不把“已加入测试集”表述为“测试通过”。GitHub 连接和凭据恢复后，需运行 `scripts/run_full_ci.ps1 -PublishRelease`，根据实际 Actions 结果补充逐项结论、run 链接、截图和 APK/Release 链接。若架构检查或 Android 测试失败，修复后再运行完整流程。