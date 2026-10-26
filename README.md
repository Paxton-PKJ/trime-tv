# Trime TV

面向电视的 Trime 派生输入法。产品目标：手机扫码打开网页输入，无需手机安装 App；同时支持遥控器完成输入和设置。

当前阶段：**M0/M1/M2 已完成；M3 实现、ADB 真机及实体遥控器验收完成**。电视支持独立 QWERTY、候选分页、中英文、数字符号和遥控器扫码入口；71 项 JVM 测试、25 项电视自动化检查及六轮实体遥控器操作通过。M2 已通过红米 K40／Edge 核心人工验收，Android Chrome/iOS Safari 单列待验收。共享客户端主动按键、M4 完整 TV 设置和 M5 稳定性测试仍待推进；M1 捕获的电视内核重启仍为稳定性待查项。

- [需求、实测依据与技术决策](docs/specs/2026-10-22-tv-ime.md)
- [分阶段开发计划与验收](docs/superpowers/plans/2026-10-22-trime-tv.md)
- [构建与开发说明](docs/development.md)
- [M0 验收记录与 APK 校验和](docs/testing/2026-10-22-m0.md)
- [M1 手机验收、自动化证据与稳定性待查项](docs/testing/2026-10-23-m1.md)
- [M2 扫码网页实现与验收边界](docs/testing/2026-10-23-m2.md)
- [M2 真实手机分步验收](docs/testing/2026-10-26-m2-phone.md)
- [M3 遥控器键盘实现与验收](docs/testing/2026-10-26-m3.md)
- [M3 实体遥控器分轮验收](docs/testing/2026-10-26-m3-physical-remote.md)
- [上游项目与作者说明](README.upstream.md)

基于官方 Trime v3.3.12，目标设备为 Android 10 / ARMv7 酷开电视。电视上的“手机输入”入口位于底部功能栏，打开后扫码或手动输入地址配对；有未提交拼音时先选择提交或取消。
