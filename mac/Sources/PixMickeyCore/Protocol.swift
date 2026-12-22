import Foundation

public enum DictationMode: String, Codable, CaseIterable, Sendable {
    case hybrid
    case mlkit
    case parakeet

    public var displayName: String {
        switch self {
        case .hybrid: return "Hybrid (ML Kit + Parakeet)"
        case .mlkit: return "ML Kit Basic"
        case .parakeet: return "Parakeet TDT"
        }
    }

    public var shortLabel: String {
        switch self {
        case .hybrid: return "Hybrid"
        case .mlkit: return "ML Kit"
        case .parakeet: return "Parakeet"
        }
    }
}

public enum TriggerType: String, Codable, CaseIterable, Sendable {
    case ptt
    case toggle

    public var displayName: String {
        switch self {
        case .ptt: return "Push to talk"
        case .toggle: return "Toggle"
        }
    }
}

public enum PixelState: String, Codable, Sendable {
    case ready
    case listening
    case finalizing
    case polishing
    case idle
}

// MARK: - Mac -> Pixel

public enum MacToPixelMessage: Encodable, Sendable {
    case start(id: String, mode: DictationMode, polish: Bool, trigger: TriggerType)
    case stop(id: String)
    case config(mode: DictationMode, polish: Bool)
    case target(focused: Bool, label: String, app: String)
    case clear

    private enum CodingKeys: String, CodingKey {
        case type, id, mode, polish, trigger, focused, label, app
    }

    public func encode(to encoder: Encoder) throws {
        var container = encoder.container(keyedBy: CodingKeys.self)
        switch self {
        case let .start(id, mode, polish, trigger):
            try container.encode("start", forKey: .type)
            try container.encode(id, forKey: .id)
            try container.encode(mode, forKey: .mode)
            try container.encode(polish, forKey: .polish)
            try container.encode(trigger, forKey: .trigger)
        case let .stop(id):
            try container.encode("stop", forKey: .type)
            try container.encode(id, forKey: .id)
        case let .config(mode, polish):
            try container.encode("config", forKey: .type)
            try container.encode(mode, forKey: .mode)
            try container.encode(polish, forKey: .polish)
        case let .target(focused, label, app):
            try container.encode("target", forKey: .type)
            try container.encode(focused, forKey: .focused)
            try container.encode(label, forKey: .label)
            try container.encode(app, forKey: .app)
        case .clear:
            try container.encode("clear", forKey: .type)
        }
    }

    public func toJSONString() throws -> String {
        let data = try JSONEncoder().encode(self)
        return String(decoding: data, as: UTF8.self)
    }
}

// MARK: - Pixel -> Mac

public enum PixelToMacMessage: Decodable, Equatable, Sendable {
    case status(state: PixelState, mode: DictationMode?)
    case partial(id: String, seq: Int, text: String)
    case commit(id: String, seq: Int, text: String, source: String, isFinal: Bool = true)
    case replaceLast(id: String, seq: Int, backspaces: Int, wordBackspaces: Int = 0, text: String, raw: Bool = false)
    /// `isFinal`: this text ends on a cleaned chunk (no raw live words after it).
    case sync(id: String, seq: Int, text: String, isFinal: Bool = false)
    case remoteStart(id: String, mode: DictationMode?)
    case processing(id: String, active: Bool)
    case speech(id: String, active: Bool)
    case error(id: String?, code: String, message: String)

    private enum CodingKeys: String, CodingKey {
        case type, state, mode, id, seq, text, source, code, message, final, backspaces, word_backspaces, raw, active
    }

    public init(from decoder: Decoder) throws {
        let container = try decoder.container(keyedBy: CodingKeys.self)
        let type = try container.decode(String.self, forKey: .type)
        switch type {
        case "status":
            let state = try container.decode(PixelState.self, forKey: .state)
            let mode = try container.decodeIfPresent(DictationMode.self, forKey: .mode)
            self = .status(state: state, mode: mode)
        case "partial":
            let id = try container.decode(String.self, forKey: .id)
            let seq = try container.decode(Int.self, forKey: .seq)
            let text = try container.decode(String.self, forKey: .text)
            self = .partial(id: id, seq: seq, text: text)
        case "commit":
            let id = try container.decode(String.self, forKey: .id)
            let seq = try container.decode(Int.self, forKey: .seq)
            let text = try container.decode(String.self, forKey: .text)
            let source = try container.decodeIfPresent(String.self, forKey: .source) ?? "unknown"
            let isFinal = try container.decodeIfPresent(Bool.self, forKey: .final) ?? true
            self = .commit(id: id, seq: seq, text: text, source: source, isFinal: isFinal)
        case "replace_last":
            let id = try container.decode(String.self, forKey: .id)
            let seq = try container.decode(Int.self, forKey: .seq)
            let backspaces = try container.decodeIfPresent(Int.self, forKey: .backspaces) ?? 0
            let wordBackspaces = try container.decodeIfPresent(Int.self, forKey: .word_backspaces) ?? 0
            let text = try container.decode(String.self, forKey: .text)
            let raw = try container.decodeIfPresent(Bool.self, forKey: .raw) ?? false
            self = .replaceLast(id: id, seq: seq, backspaces: backspaces, wordBackspaces: wordBackspaces, text: text, raw: raw)
        case "sync":
            let id = try container.decode(String.self, forKey: .id)
            let seq = try container.decode(Int.self, forKey: .seq)
            let text = try container.decode(String.self, forKey: .text)
            let isFinal = try container.decodeIfPresent(Bool.self, forKey: .final) ?? false
            self = .sync(id: id, seq: seq, text: text, isFinal: isFinal)
        case "processing":
            self = .processing(id: try container.decode(String.self, forKey: .id),
                               active: try container.decode(Bool.self, forKey: .active))
        case "speech":
            self = .speech(id: try container.decode(String.self, forKey: .id),
                           active: try container.decode(Bool.self, forKey: .active))
        case "remote_start":
            let id = try container.decode(String.self, forKey: .id)
            let mode = try container.decodeIfPresent(DictationMode.self, forKey: .mode)
            self = .remoteStart(id: id, mode: mode)
        case "error":
            let id = try container.decodeIfPresent(String.self, forKey: .id)
            let code = try container.decode(String.self, forKey: .code)
            let message = try container.decode(String.self, forKey: .message)
            self = .error(id: id, code: code, message: message)
        default:
            throw DecodingError.dataCorruptedError(
                forKey: .type,
                in: container,
                debugDescription: "Unknown message type: \(type)"
            )
        }
    }

    public static func decode(from jsonString: String) throws -> PixelToMacMessage {
        let data = Data(jsonString.utf8)
        return try JSONDecoder().decode(PixelToMacMessage.self, from: data)
    }
}
