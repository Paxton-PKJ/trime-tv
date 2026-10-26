# Trime TV

面向电视的 Trime 派生输入法。产品目标：手机扫码打开网页输入，无需手机安装 App；同时支持遥控器完成输入和设置。

当前阶段：**M0/M1 已完成；M2 功能、自动化和红米 K40／Edge 核心人工验收完成**。已提供二维码、手机草稿、发送、电视退格、搜索/完成和异常恢复。Chromium/WebKit 已直连电视验证，真实 Android Chrome/iOS Safari 单列待验收。遥控器界面按 M3 继续；M1 捕获的电视内核重启仍为稳定性待查项。

- [需求、实测依据与技术决策](docs/specs/2026-10-22-tv-ime.md)
- [分阶段开发计划与验收](docs/superpowers/plans/2026-10-22-trime-tv.md)
- [构建与开发说明](docs/development.md)
- [M0 验收记录与 APK 校验和](docs/testing/2026-10-22-m0.md)
- [M1 手机验收、自动化证据与稳定性待查项](docs/testing/2026-10-23-m1.md)
- [M2 扫码网页实现与验收边界](docs/testing/2026-10-23-m2.md)
- [M2 真实手机分步验收](docs/testing/2026-10-26-m2-phone.md)
- [上游项目与作者说明](README.upstream.md)

基于官方 Trime v3.3.12，目标设备为 Android 10 / ARMv7 酷开电视。“手机输入”入口位于键盘顶部，打开后扫码或手动输入地址配对。
