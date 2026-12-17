import AppKit
import SwiftUI

enum VirtualGamepadButton: UInt16 {
    case south, east, west, north, lb, rb, view, menu, l3, r3, up, right, down, left
    var mask: UInt16 { 1 << rawValue }
}

struct VirtualGamepadSample: Equatable {
    var buttons: UInt16 = 0
    var lx: Int16 = 0
    var ly: Int16 = 0
    var rx: Int16 = 0
    var ry: Int16 = 0
    var lt: UInt8 = 0
    var rt: UInt8 = 0

    static func stick(x: CGFloat, y: CGFloat) -> (Int16, Int16) {
        let a = x.isFinite ? min(1, max(-1, x)) : 0
        let b = y.isFinite ? min(1, max(-1, y)) : 0
        let radius = max(1, hypot(a, b))
        return (Int16((a / radius * 32767).rounded()), Int16((b / radius * 32767).rounded()))
    }
}

/// A lease owner attaches this after validation, orders samples and handles revoke/leave.
struct VirtualGamepadPanel: View {
    let isChinese: Bool
    let onSample: (VirtualGamepadSample) -> Void
    let onClose: () -> Void

    @State private var classic = false
    @State private var sample = VirtualGamepadSample()
    @Environment(\.controlActiveState) private var activeState

    var body: some View {
        VStack(spacing: 12) {
            HStack {
                Text(isChinese ? "虚拟手柄" : "On-screen controller").font(.headline)
                Spacer()
                Button(classic ? (isChinese ? "经典" : "Classic") : (isChinese ? "现代" : "Modern")) {
                    neutral()
                    classic.toggle()
                }
                Button {
                    neutral()
                    onClose()
                } label: {
                    Image(systemName: "xmark")
                }
                .accessibilityLabel(isChinese ? "关闭手柄" : "Close controller")
            }
            HStack {
                trigger("LT", leading: true)
                key(.lb, "LB")
                Spacer()
                key(.rb, "RB")
                trigger("RT", leading: false)
            }
            HStack(spacing: 10) {
                if classic { directions; stick(leading: true) }
                else { stick(leading: true); directions }
                VStack(spacing: 8) {
                    key(.view, isChinese ? "查看" : "View")
                    key(.menu, isChinese ? "菜单" : "Menu")
                }
                stick(leading: false)
                diamond(top: (.north, "Y"), left: (.west, "X"), right: (.east, "B"), bottom: (.south, "A"))
            }
        }
        .padding(14)
        .background(.regularMaterial, in: RoundedRectangle(cornerRadius: 20))
        .overlay(RoundedRectangle(cornerRadius: 20).strokeBorder(.primary.opacity(0.12)).allowsHitTesting(false))
        .onAppear { onSample(sample) }
        .onDisappear(perform: neutral)
        .onChange(of: activeState) { _, value in if value != .key { neutral() } }
    }

    private var directions: some View {
        diamond(top: (.up, "↑"), left: (.left, "←"), right: (.right, "→"), bottom: (.down, "↓"))
    }

    private func diamond(top: (VirtualGamepadButton, String), left: (VirtualGamepadButton, String),
                         right: (VirtualGamepadButton, String), bottom: (VirtualGamepadButton, String)) -> some View {
        VStack(spacing: 2) {
            key(top.0, top.1)
            HStack(spacing: 20) { key(left.0, left.1); key(right.0, right.1) }
            key(bottom.0, bottom.1)
        }
    }

    private func key(_ key: VirtualGamepadButton, _ label: String) -> some View {
        VirtualGamepadPress(label: label) { pressed in
            update { state in
                if pressed { state.buttons |= key.mask }
                else { state.buttons &= ~key.mask }
            }
        }
    }

    private func trigger(_ label: String, leading: Bool) -> some View {
        VirtualGamepadPress(label: label) { pressed in
            update { state in
                let value: UInt8 = pressed ? 255 : 0
                if leading { state.lt = value } else { state.rt = value }
            }
        }
    }

    private func stick(leading: Bool) -> some View {
        let label = leading ? (isChinese ? "左摇杆" : "Left stick") : (isChinese ? "右摇杆" : "Right stick")
        return VStack(spacing: 4) {
            VirtualGamepadStick(label: label) { x, y in
                update { state in
                    if leading { state.lx = x; state.ly = y } else { state.rx = x; state.ry = y }
                }
            }
            key(leading ? .l3 : .r3, leading ? "L3" : "R3")
        }
    }

    private func update(_ change: (inout VirtualGamepadSample) -> Void) {
        var next = sample
        change(&next)
        guard next != sample else { return }
        sample = next
        onSample(next)
    }

    private func neutral() { update { $0 = VirtualGamepadSample() } }
}

private struct VirtualGamepadPress: View {
    let label: String
    let onPress: (Bool) -> Void
    @GestureState private var held = false
    @FocusState private var focused: Bool
    @State private var keyboardHeld = false

    var body: some View {
        Text(label)
            .font(.system(size: 12, weight: .semibold, design: .rounded))
            .frame(minWidth: 36, minHeight: 36)
            .background(held ? Color.accentColor.opacity(0.45) : Color.primary.opacity(0.08),
                        in: RoundedRectangle(cornerRadius: 10))
            .contentShape(Rectangle())
            .gesture(DragGesture(minimumDistance: 0).updating($held) { _, value, _ in value = true })
            .onChange(of: held) { _, new in onPress(new || keyboardHeld) }
            .focusable()
            .focused($focused)
            .onChange(of: focused) { _, value in
                if !value && keyboardHeld { keyboardHeld = false; onPress(held) }
            }
            .onKeyPress(keys: [.space, .return], phases: [.down, .up]) { press in
                keyboardHeld = press.phase == .down
                onPress(held || keyboardHeld)
                return .handled
            }
            .accessibilityAddTraits(.isButton)
            .accessibilityAction { onPress(true); onPress(false) }
    }
}

private struct VirtualGamepadStick: View {
    let label: String
    let onMove: (Int16, Int16) -> Void
    @GestureState private var held = false
    @State private var offset: CGSize = .zero

    var body: some View {
        Circle().fill(.primary.opacity(0.10))
            .overlay {
                Circle().fill(.primary.opacity(held ? 0.55 : 0.32))
                    .frame(width: 34, height: 34).offset(offset)
            }
            .frame(width: 64, height: 64)
            .contentShape(Circle())
            .gesture(DragGesture(minimumDistance: 0)
                .updating($held) { _, value, _ in value = true }
                .onChanged { drag in
                    let (x, y) = VirtualGamepadSample.stick(x: (drag.location.x - 32) / 32, y: (drag.location.y - 32) / 32)
                    offset = CGSize(width: CGFloat(x) / 32767 * 13, height: CGFloat(y) / 32767 * 13)
                    onMove(x, y)
                })
            .onChange(of: held) { _, new in
                if !new { offset = .zero; onMove(0, 0) }
            }
            .accessibilityLabel(label)
    }
}
