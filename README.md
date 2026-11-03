# OmniPlayer

OmniPlayer 是 Android 磁力资源播放器与 IPTV 直播播放器。应用由 `app` 组合 `core`、`magnet` 和 `live` 模块。

## 功能模块

- **磁力播放**：站点搜索与分页、磁力解析、播放/缓存/下载、收藏和独立历史记录；全屏时支持左滑快退、右滑快进及单击暂停/恢复。
- **电视直播**：多 M3U/M3U8 源、分组频道、直播播放、收藏与观看历史。
- **通用功能**：显示与字体、背景、路径、更新和用户数据保留。

## 架构

- `app`：应用入口、导航和全局设置。
- `core`：跨功能共用的数据、偏好、存储和工具。
- `magnet`：磁力搜索、BT 任务、播放器和内容管理。
- `live`：播放列表解析、频道、直播播放器和内容管理。

详细架构见 [docs/architecture.md](docs/architecture.md)。

## 历史需求与 CI 点检表

已将历史聊天中的最新有效需求拆成单点，并逐点关联 CI 检查，排除了用户指定的 10 条磁力样本验收。

- [Excel：需求清单与 CI 测试集](docs/需求清单与CI测试集.xlsx)（67 个功能点、266 条测试用例：246 条独立验收子点 + 20 条集成回归）
- [代码函数与验收用例映射](docs/code-test-traceability.md)
- [功能点检状态与本轮报告](docs/report.md)
- [CI 回归入口](scripts/run_full_ci.ps1)

工作簿校验器会检查工作表结构、ID 唯一、每个需求的测试映射、CI 脚本是否存在并被 runner 调用，以及 Android 测试类是否存在。编辑需求或 CI 后，重新生成工作簿：

```powershell
powershell.exe -NoProfile -ExecutionPolicy Bypass -File scripts/build_requirements_workbook.ps1
```

## 本地构建和远程发布

在安装 JDK、Android SDK、Gradle 和 GitHub CLI 并配置仓库凭据的环境中运行：

```powershell
.\scripts\run_full_ci.ps1 -PublishRelease
```

工作流先执行静态检查、Android instrumentation 和模拟器回归；仅当检查全通过时才构建并发布当前版本 APK。Android 安装仍需用户确认。

## 媒体可用性说明

磁力元数据可读不代表已有可用 Peer 或视频分片。公网资源的起播和速率受做种、Tracker、网络和设备影响；CI 使用可控素材验证软件链路，不把公网资源的可用性当成固定保证。