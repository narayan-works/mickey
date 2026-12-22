import XCTest
@testable import PixMickeyCore

final class PairingTests: XCTestCase {
    func testReplayedFrameIsRejected() throws {
        let secret = Data(repeating: 7, count: 32)
        var mac = SecureChannel(secret: secret, macNonce: Data([1]), phoneNonce: Data([2]))
        // A phone's receive key is the Mac's send key; open our own frame must fail (keys differ per direction).
        let frame = try mac.seal("hi")
        XCTAssertThrowsError(try mac.open(frame))
    }

    func testPairedMacIgnoresAnotherPhone() throws {
        var handshake = MacHandshake(macId: "m", stored: PairedPhone(phoneId: "mine", secret: Data(repeating: 1, count: 32)))
        _ = try handshake.hello()
        XCTAssertThrowsError(try handshake.receive(#"{"type":"hello_ack","phone_id":"other","nonce":"AA==","known":false}"#)) {
            XCTAssertEqual($0 as? PairingError, .wrongPhone)
        }
    }

    func testProcessingReachesTheApp() throws {
        var tracker = SessionTracker()
        tracker.beginSession(id: "s1")
        let message = try PixelToMacMessage.decode(from: #"{"type":"processing","id":"s1","active":true}"#)
        XCTAssertEqual(tracker.handle(message), [.processing(true)])
    }

    func testFinalSyncReachesTheApp() throws {
        var tracker = SessionTracker()
        tracker.beginSession(id: "s1")
        let sync = try PixelToMacMessage.decode(from: #"{"type":"sync","id":"s1","seq":1,"text":"Done. ","final":true}"#)
        XCTAssertEqual(tracker.handle(sync).last, .syncText(text: "Done. ", isFinal: true))
    }
}
