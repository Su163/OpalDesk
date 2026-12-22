import AppKit
import OpalDeskCore
import SwiftUI
import Testing
@testable import OpalDeskMac

@MainActor
struct FileToolsLayoutTests {
    @Test(arguments: [AppLanguage.zhHans, .en])
    func apkReceiptDoesNotReserveAnInstallationForm(_ language: AppLanguage) throws {
        let receipt = try measure(installer(.succeeded(message: "Installation succeeded")), language, "apk-success")
        let setup = try measure(installer(.idle), language, "apk-review")
        let progress = try measure(installer(.installing(progress: 0.6, message: "Demo package")), language, "apk-progress")
        let failure = try measure(installer(.failed(message: "Demo installation error")), language, "apk-failure")
        #expect(receipt.width == 520)
        #expect(receipt.height > 150 && receipt.height < 290)
        #expect(setup.height > receipt.height + 75)
        #expect(progress.height < setup.height)
        #expect(failure.height > setup.height)
    }

    @Test(arguments: [AppLanguage.zhHans, .en])
    func fileToolsRenderDeepPathsAtNarrowAndWideWidths(_ language: AppLanguage) throws {
        let location = RemoteStorageNavigationPath("/sdcard/Download/2026 归档/工作文档/安装包/Camera")
        for width in [CGFloat(218), 720] {
            let path = RemoteFilePathBar(location: location, isConnected: true) { _ in }
                .padding(6)
                .frame(width: width)
                .background(OpalAmbientBackdrop())
            let size = try measure(path, language, "breadcrumbs-\(Int(width))", dark: width < 300)
            #expect(size.width == width)
            #expect(size.height >= OpalControlSize.iconButtonCompact && size.height < 60)
        }
        let table = DeviceFileTable(
            items: fileItems, selectedPath: .constant(fileItems[0].path),
            canPreview: { !$0.isDirectory },
            onActivate: { _ in Issue.record("Laying out file rows must not activate a file") },
            onDownload: { _ in Issue.record("Laying out file rows must not download a file") }
        )
        .frame(width: 420, height: 230)
        let tableSize = try measure(table, language, "device-file-table")
        #expect(tableSize == CGSize(width: 420, height: 230))
    }

    @Test(arguments: [AppLanguage.zhHans, .en])
    func longFeedbackReplyKeepsTheDialogBounded(_ language: AppLanguage) throws {
        let text = "示例：这里是较长的反馈，链接 https://example.com/release 仍可选中和打开。\n"
        let record = FeedbackRecord(
            eventId: String(repeating: "a", count: 32), shortCode: "AB-1234567890",
            summary: "窗口缩放反馈", reportedVersion: "1.0.45", createdAtMs: 1, replyNote: String(repeating: text, count: 30)
        )
        let size = try measure(FeedbackReplyReceipt(record: record, onDone: {}), language, "feedback-long-reply")
        #expect(size.width == 420)
        #expect(size.height > 260 && size.height < 410)
    }

    @Test func deviceFileTableUsesNativeRowsAndSelectionDoesNotActivateFiles() throws {
        let table = DeviceFileTable(
            items: fileItems, selectedPath: .constant(nil),
            canPreview: { !$0.isDirectory },
            onActivate: { _ in Issue.record("Selection did not request activation") },
            onDownload: { _ in Issue.record("Selection did not request download") }
        )
        let hosted = NSHostingView(rootView: table.frame(width: 420, height: 230))
        let bounds = CGRect(x: 0, y: 0, width: 420, height: 230)
        let window = NSWindow(contentRect: bounds, styleMask: [.titled], backing: .buffered, defer: true)
        window.isReleasedWhenClosed = false
        defer { window.close() }
        window.contentView = hosted
        hosted.layoutSubtreeIfNeeded()
        let native = try #require(nativeTable(in: hosted))
        native.layoutSubtreeIfNeeded()
        #expect(native.numberOfRows == fileItems.count)
        native.selectRowIndexes(IndexSet(integer: 0), byExtendingSelection: false)
        #expect(native.selectedRow == 0)
    }

    private func nativeTable(in view: NSView) -> NSTableView? {
        if let table = view as? NSTableView { return table }
        return view.subviews.lazy.compactMap { nativeTable(in: $0) }.first
    }

    private var fileItems: [RemoteFileItem] {
        [
            .init(name: "安装包", path: "/sdcard/Download/安装包", isDirectory: true, sizeBytes: 0, modifiedAtMs: 0),
            .init(name: "Demo.apk", path: "/sdcard/Download/Demo.apk", isDirectory: false, sizeBytes: 3_145_728, modifiedAtMs: 0),
            .init(name: "设计参考.pdf", path: "/sdcard/Download/设计参考.pdf", isDirectory: false, sizeBytes: 24_000, modifiedAtMs: 0)
        ]
    }

    private func installer(_ state: ApkInstallState) -> ApkInstallerSheet {
        let url = URL(fileURLWithPath: "/fixture/OpalDemo.apk")
        let info = AndroidPackageInfo(
            fileURL: url, fileName: "OpalDemo.apk", fileSizeBytes: 6_000_000, format: .apk,
            packageName: "io.opal.fixture", appName: "Opal Demo", versionName: "2.4", versionCode: 24,
            warnings: ["Only install this package if you trust where it came from."]
        )
        return ApkInstallerSheet(
            packageURL: url, preloadedInfo: info, installState: state,
            targetDeviceName: "Demo Phone",
            targetPicker: AnyView(Label("Demo Phone", systemImage: "iphone")),
            onInstall: { _, _, _ in Issue.record("Rendering must not start an installation") },
            onPrepareReinstall: { Issue.record("Rendering must not prepare an installation") },
            onCancel: {}
        )
    }

    private func measure<V: View>(_ view: V, _ language: AppLanguage, _ file: String, dark: Bool = false) throws -> CGSize {
        let original = OpalL10n.currentPreference
        OpalL10n.currentPreference = language
        defer { OpalL10n.currentPreference = original }

        let hosted = NSHostingView(rootView: view.environment(\.colorScheme, dark ? .dark : .light))
        let appearance = try #require(NSAppearance(named: dark ? .darkAqua : .aqua))
        hosted.appearance = appearance
        let size = hosted.fittingSize
        guard let folder = ProcessInfo.processInfo.environment["OPAL_FILE_UI_PREVIEW_DIR"] else { return size }
        hosted.frame = CGRect(origin: .zero, size: size)
        hosted.layoutSubtreeIfNeeded()
        let image = try #require(hosted.bitmapImageRepForCachingDisplay(in: hosted.bounds))
        appearance.performAsCurrentDrawingAppearance { hosted.cacheDisplay(in: hosted.bounds, to: image) }
        let data = try #require(image.representation(using: .png, properties: [:]))
        let directory = URL(fileURLWithPath: folder, isDirectory: true)
        try data.write(to: directory.appendingPathComponent("\(file)-\(language.rawValue).png"))
        return size
    }
}
