# M4 厂商系统输入法能力表（2026-10-28）

状态按单项事实记录；ADB 合成 DPAD 不等于实体遥控器。证据与失败历史见 [M4 验收](2026-10-27-m4.md)，本表不承诺未测品牌支持。已安装 M4 包的数据不代表 fresh 或真实 M3 升级。

| 厂商/设备 | 系统输入法设置页打开 | 从禁用到启用 | 系统 Picker 列出候选 | 产品恢复到系统实际 default | 从系统再选 TV | DPAD | 基线与范围 |
|---|---|---|---|---|---|---|---|
| 酷开/创维 7R301_H30，API 29，ARMv7，1080p | FAIL/不可用：相同公开 `INPUT_METHOD_SETTINGS` Intent 实测 unable to resolve；实际仍是 TV Setup，不能把其 DPAD 算成系统页 | 未测；系统与 TV 均已启用，未禁用原系统 IME | PASS：真实“选择输入法”列“击响中文之韵 / Trime TV (Debug)”和“系统输入法” | PASS：TV 设置 → 恢复系统输入法 → 选择恢复目标 → 当前“系统输入法” → 系统 Picker；实际 default 核对 Skyworth ID | PASS：实际 Settings → 引导 / 标准测试框 → 选择默认输入法 → 打开选择器 → Trime；查询真实 default 回到 TV Debug | ADB DPAD：应用恢复/回程及两次 Picker 选择 PASS；系统启用页不可打开；实体遥控器未测 | 持久基线 unknown；不把当前预装 Skyworth 冒充原厂历史默认。当前 r2 主/test SHA e08d0… / 0fa5c…；证据 `build/tv-lab/m4-final-recovery-20261028-r2-refresh2/`；原 r2 回程页面前提失败保留 |
| TCL | 未测 | 未测 | 未测 | 未测 | 未测 | 未测 | 不从酷开推广 |
| 小米/Redmi TV | 未测 | 未测 | 未测 | 未测 | 未测 | 未测 | 不从手机验收推广 |
| Sony/其他 Android TV | 未测 | 未测 | 未测 | 未测 | 未测 | 未测 | 未建立设备基线 |
| Samsung/非 Android TV | 未测 | 未测 | 未测 | 未测 | 未测 | 未测 | 未声明平台兼容性 |

本机真实已启用 ID：系统候选 `com.skyworth.tianciime/.service.TianciImms`；TV Debug `io.github.paxtonpkj.trime.tv.debug/com.osfans.trime.ime.core.TrimeInputMethodService`。基线 unknown、目标禁用/失效、多系统候选的决策由离线 JVM 表覆盖；本机未通过卸载/禁用系统 IME 制造这些状态，没有将 fake 测试写成厂商设备通过。

若普通系统页/Picker 在另一设备被拒绝，应记该项不支持并保留恢复说明；本机 Picker 已真实往返，公开启用页 Intent 则实际不可解析，两项能力分开记录。普通用户路径和可选开发者手动 ADB 说明见 [development](../development.md#m4-当前验证与用户恢复说明2026-10-28)。App 不执行 ADB、不 root、不卸载/禁用系统输入法。

旧 cc370… / a8d794… 包的四导航方法及六空候选高度/字体组合是历史证据；该主包随后证实 RimeDaemon guarded 方法转发缺失、确认抛 AbstractMethodError，已经失效，仅留取证。当前 r2 显式修复转发并完成非增量干净构建，真实代理34个方法、class及DEX均核对通过；主/test完整SHA见 [验收记录](2026-10-27-m4.md#r2显式委托修复干净构建与实际输入通过)。r2基本中文确认通过15 checks（candidate0实际selected、单次确认commit1/action0、PID不变）；候选前后两行连续及返回边界通过16 checks；多行/密码通过15 checks，密码无phone节点且不截图；Ready导航smoke为1 test/0 failures。其余三个导航方法和六空候选布局未在r2重跑，旧包synthetic手机epoch结果也不套为r2结果。

r2安装、五个原批场景及最后恢复重试共七个独立finally均pass；最后设备读回两APK精确匹配固定副本，default为TV Debug、enabled为Skyworth+TV Debug、硬键盘1、forward/reverse空、前台orchard，TV prefs字节SHA前后一致。最后页、长候选、整个IME的fontScale 1.3、完整异步矩阵、fresh/真实M3升级/故障及真实还原、部署峰值与耗时、实体遥控器/真实手机/共享主动操控仍未测，完整M4未验收。

## 2026-12-24 M4 收尾补充

- M4 已按 2026-12-24 用户日常使用反馈收尾；酷开 7R301_H30 仍以已实测结论为准（系统 Picker 往返通过，公开 `INPUT_METHOD_SETTINGS` Intent 不可用，从禁用到启用与其余品牌保持未测）。
- 2026-12-19/24 起所有有效输入框（含密码框与 `InputType.TYPE_NULL` 第三方框）均常驻显示并允许扫码输入，密码框本地输入仍默认 ASCII；详见 [验收记录](2026-10-27-m4.md#2026-12-24-m4-收尾用户日常使用放行与常驻扫码入口)。
