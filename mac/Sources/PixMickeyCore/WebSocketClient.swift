import Foundation

public enum ConnectionStatus: Equatable, Sendable {
    case disconnected
    case connecting(String)
    case connected(String)
    case failed(String)

    public var label: String {
        switch self {
        case .disconnected: return "Disconnected"
        case .connecting(let target): return "Connecting to \(target)..."
        case .connected(let target): return "Connected to \(target)"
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
        session?.invalidateAndCancel()
        session = nil
        onStatusChanged?(.disconnected)
    }

    public func send(_ message: MacToPixelMessage) {
        guard let json = try? message.toJSONString() else { return }
        sendRaw(json)
    }

    public func sendRaw(_ text: String) {
        task?.send(.string(text)) { [weak self] error in
            if let error {
                self?.onStatusChanged?(.failed(error.localizedDescription))
            }
        }
    }

    private func receiveNext(on task: URLSessionWebSocketTask) {
        task.receive { [weak self] result in
            guard let self else { return }
            switch result {
            case .success(let message):
                switch message {
                case .string(let text):
                    self.onTextReceived?(text)
                case .data(let data):
                    let text = String(decoding: data, as: UTF8.self)
                    self.onTextReceived?(text)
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
        onStatusChanged?(.connected(targetLabel))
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
