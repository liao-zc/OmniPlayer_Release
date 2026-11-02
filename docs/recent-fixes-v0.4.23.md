# v0.4.23 数据保留修复与验收报告

## 问题定位

应用内更新器原本只删除已安装版本对应的 APK 与 `.part` 安装包，不会主动清理磁力缓存、下载或收藏。实际风险来自默认 BT 文件目录位于 `Android/data/<applicationId>/files`：Android 在卸载应用时会删除该目录；应用设置、收藏、任务清单则在应用私有 SharedPreferences 中，也会随卸载删除。覆盖安装只有在 applicationId 和签名证书都相同时才会保留现有沙箱数据。

## 本轮实现

| 需求 | 实现 | 验收状态 |
|---|---|---|
| 下载和缓存卸载后保留 | 默认 BT 文件目录迁至 `Android/media/com.freemangnetplayer/OmniPlayer/{Downloads,Cache}`；此目录不属于会随卸载删除的 `Android/data`。首次启动时将旧默认目录原子迁移，若移动失败则保留原路径与数据 | 新增跨目录迁移 instrumentation；待 Android CI 真机/模拟器执行 |
| 旧任务继续找到文件 | 从已存储任务路径识别旧下载/缓存根目录并映射至迁移后的目录；任务文件与目的地均更新 | 已加入 instrumentation/CI 源码检查；待 CI |
| 收藏、历史、搜索源及专属设置重装后恢复 | 应用进入后台时快照全部 SharedPreferences 至 Android media 恢复目录；安装更新前再做一次快照；重新安装时在 Application 初始化阶段、各功能读取设置前恢复缺失的偏好文件，不覆盖已存在的当前数据 | 新增快照复制与恢复 instrumentation；待 CI |
| 已导入的字体和 M3U 文件保留 | 恢复副本同时包含 `custom-font.ttf` 和 `iptv-sources/`；Android Auto Backup 规则也明确包含 SharedPreferences、字体和 M3U 文件 | 静态检查已加入 CI；待 CI |
| 清理旧安装包不误删媒体 | 仅对丢失的 APK/分段下载文件清理更新器状态；更新器不清理媒体根目录或用户收藏/任务记录 | 新增更新协调 instrumentation；待 CI |
| 覆盖安装兼容 | 保持 applicationId `com.freemangnetplayer`；CI 的 debug/release build 继续使用相同稳定签名密钥 | 静态检查已加；需 Actions 构建确认签名密钥配置 |

## 测试集

新增 `scripts/verify_user_data_retention.py`，检查稳定包名与签名配置、Android 备份规则、卸载后持久目录、旧路径迁移和任务路径映射、偏好恢复时机、更新 APK 清理边界及 instrumentation 覆盖。该脚本及其 Python 编译步骤已加入 `library.yml`。新增 `UserDataRetentionTest` 覆盖持久目录位置、下载/缓存文件迁移、偏好恢复和不覆盖当前数据；新增更新器回归确认清理安装包引用不会删除缓存/下载/收藏记录。

## 重要边界

必须先安装本版本并让它完成首次迁移/备份，之后再卸载重装，旧版中已经随卸载删除的数据无法由新版本找回。Android 的云备份是否恢复设置仍受系统备份开关和设备账户策略影响；应用自己的恢复副本存于 `Android/media`，不依赖云账号。若设备没有可写的 Android media 目录，代码保留旧文件路径，不会为迁移失败删除源数据。覆盖升级需使用相同签名证书；本地用不同 debug 密钥构建的 APK 不能作为签名兼容的覆盖升级包。

## 本地验证与发布

静态脚本、instrumentation、Android 构建、模拟器卸载/重装闭环、架构复检及 GitHub Release 状态将在本地可用检查完成后填写。发布目标版本为 v0.4.23；尚未取得 GitHub Actions 结果时，不把已加入测试的项目标为通过。

CI 闭环：自动化流程在同一模拟器上先写入下载/缓存文件、收藏记录和导入的 M3U，再卸载 OmniPlayer 并重装相同签名的 APK，最后核对数据与内容仍可读取。此项会由 scripts/verify_uninstall_reinstall.sh 执行，具体通过/失败状态由 Actions 报告生成。
