import XCTest
@testable import PhoneDiveLogic

final class LocalContextRagTests: XCTestCase {
    func testRetrievesOnlyRelevantLocalDocuments() {
        let docs = [
            LocalContextDocument(id: "bike", source: "note", text: "Honda Unicorn bike documents and taxi plan"),
            LocalContextDocument(id: "exam", source: "note", text: "Mechanical engineering thermodynamics revision"),
            LocalContextDocument(id: "camera", source: "note", text: "CameraX preview black screen reconnect camera")
        ]
        let result = LocalContextRag.retrieve(query: "camera black preview is not working", documents: docs)
        XCTAssertTrue(result.contains("CameraX"))
        XCTAssertFalse(result.contains("thermodynamics"))
    }

    func testTextOnlyPersonalityAdapterCanBeDisabled() {
        XCTAssertTrue(DynamicPersonalityAdapter.guidance(for: "Still not working, black screen", enabled: true).contains("calm"))
        XCTAssertTrue(DynamicPersonalityAdapter.guidance(for: "I don't understand this", enabled: true).contains("small ordered steps"))
        XCTAssertTrue(DynamicPersonalityAdapter.guidance(for: "urgent, fix right now", enabled: true).contains("immediate next action"))
        XCTAssertTrue(DynamicPersonalityAdapter.guidance(for: "still not working", enabled: false).isEmpty)
    }

    func testPortableSyncBundleRoundTripsAndRejectsWrongPassphrase() throws {
        let original = PortableSyncPayload(
            personalMemory: "Use simple Tamil and English.",
            appNotes: ["calculator": "Use the equals key after typing."],
            languageMode: "ta-IN",
            affectiveAdaptation: true
        )
        let encrypted = try PortableSyncBundle.encrypt(original, passphrase: "sadhik-secure-sync-2026")
        let restored = try PortableSyncBundle.decrypt(encrypted, passphrase: "sadhik-secure-sync-2026")
        XCTAssertEqual(restored.personalMemory, original.personalMemory)
        XCTAssertEqual(restored.appNotes, original.appNotes)
        XCTAssertEqual(restored.languageMode, original.languageMode)
        XCTAssertEqual(restored.affectiveAdaptation, original.affectiveAdaptation)
        XCTAssertThrowsError(try PortableSyncBundle.decrypt(encrypted, passphrase: "wrong-password"))
    }
}
