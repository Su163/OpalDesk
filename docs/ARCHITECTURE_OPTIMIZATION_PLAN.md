# OpalDesk 整体架构与 Clean Code 优化计划

切换前的代码通过仓库的 Clean Code 门禁，但仍有跨层循环依赖、同一端口在不同入口处理不一致、异步操作失败后无法正常重试等问题。优化目标是让各层职责清楚，让插件能独立演进，并减少跨端修改时漏改和回归的风险。

## 已确认范围

- 审查整体分层、插件、投屏、IP 与端口管理，并追踪窗口、输入、跨设备互联和接收端的相关依赖。
- **一次性切换新架构。** Moonlight 切到 Host API 4，移除旧插件适配。Binder 维持 v4，OpalCast 线上帧格式维持 v2，不让无关接收端因 HELLO 版本号被拒。
- 沿用仓库对无 Root 运行、签名验证、原生输入直通和窗口合成的约束。纯移动不触发 Binder 或显示器重设，媒体路径不增加逐帧 Binder 调用。

## 切换前的审查依据

基于 main 的 `079d61c7`。已运行 `python3 scripts/clean-code-gate.py full` 和 700 行预警扫描。以下运行时风险来自代码审查，尚未真机复现。

| 检查 | 结果 | 解释 |
| --- | --- | --- |
| [文件行数](../scripts/check-file-lines.py) | 1,665 个受检文件，0 个超限，82 个达到 700 行 | 包括测试、资源和工作流。按职责和变更风险安排拆分 |
| [守护进程依赖](../scripts/baselines/daemon-edges.txt) | 44 条包依赖，8 个包构成一个循环依赖组，组内 29 条边 | 覆盖 compositor、input、ipc、platform、plugin、root、sink、stream。root 表示 daemon 顶层包。此图只覆盖检查脚本扫描的 Java 包 |
| [Binder 与插件 ABI](../scripts/verify-architecture.py) | Binder v4 对齐 95 个事务 | full 未检查编译后的 SDK 二进制接口。[构建工作流](../.github/workflows/build.yml) 单独传入 --classes 检查 |
| [OpalCast](../scripts/verify-opalcast-wire.py) | v2 的 42 个帧编号及 8 个基准样本通过 | 还需单独验证真实连接、弱网重连、资源释放和延迟 |

## 优化建议

以下为候选方案，优先级反映故障影响和依赖关系。

### P0 会话准入与替换

- **区分主应用和分身。** [独立窗口启动](../bridge/src/io/github/lengsukq/opaldesk/daemon/stream/OpalCastStandaloneSessionHandler.java) 已区分 appUserId，但 [会话注册表](../bridge/src/io/github/lengsukq/opaldesk/daemon/stream/RemoteSessionRegistry.java) 的预审和注册都只按包名判断替换。同包不同用户可能互相挤掉。建议把现有 UserProfileAppPolicy.formatAppKey 生成的身份带进会话，验证同包不同用户并存、同一用户重连替换及满额拒绝。
- **明确拒绝原因。** 外部插件占用独占租约时，预审返回 false，[握手处理](../bridge/src/io/github/lengsukq/opaldesk/daemon/stream/RemoteAuthHandshakeHandler.java) 会误报会话数量超限。让预审和锁内注册复用同一套判断，保留最终复核。分别测试插件占用、满额、只读目录访问和并发切换。

### P0 设备发现与连接地址

- **修正发现注册状态。** [OpalPeerDiscovery](../helper/src/io/github/lengsukq/opaldesk/cast/OpalPeerDiscovery.kt) 在异步注册完成前就缓存监听器，失败后只记日志。同端口、同指纹再次注册会被跳过。区分注册中、成功和失败，验证失败可重试、停用后不复活、旧回调不会清理新注册。
- **让实际监听结果驱动广播和界面。** [DeviceTransactions](../bridge/src/io/github/lengsukq/opaldesk/daemon/ipc/DeviceTransactions.java) 已返回实际端口、指纹和绑定范围。[Helper](../helper/src/io/github/lengsukq/opaldesk/BridgeClientRemoteCast.kt) 读取后丢弃这些值，再刷新状态。建议由一个入口接收生效结果，避免不同界面自行拼接地址。保留重连后的状态校准。
- **统一连接端口的含义。** 显式输入 0 时，[Android 接收端](../receiver/src/io/github/lengsukq/opalcast/policy/ReceiverPolicy.kt) 拒绝，[手机互投入口](../helper/src/io/github/lengsukq/opaldesk/cast/PeerCastViewerActivity.kt) 截为 1，[Web](../site/cast/js/cast_session_transport.js) 回退到 19878。建议仅缺省时使用默认值，明确无效时提示。独立标记 ADB 动态转发端口，避免用端口数值猜测连接方式。
- **按用途选择地址。** 对照激活、局域网发现、USB 共享和公网 IPv6 的选址规则。共用网卡分类和跨端测试样例，保留各用途限制。覆盖多网卡、网络切换、IPv6 方括号、自定义端口及占用失败。IP 只用于寻址，设备信任仍依赖认证身份。

### P1 插件和投屏

- **收窄插件接口。** [MoonlightExtension](../bridge/src/io/github/lengsukq/opaldesk/daemon/plugin/sdk/MoonlightExtension.java) 的旧入口及协商接口暴露 GameStream 实现类型。复用[投屏 SDK](../plugins/PROJECTION-SDK.md)，将协议细节留给插件，宿主只提供资源和生命周期能力。若移除旧签名，按新 API 重编受影响插件，分别检查能否安装、读取设置、启动会话。保留已签名旧包与匹配宿主供回退，避免强制无关插件同步升级。
- **复用现有会话仲裁。** [RemoteSessionRegistry](../bridge/src/io/github/lengsukq/opaldesk/daemon/stream/RemoteSessionRegistry.java) 已管理桌面、独立窗口、互联会话及投屏独占租约。保留各角色差异，检查启动中断、重复关闭、过期回调及资源排空。当前 [Moonlight 恢复](../bridge/src/io/github/lengsukq/opaldesk/daemon/stream/GameStreamHost.java) 会关闭旧会话再启动，保留桌面需额外分离显示和传输生命周期。
- **拆开输出与协议的双向依赖。** sink 直接引用 OpalCastProtocol 和 VideoFrameBufferPool，stream 又使用具体输出实现。先明确编码配置、帧所有权和释放回调，再移动依赖。验证缓冲区只释放一次，比较同设备同场景的帧率、丢帧、输入延迟与内存。

### P2 窗口、输入、互联与持续检查

- 追踪 platform 与 compositor、input 的双向引用，区分实现核心接口和直接调用具体实现。优先分离显示调整策略与 Android 操作，回归多窗口、休眠恢复、拖动与直通输入。
- 依据[互联契约](INTERCONNECT_ARCHITECTURE.md)核验剪贴板所有权、IME 隔离、文件断点续传、权限撤销及重连后旧邀请失效。
- 为修复项补行为测试和依赖检查。逐批删除已消除的依赖边，保留 799 行上限。对新 SDK 做编译后接口校验，跨端共用地址解析样例。避免仅靠文件拆分或刷新基线通过检查。

## 切换与验收

- [当前依赖](DAEMON_ARCHITECTURE.md)为 55 条单向边、0 个循环组。验收需同时运行源码门禁、独立编译后的 SDK 校验和插件包隔离检查，不能只依赖开发机增量构建。
- [当前握手](../bridge/src/io/github/lengsukq/opaldesk/daemon/stream/RemoteAuthHandshakeHandler.java)仍要求协议版本完全一致。新架构不改变现有线格式，端口缺省与显式非法值按[共用样例](../shared/opalcast/test-vectors/cast-ports.tsv)区分。
- 新宿主与 Moonlight API 4 正式签名包需要配套交付，具体步骤见[插件版本管理](../plugins/README.md#独立版本管理)。旧版只能作为签名版本基线，临时验签包不能用于发布。IPv6、CarPlay、ICCOA 按各自的 API 独立演进。
- 自动回归不能代替设备验收。重连、真实解码和输入延迟仍需设备验证；短断线后保留原桌面不作为此次切换的默认承诺。
