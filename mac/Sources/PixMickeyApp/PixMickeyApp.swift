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

    func applicationDidFinishLaunching(_ notification: Notification) {
        statusItem = NSStatusBar.system.statusItem(withLength: NSStatusItem.variableLength)
        updateStatusIcon()

        controller.start { [weak self] in
            self?.rebuildMenu()
            self?.updateStatusIcon()
        }
        rebuildMenu()
    }

    private func updateStatusIcon() {
        guard let button = statusItem.button else { return }
        let symbol = controller.connectionStatus.isConnected ? "mic.fill" : "mic.slash"
        button.image = NSImage(systemSymbolName: symbol, accessibilityDescription: "PixMickey")
    }

    private func rebuildMenu() {
        let menu = NSMenu()

        let statusLine = NSMenuItem(title: controller.connectionStatus.label, action: nil, keyEquivalent: "")
        statusLine.isEnabled = false
        menu.addItem(statusLine)

        let pinLine = NSMenuItem(title: "Pairing PIN: \(controller.pairingPin)", action: #selector(newPairingPin), keyEquivalent: "")
        pinLine.target = self
        menu.addItem(pinLine)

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

        menu.addItem(.separator())

        let debugItem = NSMenuItem(title: "Open Debug Inspector...", action: #selector(openDebugWindow), keyEquivalent: "d")
        debugItem.target = self
        menu.addItem(debugItem)

        let quitItem = NSMenuItem(title: "Quit PixMickey", action: #selector(quitApp), keyEquivalent: "q")
        quitItem.target = self
        menu.addItem(quitItem)

        statusItem.menu = menu
    }

    @objc private func newPairingPin() {
        controller.regeneratePairingPin()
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
            window.title = "PixMickey Debug Inspector"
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
