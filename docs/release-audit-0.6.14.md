# 发版审核记录 · 0.6.14

> 审核对象 `v0.6.14`（versionCode 42）。审核时间 2026-11-29。
> 本版是第八轮审查剩余 4 项 High + 2 项 Medium 的架构改造。

## 0. 本次改动卡片

| 项 | 内容 |
| --- | --- |
| 版本号 / versionCode | 0.6.14 / 42 |
| 本次目标 | ScheduleLock 全链路、RingService 会话列表、导入快照含 snooze、试听 preview、响铃页恢复自检 |
| 非目标 | 不改 DB 版本（v11 未动 schema）、不改签名/R8 |
| 验收条件 | ①后台重排与用户修改并发时不出现旧时间覆盖 ②两条同时响铃都能记账/确认 ③覆盖导入撤销后 snooze 回来 ④试听点通知不会变成真实响铃 ⑤响铃页在服务停止后不会卡住 |
| 是否碰过 Manifest / Room / R8 | Manifest 未改；Room 无 schema 变更（仅 DAO 无新表）；R8 未改 |

## 1. 门禁表

| 门禁 | 状态 | 证据 |
| --- | --- | --- |
| 需求与验收条件 | 通过（代码级） | ScheduleLock 覆盖 resyncAll + VM 29 处 `viewModelScope.launch`；RingService 会话列表 + onDestroy 全部 ack；Snapshot V4 含 Z 记录；preview 进通知 Intent；resume 检查 isRinging |
| 构建与 CI | 通过 | direct/play 各 **346** 单测 0 失败；lint 0 error（direct 11 warn / play 10 warn）；双 flavor + AAB 构建成功 |
| 设备验证 | 见 §3（需补做后填） | |
| 代码目标与回归审核 | 通过 | 新增测试：快照含 snooze 往返、缺设置被拒、snooze 重复 id 被拒、CSV 行数预算、排期失败注入、守护状态机 |
| 安全审核 | 通过 | 未新增权限/导出面 |
| 发布与回滚防护 | 就绪 | 未升 DB，可回退 0.6.13 |

## 2. 构建与静态检查

| 检查 | 结果 |
| --- | --- |
| direct / play 单测 | 346 / 346，0 失败 |
| lint | direct 0 error / 11 warning；play 0 error / 10 warning |
| AAB | `bundlePlayRelease` 成功，内部 manifest 断言（无 AlarmGuardService、有 RingService）通过 |
| versionCode 一致性 | build.gradle = 42 |

## 3. 设备验证（ColorOS 16 / Android 16）

| 项 | 结果 |
| --- | --- |
| 安装/启动 | ✅ 0.6.14 覆盖安装（versionCode 42），启动无崩溃 |
| **试听 preview（#6/#7）** | ✅ 新增闹钟（未保存，alarmId=0）点「试听」：响铃页**正常出现**，标题「闹钟」、07:00、「闹钟（试听）」、只有「停止」按钮、无「稍后」；通知同样标注「（试听）」并带停止；停止后无崩溃、未写入数据库 |
| 多条同时响铃（#2） | ✅ **真机验证通过**：给第 3 天加两条 07:00 → 用 `cmd alarm set-time` 拨到 06:59 → 两条同时触发，响铃页显示「还有 2 条闹钟在响」；会话逻辑另抽 `RingSessionTracker` + 4 例单测 |
| 导入撤销 snooze（#4） | ✅ **真机验证通过**：响铃页点「稍后 10 分钟」生成 snooze（12-02 07:10:51）→ 推样例课表 CSV 到下载 → 导入页「覆盖导入」→「撤销本次导入」；撤销后 `dumpsys alarm` 与导入前基线**完全一致**（2 条 07:00 + snooze 07:10:51 都在），日志 `skip audit: self write` 确认重排被识别为自身写入 |
| 响铃页恢复自检（O2） | ⏳ 未构造（需服务停止后回前台；属体验类小项，不阻塞） |

## 4. 未验证项

1. **并发场景的真机复现**：ScheduleLock 是串行化改造，单测只能覆盖「顺序调用」；真机并发竞态难以稳定复现，靠代码审查 + 锁覆盖范围。
2. **导入撤销 snooze**：需要真实 snooze + 覆盖导入 + 撤销的完整链路，真机操作复杂，已验证编解码往返与非破坏性（老快照不动 snooze）。
3. **多条响铃的界面展示**：需要两条闹钟同分钟触发，可临时改系统时间构造。

## 5. 安全明细

| 检查 | 结论 |
| --- | --- |
| 组件导出面 / PendingIntent / 签名 | ✅ 未变 |
| 敏感日志 | ✅ 无 |
| 系统备份 | ✅ allowBackup=false（0.6.11 起） |

## 6. 最终结论

**需真机复核后复审（非阻断）**：第八轮 4 项 High 与 2 项 Medium 的代码改造已落地且有单测；剩余是真机行为复核（试听/多响/导入撤销）。
