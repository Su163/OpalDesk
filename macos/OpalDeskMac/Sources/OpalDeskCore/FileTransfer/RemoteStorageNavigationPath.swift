import Foundation

/// The daemon's "/" and Android's emulated-storage alias refer to the same phone storage root.
public struct RemoteStorageNavigationPath: Equatable, Sendable {
    public static let storageRoot = "/sdcard"
    private static let emulatedStorage = "/storage/emulated/0"

    public let directory: String
    public let breadcrumbs: [RemotePathBreadcrumb]
    public var ancestors: [RemotePathBreadcrumb] { Array(breadcrumbs.dropLast()) }
    public var parent: RemotePathBreadcrumb? { ancestors.last }
    public var current: RemotePathBreadcrumb { breadcrumbs[breadcrumbs.count - 1] }

    public init(_ path: String) {
        let normalized = FileBrowserPresentation.normalizePath(path)
        if normalized == "/" {
            directory = Self.storageRoot
        } else if normalized == Self.emulatedStorage || normalized.hasPrefix(Self.emulatedStorage + "/") {
            directory = Self.storageRoot + normalized.dropFirst(Self.emulatedStorage.count)
        } else {
            directory = normalized
        }
        let raw = FileBrowserPresentation.pathBreadcrumbs(for: directory)
        breadcrumbs = raw.dropFirst().first?.path == Self.storageRoot ? Array(raw.dropFirst()) : raw
    }
}
