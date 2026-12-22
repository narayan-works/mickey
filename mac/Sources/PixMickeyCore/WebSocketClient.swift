import Foundation

public enum ConnectionStatus: Equatable, Sendable {
    case disconnected
    case connecting(String)
    case connected(String)
    /// Waiting for the user to type this code on the phone.
    case pairing(String)
    case failed(String)

    public var label: String {
        switch self {
        case .disconnected: return "Disconnected"
        case .connecting(let target): return "Connecting to \(target)..."
        case .connected(let target): return "Connected to \(target)"
        case .pairing(let code): return "Type \(code) on your phone"
        case .failed(let reason): return "Error: \(reason)"
        }
    }

    public var isConnected: Bool {
        if case .connected = self { return true }
        return false
    }
}

public struct DiscoveredPixel: Identifiable, Hashable, Sendable {
    public let id: String
    public let name: String
    public let host: String
    public let port: Int

    public init(name: String, host: String, port: Int) {
        self.id = "\(name)@\(host):\(port)"
        self.name = name
        self.host = host
        self.port = port
    }
}

public final class BonjourDiscovery: NSObject, NetServiceBrowserDelegate, NetServiceDelegate, @unchecked Sendable {
    private var browser: NetServiceBrowser?
    private var resolvingServices: [NetService] = []
    private var resolvedDevices: [DiscoveredPixel] = []
    public var onDevicesChanged: (@Sendable ([DiscoveredPixel]) -> Void)?

    public func start() {
        stop()
        DispatchQueue.main.async { [weak self] in
            guard let self else { return }
            let browser = NetServiceBrowser()
            browser.delegate = self
            browser.searchForServices(ofType: "_pixmickey._tcp.", inDomain: "local.")
            self.browser = browser
        }
    }

    public func stop() {
        browser?.stop()
        browser = nil
        resolvingServices.forEach { $0.stop() }
        resolvingServices.removeAll()
        resolvedDevices.removeAll()
    }

    public func netServiceBrowser(_ browser: NetServiceBrowser, didFind service: NetService, moreComing: Bool) {
        resolvingServices.append(service)
        service.delegate = self
        service.resolve(withTimeout: 5.0)
    }

    public func netServiceBrowser(_ browser: NetServiceBrowser, didRemove service: NetService, moreComing: Bool) {
        resolvedDevices.removeAll { $0.name == service.name }
        resolvingServices.removeAll { $0 == service }
        onDevicesChanged?(resolvedDevices)
    }

    public func netServiceDidResolveAddress(_ sender: NetService) {
        guard let host = sender.hostName?.trimmingCharacters(in: CharacterSet(charactersIn: ".")),
              !host.isEmpty,
              sender.port > 0 else {
            return
        }
        let device = DiscoveredPixel(name: sender.name, host: host, port: sender.port)
        resolvedDevices.removeAll { $0.name == device.name }
        resolvedDevices.append(device)
        onDevicesChanged?(resolvedDevices)
    }
}

public final class PixelWebSocketClient: NSObject, URLSessionWebSocketDelegate, @unchecked Sendable {
    private var session: URLSession?
    private var task: URLSessionWebSocketTask?
    private var targetLabel: String = ""
    private let lock = NSLock()
    private var handshake: MacHandshake?
    /// Set once the phone is authenticated and, for a new phone, the user has confirmed it.
    private var channel: SecureChannel?
    private var pendingChannel: SecureChannel?

    public var macId = ""
    public var pairedPhone: PairedPhone?
    public var onPairingRequest: (@Sendable (PairedPhone) -> Void)?

    public var onStatusChanged: (@Sendable (ConnectionStatus) -> Void)?
    public var onTextReceived: (@Sendable (String) -> Void)?

    public func connect(host: String, port: UInt16 = 8765, displayName: String? = nil) {
        disconnect()
        let address = "\(host):\(port)"
        let label = displayName ?? address
        guard let url = URL(string: "ws://\(host):\(port)") else {
            onStatusChanged?(.failed("Invalid URL for \(address)"))
            return
        }
        targetLabel = label
        onStatusChanged?(.connecting(label))

        let config = URLSessionConfiguration.default
        config.waitsForConnectivity = false
        let session = URLSession(configuration: config, delegate: self, delegateQueue: nil)
        let task = session.webSocketTask(with: url)
        self.session = session
        self.task = task
        task.resume()
    }

    public func disconnect() {
        task?.cancel(with: .normalClosure, reason: nil)
        task = nil
        lock.withLock { handshake = nil; channel = nil; pendingChannel = nil }
        session?.invalidateAndCancel()
        session = nil
        onStatusChanged?(.disconnected)
    }

    public func send(_ message: MacToPixelMessage) {
        guard let json = try? message.toJSONString() else { return }
        sendRaw(json)
    }

    /// The user confirmed the newly paired phone.
    public func confirmPairing(_ phone: PairedPhone) {
        let ready = lock.withLock { () -> Bool in
            guard let pending = pendingChannel else { return false }
            pairedPhone = phone
            channel = pending
            pendingChannel = nil
            return true
        }
        if ready { onStatusChanged?(.connected(targetLabel)) }
    }

    /// Encrypts and sends. Dropped unless the phone is authenticated.
    public func sendRaw(_ text: String) {
        // Sealing and queueing stay under one lock so frames leave in counter order.
        lock.withLock {
            guard channel != nil, let frame = try? channel!.seal(text) else { return }
            transmit(frame)
        }
    }

    private func transmit(_ text: String) {
        task?.send(.string(text)) { [weak self] error in
            if let error {
                self?.onStatusChanged?(.failed(error.localizedDescription))
            }
        }
    }

    private func handleFrame(_ frame: String) {
        var plain: String?
        var step: MacHandshake.Step?
        do {
            try lock.withLock {
                if channel != nil {
                    plain = try channel!.open(frame)
                } else if handshake != nil {
                    step = try handshake!.receive(frame)
                }
            }
        } catch {
            let reason = error as? PairingError == .wrongPhone ? "Not your paired phone" : "Secure connection failed"
            disconnect()
            onStatusChanged?(.failed(reason))
            return
        }
        if let plain { onTextReceived?(plain) }
        switch step {
        case .send(let frames):
            frames.forEach(transmit)
        case .showCode(let code, let frames):
            frames.forEach(transmit)
            onStatusChanged?(.pairing(code))
        case .authenticated(let phone, let isNew):
            lock.withLock {
                pendingChannel = handshake?.channel
                handshake = nil
            }
            if isNew {
                onPairingRequest?(phone)
            } else {
                confirmPairing(phone)
            }
        case nil:
            break
        }
    }

    private func receiveNext(on task: URLSessionWebSocketTask) {
        task.receive { [weak self] result in
            guard let self else { return }
            switch result {
            case .success(let message):
                switch message {
                case .string(let text):
                    if self.task === task { self.handleFrame(text) }
                case .data:
                    break
                @unknown default:
                    break
                }
                if self.task === task {
                    self.receiveNext(on: task)
                }
            case .failure(let error):
                if self.task === task {
                    self.onStatusChanged?(.failed(error.localizedDescription))
                }
            }
        }
    }

    // MARK: - URLSessionWebSocketDelegate

    public func urlSession(
        _ session: URLSession,
        webSocketTask: URLSessionWebSocketTask,
        didOpenWithProtocol protocol: String?
    ) {
        guard self.task === webSocketTask else { return }
        let handshake = MacHandshake(macId: macId, stored: pairedPhone)
        lock.withLock { self.handshake = handshake }
        if let hello = try? handshake.hello() { transmit(hello) }
        receiveNext(on: webSocketTask)
    }

    public func urlSession(
        _ session: URLSession,
        webSocketTask: URLSessionWebSocketTask,
        didCloseWith closeCode: URLSessionWebSocketTask.CloseCode,
        reason: Data?
    ) {
        guard self.task === webSocketTask else { return }
        onStatusChanged?(.disconnected)
    }

    public func urlSession(_ session: URLSession, task: URLSessionTask, didCompleteWithError error: Error?) {
        guard self.task === task, let error else { return }
        onStatusChanged?(.failed(error.localizedDescription))
    }
}
