package io.github.lengsukq.opaldesk.extensions.hicar;

import io.github.lengsukq.opaldesk.daemon.plugin.sdk.OfficialPluginExtension;
import io.github.lengsukq.opaldesk.daemon.plugin.sdk.PluginSettings;
import io.github.lengsukq.opaldesk.daemon.plugin.sdk.PluginSettings.Choice;
import io.github.lengsukq.opaldesk.daemon.plugin.sdk.PluginSettings.Kind;
import io.github.lengsukq.opaldesk.daemon.plugin.sdk.PluginSettings.Option;
import java.util.List;

/** Signed API 1 assistant. Pairing, credentials and media never leave the system HiCar stack. */
public final class HiCarExtensionImpl implements OfficialPluginExtension {
    @Override public int apiVersion() { return 1; }

    @Override public PluginSettings settings() {
        return new PluginSettings(List.of(
                new Option("link_mode", Kind.SELECT, "连接方式", "Connection", "", "",
                        "wireless", List.of(new Choice("wireless", "无线", "Wireless"),
                                            new Choice("usb", "数据线", "USB")), 0, 0, 0),
                new Option("system_link", Kind.HOST_PANEL, "连接助手", "Connection assistant", "", ""),
                new Option("observe_events", Kind.SWITCH, "接收系统连接状态", "Watch HiCar events",
                        "仅在此面板打开时接收受保护的 HiCar 启停通知，不读取连接码。",
                        "Listen for protected start and stop events only while this panel is open. No pairing codes are read.",
                        "false", List.of(), 0, 0, 0)
        ));
    }
}
