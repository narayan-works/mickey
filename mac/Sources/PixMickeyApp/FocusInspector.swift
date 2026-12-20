import AppKit
import ApplicationServices
import Foundation

struct FocusTarget: Equatable, Sendable {
    let focused: Bool
    let label: String
    var app: String = ""
}

enum FocusInspector {
    private static let textRoles: Set<String> = [
        kAXTextFieldRole as String,
        kAXTextAreaRole as String,
        kAXComboBoxRole as String,
        "AXSearchField",
        "AXWebArea"
    ]

    @MainActor private static var detail = ""
    @MainActor private static var lastLogged = ""

    /// 1) find the frontmost app, 2) check the focused element is a text box,
    /// 3) "dictating in <app>" if so, otherwise "no textbox".
    @MainActor
    static func currentTarget() -> FocusTarget {
        detail = ""
        let appName = NSWorkspace.shared.frontmostApplication?.localizedName ?? "Mac"
        var target = rawTarget()
        target.app = appName.lowercased()
        let line = "app=\(appName) \(detail) -> focused=\(target.focused)"
        if line != lastLogged {
            lastLogged = line
            appendLog(line)
        }
        return target
    }

    private static func appendLog(_ line: String) {
        let url = URL(fileURLWithPath: "/tmp/pixmickey-focus.log")
        let text = "\(Date()) \(line)\n"
        if let h = try? FileHandle(forWritingTo: url) {
            h.seekToEndOfFile(); h.write(Data(text.utf8)); try? h.close()
        } else {
            try? text.write(to: url, atomically: true, encoding: .utf8)
        }
    }

    @MainActor
    private static func rawTarget() -> FocusTarget {
        let appName = NSWorkspace.shared.frontmostApplication?.localizedName ?? "Mac"
        var focusedRef: CFTypeRef?
        var err: AXError = .failure
        var appErr: AXError = .failure
        if let app = NSWorkspace.shared.frontmostApplication {
            let pid = app.processIdentifier
            let appEl = AXUIElementCreateApplication(pid)
            let firstContact = enableAccessibility(for: pid, element: appEl)
            err = AXUIElementCopyAttributeValue(appEl, kAXFocusedUIElementAttribute as CFString, &focusedRef)
            // Chromium/Electron/WebKit apps build their AX tree only after being asked; give it a moment.
            if firstContact {
                var tries = 0
                while err != .success && tries < 5 {
                    Thread.sleep(forTimeInterval: 0.2)
                    focusedRef = nil
                    err = AXUIElementCopyAttributeValue(appEl, kAXFocusedUIElementAttribute as CFString, &focusedRef)
                    tries += 1
                }
            }
            // Still failing: ask the app again now and then (some only react on a later request).
            if err != .success {
                let n = (failureCounts[pid] ?? 0) + 1
                failureCounts[pid] = n
                if n == 2 || n == 5 {
                    setAccessibilityFlags(appEl)
                }
            } else {
                failureCounts[pid] = 0
            }
        }
        appErr = err
        if err != .success || focusedRef == nil {
            focusedRef = nil
            err = AXUIElementCopyAttributeValue(AXUIElementCreateSystemWide(), kAXFocusedUIElementAttribute as CFString, &focusedRef)
        }
        guard err == .success, let focusedEl = focusedRef, CFGetTypeID(focusedEl) == AXUIElementGetTypeID() else {
            detail = "appErr=\(appErr.rawValue) sysErr=\(err.rawValue)"
            return FocusTarget(focused: false, label: "no textbox")
        }

        var current: AXUIElement? = unsafeBitCast(focusedEl, to: AXUIElement.self)
        for _ in 0..<6 {
            guard let el = current else { break }
            var roleRef: CFTypeRef?
            AXUIElementCopyAttributeValue(el, kAXRoleAttribute as CFString, &roleRef)
            detail += (detail.isEmpty ? "roles=" : ">") + ((roleRef as? String) ?? "?")
            if isElementEditable(el) {
                return FocusTarget(focused: true, label: "dictating in \(appName.lowercased())...")
            }
            var parentRef: CFTypeRef?
            if AXUIElementCopyAttributeValue(el, kAXParentAttribute as CFString, &parentRef) == .success,
               let p = parentRef,
               CFGetTypeID(p) == AXUIElementGetTypeID() {
                current = unsafeBitCast(p, to: AXUIElement.self)
            } else {
                current = nil
            }
        }
        return FocusTarget(focused: false, label: "no textbox")
    }

    // Chromium/Electron apps only build their accessibility tree when asked.
    @MainActor private static var enabledPids = Set<pid_t>()

    @MainActor private static var failureCounts = [pid_t: Int]()

    @MainActor
    @discardableResult
    private static func enableAccessibility(for pid: pid_t, element: AXUIElement) -> Bool {
        guard !enabledPids.contains(pid) else { return false }
        enabledPids.insert(pid)
        setAccessibilityFlags(element)
        return true
    }

    private static func setAccessibilityFlags(_ element: AXUIElement) {
        AXUIElementSetAttributeValue(element, "AXManualAccessibility" as CFString, kCFBooleanTrue)
        AXUIElementSetAttributeValue(element, "AXEnhancedUserInterface" as CFString, kCFBooleanTrue)
    }

    private static func isElementEditable(_ element: AXUIElement) -> Bool {
        var roleRef: CFTypeRef?
        AXUIElementCopyAttributeValue(element, kAXRoleAttribute as CFString, &roleRef)
        let role = roleRef as? String ?? ""
        if textRoles.contains(role) { return true }

        var editableRef: CFTypeRef?
        AXUIElementCopyAttributeValue(element, "AXEditable" as CFString, &editableRef)
        if (editableRef as? Bool) == true { return true }

        var valueSettable = DarwinBoolean(false)
        if AXUIElementIsAttributeSettable(element, kAXValueAttribute as CFString, &valueSettable) == .success,
           valueSettable.boolValue {
            return true
        }

        var rangeRef: CFTypeRef?
        if AXUIElementCopyAttributeValue(element, kAXSelectedTextRangeAttribute as CFString, &rangeRef) == .success,
           rangeRef != nil {
            return true
        }
        return false
    }
}
