import OpalDeskCore
import SwiftUI

/// Shared by the global browser and the device-scoped file windows.
struct RemoteFilePathBar: View {
    let location: RemoteStorageNavigationPath
    let isConnected: Bool
    let onNavigate: @MainActor (String) -> Void

    var body: some View {
        HStack(spacing: OpalSpacing.xs) {
            OpalGlassIconButton(systemName: "chevron.up", helpText: OpalL10n.text("files.up_help")) {
                if let parent = location.parent { onNavigate(parent.path) }
            }
            .disabled(!isConnected || location.parent == nil)
            .keyboardShortcut(.upArrow, modifiers: [.command])

            ViewThatFits(in: .horizontal) {
                expandedTrail
                compactTrail
            }
            .frame(maxWidth: .infinity, alignment: .leading)
            .layoutPriority(1)
        }
        .help(location.directory)
    }

    private var expandedTrail: some View {
        HStack(spacing: OpalSpacing.xxs) {
            ForEach(location.ancestors) { crumb in
                ancestorButton(crumb)
                separator
            }
            currentFolder
        }
        .fixedSize(horizontal: true, vertical: false)
    }

    private var compactTrail: some View {
        HStack(spacing: OpalSpacing.xxs) {
            let hidden = location.ancestors.dropLast()
            if !hidden.isEmpty {
                Menu {
                    ForEach(hidden) { crumb in
                        Button(label(for: crumb)) { onNavigate(crumb.path) }
                    }
                } label: {
                    Image(systemName: "ellipsis")
                        .font(.caption.weight(.semibold))
                        .frame(minWidth: OpalControlSize.iconButtonCompact, minHeight: OpalControlSize.iconButtonCompact)
                }
                .menuStyle(.borderlessButton)
                .menuIndicator(.hidden)
                .fixedSize()
                .disabled(!isConnected)
                .help(OpalL10n.text("files.path.ancestors"))
                .accessibilityLabel(OpalL10n.text("files.path.ancestors"))
                separator
            }
            if let parent = location.parent {
                ancestorButton(parent)
                    .frame(maxWidth: 140, alignment: .leading)
                separator
            }
            currentFolder.layoutPriority(1)
        }
    }

    private func ancestorButton(_ crumb: RemotePathBreadcrumb) -> some View {
        Button {
            onNavigate(crumb.path)
        } label: {
            Text(label(for: crumb))
                .font(.subheadline.weight(.medium))
                .foregroundStyle(isConnected ? Color.accentColor : .secondary)
                .lineLimit(1)
                .truncationMode(.middle)
                .padding(.horizontal, OpalSpacing.sm)
                .frame(minHeight: OpalControlSize.iconButtonCompact)
                .contentShape(Rectangle())
        }
        .buttonStyle(.plain)
        .opalInteractiveHover(cornerRadius: OpalRadius.control, lift: false)
        .disabled(!isConnected)
        .help(crumb.path)
        .accessibilityLabel(OpalL10n.format("files.path.navigate_fmt", label(for: crumb)))
    }

    private var currentFolder: some View {
        Text(label(for: location.current))
            .font(.subheadline.weight(.semibold))
            .lineLimit(1)
            .truncationMode(.middle)
            .padding(.horizontal, OpalSpacing.sm)
            .frame(minHeight: OpalControlSize.iconButtonCompact)
            .background(.primary.opacity(0.06), in: Capsule())
            .accessibilityLabel(OpalL10n.format("files.path.current_fmt", label(for: location.current)))
    }

    private var separator: some View {
        Image(systemName: "chevron.forward")
            .font(.system(size: 9, weight: .semibold))
            .foregroundStyle(.tertiary)
            .accessibilityHidden(true)
    }

    private func label(for crumb: RemotePathBreadcrumb) -> String {
        crumb.path == RemoteStorageNavigationPath.storageRoot ? OpalL10n.text("files.path.storage") : crumb.title
    }
}
