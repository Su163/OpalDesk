import OpalDeskCore
import SwiftUI

/// Keep Finder-like selection separate from activation or an explicit download.
struct DeviceFileTable: View {
    let items: [RemoteFileItem]
    @Binding var selectedPath: String?
    let canPreview: (RemoteFileItem) -> Bool
    let onActivate: (RemoteFileItem) -> Void
    let onDownload: (RemoteFileItem) -> Void

    var body: some View {
        Table(items, selection: $selectedPath) {
            TableColumn(OpalL10n.text("files.col.name")) { item in
                Label(item.name, systemImage: item.sfSymbolName)
                    .lineLimit(1)
                    .truncationMode(.middle)
                    .help(item.name)
            }
            TableColumn(OpalL10n.text("files.col.size")) { item in
                Text(item.formattedSize)
                    .font(.callout.monospacedDigit())
                    .foregroundStyle(.secondary)
                    .frame(maxWidth: .infinity, alignment: .trailing)
            }
            .width(min: 58, ideal: 80, max: 120)
            TableColumn(OpalL10n.text("files.col.actions")) { item in
                if !item.isDirectory {
                    OpalGlassIconButton(
                        systemName: "arrow.down.circle",
                        helpText: OpalL10n.text("files.action.download_help")
                    ) { onDownload(item) }
                }
            }
            .width(52)
        }
        .tableStyle(.inset(alternatesRowBackgrounds: false))
        .contextMenu(forSelectionType: String.self) { paths in
            if let item = matchingItem(paths) {
                if item.isDirectory {
                    Button(OpalL10n.text("files.ctx.open_folder"), systemImage: "folder") { onActivate(item) }
                } else {
                    if canPreview(item) {
                        Button(OpalL10n.text("files.quicklook"), systemImage: "eye") { onActivate(item) }
                    }
                    Button(OpalL10n.text("files.ctx.download"), systemImage: "arrow.down.circle") { onDownload(item) }
                }
            }
        } primaryAction: { paths in
            if let item = matchingItem(paths) { onActivate(item) }
        }
    }

    private func matchingItem(_ paths: Set<String>) -> RemoteFileItem? {
        guard paths.count == 1, let path = paths.first else { return nil }
        return items.first { $0.path == path }
    }
}
