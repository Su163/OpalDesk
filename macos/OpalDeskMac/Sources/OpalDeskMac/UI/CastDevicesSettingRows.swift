import AppKit
import OpalDeskCore
import SwiftUI

extension OpalSettingsContentView {
    var adbStatusSetting: some View {
        return OpalSettingsRow(
            title: OpalL10n.text("settings.adb.detected_title"),
            subtitle: model.discovery.adbBinaryPath ?? OpalL10n.text("settings.adb.not_found"),
            icon: "terminal.fill",
            iconTint: model.discovery.adbBinaryPath != nil ? OpalFluidPalette.brandEmerald : OpalFluidPalette.brandAmber
        ) {
            StatusBadgeView(
                text: model.discovery.adbBinaryPath != nil ? OpalL10n.text("settings.adb.ready") : OpalL10n.text("settings.adb.missing"),
                color: model.discovery.adbBinaryPath != nil ? OpalFluidPalette.brandEmerald : OpalFluidPalette.brandAmber,
                showDot: true
            )
        }
    }

    var adbPathSetting: some View {
        @Bindable var prefs = model.preferences
        return OpalSettingsRow(
            title: OpalL10n.text("settings.adb.custom_title"),
            subtitle: OpalL10n.text("settings.adb.custom_sub"),
            icon: "folder.badge.gearshape",
            iconTint: OpalFluidPalette.brandBlue
        ) {
            HStack(spacing: 8) {
                TextField("/opt/homebrew/bin/adb", text: $prefs.customAdbPath)
                    .opalLiquidInput(cornerRadius: 9)
                    .frame(width: 210)
                    .onChange(of: prefs.customAdbPath) { _, _ in model.refreshAdbPath() }
                Button(OpalL10n.text("common.browse")) { pickCustomAdbBinary() }
                    .buttonStyle(OpalLiquidButtonStyle(variant: .secondary, size: .small, isPill: true))
            }
        }
    }

    var usbTetherSetting: some View {
        @Bindable var prefs = model.preferences
        return OpalSettingsRow(
            title: OpalL10n.text("settings.usb_tether.toggle"),
            subtitle: OpalL10n.text("settings.usb_tether.sub"),
            icon: "cable.connector",
            iconTint: OpalFluidPalette.brandAmber,
            showsDivider: false
        ) {
            Toggle("", isOn: $prefs.usbTetherDiscoveryEnabled)
                .labelsHidden()
                .toggleStyle(.switch)
                .onChange(of: prefs.usbTetherDiscoveryEnabled) { _, enabled in
                    model.setUsbTetherDiscoveryEnabled(enabled)
                }
        }
    }
}
