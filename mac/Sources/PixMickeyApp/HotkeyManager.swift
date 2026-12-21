import AppKit
import ApplicationServices
import AppKit
import Carbon
import Foundation
import PixMickeyCore

@MainActor
final class HotkeyManager {
    var triggerType: TriggerType = .ptt
    var onStart: (() -> Void)?
    var onStop: (() -> Void)?
    /// Return/Enter pressed: the message was most likely sent.
    var onSubmit: (() -> Void)?
    var onPermissionChanged: ((Bool) -> Void)?

    struct Shortcut: Codable, Equatable {
        var keyCode: Int64
        var modifiers: UInt64      // CGEventFlags raw value, only cmd/ctrl/opt/shift
        var key: String            // display name of the key, e.g. "M"

        static let relevant: CGEventFlags = [.maskCommand, .maskControl, .maskAlternate, .maskShift]
        static let `default` = Shortcut(keyCode: Int64(kVK_ANSI_M), modifiers: CGEventFlags.maskAlternate.rawValue, key: "M")

        var flags: CGEventFlags { CGEventFlags(rawValue: modifiers) }
        /// e.g. "⌥ + m": modifier symbols and the key joined with " + "; single letters in lowercase.
        var label: String {
            var parts: [String] = []
            if flags.contains(.maskControl) { parts.append("⌃") }
            if flags.contains(.maskAlternate) { parts.append("⌥") }
            if flags.contains(.maskShift) { parts.append("⇧") }
            if flags.contains(.maskCommand) { parts.append("⌘") }
            parts.append(key.count == 1 ? key.lowercased() : key)
            return parts.joined(separator: " + ")
        }
    }

    private static let defaultsKey = "hotkeyShortcut"
    var shortcut: Shortcut = {
        if let data = UserDefaults.standard.data(forKey: HotkeyManager.defaultsKey),
           let s = try? JSONDecoder().decode(Shortcut.self, from: data) { return s }
        return .default
    }() {
        didSet {
            if let data = try? JSONEncoder().encode(shortcut) {
                UserDefaults.standard.set(data, forKey: Self.defaultsKey)
            }
            isPressed = false
            isToggledOn = false
        }
    }
    /// While true the tap lets every key through, so the settings window can capture a new shortcut.
    var isRecording = false

    private var eventTap: CFMachPort?
    private var runLoopSource: CFRunLoopSource?
    private var isPressed = false
    private var isToggledOn = false

    static func checkAccessibility(prompt: Bool) -> Bool {
        let options = ["AXTrustedCheckOptionPrompt": prompt] as CFDictionary
        let trusted = AXIsProcessTrustedWithOptions(options)
        if prompt && !trusted {
            if let url = URL(string: "x-apple.systempreferences:com.apple.preference.security?Privacy_Accessibility") {
                NSWorkspace.shared.open(url)
            }
            // The app is already in the list at this point; close macOS's leftover prompt.
            DispatchQueue.main.asyncAfter(deadline: .now() + 1.0) { dismissAccessibilityPrompt() }
        }
        return trusted
    }

    /// Closes macOS's "would like to control this computer" dialog (owned by a helper
    /// agent that launchd restarts on demand), so it doesn't linger over System Settings.
    nonisolated static func dismissAccessibilityPrompt() {
        let apps = NSRunningApplication.runningApplications(
            withBundleIdentifier: "com.apple.accessibility.universalAccessAuthWarn"
        )
        for app in apps {
            app.terminate()
            DispatchQueue.main.asyncAfter(deadline: .now() + 0.4) {
                if !app.isTerminated { app.forceTerminate() }
            }
        }
    }

    func start() -> Bool {
        stop()
        let trusted = Self.checkAccessibility(prompt: false)
        onPermissionChanged?(trusted)
        guard trusted else { return false }

        let mask = (1 << CGEventType.keyDown.rawValue)
            | (1 << CGEventType.keyUp.rawValue)
            | (1 << CGEventType.flagsChanged.rawValue)

        let selfPtr = Unmanaged.passUnretained(self).toOpaque()
        guard let tap = CGEvent.tapCreate(
            tap: .cgSessionEventTap,
            place: .headInsertEventTap,
            options: .defaultTap,
            eventsOfInterest: CGEventMask(mask),
            callback: { _, type, event, refcon -> Unmanaged<CGEvent>? in
                guard let refcon else { return Unmanaged.passUnretained(event) }
                let manager = Unmanaged<HotkeyManager>.fromOpaque(refcon).takeUnretainedValue()
                let handled = manager.handleEvent(type: type, event: event)
                return handled ? nil : Unmanaged.passUnretained(event)
            },
            userInfo: selfPtr
        ) else {
            return false
        }

        let source = CFMachPortCreateRunLoopSource(kCFAllocatorDefault, tap, 0)
        CFRunLoopAddSource(CFRunLoopGetMain(), source, .commonModes)
        CGEvent.tapEnable(tap: tap, enable: true)
        self.eventTap = tap
        self.runLoopSource = source
        return true
    }

    func stop() {
        if let source = runLoopSource {
            CFRunLoopRemoveSource(CFRunLoopGetMain(), source, .commonModes)
            runLoopSource = nil
        }
        if let tap = eventTap {
            CGEvent.tapEnable(tap: tap, enable: false)
            CFMachPortInvalidate(tap)
            eventTap = nil
        }
        isPressed = false
        isToggledOn = false
    }

    private func handleEvent(type: CGEventType, event: CGEvent) -> Bool {
        if type == .tapDisabledByTimeout || type == .tapDisabledByUserInput {
            if let tap = eventTap {
                CGEvent.tapEnable(tap: tap, enable: true)
            }
            return false
        }

        if isRecording { return false }

        let keyCode = event.getIntegerValueField(.keyboardEventKeycode)
        let flags = event.flags
        let required = shortcut.flags
        let modsMatch = flags.intersection(Shortcut.relevant) == required

        if type == .flagsChanged && triggerType == .ptt && isPressed && !flags.contains(required) {
            isPressed = false
            DispatchQueue.main.async { [weak self] in self?.onStop?() }
            return false
        }

        if type == .keyDown, keyCode == Int64(kVK_Return) || keyCode == Int64(kVK_ANSI_KeypadEnter),
           event.getIntegerValueField(.keyboardEventAutorepeat) == 0 {
            DispatchQueue.main.async { [weak self] in self?.onSubmit?() }
            return false
        }

        guard keyCode == shortcut.keyCode else { return false }

        if type == .keyDown && modsMatch {
            let isRepeat = event.getIntegerValueField(.keyboardEventAutorepeat) != 0
            if isRepeat { return true }

            switch triggerType {
            case .ptt:
                if !isPressed {
                    isPressed = true
                    DispatchQueue.main.async { [weak self] in self?.onStart?() }
                }
            case .toggle:
                isToggledOn.toggle()
                let active = isToggledOn
                DispatchQueue.main.async { [weak self] in
                    if active { self?.onStart?() } else { self?.onStop?() }
                }
            }
            return true
        }

        if type == .keyUp && triggerType == .ptt && isPressed {
            isPressed = false
            DispatchQueue.main.async { [weak self] in self?.onStop?() }
            return true
        }

        return false
    }
}
