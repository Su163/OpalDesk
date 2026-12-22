import SwiftUI
import AppKit
import OpalDeskCore

/// Window-local navigation; every operation captures a device-specific channel.
struct DeviceFileWorkspaceView: View {
    @Bindable var model: AppModel
    let fingerprint: String
    var onlyCompanion = false
    @State private var location = RemoteStorageNavigationPath(RemoteStorageNavigationPath.storageRoot)
    @State private var items: [RemoteFileItem] = []
    @State private var selectedPath: String?
    @State private var directoryError: String?
    @State private var previewError: String?
    @State private var isLoading = false
    @State private var directoryTask: Task<Void, Never>?
    @State private var previewTask: Task<Void, Never>?
    @State private var previewPath: String?
    @State private var showsTransfers = false

    private var channel: DeviceFileChannel? {
        if let channel = model.deviceConnections.existing(fingerprint)?.openDeviceFileChannel(fingerprint: fingerprint),
           channel.isConnected { return channel }
        if !onlyCompanion, let channel = model.deviceFileChannel,
           channel.fingerprint == fingerprint, channel.isConnected { return channel }
        return nil
    }
    private var channelIdentity: ObjectIdentifier? {
        _ = model.backgroundDevices
        return channel.map(ObjectIdentifier.init)
    }
    private var isOnline: Bool { channelIdentity != nil }
    private var deviceName: String {
        model.fileDeviceChoices.first { $0.id == fingerprint }?.name ?? String(fingerprint.prefix(8))
    }

    var body: some View {
        VStack(spacing: OpalSpacing.sm) {
            toolbar
            pathBar
            if let previewError {
                OpalNoticeBanner(tone: .error, message: previewError, onDismiss: { self.previewError = nil })
            }
            fileContent
                .frame(maxWidth: .infinity, maxHeight: .infinity)
                .background(Color(nsColor: .textBackgroundColor), in: RoundedRectangle(cornerRadius: OpalRadius.card))
                .clipShape(RoundedRectangle(cornerRadius: OpalRadius.card))

            let transfers = model.fileBrowserTransfers.filter { $0.deviceFingerprint == fingerprint }
            if !transfers.isEmpty { transferStrip(transfers) }
        }
        .padding(OpalSpacing.lg)
        .frame(minWidth: 420, minHeight: 320)
        .background(OpalAmbientBackdrop())
        .dropDestination(for: URL.self) { urls, _ in upload(urls) }
        .onAppear { refreshDirectory() }
        .onChange(of: channelIdentity) { _, _ in refreshDirectory(discardRows: true) }
        .onDisappear {
            directoryTask?.cancel()
            cancelPreview()
        }
    }

    private var toolbar: some View {
        HStack(spacing: OpalSpacing.sm) {
            OpalIconBadge(
                systemName: "iphone", tint: OpalFluidPalette.brandBlue,
                size: 36, iconSize: 16, cornerRadius: 11
            )
            VStack(alignment: .leading, spacing: 2) {
                Text(deviceName).font(.headline).lineLimit(1)
                Text(model.fileConnectionLabel(fingerprint, connected: isOnline))
                    .font(.caption)
                    .foregroundStyle(.secondary)
                    .lineLimit(1)
            }
            Spacer(minLength: OpalSpacing.sm)
            OpalGlassIconButton(systemName: "arrow.clockwise", helpText: OpalL10n.text("files.refresh_dir_help")) {
                refreshDirectory()
            }
            .disabled(!isOnline || isLoading)
            .keyboardShortcut("r", modifiers: [.command])

            OpalGlassIconButton(systemName: "doc.on.clipboard", helpText: OpalL10n.text("hub.device.paste_files")) {
                let urls = NSPasteboard.general.readObjects(forClasses: [NSURL.self], options: [.urlReadingFileURLsOnly: true]) as? [URL]
                if let urls { _ = upload(urls) }
            }
            .disabled(!isOnline)

            Button(action: selectUploadFiles) {
                Label(OpalL10n.text("files.upload"), systemImage: "square.and.arrow.up")
                    .lineLimit(1)
            }
            .buttonStyle(OpalLiquidButtonStyle(variant: .prominent, size: .small, isPill: true))
            .disabled(!isOnline)
        }
        .padding(OpalSpacing.md)
        .opalGlassSurface(.panel, cornerRadius: OpalRadius.card)
    }

    private var pathBar: some View {
        HStack(spacing: OpalSpacing.sm) {
            RemoteFilePathBar(location: location, isConnected: isOnline, onNavigate: navigate)
            if isLoading || previewPath != nil {
                ProgressView().controlSize(.small)
                    .accessibilityLabel(OpalL10n.text(isLoading ? "files.loading_dir" : "files.quicklook.loading"))
            } else if isOnline, directoryError == nil {
                Text(OpalL10n.format("files.item_count_fmt", items.count))
                    .font(.caption.monospacedDigit())
                    .foregroundStyle(.secondary)
                    .lineLimit(1)
            }
        }
        .padding(.horizontal, OpalSpacing.md)
        .padding(.vertical, OpalSpacing.xs)
        .opalGlassSurface(.card, cornerRadius: OpalRadius.control)
    }

    @ViewBuilder
    private var fileContent: some View {
        if !isOnline {
            ContentUnavailableView(
                OpalL10n.text("files.empty.disconnected_title"), systemImage: "iphone.slash",
                description: Text(OpalL10n.text("files.empty.disconnected_desc"))
            )
        } else if let directoryError {
            VStack(spacing: OpalSpacing.md) {
                OpalNoticeBanner(tone: .error, message: directoryError, isSelectable: true)
                Button(OpalL10n.text("files.retry_load")) { refreshDirectory() }
                    .buttonStyle(OpalLiquidButtonStyle(variant: .secondary, size: .small, isPill: true))
            }
            .padding(OpalSpacing.lg)
        } else if isLoading && items.isEmpty {
            ProgressView(OpalL10n.text("files.loading_dir"))
        } else if items.isEmpty {
            ContentUnavailableView(
                OpalL10n.text("files.empty.folder_title"), systemImage: "folder",
                description: Text(OpalL10n.text("files.empty.folder_desc"))
            )
        } else {
            DeviceFileTable(
                items: items, selectedPath: $selectedPath, canPreview: canPreview,
                onActivate: activate, onDownload: download
            )
        }
    }

    private func transferStrip(_ transfers: [RemoteFileTransferItem]) -> some View {
        let activeCount = transfers.filter { !$0.state.isTerminal }.count
        return DisclosureGroup(isExpanded: $showsTransfers) {
            ScrollView {
                LazyVStack(spacing: OpalSpacing.xxs) {
                    ForEach(transfers) { transfer in transferRow(transfer) }
                }
                .padding(.top, OpalSpacing.sm)
            }
            .frame(maxHeight: 120)
        } label: {
            Text(activeCount > 0
                 ? OpalL10n.format("files.transfer.active_fmt", activeCount, transfers.count)
                 : OpalL10n.format("files.transfer.history_fmt", transfers.count))
                .font(.subheadline.weight(.medium))
        }
        .padding(OpalSpacing.md)
        .opalGlassSurface(.card, cornerRadius: OpalRadius.control)
    }

    private func transferRow(_ transfer: RemoteFileTransferItem) -> some View {
        HStack(spacing: OpalSpacing.sm) {
            VStack(alignment: .leading, spacing: OpalSpacing.xxs) {
                Text(transfer.fileName).font(.subheadline.weight(.medium)).lineLimit(1)
                Text(transfer.statusSummary).font(.caption).foregroundStyle(.secondary)
                if !transfer.state.isTerminal { ProgressView(value: transfer.fractionCompleted) }
            }
            .frame(maxWidth: .infinity, alignment: .leading)
            if transfer.canRetry {
                OpalGlassIconButton(systemName: "arrow.clockwise", helpText: OpalL10n.text("files.transfer.retry")) {
                    if let channel { model.retryFileBrowserTransfer(id: transfer.id, scopedChannel: channel) }
                }
                .disabled(!isOnline)
            }
            if !transfer.state.isTerminal {
                OpalGlassIconButton(systemName: "xmark.circle", helpText: OpalL10n.text("display.transfer.cancel_help")) {
                    model.cancelFileBrowserTransfer(id: transfer.id)
                }
            }
        }
        .padding(.vertical, OpalSpacing.xxs)
    }

    private func canPreview(_ item: RemoteFileItem) -> Bool {
        FileBrowserPresentation.shouldDirectOpen(item, maxSizeMB: model.preferences.fileDirectOpenMaxMB)
    }

    private func activate(_ item: RemoteFileItem) {
        if item.isDirectory {
            navigate(to: item.path)
        } else if canPreview(item) {
            preview(item)
        }
    }

    private func navigate(to path: String) {
        let destination = RemoteStorageNavigationPath(path)
        guard isOnline, destination.directory != location.directory else { return }
        location = destination
        refreshDirectory(discardRows: true)
    }

    private func download(_ item: RemoteFileItem) {
        guard !item.isDirectory, let channel else { return }
        model.downloadRemoteItems([item], scopedChannel: channel)
    }

    private func selectUploadFiles() {
        guard let channel else { return }
        let destination = location.directory
        let panel = NSOpenPanel()
        panel.title = OpalL10n.format("files.upload_panel_title_fmt", destination)
        panel.allowsMultipleSelection = true
        panel.canChooseDirectories = false
        guard panel.runModal() == .OK, self.channel === channel else { return }
        _ = upload(panel.urls, to: destination, on: channel)
    }

    private func upload(_ urls: [URL]) -> Bool {
        guard let channel else { return false }
        return upload(urls, to: location.directory, on: channel)
    }

    private func upload(_ urls: [URL], to destination: String, on channel: DeviceFileChannel) -> Bool {
        let files = FileBrowserPresentation.filterUploadableLocalFiles(urls.filter(\.isFileURL))
        guard !files.isEmpty else { return false }
        model.uploadFilesToRemoteDirectory(files, remoteDirectory: destination, scopedChannel: channel)
        return true
    }

    private func cancelPreview() {
        previewTask?.cancel()
        previewPath = nil
        previewError = nil
    }

    private func preview(_ item: RemoteFileItem) {
        guard let channel else { return }
        cancelPreview()
        previewPath = item.path
        previewTask = Task { @MainActor in
            defer { if !Task.isCancelled { previewPath = nil } }
            do {
                let url = try await model.downloadForQuickLook(item, channel: channel)
                guard !Task.isCancelled, self.channel === channel else { return }
                model.quickLookCoordinator.togglePreview(url: url)
            } catch {
                guard !Task.isCancelled, self.channel === channel else { return }
                previewError = OpalL10n.format("app.files.quicklook_failed_fmt", error.localizedDescription)
            }
        }
    }

    private func refreshDirectory(discardRows: Bool = false) {
        directoryTask?.cancel()
        if discardRows {
            items = []
            selectedPath = nil
            cancelPreview()
        }
        guard let channel else {
            items = []
            selectedPath = nil
            isLoading = false
            directoryError = nil
            return
        }
        directoryError = nil
        isLoading = true
        let requestedPath = location.directory
        directoryTask = Task { @MainActor in
            do {
                let entries = try await channel.client.listDirectory(path: requestedPath)
                guard !Task.isCancelled, self.channel === channel, location.directory == requestedPath else { return }
                items = entries.map {
                    RemoteFileItem(name: $0.name, path: $0.path, isDirectory: $0.isDir, sizeBytes: $0.size,
                                   modifiedAtMs: $0.modifiedMs, mimeType: $0.mime)
                }
                if let selectedPath, !items.contains(where: { $0.path == selectedPath }) { self.selectedPath = nil }
                isLoading = false
            } catch {
                guard !Task.isCancelled, self.channel === channel, location.directory == requestedPath else { return }
                directoryError = error.localizedDescription
                isLoading = false
            }
        }
    }
}
