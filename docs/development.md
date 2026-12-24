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
- `prepare-source.py` 幂等应用该补丁，并递归检查当前工作树中的 Rime 资源链接（包括 `cn_dicts/`）。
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
而非仅检查 APK 文件存在。GitHub Actions 已移除上游遗留 workflow，仅保留本项目的两个 workflow：
- [`.github/workflows/ci.yml`](../.github/workflows/ci.yml)（`CI`）：在 `ubuntu-24.04` 上并行执行 `web`（Node 22.22.0 + Playwright Chromium/WebKit）、`dictionary-and-tools`（`prepare-source.py`、`tools/tv-lab/tests`、词库校验与 `py_compile`）以及 `android-armv7`（缓存 `build/tv-dict-host` 与 `app/prebuilt/${BUILD_ABI}/librime_jni.so`，跑单测、Lint、ARMv7 Debug 构建、探针构建、`verify_apk.py` 并输出 `SHA256SUMS.txt`）。
- [`.github/workflows/release.yml`](../.github/workflows/release.yml)（`Release`）：推送 `v*` 标签或手动触发时先通过 `web` 与 `dictionary-and-tools`，再根据是否配置签名 secrets 自动构建正式签名 Release APK 或可直接安装的 Debug APK，自动标记 `-alpha` / `-beta` / `-rc` 为 Pre-release 并发布 APK 与 `SHA256SUMS.txt`。

TV 唯一随包默认方案是项目最小 `tv_pinyin`，使用固定雾凇 commit
`da1fbe602e38f26db846fa10120ee64c2b0324c0` 的 `8105/base/ext/tencent/others` 五表，
不加载上游脚本或扩展配置。来源原件、实际 SHA/字节数、GPL 和来源说明在
[`app/data/rime/tv-pinyin/`](../app/data/rime/tv-pinyin/)。Luna、stroke、旧 pinyin/essay 已从
TV assets 移除，历史数据源码仍保留。修改资源后执行：

```bash
python -m unittest discover -s tools/tv-lab/tests -p 'test_verify_tv_dictionary.py'
python tools/prepare-source.py
python tools/tv-lab/verify_tv_dictionary.py --root .
BUILD_ABI=armeabi-v7a ./gradlew :app:assembleDebug --console=plain
```

### TV 词库在构建主机编译

电视上不编译词库（实测 ARMv7 目标机完整五表首编译 331 s）。Gradle 任务 `generateTvPrebuilt`
（`preBuild` 依赖）运行 [`tools/tv-dict/generate_prebuilt.py`](../tools/tv-dict/generate_prebuilt.py)：
用 APK 同一 librime 子模块源码及其内置依赖构建主机 `rime_deployer`（[`host-deployer/`](../tools/tv-dict/host-deployer/)，
不含插件，缓存在 `build/tv-dict-host/`），编译 `app/data/rime/tv-pinyin/` 的固定源文件，输出
`tv_pinyin.{table,prism,reverse}.bin` 及编译后的 `tv_pinyin.schema.yaml`、`default.yaml`。
同输入多次生成逐字节相同。产物以 `lib/<abi>/libtvrime_*.so` 打包（`keepDebugSymbols` 不剥离），
安装器把它们解压到只读 nativeLibraryDir；`assets/tv_prebuilt.properties` 记录 id、librime 版本及各文件字节/SHA。
五表源文件和 `tv_pinyin.dict.yaml` 留在仓库，不再进入 APK。

主机需要 C/C++ 编译器、CMake 和 Ninja。CMake/Ninja 取自 `ANDROID_HOME/cmake/<版本>/bin`；
编译器从 PATH 查找，Windows 默认尝试 MSYS2 UCRT64（`C:/environments/msys64/ucrt64/bin`、
`C:/msys64/ucrt64/bin`），也可用 `TRIME_HOST_TOOLCHAIN` 指定 bin 目录；`PYTHON` 可覆盖解释器。
Boost 优先使用已解压的 `app/src/main/jni/boost`，缺失时按 `Boost.cmake` 的同一 URL 与 SHA256 下载。

冷启动时 `DataManager.tvPrebuilt` 只在私有 `tv-prebuilt/` 下创建指向安装文件的符号链接（按字节数核对，
不复制、不哈希），并作为 librime 的 `prebuilt_data_dir`/`staging_dir`。TV 原生启动走
`prebuiltOnly`：不调用 `start_maintenance`，只执行 `installation_update`，不会触发 workspace、
schema 或词典编译。因此 TV 不应用 `default.custom.yaml` 中的自定义 patch。

`checksums.json` 继续由现有 Gradle `generateDataChecksums` 生成，不手写。APK checker
按当前工作树逐字节核对全部 shared 资源，拒绝旧词库、额外 schema、Lua 扩展和任何 `.dict.yaml`，
并核对 APK 内每个 ABI 的预编译产物与生成清单一致、清单记录的源文件 SHA 与当前仓库一致、
librime 版本与子模块一致。TV 不复制 shared assets（运行时不读取），只删除旧版本遗留的托管文件。

## TV 初始化与迁移维护入口（M4 Task 2）

全进程入口为 `RimeDaemon.tvSetup`。Activity 使用 `SetupReason.Activity`，IME 使用
`ImeSession`；两者共享进行中的准备任务。`acquireTvSession()` 等待实际 Ready 后，才在短
daemon lock 内登记 session；兼容 `createSession()` 的 TV handle 在准备前不能启动 native。
`MainViewModel.tvSetupState` 与 service 的 `tvSetupState` 暴露同一 StateFlow。TV 的字母、候选和
扫码门槛同时检查实际 engine Ready 与 setup Ready，恢复备份也不开放 M4 输入。
每个 TV handle 的 `TvRimeSessionGate` 只创建一个准备任务，`run`/`runOnReady`/`runIfReady`
共用门槛；Failed/RestoredBackup 结束等待并给出 `TvSessionUnavailable`，销毁关闭门槛并唤醒
等待者，迟到 Ready 不能登记旧 handle。状态消息订阅使用 daemon 独立的只读 messageFlow。
prepare 意外异常或自身取消会在 handle 的 `preparationFailure` 中形成明确 Failed，并由
`TvSessionUnavailable` 保留原始 cause；后台任务不向应用 scope 泄漏异常。调用方取消不取消
共享准备；父 scope 正常取消继续传播 Cancellation，不伪装成初始化失败。

`ExplicitDeploy`、`UserSync`、Retry 和 restore 各自排入 `RimeMaintenanceMutex`，不与启动请求合并。
锁带协程上下文重入检查；backend 只能使用 `*InMaintenance` 内部阶段，不能调用公开 deploy/sync
或 acquire 再次进入外锁。startup 不再隐式复制 assets。复制、SHA、备份和阻塞 finalize 在 IO，
JNI 保持 Rime dispatcher。维护任务由应用 scope 持有，停止 engine 不会取消正在进行的迁移。
持久化文件操作统一使用 API 21 的 `TvRimeFileOps`：临时文件完成 fsync/SHA 校验后，通过
同目录 `android.system.Os.rename` 原子替换现有文件。rename 失败直接报错，保留旧文件，
不回退为“先删旧文件再移动”或覆盖复制。删除检查结果，路径白名单使用 canonicalPath 与
目录分隔符边界核对，拒绝根目录、相邻前缀和越界路径；生产路径不使用 API 26 的
`java.nio.file`。JVM 测试仅在平台 rename 接缝注入 JDK 原子移动实现，Android 生产实现仍为 Os.rename。
UserSync 保留 import → 真正的 native 用户同步完成 → 可选 export；直接 sync 不隐式导出，
`syncUserDataWithOptionalExport` 只由 coordinator 导出一次。失败不会导出未验证的数据。
已有真实 Ready 时 UserSync 不执行停机、迁移、资源同步或部署；若需要准备，先完成准备后再
执行本次 UserSync 自己的导入与同步。显式部署仍独立执行并遵守 skipImport。

仅从未选择过存储模式、没有现有文件或同步授权的 TV 安装在首个 session 前决定 APP_STORAGE。
已有外部模式先导入并确认全部复制成功，才快照和 patch，授权/模式不会被 fallback 清除。
迁移位于私有 `filesDir/tv-migrations/<id>/`：快照 shared、用户配置/词频数据库与 managed checksums，
manifest 记录版本、白名单相对路径、字节与 SHA；manifest 自身 SHA 和阶段同文件原子替换。
空间预检要求原件两倍（备份/临时副本）；TV 不复制 managed assets、不编译，故不再预留资源或编译预算。
没有任何可备份文件的全新安装只写一次 Complete manifest，跳过逐阶段持久化（目标机每次 fsync 约 250–450 ms）。

阶段为 Prepared → BackedUp → AssetsSynced → Deployed → Verified → Complete。
每阶段重启使用原备份幂等继续；只有实际 schema、词库版本、四个关键 compiled 文件与随包源
SHA 验证后完成。Ready 快速路径仍重新检查实际 engine/schema 与已验证索引/源文件的 SHA。
存在未完成 manifest 后不再导入外部源；BackedUp 后继续资源同步，AssetsSynced 后跳过已完成
的资源同步并继续部署。外部副本后续变化不覆盖正在恢复的原事务和 patch。
“部署”阶段只链接构建期产物、以 prebuiltOnly 启动 native、选择并验证 tv_pinyin，然后记录 Deployed；
每次冷启动都重新执行，阶段只前进、不倒退。就绪标记是廉价身份（词库版本、产物 id、安装路径与字节数、
`checksums.json` 的 SHA），不再对词典文件做 SHA；内容未变时不重写。setup 协程在 `Dispatchers.Default`
运行，不排队等待正在绘制首个 IME 视图的 Main。各步骤耗时保留在 backend 的 `stepMillis` 并写 Timber。
TV 上 IME 服务销毁时不关闭 engine（`RimeDaemon.destroySession` 直接返回），服务重建后无需再次准备。
IME 的 Rime 任务队列只由队列本身决定顺序：`postJob` 返回完成句柄，`join()` 不会提前启动 LAZY 任务，
所以候选读取、手机输入前的屏障不会插到尚未执行的按键之前。
`TvStartupTrace` 记录每次显示键盘到会话可用的时长，写入私有 `files/tv-startup-trace.jsonl`（电视无 logcat）：
`keyboardToUsableMs` 从 `onWindowShown` 起算，`drawnToUsableMs` 从键盘首帧绘制起算
（窗口在首帧绘制完成前不显示，用户此时才看到键盘），并附 setup 各步骤耗时。
恢复备份时以 `useTvPrebuilt = false` 启动备份自带的已编译产物，同样不编译。
`default.custom.yaml` 仅替换 patch 的 schema_list，保留其它键及备份原件；不转换 Luna 词频。
已完成迁移后若导入新的用户 patch，也先保存该版本原件；相同外部原件再次导入复用已有快照。
不支持无损局部编辑的内联/特殊缩进 patch 明确失败，保留原件供调整。

restore 先验证全部快照 SHA/路径，再恢复并验证旧 schema，持久化 restored 标记。
恢复时移除白名单根目录中快照以外的文件，避免新增数据库日志混入旧数据库；修改前先写 pending
恢复标记，只有 SHA 和实际旧 schema 均验证后才改为 verified，中断后保持非 Ready。
返回 `RestoredBackup`，Activity/IME 不自动重迁移；必须显式 Retry。原件保存在不可被 shared
checksum 清理的独立目录，恢复完成也不等于 M4 验收通过。
显式 Retry 开始修改前把恢复标记改为 retrying，失败后持久化阻止 Activity/IME 自动迁移，
并显示 `RESTORED_RETRY_FAILED`，不宣称修改后的数据仍是已恢复旧 schema；新 TV 成功验证
且本次请求的导出成功后才清除门槛。未验证完成的 restore 必须先显式重新恢复。

| 状态码 | 含义与处理 |
|---|---|
| `EXTERNAL_ACCESS_REQUIRED` / `EXTERNAL_IMPORT_FAILED` | 恢复原授权或访问后重试，保留外部策略 |
| `LOCAL_STORAGE_UNAVAILABLE` / `INSUFFICIENT_SPACE` | 恢复存储/腾出空间后重试，预检不改原件 |
| `CUSTOM_PATCH_UNSUPPORTED` | 保留备份，调整特殊 YAML patch 后显式重试 |
| `BACKUP_SOURCE_CHANGED` | Prepared 原件变化，检查数据后重试/恢复 |
| `MANIFEST_INVALID` / `BACKUP_PATH_REJECTED` / `BACKUP_CHECKSUM_FAILED` | 拒绝不完整或越界快照，不盲目恢复 |
| `BACKUP_INCOMPLETE` / `BACKUP_VERIFICATION_FAILED` | 保持非 Ready，检查备份/旧 schema |
| `RESTORED_RETRY_FAILED` | 恢复后的显式重试失败，保留门槛，须再次显式重试或恢复 |
| `SESSION_PREPARATION_FAILED` / `SESSION_PREPARATION_CANCELLED` | handle 准备意外失败/自身取消；保持输入关闭，诊断后销毁并重新获取 handle |
| `TV_SCHEMA_SELECTION_FAILED` / `TV_SCHEMA_INVALID` / `TV_RUNTIME_INVALID` | 保持输入关闭，可重试或恢复备份 |
| `USER_SYNC_FAILED` / `EXTERNAL_EXPORT_FAILED` | 同步/导出失败，不报告成功 |
| `INTERRUPTED` / `RESTORE_INTERRUPTED` / `<STAGE>_FAILED` / `RESTORE_FAILED` | 中断或底层异常，结合阶段和 backupId 诊断；未验证的恢复不自动继续 |

定向 JVM 验证使用完整类名，且检查 XML 中 testcase 数量大于零：

```bash
BUILD_ABI=armeabi-v7a ./gradlew :app:testDebugUnitTest \
  --tests 'com.osfans.trime.ime.tv.setup.TvRimeSetupCoordinatorTest' \
  --tests 'com.osfans.trime.ime.tv.setup.TvRimeMigrationTest' \
  --tests 'com.osfans.trime.ime.tv.setup.TvRimeSessionGateTest' \
  --tests 'com.osfans.trime.ime.tv.setup.TvRimeDeploymentResumeTest' \
  --tests 'com.osfans.trime.ime.tv.setup.TvRimeFileOpsTest' \
  -Pkotlin.compiler.execution.strategy=in-process -Pksp.incremental=false --max-workers=1
```

测试使用真实临时文件和 fake native backend；SAF、完整五表首次部署成本、真实 M3 数据与设备
进程终止恢复属于 Task 6，JVM 结果不代替这些设备证据。

## 包隔离与实机回归

Release applicationId 为 `io.github.paxtonpkj.trime.tv`，Debug 使用 `.debug` 后缀。
源码 namespace 保持 `com.osfans.trime`，以保留 JNI 类名和资源引用。
三个 provider authority 均使用 `${applicationId}` 前缀；IME 查询、广播 action、设置路由和文件分享使用运行时包名。
Manifest 中保留的 `com.osfans.trime.*` Activity / service / launcher alias 是类名；
系统组件由“应用包名 + 类名”标识，可以与官方包共存。

实机脚本与回退方式见 [tools/tv-lab](../tools/tv-lab/README.md)，
本轮构建、APK SHA、源码 SHA 和实际 IME ID 见 [M0 验收记录](testing/2026-10-22-m0.md)。
测试使用本轮快照，恢复默认与启用状态；保留用户 ADB 屏幕共享，不重启、不 kill-server、不清理全部转发。
本地 `build/` 证据、设备数据、用户词库和签名密钥不提交；Debug 签名由 Android Gradle 插件在开发机生成。
M0–M3 历史版本的首次初始化曾需选择应用专属存储并等待两套拼音索引；当前 TV 资源只有 `tv_pinyin`。
分钟级 Debug 部署耗时、就绪前输入直通等发现已记入 M4 的初始化改造要求。

### Android Debug 原生优化

Android 的 `CMAKE_BUILD_TYPE=Debug` 默认启用 `TRIME_OPTIMIZE_DEBUG_NATIVE`，在工具链已有 C/C++ Debug flags 后追加 `-O2 -g`。保留调试符号和断言，不增加 `NDEBUG`、fast-math，不改变 C++17、ABI 或静态 STL。Release 和 host 配置不进入该条件。以实际 `compile_commands.json` 的参数顺序核对最终优化级别，不能只看 CMakeCache：r4 的306个翻译单元均包含 `-O2 -g`，其中283个单元（包括 collector、Rime JNI 和 Lua C）最终为 `-O2`；OpenCC已有的23个单元仍随后显式追加 `-O0 -g3`。本次没有修改该第三方配置。

需要原始 Debug 优化级别时，直接配置 CMake 参数 `-DTRIME_OPTIMIZE_DEBUG_NATIVE=OFF`。通过 Gradle 调用时可用本地 init script 的 `androidComponents.finalizeDsl`，向 `android.defaultConfig.externalNativeBuild.cmake.arguments` 加入该 CMake 参数；项目没有对应的 `-P` 开关。普通变量追加不会写回或反复累加 cache flags。

例如保存下面内容到本地 `native-debug-off.init.gradle`，再将 `--init-script <该文件绝对路径>` 加到通常的 Gradle 构建命令：

```groovy
allprojects { project ->
    project.plugins.withId('com.android.application') {
        project.extensions.getByName('androidComponents').finalizeDsl { android ->
            android.defaultConfig.externalNativeBuild.cmake.arguments.add('-DTRIME_OPTIMIZE_DEBUG_NATIVE=OFF')
        }
    }
}
```

r3 实际库与源码编译命令的取证已证明 collector 原先只有 `-g`、没有 `-O`。r4 配置修复为完整五表部署提供优化构建，未改变词库、算法或300秒策略；设备离线，尚无 r4 首次部署成功、性能改善或原生 A/B 的运行结论。当前可引用的 r3 中文与 ASCII 实测范围、新 r4 固定产物及离线配置检查见 [M4 验收](testing/2026-10-27-m4.md)。

## 手机输入通路（M1 / M2）

输入视图顶部“手机输入”打开当前编辑器的临时 LAN 服务，显示二维码与手动配对地址。
配对令牌放 URL fragment，2 分钟一次性兑换；页面内存中的独立客户端令牌闲置 10 分钟失效，
状态轮询不续期。切换/重启输入连接、隐藏、销毁、视图/配置或网络变化都终止模式，需要显式重新打开。
所有有效输入框（含密码框和 `InputType.TYPE_NULL` 第三方框）均常驻显示并允许扫码输入；密码框本地输入仍默认英文/ASCII。Rime 未就绪时禁止激活。TV 上仍有组合时，可用遥控器选择“提交当前候选 / 取消拼音 / 继续本地输入”；非 TV 保持原提示。模式内暂时收起本地键盘，返回可结束。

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

输入面板默认占 40% 屏高，手机二维码面板按其内容保留必要高度；纵向由顶栏、候选行（weight 1）与主体区（weight 4）组成，移除底部功能栏。方向键移动视觉焦点；确认只激活一次，
在 `退格` 与并排 `◀` / `▶` 直按光标双键上长按允许延迟 450ms 后每 100ms 触发一次。返回依次退出手机/组合选择/符号面板、取消拼音、隐藏键盘。
左右侧栏之间以及手机组合选择条 3 个横向按钮支持横向首尾循环（例如 `中文/英文 ↔ ▶`）；所有纵向（`UP`/`DOWN`）移动与候选区首尾保持停止不循环。
顶栏闲置时显示 `"方向移动，确认输入，返回收起"`，输入拼音时通过 `formatPreeditWithCursor` 按 UTF-8 字节偏移显示 `▏` 光标位置；候选行两侧固定预留 `‹` / `›` 翻页箭头槽位（按 `hasPreviousPage` / `hasNextPage` 在 `INVISIBLE` 与 `VISIBLE` 间切换，不改变可用宽度、不设 `tv:` 无障碍 ID）。
候选确认不触发 EditorInfo action；只有“搜索/完成/下一项”等功能键执行 action，多行字段插入换行。
设置入口打开现有 MainActivity；35%/40%/45% 高度选项、字号、字母布局与完整 TV 设置在 TV 设置页实现。

主体区采用「左侧栏 : 中间 4 行字符区 : 右侧栏（2 : 10 : 2）」2D 并列布局，左右侧栏与中间 4 行水平对齐：
- 中间字符区第 0 行为常驻数字行 `1234567890`（`TvKeyRole.Number`），点击数字键在任何模式下均走 `insertLiteral`（先提交未上屏拼音再插入数字）；第 1–3 行为字母或符号。普通文本框初始焦点落在第 1 行首字母。
- 字母有两种布局：26 键 QWERTY（默认）和 a–z 顺序（`abcdefghi / jklmnopqr / stuvwxyz`），两者行数相同、键 ID 相同，从 TV 设置页切换“字母布局”后焦点留在原键上。所有字符键等宽，较短的行居中；英文非符号模式（`ascii && !symbols`）下利用第 3 行左侧留白槽位放置 `caps` 键（`小写` / `大写`，宽度 `1.5f` / `1.0f`），保持 26 个字母居中坐标与像素位置完全不变，开启 `大写` 后字母键显示并提交大写 `A–Z`。`TvFocusModel` 按同样的几何选择上下方向的最近键，纵向移动锁定水平锚点 `verticalAnchorX`（未触发左右横向移动时预选轨道恒定且上下原路返回），并用 `verticalPreviewKeys()` 为中间字符区每行上下即将落入的目标键（或候选区聚焦时的 `lastKey`）提供 `#2F3744` 底色 + `1dp` 半透明蓝框（`#883D8BFD`）预览；行首/行末按左/右进入对应侧栏行。
- 左侧栏依次为 `扫码输入`、`中文`/`英文`（直接显示当前状态并即时切换，TV 端不弹 1 秒临时提示）、`符号`/`ABC/拼音`、`设置`（所有有效输入框含密码框与 `InputType.TYPE_NULL` 第三方框均常驻显示并允许 `扫码输入`，密码框本地输入仍默认英文/ASCII）；右侧栏依次为 `退格`、并排 `◀ / ▶` 光标键、`空格`、`完成`。
外观为扁平风格（`TvPalette`）：纯色圆角键、无描边和阴影；字母键、数字键（`#23272F`）、功能键、激活功能键（`#2E3848` / `#7AB4FF` 粗体）、主操作“完成”、候选（左右 `10dp` 内边距）各用一种底色，
焦点为白底、`1.5dp` 强调色描边、粗体，不只靠颜色区分。按键是普通 `TextView`，不使用 AppCompat 包装。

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

## M4 当前验证与用户恢复说明（2026-10-28）

M4 已实现固定 `tv_pinyin` 五表、单飞准备/迁移、TV 引导设置和单行自动候选分页。上述 M3 小节保留历史接口含义，M4 不再有候选翻页按钮。最终候选 guard 与 JNI select 在同一 Rime dispatcher 阶段；r2 当批经 app clean、非增量和禁构建缓存验证，26 suites / 175 JVM（0 failures/errors）、Lint 0 errors / 89 warnings、ARMv7 与 AndroidTest 构建通过。固定 APK、当前设备范围和未完成项见 [M4 验收](testing/2026-10-27-m4.md)与[厂商能力表](testing/m4-vendor-matrix.md)，不能将部分通过标为完整 M4 验收。

普通用户在 TV 引导页或 TV 设置页进入“恢复系统输入法”，阅读当前恢复说明，再选“选择恢复目标”。本机保存的切换前基线是 unknown；界面列出的“系统输入法”只证明当前系统/预装候选身份，不证明它曾是原厂默认。选定目标后还须在系统选择器中确认该输入法，返回应用时以实际默认 ID 为准；取消或厂商拦截均不算完成。目标被禁用时先在系统输入法页启用，再选为默认；目标失效时按当前候选重新选择，不按未知历史补造包名。具体本机往返结果以验收记录为准，其他品牌未测。

本机已通过 ADB DPAD 在真实系统 Picker 中从 TV 切到 Skyworth，再从 TV 设置的“引导 / 标准测试框”进入“选择默认输入法”回选 TV，并分别核对实际 default。该机公开 `INPUT_METHOD_SETTINGS` Intent 实测不可解析；普通启用页及从禁用到启用的路线不能承诺可用，不能把 Picker 往返推广为全部系统设置支持。

旧 cc370… 调试包因 RimeDaemon 委托 DEX 缺 `selectCandidateIfCurrent` 转发而触发 AbstractMethodError，已经失效，仅留取证。历史固定 [r2 主 APK](../build/tv-lab/m4-final-20261028-r2/TrimeTV-M4-debug.apk) SHA 为 `e08d0d77f4e4e2e5da614b67d7c596490879ef6a27a6bdd2d44a0239507525b8`；显式转发、真实生成代理的34方法边界测试及 class/DEX 核对均通过。该包 ADB DPAD 基本中文单次确认 commit1/action0、PID不变，前后页边界、多行与密码局部回归通过；Ready 导航 smoke 和产品 Picker 往返也已通过。最后页、长词/完整异步与字体设备矩阵、fresh/真实M3升级、故障与真实还原、完整部署性能、实体遥控器/真实手机/共享主动操控仍未测。

开发者可手动辅助恢复。先用 `adb -s 192.168.5.7:5555 shell ime list -a -s` 及 `settings get secure enabled_input_methods` 核对实际已安装、已启用的 ID。28 日本轮快照中真实已启用的系统候选为 `com.skyworth.tianciime/.service.TianciImms`，TV Debug 为 `io.github.paxtonpkj.trime.tv.debug/com.osfans.trime.ime.core.TrimeInputMethodService`；例如用户明确选择前者时，可手动运行：

```bash
adb -s 192.168.5.7:5555 shell ime set com.skyworth.tianciime/.service.TianciImms
adb -s 192.168.5.7:5555 shell settings get secure default_input_method
```

ID 必须来自当轮设备快照，未启用时需先经系统设置启用；另一设备不能照抄。若本轮原默认为 TV Debug，测试结束应恢复其真实 ID，并复核默认、启用项、硬键盘显示、映射和前台。App 不运行 ADB，也不卸载/禁用系统 IME；ADB 恢复记录不能替代产品恢复能力。

迁移失败若提供“恢复迁移前备份”，先核对私有 `files/tv-migrations/<id>/manifest` 记录及每份 SHA，再通过产品恢复流程逐项原子还原。成功进入独立 `RestoredBackup`，不表示 TV 词库 Ready，字母/候选/扫码仍关闭；只有用户显式重试并验证新词库才回到 Ready。28 日另存的 `build/tv-lab/m4-backup-20261028/{private.tar,external.tar,installed.apk}` 是取证归档，不是已经演练成功的恢复包；先验证索引与归档 SHA、保存当前数据，再由明确的恢复方案处理，不能直接覆盖正在使用的数据。不把清数据或重装建议为数据恢复。

### 2026-12-24 M4 收尾基线

M4 已于 2026-12-24 完成文档收尾（含 12 月键盘 UX 迭代 `74495c5d`、`499dbc8b`、`55ac84a0` 及工作树待提交的常驻扫码入口修复）。最新本地离线验证基线（2026-12-19，未连接电视）：`:app:testDebugUnitTest` **28 suites / 176 JVM tests**（0 failures / 0 errors / 0 skipped）、Lint **0 errors / 89 warnings**、ARMv7 Debug APK SHA-256 `9157ad340b954cb263b697e6b380e8171ef3ebe913e39714e0d672ef7e155067`、`verify_apk.py` 退出码 0、`py_compile` 退出码 0、`tests/tv-web` 14/14 通过、`git diff --check` 返回 0。用户确认改版前包体在电视日常使用及扫码手机输入均正常，豁免本次仅改显示/准入条件的电视复测；剩余 6.2–6.5 正式真机矩阵（真实 M3 升级、故障注入/还原、禁用→启用、候选边缘/字体设备矩阵、完整磁盘/内存/帧时间采样、M4 实体遥控/共享操控及他牌电视）仍诚实保留未测标记，详见 [M4 验收记录](testing/2026-10-27-m4.md#2026-12-24-m4-收尾用户日常使用放行与常驻扫码入口)。
