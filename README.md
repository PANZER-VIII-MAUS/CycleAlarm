# 循环闹钟（CycleAlarm）

一个为"六天一轮、每天不同上课时间"这类作息设计的 Android 闹钟应用。

> 仓库地址：<https://github.com/PANZER-VIII-MAUS/CycleAlarm>

[![Android CI](https://github.com/PANZER-VIII-MAUS/CycleAlarm/actions/workflows/android.yml/badge.svg)](https://github.com/PANZER-VIII-MAUS/CycleAlarm/actions/workflows/android.yml)

- 支持三种循环方式：每天（1 天）、每周（周一至周日）、自定义 N 天；周期内每天独立设置时间 / 启用状态 / 备注
- 每天可以挂一个「安排」（上课 / 自习 / 休息，类型可自定义增删改），按安排自动生成或撤销当天闹钟
- 支持「从课表 / 排班表导入」：Excel(.xlsx) 与 CSV，导入前有可编辑预览
- 支持"假期模式"：多段假期 + 总开关，可一键导入中国法定节假日，假期结束自动恢复
- **中英双语**：主界面 / 设置 / 导入 / 响铃 / 通知 / 小组件 / 分享文本全部支持中文与 English，设置里可切换（跟随系统 / 中文 / English）
- **横屏与大字号适配**：矮屏时头部随列表滚动；大字号或窄卡片下日卡自动改两行布局；宽屏内容收窄居中
- Kotlin + Jetpack Compose 界面，Room 持久化，AlarmManager 精确排期，WorkManager 每日兜底重排 + 前台服务响铃
- 适配 ColorOS / HyperOS 等国产 ROM：自启动、电池优化、后台弹出界面等权限引导，`setAlarmClock()` 高优先级排期，常驻前台服务降低被杀概率

> 兼容性：最低 Android 8.0（minSdk 26），targetSdk 36（Android 16）；精确闹钟、通知权限、全屏提醒等按 Android 12 / 13 / 14 / 15 / 16 的行为分别做了处理。
> 目前的真机验证环境是 OPPO Find X7（ColorOS / Android 14），其它机型尚未逐一实测——遇到问题欢迎提 Issue。

<p align="center">
  <img src="docs/screenshots/main-light.jpg" width="200" alt="主界面（中文 · 浅色）">
  <img src="docs/screenshots/main-en.jpg" width="200" alt="主界面（English）">
  <img src="docs/screenshots/main-dark.jpg" width="200" alt="主界面（深色）">
  <img src="docs/screenshots/holiday-light.jpg" width="200" alt="假期模式">
</p>

<details>
<summary>设置页截图（中文 / English）</summary>

<p align="center">
  <img src="docs/screenshots/settings-light.jpg" width="230" alt="设置页（中文）">
  <img src="docs/screenshots/settings-en.jpg" width="230" alt="设置页（English）">
</p>

</details>

## 下载安装

当前最新版本：**0.6.22**（versionCode 50，targetSdk 36）。

正式 APK 请从项目的 **GitHub Releases** 页面下载并侧载安装。覆盖安装新版本时，必须使用与原安装包相同的签名；签名不一致时，Android 会拒绝覆盖安装，只能卸载旧版，卸载会清除应用数据。

## 隐私

本应用不申请 `INTERNET` 权限、不联网、不收集任何数据，也不包含任何第三方统计 SDK。闹钟、循环安排、假期和导入结果均保存在设备本地。

> `android:allowBackup="false"`（并配置 `dataExtractionRules` 全排除）：不参与系统云备份与换机迁移，
> 数据只留在本机；换机请用设置页的「导出/导入备份」或开启「备份到系统下载目录」。

> 可选功能：设置页开启「备份到系统下载目录」后，应用会每天把明文备份写入
> `Download/CycleAlarm/`（保留最近 7 份），用于换机/卸载后恢复；默认关闭，可随时关掉。

## 权限说明

| 权限 | 用途 |
|---|---|
| `SCHEDULE_EXACT_ALARM` | 在支持的 Android 版本上申请精确闹钟能力，确保闹钟按设定时间触发。 |
| `USE_EXACT_ALARM` | 供符合闹钟类应用条件的版本使用精确闹钟；应用仍会处理权限不可用时的降级排期。 |
| `POST_NOTIFICATIONS` | 在 Android 13 及以上显示闹钟、前台服务和权限状态通知。 |
| `RECEIVE_BOOT_COMPLETED` | 设备重启后接收系统广播并重建闹钟排期。 |
| `FOREGROUND_SERVICE` + `FOREGROUND_SERVICE_SPECIAL_USE` | 启动带持续通知的前台服务，降低长期后台运行和响铃服务被系统回收的概率。 |
| `USE_FULL_SCREEN_INTENT` | 锁屏或屏幕熄灭时展示全屏响铃界面，方便快速停止或稍后提醒。 |
| `REQUEST_IGNORE_BATTERY_OPTIMIZATIONS` | 引导用户在系统设置中将应用加入电池优化白名单，减少后台排期被限制。 |
| `VIBRATE` | 闹钟响铃时提供振动提醒。 |
| `WAKE_LOCK` | 响铃期间短时保持 CPU 工作，避免屏幕唤醒后铃声或振动立即中断。 |
| `SYSTEM_ALERT_WINDOW` | 用于锁屏/后台启动受限时显示「停止 / 稍后」兜底界面（系统拦截 Activity 时仍可操作闹钟）。 |
| `ACCESS_NETWORK_STATE` | 由 WorkManager 引入（用于判断调度约束）；应用自身不联网、不上传任何数据。 |

---

## 更新日志

### 0.6.22（2026-12-03）

第四轮复审 **R1 修复**（0.6.21 的 F1 修复引入的高危回归，发布后复审发现）：

- **XXE 解析器改为跨平台 fail-closed**：`XmlSecureParser` 重写为双层防护——拒绝型 `EntityResolver`
  + `LexicalHandler` 在 `startDTD` 拒绝一切 DOCTYPE（Android/JVM 通用的兜底守卫）；
  Xerces 特性设置改为「能设则设」（仅容忍 `SAXNotRecognizedException` 跳过）。
  0.6.21 的无容错 `setFeature` 会在真机上抛异常（Android 的 SAX 实现不识别 Xerces 特有特性 URI），
  导致**所有 xlsx 导入报「解析失败」**——桌面 JVM 单测与 CI 无法暴露该差异
- **新增真机 instrumented 测试** `XlsxImportDeviceTest`（2 例）：在设备上跑完整 xlsx 解析链路
  （正常解析 + DOCTYPE 拒绝），堵住 JVM/设备差异盲区
- 单测 368 → 370（XML 安全解析新增 2 例：外部 DTD 拒绝、内置实体不受影响）
- 门禁：双 flavor 370 单测 0 失败、双 lint 0 error、AAB + APK 构建通过；
  真机（ColorOS 16）instrumented 2/2 通过

### 0.6.21（2026-12-03）

第四轮整体审查（0 高 / 1 中 / 4 低）全部修复：

- **F1 XXE 防护 fail-closed**：抽出 `XmlSecureParser`，DOCTYPE 禁用与外部实体禁用全部显式设置、
  设置失败直接抛异常（不再 `runCatching` 静默降级）；新增 2 例单测（DOCTYPE 拒绝 / 普通 XML 通过）
- **F2 Manifest 注释归位**：把「设置页」注释从小组件 receiver 挪回 `SettingsActivity`
- **F3 日期解析放宽 + 跳过反馈**：支持两位年份（`26-1-2` → 2026-01-02，2000 窗口）；
  按日期导入时「日期无法识别的行」不再静默丢弃，改为写入 warnings 展示给用户
- **F4 时间段顺序校验**：`9:55-8:20` 这类倒序范围视为畸形输入返回 null（不再静默取 9:55）
- **F5 `cancelPreAlert` 用 `FLAG_NO_CREATE`**：取消路径不再凭空创建空 PendingIntent
- 测试 **360 → 368**（新增 8 例：XML 2、日期 4、时间范围 2）

### 0.6.20（2026-12-03）

第三轮复审最后一项 **M7：撤销预览把「同 id 内容修改」计入提示**，至此 18/18 全部闭环。

- 新增纯策略 `UndoPreviewPolicy`：按 id 比较实体内容，同一条闹钟被改过时间/标签/开关也算「撤销会回滚的变化」
- `UndoPreview` / `hasExtras` 改用该策略，避免「只有修改、没有新增」时撤销不弹确认、静默覆盖用户改动
- 新增 4 例单元测试（无变化 / 新增 / 同 id 修改 / 删除不算修改）；测试 **360**
- 门禁：双 flavor 360 测试 0 失败、lint 0 error、双 flavor + AAB 构建通过；真机覆盖安装 + 启动验证

### 0.6.19（2026-12-01）

第三轮复审（10 高 / 8 中）收口 **17/18**，剩 1 项（撤销预览只按 ID 比较）留待下版：

- **试听隔离守卫修复**：守卫移到覆盖成员变量之前（旧实现先赋 previewMode 再判断 !previewMode → 永远不可达）；
  真实响铃期间忽略试听且**不停止服务**
- **整库恢复强制 settings**：空备份检查与业务校验都覆盖 activityTypes/holidays/snoozes，
  仅假期/仅类型/仅 snooze 的备份被拒（不再用旧 settings 混合新数据）
- **恢复顺序**：先清临时静音/跳过状态再重排（旧顺序会让本轮排期按已作废的静音状态计算）
- **多响统一入口**：通知栏与浮窗的「稍后」也会处理其它会话；失败时保持响铃
- **跨午夜 snooze**：受保护的过期日期闹钟不再交给普通排期（否则被 cancel 并删 snooze）
- **对账加锁**：`auditNextAlarm` 纳入 ScheduleLock；`clearSnooze` 的 PI 取消与删行放进同一临界区
- **恢复全程持锁**：`import()` 整体持有 ScheduleLock，旧状态在事务内读取、读取失败即中止
- **已响记账**：铃声真的起来后才 `markRung`；ack 在「已响」落库前短暂重试；MediaPlayer 异步错误释放
- **审计与预算**：身份键与旧时间戳按「身份生效时刻」分界（混合数据不误报）；时间/时区变更后重锚检查点；
  CSV UTF-8 采样边界裁剪；snooze/FIRE/停止后刷新桌面小组件
- **失败透传**：导入与撤销的排期失败在完成页/错误页显示
- 测试 **356 / 0 失败**（双 flavor）

### 0.6.18（2026-11-29）

第九轮复审最后一项 **M1：漏响审计按闹钟身份匹配**。

- **身份键**：`ResyncCheckpoint` 新增 `fired_identities`（`kind|alarmId|expectedAt`，24h 窗口、上限 48 条）；
  FIRE 广播登记事件时同时写身份键
- **审计判定**：`findMissed` 优先按身份键精确豁免——A 响了不会再掩盖 1 分钟后 B 的漏响；
  只有旧数据（无身份键）时才退回 2 分钟时间容差，升级后不误报历史
- 回归测试 2 例：相邻闹钟（11:40 响 / 11:41 漏）只报后者；同一条真正响过时不报
- 测试 **354 → 356**（双 flavor）

### 0.6.17（2026-11-29）

第九轮复审（9 高 / 8 中）收口 **16/17**，剩 1 项（漏响审计按身份匹配）留待 0.6.18：

- **多闹钟同响的归属**：响铃页「稍后」会把其它会话也排上 snooze，不再静默确认未处理会话
- **试听与真实响铃隔离**：真实响铃进行中忽略试听请求，避免覆盖界面/铃声/超时
- **异步落账捕获不可变会话**：`persistRingOutcome` 只接收 eventId/snoozeId，不会跨会话串写
- **跨午夜日期闹钟**：重排保留仍被未到期 snooze 引用的父记录；接收器放行合法 snooze
- **导入快照语义**：`write()` 全程纳入 ScheduleLock；快照显式记录「安排/类型是否包含」（空列表也是有效内容）；
  撤销保留「导入后新建且父闹钟仍有效」的 snooze，并在预览里计数触发确认；导入排期失败通过 `rescheduleFailed` 透传
- **锁覆盖补齐**：FIRE 后重排改为锁内重读最新闹钟再排期；`clearSnoozeForAlarm` 锁内按旧行 id 精确删除
- **安全/健壮性**：恢复前自动备份失败直接中止恢复；浮窗/通知栏「稍后」失败不再停铃；
  MediaPlayer 初始化失败释放局部实例；CSV `Sheet.colCount` 缓存消除 O(行数²)
- 测试 **354 / 0 失败**（双 flavor）

### 0.6.16（2026-11-29）

第八轮审查剩余项收口：

- **CSV 流式解析**：改为「64KB 采样判编码 → PushbackReader 逐字符解析」，不再 `readBytes().toString()` 全量建字符串；
  同时执行总字节 10 MiB / 总字符 16M / 行 2 万 / 列 200 / 单元格 50 万 / 单字段 1 万的预算（第八轮 §11）
- **snooze 串行化**：`snoozeAt` 纳入 `ScheduleLock`，并发「稍后」（响铃页双击 / 通知栏动作）不会出现
  「库是 B、系统排期是 A」；响铃页「稍后」按钮加防重入（第八轮 §3）
- **响铃页恢复自检（O2）**：放弃 `repeatOnLifecycle(RESUMED)`，改为 lifecycleScope 常驻收集服务状态——
  响铃页被 Home/锁屏压到后台时，服务一停止页面就自己结束（后台 finish 安全，回 App 落在主界面）
- 测试 **352 → 354**（CSV 列数/字段长度预算；CSV 编码/引号转义回归保持通过）

### 0.6.15（2026-11-29）

**热修复**：0.6.14 的 `ScheduleLock` 用了不可重入 Mutex，而调用链存在
「ViewModel 持锁 → syncPlans → resyncAll 再次加锁」的嵌套，导致闹钟**删不掉、开关关不掉**
（协程永久挂起，界面无反馈）。

- `ScheduleLock` 改为**可重入**：用协程 Job 做 owner，同一协程重入直接执行、其它协程排队
- 新增回归测试：同一协程嵌套 withLock 必须 2 秒内完成、顺序加锁正常
- 无其它功能改动；数据库/备份格式/权限均不变

### 0.6.14（2026-11-29）

第八轮审查剩余的并发/一致性改造：

- **排期全局互斥**：新增 `ScheduleLock`；`resyncAll` 与 ViewModel 所有「写库 + 改排期」操作
  （保存/启停/删除/撤销/模板/假期）串行化，后台重排不再用旧快照覆盖用户刚改的时间
- **多条闹钟同时响铃**：`RingService` 维护会话列表，后触发的闹钟不会再覆盖前一条；
  `onDestroy` 统一为所有会话写「已处理」，响铃页显示「还有 N 条闹钟在响」
- **导入撤销恢复 snooze**：导入快照升级到 V4（含 snooze 记录），撤销时连「稍后提醒」一起恢复并重排；
  老快照（V1~V3）撤销时不动当前 snooze
- **试听不再升级成真实响铃**：通知的 fullScreenIntent 带上 preview；`onNewIntent` 沿用预览标记，
  试听页不会被「稍后/停止」写入真实状态
- **响铃页恢复自检**：从后台回来时若服务已停止，页面自动退出（不再卡在已停止界面）

### 0.6.13（2026-11-29）

第八轮审查（12 项）第一批修复：

- **导出一致性快照**：7 张表在同一个事务里读，避免拼出「新设置+旧闹钟」的不可恢复备份
- **缺设置的备份拒绝恢复**：有闹钟/日期闹钟/安排却没有 `S` 行时，事务前拒绝（不再沿用当前设置）
- **snooze 主键重复**：校验器检查 id 唯一；恢复改用 `insertStrict`（冲突即失败，不再静默少行）
- **残留 snooze**：`snoozed=true` 的 FIRE 也要校验父闹钟存在且启用，无效时同步取消排期并删记录；
  `clearSnoozeForAlarm` 改为**同步**取消 PendingIntent（异步取消在进程被杀时会遗留）
- **审计检查点**：间隔不足 10 分钟跳过计算式审计时**不再推进** checkpoint，避免窗口内漏响被永久跳过
- **跨午夜延迟投递**：普通闹钟也用「可回退一天」的原定时刻登记事件，不再记成未来时间并误报漏响
- **CSV 预算**：解析前限制 16M 字符 / 2 万行，避免 10 MiB 小文件放大成数百万对象导致 OOM
- **试听**：`alarmId=0` 的预览也能进入响铃页（不再立即关闭），仍禁止 snooze/写库

### 0.6.12（2026-11-08）

0.6.11 复查报告的 5 个 Important + 1 个 Minor 修复：

- **恢复备份现在会取消旧主闹钟与旧提前提醒**（不只旧 snooze）：恢复前记录旧周期/日期闹钟，
  事务提交后逐个取消主排期与 pre-alert，再按备份内容重排
- **提前提醒会校验父闹钟**：`ACTION_PRE_ALERT` 收到广播后先查父闹钟是否存在且启用，已删除/停用则跳过通知
- **排期重建返回真实失败摘要**：`AlarmScheduler.rescheduleAll` 改为返回 `RescheduleResult`，
  逐条失败、snooze 重建失败都会汇总；恢复流程的 `rescheduleFailed` 不再只看「有没有抛异常」
- **守护服务状态真实化**：服务真正前台化成功/失败会回写偏好；设置页显示「已开启（但服务启动失败）」，
  同步失败时不再继续弹成功 Toast
- **Play lint 转绿并进 CI**：`AlarmGuardService` 移入 `src/direct`（服务声明也移到 direct manifest），
  主代码改用 flavor 无关的 `GuardServiceStarter`；`lintPlayDebug` 从 5 error → **0 error**，CI 同时跑 direct/play lint
- **备份校验补齐**：`settings.id == 1`、snooze 的时分与周期日、autoGenerate 主键必须为正、
  `DAILY/WEEKLY` 与周期长度自洽、`preAlertMinutes` 必须在允许选项内
- **XLSX 上限统一**：去掉硬编码的 20 张表上限（统一用 `MAX_WORKSHEETS=30`），并增加
  全局单元格预算 `MAX_TOTAL_CELLS=500000`
- 测试 **331 → 342**（备份校验 6 例、排期失败注入 2 例、XLSX 预算 1 例、守护状态 2 例；pre-alert 测试改为先落父闹钟并等待异步校验）

### 0.6.11（2026-11-08）

0.6.10 代码审查的问题修复：

- **Critical：恢复备份会取消旧「稍后提醒」的排期**。恢复前先记录库里的 snooze，事务提交后逐个取消已武装的
  `PendingIntent`，再按备份内容重排——避免「恢复后旧 snooze 到点又响」
- **Play 包隐藏无效的「常驻保活」开关**：新增 `GUARD_SERVICE_AVAILABLE` flavor 能力位，
  play 包不显示该开关；直装包启动失败会回滚开关并提示，不再出现「界面已开启、服务没跑」
- **XLSX 导入增加聚合限制**：全部相关 entry 解压合计 ≤ 32 MB、工作表 ≤ 30 张（除原有单 entry/行/列限制）
- **备份业务约束校验**：新增 `BackupValidator`，事务前校验时间范围、周期天数、主键唯一、类型引用、
  假期起止、snooze 合法性；非法备份在动库前就被拒绝并给出本地化原因
- **恢复后排期失败不再静默成功**：`BackupSummary.rescheduleFailed` 会提示用户重排
- **`android:allowBackup` 改为 `false`**：不参与系统云备份/换机迁移，与「数据只在本机」的说明一致
- **超大备份文件提示修正**：`openInputStream` 失败与「超过 2 MB」分开判断，不再永远显示「读取文件失败」
- 测试 **317 → 331**：新增备份校验 10 例、XLSX 限制 2 例、旧 snooze 取消 2 例

### 0.6.10（2026-11-08）

七轮复审指出三处「修了一半」与多条反复提的遗留，本版收口：

- **撤销双路径**：删除闹钟/日期闹钟/假期不再同时弹两条 Snackbar，只保留 ViewModel 一条（转屏不丢）
- **「下次响铃」字号与大字号同步**：130% 字号下不再比默认还小（与日卡同用 `displaySmall`）
- **下载副本查重修正**：MediaStore 的 `RELATIVE_PATH` 实际带尾斜杠，0.6.9 的 `=` 匹配永远不命中
  → 改为带斜杠匹配，恢复「每天一份 + 保留 7 份」；关闭开关时清理已写入的公共副本
- **恢复备份顺序**：先完成事务再清瞬时状态（失败不清），并推进漏响检查点，避免恢复窗口内误报
- **撤销竞态**：`deleteXWithUndo` 先等删除完成再登记待撤销项
- **手动导入**：读取移到 IO 且流式限读 2 MB（不再先 `readBytes` 再判上限）
- **日期闹钟状态**：改用 `EffectiveTriggerPolicy.nextDateTrigger`，被跳过的日期闹钟不再显示「待响铃」
- **`timedOut` 重置**：新一次响铃不再继承上一轮的「超时」标记（第三次提）
- **日卡阈值**：去掉 `maxWidth` 兜底，纯按屏宽 + 字号判定
- **铃声**：选完立即验证可访问并尽量持久化授权，失效铃声当场提示而不是响铃时静默回退
- **浮窗**：`hide()` 先移除成功再清状态；恢复列表区分「每日备份 / 恢复前快照」；旧前缀快照纳入保留额度
- **发布物验证**：CI 增加 AAB 内部 manifest 断言（无 `AlarmGuardService`、有 `RingService`）

### 0.6.9（2026-11-07）

六轮复审「修复的修复」——上一版有三条声称是「动作做对了、方向做反了」，这版把它们真正修好：

- **备份目录拆分**：每日备份 `daily/`（留 5）与恢复前快照 `restore/`（留 3）分目录、按前缀淘汰。
  修掉「恢复一次备份会把每日备份从 5 份裁到 2 份」的互相踩踏
- **恢复备份后清瞬时状态**：跳过下一次 / 今天临时静音随恢复一起作废（回到备份时刻的语义）
- **大字号真的变大**：日卡时间改用 `displaySmall`（36sp，原 `headlineSmall` 只有 20sp 比默认 30sp 还小）；
  响铃页不再手动降级，随系统字号单调放大
- **类型名本地化用应用内语言**：`DefaultTypeLocalizer` 改用 `AppLanguage.appString`，
  并在 `onResume` 重跑（切语言后回来即可生效）
- **浮窗兜底不再「假装成功」**：`addView` 失败不记「兜底成功」，改为记录「仅通知」；
  新一次响铃前先释放上一次的浮窗（修掉跨闹钟残留）
- **通知「稍后」携带原定时间**：连续稍后不再让「原定时间」逐次漂移
- **撤销加 token**：连删两条时，第一条的关闭回调不会清掉第二条的待撤销项
- **下载副本改为可选**（默认关）：设置页开关 + 首次开启提示 + 保留最近 7 份 +
  查重过滤 `IS_PENDING=0`，避免静默把明文备份写进公共目录
- **健康横幅重做**：电池白名单降为非阻断提示；每个缺失项各自一个「去设置」按钮
- **备份读取上限 2 MB** + 导入/恢复走 IO 线程
- **AAB 支持**：`bundle { language { enableSplit = false } }`（应用内语言切换不因 Play 语言拆分失效）
- **UI 债清零**：三类删除（周期闹钟 / 按日期闹钟 / 假期）全部进入 ViewModel 撤销体系（转屏不丢）；
  日卡紧凑阈值不再误伤 360dp 手机；开关未选中轨道加深到 4.8:1；响铃页 `enableEdgeToEdge` 且真正垂直居中；
  编辑对话框可滚动（200% 字号不裁切）；设置/导入/响铃历史宽屏限宽 640dp；空态文案不再自相矛盾
- **i18n 收尾**：`ImportViewModel` 的错误提示改走应用内语言

### 0.6.8（2026-11-05）

- **英文单复数修正**：改用 `<plurals>`，不再出现 "1 alarms"/"1 days"（20 条文案、21 处调用点）
- **代码风格收敛**：34 处 KTX 建议落地（`prefs.edit { }` / `toUri()` / `toColorInt()`），清理 18 个未使用 import；
  lint warning 从 78 降到 **13**（0 error）
- **每日备份多一份「下载副本」**：自动写到系统 `Download/CycleAlarm/`，换机/卸载后仍能拿回文件
  （Android 10+ 走 MediaStore，无需存储权限）
- **备份 schema 版本校验**：比当前解析器更新的备份会被拒绝并提示「请先升级应用」，不再读出半截数据
- **通知/服务文案跟随应用内语言**：应用内切英文后，响铃通知、漏响提醒、守护通知也都显示英文
- **旧迁移写死的中文默认类型名**（上课/自习/休息）按当前语言本地化，用户自定义名称不受影响
- **大字号主时间不再变小**：130% 字号下日卡时间改用更大一级字号
- 备份「恢复自动备份」入口（0.6.7 已有）+ 本次下载副本，构成完整数据安全网

### 0.6.7（2026-11-05）

关闭五轮复审附录 B 的最后一批数据与响铃语义问题：

- **每日自动备份 + 设置页「恢复自动备份」**：每天首次打开自动存一份（保留 5 份），
  误删应用/清数据后可直接从应用内恢复（不再需要事先手动导出）
- **跳过下一次的日期闹钟不再被报成「错过闹钟」**：漏响审计接入跳过判定（周期/日期都覆盖）
- **跨夏令时修正**：「原定时间」改为按本地日期回退一天，不再减 24 小时（美东春季跳变差 1 小时）
- **关闭提前提醒后不再弹旧预告**：排期前先取消已存在的提前提醒
- **重复触发不再漏记「响了」**：事件登记改为幂等（重复登记返回已有行 id），
  避免唯一索引 + IGNORE 导致 `rungAt` 写不进去被误判漏响
- **v10→v11 迁移去重会合并 `rungAt`/`ackedAt`**：不再因为保留行恰好是「没响的那行」而丢失响铃事实
  > 说明：该修复只对「DB 仍为 v10、之后升级到本版」的设备生效；0.6.3~0.6.7 期间已升级的设备，被旧迁移删掉的重复行无法恢复（数据已丢弃）。
- **V1 老备份恢复前提示**：旧格式无校验和，截断文件也可能部分恢复，确认框会明确警告

### 0.6.6（2026-11-05）

真机（ColorOS / Android 14）实测「锁屏不弹关闭闹钟界面」后的一整轮修复：

- **悬浮窗兜底响铃界面**：系统后台启动限制（BAL）会静默拦掉 `RingActivity`，
  此时改用已授权的悬浮窗权限画一层全屏「停止 / 稍后」，界面一定会出现
- **响铃通知补「稍后」动作** + 锁屏公开可见：锁屏横幅上不解锁也能停止或延后
- **主页锁屏健康横幅**：通知 / 闹钟响铃渠道 / 全屏通知 / 悬浮窗 / 电池白名单，
  缺哪项就提示哪项，点「去设置」直达系统页面（此前应用完全不给提示）
- **响铃诊断**（设置页「上次响铃」）：记录本次响铃界面走的是「全屏 / 悬浮窗兜底 / 仅通知」，
  ColorOS 会屏蔽第三方应用日志，只能靠 App 自己记录
- 修复 `AlarmScheduler.nextTriggerFor` 在无 settings 时读墙钟导致的不确定性

### 0.6.5（2026-11-01）

- **开关对比度**：关闭态轨道加深，白色滑块对比度从 1.39:1 提到约 4.6:1（无障碍要求 3:1）
- **日卡布局阈值改按屏宽判定**：普通 360dp 手机恢复「时间居中」的原设计（之前按卡内宽判定，所有手机都走了紧凑三行）
- **撤销真的能撤销了**：撤销 Snackbar 关闭后才清空待撤销状态（之前弹提示前就清空，点「撤销」无效）；删安排类型会先关对话框，Snackbar 不再被挡住
- **响铃页边到边 + 200% 字号**：加安全区（targetSdk 36 下按钮不再被导航栏遮）、大字号时时间降级、按钮竖排撑满宽度
- **无障碍**：TalkBack 不再每分钟播报倒计时；12 小时制读屏能读出「上午/下午」
- **应用内语言真正生效**：ViewModel 的撤销提示、导入错误改用应用内语言（之前跟随系统语言）
- **小组件深色版**：深色桌面不再是白块
- **节假日去重**：一键导入法定节假日按日期区间去重，切换语言后不再产生重复假期
- **日期闹钟状态**：日期已过的按日期闹钟显示「已过期」，不再永远卡在「假期静音」
- **测试**：278 个（新增结构契约、i18n key 一致性、迁移默认值断言）；清理 666 个未使用 import

### 0.6.4（2026-11-01，热修）

- **修复 0.6.3 升级后打不开数据库**：`Room.databaseBuilder` 里的迁移列表是手写枚举，漏掉了新增的 `MIGRATION_10_11`（测试用的是 `ALL_MIGRATIONS`，所以没测出来）。现在构建器直接用 `addMigrations(*ALL_MIGRATIONS)`，并新增一个**走生产路径**的回归测试：用 `AppDatabase.get()` 打开 v10 旧库，必须迁移成功且数据保留
- 升级失败的提示不再建议「卸载重装」——数据其实还在设备上，卸载才会真丢
- 若你已经被 0.6.3 弹过「无法打开数据库」：**直接装 0.6.4 即可**，库还停在 v10，数据未受影响

### 0.6.3（2026-11-01）

- **数据库 v11**：`ring_events` 增加 `(alarmKind, alarmId, expectedAt)` 唯一索引，迁移时先删历史重复行（snooze 重复触发不再产生重复事件）
- 自定义铃声失效时**逐级回退**（自定义 → 系统闹钟 → 提示音），不再出现「静音响铃」
- `vibrate=false` 的闹钟先停掉上一条振动，不会继承旧振动
- **跨午夜 snooze** 的 `expectedAt` 修正：23:55 的闹钟 00:05 触发时算回前一天，不再记成未来
- 提前提醒：有精确闹钟权限时用 `setExactAndAllowWhileIdle`；关闭提醒会真正取消已武装的 PendingIntent；通知 id 按闹钟区分不再互相覆盖
- 停止响铃后立即刷新桌面小组件；关掉「常驻保活」后重启不再拉起守护服务
- `MissedAlarm` 带 `alarmId`：同一时刻两条不同闹钟都漏响时不再合并成一条
- `resyncAll(auditMissed = false)` 不再推进检查点，避免吞掉待上报的未响事件

### 0.6.2（2026-11-01）

- **备份格式 V2**：周期闹钟记录补上 v10 的铃声 / 振动 / 渐强 / 提前提醒四个字段；新增尾记录（条数 + sha256），截断或篡改的备份**直接拒绝**，数据库不动
- **导入快照 V3**：同样补齐四个字段，撤销导入不再把响铃设置重置为默认值（V1/V2 老快照仍可读）
- **恢复备份更安全**：恢复前自动保存一份当前数据备份（保留最近 3 份）、二次确认、同时清理 `import_snapshots` 与 `ring_events`（撤销点作废）
- **覆盖导入**：确认覆盖时同时确认「切每周」，周课表条目不再被静默跳过；完成页显示被跳过条目数
- **生效触发点统一**（`EffectiveTriggerPolicy`）：跳过下一次 / 今天临时静音现在同时作用于排期、漏响判定、对账、首页「下次响铃」与桌面小组件——点静音不会被误报「错过闹钟」，也不再反复重排
- `rungAt` 改为响铃服务**前台化成功之后**写入（启动失败能被漏响审计捕获）；「已处理」时间改在服务 `onDestroy` 写入，响铃历史不再全是「未处理」
- 切换每周时只清理「安排生成」的越界闹钟，**手动闹钟保留**
- 数据库结构自检移到 IO 线程（避免升级后首启 ANR）；对账正常时也写回「正常」诊断

### 0.6.1（2026-11-01）

- **横屏适配**：矮屏（高 < 480dp）时下次响铃卡与「今天是第 N 天」进入滚动列表，整页一起滚动，不再挤压列表区域
- **大字号适配**：系统字号放大或卡片宽度 < 340dp 时，日卡自动切换两行布局（第 X 天 / 07:30 / 已暂停），不再截断时间
- **宽屏优化**：屏宽 > 700dp 时内容收窄到 640dp 居中
- `MainScreen` 从 1442 行拆为 7 个文件（下次响铃卡 / 循环卡 / 日卡 / 假期卡 / 假期对话框 / 编辑闹钟 / 主脚手架），并补充 4 个 `@Preview`
- **R8 keep 规则收缩**：去掉「整个 data 包全保留」的粗放规则，只保留 Room 的 `AppDatabase_Impl` 与枚举 `values()/valueOf()`；数据库 schema 不再打进正式包
- 正式包体积随版本变化（见各 Release 资产；0.6.9 为 1,933,337 字节）
- release 签名密钥已更换密码（密钥本身未变，签名指纹一致，可直接覆盖升级）

### 0.6.0（2026-11-01）

- **中英双语**：新增 `values-en` 全量英文资源（500+ 条），覆盖主界面、设置页、导入页、响铃页、通知、小组件、分享文本、权限引导、节假日名、全部错误提示
- 设置 → 显示 → 语言：跟随系统 / 中文 / English，切换后立即生效
- 架构：新增 `LocalizedFailure`（数据层只抛错误码，界面层按语言解析）、`uiMessage()` 统一解析异常
- `RingHistoryFormatter` / `DateAlarmStatus` / `ShiftTemplate` / `RomHelper` 由中文常量改为资源 id，纯逻辑层不接触语言
- 兼容旧数据：之前已存的中文排期诊断记录仍可正常显示
- 识别关键词（匹配中文课表用的「周一 / 第1-2节 / 单双周」等）刻意保留中文，并加注释说明
- 单测 253 个（含 Robolectric 迁移测试、通知/广播/服务契约、i18n 资源断言）

### 0.5.0（2026-11-01）

**适配 Android 16（targetSdk 36）。**

- 构建工具链整体升级：AGP 8.2.2 → 8.9.1、Gradle 8.2 → 8.11.1、Kotlin 1.9.22 → 2.0.21（Compose 编译器改为随 Kotlin 插件）、Compose BOM → 2024.10.01
- `compileSdk` / `targetSdk` 34 → 36；按 Android 14+ 要求补齐前台服务类型声明（`specialUse` + 用途说明）
- 数据库结构自检：每次升级后自动校验 9 张表的列集合与完整性（结果写入设置页「排期诊断」）
- 修复 AGP 新版 lint 报出的 `remember` 返回值问题
- 已验证：228 个单测通过、lint 0 error、真机（Android 14）安装运行正常
- 说明：Android 15/16 的行为变化（边到边强制、前台服务限制等）在本机 Android 14 上无法完全复现，需在 API 35/36 设备上补充回归

### 0.4.4（2026-11-01）

工程改进版本（不改数据库结构）。

- **常驻保活服务可关闭**：设置页新增「常驻保活服务」开关，关闭后不再常驻通知栏（更省电，但后台被系统清理的概率上升）
- 应用内语言切换基础设施（设置页「语言」：跟随系统 / 中文 / English；目前仅部分界面文案生效，后续版本继续补齐）
- 构建加固：release 在缺少 keystore 时不再静默回退 debug 签名（改为未签名包）；Gradle wrapper 增加官方 SHA-256 校验
- CI 增强：新增 lint、Gradle wrapper 校验、unsigned release 构建与产物上传；首次 lint 暴露的 5 个问题已全部修复

### 0.4.3（2026-10-31）

- **轮班模板**：设置页可选「白夜休休 / 做二休二 / 四班三运转」，一键把循环设为自定义并写入一个周期的闹钟（不删除已有闹钟）
- **分享排班**：设置页一键把当前周期与闹钟排成文字，通过系统分享面板发出（方便发给同事/存档）
- 纯逻辑都有单测：模板边界校验、排班文本排序与格式

### 0.4.2（2026-10-31）

**数据库升级到 v10（alarms 增加四列，纯新增带默认值）。**

- **每闹钟独立响铃设置**：铃声（可选系统铃声/自定义）、振动开关、音量渐强（30% 起约 20 秒升到满）
- **提前提醒**：可设提前 5/10/15/30 分钟先发一条预告通知（不响铃），正点仍正常响铃
- 闹钟编辑框新增四项设置；「试听闹钟」也会用当前设置
- 没设置过的旧闹钟行为完全不变（振动默认开、渐强默认关、提前提醒关闭）
- 迁移与 schema 守卫：`Migration9To10SqlTest` + `SchemaDeltaTest` 扩到 v10

### 0.4.1（2026-10-31）

- 新增**「下次响铃」桌面小组件**：显示下一次响铃时间与倒计时，点击直达 App
- 小组件在每次重排排期后自动刷新；系统侧每 30 分钟兜底刷新一次
- 12 小时制下时间会带「上午/下午」；没有开启的闹钟时显示引导文案

### 0.4.0（2026-10-31）

功能版本（不改数据库结构）。

- **跳过下一次**：主界面「下次响铃」卡下方新增按钮，只跳过这一条触发点，之后的照常
- **今天临时静音**：设置页一键开启，今天的闹钟全部跳过一次，明天自动恢复
- **响铃历史**：设置页 →「响铃历史」，按天列出最近 7 天的「已处理 / 响过未处理 / 漏响」，
  顶部显示三态计数（数据来自 0.3.0 的响铃事件表）
- 跳过与静音用本地存储实现，不需要数据库迁移；调度侧新增 `SkipPolicy` 纯逻辑（含防跑飞上限）

### 0.3.0（2026-10-31）

**数据与可靠性底座版本。数据库升级到 v9（只新增响铃事件表，不动既有表）。**

- 新增 `ring_events` 响铃事件表：记录「本该响的时间 / 是否真的响了 / 用户是否处理」，
  漏响判定从启发式时间戳换成精确事件（含「响铃服务启动失败」这种以前完全检测不到的情况）
- 响铃事件只保留最近 7 天，随重排顺带清理
- 导入快照升级到 v2：把「安排」与「安排类型」也纳入，撤销后可完整恢复；老 v1 快照仍可读
- 新增**单文件备份导出 / 导入**（设置页 →「导出备份 / 导入备份」）：
  备份包含设置、周期闹钟、按日期闹钟、安排类型、安排、假期与稍后提醒；
  导入是「先校验、再整体事务替换、最后重排」，文件有问题时数据库保持原样
- 迁移安全守卫：新增 `SchemaDeltaTest`，直接比对导出版本 JSON，断言「新版本不删表、既有表定义不变」
- 漏响合并逻辑抽成 `MissedAlarmMergePolicy` 纯函数并补 5 个单测
- 说明：本次没有实现「v1~v3 自动迁移链」与「2027 年法定节假日数据」——前者按上面的策略用备份兜底，
  后者要等国务院公布 2027 年放假安排后再补数据

### 0.2.9（2026-10-31）

- 响铃满 15 分钟上限自动停止时，发一条「闹钟未被处理」通知，不再静默消失
- 响铃服务改用 `stopSelf(startId)`，不会误停紧接着的新一次响铃
- 响铃页竞态兜底：服务在页面订阅前就已停止时，1.2 秒后自动退出
- 没有精确闹钟权限时不再反复对账重排（只记日志）；设置页新增「排期诊断」，显示最近一次对账结果
- 启动主题统一到主界面 / 设置 / 导入三个页面，强制深色时都不再闪白
- 主界面计时只在前台运行，退到后台不再空转
- 撤销状态移到 ViewModel：转屏或页面重建后 Snackbar 仍会出现，撤销机会不丢
- 导入周课表的「切换为每周」改为显式确认（不再由 ViewModel 自动代填），未确认时第 8 天以后条目会被跳过
- 下一次响铃跨天显示改为「N 天 M 小时」，不再出现「47 小时」跳到「2 天」的怪数字
- 文案：设置页「重复间隔」改为「稍后提醒间隔」；空态补充过期提示
- 新装标记改为「注入成功后再写」；单测去掉对运行日期的依赖

### 0.2.8（2026-10-31）

- **导入周课表不再丢安排**：不再删除第 8 天以后的 `day_plans`，改为「保留数据、排期时按周期过滤」；切回自定义周期后原样恢复
- **漏响提醒降噪**：响铃留痕从单个时间戳改为最近 24 小时的时间点列表；稍后提醒、同一天多条闹钟、改系统时间都不再误报
- 按日期闹钟的漏响改为直接用自己的日期算触发点（跨天的日期闹钟不再漏报）
- 修改系统时间 / 时区时只重排、不做漏响审计（避免时间轴失真导致的误报）
- 对账补「系统里一个闹钟都不剩」的分支：立即重排自愈
- 前台化失败的降级通知改用独立渠道并检查通知权限；通知 id 分区修正
- 清理无调用方的死代码；README 数据库版本修正为 v8

### 0.2.7（2026-10-29）

- 开关统一配色：浅色主题未选中轨道从 ≈1.36:1 提到 ≥3:1，状态一眼可辨
- 启动主题按 App 主题选择（`Theme.CycleAlarm.OpaqueDark`）：系统浅色 + App 强制深色时不再闪白

### 0.2.6（2026-10-29）

- 按日期闹钟区分「已过期」与「假期静音」：假期静音不再被误标为过期
- 卡片点击补充无障碍语义（TalkBack 会读出「查看或修改这一天的安排」）
- 首屏顺序调整：假期模式卡移到循环周期与按日期闹钟之后，今天与下次响铃更靠前

### 0.2.5（2026-10-29）

- 删除「某天的安排」支持 5 秒撤销（Snackbar），撤销后恢复原安排并重排
- 删除「安排类型」支持 5 秒撤销，连带被清掉的各天安排一并恢复
- 连续删除时后一条提示立即替换前一条，不再排队等待；提示带条目名
- 移除从未触发的删除安排确认框死代码
- 下次响铃倒计时支持 TalkBack 播报（liveRegion，不打断当前朗读）

### 0.2.4（2026-10-29）

- 撤销链重构：导入快照保留 24 小时（离开导入页不再删除）；快照损坏时自动清除并提示，不再永久卡死撤销
- 撤销只取消「导入后新增」的闹钟排期，不再连带清掉其它闹钟的稍后提醒
- 数据库 v8（纯数据回填，不改表结构）：恢复历史上被「关闭假期模式」抹掉的安排闹钟假期静音；老库升级后 `plansSeeded` 置 1，杜绝误注入默认计划
- 默认计划注入上限收敛到 6 天；新增「新装标记」，用户把闹钟删光也不会被当成新装重新注入
- 权限引导改为真实状态：电池优化 / 响铃通知渠道 / 全屏提醒（Android 14+）可正确显示已授权，返回页面自动刷新
- 自启动跳转不再用 `resolveActivity` 预检（Android 11+ 会误判），失败时退回应用详情并提示手动路径；补充 `<queries>` 与 ColorOS 12+ / 荣耀组件
- 下次响铃卡：超过 48 小时按「N 天」显示；每周模式来源标签显示「周X」、每天模式显示「每天」；12 小时制补上午/下午

### 0.2.3（2026-10-29）

- 排期对账：重排后与系统 `nextAlarmClock` 比对，不一致立即重建并记录
- 漏响检测：设备关机 / 被强杀跨过闹钟时间后，会收到「错过闹钟」提醒（走独立通知渠道）
- 兜底通知改为独立渠道并检查通知权限，带「立即重排」按钮；排期失败也会通知
- 稍后提醒：响铃服务成功后才消费记录，停止时同步取消排期，恢复前校验原闹钟仍在
- 重排加 8 秒超时保护，协程取消不再被吞
- `requestCode` 命名空间加显式断言；补 `AlarmScheduler` 多日循环测试

### 0.2.2（2026-10-29）

- 修复响铃链路的崩溃风险：前台服务被 ROM 拒绝时不再崩溃，降级为普通通知并继续响铃
- 「一直响」加 15 分钟硬上限：通知被拒时也不会无限响到只能强杀进程
- 试听与真实响铃隔离：试听时点「稍后 / 停止」不再污染真实 snooze 记录
- 响铃页支持返回键停止、屏幕常亮、跟随服务退出；连续两个闹钟不再串数据
- 点卡片可直接换「安排」类型，不必先删除变「未安排」再重选
- 周课表导入：写入层加「已确认」门禁；切每周时同步清理 `day_plans`，杜绝幽灵闹钟

### 0.2.1（2026-10-27）

- 提高正文说明文字对比度，禁用态改用明确文字表达。
- 12/24 小时制覆盖类型管理、导入预览与平台时间选择器。
- 补齐深色启动主题和深色平台时间选择器。
- 对话框与导入编辑状态支持旋转恢复，Flow 改为生命周期感知收集。
- 补齐 TalkBack 按钮角色、开关状态和日卡语义。
- 手动闹钟、假期、按日期闹钟支持 5 秒撤销。

### 0.2.0（2026-10-27）

- 首页新增「下次响铃」卡。
- 今天卡片高亮，并支持跨天自动刷新。
- 假期卡默认折叠，减少首屏占用。

### 0.1.0（2026-10-27）

- 导入改为事务化写入，并持久化最近一次导入快照。
- snooze 落库，重启设备后可重建未到期的稍后提醒。
- 修复假期静音标记被总开关永久清除的问题。
- 编辑由安排生成的闹钟后会脱离自动同步。
- 数据库升级到 v7，新增 snoozes 与 import_snapshots 表。

### 0.0.8（2026-10-27）

- 响铃失败不再打断后续排期。
- 升级不再清空既有闹钟。
- 状态栏时钟图标进入主界面。

### 0.0.7（2026-10-27）

- 设置从弹窗改为**独立页面**（`ui/settings/`）：循环 / 显示 / 响铃 / 系统时间 / 关于五块卡片，逐项点选即时生效；
  仅「周期天数」「今天对齐」需要点确定，缩短天数会二次确认。
- 12 小时制卡片显示改为 **`7:30` + 副标题「上午 · 上课」**，中间列恢复固定 80dp，所有行中心线对齐。
- 导入页文案：图片识别改为「图片识别暂不支持」，并加一行引导说明。
- 设置页新增「关于」显示版本号（读取 PackageManager，不依赖 BuildConfig）。

### 0.0.6（2026-10-27，正式版）

- 「添加闹钟」改为真正新增一条手动闹钟（选天后直接进入编辑，默认 07:00；新建时不显示「删除」）。
- 设置新增「响铃时长」（30 秒 / 1 / 2 / 3 / 5 / 10 分钟 / 一直响）与「重复间隔」（5–30 分钟），选择即生效。
- 设置新增「时间显示方式」：24 小时制 / 12 小时制（主界面卡片、按日期闹钟、响铃通知、时间选择器全部跟随）。
- 设置新增「系统时间」只读区：当前时间、时区、自动设置时间/时区状态，并可跳转系统日期时间设置（App 不修改系统时间）。
- 卡片细节：时间与副标题居中并统一中轴线；非响铃状态显示「未安排 / 休息 / 点此设置」；开关语义改为「今天会不会响」。
- 「今天是第 N 天」固定显示在列表上方（不随滚动消失），18sp Bold 居中。

### 0.0.5（2026-10-27）

- 按设计稿统一视觉：浅灰蓝底 + 白色 24dp 圆角卡片 + 深青绿主色 `#038C85` + 超大时间数字 + 底部胶囊「添加闹钟」。
- 新增 `ui/theme/Color.kt`（浅色 9 + 深色 9 个令牌 + ExtraColors）、`ui/theme/Type.kt`（全局字号）、`Shapes`（卡片 24dp / 对话框 28dp）。
- 主界面改为「每天一张卡」：第 N 天 / 30sp 时间 / 副标题（安排名或休息）/ 右侧开关；手动闹钟作为卡片内次级条目；未安排显示「—」。
- 时间编辑对话框改为自建 `ScrimDialog` + Material3 `TimePicker` + 54sp Navy 大字 + 胶囊「保存」+ 红色「删除」。
- 系统栏：`MainActivity` / `ImportActivity` 各 1 行 `enableEdgeToEdge()`；状态栏图标深浅由 `CycleAlarmTheme` 按 App 主题设置。
- 响铃页保持深色底，仅把按钮改为胶囊 + 主色/危险色。

### 0.0.4（2026-10-27）

- 新增「循环安排」：每个周期日挂一个安排类型（上课 / 自习 / 休息），类型可自定义增删改、调顺序。
- 改安排自动增删该天闹钟：上课默认 07:30、自习默认 08:30、休息不响铃；同类型可被多天使用。
- 数据库升到 v6：新增 `activity_types`、`day_plans` 两张表和 `alarms.planGenerated`、`settings.plansSeeded` 两列，
  全部走 `MIGRATION_5_6`，无破坏性迁移。
- 首次升级按新规则重建：第 1..N-1 天 = 上课 07:30，第 N 天 = 休息（`date_alarms` 按日期闹钟保留）。

### 0.0.3（2026-10-26）

- 新增「从课表 / 排班表导入闹钟」：支持 Excel(.xlsx) 与 CSV，导入前有可编辑预览。
- 支持两种表格形态：**周课表（星期 × 时间）** 与 **按日期排班表（日期 + 课程）**。
- 新增 `date_alarms` 表（Room v5），并补充 **4→5 真迁移**，升级不再清空已有闹钟。
- 按日期一次性闹钟同样支持假期静音、单条启停、编辑与删除。

### 0.0.2（2026-08-20）

- 厂商识别 + 权限引导升级：自动识别 ColorOS / HyperOS / OriginOS / MagicOS 等 ROM，
  在首次引导页显示对应的自启动、电池耗电、后台弹出界面等设置指引。

### 1.0.1（2026-08-19，早期内部测试版；版本号后统一为 0.0.x）

1. 发现了些已知的问题，修复了些已知的 bug。
2. 探索了宇宙的边界。

实际改动：修复 Android 14/15 精确闹钟权限被拒导致的启动闪退（`USE_EXACT_ALARM` + 排期降级兜底）；
假期静音开关显示为"假期静音：开 / 关"；新增主题设置（跟随系统 / 浅色 / 深色）。

---

## 功能与界面

- 循环方式确定后**天数固定**，只能在第 1..N 天（或周一..周日）里添加闹钟，不能随意扩展天数
- 主界面「每天一张卡」：左侧第 N 天，中间 30sp 时间 + 副标题（安排名 / 休息 / 未安排），右侧开关决定"今天会不会响"
- 每个周期日挂一个「安排」（上课 · 07:30 / 休息 / 未安排）；点卡片改这一天的安排时间，点卡片内「+」新增一条独立手动闹钟
- 手动闹钟作为卡片内次级条目，可单独编辑时间 / 备注 / 启停 / 假期静音，也可删除
- 底部固定胶囊「添加闹钟」：选任意一天后新建一条手动闹钟（默认 07:00），与安排互不影响
- 时间选择：安排时间用 Material3 `TimePicker` 表盘；手动闹钟沿用系统时间选择器
- 顶部固定一行「今天是第 N 天」（每周模式为「今天是 周X」），不随列表滚动
- 右上角「设置」是独立页面：循环（方式 / 天数 / 今天对齐）、显示（语言 / 主题 / 12 或 24 小时制）、
  响铃（响铃时长 / 重复间隔）、系统时间（只读 + 跳转系统设置）、关于
- 假期卡片：假期模式总开关；「导入法定节假日」一键加入内置的官方放假安排（自动跳过已过去的日期）；
  「＋自定义假期」添加任意区间；每段假期可单独开关、编辑、删除
- 首次启动按「第 1..N-1 天 = 上课 07:30、第 N 天 = 休息」初始化安排，并自动导入还没过去的法定节假日
- 右上角「从课表导入」：选 Excel/CSV → 解析 → 预览修正 → 写入闹钟；支持周课表与按日期排班表
- 顶栏「安排」图标打开类型管理：增删改类型、调顺序、显示使用天数；改时间会询问是否同步已安排的日子
- 首次启动自动弹出关键权限引导；右上角"i"可随时重新打开

## 技术栈与版本

| 组件 | 版本 |
|---|---|
| Kotlin / Compose | 2.0.21 / BOM 2024.10.01（Compose 1.7 + Material 3，`kotlin.plugin.compose` 编译器插件） |
| AGP / Gradle | 8.9.1 / 8.11.1 |
| Room（KSP） | 2.6.1（`ksp.useKSP2=false`，KSP 2.0.21-1.0.28） |
| WorkManager | 2.9.1 |
| JVM target | 17 |
| minSdk / targetSdk / compileSdk | 26 / 36 / 36 |

> 版本说明：targetSdk 36 对应 Android 16；该组合需要 Android Studio Ladybug 及以上。
> 单元测试 342 个（JUnit4 + Robolectric 4.14.1 + `room-testing`），`lint` 0 error（direct + play 双 flavor）。

## 工程结构

```
CycleAlarm/
├── app/
│   ├── schemas/                        # Room 导出的 schema（debug/test 当迁移测试数据用）
│   ├── src/main/java/com/cyclealarm/app/
│   │   ├── CycleAlarmApp.kt            # Application：通知渠道初始化
│   │   ├── MainActivity.kt             # 入口：守护服务、每日兜底、前台重排
│   │   ├── core/                       # 纯逻辑层（可单测，不依赖 Android 界面）
│   │   │   ├── AlarmScheduler.kt       # 排期 + setAlarmClock + 唯一 PendingIntent
│   │   │   ├── AlarmResyncHelper.kt    # 重建全部排期 + 对账
│   │   │   ├── ReconcilePolicy.kt      # 对账决策（缺/空/偏晚/历史）
│   │   │   ├── SkipPolicy.kt           # 「跳过下一次」
│   │   │   ├── RingOptionPolicy.kt     # 铃声 / 振动 / 渐强
│   │   │   ├── PreAlertPolicy.kt       # 提前提醒时间计算
│   │   │   ├── DayPlanSync.kt          # 安排 → 闹钟的差异计算
│   │   │   ├── DatabaseSelfCheck.kt    # 库结构自检
│   │   │   ├── LocalizedFailure.kt     # 数据层错误码 + uiMessage()
│   │   │   ├── AppLanguage.kt          # 应用内语言（跟随系统/中/英）
│   │   │   ├── DisplayPrefs.kt         # 12/24 小时制与时间格式化
│   │   │   ├── RingPrefs.kt            # 响铃时长 / 稍后提醒间隔
│   │   │   ├── NotificationChannels.kt # 守护 / 响铃 / 异常 三个通知渠道
│   │   │   ├── RomHelper.kt            # 国产 ROM 识别 + 设置路径指引
│   │   │   ├── PermissionHelper.kt     # 权限跳转
│   │   │   └── RingtonePlayer.kt / VibratorUtil.kt
│   │   ├── data/                       # Room：数据库 / 迁移 / 备份编解码 / 节假日数据
│   │   ├── importer/                   # 纯 JVM 解析层：xlsx / csv / 时间归一化 / 结构探测
│   │   ├── ui/
│   │   │   ├── MainScreen.kt           # 主脚手架（状态 / 对话框调度 / 列表）
│   │   │   ├── NextAlarmCard.kt        # 下次响铃卡
│   │   │   ├── CycleInfoCard.kt        # 循环周期卡
│   │   │   ├── DayPlanCard.kt          # 每日卡片 + 手动闹钟行
│   │   │   ├── HolidayCard.kt          # 假期模式卡
│   │   │   ├── HolidayDialogs.kt       # 假期编辑 / 日期选择
│   │   │   ├── EditAlarmDialog.kt      # 闹钟编辑（时间/铃声/振动/渐强/提前提醒）
│   │   │   ├── DateAlarmSection.kt     # 按日期闹钟区
│   │   │   ├── PermissionGuide.kt      # 权限引导
│   │   │   ├── DateUtils.kt            # 日期格式化 + 共享 weekdayRes
│   │   │   ├── theme/                  # Color（设计令牌）/ Type / Theme
│   │   │   ├── components/             # CycleCard / PillButton / ScrimDialog
│   │   │   ├── import/                 # 导入流程 UI（选择 → 预览 → 选项 → 写入）
│   │   │   ├── plan/                   # 安排类型管理 / 选择 / 单日改时间
│   │   │   ├── settings/               # 设置页（循环 / 显示 / 响铃 / 系统时间 / 关于）
│   │   │   ├── history/                # 响铃历史
│   │   │   └── ring/                   # 全屏响铃页
│   │   ├── receiver/                   # AlarmReceiver / BootReceiver
│   │   ├── service/                    # AlarmGuardService / RingService
│   │   ├── widget/                     # 桌面小组件（下次响铃）
│   │   └── viewmodel/                  # AlarmViewModel / ImportViewModel
│   ├── src/main/res/values/            # 中文资源（默认）
│   ├── src/main/res/values-en/         # 英文资源
│   └── src/test/                       # JUnit4 + Robolectric：迁移 / 策略 / i18n 断言
├── docs/                               # 设计与可靠性文档、截图
├── tools/
│   ├── change-signing-password.ps1     # 更换签名密码（不改密钥、指纹不变）
│   └── README-signing.md               # 签名与备份说明
├── .github/workflows/android.yml       # CI：JDK17 + platform36 + 单测 + lint + assemble
├── keystore.properties.example
├── LICENSE                             # Apache-2.0
└── gradle/wrapper/                     # Gradle Wrapper 8.11.1
```

## 相关文档

- [docs/](docs/)：设计令牌、版本里程碑与截图索引
- [tools/README-signing.md](tools/README-signing.md)：签名密钥保管与换密码流程

## 构建要求

- **JDK 17**
- **Android Studio Ladybug（2024.2）或更高版本**（AGP 8.9.1 / Gradle 8.11.1）
- **Android SDK Platform 36**（targetSdk 36）与 **Build-Tools 35.0.0**；CI 会在 runner 里自动安装

命令行验证与构建：

```powershell
.\gradlew.bat :app:compileDirectDebugKotlin
.\gradlew.bat testDirectDebugUnitTest   # 342 个 JVM/Robolectric 单测（直装包变体）
.\gradlew.bat lintDirectDebug          # 应为 0 error
.\gradlew.bat connectedDirectDebugAndroidTest  # 真机/模拟器冒烟（需要已连接的设备）

# 两个发布变体：
#   direct = 个人自用（含常驻保活服务）
#   play   = 上架包（manifest 里删除 AlarmGuardService）
.\gradlew.bat assembleDirectRelease
.\gradlew.bat assemblePlayRelease
.\gradlew.bat assembleDebug
.\gradlew.bat assembleDirectRelease    # 需要 keystore.properties，见下节
```

Release 签名与正式 APK 的生成方式见下方「打包发布（正式签名 APK）」章节；
更换签名密码见 [tools/README-signing.md](tools/README-signing.md)（换密码不改签名指纹，可直接覆盖升级）

## 快速开始

1. Android Studio（Ladybug 2024.2.1 及以上）→ Open → 选择本目录
2. 首次同步会自动下载 Gradle 8.11.1 与依赖（国内镜像，需要网络）
3. 直接 Run 到手机（Debug 即可，Release 签名见下文）

如果系统提示 Gradle Wrapper 缺失，直接选择使用现有 `gradle/wrapper/` 即可；也可在命令行 `gradlew.bat assembleDebug` 构建。

## 核心实现说明

### 1. N 天循环的对齐与排期

- 数据库 `settings` 表保存 `cycleType`（DAILY / WEEKLY / CUSTOM）、`cycleLength`（N）和 `cycleStartEpochDay`（锚点）
- DAILY：长度固定 1；WEEKLY：长度固定 7 且锚点自动设为本周一；CUSTOM：N 天（1..30）可调
- 缩短天数会删除末尾天的全部闹钟；切换后天数固定，只能在固定天数里添加闹钟
- 周期第 `dayIndex` 天对应真实日期：`anchor + dayIndex + k*N`
- 排期时从今天起逐日查找：日期与 `dayIndex` 匹配、且不在"假期静音"区间内的第一个时间点，即下一次触发
- 因此只需要在设置变化、响铃之后、开机、回到前台、每天定时时调用 `rescheduleAll()` 重建排期，无需"计算下个周期"之类的复杂状态机

### 2. 假期模式

- `holidays` 表保存**多段假期**，每行一段：`startEpochDay / endEpochDay / enabled / label`
- 三级开关：
  - **假期模式总开关**（settings.holidayModeEnabled）：一键关闭全部假期段
  - **每段假期开关**：只影响该段（如"国庆 2026"）
  - **每条闹钟的 `mutedDuringHoliday`**：只影响这一条闹钟是否在假期静音
  - 关闭总开关只会暂时停用假期静音，不会清除每条闹钟自己的"假期静音"标记；重新开启后按原标记恢复
  - 全部静默：开启假期模式（默认每条闹钟都勾选"假期静音"）
  - 仅部分静默：在编辑页取消某些天的"假期静音"，这些天假期照常响
- **法定节假日**：`ChinaHolidaysProvider` 内置官方公布数据（2025：国办发明电〔2024〕16 号；2026：国办发明电〔2025〕7 号）。
  点"导入法定节假日"时会**自动过滤已经结束的假期**，只导入当前及未来的；再次导入同名假期只更新日期、保留你的开关状态。
  新一年放假安排公布后（通常 11 月底前后），在 `ChinaHolidaysProvider.kt` 里追加一条即可。
- "自动恢复"不需要单独定时任务：排期算法自动跳过假期内的静音日期，找到假期结束后的第一个匹配周期日

### 3. AlarmManager 与唯一 PendingIntent

- 每条闹钟使用数据库行 `id` 作为 `PendingIntent` 的 `requestCode`，互不覆盖
- 使用 `setAlarmClock(AlarmClockInfo, operation)`：系统按最高优先级处理，状态栏显示闹钟图标，锁屏也能触发
- 若用户收回"精确闹钟"权限或系统未授予，排期会降级为 `set(RTC_WAKEUP)`（非精确闹钟），并记录日志，不会崩溃
- 响铃后立即为同一条闹钟计算并设置下一次触发，形成循环
- `BootReceiver` 处理 `BOOT_COMPLETED / MY_PACKAGE_REPLACED / TIME_SET / TIMEZONE_CHANGED / NEXT_ALARM_CLOCK_CHANGED`，开机后重建

### 4. 响铃链路（前台服务，不走 WorkManager）

1. `AlarmManager` 触发 `AlarmReceiver`
2. `AlarmReceiver` 直接 `startForegroundService()` 拉起 `RingService`
3. `RingService` 立即 `startForeground()` 显示高优先级通知（带全屏 Intent），循环播放铃声 + 振动
4. 用户在响铃页点"停止"，或通知栏"停止"按钮 → `stopService()` → `onDestroy` 中释放铃声/振动
5. "稍后提醒"用独立 requestCode 的 `setExactAndAllowWhileIdle` 安排一次性闹钟

> 为什么不用 WorkManager 响铃：Android 12+ 禁止应用在后台启动前台服务，
> 闹钟触发时应用往往在后台，WorkManager 的响铃 Worker 会被系统拒绝而静默失败。
> 精确闹钟触发的前台服务有系统豁免，所以由 `AlarmReceiver` 直接拉起前台服务最可靠。

### 5. 常驻前台服务

- `AlarmGuardService` 启动即显示"闹钟守护"持续通知，`START_STICKY`，系统重启后由 `BootReceiver` 拉起
- Android 14+ 使用 `specialUse` 前台服务类型并声明 `FOREGROUND_SERVICE_SPECIAL_USE`
- 这是个人自用 / 侧载场景的常规做法；若上架 Google Play，需要在该服务描述中写明用途并过审

### 6. 课表 / 排班表导入

- 入口：主界面右上角「从课表导入」（SAF 选文件，不需要存储权限）
- 解析层 `importer/` 是**纯 JVM**（`java.util.zip` + SAX 解析 xlsx；CSV 支持 UTF-8 / GBK），可单测、不依赖 POI
- 两种表格都支持：
  - 周课表 / 周排班（星期 × 时间）→ 切到 WEEKLY，锚点对齐本周一
  - 按日期排班（日期 + 课程，如教务系统导出的"第N天/日期/星期/课程"表）→ 写入 `date_alarms` 一次性闹钟
- 识别结果**一律先进预览页**（可改时间/星期/标题、删行、全选），确认后才写库；覆盖模式二次确认 + 30 秒撤销
- 「休息 / 放假 / 无课」行自动跳过；「自习」行按默认时间生成（导入页可改）；单双周/具体周次只提示不猜
- HTML 伪装的 .xls、损坏文件、无时间列：给中文提示，不崩溃、不写库
- 按日期闹钟使用独立的 PendingIntent 命名空间（`DATE_REQUEST_BASE + id`），不会与周期闹钟互相覆盖；
  单项支持启停/编辑/删除，日期过去后会在重排时自动清理

### 7. 循环安排（安排 → 闹钟）

- 两张表：`activity_types`（上课/自习/休息，含默认时间与是否响铃）、`day_plans`（每个周期日一个安排，`dayIndex` 为主键）
- `DayPlanSync.diff(plans, types, alarms)` 是**纯函数**：只吃内存数据，吐出 `Insert / Update / Delete` 操作列表，可单测
- 规则：`plan.enabled && type.rings` 才需要闹钟；时间用 plan 自己的时间、label 用类型名；
  `planGenerated=false` 的手动/导入闹钟一律不动，但当天已有同分钟手动闹钟时安排闹钟不生成（已存在则删除）
- 落库由 `DayPlanAlarmSync.apply()` 完成（取消旧排期 → 写库 → 全量重排）
- 同步触发点：改安排 / 清空安排 / 停用安排 / 单日改时间 / 类型增删改 / 周期变短 / 覆盖导入 / 撤销导入 /
  手动闹钟增删改（保证删掉手动闹钟后安排闹钟能自动补回）
- `settings.plansSeeded` 是一次性 seed 标记：只有为 false 时才「清空旧闹钟 + 建默认计划」，先置 true 再动数据，
  避免"全部未安排"被二次清零

## 国产 ROM（ColorOS / HyperOS 等）适配

Manifest 已声明：

- `SCHEDULE_EXACT_ALARM`（精确闹钟）
- `POST_NOTIFICATIONS`（Android 13+ 通知）
- `RECEIVE_BOOT_COMPLETED` / `VIBRATE` / `WAKE_LOCK`
- `FOREGROUND_SERVICE` + `FOREGROUND_SERVICE_SPECIAL_USE`
- `USE_FULL_SCREEN_INTENT`（锁屏全屏响铃）
- `REQUEST_IGNORE_BATTERY_OPTIMIZATIONS` / `SYSTEM_ALERT_WINDOW`

首次启动的引导页会逐个跳转系统设置，另外建议手动确认：

1. **自启动**：设置 → 应用管理 → 循环闹钟 → 自启动管理 → 允许
2. **电池**：设置 → 电池 → 耗电管理 → 允许完全后台行为；电池优化选"不优化"
3. **通知/全屏提醒**：通知管理里打开"横幅、锁屏显示、全屏提醒"
4. **最近任务锁定**：在多任务界面下拉本应用卡片，出现锁图标
5. 打开应用后允许"闹钟守护"通知保持显示（不要手动清除或关渠道）

## 打包发布（正式签名 APK）

### 方式 A：Android Studio 向导（推荐，符合你描述的流程）

1. Build → Generate Signed Bundle / APK → 选 **APK**
2. 第一次打包点 **Create new...** 新建密钥库：
   - 保存位置建议放到项目外的安全目录，例如 `C:\secure\cycle_alarm.jks`
   - 填写 Key store password / Key alias / Key password 并**牢记**
   - 有效期建议 25 年以上
3. 勾选签名方案 **V1（JAR Signature）** 和 **V2（APK Signature Scheme v2）**
4. Build Variants 选 `release`，Finish 后在 `app/build/outputs/apk/release/` 得到正式 APK

> 注意：minSdk 26 时 AGP 默认只打 V2，Android 7.0+ 完全够用；勾选 V1 是为了兼容性冗余，本项目构建脚本里也已显式 `enableV1Signing = true / enableV2Signing = true`。

### 方式 B：命令行（Gradle 自动签名）

1. 首次：运行 `tools\create_keystore.ps1`（或手动 keytool）生成 `.jks` 与 `keystore.properties`
2. 之后每次发布：

```bat
gradlew.bat assembleRelease
```

3. 产物在 `app\build\outputs\apk\release\app-release.apk`，已按 V1+V2 签名

### 口令与变体（CI / 上架用）

- 口令可放环境变量，优先于 `keystore.properties`：

```powershell
$env:CYCLEALARM_STORE_PASSWORD = "..."
$env:CYCLEALARM_KEY_PASSWORD   = "..."
.\gradlew.bat assembleRelease
```

- **上架包（play flavor）在 manifest 层面删除常驻 `AlarmGuardService`**，不只是默认值：

```powershell
.\gradlew.bat assemblePlayRelease   # 产物 apk/play/release/app-play-release.apk
# 可用合并 manifest 自查：
#   find app/build/intermediates -path '*play*' -name AndroidManifest.xml
```

- `debug` 构建使用独立包名 `com.cyclealarm.app.debug`，可与正式签名包在同一台设备共存，
  便于在已安装正式版的手机上直接跑 instrumentation 冒烟

### 更换签名密码（不改密钥）

仓库自带脚本 [tools/change-signing-password.ps1](tools/change-signing-password.ps1)，详见
[tools/README-signing.md](tools/README-signing.md)。要点：

```powershell
powershell -ExecutionPolicy Bypass -File .\tools\change-signing-password.ps1
```

- 隐藏输入新密码（不回显、不落盘）
- 自动备份旧密钥为 `<storeFile>.bak-<时间戳>`
- 提示：脚本写 `keystore.properties` 时**必须是无 BOM 的 UTF-8**，否则 Gradle 会把首行键读成
  `\uFEFFstoreFile`，报 `storeFile must not be null`（脚本已处理）

### 密钥库（.jks）的创建与保管（重要）

- **丢失 = 无法升级**：同一应用后续更新必须用同一把签名；换密钥后系统会拒绝覆盖安装，只能卸载重装、数据全丢
- **泄露 = 安全风险**：任何人拿到 .jks 和密码都能伪装发布你的应用
- 建议：
  - 存到项目之外的安全位置（加密盘/密码管理器），不要放仓库
  - 密码用密码管理器记录；`keystore.properties` 已被 `.gitignore` 排除
  - **至少做一份异地备份**：把 `.jks` 与 `keystore.properties` 一起复制到 U 盘/加密云盘；
    `keystore.properties` 含密码明文，备份介质需自己加密
  - 有效期设 25 年以上（本脚本默认 100 年）
  - 换密码用 `tools/change-signing-password.ps1`（签名指纹不变，已安装版本可正常覆盖升级）
- Debug 签名与 release 签名互不通用；真机长期自用请务必使用正式密钥

## 常见问题排查

| 现象 | 处理 |
|---|---|
| 闹钟不响 | 检查通知权限、精确闹钟权限、电池优化白名单、自启动；确认"闹钟守护"通知还在 |
| 锁屏不弹响铃界面 | ColorOS 通知设置中打开"锁屏显示/全屏提醒"；确认 `USE_FULL_SCREEN_INTENT` 未被系统回收 |
| 重启后闹钟失效 | 检查自启动是否允许；`BootReceiver` 依赖该权限接收 `BOOT_COMPLETED` |
| 应用被后台清理 | 最近任务锁定应用、允许自启动、加入电池白名单；守护服务会尽力重启 |
| 改了日期/时区后不准 | 应用每次回前台、每天零点后都会自动重排 |

## 已知限制与后续建议

- 铃声：每条闹钟可选系统铃声（编辑页「铃声」行）；失效的铃声 URI 会在选择时提示，响铃时回退系统默认
- 「图片识别」暂不支持：为避免引入联网与 API Key，课表 / 排班表请用 Excel(.xlsx) 或 CSV 导入
- `allowBackup=false`：不参与系统 / Google 云备份与换机迁移（0.6.11 起）。换机请用设置页的
  「导出/导入备份」，或开启「备份到系统下载目录」拿回明文副本；恢复后周期锚点按原绝对日期保留，
  「今天是第几天」可能变化，必要时在设置里重新「今天对齐」
- 数据库当前为 v11（`alarms` / `date_alarms` / `activity_types` / `day_plans` / `holidays` / `settings`
  / `snoozes` / `import_snapshots` / `ring_events`）；已提供 4→5→6→7→8→9→10→11 迁移链，从 v4 起升级不会清空数据；
- **迁移链策略**：不提供 v1~v3 的自动迁移（那是早期内部构建）。若你从极老版本升级，
  请先升级到 0.2.x 再升级到 0.3.x；任何情况下都可以用设置页的「导出/导入备份」把数据带走；
  低于 v4 的极旧测试版缺迁移，会直接报错而不是静默清空
- 法定节假日目前内置 2025/2026 两年；2027 年通知发布后需在代码里追加数据并重新打包（也可临时用"＋自定义假期"手动添加）
- 中英双语只覆盖界面文案：**识别关键词**（如「周一 / 第1-2节 / 单双周 / 休息」）刻意保留中文，用于匹配中文课表；
  闹钟备注是用户数据，切换语言不会改写已保存的备注
- 签名密钥只保存在本机（`keystore.properties` + `.jks`，均已 gitignore）；换密码可用 `tools/change-signing-password.ps1`，
  但**密钥本身务必单独备份**——密钥丢失将无法覆盖更新老版本
- `play` 包不含常驻保活服务（`AlarmGuardService` 已移入 `src/direct`，play 设置页也不显示该开关）；
  响铃前台服务 `RingService` 两个 flavor 都有
- 若上架 Google Play：`specialUse` 前台服务与 `SCHEDULE_EXACT_ALARM` 需要按政策填写用途声明

## 免责声明

闹钟可能因设备厂商的 ROM、系统省电策略、权限被回收、后台限制或其他系统异常而延迟或不响。请勿将本应用用于医疗、航班、考试入场、消防、安防等任何对时间准确性有强制要求或可能造成人身、财产损失的关键场景。使用前请在自己的设备上测试响铃、重启恢复和长期后台运行。

## License

本项目基于 [Apache License 2.0](LICENSE) 开源。
