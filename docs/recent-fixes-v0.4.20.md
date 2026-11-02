# v0.4.20 本轮修复与验收报告

日期：2026-11-02  
版本：[OmniPlayer v0.4.20](https://github.com/liao-zc/OmniPlayer/releases/tag/v0.4.20)

## 修改与验收

| 项目 | 修改 | 验证结果 |
|---|---|---|
| 下载后重复点击状态不变 | 下载/缓存动作图标根据任务状态反映进行中、完成或取消 | instrumentation 与模拟器任务交互回归通过 |
| 取消下载后不能播放 | 取消网络任务时保留已经取得的数据与可播放任务状态 | 受控任务回归通过；未下载的数据仍需连接资源节点 |
| 缺少暂停/继续 | 任务列表提供互斥的暂停/继续操作并连接后台任务状态 | instrumentation 与模拟器 UI 回归通过 |
| dobt 只能搜到五页/第二页打不开 | 修正后续页链接识别、请求状态与页面推进 | 五页受控网页 fixture 翻页通过；真实 dobt 第二页由代理请求超时，故实站翻页未通过验收 |
| 缓存完复播仍重新加载 | 完整缓存优先从本地文件播放，避免重新建立 BT 节点会话 | 模拟器重启后复播断言小于 8 秒；受控缓存路径通过 |

## CI、APK 与发布

GitHub Actions 全量 run [41407938028](https://github.com/liao-zc/OmniPlayer/actions/runs/41407938028) 成功：Android 构建、instrumentation、模拟器回归和 ABI 检查通过。报告/截图 artifact 可从该 Actions run 的 Artifacts 下载。

Release [v0.4.20](https://github.com/liao-zc/OmniPlayer/releases/tag/v0.4.20) 已上传 arm64-v8a、armeabi-v7a、x86、x86_64 四个 APK。arm64-v8a 包大小 114,803,910 bytes，SHA-256：

```text
f01dd777e5cc13f238217d946a9f1f14a7a8f75a66506b37d74a999b3a2c44d7
```

额外实测 run [41410648926](https://github.com/liao-zc/OmniPlayer/actions/runs/41410648926) 的 Android 35 模拟器实搜通过：dobt“中文字幕”15/15、BD“蜘蛛侠”66/66、Pomo 44/44、高清族 20/20；每项均无错误名称、缺失大小或缺失 magnet。独立 Chromium 对照未完成：clg.im 连接被拒；dobt 首页虽返回 HTTP 200，但代理 iframe 未导航到结果页；Android App 搜索正常。实站 dobt 后续页另受代理请求超时影响，故仅受控五页分页回归通过，不能声称实站第二页已验证。

## 验收边界

- 受控缓存的快速复播通过；公网磁力是否可用仍取决于做种 Peer、Tracker、网络环境及文件本身。
- 本轮没有声称修复所有磁力的节点发现，也没有对用户指定的公网磁力宣称播放成功。
- 详细历史需求状态与 CI 入口见[全量需求点检清单](requirements-checklist.md)及项目[README](../README.md)。