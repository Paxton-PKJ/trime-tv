# Trime TV 开发与构建

本工程从 [osfans/trime](https://github.com/osfans/trime) v3.3.12 派生，基准 commit
`e09ac7114fa067904ed358e82d499516cb423ff4`。`upstream` 保留官方地址，
`origin` 为私有开发仓库 [Paxton-PKJ/trime-tv](https://github.com/Paxton-PKJ/trime-tv)。
保留完整上游历史、[GPL 许可证](../LICENSE)、[作者名单](../AUTHORS)、
[原 README](../README.upstream.md) 与 `app/licenses/` 第三方声明。
公开分发 APK 时须提供该 APK 对应源码与许可；当前 Debug APK 为开发验收版本。

## 固定工具链

| 工具 | 版本 |
|---|---|
| JDK | Eclipse Temurin 25（本机构建为 25.0.4.1+1） |
| Gradle wrapper | 9.5.1 |
| AGP / Kotlin | 9.3.0 / 2.3.21 |
| SDK / Build Tools | Android 36 / 36.0.0 |
| NDK | 28.0.13004108 |
| CMake | 3.31.6 |
| 字节码 / minSdk / targetSdk | Java 11 / 21 / 36 |
| M0 ABI | armeabi-v7a |
| 测试脚本 | Python 3.10+（本机执行使用 3.12.0） |

`JAVA_HOME` 指向 JDK 根目录，`ANDROID_HOME` 指向 SDK 根目录，并将 JDK/Python 放进 PATH。
无需系统 Gradle；始终使用仓库 wrapper。
本机 JDK 位于 `C:/environments/temurin-25-download/jdk-25.0.4.1+1`，
SDK 位于 `C:/Users/52563/AppData/Local/Android/Sdk`。这些路径不是仓库配置，不提交 `local.properties`。

## 从干净源码构建

以下命令在 Bash / Git Bash 下执行：

```bash
git clone --recurse-submodules https://github.com/Paxton-PKJ/trime-tv.git
cd trime-tv
git submodule update --init --recursive
sdkmanager 'platforms;android-36' 'build-tools;36.0.0' 'ndk;28.0.13004108' 'cmake;3.31.6'
python tools/prepare-source.py
BUILD_ABI=armeabi-v7a ./gradlew :app:assembleDebug --console=plain
```

Windows 的 SDK 命令行入口是 `sdkmanager.bat`。不要用系统 Gradle 8 或 JDK 11 替代锁定版本。
`BUILD_ABI` 未设置时上游会构建多个 ABI；M0 明确设置为 ARMv7。

准备步骤不可跳过：

- 上游 `make debug` 会应用已有 `patches/lua.patch`，修正 Lua 在 32 位 Android API 21 下的
  `fseeko/ftello` 可用性判定。直接运行 Gradle 不会自动应用补丁。
- `prepare-source.py` 幂等应用该补丁，并检查上游 16 个符号链接，其中 14 个是随 APK 打包的 Rime 资源。
  Windows 将 Git 符号链接检出成文本时，脚本仅将未修改的路径文本修复为原生链接，设置本仓库 `core.symlinks=true`。
  需要 Windows 开发者模式或符号链接权限；无法创建时明确失败，不把路径文本打包成词库。
- Lua 子模块的锁定 commit 不变；构建后它显示为 dirty 是上述受版本控制的补丁所致，不要提交新的子模块指针。
  `git -C app/src/main/jni/librime-lua-deps diff` 应只显示 `patches/lua.patch` 对应修改。

APK 位于 `app/build/outputs/apk/debug/`。首次从源码编译 Rime、Boost、OpenCC 等原生依赖耗时较长；
后续构建复用本机编译产物。没有使用官方 APK 或 `app/prebuilt` 替代源码编译。
可选 Git 元数据读取已允许缺失身份时回退为 `N/A`，CI 显式设置 `CI_NAME`；无需为了构建修改用户全局 Git 身份。
Debug 签名与构建时间由各构建环境生成，固定来源与工具链不意味着跨机器 APK 字节相同。

```bash
BUILD_ABI=armeabi-v7a ./gradlew :app:testDebugUnitTest :app:lintDebug --console=plain
./gradlew -p tools/tv-lab/probe assembleDebug --console=plain
python tools/tv-lab/verify_apk.py /absolute/path/to/tv-debug.apk \
  --aapt2 "$ANDROID_HOME/build-tools/36.0.0/aapt2"
```

Windows `aapt2` 使用 `.exe`。校验会检查包名、provider、ARMv7 ELF 与词库实际字节，
而非仅检查 APK 文件存在。GitHub 的 `TV ARMv7` workflow 执行同样准备、构建与检查；
上游的 Commit / Pull Request / Release workflow 只在官方仓库运行，避免派生仓库重复构建或误触发官方发布流程。

## 包隔离与实机回归

Release applicationId 为 `io.github.paxtonpkj.trime.tv`，Debug 使用 `.debug` 后缀。
源码 namespace 保持 `com.osfans.trime`，以保留 JNI 类名和资源引用。
两个 provider 均使用 `${applicationId}`；IME 查询、广播 action、设置路由和文件分享使用运行时包名。
Manifest 中保留的 `com.osfans.trime.*` Activity / service / launcher alias 是类名；
系统组件由“应用包名 + 类名”标识，可以与官方包共存。

实机脚本与回退方式见 [tools/tv-lab](../tools/tv-lab/README.md)，
本轮构建、APK SHA、源码 SHA 和实际 IME ID 见 [M0 验收记录](testing/2026-10-22-m0.md)。
测试使用本轮快照，恢复默认与启用状态；保留用户 ADB 屏幕共享，不重启、不 kill-server、不清理全部转发。
本地 `build/` 证据、设备数据、用户词库和签名密钥不提交；Debug 签名由 Android Gradle 插件在开发机生成。
首次初始化必须选择应用专属存储、完成引导并等待两套内置拼音索引生成；键盘显示后还要等待 Rime 就绪。
分钟级 Debug 部署耗时、就绪前输入直通等发现已记入 M4 的初始化改造要求。

## 手机输入通路（M1 / M2）

输入视图顶部“手机输入”打开当前编辑器的临时 LAN 服务，显示二维码与手动配对地址。
配对令牌放 URL fragment，2 分钟一次性兑换；页面内存中的独立客户端令牌闲置 10 分钟失效，
状态轮询不续期。切换/重启输入连接、隐藏、销毁、视图/配置或网络变化都终止模式，需要显式重新打开。
密码框不显示入口；Rime 未就绪时禁止激活。TV 上仍有组合时，可用遥控器选择“提交当前候选 / 取消拼音 / 继续本地输入”；非 TV 保持原提示。模式内暂时收起本地键盘，返回可结束。

代码位于 `ime/tv/session/` 与 `ime/tv/remote/`。HTTP 使用标准库 `ServerSocket`，没有新增依赖。
曾审查 NanoHTTPD 2.3.1，其默认无限线程和宽松 framing 无法直接满足限制；为避免两层解析差异，
采用单层严格解析：4 workers、16 排队连接、5 秒总期限、8 KiB 请求头、64 KiB 正文，连接只处理一次请求。
只绑定实际 eth/wlan 的私有 IPv4，限制来源子网、精确 Host/Origin，不开放 CORS。
所有编辑操作经主线程桥重新认证 epoch，实时读取当前 InputConnection，不捕获旧连接。

协议沿用计划的 `/api/pair`、`/api/state`、`/api/command`；写操作必须带合法同源 Origin 与 Bearer。
命令支持 insert/backspace/editor_action，单次正文最多4096个 code point。
缓存最近256个序号结果，丢失响应时仅重试相同序号；不确定 IPC 结果也消耗序号，禁止重新执行。
M2 页面支持草稿、原生长按粘贴、串行发送、电视退格和对应的搜索/完成/下一项动作。
组合期间禁用发送；等待响应时可继续编辑，成功后只清理未被改写的发送快照。
最多重试同一 seq 一次，之后查询 `lastSeq + lastStatus`；保留序号不代表提交成功，
只有同 epoch/seq 且 `lastStatus=COMMITTED` 才能据此确认。未知结果保留草稿并停用旧连接。
同一标签页再次扫码会显式建立新连接，保留草稿，不自动发送；旧请求的迟到响应不能修改新状态。
电视二维码使用固定 ZXing core 3.5.3（Apache-2.0），连接成功后隐藏一次性码。
设备测试命令与独立手机放行步骤见 [TV 工具](../tools/tv-lab/README.md#m1-局域网会话回归)。

## M2 网页测试

固定 Node 22.22.0 与 Playwright 1.58.2；所有依赖只用于测试，APK 内的网页没有打包步骤和外部资源。

```bash
cd tests/tv-web
npm ci
npx playwright install chromium webkit
npm test
npm run test:browser
```

覆盖队列、组合输入、发送中继续编辑、丢响应、重新扫码、断线、HTTP 状态和窄屏。
Playwright Chromium/WebKit 是桌面浏览器引擎测试，不能写成真实 Android Chrome/iOS Safari 验收。
本机 Node 26.4.0 的浏览器 ZIP 解压曾挂起，使用锁定 Node 22.22.0 安装及运行恢复正常。

## TV 遥控器输入（M3）

电视 UI mode 或 Leanback 设备自动使用 `ime/tv/ui/TvInputView`，其它设备保留 `InputView`。
`focus/` 包不依赖 Android，负责布局、焦点和按压的生命周期；`TvRimeAdapter` 使用现有串行 Rime 队列，
TV job 使用 IME 的主线程 lifecycleScope（上游 RimeSession 的 scope 是 Dispatchers.Default），
JNI 仍由 RimeApi 自行调度。候选以当前页索引选择。只在当前窗口可见、引擎就绪且编辑器 revision 一致时接受激活。
Rime 提交/组合消息保留产生它的 TV revision，避免切框后的迟到输出；直接 InputConnection 操作在 suspend 后再次核对目标。

输入面板占 40% 屏高，手机二维码面板按其内容保留必要高度。方向键移动视觉焦点；确认只激活一次，
在退格键上长按允许延迟 450ms 后每 100ms 删除一次。返回依次退出手机/组合选择/光标/符号面板、取消拼音、隐藏键盘。
候选确认不触发 EditorInfo action；只有“搜索/完成/下一项”等功能键执行 action，多行字段插入换行。
设置入口打开现有 MainActivity；35%/40%/45% 高度选项、字号、启用引导与完整 TV 设置在 M4 实现。

```bash
python tools/tv-lab/dpad_lab.py --serial 192.168.5.7:5555 \
  --out build/tv-lab/m3-new-run \
  --apk /absolute/path/to/tv-debug.apk \
  --probe-apk tools/tv-lab/probe/build/outputs/apk/debug/trime-tv-probe-debug.apk
```

`--adb` 可显式指定 SDK 的 adb.exe。脚本只用遥控按键输入本地文本，通过辅助程序读取全部窗口的
`tv:<stable-id>` / selected 属性确认焦点，并用独立探针记录真实 InputConnection；LAN 回归单列。
默认运行全部场景，也可用 `--scenario core` / `--scenario edges` 分组复测。
必须使用新证据目录。最终检查 `result.json` 的 `completed` / `passed` 和 `restore.json`，
不可把中途通过的检查当作整轮完成。证据与待实测项见 [M3 验证](testing/2026-10-26-m3.md)。
