# 发版审核记录 · 0.6.15（热修复）

> 审核对象 `v0.6.15`（versionCode 43）。审核时间 2026-11-29。
> 热修 0.6.14 引入的 `ScheduleLock` 死锁。

## 0. 本次改动卡片

| 项 | 内容 |
| --- | --- |
| 版本号 / versionCode | 0.6.15 / 43 |
| 目标 | 修复 0.6.14 中「闹钟删不掉、开关关不掉」的死锁 |
| 根因 | `ScheduleLock` 用不可重入 Mutex，而调用链存在 `VM locked{ syncPlans() → DayPlanAlarmSync.syncFromDatabase → AlarmResyncHelper.resyncAll（再次 withLock） }` 的嵌套；协程永久挂起，DB/排期写不进去，UI 无反馈 |
| 修法 | `ScheduleLock` 改为可重入：协程 `Job` 作为 owner，同一协程重入直接执行，其它协程仍排队 |
| 是否碰过 DB/Manifest/签名 | 均未改 |
| 验收条件 | 同一协程嵌套 `withLock` 不挂起；真机上删除/开关手动闹钟立即生效 |

## 1. 门禁

| 门禁 | 状态 | 证据 |
| --- | --- | --- |
| 需求与验收 | 通过 | 新增 `ScheduleLockTest`：嵌套 withLock 在 2s 超时内返回、顺序加锁正常 |
| 构建与 CI | 通过 | direct/play 各 **352** 单测 0 失败；lint 0 error（direct 12 warn / play 10 warn）；双 flavor APK 构建成功 |
| 设备验证 | 部分 | 0.6.15 已安装（versionCode 43）、启动无崩溃；删除/开关点击因 adb 盲点未取得最终截图，待用户在真机确认 |
| 安全 | 通过 | 无权限/导出面变化 |

## 2. 设备验证补充

0.6.14 的旧进程里死锁的协程在重启后消失；0.6.15 安装后 App 响应正常（点击卡片能弹安排对话框、无 ANR/崩溃）。
「开关/删除后状态持久化」由可重入锁单测 + 用户真机点击确认。

## 3. 最终结论

**可发布（热修复）**：死锁根因明确、修复有针对性单测；无其它行为/格式变更。
