# v0.4.23 数据保留修复与验收报告

## 问题与修复

BT 默认缓存、下载目录此前位于 Android 会随卸载删除的应用专属目录；收藏、历史、搜索源与设置存于应用私有偏好文件，也会随卸载删除。本版本把默认媒体目录迁至 `Android/media/com.freemangnetplayer/OmniPlayer/{Downloads,Cache}`，首次启动时迁移旧目录，并在应用后台及更新前将偏好和导入文件备份至同一持久区域，重装时只恢复缺失的数据。更新器只清理失效安装包状态，不删除用户媒体数据。

| 点检项 | 实现与验收方式 | 当前结果 |
|---|---|---|
| 覆盖升级保留旧下载/缓存 | 从前一提交构建同签名旧版，在旧目录写入标记文件后覆盖升级并验证迁移路径和文件字节 | CI 模拟器待执行 |
| 卸载重装保留媒体 | 新版写入 Android/media 后真实卸载，再安装同签名新版并检查缓存/下载文件 | CI 模拟器待执行 |
| 收藏、历史、搜索及专属配置恢复 | 旧版偏好经升级迁移；新版在卸载前显式快照，重装后验证偏好值 | CI 模拟器待执行 |
| M3U 和自定义字体 | 备份逻辑及 Android Auto Backup 规则纳入；静态检查与 instrumentation | CI 待执行 |
| 更新器清理边界 | 仅清理缺失或过期 APK 状态，不触碰媒体目录和用户偏好 | 静态检查/instrumentation 待 CI |
| CI 点检集 | 静态脚本检查、旧版覆盖升级、卸载重装分别生成日志和状态 | 已加入，尚无本轮 Actions 结果 |
| GitHub 同步与 Release | 目标 v0.4.23 | 尚未推送/发布 |

## CI 测试流程

`library.yml` 使用完整 Git 历史构建前一提交 APK；同一签名 probe 在旧版写入旧路径下载/缓存、偏好和 M3U，当前版本覆盖升级后执行迁移验收，再卸载并重新安装当前版本执行持久化验收。日志分别为 `uninstall-retention-upgrade.log` 与 `uninstall-retention-reinstall.log`，结果写入 `uninstall-retention-status.tsv` 和总 CI 报告。测试代码见 `app/src/androidTest/java/com/omniplayer/UserDataInstallProbeTest.kt`。

## 使用边界与当前状态

必须先安装包含迁移/备份代码的版本并至少启动一次，旧版已经随卸载删除的数据无法恢复。覆盖升级必须保持 applicationId 和签名证书一致。外部存储不可用时，迁移逻辑保留旧路径和源数据。Android 云备份仍可能受系统备份开关影响；应用自己的副本存放在 Android/media。

本机当前没有可用 Java/Gradle/Android SDK，也没有有效 GitHub CLI 凭据。因此本地 Android 构建、模拟器闭环、远端 Actions、推送和 Release 均尚未验证完成；不将待执行项标记为通过。
## 完成内容的取消行为

播放器页缓存/下载图标在检测到全部所选文件均已完整落盘后，点击会询问是否删除本机文件和任务记录；确认后复用任务删除路径，收藏记录保留。未完成下载仍执行停止并保留已取得的数据。完成判断同时核对文件存在性与长度，不只依赖 UI 状态或元数据。`CompletedStoredDataTest` 覆盖文件齐全、长度不足及文件缺失三种情况；`verify_task_replay_controls.py` 增加对应静态回归。由于本机缺少 Java/Android SDK，本次仪器测试和 Android 构建待 CI 执行。