# Trime TV

面向 Android TV / 智能电视的 [Trime（同文输入法）](https://github.com/osfans/trime) 派生输入法，提供**全遥控器中文输入**与**局域网手机扫码网页输入**两条输入路径。

当前版本：`v0.1.0-beta.1`（独立语义化版本号，不沿用上游版本号；上游基准见下文与 Release 说明） · 基于官方 Trime `v3.3.12` · 固定雾凇 `tv_pinyin` 预编译词库 · Android TV / Leanback · [GPL-3.0-or-later](LICENSE)

![Trime TV 中文拼音与单行自适应候选](docs/images/keyboard-pinyin.png)

## 核心特性

- **局域网手机扫码输入（免装 App）**
  - 电视键盘左侧栏常驻 **扫码输入** 入口，兼容所有有效输入框（包括部分第三方 TV App 的 `InputType.TYPE_NULL` 自定义输入框与密码框；密码框本地遥控输入仍默认英文/ASCII）。
  - 手机扫描电视上的一次性二维码，直接在系统浏览器中编辑、长按粘贴多行文本与 Emoji，并支持独立的电视退格及搜索/完成动作。
  - 纯局域网直连，不依赖电脑、ADB 转发或云端中继服务。
- **电视遥控器专用键盘**
  - 扁平高对比配色，采用「左侧栏 4 键 + 中间常驻 `1–0` 数字行与 3 行字母/符号 + 右侧栏（退格、直按 `◀ / ▶` 光标双键、空格、操作键）」2D 网格布局。
  - 支持 `26 键（QWERTY）` 与 `顺序（ABC）` 双字母布局切换、英文大小写 `caps` 切换、纵向落点蓝框预览轨，以及左右侧栏外缘横向循环导航。
  - 无需触摸即可完成全部输入与设置操作；长按退格与光标键支持节流连发，确认键单次按压只激活一次。
- **单行像素自适应候选分页**
  - 候选词按实际测量宽度（兼容 normal/bold 与系统 `fontScale`）贪心铺满单行，左右越界自动翻页，首尾以 `‹ / ›` 指示翻页状态。
  - 确认候选仅提交一次上屏文本，不会误触发输入框的搜索/提交动作。
- **开箱即用的内置中文词库**
  - 固定[雾凇拼音](https://github.com/iDvel/rime-ice) `da1fbe602e38f26db846fa10120ee64c2b0324c0` 五张基础中文表（`8105` / `base` / `ext` / `tencent` / `others`），在构建主机预编译为最小 `tv_pinyin` 方案。
  - 电视端零编译，冷启动键盘首帧绘制后 **≤ 2 s 可用**（酷开 7R301_H30 实测 327–757 ms），无需文件选择器或在线下载词库。
- **TV 引导、设置与系统恢复**
  - 提供独立 Leanback 桌面入口与全遥控器可达的引导/设置页，支持默认输入方式（拼音/手机）、键盘高度（35% / 40% / 45%）、字号（标准 / 大字）、字母布局、按键声音、重新配对与诊断。
  - 设置与引导页常驻 **恢复系统输入法** 入口，独立保存切换前基线，不随“恢复默认设置”清除。
  - 独立包名（`io.github.paxtonpkj.trime.tv` / `.debug`），可与官方 Trime 共存。

## 界面预览

### 电视遥控器键盘

| 顺序（ABC）字母布局 | 英文大写模式与纵向预览轨 |
| :---: | :---: |
| ![顺序 ABC 字母布局](docs/images/keyboard-alphabet.png) | ![英文大写模式与纵向预览轨](docs/images/keyboard-english-caps.png) |

**拼写态光标编辑（直按 `◀ / ▶` 光标双键与 `▏` 指示）：**

![拼写态光标编辑](docs/images/keyboard-cursor.png)

### 手机扫码输入

<table>
  <tr>
    <th align="center">电视端扫码配对面板</th>
    <th align="center">手机浏览器输入界面</th>
  </tr>
  <tr>
    <td align="center" valign="middle"><img src="docs/images/tv-qr-panel.png" alt="电视端扫码配对二维码" width="540"></td>
    <td align="center" valign="middle"><img src="docs/images/phone-web-input.png" alt="手机浏览器输入界面" width="240"></td>
  </tr>
</table>

> 电视端扫码图为历史局域网配对示例（一次性令牌已失效）。

## 安装与快速上手

1. 前往 [Releases](https://github.com/Paxton-PKJ/trime-tv/releases) 下载最新的预发布 APK（当前预构建面向 `armeabi-v7a`，包名 `io.github.paxtonpkj.trime.tv.debug`）及 `SHA256SUMS.txt`。
2. 校验 SHA-256 后，通过 U 盘或 `adb install -r <apk>` 安装到电视。
3. 在电视桌面打开 **Trime TV**，按引导完成「启用输入法 → 设为默认输入法 → 标准测试框验证」。
4. 日常使用：
   - **遥控器输入**：方向键移动焦点、确认键输入、返回键依次关闭手机面板/符号层 → 取消未提交拼音 → 收起键盘。
   - **手机扫码输入**：选中左侧栏 **扫码输入**（有未提交拼音时先选择提交或取消），确保手机与电视在同一局域网，扫码后在系统浏览器打开并发送文字；按返回或确认结束连接。
   - **恢复系统输入法**：随时在 Trime TV 设置或引导页选择 **恢复系统输入法**，按系统选择器切回原输入法。

## 安全与已知边界

- 手机配对使用 192 位随机一次性令牌（2 分钟有效、经 URL fragment 传递且仅保存在页面内存中），服务端校验精确 `Host` / `Origin`、局域网子网与单调递增请求序号；切框、隐藏键盘、断网或进入设置即撤销旧会话。
- 局域网传输采用明文 HTTP，请在可信家庭局域网内使用。
- 不接管没有标准 Android `InputConnection` 的自绘系统搜索框（如部分电视桌面自带搜索）。
- 当前实测硬件基线为酷开 `7R301_H30`（Android 10 / API 29 / `armeabi-v7a` / 1080p），其它品牌电视与 `arm64-v8a` 尚未实机验证。

## 从源码构建

前置工具链：JDK 21/25（需含 `jlink`；CI 使用 Temurin 25）、Android SDK 36、Build Tools 36.0.0、NDK 28.0.13004108、CMake 3.31.6、Python 3.10+ 及主机 C/C++ 工具链（用于构建期预编译 `tv_pinyin`）。

```bash
git clone --recurse-submodules https://github.com/Paxton-PKJ/trime-tv.git
cd trime-tv
git submodule update --init --recursive
python tools/prepare-source.py
BUILD_ABI=armeabi-v7a ./gradlew :app:testDebugUnitTest :app:lintDebug :app:assembleDebug
```

完整构建、词库预编译、APK 校验及回退说明见 [docs/development.md](docs/development.md)。

## 后续待办

原独立 M5 阶段已移除，以下可选完善项统一保留为待办：

- 配置正式 Release 签名与多 ABI（补齐 `arm64-v8a`）发布构建
- 补测 Android Chrome / iOS Safari 真实手机矩阵、共享客户端主动按键及更多电视品牌
- 补测真实 M3 → M4 升级、迁移故障注入/还原、禁用→启用及极端候选/字体边界矩阵
- 观察休眠唤醒、重启默认保持、长稳资源基线及历史 M1 内核重启根因
- 评估常用宿主（TCL 浏览器 / XMBOX）回归与未编译 Debug 包首帧性能优化

完整条目见 [后续待办清单](docs/superpowers/plans/2026-10-22-trime-tv.md#后续待办原-m5-阶段已移除)。

## 项目文档

- **设计与规范**：[TV 输入法需求与技术决策](docs/specs/2026-10-22-tv-ime.md) · [M4 引导、词库与候选设计](docs/specs/2026-10-27-m4-tv-setup.md)
- **开发与工具**：[构建与开发说明](docs/development.md) · [TV 实机回归工具](tools/tv-lab/README.md)
- **计划与待办**：[开发总计划与后续待办](docs/superpowers/plans/2026-10-22-trime-tv.md) · [M4 实施计划](docs/superpowers/plans/2026-10-27-m4-tv-setup.md)
- **验收记录**：[M0](docs/testing/2026-10-22-m0.md) · [M1](docs/testing/2026-10-23-m1.md) · [M2](docs/testing/2026-10-23-m2.md) · [M2 真机](docs/testing/2026-10-26-m2-phone.md) · [M3](docs/testing/2026-10-26-m3.md) · [M3 实体遥控器](docs/testing/2026-10-26-m3-physical-remote.md) · [M4](docs/testing/2026-10-27-m4.md) · [厂商能力表](docs/testing/m4-vendor-matrix.md)

## 致谢与开源许可

- 上游项目：[osfans/trime](https://github.com/osfans/trime)（基准 `v3.3.12`，commit `e09ac7114fa067904ed358e82d499516cb423ff4`），详见 [AUTHORS](AUTHORS) 与 [README.upstream.md](README.upstream.md)。
- 中文词库数据：[iDvel/rime-ice](https://github.com/iDvel/rime-ice)（commit `da1fbe602e38f26db846fa10120ee64c2b0324c0` 的五张基础中文表），来源与许可说明见 [NOTICE.sources.md](app/data/rime/tv-pinyin/NOTICE.sources.md)。
- 离线二维码编码：ZXing `core:3.5.3`（Apache-2.0）。

本项目遵循 [GPL-3.0-or-later](LICENSE) 许可证发布。
