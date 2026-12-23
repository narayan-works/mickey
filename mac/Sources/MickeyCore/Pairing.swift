import CryptoKit
import Foundation

/// Pairing and encryption. See "Pairing" in protocol/PROTOCOL.md; the phone side is PhoneHandshake.kt.
public struct PairedPhone: Codable, Equatable, Sendable {
    public let phoneId: String
    public let secret: Data
    public init(phoneId: String, secret: Data) {
        self.phoneId = phoneId
        self.secret = secret
    }
}

public enum PairingError: Error, Equatable { case badMessage, wrongPhone, badFrame }

func hkdf(_ ikm: Data, salt: Data, info: String) -> Data {
    HKDF<SHA256>.deriveKey(inputKeyMaterial: SymmetricKey(data: ikm), salt: salt, info: Data(info.utf8), outputByteCount: 32)
        .withUnsafeBytes { Data($0) }
}

/// AES-GCM with one key per direction and a counter nonce, so replayed or reordered frames fail.
public struct SecureChannel: Sendable {
    private let sendKey: SymmetricKey
    private let receiveKey: SymmetricKey
    private var sent: UInt64 = 0
    private var received: UInt64 = 0

    init(secret: Data, macNonce: Data, phoneNonce: Data) {
        sendKey = SymmetricKey(data: hkdf(secret, salt: macNonce + phoneNonce, info: "mickey m2p"))
        receiveKey = SymmetricKey(data: hkdf(secret, salt: macNonce + phoneNonce, info: "mickey p2m"))
    }

    private static func nonce(_ counter: UInt64) throws -> AES.GCM.Nonce {
        var bytes = Data(count: 4)
        withUnsafeBytes(of: counter.bigEndian) { bytes.append(contentsOf: $0) }
        return try AES.GCM.Nonce(data: bytes)
    }

    public mutating func seal(_ text: String) throws -> String {
        let box = try AES.GCM.seal(Data(text.utf8), using: sendKey, nonce: Self.nonce(sent))
        sent += 1
        return (box.ciphertext + box.tag).base64EncodedString()
    }

    public mutating func open(_ frame: String) throws -> String {
        guard let data = Data(base64Encoded: frame), data.count >= 16 else { throw PairingError.badFrame }
        let box = try AES.GCM.SealedBox(nonce: Self.nonce(received), ciphertext: data.dropLast(16), tag: data.suffix(16))
        let plain = try AES.GCM.open(box, using: receiveKey)
        received += 1
        return String(decoding: plain, as: UTF8.self)
    }
}

/// The Mac's side of one connection, from hello until the phone proves it holds the secret.
public struct MacHandshake: Sendable {
    public enum Step: Equatable, Sendable {
        /// Send these frames and keep waiting.
        case send([String])
        /// New phone: show `code`, send `send`, and wait for the user to type the code on the phone.
        case showCode(String, send: [String])
        /// The phone is authenticated. `isNew` means the user still has to confirm it.
        case authenticated(PairedPhone, isNew: Bool)
    }

    static let authFrame = #"{"type":"auth"}"#

    private let macId: String
    private let stored: PairedPhone?
    private let nonce: Data
    private let key: P256.KeyAgreement.PrivateKey
    private var phoneId = ""
    private var secret: Data?
    private var isNew = false
    public private(set) var channel: SecureChannel?

    public init(macId: String, stored: PairedPhone?) {
        self.init(macId: macId, stored: stored,
                  nonce: SymmetricKey(size: .bits256).withUnsafeBytes { Data($0) },
                  key: P256.KeyAgreement.PrivateKey())
    }

    init(macId: String, stored: PairedPhone?, nonce: Data, key: P256.KeyAgreement.PrivateKey) {
        self.macId = macId
        self.stored = stored
        self.nonce = nonce
        self.key = key
    }

    static func commitment(publicKey: Data, macNonce: Data) -> Data {
        Data(SHA256.hash(data: publicKey + macNonce))
    }

    static func code(macPublic: Data, phonePublic: Data, macNonce: Data, phoneNonce: Data) -> String {
        let digest = Data(SHA256.hash(data: macPublic + phonePublic + macNonce + phoneNonce))
        let number = digest.prefix(4).reduce(UInt32(0)) { $0 << 8 | UInt32($1) }
        return String(format: "%04d", number % 10000)
    }

    private static func json(_ object: [String: Any]) throws -> String {
        String(decoding: try JSONSerialization.data(withJSONObject: object, options: [.sortedKeys]), as: UTF8.self)
    }

    public func hello() throws -> String {
        try Self.json([
            "type": "hello", "v": 2, "mac_id": macId, "want_pair": stored == nil,
            "nonce": nonce.base64EncodedString(),
            "commit": Self.commitment(publicKey: key.publicKey.x963Representation, macNonce: nonce).base64EncodedString()
        ])
    }

    public mutating func receive(_ frame: String) throws -> Step {
        if channel != nil {
            guard try channel!.open(frame) == Self.authFrame, let secret else { throw PairingError.badMessage }
            return .authenticated(PairedPhone(phoneId: phoneId, secret: secret), isNew: isNew)
        }

        guard let object = try JSONSerialization.jsonObject(with: Data(frame.utf8)) as? [String: Any],
              object["type"] as? String == "hello_ack",
              let id = object["phone_id"] as? String,
              let phoneNonce = (object["nonce"] as? String).flatMap({ Data(base64Encoded: $0) }),
              let known = object["known"] as? Bool
        else { throw PairingError.badMessage }
        // Already paired with another phone: leave this one alone.
        if let stored, stored.phoneId != id { throw PairingError.wrongPhone }
        phoneId = id

        if known, let stored {
            secret = stored.secret
            channel = SecureChannel(secret: stored.secret, macNonce: nonce, phoneNonce: phoneNonce)
            return .send([try channel!.seal(Self.authFrame)])
        }

        // Not known to the phone (first time, or it forgot us): pair again.
        guard let phonePublic = (object["pub"] as? String).flatMap({ Data(base64Encoded: $0) }) else {
            throw PairingError.badMessage
        }
        let shared = try key.sharedSecretFromKeyAgreement(with: P256.KeyAgreement.PublicKey(x963Representation: phonePublic))
        let longTerm = hkdf(shared.withUnsafeBytes { Data($0) }, salt: Data("mickey-pair".utf8), info: "secret")
        secret = longTerm
        isNew = true
        channel = SecureChannel(secret: longTerm, macNonce: nonce, phoneNonce: phoneNonce)
        let publicKey = key.publicKey.x963Representation
        let reveal = try Self.json(["type": "pair_reveal", "pub": publicKey.base64EncodedString()])
        return .showCode(Self.code(macPublic: publicKey, phonePublic: phonePublic, macNonce: nonce, phoneNonce: phoneNonce),
                         send: [reveal])
    }
}
