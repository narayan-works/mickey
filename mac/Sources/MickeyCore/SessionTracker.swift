import Foundation

public enum SessionEvent: Equatable, Sendable {
    case hudUpdate(text: String, state: PixelState)
    case hudHide
    case processing(Bool)
    case speaking(Bool)
    case commitText(text: String, source: String)
    case replaceText(backspaces: Int, wordBackspaces: Int, text: String, raw: Bool = false)
    case syncText(text: String, isFinal: Bool = false)
    case showError(code: String, message: String)
}

/// Tracks the active dictation session ID and monotonic sequence numbers
/// so stale or out-of-order frames from the Pixel are ignored.
public struct SessionTracker: Sendable {
    public private(set) var activeSessionId: String?
    public private(set) var lastSeq: Int = 0
    public private(set) var pixelState: PixelState = .idle
    public private(set) var liveText: String = ""

    public init() {}

    public mutating func beginSession(id: String) {
        activeSessionId = id
        lastSeq = 0
        liveText = ""
        pixelState = .listening
    }

    public mutating func cancelSession() {
        activeSessionId = nil
        lastSeq = 0
        liveText = ""
        pixelState = .idle
    }

    public mutating func handle(_ message: PixelToMacMessage) -> [SessionEvent] {
        switch message {
        case let .status(state, _):
            pixelState = state
            if state == .idle || state == .ready {
                if activeSessionId == nil {
                    return [.hudHide]
                }
            }
            return [.hudUpdate(text: liveText, state: state)]

        case let .partial(id, seq, text):
            guard id == activeSessionId, seq > lastSeq else {
                return []
            }
            lastSeq = seq
            liveText = text
            return [.hudUpdate(text: text, state: pixelState)]

        case let .commit(id, seq, text, source, isFinal):
            guard id == activeSessionId, seq > lastSeq else {
                return []
            }
            lastSeq = seq
            liveText = ""
            if isFinal {
                activeSessionId = nil
                pixelState = .idle
                return [.hudHide, .commitText(text: text, source: source)]
            } else {
                return [.hudUpdate(text: "", state: pixelState), .commitText(text: text, source: source)]
            }

        case let .replaceLast(id, seq, backspaces, wordBackspaces, text, raw):
            guard id == activeSessionId, seq > lastSeq else {
                return []
            }
            lastSeq = seq
            liveText = text
            return [.hudUpdate(text: text, state: pixelState), .replaceText(backspaces: backspaces, wordBackspaces: wordBackspaces, text: text, raw: raw)]

        case let .sync(id, seq, text, isFinal):
            guard id == activeSessionId, seq > lastSeq else {
                return []
            }
            lastSeq = seq
            liveText = text
            return [.hudUpdate(text: text, state: pixelState), .syncText(text: text, isFinal: isFinal)]

        case let .processing(id, active):
            return id == activeSessionId ? [.processing(active)] : []

        case let .speech(id, active):
            return id == activeSessionId ? [.speaking(active)] : []

        case let .remoteStart(id, _):
            beginSession(id: id)
            return [.hudUpdate(text: "", state: .listening)]

        case let .error(id, code, message):
            if let id, id != activeSessionId {
                return []
            }
            return [.showError(code: code, message: message)]
        }
    }
}
