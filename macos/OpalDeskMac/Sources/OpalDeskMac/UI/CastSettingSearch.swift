import AppKit
import OpalDeskCore
import SwiftUI

/// Leaf settings, not entire tabs: both the normal navigator and search render the same bound controls.
enum CastSetting: String, CaseIterable, Identifiable {
    case language = "lang.title"
    case codec = "settings.codec.label"
    case fps = "settings.fps.label"
    case bitrate = "settings.bitrate.label"
    case displayMode = "settings.display_mode.label"
    case dpi = "settings.dpi.label"
    case audio = "settings.audio.toggle"
    case hud = "settings.hud.title"
    case companion = "settings.companion.toggle"
    case notifications = "settings.notifications.toggle"
    case otp = "settings.otp.toggle"
    case calls = "settings.section.calls"
    case media = "settings.section.media"
    case ble = "settings.section.ble"
    case directOpen = "settings.direct_open.title"
    case input = "settings.section.input_engine"
    case commandControl = "settings.cmd_ctrl.title"
    case clipboard = "settings.clipboard.title"
    case toolbar = "cast.edge.toolbar_visibility"
    case gestures = "settings.section.gestures"
    case adbStatus = "settings.adb.detected_title"
    case adbPath = "settings.adb.custom_title"
    case usbTether = "settings.usb_tether.toggle"
    case trust = "settings.trusted.title"
    case updates = "settings.cat.updates"

    var id: String { rawValue }
    var category: OpalSettingsCategory {
        switch self {
        case .language, .codec, .fps, .bitrate, .displayMode, .dpi, .audio, .hud: return .display
        case .companion, .notifications, .otp, .calls, .media, .ble, .directOpen, .input, .commandControl, .clipboard, .toolbar, .gestures: return .companion
        case .adbStatus, .adbPath, .usbTether, .trust: return .devices
        case .updates: return .updates
        }
    }

    private var aliases: String {
        switch self {
        case .fps: "FPS frame rate 帧率 刷新率"
        case .codec: "H.264 H264 HEVC H265 AV1 编解码"
        case .dpi: "DPI density scale 缩放"
        case .bitrate: "bitrate bandwidth 比特率 码率"
        case .hud: "HUD overlay 性能监控"
        case .ble: "BLE Bluetooth 蓝牙"
        case .toolbar: "toolbar floating 浮动 工具栏"
        case .trust: "pairing paired 配对 信任"
        case .updates: "version update 版本 更新"
        default: ""
        }
    }

    static func results(for query: String) -> [Self] {
        let terms = query.split(whereSeparator: \.isWhitespace).map(String.init)
        guard !terms.isEmpty else { return [] }
        return allCases.filter { item in
            let text = [item.category.title, OpalL10n.text(item.rawValue), item.aliases].joined(separator: " ")
            return terms.allSatisfy { text.localizedCaseInsensitiveContains($0) }
        }
    }
}

extension OpalSettingsContentView {
    @ViewBuilder func settingRow(_ setting: CastSetting) -> some View {
        switch setting {
        case .language: languageSetting
        case .codec: codecSetting
        case .fps: fpsSetting
        case .bitrate: bitrateSetting
        case .displayMode: displayModeSetting
        case .dpi: dpiSetting
        case .audio: audioSetting
        case .hud: hudSetting
        case .companion: companionSetting
        case .notifications: notificationsSetting
        case .otp: otpSetting
        case .calls: callsSetting
        case .media: mediaSetting
        case .ble: bleSetting
        case .directOpen: directOpenSetting
        case .input: inputSetting
        case .commandControl: commandControlSetting
        case .clipboard: clipboardSetting
        case .toolbar: toolbarSetting
        case .gestures: gesturesSetting
        case .adbStatus: adbStatusSetting
        case .adbPath: adbPathSetting
        case .usbTether: usbTetherSetting
        case .trust: trustedSettings
        case .updates: CastUpdateView()
        }
    }
}
