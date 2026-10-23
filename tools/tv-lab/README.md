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
