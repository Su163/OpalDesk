import AppKit
import OpalDeskCore
import SwiftUI

extension OpalSettingsContentView {
    var languageSetting: some View {
        return OpalSettingsRow(
            title: OpalL10n.text("lang.title"),
            subtitle: OpalL10n.text("lang.footer"),
            icon: "globe",
            iconTint: OpalFluidPalette.brandBlue,
            showsDivider: false
        ) {
            LanguagePriorityControls(preferences: model.preferences)
                .frame(minWidth: 220)
        }
    }

    var codecSetting: some View {
        @Bindable var prefs = model.preferences
        return OpalSettingsRow(
            title: OpalL10n.text("settings.codec.label"),
            subtitle: OpalL10n.text("settings.codec.sub"),
            icon: "film",
            iconTint: OpalFluidPalette.brandBlue
        ) {
            OpalSegmentedControl(
                selection: $prefs.preferredCodec,
                options: [
                    OpalSegmentOption(value: OpalCastVideoCodec.hevc, label: "HEVC"),
                    OpalSegmentOption(value: OpalCastVideoCodec.h264, label: "H.264"),
                ] + (Av1Obu.hardwareDecodeSupported ? [OpalSegmentOption(value: OpalCastVideoCodec.av1, label: OpalL10n.text("settings.codec.av1_beta"))] : []),
                compact: true
            )
        }
    }

    var fpsSetting: some View {
        @Bindable var prefs = model.preferences
        return OpalSettingsRow(
            title: OpalL10n.text("settings.fps.label"),
            subtitle: OpalL10n.text("settings.fps.sub"),
            icon: "speedometer",
            iconTint: OpalFluidPalette.brandCyan
        ) {
            TargetFPSMenu(value: prefs.targetFPS, apply: model.applyTargetFPS)
        }
    }

    var bitrateSetting: some View {
        @Bindable var prefs = model.preferences
        return OpalSettingsRow(
            title: OpalL10n.text("settings.bitrate.label"),
            subtitle: prefs.bitrateKbps <= 0
                ? OpalL10n.text("settings.bitrate.auto_sub")
                : OpalL10n.format("settings.bitrate.sub_fmt", prefs.bitrateKbps / 1000),
            icon: "waveform.path",
            iconTint: OpalFluidPalette.brandIndigo
        ) {
            Picker("", selection: Binding(
                get: {
                    if DisplayPresets.bitrateOptionsKbps.contains(prefs.bitrateKbps) {
                        return prefs.bitrateKbps
                    }
                    return prefs.bitrateKbps <= 0 ? 0 : prefs.bitrateKbps
                },
                set: { newBitrate in
                    model.applyBitrateKbps(newBitrate)
                }
            )) {
                ForEach(DisplayPresets.bitrateOptionsKbps, id: \.self) { kbps in
                    Text(kbps == 0 ? OpalL10n.text("settings.bitrate.auto_option") : "\(kbps / 1000) Mbps")
                        .tag(kbps)
                }
                if prefs.bitrateKbps > 0 && !DisplayPresets.bitrateOptionsKbps.contains(prefs.bitrateKbps) {
                    Text("\(prefs.bitrateKbps / 1000) Mbps")
                        .tag(prefs.bitrateKbps)
                }
            }
            .labelsHidden()
            .pickerStyle(.menu)
            .frame(width: 132)
        }
    }

    var displayModeSetting: some View {
        @Bindable var prefs = model.preferences
        return OpalSettingsRow(
            title: OpalL10n.text("settings.display_mode.label"),
            subtitle: OpalL10n.text("settings.display_mode.sub"),
            icon: "macwindow",
            iconTint: OpalFluidPalette.brandBlue
        ) {
            OpalSegmentedControl(
                selection: Binding(
                    get: { prefs.defaultDisplayMode },
                    set: { mode in
                        prefs.defaultDisplayMode = mode
                        model.displayMode = mode
                    }
                ),
                options: [
                    OpalSegmentOption(value: OpalCastDisplayMode.dex, label: OpalL10n.text("hub.mode.dex")),
                    OpalSegmentOption(value: OpalCastDisplayMode.mirror, label: OpalL10n.text("hub.mode.mirror")),
                ],
                compact: true
            )
        }
    }

    var dpiSetting: some View {
        @Bindable var prefs = model.preferences
        return OpalSettingsRow(
            title: OpalL10n.text("settings.dpi.label"),
            subtitle: OpalL10n.text("settings.dpi.sub"),
            icon: "textformat.size",
            iconTint: OpalFluidPalette.brandViolet,
            showsDivider: false
        ) {
            Picker("", selection: Binding(
                get: { prefs.defaultDPI },
                set: { newDPI in
                    prefs.defaultDPI = newDPI
                    model.selectDPI(newDPI)
                }
            )) {
                ForEach(DisplayPresets.dpiOptions, id: \.self) { dpi in
                    Text(dpi == DisplayPresets.automaticReceiverDPI ? OpalL10n.text("common.auto") : "\(dpi) DPI").tag(dpi)
                }
            }
            .labelsHidden()
            .pickerStyle(.menu)
            .frame(width: 112)
        }
    }

    var audioSetting: some View {
        @Bindable var prefs = model.preferences
        return OpalSettingsRow(
            title: OpalL10n.text("settings.audio.toggle"),
            subtitle: OpalL10n.text("settings.audio.sub"),
            icon: "speaker.wave.2.fill",
            iconTint: OpalFluidPalette.brandEmerald
        ) {
            Toggle("", isOn: $prefs.audioEnabled)
                .labelsHidden()
                .toggleStyle(.switch)
        }
    }

    var hudSetting: some View {
        @Bindable var prefs = model.preferences
        return OpalSettingsRow(
            title: OpalL10n.text("settings.hud.title"),
            subtitle: OpalL10n.text("settings.hud.sub"),
            icon: "gauge.with.dots.needle.67percent",
            iconTint: OpalFluidPalette.brandCyan,
            showsDivider: false
        ) {
            Toggle("", isOn: $prefs.showHUDStats)
                .labelsHidden()
                .toggleStyle(.switch)
        }
    }
}
