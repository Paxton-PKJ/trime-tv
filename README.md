# Trime TV

面向电视的 Trime 派生输入法。产品目标：手机扫码打开网页输入，无需手机安装 App；同时支持遥控器完成输入和设置。

当前阶段：**M0 已完成；M1 实现及自动化通过，真实手机放行待验收**。电视已有临时局域网服务、配对与安全提交入口，电脑无转发直连回归通过；二维码与 TV 遥控器界面仍在后续阶段开发。

- [需求、实测依据与技术决策](docs/specs/2026-10-22-tv-ime.md)
- [分阶段开发计划与验收](docs/superpowers/plans/2026-10-22-trime-tv.md)
- [构建与开发说明](docs/development.md)
- [M0 验收记录与 APK 校验和](docs/testing/2026-10-22-m0.md)
- [M1 实现、自动化证据与待验收项](docs/testing/2026-10-23-m1.md)
- [上游项目与作者说明](README.upstream.md)

基于官方 Trime v3.3.12，目标设备为 Android 10 / ARMv7 酷开电视。M1 手动配对入口位于键盘顶部；M2 再提供扫码网页体验。
