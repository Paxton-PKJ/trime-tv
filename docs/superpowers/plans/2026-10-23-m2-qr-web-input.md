# M2 QR Browser Input Implementation Plan

> **For agentic workers:** 主代理按任务实现和验证；遵守用户 AGENTS.md，子代理仅只读审查、不得派生。

**Goal:** 在 M1 的安全会话与 LAN 服务上完成二维码手机输入体验。

**Architecture:** 复用 M1 会话与编辑器动作；新增无生产构建步骤的浏览器串行命令模块。状态接口提供最近一次实际提交结果，让双次丢 ACK 后的查询可区分提交成功与 IPC 结果不明。二维码留在 IME 内。

**Tech Stack:** Kotlin / Android Views、ZXing core 3.5.3、原生 JS modules、node:test、Playwright。

**Spec:** [产品需求](../../specs/2026-10-22-tv-ime.md)，[总计划 Task 3](2026-10-22-trime-tv.md)。基线 `6f984ca9`，分支 `feat/m2-qr-web-input`。

## Global Constraints

- Android 10/API 29、`armeabi-v7a`、1920×1080；电视 `192.168.5.7:5555`。
- 手机无需安装专用 App；输入链路不依赖电脑、ADB 转发或公网。
- 编辑后发送；所有写入由 M1 的主线程 epoch 校验保护。密码字段隐藏入口。
- 凭据仅保存在页面内存；4096 code point、64 KiB、每秒最多10写请求。
- 保留 ADB 共享，按本轮快照恢复设备；真实 Android/iOS 验收缺项明确列出。

## Task 1: 电视二维码与可核对状态

文件：`PhoneInputPanel.kt`、新增 `PairingQr.kt`、`RemoteInputProtocol.kt`、`EditorSessionController.kt`、构建/许可、对应 JVM 测试。

- [x] 用 ZXing 解码生成矩阵，断言 URL（含 fragment）一致；不同 URL 产生不同码。
- [x] 新增只读 `lastStatus`，以已缓存的最后 seq 结果返回 `COMMITTED` / `UNCERTAIN` / null，不根据 seq 推测成功。
- [x] 测试未写入、成功、IPC 不确定、结束重开及过期凭据；原协议/HTTP 防护测试继续通过。
- [x] TV 面板显示二维码、备用完整地址、等待/已连接/已结束；二维码随实际 URL 变化，连接后隐藏一次性码。

## Task 2: 手机交互与有序请求

文件：`assets/tv-web/{index.html,style.css,app.js,queue.js}`、`tests/tv-web/`。

- [x] `CommandQueue.submit(type, text?)` 串行执行，写请求最小间隔150ms；seq 仅在确认提交后递增。
- [x] 网络/5xx 最多重试相同 seq 一次，再 GET state；仅相同 epoch/seq 且 lastStatus=COMMITTED 才视作成功，其余终止并保留草稿。
- [x] 已明确拒绝的400/413/429保持 seq、显示可恢复提示；401/409、异常响应或断线终止旧连接。
- [x] textarea 可继续编辑；组合期间禁用发送；发送锁定快照，成功只移除未被修改的已发前缀，保留新草稿，无法安全分离时全部保留并明确提示。
- [x] 退格与按 EditorInfo 命名的搜索/完成/下一项作为独立动作；多行无动作时禁用按钮。原生长按粘贴、字符计数、安全区与窄屏布局。
- [x] node:test 断言并发串行、seq 重试、双丢 ACK 核对、UNCERTAIN 不续发、已拒绝不消耗 seq、节流。
- [x] Playwright Chromium/WebKit 测组合、双击、发送期间编辑、刷新、断线、错误状态、文本矩阵和窄屏。

## Task 3: 构建、设备与交付

文件：CI、`tools/tv-lab/`、开发文档、M2 验收报告。

- [x] `npm ci && npm test && npx playwright test`；CI 固定 Node 与 Playwright 版本。
- [x] `BUILD_ABI=armeabi-v7a ./gradlew :app:testDebugUnitTest :app:lintDebug :app:assembleDebug --console=plain`。
- [x] 运行 APK 包名/ABI/字典校验；LAN 实机回归，补齐中文、英文、数字、混合 emoji、1000字、选区、多行、退格、搜索矩阵。
- [x] 核对 TV 二维码截图和手机浏览器布局；实际 Android/iOS 扫码与原生/网页/XMBOX 分别记录，不以桌面模拟替代。
- [x] 更新总计划/需求状态、验收证据、APK SHA与源码；交付 M2 APK 和明确未验收项。
- [ ] 人工放行：真实 Android Chrome 与 iOS Safari 扫码、系统中文选字、长按粘贴和真实断网恢复。本轮桌面引擎与截图解码不替代这些项目。
