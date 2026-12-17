import Foundation
import OpalDeskCore

/// Each on-screen panel is bound to one selected desktop companion lease. A late
/// status from a previously selected companion never opens the replacement panel.
@MainActor
final class MacDashboardGamepad {
    let session = MacVirtualGamepadSession()
    private var manager: CompanionConnectionManager?
    private var listener: UUID?
    private var binding = UUID()

    func attach(manager: CompanionConnectionManager?, route: CompanionConnectionManager.VirtualGamepadRoute?) {
        detach()
        guard let manager, let route else { return }
        let expectedBinding = binding
        if let listener = manager.observeVirtualGamepad(route, { [weak self] frame in
            Task { @MainActor [weak self] in
                guard let self, self.binding == expectedBinding else { return }
                _ = self.session.receive(frame)
            }
        }) {
            self.manager = manager
            self.listener = listener
            session.attach { [weak manager] frame in
                manager?.sendVirtualGamepad(frame, on: route) == true
            }
        }
    }

    func detach() {
        session.detach() // Send neutral and leave while still bound to the old exact route.
        binding = UUID()
        if let listener { manager?.removeVirtualGamepadObserver(listener) }
        listener = nil
        manager = nil
    }
}
