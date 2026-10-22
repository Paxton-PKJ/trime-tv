# Trime TV

面向电视的 Trime 派生输入法。产品目标：手机扫码打开网页输入，无需手机安装 App；同时支持遥控器完成输入和设置。

当前阶段：**M0 已完成**。独立 ARMv7 APK 已在目标电视通过 Rime 中文提交、官方包共存与回退验证；扫码与 TV 遥控器界面在后续阶段开发。

- [需求、实测依据与技术决策](docs/specs/2026-10-22-tv-ime.md)
- [分阶段开发计划与验收](docs/superpowers/plans/2026-10-22-trime-tv.md)
- [构建与开发说明](docs/development.md)
- [M0 验收记录与 APK 校验和](docs/testing/2026-10-22-m0.md)
- [上游项目与作者说明](README.upstream.md)

基于官方 Trime v3.3.12，目标设备为 Android 10 / ARMv7 酷开电视。已有测试证明标准输入框可用；扫码局域网链路和完整遥控器交互仍需开发与验证。
