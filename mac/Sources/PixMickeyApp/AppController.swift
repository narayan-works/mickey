import AppKit
import Foundation
import PixMickeyCore

struct LogEntry: Identifiable, Sendable {
    let id = UUID()
    let timestamp: Date
    let direction: String
    let message: String
}

@MainActor
@Observable
final class AppController {
    var connectionStatus: ConnectionStatus = .disconnected
    var discoveredPixels: [DiscoveredPixel] = []
    var selectedMode: DictationMode = .hybrid {
        didSet { sendConfigIfConnected() }
    }
    var polishEnabled: Bool = false {
        didSet { sendConfigIfConnected() }
    }
    var triggerType: TriggerType = .toggle {
        didSet { hotkeyManager.triggerType = triggerType }
    }
    var manualHost: String = "127.0.0.1"
    var accessibilityGranted: Bool = false
    /// Code to type on the phone, only while pairing.
    var pairingPin: String? {
        if case .pairing(let code) = connectionStatus { return code }
        return nil
    }
    var hasPairedPhone: Bool { wsClient.pairedPhone != nil }
    /// The phone hears you talking.
    @ObservationIgnored var speaking = false
    /// The phone is transcribing a chunk right now.
    @ObservationIgnored var chunkProcessing = false
    /// Set when that starts, cleared by the icon. Catches chunks too quick to be seen as processing.
    @ObservationIgnored var chunkStarted = false
    /// Cleaned text arrived for the current chunk (false if it turned out to be just noise).
    @ObservationIgnored var chunkDelivered = false
    /// Live words have been typed that no cleaned chunk covers yet.
    @ObservationIgnored var hasUnsettledText = false
    @ObservationIgnored private var lastSyncText = ""
    /// Index of the discovered phone to try next, so a phone that isn't ours gets skipped.
    @ObservationIgnored private var nextDevice = 0
    var lastError: String?
    var logs: [LogEntry] = []
    var lastLatencySummary: String = "—"
    /// True once this dictation actually typed something into a text box (drives the menu bar loader).
    @ObservationIgnored var sessionTyped = false

    let hudState: HudState

    @ObservationIgnored private let wsClient = PixelWebSocketClient()
    @ObservationIgnored private let bonjour = BonjourDiscovery()
    @ObservationIgnored private let hotkeyManager = HotkeyManager()
    @ObservationIgnored let pasteManager = PasteManager()
    @ObservationIgnored private let hudController: HudPanelController
    @ObservationIgnored private var tracker = SessionTracker()

    @ObservationIgnored private var sessionStartTime: Date?
    @ObservationIgnored private var firstPartialTime: Date?
    @ObservationIgnored private var stopTime: Date?
    @ObservationIgnored private var onStateUpdated: (() -> Void)?
    @ObservationIgnored private var userDisconnected: Bool = false
    @ObservationIgnored private var reconnectTask: Task<Void, Never>?
    @ObservationIgnored private var axPollTask: Task<Void, Never>?
    @ObservationIgnored private var focusPollTask: Task<Void, Never>?
    @ObservationIgnored var lastSentTarget: FocusTarget?

    init() {
        let state = HudState()
        self.hudState = state
        self.hudController = HudPanelController(hudState: state)
        self.hotkeyManager.triggerType = self.triggerType
        setupCallbacks()
    }

    /// True from the moment dictation is started (hold or toggle) until the Pixel finishes.
    var dictationActive: Bool { tracker.activeSessionId != nil }
    var shortcutLabel: String { hotkeyManager.shortcut.label }
    func setShortcutRecording(_ on: Bool) { hotkeyManager.isRecording = on }
    func applyShortcut(_ shortcut: HotkeyManager.Shortcut) {
        hotkeyManager.shortcut = shortcut
        onStateUpdated?()
    }

    func start(onStateUpdated: @escaping () -> Void) {
        self.onStateUpdated = onStateUpdated
        accessibilityGranted = hotkeyManager.start()
        loadPairing()
        bonjour.start()
        log("SYS", "PixMickey started. Accessibility=\(accessibilityGranted)")
        if !accessibilityGranted {
            startAccessibilityPolling()
        }
        startFocusPolling()
        connectUSB()
        onStateUpdated()
    }

    private func startAccessibilityPolling() {
        axPollTask?.cancel()
        axPollTask = Task { @MainActor [weak self] in
            while let self, !Task.isCancelled, !self.accessibilityGranted {
                try? await Task.sleep(nanoseconds: 1_500_000_000)
                guard !Task.isCancelled else { break }
                if HotkeyManager.checkAccessibility(prompt: false) {
                    self.accessibilityGranted = self.hotkeyManager.start()
                    self.log("SYS", "Accessibility auto-detected: \(self.accessibilityGranted)")
                    HotkeyManager.dismissAccessibilityPrompt()
                    self.onStateUpdated?()
                }
            }
        }
    }

    private func startFocusPolling() {
        focusPollTask?.cancel()
        focusPollTask = Task { @MainActor [weak self] in
            while let self, !Task.isCancelled {
                try? await Task.sleep(nanoseconds: 1_000_000_000)
                guard !Task.isCancelled else { break }
                guard self.connectionStatus.isConnected else { continue }
                let target = FocusInspector.currentTarget()
                if target != self.lastSentTarget {
                    self.lastSentTarget = target
                    self.log("SYS", "Target -> focused=\(target.focused) label=\(target.label) (AX=\(self.accessibilityGranted))")
                    self.wsClient.send(.target(focused: target.focused, label: target.label, app: target.app))
                }
            }
        }
    }

    private static let pairingFile = FileManager.default.urls(for: .applicationSupportDirectory, in: .userDomainMask)[0]
        .appendingPathComponent("Mickey/paired-phone.json")

    private func loadPairing() {
        if let id = UserDefaults.standard.string(forKey: "macId") {
            wsClient.macId = id
        } else {
            wsClient.macId = UUID().uuidString
            UserDefaults.standard.set(wsClient.macId, forKey: "macId")
        }
        if let data = try? Data(contentsOf: Self.pairingFile) {
            wsClient.pairedPhone = try? JSONDecoder().decode(PairedPhone.self, from: data)
        }
    }

    private func savePairing(_ phone: PairedPhone) {
        do {
            let files = FileManager.default
            try files.createDirectory(at: Self.pairingFile.deletingLastPathComponent(), withIntermediateDirectories: true)
            try JSONEncoder().encode(phone).write(to: Self.pairingFile, options: .atomic)
            try files.setAttributes([.posixPermissions: 0o600], ofItemAtPath: Self.pairingFile.path)
        } catch {
            log("ERR", "Could not save pairing: \(error.localizedDescription)")
        }
    }

    /// A phone accepted our code. Ask before trusting it: it could be someone else's on this network.
    private func confirmNewPhone(_ phone: PairedPhone) {
        let alert = NSAlert()
        alert.messageText = "Pair with this phone?"
        alert.informativeText = "Choose Pair only if you just typed the code into your own phone."
        alert.addButton(withTitle: "Pair")
        alert.addButton(withTitle: "Cancel")
        NSApp.activate(ignoringOtherApps: true)
        if alert.runModal() == .alertFirstButtonReturn {
            savePairing(phone)
            wsClient.confirmPairing(phone)
        } else {
            disconnect()
        }
    }

    func forgetPhone() {
        try? FileManager.default.removeItem(at: Self.pairingFile)
        wsClient.pairedPhone = nil
        wsClient.disconnect()
        onStateUpdated?()
    }

    func refreshAccessibility(prompt: Bool) {
        if prompt {
            _ = HotkeyManager.checkAccessibility(prompt: true)
        }
        accessibilityGranted = hotkeyManager.start()
        log("SYS", "Accessibility check: \(accessibilityGranted)")
        onStateUpdated?()
    }

    func connectUSB() {
        userDisconnected = false
        reconnectTask?.cancel()
        manualHost = "127.0.0.1"
        log("SYS", "Connecting via USB (ws://127.0.0.1:8765)")
        wsClient.connect(host: "127.0.0.1", port: 8765)
    }

    func connectManual() {
        userDisconnected = false
        reconnectTask?.cancel()
        let host = manualHost.trimmingCharacters(in: .whitespacesAndNewlines)
        guard !host.isEmpty else { return }
        log("SYS", "Connecting to \(host):8765")
        wsClient.connect(host: host, port: 8765)
    }

    func connect(to pixel: DiscoveredPixel) {
        userDisconnected = false
        reconnectTask?.cancel()
        log("SYS", "Connecting to Bonjour service \(pixel.name) (\(pixel.host):\(pixel.port))")
        // Bonjour name is "Mickey-<Build.MODEL with dashes>", e.g. "Mickey-Pixel-9-Pro-XL" -> "Pixel 9 Pro XL".
        var model = pixel.name
        if model.hasPrefix("Mickey-") { model.removeFirst("Mickey-".count) }
        model = model.replacingOccurrences(of: "-", with: " ")
        wsClient.connect(host: pixel.host, port: UInt16(pixel.port), displayName: model.isEmpty ? nil : model)
    }

    func disconnect() {
        userDisconnected = true
        reconnectTask?.cancel()
        tracker.cancelSession()
        pasteManager.clearDots()
        hudController.hide()
        wsClient.disconnect()
    }

    func toggleDictation() {
        if tracker.activeSessionId != nil {
            endDictation()
        } else {
            beginDictation()
        }
    }

    func beginDictation() {
        guard connectionStatus.isConnected else {
            log("ERR", "Cannot start dictation: not connected to Pixel")
            return
        }
        if let sessionId = tracker.activeSessionId {
            // If a Pixel-triggered session is active, pressing Option+M stops it.
            endDictation()
            _ = sessionId
            return
        }

        let sessionId = String(UUID().uuidString.prefix(8)).lowercased()
        tracker.beginSession(id: sessionId)
        sessionStartTime = Date()
        firstPartialTime = nil
        stopTime = nil
        sessionTyped = false
        resetChunkState()

        hudState.mode = selectedMode
        hudState.pixelState = .listening
        hudState.text = ""
        hudState.isVisible = true
        hudController.show()

        let msg = MacToPixelMessage.start(
            id: sessionId,
            mode: selectedMode,
            polish: polishEnabled,
            trigger: triggerType
        )
        send(msg)
    }

    private func resetChunkState() {
        speaking = false
        chunkProcessing = false
        chunkStarted = false
        chunkDelivered = false
        hasUnsettledText = false
        lastSyncText = ""
    }

    func endDictation() {
        guard let sessionId = tracker.activeSessionId else { return }
        stopTime = Date()
        hudState.pixelState = .finalizing
        send(.stop(id: sessionId))
    }

    private var shouldAutoConnect: Bool {
        guard !userDisconnected else { return false }
        switch connectionStatus {
        case .disconnected, .failed: return true
        case .connecting, .connected, .pairing: return false
        }
    }

    private func scheduleReconnectIfNeeded() {
        guard shouldAutoConnect else { return }
        reconnectTask?.cancel()
        reconnectTask = Task { @MainActor [weak self] in
            try? await Task.sleep(nanoseconds: 2_000_000_000)
            guard let self, !Task.isCancelled, self.shouldAutoConnect else {
                return
            }
            if !self.discoveredPixels.isEmpty {
                let target = self.discoveredPixels[self.nextDevice % self.discoveredPixels.count]
                self.nextDevice += 1
                self.connect(to: target)
            } else {
                self.wsClient.connect(host: "127.0.0.1", port: 8765)
            }
        }
    }

    private func sendConfigIfConnected() {
        guard connectionStatus.isConnected, tracker.activeSessionId == nil else { return }
        send(.config(mode: selectedMode, polish: polishEnabled))
    }

    private func send(_ message: MacToPixelMessage) {
        if let json = try? message.toJSONString() {
            log("-> Pixel", json)
        }
        wsClient.send(message)
    }

    private func setupCallbacks() {
        hotkeyManager.onStart = { [weak self] in
            guard let self else { return }
            if self.triggerType == .toggle {
                self.toggleDictation()
            } else {
                self.beginDictation()
            }
        }
        hotkeyManager.onStop = { [weak self] in
            guard let self else { return }
            if self.triggerType == .toggle {
                self.toggleDictation()
            } else {
                self.endDictation()
            }
        }
        hotkeyManager.onSubmit = { [weak self] in
            guard let self, self.connectionStatus.isConnected else { return }
            self.wsClient.send(.clear)
        }
        hotkeyManager.onPermissionChanged = { [weak self] granted in
            self?.accessibilityGranted = granted
            self?.onStateUpdated?()
        }

        bonjour.onDevicesChanged = { [weak self] devices in
            DispatchQueue.main.async {
                guard let self else { return }
                self.discoveredPixels = devices
                self.log("MDNS", "Discovered \(devices.count) device(s): \(devices.map(\.name).joined(separator: ", "))")
                if self.shouldAutoConnect, let first = devices.first {
                    self.connect(to: first)
                }
                self.onStateUpdated?()
            }
        }

        wsClient.onStatusChanged = { [weak self] status in
            DispatchQueue.main.async {
                guard let self else { return }
                self.connectionStatus = status
                if case .connected = status {
                    self.lastSentTarget = nil
                    let target = FocusInspector.currentTarget()
                    self.lastSentTarget = target
                    self.wsClient.send(.target(focused: target.focused, label: target.label, app: target.app))
                } else if case .failed(let reason) = status {
                    self.lastError = reason
                    self.tracker.cancelSession()
                    self.pasteManager.clearDots()
                    self.hudController.hide()
                    self.hudState.pixelState = .idle
                    self.scheduleReconnectIfNeeded()
                } else if case .disconnected = status {
                    self.tracker.cancelSession()
                    self.pasteManager.clearDots()
                    self.hudController.hide()
                    self.hudState.pixelState = .idle
                    self.scheduleReconnectIfNeeded()
                }
                // The pairing code stays out of the logs.
                self.log("WS", self.pairingPin == nil ? status.label : "Pairing")
                self.onStateUpdated?()
            }
        }

        wsClient.onPairingRequest = { [weak self] phone in
            DispatchQueue.main.async {
                self?.confirmNewPhone(phone)
            }
        }

        wsClient.onTextReceived = { [weak self] raw in
            DispatchQueue.main.async {
                self?.handleIncomingText(raw)
            }
        }
    }

    private func handleIncomingText(_ raw: String) {
        log("<- Pixel", raw)
        do {
            let msg = try PixelToMacMessage.decode(from: raw)
            if case .remoteStart = msg { resetChunkState() }
            let events = tracker.handle(msg)
            for event in events {
                switch event {
                case let .hudUpdate(text, state):
                    if !text.isEmpty && firstPartialTime == nil, let start = sessionStartTime {
                        firstPartialTime = Date()
                        let ms = Int(firstPartialTime!.timeIntervalSince(start) * 1000)
                        lastLatencySummary = "First partial: \(ms) ms"
                    }
                    hudState.text = text
                    hudState.pixelState = state
                    hudState.mode = selectedMode
                    hudController.show()

                case .hudHide:
                    hudController.hide()
                    pasteManager.clearDots()
                    hudState.pixelState = .idle          // dictation is over: stop the menu bar loader

                case let .commitText(text, source):
                    if let stop = stopTime {
                        let ms = Int(Date().timeIntervalSince(stop) * 1000)
                        lastLatencySummary = "Commit (\(source)): \(ms) ms after stop"
                    }
                    log("PASTE", "[\(source)] \(text)")
                    if !text.trimmingCharacters(in: .whitespacesAndNewlines).isEmpty { sessionTyped = true }
                    pasteManager.enqueue(text)

                case let .replaceText(backspaces, wordBackspaces, text, raw):
                    log("LIVE", "bs=\(backspaces) wbs=\(wordBackspaces) raw=\(raw) +\(text)")
                    if !text.trimmingCharacters(in: .whitespacesAndNewlines).isEmpty { sessionTyped = true }
                    pasteManager.enqueueReplace(backspaces: backspaces, wordBackspaces: wordBackspaces, text: text, raw: raw)

                case let .speaking(active):
                    speaking = active

                case let .processing(active):
                    if active {
                        // Blank audio has no live words waiting, so it shows nothing.
                        chunkStarted = hasUnsettledText || selectedMode == .parakeet
                        chunkDelivered = false
                    }
                    chunkProcessing = active

                case let .syncText(text, isFinal):
                    if isFinal {
                        chunkDelivered = true
                        hasUnsettledText = false
                    } else if text != lastSyncText {
                        hasUnsettledText = true
                    }
                    lastSyncText = text
                    log("LIVE", "sync -> \(text)")
                    if !text.trimmingCharacters(in: .whitespacesAndNewlines).isEmpty { sessionTyped = true }
                    pasteManager.enqueueSync(text)

                case let .showError(code, message):
                    lastError = "\(code): \(message)"
                    log("ERR", "\(code): \(message)")
                }
            }
            onStateUpdated?()
        } catch {
            log("ERR", "Decode failed: \(error.localizedDescription)")
        }
    }

    private func log(_ direction: String, _ message: String) {
        if direction == "LIVE" || direction == "PASTE" || direction == "ERR" {
            if let data = "\(Date()) [\(direction)] \(message)\n".data(using: .utf8) {
                let url = URL(fileURLWithPath: "/tmp/pixmickey-live.log")
                if let h = try? FileHandle(forWritingTo: url) {
                    h.seekToEndOfFile(); h.write(data); try? h.close()
                } else {
                    try? data.write(to: url)
                }
            }
        }
        logs.append(LogEntry(timestamp: Date(), direction: direction, message: message))
        if logs.count > 250 {
            logs.removeFirst(logs.count - 250)
        }
    }
}
