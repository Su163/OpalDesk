import AppKit
import OpalDeskCore
import SwiftUI

extension OpalSettingsContentView {
    var companionSetting: some View {
        @Bindable var prefs = model.preferences
        return OpalSettingsRow(
            title: OpalL10n.text("settings.companion.toggle"),
            subtitle: OpalL10n.text("settings.companion.auto_sub"),
            icon: "bolt.horizontal.circle.fill",
            iconTint: OpalFluidPalette.brandEmerald
        ) {
            Toggle("", isOn: $prefs.companionAutoConnectEnabled)
                .labelsHidden()
                .toggleStyle(.switch)
                .onChange(of: prefs.companionAutoConnectEnabled) { _, _ in model.applyCompanionPreferences() }
        }
    }

    var notificationsSetting: some View {
        @Bindable var prefs = model.preferences
        return OpalSettingsRow(
            title: OpalL10n.text("settings.notifications.toggle"),
            subtitle: OpalL10n.text("settings.notifications.sub"),
            icon: "bell.badge.fill",
            iconTint: OpalFluidPalette.brandBlue
        ) {
            Toggle("", isOn: $prefs.notificationsSyncEnabled)
                .labelsHidden()
                .toggleStyle(.switch)
                .onChange(of: prefs.notificationsSyncEnabled) { _, _ in model.applyCompanionPreferences() }
        }
    }

    var otpSetting: some View {
        @Bindable var prefs = model.preferences
        return OpalSettingsRow(
            title: OpalL10n.text("settings.otp.toggle"),
            subtitle: OpalL10n.text("settings.otp.sub"),
            icon: "key.fill",
            iconTint: OpalFluidPalette.brandAmber
        ) {
            Toggle("", isOn: $prefs.autoCopyOtpEnabled)
                .labelsHidden()
                .toggleStyle(.switch)
                .disabled(!prefs.notificationsSyncEnabled)
                .onChange(of: prefs.autoCopyOtpEnabled) { _, _ in model.applyCompanionPreferences() }
        }
    }

    var callsSetting: some View {
        @Bindable var prefs = model.preferences
        return OpalSettingsRow(
            title: OpalL10n.text("settings.section.calls"),
            subtitle: OpalL10n.text("settings.calls.sub"),
            icon: "phone.fill",
            iconTint: OpalFluidPalette.iosCallGreen
        ) {
            HStack(spacing: 10) {
                Button(OpalL10n.text("settings.calls.preview_btn")) {
                    model.previewCallHud()
                }
                .buttonStyle(OpalLiquidButtonStyle(variant: .secondary, size: .mini, isPill: true))
                .disabled(!prefs.callControlEnabled)

                Toggle("", isOn: $prefs.callControlEnabled)
                    .labelsHidden()
                    .toggleStyle(.switch)
                    .onChange(of: prefs.callControlEnabled) { _, _ in model.applyCompanionPreferences() }
            }
        }
    }

    var mediaSetting: some View {
        @Bindable var prefs = model.preferences
        return OpalSettingsRow(
            title: OpalL10n.text("settings.section.media"),
            subtitle: OpalL10n.text("settings.media.sub"),
            icon: "music.note",
            iconTint: .pink
        ) {
            Toggle("", isOn: $prefs.mediaRemoteControlEnabled)
                .labelsHidden()
                .toggleStyle(.switch)
                .onChange(of: prefs.mediaRemoteControlEnabled) { _, _ in model.applyCompanionPreferences() }
        }
    }

    var bleSetting: some View {
        @Bindable var prefs = model.preferences
        return OpalSettingsRow(
            title: OpalL10n.text("settings.section.ble"),
            subtitle: bleAuthDescription(for: model.discovery.bleAuthState),
            icon: "dot.radiowaves.left.and.right",
            iconTint: OpalFluidPalette.brandCyan
        ) {
            Toggle("", isOn: $prefs.bleNearbyDiscoveryEnabled)
                .labelsHidden()
                .toggleStyle(.switch)
                .onChange(of: prefs.bleNearbyDiscoveryEnabled) { _, enabled in
                    model.setBleNearbyDiscoveryEnabled(enabled)
                }
        }
    }

    var directOpenSetting: some View {
        @Bindable var prefs = model.preferences
        return OpalSettingsRow(
            title: OpalL10n.text("settings.direct_open.title"),
            subtitle: prefs.fileDirectOpenMaxMB > 0
                ? OpalL10n.format("settings.direct_open.on_sub_fmt", prefs.fileDirectOpenMaxMB)
                : OpalL10n.text("settings.direct_open.off_sub"),
            icon: "doc.viewfinder.fill",
            iconTint: OpalFluidPalette.brandBlue,
            showsDivider: false
        ) {
            OpalSegmentedControl(
                selection: $prefs.fileDirectOpenMaxMB,
                options: FileBrowserPresentation.directOpenMaxMBOptions.map { mb in
                    OpalSegmentOption(
                        value: mb,
                        label: mb == 0 ? OpalL10n.text("settings.direct_open.off") : "\(mb)M"
                    )
                },
                compact: true
            )
        }
    }

    var inputSetting: some View {
        @Bindable var prefs = model.preferences
        return OpalSettingsRow(
            title: OpalL10n.text("settings.section.input_engine"),
            subtitle: OpalL10n.text("settings.input.sub"),
            icon: "keyboard",
            iconTint: OpalFluidPalette.brandIndigo
        ) {
            OpalSegmentedControl(
                selection: Binding(
                    get: { prefs.inputBackend },
                    set: { newBackend in
                        prefs.inputBackend = newBackend
                        model.setInputBackend(newBackend)
                    }
                ),
                options: [
                    OpalSegmentOption(value: OpalCastInputBackend.auto, label: OpalL10n.text("common.auto")),
                    OpalSegmentOption(value: OpalCastInputBackend.uhid, label: "UHID"),
                    OpalSegmentOption(value: OpalCastInputBackend.inject, label: OpalL10n.text("settings.input.system_short")),
                ],
                compact: true
            )
        }
    }

    var commandControlSetting: some View {
        @Bindable var prefs = model.preferences
        return OpalSettingsRow(
            title: OpalL10n.text("settings.cmd_ctrl.title"),
            subtitle: OpalL10n.text("settings.cmd_ctrl.sub"),
            icon: "command",
            iconTint: OpalFluidPalette.brandBlue
        ) {
            Toggle("", isOn: $prefs.mapCommandToCtrl)
                .labelsHidden()
                .toggleStyle(.switch)
                .onChange(of: prefs.mapCommandToCtrl) { _, _ in model.applyCompanionPreferences() }
        }
    }

    var clipboardSetting: some View {
        @Bindable var prefs = model.preferences
        return OpalSettingsRow(
            title: OpalL10n.text("settings.clipboard.title"),
            subtitle: OpalL10n.text("settings.clipboard.sub"),
            icon: "doc.on.clipboard",
            iconTint: OpalFluidPalette.brandCyan
        ) {
            Toggle("", isOn: $prefs.clipboardSyncEnabled)
                .labelsHidden()
                .toggleStyle(.switch)
                .onChange(of: prefs.clipboardSyncEnabled) { _, _ in model.applyClipboardSyncPreference() }
        }
    }

    var toolbarSetting: some View {
        @Bindable var prefs = model.preferences
        return OpalSettingsRow(
            title: OpalL10n.text("cast.edge.toolbar_visibility"),
            subtitle: OpalL10n.text("cast.edge.toolbar_visibility_help"),
            icon: "rectangle.topthird.inset.filled",
            iconTint: OpalFluidPalette.brandViolet
        ) {
            Toggle("", isOn: $prefs.showCastToolbar)
                .labelsHidden()
                .accessibilityLabel(OpalL10n.text("cast.edge.toolbar_visibility"))
                .toggleStyle(.switch)
        }
    }

    var gesturesSetting: some View {
        @Bindable var prefs = model.preferences
        return OpalSettingsRow(
            title: OpalL10n.text("settings.section.gestures"),
            subtitle: OpalL10n.text("settings.gestures.sub"),
            icon: "hand.draw.fill",
            iconTint: OpalFluidPalette.brandViolet,
            showsDivider: false
        ) {
            Toggle("", isOn: $prefs.enableEdgeNavigationGestures)
                .labelsHidden()
                .toggleStyle(.switch)
                .onChange(of: prefs.enableEdgeNavigationGestures) { _, _ in model.applyCompanionPreferences() }
        }
    }
}
