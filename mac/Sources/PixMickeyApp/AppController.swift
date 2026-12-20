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
    var pairingPin: String = String(format: "%04d", Int.random(in: 0...9999))
    var lastError: String?
    var logs: [LogEntry] = []
    var lastLatencySummary: String = "—"

    let hudState: HudState

    @ObservationIgnored private let wsClient = PixelWebSocketClient()
    @ObservationIgnored private let bonjour = BonjourDiscovery()
    @ObservationIgnored private let hotkeyManager = HotkeyManager()
    @ObservationIgnored private let pasteManager = PasteManager()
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
    @ObservationIgnored private var lastSentTarget: FocusTarget?

    init() {
        let state = HudState()
        self.hudState = state
        self.hudController = HudPanelController(hudState: state)
        self.hotkeyManager.triggerType = self.triggerType
        setupCallbacks()
    }

    func start(onStateUpdated: @escaping () -> Void) {
        self.onStateUpdated = onStateUpdated
        accessibilityGranted = hotkeyManager.start()
        bonjour.start()
        log("SYS", "PixMickey started. Accessibility=\(accessibilityGranted) PIN=\(pairingPin)")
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

    func regeneratePairingPin() {
        pairingPin = String(format: "%04d", Int.random(in: 0...9999))
        log("SYS", "New pairing PIN: \(pairingPin)")
        if connectionStatus.isConnected {
            wsClient.send(.pairInfo(pin: pairingPin))
        }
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
        wsClient.connect(host: pixel.host, port: UInt16(pixel.port))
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
            // If a Pixel-triggered session is active, pressing Option+Space stops it.
            endDictation()
            _ = sessionId
            return
        }

        let sessionId = String(UUID().uuidString.prefix(8)).lowercased()
        tracker.beginSession(id: sessionId)
        sessionStartTime = Date()
        firstPartialTime = nil
        stopTime = nil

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
        case .connecting, .connected: return false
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
            if let target = self.discoveredPixels.first {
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
                    self.wsClient.send(.pairInfo(pin: self.pairingPin))
                    let target = FocusInspector.currentTarget()
                    self.lastSentTarget = target
                    self.wsClient.send(.target(focused: target.focused, label: target.label, app: target.app))
                } else if case .failed(let reason) = status {
                    self.lastError = reason
                    self.tracker.cancelSession()
                    self.pasteManager.clearDots()
                    self.hudController.hide()
                    self.scheduleReconnectIfNeeded()
                } else if case .disconnected = status {
                    self.tracker.cancelSession()
                    self.pasteManager.clearDots()
                    self.hudController.hide()
                    self.scheduleReconnectIfNeeded()
                }
                self.log("WS", status.label)
                self.onStateUpdated?()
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

                case let .commitText(text, source):
                    if let stop = stopTime {
                        let ms = Int(Date().timeIntervalSince(stop) * 1000)
                        lastLatencySummary = "Commit (\(source)): \(ms) ms after stop"
                    }
                    log("PASTE", "[\(source)] \(text)")
                    pasteManager.enqueue(text)

                case let .replaceText(backspaces, wordBackspaces, text, raw):
                    log("LIVE", "bs=\(backspaces) wbs=\(wordBackspaces) raw=\(raw) +\(text)")
                    pasteManager.enqueueReplace(backspaces: backspaces, wordBackspaces: wordBackspaces, text: text, raw: raw)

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
        logs.append(LogEntry(timestamp: Date(), direction: direction, message: message))
        if logs.count > 250 {
            logs.removeFirst(logs.count - 250)
        }
    }
}
