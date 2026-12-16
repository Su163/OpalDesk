# HiCar 连接助手（实验）

这是 OpalDesk 主端的签名插件。它检查车机广播、手机条件，并引导用户进入手机原有的 HiCar。**它不能把不支持 HiCar 的手机变成 HiCar 发送端，也不投送 OpalDesk 桌面。** 需要兼容的车机以及本身支持 HiCar 的手机；请在驻车时操作。

## 使用

1. 使用支持 `hicar` 的 OpalDesk 主端和配套守护进程，在插件中心安装对应渠道的签名包，点「打开连接助手」。没有发布资产的渠道不具备在线安装条件。
2. 选择「无线」或「数据线」。无线时开启蓝牙和 WLAN，在车机打开 HiCar；使用数据线时连接支持数据传输的 USB 接口。返回助手后自动复查，也可以点「重新检查」。
3. 主按钮根据实际状态打开手机设置、应用信息、蓝牙、WLAN 或可启动的预装 HiCar 客户端。仅在系统配对弹窗中确认车机和输入连接码，助手不采集配对码。最终连接状态以系统和车机为准。

### 诊断信息怎么看

- 无线模式可主动检查附近车机信号。安卓 12 及以上使用附近设备扫描权限，安卓 11 需要精确位置权限并开启定位。只检查与公开实验项目一致的一种 BLE 广播结构；不保存地址、名称、定位或数据包。发现、超时、取消、离开前台或收起面板都会停止检查，单次最多 8 秒。发现疑似广播不代表设备可信或已配对；没有发现也不排除其他广播格式。
- USB 只检查 Android 向本应用公开的配件列表。识别到配件不等于识别到车机，没有配件也不等于未插线。不会获取 USB 控制权或与系统 HiCar 抢占接口。
- 「接收系统连接状态」默认关闭。开启后，只在面板存续期间接收系统 HiCar 的受保护启停事件。仅当预装组件声明了仅签名权限时注册，并核对可用的发送方身份。部分系统不转发给普通应用，此时没有回执。最近一次事件不是持续在线证明。
- 非预装的同名应用不会被拉起。未检测到系统 HiCar 时仍能排查无线广播，但无法代替系统完成配对。

## 开发和验证

`hicar` 只使用 Host API 1 的声明式设置，固定面板为 `hicar.system_link`。没有 native、Helper 连接器或媒体提供者。插件包不包含华为 SDK、凭据、车机固件或其他项目的程序代码。安卓适配层位于宿主，按需访问系统服务；没有新增常驻服务。

```sh
bash scripts/verify-android.sh -PofficialPluginMode=official :bridge:stageHicarPluginPayload :bridge:test --tests '*Plugin*' :helper:testDebugUnitTest --tests '*HiCar*' --tests '*OfficialPlugin*'
python3 scripts/build-plugins.py hicar --channel beta --dry-run
bash scripts/verify-official-plugin-build.sh --bridge-only
```

真机验收需分别覆盖受支持手机与原厂车机的无线和有线配对、权限拒绝、切回后台、断线重连、未知设备及不支持 HiCar 的手机。包校验和模拟测试不代替真机验收。

## 参考和接入边界

- [华为连接指引](https://consumer.huawei.com/cn/support/content/zh-cn16109909/)与 [HiCar 官方合作入口](https://developer.huawei.com/consumer/cn/HiCar/)。
- [开发者 Codelab](https://developer.huawei.com/consumer/cn/codelab/HUAWEIHiCar/index.html) 描述应用接入与启停事件；[示例](https://github.com/huaweicodelabs/HiCar) 是应用服务接入，并非通用安卓手机的发送协议。实际业务接入需按官方要求取得相应授权及 SDK。
- [hicar-android-receiver](https://github.com/huducat586/hicar-android-receiver/blob/main/app/src/local/hicarlab/DiscoveryBeacon.java) 与 [CarLink 实验](https://github.com/Aki894/CarLink/tree/main/experiments/hicar) 研究的是车机侧；此处仅独立实现其公开 FDEE 广播格式的有限识别，不把它当作配对协议。
