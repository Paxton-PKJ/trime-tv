# M3 TV Remote Keyboard Implementation Plan

> **For agentic workers:** 按用户 AGENTS.md，由主代理设计、实现、验证；default 子代理仅做只读探查，不继承历史、不派生。直接在本轮执行，逐项记录证据。

**Goal:** 仅用方向、确认、返回完成拼音选词、英文数字符号、删除、编辑器动作与手机模式切换。

**Architecture:** 电视设备使用独立 TvInputView；原 InputView 保留给非电视。纯 Kotlin 布局/焦点模型与事件路由器驱动视图，TvRimeAdapter 串行调用现有 Rime API；所有延迟操作核对编辑器 revision。

**Tech Stack:** Kotlin、Android Views、Rime/JNI、JUnit、Python/ADB 探针。

**Spec:** [产品规格](../../specs/2026-10-22-tv-ime.md)，[总计划 M3](2026-10-22-trime-tv.md#task-4--m3tv-焦点与-rime-输入)。

## Global Constraints

- Android 10/API 29、armeabi-v7a、1920×1080；电视 192.168.5.7:5555。
- 手机无需安装专用 App；输入链路不依赖电脑、ADB 转发或公网。
- 保持 ADB 屏幕共享；实测前快照、finally 恢复，不重启或全量清理转发。
- 默认键盘约 40% 屏高、3dp 焦点描边、22sp 键名与 24sp 候选。
- 确认只激活一次；退格重复延迟 450ms、间隔 100ms；隐藏后不拦截宿主 DPAD。
- 实体遥控器、共享客户端与 ADB 分别验收。M4 才实现完整 TV 设置。

## Task 1: 可遍历的焦点与成对事件路由

Files: `ime/tv/focus/{TvKeyboardLayout,TvFocusModel,TvKeyRouter}.kt`；相应 JVM 测试。

Interfaces: `TvFocus(zone,itemId)`；`TvFocusModel.move(direction)`、`updateCandidates(count,previous,next)`、`restoreKey()`；`TvKeyRouter.down(key,time,repeat,visible,repeatActivation)` / `up(key,cancelled)` 返回消费与动作。

- [x] 编写遍历测试，所有布局与分页入口可达；候选消失回到原键；上下按中心邻近、左右边界停止。
- [x] 验证确认长按、取消释放、隐藏后释放、方向节流与退格节流。
- [x] 实现稳定 key id 和纯模型，并运行 `:app:testDebugUnitTest`。

```kotlin
val model = TvFocusModel()
model.updateCandidates(5, previous = false, next = true)
model.move(TvDirection.UP)
check(model.focus.zone == TvZone.CANDIDATES)
model.updateCandidates(0, previous = false, next = false)
check(model.focus.itemId == "q")
```

## Task 2: TV 视图与 Rime 适配

Files: `ime/tv/TvRimeAdapter.kt`、`ime/tv/ui/{TvInputView,TvKeyboardView,TvCandidateView}.kt`、主 IME 服务。

Interfaces: adapter 提供 ASCII、候选索引、分页、退格、取消/提交组合、模式和光标动作；服务提供检查 revision 的串行 Rime 调度；视图消费 RimeMessage 并呈现状态。

- [x] 用 QWERTY/数字符号布局、可滚动候选栏和底部功能栏呈现模型；分页完成回首候选，选词回原字母。
- [x] 加入返回层级、独立光标模式、手机切换组合选择；密码框隐藏扫码入口；设置调用现有 MainActivity。
- [x] TV 分支接入窗口/insets、按键 down/up、编辑会话开始/结束与 Rime 消息；未就绪禁用激活。
- [x] 用实际 EditorInfo 选择搜索/完成/下一项；多行插入换行；确认候选不调用编辑器动作。
- [x] 运行 `BUILD_ABI=armeabi-v7a ./gradlew :app:testDebugUnitTest :app:lintDebug :app:assembleDebug --console=plain`，检查 APK。

```kotlin
service.postRimeJob {
    if (revision == service.tvEditorRevision && service.isInputViewShown) {
        selectCandidate(indexOnCurrentPage, global = false)
    }
}
```

## Task 3: 真机 DPAD 回归与交付记录

Files: `tools/tv-lab/` 的 M3 自动化，`docs/testing/2026-10-26-m3.md`、开发文档与总计划。

- [x] 沿用 Lab 快照/恢复，测试仅注入方向、确认、返回和删除键，禁止 tap / input text。
- [x] 原生探针验证 nihao→你好→退格→英文 abc123→搜索；记录最终文本与 editor action 次数。
- [x] 验证候选分页、符号、多行、返回、手机模式、密码框及窗口隐藏后的按键；截取 1080p 焦点/候选画面。
- [x] 更新实施状态、APK SHA、测试计数与设备恢复结果；实体遥控器和共享客户端未实测则保留待验收。
- [x] 提交 `feat: add TV remote keyboard and candidate navigation`。

2026-10-26 补充：六轮实体遥控器验收通过，原输入法及前台界面已恢复；见[分轮记录](../../testing/2026-10-26-m3-physical-remote.md)。共享客户端主动按键保留待验收。
