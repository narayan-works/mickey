import XCTest
@testable import PixMickeyCore

final class ProtocolTests: XCTestCase {
    func testEncodeStartStopConfig() throws {
        let start = try MacToPixelMessage.start(id: "abc1", mode: .hybrid, polish: false, trigger: .ptt).toJSONString()
        XCTAssertTrue(start.contains("\"type\":\"start\""))
        XCTAssertTrue(start.contains("\"id\":\"abc1\""))
        XCTAssertTrue(start.contains("\"mode\":\"hybrid\""))
        XCTAssertTrue(start.contains("\"trigger\":\"ptt\""))

        let stop = try MacToPixelMessage.stop(id: "abc1").toJSONString()
        XCTAssertTrue(stop.contains("\"type\":\"stop\""))
        XCTAssertTrue(stop.contains("\"id\":\"abc1\""))

        let config = try MacToPixelMessage.config(mode: .parakeet, polish: true).toJSONString()
        XCTAssertTrue(config.contains("\"type\":\"config\""))
        XCTAssertTrue(config.contains("\"polish\":true"))
    }

    func testDecodePixelMessages() throws {
        let partial = try PixelToMacMessage.decode(from: #"{"type":"partial","id":"s1","seq":2,"text":"hello world"}"#)
        XCTAssertEqual(partial, .partial(id: "s1", seq: 2, text: "hello world"))

        let commit = try PixelToMacMessage.decode(from: #"{"type":"commit","id":"s1","seq":3,"text":"Hello world.","source":"parakeet"}"#)
        XCTAssertEqual(commit, .commit(id: "s1", seq: 3, text: "Hello world.", source: "parakeet"))

        let status = try PixelToMacMessage.decode(from: #"{"type":"status","state":"listening","mode":"hybrid"}"#)
        XCTAssertEqual(status, .status(state: .listening, mode: .hybrid))

        let remoteStart = try PixelToMacMessage.decode(from: #"{"type":"remote_start","id":"r1","mode":"hybrid"}"#)
        XCTAssertEqual(remoteStart, .remoteStart(id: "r1", mode: .hybrid))

        let error = try PixelToMacMessage.decode(from: #"{"type":"error","id":"s1","code":"model_missing","message":"fallback"}"#)
        XCTAssertEqual(error, .error(id: "s1", code: "model_missing", message: "fallback"))
    }

    func testSessionTrackerFiltersStaleAndWrongId() {
        var tracker = SessionTracker()
        tracker.beginSession(id: "s1")

        // Wrong session ID is ignored
        XCTAssertEqual(tracker.handle(.partial(id: "other", seq: 1, text: "nope")), [])

        // Valid partial
        XCTAssertEqual(
            tracker.handle(.partial(id: "s1", seq: 2, text: "hello world")),
            [.hudUpdate(text: "hello world", state: .listening)]
        )

        // Out-of-order / repeated seq is ignored
        XCTAssertEqual(tracker.handle(.partial(id: "s1", seq: 2, text: "dup")), [])
        XCTAssertEqual(tracker.handle(.partial(id: "s1", seq: 1, text: "stale")), [])

        // Live replace_last
        XCTAssertEqual(
            tracker.handle(.replaceLast(id: "s1", seq: 3, backspaces: 2, wordBackspaces: 0, text: "world")),
            [.hudUpdate(text: "world", state: .listening), .replaceText(backspaces: 2, wordBackspaces: 0, text: "world")]
        )

        // Progressive chunk commit keeps session alive
        XCTAssertEqual(
            tracker.handle(.commit(id: "s1", seq: 4, text: "First part. ", source: "parakeet", isFinal: false)),
            [.hudUpdate(text: "", state: .listening), .commitText(text: "First part. ", source: "parakeet")]
        )
        XCTAssertEqual(tracker.activeSessionId, "s1")

        // Final commit clears session and emits paste event
        XCTAssertEqual(
            tracker.handle(.commit(id: "s1", seq: 5, text: "Hello world.", source: "parakeet", isFinal: true)),
            [.hudHide, .commitText(text: "Hello world.", source: "parakeet")]
        )
        XCTAssertNil(tracker.activeSessionId)
    }
}
