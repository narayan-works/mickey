import AppKit
import PixMickeyCore
import SwiftUI

@main
struct PixMickeyMain {
    static func main() {
        let app = NSApplication.shared
        let delegate = AppDelegate()
        app.delegate = delegate
        app.setActivationPolicy(.accessory)
        app.run()
    }
}

@MainActor
final class AppDelegate: NSObject, NSApplicationDelegate {
    private var statusItem: NSStatusItem!
    private let controller = AppController()
    private var debugWindow: NSWindow?
    private var iconAnimator: StatusIconAnimator?

    func applicationDidFinishLaunching(_ notification: Notification) {
        statusItem = NSStatusBar.system.statusItem(withLength: NSStatusItem.variableLength)
        if let button = statusItem.button {
            iconAnimator = StatusIconAnimator(button: button, controller: controller)
        }

        controller.start { [weak self] in
            self?.rebuildMenu()
            self?.updateStatusIcon()
        }
        rebuildMenu()
    }

    private func updateStatusIcon() {}  // the animator reads controller state itself

    private func rebuildMenu() {
        let menu = NSMenu()

        let statusLine = NSMenuItem(title: controller.connectionStatus.label, action: nil, keyEquivalent: "")
        statusLine.isEnabled = false
        menu.addItem(statusLine)

        if let pin = controller.pairingPin {
            let pinLine = NSMenuItem(title: "Pairing PIN: \(pin)", action: nil, keyEquivalent: "")
            pinLine.isEnabled = false
            menu.addItem(pinLine)
        } else if controller.hasPairedPhone {
            let forget = NSMenuItem(title: "Forget Paired Phone", action: #selector(forgetPhone), keyEquivalent: "")
            forget.target = self
            menu.addItem(forget)
        }

        if !controller.accessibilityGranted {
            let axItem = NSMenuItem(title: "⚠️ Grant Accessibility Permission...", action: #selector(grantAccessibility), keyEquivalent: "")
            axItem.target = self
            menu.addItem(axItem)
        }

        menu.addItem(.separator())

        // Trigger mode
        for trigger in TriggerType.allCases {
            let item = NSMenuItem(title: trigger.displayName, action: #selector(selectTrigger(_:)), keyEquivalent: "")
            item.target = self
            item.representedObject = trigger.rawValue
            item.state = controller.triggerType == trigger ? .on : .off
            menu.addItem(item)
        }

        let shortcutItem = NSMenuItem(title: "Shortcut: \(controller.shortcutLabel)", action: #selector(changeShortcut), keyEquivalent: "")
        shortcutItem.target = self
        menu.addItem(shortcutItem)

        menu.addItem(.separator())

        let debugItem = NSMenuItem(title: "Open Debug Inspector...", action: #selector(openDebugWindow), keyEquivalent: "d")
        debugItem.target = self
        menu.addItem(debugItem)

        let quitItem = NSMenuItem(title: "Quit Mickey", action: #selector(quitApp), keyEquivalent: "q")
        quitItem.target = self
        menu.addItem(quitItem)

        statusItem.menu = menu
    }

    private var recorderPanel: NSPanel?
    private var recorderMonitor: Any?
    private var recorderHint: NSTextField?

    private static let keyNames: [UInt16: String] = [
        49: "Space", 36: "↩", 48: "⇥", 51: "⌫", 123: "←", 124: "→", 125: "↓", 126: "↑",
        122: "F1", 120: "F2", 99: "F3", 118: "F4", 96: "F5", 97: "F6", 98: "F7", 100: "F8",
        101: "F9", 109: "F10", 103: "F11", 111: "F12"
    ]

    @objc private func changeShortcut() {
        guard recorderPanel == nil else { recorderPanel?.makeKeyAndOrderFront(nil); return }
        controller.setShortcutRecording(true)

        let panel = NSPanel(contentRect: NSRect(x: 0, y: 0, width: 340, height: 120),
                            styleMask: [.titled, .closable], backing: .buffered, defer: false)
        panel.title = "Change shortcut"
        panel.isReleasedWhenClosed = false
        panel.level = .floating
        let title = NSTextField(labelWithString: "Press the new shortcut")
        title.font = .systemFont(ofSize: 15, weight: .semibold)
        title.alignment = .center
        title.frame = NSRect(x: 0, y: 68, width: 340, height: 22)
        let hint = NSTextField(labelWithString: "Current: \(controller.shortcutLabel)   ·   Esc to cancel")
        hint.font = .systemFont(ofSize: 12)
        hint.textColor = .secondaryLabelColor
        hint.alignment = .center
        hint.frame = NSRect(x: 0, y: 40, width: 340, height: 18)
        panel.contentView?.addSubview(title)
        panel.contentView?.addSubview(hint)
        recorderHint = hint
        recorderPanel = panel
        panel.center()
        NSApp.activate(ignoringOtherApps: true)
        panel.makeKeyAndOrderFront(nil)

        NotificationCenter.default.addObserver(forName: NSWindow.willCloseNotification, object: panel, queue: .main) { [weak self] _ in
            MainActor.assumeIsolated { self?.finishShortcutRecording() }
        }

        recorderMonitor = NSEvent.addLocalMonitorForEvents(matching: .keyDown) { [weak self] event in
            guard let self else { return event }
            if event.keyCode == 53 { self.finishShortcutRecording(); return nil }   // Esc
            let m = event.modifierFlags.intersection([.command, .control, .option, .shift])
            guard !m.isEmpty else {
                self.recorderHint?.stringValue = "Include at least one of  ⌃ ⌥ ⇧ ⌘"
                return nil
            }
            var flags: CGEventFlags = []
            if m.contains(.command) { flags.insert(.maskCommand) }
            if m.contains(.control) { flags.insert(.maskControl) }
            if m.contains(.option) { flags.insert(.maskAlternate) }
            if m.contains(.shift) { flags.insert(.maskShift) }
            let name = Self.keyNames[event.keyCode]
                ?? (event.charactersIgnoringModifiers?.uppercased() ?? "Key \(event.keyCode)")
            self.controller.applyShortcut(.init(keyCode: Int64(event.keyCode), modifiers: flags.rawValue, key: name))
            self.finishShortcutRecording()
            self.rebuildMenu()
            return nil
        }
    }

    private func finishShortcutRecording() {
        if let monitor = recorderMonitor { NSEvent.removeMonitor(monitor) }
        recorderMonitor = nil
        controller.setShortcutRecording(false)
        let panel = recorderPanel
        recorderPanel = nil
        recorderHint = nil
        panel?.close()
    }

    @objc private func forgetPhone() {
        controller.forgetPhone()
    }

    @objc private func grantAccessibility() {
        controller.refreshAccessibility(prompt: true)
    }

    @objc private func selectMode(_ sender: NSMenuItem) {
        if let raw = sender.representedObject as? String, let mode = DictationMode(rawValue: raw) {
            controller.selectedMode = mode
            rebuildMenu()
        }
    }

    @objc private func selectTrigger(_ sender: NSMenuItem) {
        if let raw = sender.representedObject as? String, let trigger = TriggerType(rawValue: raw) {
            controller.triggerType = trigger
            rebuildMenu()
        }
    }

    @objc private func togglePolish() {
        controller.polishEnabled.toggle()
        rebuildMenu()
    }

    @objc private func openDebugWindow() {
        if debugWindow == nil {
            let hosting = NSHostingController(rootView: DebugInspectorView(controller: controller))
            let window = NSWindow(contentViewController: hosting)
            window.title = "Mickey Debug Inspector"
            window.setContentSize(NSSize(width: 680, height: 500))
            window.isReleasedWhenClosed = false
            debugWindow = window
        }
        NSApp.activate(ignoringOtherApps: true)
        debugWindow?.makeKeyAndOrderFront(nil)
    }

    @objc private func quitApp() {
        NSApp.terminate(nil)
    }
}
