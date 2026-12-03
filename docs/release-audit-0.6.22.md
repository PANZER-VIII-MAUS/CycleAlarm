# 发版审核记录 · 0.6.22

> 审核对象 `v0.6.22`（versionCode 50）。审核时间 2026-12-03。
> 本版修复 0.6.21 发布后复审发现的 R1 高危回归：XXE 解析器无容错 `setFeature` 在真机导致所有 xlsx 导入失败。

## 0. 改动卡片

| 项 | 内容 |
| --- | --- |
| 版本号 / versionCode | 0.6.22 / 50 |
| 目标 | XmlSecureParser 跨平台 fail-closed（EntityResolver + LexicalHandler 兜底守卫）；新增真机 instrumented 测试堵 JVM/设备差异盲区 |
| 非目标 | 不改 DB / Manifest 结构 / 签名 / 排期逻辑 / 导入 UI |
| 验收条件 | ①真机能正常解析最小 xlsx ②带 DOCTYPE 的 xlsx 在真机被拒绝 ③桌面 JVM 行为不回归（4 例 XML 单测）④双 flavor 全量单测 0 失败 |
| 是否碰过 DB/Manifest/签名 | 均未变 |

## 1. 门禁

| 门禁 | 状态 | 证据 |
| --- | --- | --- |
| 需求与验收 | 通过 | JVM：XmlSecureParserTest 4 例（DOCTYPE/外部 DTD 拒绝、普通 XML 与内置实体通过）；单测 368 → 370 |
| 构建与 CI | 通过 | direct/play 各 **370** 单测 0 失败；双 lint 0 error；play AAB（3.8MB）+ direct APK（1.9MB）构建通过 |
| 设备验证 | 通过 | 真机（PHZ110 / ColorOS 16）instrumented `XlsxImportDeviceTest` **2/2**：最小 xlsx 解析成功、带 DOCTYPE 的恶意 xlsx 被拒绝 |
| 安全 | 通过 | fail-closed 语义保留且跨平台：Android SAX 外部获取必经 EntityResolver（拒绝一切外部资源），DOCTYPE 由 LexicalHandler 兜底拒绝 |

## 2. 修复说明（R1 根因）

0.6.21 把 XXE 防护改为 fail-closed 时，对 4 个 SAX 特性做无容错 `setFeature`。
Android 的 SAX 实现（ExpatReader）只识别 6 个标准 SAX 特性，不识别 Xerces 特有的
`disallow-doctype-decl` / `nonvalidating/load-external-dtd` URI → 真机抛
`SAXNotRecognizedException` → `read()` 统一包装成「XLSX 解析失败」。桌面 JVM
（Xerces）支持全部特性，所以单测与 CI 全绿。

0.6.22 的双层方案：**兜底守卫**（拒绝型 EntityResolver + startDTD 拒绝，全平台可用，
真正的 fail-closed）+ **平台加固**（特性能设则设，不支持时跳过，防护由兜底接管）。
另注意解析入口改为手动接线 XMLReader——`parser.parse(input, handler)` 会把 handler
自带的默认放行 EntityResolver 装回去，覆盖拒绝型 resolver。

## 3. 未验证项

1. play flavor 真机未测（R1 修复不区分 flavor，direct 真机 2/2 已覆盖同一主源码集）。
2. 旧版本真机复现（用 0.6.21 APK 实际触发失败）未做：以 Android SAX 特性面的权威文档
   （Apache commons-xml AndroidProvider）+ 0.6.20 旧代码 `runCatching` 旁证 + 本版真机
   通过三重证据替代，风险可接受。

## 4. 最终结论

**可发布**：R1 闭环（修复 + 双层验证），真机 xlsx 导入链路首次有 instrumented 覆盖。
