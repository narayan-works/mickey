import AppKit
import Carbon
import Foundation

/// Serializes live text edits and atomic Cmd+V pastes so concurrent updates never
/// overlap and terminal/Ink TUIs (like Claude Code) never mangle synthetic keystrokes.
@MainActor
final class PasteManager {
    private struct PasteOp {
        let backspaces: Int
        let wordBackspaces: Int
        let text: String
        /// Live (not yet cleaned) words: a trailing "..." is typed after them.
        var raw = false
        /// Only remove the trailing "..." (end of dictation / disconnect).
        var clearDotsOnly = false
        /// `text` is the full desired dictation text; diff it against what is already typed.
        var sync = false
    }

    /// What this session has typed into the field so far (only used by sync ops).
    private var typed: [Character] = []

    private static let dots = "..."
    /// True while the field currently ends with our "..." marker.
    private var dotsShown = false
    /// Characters of raw live text typed since the last cleaned/committed text.
    /// A cleaned replacement may only delete this much, so it can never eat finalized text.
    private var liveTail = 0

    private var queue: [PasteOp] = []
    private var isPasting = false
    /// True while text is still being typed/pasted into the Mac app.
    var isBusy: Bool { isPasting || !queue.isEmpty }
    var restoreDelayMs: UInt64 = 120

    func enqueue(_ text: String) {
        let trimmed = text.trimmingCharacters(in: .whitespacesAndNewlines)
        guard !trimmed.isEmpty else { return }
        queue.append(PasteOp(backspaces: 0, wordBackspaces: 0, text: text))
        processNextIfNeeded()
    }

    /// Each sync carries the complete desired text, so older queued syncs are obsolete.
    func enqueueSync(_ text: String) {
        queue.removeAll { $0.sync }
        queue.append(PasteOp(backspaces: 0, wordBackspaces: 0, text: text, sync: true))
        processNextIfNeeded()
    }

    func enqueueReplace(backspaces: Int, wordBackspaces: Int = 0, text: String, raw: Bool = false) {
        guard backspaces > 0 || wordBackspaces > 0 || !text.isEmpty else { return }
        queue.append(PasteOp(backspaces: max(0, backspaces), wordBackspaces: max(0, wordBackspaces), text: text, raw: raw))
        processNextIfNeeded()
    }

    /// Removes the "..." marker once the text is final (runs after any queued edits).
    func clearDots() {
        queue.append(PasteOp(backspaces: 0, wordBackspaces: 0, text: "", clearDotsOnly: true))
        processNextIfNeeded()
    }

    private func processNextIfNeeded() {
        guard !isPasting, !queue.isEmpty else { return }
        isPasting = true
        let op = queue.removeFirst()

        Task { @MainActor in
            await performOp(op)
            isPasting = false
            processNextIfNeeded()
        }
    }

    private func performOp(_ op: PasteOp) async {
        // Take the "..." off first so every count below refers to the real text.
        if dotsShown {
            await sendBackspaces(Self.dots.count, optionHeld: false)
            dotsShown = false
            try? await Task.sleep(nanoseconds: 12_000_000)
        }
        if op.clearDotsOnly {
            liveTail = 0
            typed = []
            return
        }

        if op.sync {
            let target = Array(op.text)
            var common = 0
            while common < typed.count, common < target.count, typed[common] == target[common] { common += 1 }
            let toDelete = typed.count - common
            let suffix = String(target[common...])
            Self.trace("sync typed=\(typed.count) target=\(target.count) keep=\(common) delete=\(toDelete) type=\(suffix.count)")
            if toDelete > 0 {
                await sendBackspaces(toDelete, optionHeld: false)
                try? await Task.sleep(nanoseconds: 12_000_000)
            }
            if !suffix.isEmpty {
                let pasteboard = NSPasteboard.general
                let saved = snapshotPasteboard(pasteboard)
                pasteboard.clearContents()
                pasteboard.setString(suffix, forType: .string)
                sendCmdV()
                try? await Task.sleep(nanoseconds: restoreDelayMs * 1_000_000)
                restorePasteboard(pasteboard, items: saved)
            }
            typed = target
            return
        }

        var op = op
        if !op.raw {
            op = PasteOp(backspaces: min(op.backspaces, liveTail), wordBackspaces: op.wordBackspaces, text: op.text)
            liveTail = 0
        }

        if op.wordBackspaces > 0 {
            await sendBackspaces(op.wordBackspaces, optionHeld: true)
            try? await Task.sleep(nanoseconds: 12_000_000)
        } else if op.backspaces > 0 {
            await sendBackspaces(op.backspaces, optionHeld: false)
            try? await Task.sleep(nanoseconds: 12_000_000)
        }
        let textToPaste = op.raw ? op.text + Self.dots : op.text
        guard !textToPaste.isEmpty else { return }

        let pasteboard = NSPasteboard.general
        let savedItems = snapshotPasteboard(pasteboard)

        pasteboard.clearContents()
        pasteboard.setString(textToPaste, forType: .string)

        sendCmdV()
        if op.raw {
            dotsShown = true
            liveTail += op.text.count
        }

        try? await Task.sleep(nanoseconds: restoreDelayMs * 1_000_000)

        restorePasteboard(pasteboard, items: savedItems)
    }

    static func trace(_ line: String) {
        guard let data = "\(Date()) [EXEC] \(line)\n".data(using: .utf8) else { return }
        let url = URL(fileURLWithPath: "/tmp/pixmickey-live.log")
        if let h = try? FileHandle(forWritingTo: url) { h.seekToEndOfFile(); h.write(data); try? h.close() }
        else { try? data.write(to: url) }
    }

    private func sendBackspaces(_ count: Int, optionHeld: Bool) async {
        let src = CGEventSource(stateID: .hidSystemState)
        let delKey = CGKeyCode(kVK_Delete)
        for i in 0..<count {
            if let down = CGEvent(keyboardEventSource: src, virtualKey: delKey, keyDown: true),
               let up = CGEvent(keyboardEventSource: src, virtualKey: delKey, keyDown: false) {
                // Always set flags explicitly: otherwise the event inherits any modifier that is
                // physically held (e.g. Option from the hotkey) and Backspace becomes Option+Backspace,
                // which deletes whole words/lines.
                let flags: CGEventFlags = optionHeld ? .maskAlternate : []
                down.flags = flags
                up.flags = flags
                down.post(tap: .cghidEventTap)
                up.post(tap: .cghidEventTap)
            }
            if i + 1 < count {
                try? await Task.sleep(nanoseconds: optionHeld ? 2_000_000 : 1_000_000)
            }
        }
    }

    private func snapshotPasteboard(_ pasteboard: NSPasteboard) -> [[(NSPasteboard.PasteboardType, Data)]] {
        guard let items = pasteboard.pasteboardItems else { return [] }
        return items.map { item in
            item.types.compactMap { type in
                guard let data = item.data(forType: type) else { return nil }
                return (type, data)
            }
        }
    }

    private func restorePasteboard(_ pasteboard: NSPasteboard, items: [[(NSPasteboard.PasteboardType, Data)]]) {
        pasteboard.clearContents()
        guard !items.isEmpty else { return }
        let restored: [NSPasteboardItem] = items.map { entries in
            let item = NSPasteboardItem()
            for (type, data) in entries {
                item.setData(data, forType: type)
            }
            return item
        }
        pasteboard.writeObjects(restored)
    }

    private func sendCmdV() {
        let src = CGEventSource(stateID: .hidSystemState)
        let vKey = CGKeyCode(kVK_ANSI_V)
        guard let keyDown = CGEvent(keyboardEventSource: src, virtualKey: vKey, keyDown: true),
              let keyUp = CGEvent(keyboardEventSource: src, virtualKey: vKey, keyDown: false) else {
            return
        }
        keyDown.flags = .maskCommand
        keyUp.flags = .maskCommand
        keyDown.post(tap: .cghidEventTap)
        keyUp.post(tap: .cghidEventTap)
    }
}
