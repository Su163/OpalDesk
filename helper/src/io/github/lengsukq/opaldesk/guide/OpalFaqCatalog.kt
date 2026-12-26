package io.github.lengsukq.opaldesk.guide

import java.util.Locale

/**
 * Category filter tabs for the built-in OpalDesk FAQ catalog.
 */
enum class OpalFaqCategory(
    val zhLabel: String,
    val enLabel: String,
) {
    ALL("全部", "All"),
    TOUCH_INPUT("触控与键鼠", "Touch & Input"),
    CAST_CONNECTION("投屏与连接", "Cast & Network"),
    DISPLAY_ACTIVATION("显示与激活", "Display & Setup"),
    DESKTOP_WINDOWS("桌面与窗口", "Desktop & Windows"),
    INTERCONNECT("跨设备互联", "Interconnect"),
    PLUGINS_UPDATES("插件与更新", "Plugins & Updates"),
    ;

    fun label(locale: Locale = Locale.getDefault()): String =
        if (OpalFaqCatalog.isChineseLocale(locale)) zhLabel else enLabel
}

/**
 * Structured, pure-Kotlin FAQ entry supporting bilingual display and keyword search.
 */
data class OpalFaqEntry(
    val id: String,
    val category: OpalFaqCategory,
    val question: String,
    val summary: String,
    val steps: List<String>,
    val keywords: List<String>,
)

/**
 * Pure-JVM testable bilingual FAQ catalog and filtering engine for OpalDesk `:helper`.
 *
 * Keeps the highest-frequency troubleshooting entry (unresponsive touch / USB debugging)
 * pinned at index 0 in both Simplified Chinese and English catalogs.
 */
object OpalFaqCatalog {
    const val ID_TOUCH_UNRESPONSIVE = "touch_unresponsive"
    const val ID_MOUSE_CURSOR_MISSING = "mouse_cursor_missing"
    const val ID_CUSTOM_KEY_MOUSE_HIJACK = "custom_key_mouse_hijack"
    const val ID_MOUSE_RIGHT_CLICK_BACK = "mouse_right_click_back"
    const val ID_DEX_IME_KEYBOARD = "dex_ime_keyboard"
    const val ID_WIRELESS_CAST_NETWORK = "wireless_cast_network"
    const val ID_ACTIVATION_PAIRING_STUCK = "activation_pairing_stuck"
    const val ID_APP_ASPECT_DPI = "app_aspect_dpi"
    const val ID_SCREEN_OFF_DISCONNECT = "screen_off_disconnect"
    const val ID_AUDIO_ROUTING = "audio_routing"

    fun isChineseLocale(locale: Locale = Locale.getDefault()): Boolean =
        locale.language.equals("zh", ignoreCase = true)

    fun categories(): List<OpalFaqCategory> = OpalFaqCategory.entries

    fun entries(locale: Locale = Locale.getDefault()): List<OpalFaqEntry> =
        if (isChineseLocale(locale)) ZH_ENTRIES else EN_ENTRIES

    fun filterEntries(
        entries: List<OpalFaqEntry>,
        category: OpalFaqCategory = OpalFaqCategory.ALL,
        query: String = "",
    ): List<OpalFaqEntry> {
        val byCategory = if (category == OpalFaqCategory.ALL) {
            entries
        } else {
            entries.filter { it.category == category }
        }
        val tokens = query
            .trim()
            .lowercase(Locale.ROOT)
            .split(Regex("\\s+"))
            .filter { it.isNotEmpty() }
        if (tokens.isEmpty()) return byCategory
        return byCategory.filter { entry ->
            val haystack = buildSearchableText(entry)
            tokens.all { token -> haystack.contains(token) }
        }
    }

    fun search(
        query: String = "",
        category: OpalFaqCategory = OpalFaqCategory.ALL,
        locale: Locale = Locale.getDefault(),
    ): List<OpalFaqEntry> = filterEntries(entries(locale), category, query)

    private fun buildSearchableText(entry: OpalFaqEntry): String = buildString {
        append(entry.id)
        append(' ')
        append(entry.category.zhLabel)
        append(' ')
        append(entry.category.enLabel)
        append(' ')
        append(entry.question)
        append(' ')
        append(entry.summary)
        for (step in entry.steps) {
            append(' ')
            append(step)
        }
        for (kw in entry.keywords) {
            append(' ')
            append(kw)
        }
    }.lowercase(Locale.ROOT)

    val ZH_ENTRIES: List<OpalFaqEntry> = listOf(
        OpalFaqEntry(
            id = ID_TOUCH_UNRESPONSIVE,
            category = OpalFaqCategory.TOUCH_INPUT,
            question = "无法触控 / 桌面窗口点击无响应",
            summary = "确认引擎已连接及系统输入授权正常，优先使用自动输入模式。",
            steps = listOf(
                "打开手机「系统设置 → 开发者选项」，确认已开启「USB 调试」。",
                "若系统提供额外的 USB 调试输入授权，请检查对应授权。原生 Android 不一定提供此选项。",
                "返回主控制台确认引擎已连接，在底层引擎配置中优先使用自动输入模式。UHID 仅在系统允许访问时可用。",
                "若仍无法输入，请提交诊断日志，并注明激活方式、输入模式及使用场景。",
            ),
            keywords = listOf(
                "触控", "点击", "无响应", "没反应", "USB调试", "USB 调试", "安全设置",
                "HyperOS", "MIUI", "小米", "OPPO", "ColorOS", "禁止权限监控", "uhid", "守护进程",
            ),
        ),
        OpalFaqEntry(
            id = ID_MOUSE_CURSOR_MISSING,
            category = OpalFaqCategory.TOUCH_INPUT,
            question = "外接鼠标光标消失或无法识别",
            summary = "先区分正在控制本机桌面、有线显示器还是投屏。鼠标目标和应用打字焦点是两件事。",
            steps = listOf(
                "在 DeX 设置搜索「键鼠跟随当前工作区」，默认开启。想回到手机，在「外接鼠标默认目标屏」选「手机本机屏」；手动选择优先。",
                "在本机或有线桌面点击要打字的应用。若鼠标仍在手机上，检查默认目标是否为「外接 DeX 屏」。普通键鼠不需要打开实验室的笔／触屏路由。",
                "投屏桌面请从本轮会话打开手机触控板，再点击目标窗口。普通镜像或没有控制入口的接收器不会凭空获得反控能力。",
                "单应用投屏请打开手机「画面」预览，左键点击或拖动相当于触摸，不支持原生右键或滚轮。点文本框后键盘仍随系统焦点；打不了字时用接收端键盘。",
                "若仍无响应，在 DeX 设置搜「外接设备诊断」，确认已识别 USB 或蓝牙设备。若系统把设备分配给了其他屏幕，可先用手机触控板操作。",
            ),
            keywords = listOf(
                "鼠标", "光标", "消失", "无法识别", "外接键鼠", "键盘", "会话绑定", "路由", "优先外接屏", "蓝牙鼠标", "USB鼠标",
            ),
        ),
        OpalFaqEntry(
            id = ID_CUSTOM_KEY_MOUSE_HIJACK,
            category = OpalFaqCategory.TOUCH_INPUT,
            question = "自定义鼠标侧键 / 快捷键劫持与录制",
            summary = "在快捷键设置中可一键录制任意键盘按键与小众鼠标侧键，USB 与无线投屏均通用。",
            steps = listOf(
                "进入控制台「显示 → 键盘快捷键 → 自定义键鼠劫持」，点击「+ 添加劫持映射」。",
                "在录制弹窗内直接按下想绑定的键盘组合键或鼠标侧键（含小众宏侧键），选择目标桌面动作并保存。",
                "录制完成后，USB 有线投屏、局域网无线投屏与本机外接键鼠均会自动生效。",
                "注意：系统级保留组合键（如电源/截屏热键）或浏览器独占热键由系统/浏览器优先截获，无法被应用层完全接管。",
            ),
            keywords = listOf(
                "侧键", "鼠标侧键", "快捷键", "劫持", "录制", "按键映射", "自定义", "热键", "浏览器",
            ),
        ),
        OpalFaqEntry(
            id = ID_MOUSE_RIGHT_CLICK_BACK,
            category = OpalFaqCategory.TOUCH_INPUT,
            question = "WPS、Office 或浏览器中右键变成返回",
            summary = "内置右键返回默认开启，可让指定应用使用原生右键，或关闭该规则。",
            steps = listOf(
                "在桌面设置搜索「键鼠映射」，编辑「Mouse Right → Back（右键返回）」规则。",
                "在「不使用此映射的应用」勾选 WPS 等应用，确认选择后保存；其他应用保留原有映射。",
                "如果所有应用都希望使用原生右键，就关闭「右键返回」这条规则，不用关闭其他快捷键。",
                "应用排除适用于本机和外接屏桌面窗口。若仍有左键黏滞、双击或滑动选字，请附诊断日志，并注明应用、输入设备和问题发生时间。",
            ),
            keywords = listOf("WPS", "Office", "右键", "右键菜单", "返回", "上下文菜单", "排除", "左键黏滞"),
        ),
        OpalFaqEntry(
            id = ID_DEX_IME_KEYBOARD,
            category = OpalFaqCategory.TOUCH_INPUT,
            question = "DeX 输入法或实体键盘无法正常打字 / 切换中英文",
            summary = "检查 DeX 锁定输入法、投屏直通与实体键盘策略，并避免自定义键鼠映射与常用打字快捷键冲突。",
            steps = listOf(
                "进入控制台「显示 → DeX 输入法」，确认目标锁定输入法及实体键盘软键盘显示策略设置正确。",
                "若键盘只在手机出现，Android 可能不允许在该虚拟屏显示系统键盘。先点投屏中的输入框，再点 OpalCast 接收端工具栏的「键盘」；要用直输，可在手机系统键盘设置里启用 OpalDesk 输入法。切换强制显示位置不能解除系统限制。",
                "连接蓝牙或 USB 实体键盘后，可使用 Shift+Space、Ctrl+Space 或地球键在当前窗口内切换中英文。",
                "若出现按键被吞或无法上屏，前往「显示 → 键盘快捷键」检查是否启用了冲突的自定义键鼠劫持映射或全局热键。",
                "部分应用首次切窗时需点击一次输入框重新获取焦点。",
            ),
            keywords = listOf(
                "输入法", "实体键盘", "物理键盘", "打字", "中英文", "候选栏", "IME", "键盘", "锁定输入法",
            ),
        ),
        OpalFaqEntry(
            id = ID_WIRELESS_CAST_NETWORK,
            category = OpalFaqCategory.CAST_CONNECTION,
            question = "无线投屏搜不到设备 / 连接超时 / 画面卡顿",
            summary = "确保设备同处一个局域网、关闭 AP 隔离与 VPN 干扰，优先使用 5GHz Wi-Fi 或 USB 共享网络。",
            steps = listOf(
                "确认发射端与接收端已连接同一局域网 Wi-Fi，且发射端已在「跨设备互联 → 共享本机」开启局域网共享开关。",
                "检查路由器后台是否开启了「AP 隔离 / 访客网络」，同时暂时关闭手机和电脑上的 VPN 或全局代理分流。",
                "若自动发现仍搜不到设备，可直接在「连接设备 → 手动输入 IP 地址连接」填入对方显示的 IP:端口。",
                "画面卡顿或延迟偏高时，优先切换至 5GHz Wi-Fi，或改用数据线开启「USB 网络共享直连」获得更低延迟。",
            ),
            keywords = listOf(
                "无线投屏", "搜不到", "连接超时", "卡顿", "延迟", "局域网", "AP隔离", "VPN", "5GHz", "USB共享", "IP",
            ),
        ),
        OpalFaqEntry(
            id = ID_ACTIVATION_PAIRING_STUCK,
            category = OpalFaqCategory.DISPLAY_ACTIVATION,
            question = "激活失败 / 无线调试配对一直转圈",
            summary = "核对最新的 6 位配对码与动态端口，重启无线调试开关，或改用 Shizuku / PC ADB 激活。",
            steps = listOf(
                "在系统「开发者选项 → 无线调试 → 使用配对码配对设备」中核对当前 6 位配对码与端口号（每次重新打开弹窗端口都会变化）。",
                "配对时建议用分屏或悬浮通知栏填写，切勿完全关闭无线调试配对弹窗。",
                "若长时间转圈，请先关闭再重新打开系统「无线调试」开关，并确保手机已连接 Wi-Fi。",
                "也可以直接切换使用 Shizuku 一键授权，或通过电脑执行 ADB 激活命令完成启动。",
            ),
            keywords = listOf(
                "激活", "失败", "无线调试", "配对", "转圈", "配对码", "端口", "Shizuku", "ADB",
            ),
        ),
        OpalFaqEntry(
            id = ID_APP_ASPECT_DPI,
            category = OpalFaqCategory.DISPLAY_ACTIVATION,
            question = "部分 App 画面比例异常、黑边或字体过小",
            summary = "应用内容缩放、窗口大小和外屏信号是三件事：先分清是字太小、布局没变还是画面留边。",
            steps = listOf(
                "在窗口标题栏或菜单打开应用显示设置，调文字和控件的百分比，松开后保存。不想改变应用内容时，只调整窗口大小。",
                "应用按窗口空间自动布局，无须选手机或平板预设。若改变窗口后仍未切换单双栏，可从菜单重新加载该应用。",
                "外屏留边时，比较桌面画布与显示器报告的实际输出。例如 1920×1280 的画布在 1920×1080 的信号里等比显示，仍可能留边。",
                "若电视画面边缘被裁切，可在「外接屏与无线投电视」中微调 0–6% 防裁边安全边距（Overscan）。",
            ),
            keywords = listOf(
                "比例", "黑边", "字体", "过小", "DPI", "分辨率", "竖屏", "平板", "缩放", "Overscan", "便携屏",
            ),
        ),
        OpalFaqEntry(
            id = ID_SCREEN_OFF_DISCONNECT,
            category = OpalFaqCategory.CAST_CONNECTION,
            question = "熄屏投屏黑屏或后台断连",
            summary = "配置电池无限制、锁定后台与防杀白名单；无线投电视优先使用「暗屏触控」。",
            steps = listOf(
                "进入手机「系统设置 → 应用管理 → OpalDesk → 省电策略」，设置为「无限制 / 允许后台高耗电」。",
                "在系统最近任务界面下拉或点击菜单「锁定」OpalDesk，并将其加入系统管家的自启动与防清理白名单。",
                "无线投屏（尤其是 Miracast 投电视）时，部分机型物理息屏会导致画面冻结或断连，建议优先使用触控板顶部的「暗屏触控」。",
                "退出 DeX 自动亮屏；软黑屏期间可双击屏幕、双击音量+或同时按音量±唤醒主机屏幕。",
                "如需尝试保留锁屏后的投屏连接，可开启「实验室 → 锁屏时尝试保留投屏连接（Beta）」（默认关闭，重新开始投屏生效）。仅独立桌面和单应用投屏、Android 13+ 且系统允许时可用；应用可能被系统锁定，需解锁手机后再继续操作。镜像投屏仍跟随锁屏。息屏并不等于锁屏。",
            ),
            keywords = listOf(
                "熄屏", "息屏", "黑屏", "断连", "后台", "杀后台", "电池", "省电", "白名单", "暗屏触控",
                "自动亮屏", "音量键", "唤醒", "锁屏", "锁屏投屏",
            ),
        ),
        OpalFaqEntry(
            id = ID_AUDIO_ROUTING,
            category = OpalFaqCategory.CAST_CONNECTION,
            question = "投屏无声音或手机与大屏音频路由不对",
            summary = "在设置中切换音频分流模式，并确认系统媒体音量与对端播放设备正常。",
            steps = listOf(
                "进入控制台「设置 → 音频分流与远程媒体」，按需选择「按应用分流」「全部输出至投屏端」或「仅保留在手机」。",
                "检查手机媒体音量与电脑 / 电视端扬声器是否静音或被切到了其他音频输出设备。",
                "切换音频路由模式后，若正在播放的个别应用未立即切换，可暂停后重新播放或重连投屏会话。",
            ),
            keywords = listOf(
                "声音", "音频", "无声", "静音", "分流", "串音", "扬声器", "audio",
            ),
        ),
        OpalFaqEntry(
            id = "shizuku_setup",
            category = OpalFaqCategory.DISPLAY_ACTIVATION,
            question = "Shizuku 如何激活？重启后失效怎么办？",
            summary = "先启动 Shizuku 服务，再授权 OpalDesk。",
            steps = listOf("打开 Shizuku，按提示通过无线调试或 Root 启动服务。", "回到 OpalDesk 的 Shizuku 激活栏授权并启动引擎。", "非 Root 模式重启手机后通常需要重新启动 Shizuku；可查看激活页 B 站视频教程。"),
            keywords = listOf("Shizuku", "激活", "重启", "教程"),
        ),
        OpalFaqEntry(
            id = "engine_reactivate",
            category = OpalFaqCategory.DISPLAY_ACTIVATION,
            question = "引擎断开或升级后提示重新激活？",
            summary = "更新后可能需要重启引擎。",
            steps = listOf("先保存工作，查看控制台引擎状态。", "确认 Shizuku 服务和授权正常，重新激活。", "仍失败时提交日志并描述激活方式和系统版本。"),
            keywords = listOf("引擎", "断开", "更新", "守护进程"),
        ),
        OpalFaqEntry(
            id = "usb_cast",
            category = OpalFaqCategory.CAST_CONNECTION,
            question = "USB 有线投屏失败怎么办？",
            summary = "检查数据线、接收端与 ADB 授权。",
            steps = listOf("确保主机引擎已经激活，使用支持数据传输的线材。", "确认 USB 连接方式和主机上的 ADB 授权。", "重新插拔数据线，并核对两端版本。"),
            keywords = listOf("USB", "有线", "ADB", "数据线"),
        ),
        OpalFaqEntry(
            id = "moonlight_discovery",
            category = OpalFaqCategory.CAST_CONNECTION,
            question = "Moonlight 搜不到设备或配对失败",
            summary = "普通无线投屏不会启动 Moonlight，需要单独启用插件服务。",
            steps = listOf("在官方插件中心安装 Moonlight，在手机的「设置 → 实验室」启用服务，然后回插件中心配对。", "确保两端处于同一局域网，发现失败时手动添加主机显示的 IP。", "首次配对输入客户端显示的 PIN，仍失败请选择 Moonlight 场景提交日志。"),
            keywords = listOf("Moonlight", "搜索", "发现", "mDNS", "PIN"),
        ),
        OpalFaqEntry(
            id = "peer_trust",
            category = OpalFaqCategory.CAST_CONNECTION,
            question = "连接时反复要求信任或配对",
            summary = "设备身份变化可能导致需要重新配对。",
            steps = listOf("核对主机和接收端版本及连接设备。", "检查已信任设备，不要随意清除应用数据。", "同一设备反复弹窗时提交两端日志。"),
            keywords = listOf("信任", "配对", "重连"),
        ),
        OpalFaqEntry(
            id = "window_memory",
            category = OpalFaqCategory.DESKTOP_WINDOWS,
            question = "窗口位置、大小或横竖屏没有恢复？",
            summary = "窗口记忆优先于新应用默认比例。",
            steps = listOf("在 DeX 窗口设置中确认窗口记忆开启。", "手动调整窗口后关闭并重新打开验证。", "若仅特定分辨率、分身或任务组异常，请描述场景并提交日志。"),
            keywords = listOf("窗口记忆", "横竖屏", "位置", "大小", "分身"),
        ),
        OpalFaqEntry(
            id = "stage_groups",
            category = OpalFaqCategory.DESKTOP_WINDOWS,
            question = "台前调度、任务组和工作台怎么用？",
            summary = "通过台前调度切换工作组，任务组组织常用窗口。",
            steps = listOf("在 DeX 设置或控制中心开启台前调度。", "通过侧边缩略图切换任务组，按需配置顶部栏和 Dock。", "使用工作台或任务组保存常用窗口布局。"),
            keywords = listOf("台前调度", "任务组", "工作台", "Dock"),
        ),
        OpalFaqEntry(
            id = "native_input",
            category = OpalFaqCategory.TOUCH_INPUT,
            question = "某些 App 鼠标滚轮、触摸或键盘异常",
            summary = "优先原生输入，排查焦点和快捷键冲突。",
            steps = listOf("确认当前窗口焦点，尝试其他应用。", "临时关闭冲突的自定义键鼠映射。", "反馈具体 App、输入设备和投屏方式。"),
            keywords = listOf("滚轮", "原生直通", "鼠标", "键盘"),
        ),
        OpalFaqEntry(
            id = "clipboard_files",
            category = OpalFaqCategory.INTERCONNECT,
            question = "跨设备剪贴板和文件传输没生效",
            summary = "确认连接支持该能力并检查权限。",
            steps = listOf("更新两端至兼容版本并建立信任连接。", "检查剪贴板同步、文件传输入口和文件访问权限。", "反馈文件类型、大小、发送方向和断线情况，并附两端日志。"),
            keywords = listOf("剪贴板", "文件", "传输", "中转站"),
        ),
        OpalFaqEntry(
            id = "plugins_install",
            category = OpalFaqCategory.PLUGINS_UPDATES,
            question = "如何安装、更新和卸载插件？",
            summary = "官方插件按需安装，与主程序更新独立。",
            steps = listOf("激活引擎后进入手机的官方插件页。车机连接器和 AirPlay 即使列在正式目录中，功能仍属实验性。", "输入实验室使用单独的 .opinput 签名数据包：主程序和插件渠道都选内测，再到输入实验室检查更新或导入。", "提示不兼容时核对主程序与插件版本。", "先断开使用中的插件会话，Moonlight 原生库已加载时按提示重启引擎。"),
            keywords = listOf("插件", "安装", "更新", "卸载", "Moonlight", "IPv6", "CarPlay", "ICCOA", "AirPlay", "输入实验室", "手柄", "遥控器"),
        ),
        OpalFaqEntry(
            id = "beta_channel",
            category = OpalFaqCategory.PLUGINS_UPDATES,
            question = "如何切换正式版和内测版？",
            summary = "版本更新设置支持自主切换并保存选择。",
            steps = listOf("在控制台版本更新设置中选择正式版或内测版。", "正式通道只检查正式版，内测通道检查内测构建。", "切回较旧正式版时 Android 可能限制降级，先备份数据，不要直接卸载。"),
            keywords = listOf("正式版", "内测版", "更新通道", "beta"),
        ),
        OpalFaqEntry(
            id = "feedback_logs",
            category = OpalFaqCategory.PLUGINS_UPDATES,
            question = "如何提交有效的诊断日志？",
            summary = "问题发生后尽快提交，写清复现步骤和使用场景。",
            steps = listOf("打开诊断日志或问题反馈并选择场景。", "跨设备投屏问题同时提供主机与接收端日志。", "附上版本号、机型、系统版本及必要截图，不要填写密码等敏感信息。"),
            keywords = listOf("日志", "反馈", "工单", "诊断"),
        ),
    )

    val EN_ENTRIES: List<OpalFaqEntry> = listOf(
        OpalFaqEntry(
            id = ID_TOUCH_UNRESPONSIVE,
            category = OpalFaqCategory.TOUCH_INPUT,
            question = "Touch not working / Desktop windows unresponsive to clicks",
            summary = "Check engine connection and system input permissions, and prefer Auto input mode.",
            steps = listOf(
                "Open Android Settings → Developer Options and make sure \"USB Debugging\" is enabled.",
                "If your system offers additional USB debugging input permissions, check them. Stock Android may not have this option.",
                "Confirm the engine is connected and prefer Auto input mode under Settings → Engine. UHID is available only when the system permits access.",
                "If input still fails, submit diagnostics with the activation method, input mode and usage scenario.",
            ),
            keywords = listOf(
                "touch", "click", "unresponsive", "usb debugging", "security settings",
                "hyperos", "miui", "xiaomi", "oppo", "coloros", "permission monitoring", "uhid", "daemon",
            ),
        ),
        OpalFaqEntry(
            id = ID_MOUSE_CURSOR_MISSING,
            category = OpalFaqCategory.TOUCH_INPUT,
            question = "External mouse cursor missing or not recognized",
            summary = "The pointer target and typing focus are separate. First check whether you are using the phone desktop, a wired display, or a cast session.",
            steps = listOf(
                "Search DeX Settings for Keyboard and mouse follow the workspace. It is on by default. To use the phone instead, select Host Screen under Default Mouse Target; this choice takes priority.",
                "On the phone desktop or a wired desktop, click the app you want to type in. If the mouse stays on the phone, check that Default Mouse Target is External DeX. Ordinary keyboards and mice do not need the pen/touch experiment.",
                "For a cast desktop, open the phone trackpad for that session, then click the target window. Mirroring or a receiver without an input channel does not gain remote control.",
                "For a single app, open its output preview on the phone. Left click and drag behave like touch, not native right click or scroll. Click a text field; if Android keeps keyboard focus on the phone, use the receiver keyboard.",
                "In DeX Settings, open Peripheral Diagnostics to check whether the USB or Bluetooth device was detected. Use the phone trackpad if Android assigned it to a different display.",
            ),
            keywords = listOf(
                "mouse", "cursor", "pointer", "missing", "external", "keyboard", "session binding", "routing", "bluetooth", "usb",
            ),
        ),
        OpalFaqEntry(
            id = ID_CUSTOM_KEY_MOUSE_HIJACK,
            category = OpalFaqCategory.TOUCH_INPUT,
            question = "Custom mouse side buttons & shortcut hijack recording",
            summary = "Record any keyboard combo or niche mouse side button in Keyboard Shortcuts; works over both USB and wireless cast.",
            steps = listOf(
                "Go to Console → Display → Keyboard Shortcuts → Custom Key/Mouse Hijack and tap \"+ Add Hijack Mapping\".",
                "Press the desired keyboard key or mouse side button during recording, choose the target action, and save.",
                "Saved mappings apply uniformly across USB cast, wireless LAN cast, and local external peripherals.",
                "Note: OS-reserved hardware hotkeys and browser-reserved shortcuts are intercepted before reaching apps and cannot be overridden.",
            ),
            keywords = listOf(
                "side button", "mouse", "shortcut", "hijack", "record", "remap", "keybinding", "browser",
            ),
        ),
        OpalFaqEntry(
            id = ID_MOUSE_RIGHT_CLICK_BACK,
            category = OpalFaqCategory.TOUCH_INPUT,
            question = "Right-click goes Back instead of opening the menu in WPS, Office, or a browser",
            summary = "The built-in right-click-to-Back binding is on by default. Exclude individual apps or turn off that binding.",
            steps = listOf(
                "Search desktop settings for Key & Mouse Bindings, then edit the Mouse Right → Back rule.",
                "Select WPS or other apps under the rule's app exclusions, confirm the selection, then save. The binding still works in other apps.",
                "To use native right-click everywhere, switch off just the Mouse Right → Back rule. Other shortcuts need not change.",
                "App exclusions cover local and external-display desktop windows. If clicks still stick, need a double-click, or touch scrolling selects text, submit diagnostics with the app, input device, and time.",
            ),
            keywords = listOf("WPS", "Office", "right-click", "context menu", "Back", "exclusions", "sticky click"),
        ),
        OpalFaqEntry(
            id = ID_DEX_IME_KEYBOARD,
            category = OpalFaqCategory.TOUCH_INPUT,
            question = "DeX IME or physical keyboard cannot type / switch language",
            summary = "Check DeX locked IME and cast input settings, and ensure custom key mappings do not conflict with typing shortcuts.",
            steps = listOf(
                "Open Console → Display → DeX Input Method to check your locked IME, cast text pipe status, and hardware keyboard soft-IME policy.",
                "With a Bluetooth or USB keyboard attached, press Shift+Space, Ctrl+Space, or the Globe key to toggle input languages.",
                "If keys are swallowed or do not commit text, check Display → Keyboard Shortcuts for conflicting custom hijack mappings or global hotkeys.",
                "Tap the target text field once after switching windows to ensure input focus.",
                "If the keyboard appears only on the phone, Android may restrict its placement on this virtual display. Focus the field, then use Keyboard on the OpalCast receiver toolbar. For direct text input, enable OpalDesk in the phone’s system keyboard settings; a placement preference cannot override Android’s restriction.",
            ),
            keywords = listOf(
                "ime", "keyboard", "physical keyboard", "typing", "chinese", "english", "language", "candidate", "dex",
            ),
        ),
        OpalFaqEntry(
            id = ID_WIRELESS_CAST_NETWORK,
            category = OpalFaqCategory.CAST_CONNECTION,
            question = "Wireless cast cannot find devices, times out, or lags",
            summary = "Keep both devices on the same LAN, disable AP isolation and VPN routing, and prefer 5GHz Wi-Fi or USB tethering.",
            steps = listOf(
                "Ensure both devices are on the same Wi-Fi LAN and \"Share Host\" is turned on under Workstation → Cross-Device Interconnect.",
                "Disable router AP isolation / guest Wi-Fi mode, and pause VPN or proxy split-tunneling on both phone and PC.",
                "If automatic discovery does not appear, expand \"Connect by Manual IP\" and enter the peer's IP:Port directly.",
                "For smoother frame rates and lower latency, switch to 5GHz Wi-Fi or use \"USB Tethering Direct\" over a cable.",
            ),
            keywords = listOf(
                "wireless", "cast", "discovery", "timeout", "lag", "lan", "ap isolation", "vpn", "5ghz", "usb tether", "ip",
            ),
        ),
        OpalFaqEntry(
            id = ID_ACTIVATION_PAIRING_STUCK,
            category = OpalFaqCategory.DISPLAY_ACTIVATION,
            question = "Activation failed or wireless debugging pairing stuck",
            summary = "Verify the latest 6-digit pairing code and port, toggle Wireless Debugging, or activate via Shizuku / PC ADB.",
            steps = listOf(
                "In Android Developer Options → Wireless Debugging → Pair device with pairing code, double-check the current 6-digit code and port (the port changes each time the dialog reopens).",
                "Keep the pairing dialog visible (use split-screen or the notification reply field) while submitting the code.",
                "If pairing spins indefinitely, toggle Wireless Debugging off and back on and verify Wi-Fi stays connected.",
                "Alternatively, use Shizuku one-tap activation or run the PC ADB activation command.",
            ),
            keywords = listOf(
                "activation", "failed", "wireless debugging", "pairing", "stuck", "code", "port", "shizuku", "adb",
            ),
        ),
        OpalFaqEntry(
            id = ID_APP_ASPECT_DPI,
            category = OpalFaqCategory.DISPLAY_ACTIVATION,
            question = "App aspect ratio issues, black bars, or tiny fonts",
            summary = "App scaling, window size and the monitor’s input signal are separate. Identify which one is causing the problem before changing settings.",
            steps = listOf(
                "Open app display settings from the window title bar or menu. Adjust the percentage and release to save. Resize the window instead if only its bounds should change.",
                "Apps lay out their content automatically. If an app does not change its layout after a resize, use Reload app; no phone or tablet preset is required.",
                "For black bars, compare the desktop canvas with the signal the monitor reports. A 1920×1280 canvas fitted into a 1920×1080 signal can still have bars.",
                "If a TV crops screen edges or the dock, adjust TV Safe Margin (Overscan) from 0% to 6%.",
            ),
            keywords = listOf(
                "aspect", "ratio", "black bars", "font", "small", "dpi", "resolution", "portrait", "tablet", "overscan",
            ),
        ),
        OpalFaqEntry(
            id = ID_SCREEN_OFF_DISCONNECT,
            category = OpalFaqCategory.CAST_CONNECTION,
            question = "Black screen on host screen-off or background disconnects",
            summary = "Set unrestricted battery usage, lock OpalDesk in Recents, and prefer Dim Trackpad for wireless TV casting.",
            steps = listOf(
                "In Android Settings → Apps → OpalDesk → Battery, select \"Unrestricted\" to prevent OS background throttling.",
                "Lock OpalDesk in the system Recents switcher and add it to your ROM's autostart / memory cleanup allowlist.",
                "On wireless TV (Miracast) sessions, use \"Dim Pad\" in the phone trackpad toolbar instead of physical screen-off if your ROM drops video on sleep.",
                "Exiting DeX automatically wakes the host screen; during soft screen-off you can double-tap the screen, double-press Volume+, or press Volume+ and Volume- together to wake it.",
                "To try retaining the Cast connection after locking the phone, enable Labs → Try to keep Cast connected on lock (Beta). It is off by default and applies when you restart casting. Only remote desktop and single-app casting on Android 13+ can try it, if the system permits. Apps may be locked; unlock the phone before continuing. Mirroring still follows the lock screen. Screen-off is not locking.",
            ),
            keywords = listOf(
                "screen off", "black screen", "disconnect", "background", "battery", "unrestricted", "whitelist", "dim pad",
                "auto wake", "volume key", "wake", "lock screen", "keyguard",
            ),
        ),
        OpalFaqEntry(
            id = ID_AUDIO_ROUTING,
            category = OpalFaqCategory.CAST_CONNECTION,
            question = "No audio while casting or sound playing on the wrong device",
            summary = "Check the Audio Split Routing mode in Settings and verify media volume on both devices.",
            steps = listOf(
                "Open Console → Settings → Audio Split Routing & Remote Media and choose Split by App, Cast Audio, or Phone Only.",
                "Verify media volume is not muted on your phone or on the receiving PC / TV speakers.",
                "If an already playing app does not follow a route change immediately, pause and resume playback or reconnect cast.",
            ),
            keywords = listOf(
                "audio", "sound", "mute", "split", "routing", "speaker", "volume",
            ),
        ),
        OpalFaqEntry(
            id = "shizuku_setup",
            category = OpalFaqCategory.DISPLAY_ACTIVATION,
            question = "How do I activate Shizuku after reboot?",
            summary = "Start Shizuku before granting OpalDesk access.",
            steps = listOf("Start Shizuku with wireless debugging or root.", "Return to the activation tab and grant permission.", "Non-root Shizuku usually needs restarting after reboot", " see the tutorial in the activation tab."),
            keywords = listOf("shizuku", "reboot", "tutorial"),
        ),
        OpalFaqEntry(
            id = "engine_reactivate",
            category = OpalFaqCategory.DISPLAY_ACTIVATION,
            question = "Engine disconnected or needs reactivation after an update?",
            summary = "An update may require restarting the engine.",
            steps = listOf("Save your work and check engine status.", "Verify Shizuku and its permission, then reactivate.", "If it fails, submit logs with the activation method and OS version."),
            keywords = listOf("engine", "daemon", "reconnect"),
        ),
        OpalFaqEntry(
            id = "usb_cast",
            category = OpalFaqCategory.CAST_CONNECTION,
            question = "USB casting fails to connect",
            summary = "Check the cable, receiver and ADB authorization.",
            steps = listOf("Activate the host and use a data cable.", "Check the USB mode and approve any ADB prompt.", "Reconnect the cable and check versions on both ends."),
            keywords = listOf("USB", "wired", "cable"),
        ),
        OpalFaqEntry(
            id = "moonlight_discovery",
            category = OpalFaqCategory.CAST_CONNECTION,
            question = "Moonlight cannot discover or pair with the host",
            summary = "Regular Wi-Fi casting does not start Moonlight.",
            steps = listOf("Install Moonlight in Official Plugins and enable its service.", "Keep both ends on the same LAN and manually add the host IP if needed.", "Enter the client PIN on the host and report logs under the Moonlight scenario if needed."),
            keywords = listOf("Moonlight", "discovery", "mDNS", "PIN"),
        ),
        OpalFaqEntry(
            id = "peer_trust",
            category = OpalFaqCategory.CAST_CONNECTION,
            question = "Repeated pairing or trust prompts",
            summary = "A device identity change can require pairing again.",
            steps = listOf("Check versions and the connected device.", "Review trusted devices without unnecessarily clearing app data.", "Report logs from both ends if the same device repeatedly prompts."),
            keywords = listOf("trust", "pairing", "reconnect"),
        ),
        OpalFaqEntry(
            id = "window_memory",
            category = OpalFaqCategory.DESKTOP_WINDOWS,
            question = "Window position, size or orientation is not restored",
            summary = "Saved window bounds take priority over new-app presets.",
            steps = listOf("Enable Remember App Window in DeX settings.", "Adjust the window, close and reopen it to verify.", "Report affected displays, clones or task groups with logs."),
            keywords = listOf("window", "memory", "orientation", "bounds"),
        ),
        OpalFaqEntry(
            id = "stage_groups",
            category = OpalFaqCategory.DESKTOP_WINDOWS,
            question = "How do Stage Manager and task groups work?",
            summary = "Switch working groups and organize common windows.",
            steps = listOf("Enable Stage Manager in DeX settings or Control Center.", "Use side thumbnails to switch groups and configure menu bar and Dock.", "Use workspace or task group features to save layouts."),
            keywords = listOf("stage", "groups", "workspace", "dock"),
        ),
        OpalFaqEntry(
            id = "native_input",
            category = OpalFaqCategory.TOUCH_INPUT,
            question = "Mouse wheel, touch or keyboard misbehaves in some apps",
            summary = "Prefer native input and check focus and shortcut conflicts.",
            steps = listOf("Check window focus and test other apps.", "Disable conflicting custom mappings temporarily.", "Report the affected app, input hardware and casting mode."),
            keywords = listOf("wheel", "native", "passthrough", "keyboard"),
        ),
        OpalFaqEntry(
            id = "clipboard_files",
            category = OpalFaqCategory.INTERCONNECT,
            question = "Clipboard or file transfer is not working",
            summary = "Check session support and permissions.",
            steps = listOf("Update both ends and establish a trusted connection.", "Check clipboard and file transfer controls and permissions.", "Report file type, size, direction and disconnects with logs from both ends."),
            keywords = listOf("clipboard", "file", "transfer"),
        ),
        OpalFaqEntry(
            id = "plugins_install",
            category = OpalFaqCategory.PLUGINS_UPDATES,
            question = "How do I install, update or remove plugins?",
            summary = "Official plugins are installed on demand and updated independently.",
            steps = listOf("Activate the engine and open Plugins on the phone. Vehicle connectors and AirPlay are experimental even when listed in the stable catalog.", "For Input Lab, select beta for both the app and official plugins; download or import the signed .opinput pack in Input Lab.", "Check host and plugin versions if compatibility or repair warnings appear.", "Stop active sessions and restart the engine if Moonlight requires it."),
            keywords = listOf("plugin", "install", "update", "removal", "AirPlay", "Input Lab", "gamepad", "remote control"),
        ),
        OpalFaqEntry(
            id = "beta_channel",
            category = OpalFaqCategory.PLUGINS_UPDATES,
            question = "How do I switch between stable and beta?",
            summary = "Choose a saved update channel in version settings.",
            steps = listOf("Select Stable or Beta in the console version settings.", "Stable checks stable releases and Beta checks preview builds.", "Android may block downgrades", " back up data and avoid unnecessary uninstalling."),
            keywords = listOf("stable", "beta", "update", "channel"),
        ),
        OpalFaqEntry(
            id = "feedback_logs",
            category = OpalFaqCategory.PLUGINS_UPDATES,
            question = "How do I submit useful logs?",
            summary = "Report soon after the issue and describe reproduction steps.",
            steps = listOf("Open diagnostics or feedback and select the scenario.", "For cross-device casting include logs from both ends.", "Include versions, device, OS and relevant screenshots, but no passwords."),
            keywords = listOf("logs", "feedback", "diagnostics"),
        ),
    )
}
