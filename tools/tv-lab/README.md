# TV 实机回归工具

本目录的新探针、脚本和网页 fixture 按仓库 GPL-3.0-or-later 许可提供。
行为参考 session 603 的实验，不复制旧目录中的 APK、构建工具、签名配置或无独立许可说明的脚本。
Android SDK、JDK 由开发机另行安装，不随仓库再分发。

需要 Python 3.10+、ADB、与主工程相同的 JDK/SDK。构建独立探针：

```bash
./gradlew -p tools/tv-lab/probe assembleDebug
```

所有设备操作必须显式传入 `--serial`；没有默认电视地址。
证据目录必须是全新的目录，每轮重新读取默认 IME、启用列表、硬键盘设置、前台 Activity、forward/reverse。
证据包含设备信息、界面、合成输入事件，保存在被 Git 忽略的 `build/tv-lab/` 中。
不要对真实用户输入运行探针，也不要把这些原始采集目录提交进 Git。

```bash
python tools/tv-lab/lab.py snapshot \
  --serial 192.168.5.7:5555 --out build/tv-lab/snapshot-unique

python tools/tv-lab/lab.py observe --initialize \
  --serial 192.168.5.7:5555 --out build/tv-lab/setup-unique \
  --apk /absolute/path/to/tv-debug.apk

python tools/tv-lab/lab.py observe \
  --require-keyboard --serial 192.168.5.7:5555 --out build/tv-lab/keyboard-unique \
  --probe-apk tools/tv-lab/probe/build/outputs/apk/debug/trime-tv-probe-debug.apk
```

从本轮 `initialized.png` 或 `keyboard-before.png` 读取实际控件位置，再创建本地 actions JSON。
不提供旧设备坐标作为脚本默认值。下面只说明结构，坐标必须据本轮画面测量：

```json
{
  "initialize": [{"type": "wait", "seconds": 2}],
  "input": [{"type": "wait", "seconds": 15}, {"type": "capture", "name": "before-typing"}]
}
```

动作支持 `tap`（`x`,`y`）、`keyevent`（`code`）、`wait`（`seconds`，最多60秒）、`capture`（`name`）。
分别记录每次拼音字母和候选点击；没有 `input text` 或直接写 EditText 的入口。
初始化动作通过 `observe --initialize --actions ...` 执行。
此模式会重启被测 TV 应用进程，再以 MAIN Intent 打开入口，避免上游在同一进程中抑制未完成的引导。
按当前画面选择“使用应用专属存储空间”，完成全部引导页后，执行一次：

```bash
python tools/tv-lab/lab.py observe --initialize --wait-for-deployment \
  --serial 192.168.5.7:5555 --out build/tv-lab/deploy-unique
```

它保持应用前台，最多等待10分钟，直到两套内置朙月拼音的词库/拼写索引生成；不会在短观察窗口结束时中断首次部署。
M4 再实现产品中的自动初始化与进度显示。

窗口出现也可能早于 Rime 就绪；本轮在字母点击前等待15秒，并由截图确认空格键显示“朙月拼音”。
当前脚本的 IMMS 可见性检查不能替代引擎就绪检查，最终中文提交断言仍是放行条件。输入动作执行如下：

```bash
python tools/tv-lab/lab.py smoke --actions /absolute/path/to/fresh-actions.json \
  --serial 192.168.5.7:5555 --out build/tv-lab/chinese-unique
```

`smoke` 动态查询目标包的真实 IME ID，验证探针同时观察到 `commitText("你好")` 和最终文字 `你好`。
新安装后会等待系统注册 IME；`smoke` 和 `observe --require-keyboard` 在点击输入按键前等待 IMMS 确认真正显示目标键盘（最多45秒），
防止把启动延迟期间的盲点按落到宿主界面。等待时间写入 `keyboard-ready.json`，首次部署应先单独完成。
`observe` 仅采集，不宣称输入验收通过。两者都会在 `finally` 恢复原默认 IME、目标原启用状态、硬键盘设置和原前台 Activity，
并对比 forward/reverse 未变；`restore.json` 有差异即返回失败。不会重启电视、停止 ADB 或清理共享映射。
新装的 TV APK 和探针保留，便于复测；应用私有初始化数据也保留。
脚本的 `finally` 适用于正常异常退出，强制终止进程或断电时须用本轮 `before.json` 手动恢复，不可使用旧 baseline。

APK 静态验收：

```bash
python tools/tv-lab/verify_apk.py /absolute/path/to/tv-debug.apk \
  --aapt2 "$ANDROID_HOME/build-tools/36.0.0/aapt2"
```

该检查核对独立包名、provider authority、Trime 服务、ARMv7 ELF，以及 APK 词库与锁定子模块内容一致。
Windows 的 `aapt2` 路径末尾使用 `.exe`。主工程应使用支持符号链接的 Git 检出，详见开发文档。

`web/index.html` 是全新编写的 `input/textarea` 兼容性 fixture，M0 不把它当作手机输入功能。
如后续以 ADB reverse 打开它，只能证明网页编辑器兼容；真实手机到电视的 LAN 验收须另行完成。

## M1 局域网会话回归

`remote_lab.py` 使用本轮 UI 树定位“手机输入”，从电视显示的真实接口地址直接发送 HTTP。
目标 Android 10 的原生 `uiautomator dump` 不包含 IME 窗口，因此使用探针内的 shell-only
`WindowDump` 经 `app_process` 读取交互窗口；不启动产品 Activity，不添加产品测试接口，结束移除临时 helper。
它不会创建 forward/reverse；ADB 仅控制焦点/选区和采集探针事件，不注入正文。
探针新增 P 密码框，以及 `focus/select/restart/hide` 测试控制；没有设置正文的控制接口。

```bash
python tools/tv-lab/remote_lab.py --serial 192.168.5.7:5555 \
  --out build/tv-lab/m1-unique \
  --apk /absolute/path/to/tv-debug.apk \
  --probe-apk tools/tv-lab/probe/build/outputs/apk/debug/trime-tv-probe-debug.apk
```

覆盖中文提交、丢 ACK 后相同序号重试、跳号、选区替换/删除、emoji code point 退格、
搜索动作、A→B、旧 token、新输入连接、密码入口和隐藏窗口。每轮 `before.json/after.json/restore.json`
验证恢复；`probe-events.jsonl` 为合成测试输入，`result.json` 明确标记来源 `desktop_direct_LAN`。
临时 UI XML 读入内存后删除，API 凭据不写入结果文件或命令日志。

真实手机放行单独操作：在同一局域网手机浏览器打开电视“手机输入”显示的完整地址，
发送“你好”，记录手机系统/浏览器、电视最终文字及探针 commitText。电脑测试通过不能代替此项。
手机页面刷新或电视切换输入框后，需要结束并重新打开手机模式取得新地址；M2 已提供二维码。

## M2 浏览器到真机

先按 `tests/tv-web/package.json` 安装测试依赖和浏览器（Node 22.22.0）。

```bash
python tools/tv-lab/browser_lab.py --serial 192.168.5.7:5555 \
  --out build/tv-lab/m2-chromium-unique --apk /absolute/path/to/tv-debug.apk \
  --probe-apk tools/tv-lab/probe/build/outputs/apk/debug/trime-tv-probe-debug.apk
python tools/tv-lab/browser_lab.py --serial 192.168.5.7:5555 \
  --browser webkit --out build/tv-lab/m2-webkit-unique
```

可用 `--node` 指定 Node 22 的绝对路径。该脚本用真实电视所提供的网页、HTTP API 和 InputConnection，
覆盖文本矩阵、1000字、选区、emoji退格、搜索、多行、切框和隐藏后的禁用发送。
从电视截图解码二维码并核对实际配对 URL。凭据只通过测试进程 stdin 传递，不写命令或结果日志。
每次测试单独快照、finally 恢复；结果来源为 `desktop_browser_direct_LAN`，不代表真实手机扫码。
原生宿主可能在提交 ACK 之后才写出 TextWatcher 事件，断言最多等待5秒核对最终值。

TCL 和 XMBOX 兼容性脚本：

```bash
python tools/tv-lab/app_browser_lab.py --serial 192.168.5.7:5555 \
  --host tcl --out build/tv-lab/m2-tcl-unique
python tools/tv-lab/app_browser_lab.py --serial 192.168.5.7:5555 \
  --host xmbox --out build/tv-lab/m2-xmbox-unique
```

TCL 场景仅通过本轮新建的 `reverse tcp:18767` 加载静态测试编辑器，结束仅移除该映射。
手机网页与写入 API 始终访问电视实际 LAN 的18765端口（占用时用实际备用端口），不经过转发。
脚本会拒绝占用已有18767映射，避免影响屏幕共享或其他任务。XMBOX 使用现有首页的搜索入口；
界面变化时脚本失败并保留截图/UI证据，不能盲用旧坐标。

## M4 场景 driver（M4 已按日常使用收尾，保留复测工具）

`m4_setup.py` 支持 `fresh|upgrade|migration-failure|recovery|candidates|regression|resources`。
每次调用必须使用新 `--output`，先读当轮安装的 IME、启用/default、硬键盘设置和 forward/reverse，
在失败、异常或 Ctrl+C 后逐项尝试恢复并再次查询实际状态。不会重启电视、停止 ADB、清数据、
卸载/禁用系统 IME，或执行全量转发清理。安装的新测试包、探针及初始化数据保留。
强杀 Python、断电和连接中断无法保证恢复，须按本轮 `before.json` 与 `restore.json` 实际状态人工处理。

```bash
python tools/tv-lab/m4_setup.py --help
python -m unittest discover -s tools/tv-lab/tests

python tools/tv-lab/m4_setup.py --serial 192.168.5.7:5555 \
  --scenario recovery --output build/tv-lab/m4-recovery-unique \
  --apk /absolute/path/to/current-tv.apk

python tools/tv-lab/m4_setup.py --serial 192.168.5.7:5555 \
  --scenario resources --output build/tv-lab/m4-resources-unique \
  --apk /absolute/path/to/current-tv.apk --samples 60 --interval 1
```

`--help` 不运行子进程、不访问设备。`--apk` 记录本地 APK 的 SHA 和五表压缩/解压字节；
除 fresh 外不会安装该 APK，避免把未经备份的用户安装变成升级试验。
fresh 只允许目标包尚未安装，且同时提供 `--apk --aapt2`、核对 APK 包名后才安装；不允许 `pm clear`。
需要先启动 IME 的 fresh 测试可在 recipe 中先 `select-target`、启动探针，再启动 setup。
`--probe-apk` 会显式安装/更新合成输入探针，必须同时提供 `--aapt2` 核对探针包名；已有探针也可直接使用。

| 场景 | 已实现的自动行为 | 仍需真实设备补足 |
|---|---|---|
| fresh | 检查包不存在、验证包名后安全安装、执行 recipe | 首 session 无 SAF、存储策略、Working 门槛和实际 tv_pinyin Ready |
| upgrade | 记录待测 APK 来源；recipe 可在操作前后核对原文件 SHA | 设备原件备份、真实 M3 升级、外部同步授权/策略；脚本不代做升级安装 |
| migration-failure | 执行安全 recipe、文件 SHA 核对 | 当前没有产品故障注入入口；阶段中断、容量预算、重试和备份恢复未测 |
| recovery | 无 recipe 时验证 ADB 选择自身→恢复本轮非自身 default 的真实往返 | 产品恢复入口、系统页启用/选择、实体 DPAD、unknown/失效/多目标 |
| candidates | recipe 可断言候选单行、无旧翻页按钮、可访问节点/最终提交及次数 | 全宽度/字体/高度、边界翻页和异步版本矩阵 |
| regression | recipe 可控制探针 A/B/P 焦点，断言最终值、commit/editorAction 次数 | 多行、密码框可扫码且本地默认 ASCII、手机旧 epoch、设置期间旧命令和重新配对 |
| resources | 多次 PSS、采样间隔与观测峰值、shared/user/build/备份 `du`、数值帧记录 | 必须在部署前启动采样；完整部署峰值、首次/重试/升级耗时、Main Looper 和 ANR 归因 |

当前所有场景在无断言失败时仍输出 `result: unmeasured`（退出码 2），不会把局部自动检查当作整项验收。
每个实测断言独立列出 `expected/actual/result`；失败/异常/取消退出码 1。
`restore-failed` 覆盖场景结果，原结果仍在 `scenarioResult`；`observedDefaultAfter` 与 `restoration.actual`
反映最后实查状态，无法读取时为 null。不要把退出码 2 当成已验收或改写成 PASS。

recipe 是本地 JSON `{"steps": [...]}`，只允许下面的操作，不支持任意 shell、触摸坐标、直接写编辑器或注入正文。
先用本轮屏幕确定 DPAD 顺序；例如选择自身、启动合成探针、输入后核对实际提交：

```json
{
  "steps": [
    {"type": "select-target"},
    {"type": "launch", "screen": "probe"},
    {"type": "wait", "seconds": 5},
    {"type": "assert-default", "target": "self"},
    {"type": "key", "code": "DPAD_CENTER"},
    {"type": "wait", "seconds": 1},
    {"type": "assert-node", "id": "tv:q", "present": true}
  ]
}
```

示例只演示格式，未提供“你好”的完整输入路径，不构成输入通过用例。
用 `--recipe /absolute/path/to/local.json` 运行。可用操作：

- `launch` 的 `screen` 为 `setup|settings|probe`；probe 每次启动新进程，清除的是探针自身合成事件文件。
- `key` 的 `code` 为 `DPAD_UP|DPAD_DOWN|DPAD_LEFT|DPAD_RIGHT|DPAD_CENTER|BACK|ENTER|DEL`，可加 `"long": true`。
- `wait` 每步 0–60 秒；`probe-focus` 的 `field` 为 `A|B|P`。
- `assert-default` 的 `target` 为 `self|baseline`；通过必须读到真实非空 IME ID。
- `assert-node` 用固定 `tv:` accessibility ID，可断言 `present/text/selected`；`assert-candidates` 断言非空单行和无旧分页按钮。
- `assert-probe` 的 `field/text` 为合成测试预期，可加精确 `commits/editorActions`；必须观察到 text 事件，只有窗口可见不会通过。
- `file-snapshot` 用唯一 `label` 与 `files: [{"root":"user","path":"default.custom.yaml"}]` 保存设备原文件 SHA；
  `assert-files-unchanged` 用相同 `label` 重新读取并核对。root 为 `user|shared|backup`，分别对应应用专属外部 rime/shared、私有 tv-migrations；
  路径必须显式列出且不得越界。这只是 SHA 证据，不创建可恢复的数据副本、不代替迁移 manifest 验证。
- `resources` 可放在 recipe 任意位置；采样同步执行，期间可由操作者通过实体遥控器启动待测部署。
- `forward|reverse` 使用显式 `local/remote` TCP 端口，拒绝已有端点，使用 `--no-rebind`；仅删除确认成功创建且目标仍相同的映射。
  创建命令失败、异常、取消或超时时归属不确定，不冒充已恢复、不删除可能属于别人的映射，记录 `forwarding.uncertain` 供人工核对。

`--input-source` 可分别标记 `adb-keycode|physical-remote|shared-client|real-phone`；后三种是操作者声明，必须另有独立证据，
不能用此参数把 ADB 输入重标为实体/手机。非 ADB 来源的 recipe 禁止 `key` 注入。系统查询和恢复始终使用 ADB。
每一种来源、每个场景使用独立输出目录。人工操作可放在有界 wait 期间，工具只确认实际状态和明确断言。

`result.json` 记录源码 HEAD/dirty、APK SHA、词库 commit/实际五表 SHA 与字节、设备、输入来源、
forwarding、本轮快照、恢复后 default、断言和 artifact 路径。`sourceDirty: true` 需在后续设备报告标明工作树构建，
本地 APK SHA 本身不能证明设备已安装相同包。`commands.jsonl` 只记操作类/退出码/耗时；
`probe-events-redacted.json` 只留事件种类、字段和正文长度/SHA，不保存正文、配对 token、完整 UI 树、截图或原始 logcat。
PSS 是给定间隔内的观测峰值；不可读磁盘项记 null，帧记录不存在时为空；不会推测 ANR 或部署耗时。
若其他共享任务改变了非自身 enabled 条目/子类型或重绑定映射，工具保留其改动并明确报告恢复失败。

后续设备执行应先保存真实 M3 原件、确认可恢复路线，再分别执行 fresh/升级/故障/恢复矩阵；
补齐产品状态/故障注入和请求版本诊断后再扩展自动断言。原系统 IME 的手动恢复命令只能使用本轮
`before.json` 中实际且已启用的 ID：`adb -s SERIAL shell ime set ACTUAL_IME_ID`。
