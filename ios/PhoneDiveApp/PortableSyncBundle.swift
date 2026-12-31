import Foundation
import CryptoKit
import CommonCrypto

/// Interoperable Android/iOS data subset. Credentials, device identifiers and action scripts are excluded.
struct PortableSyncPayload: Codable, Sendable {
    var version: Int = 1
    var personalMemory: String
    var appNotes: [String: String]
    var languageMode: String
    var affectiveAdaptation: Bool

    enum CodingKeys: String, CodingKey {
        case version
        case personalMemory = "personal_memory"
        case appNotes = "app_notes"
        case languageMode = "language_mode"
        case affectiveAdaptation = "affective_adaptation"
    }
}

private struct PortableSyncEnvelope: Codable {
    let format: String
    let version: Int
    let kdf: String
    let iterations: Int
    let salt: String
    let combined: String
}

/// Cross-platform PBKDF2-HMAC-SHA256 + AES-256-GCM file encryption.
/// The JSON layout and sealed-box bytes match Android PortableSyncBundle.kt.
enum PortableSyncBundle {
    static let format = "SADHIK_JARVIS_SYNC"
    static let version = 1
    static let iterations = 210_000
    private static let saltLength = 16

    enum BundleError: LocalizedError {
        case weakPassphrase
        case invalidFormat
        case unsupportedVersion
        case invalidParameters
        case encryptionFailed
        case invalidPayload

        var errorDescription: String? {
            switch self {
            case .weakPassphrase: return "Use a sync passphrase with at least 10 characters."
            case .invalidFormat: return "This is not a SADHIK JARVIS sync bundle."
            case .unsupportedVersion: return "This sync bundle version is not supported."
            case .invalidParameters: return "The sync bundle encryption parameters are invalid."
            case .encryptionFailed: return "The sync bundle could not be encrypted."
            case .invalidPayload: return "The sync bundle data is incomplete or corrupted."
            }
        }
    }

    static func encrypt(_ payload: PortableSyncPayload, passphrase: String) throws -> Data {
        guard passphrase.count >= 10 else { throw BundleError.weakPassphrase }
        let salt = randomData(count: saltLength)
        let key = try deriveKey(passphrase: passphrase, salt: salt, rounds: iterations)
        let clear = try JSONEncoder().encode(payload)
        let sealed = try AES.GCM.seal(clear, using: key)
        guard let combined = sealed.combined else { throw BundleError.encryptionFailed }
        let envelope = PortableSyncEnvelope(
            format: format,
            version: version,
            kdf: "PBKDF2-HMAC-SHA256",
            iterations: iterations,
            salt: salt.base64EncodedString(),
            combined: combined.base64EncodedString()
        )
        return try JSONEncoder().encode(envelope)
    }

    static func decrypt(_ data: Data, passphrase: String) throws -> PortableSyncPayload {
        guard passphrase.count >= 10 else { throw BundleError.weakPassphrase }
        guard data.count > 0, data.count <= 2_000_000 else { throw BundleError.invalidPayload }
        let envelope = try JSONDecoder().decode(PortableSyncEnvelope.self, from: data)
        guard envelope.format == format else { throw BundleError.invalidFormat }
        guard envelope.version == version else { throw BundleError.unsupportedVersion }
        guard envelope.kdf == "PBKDF2-HMAC-SHA256",
              (100_000...1_000_000).contains(envelope.iterations),
              let salt = Data(base64Encoded: envelope.salt),
              salt.count == saltLength,
              let combined = Data(base64Encoded: envelope.combined),
              combined.count > 12 + 16 else {
            throw BundleError.invalidParameters
        }
        let key = try deriveKey(passphrase: passphrase, salt: salt, rounds: envelope.iterations)
        let sealed = try AES.GCM.SealedBox(combined: combined)
        let clear = try AES.GCM.open(sealed, using: key)
        let payload = try JSONDecoder().decode(PortableSyncPayload.self, from: clear)
        guard payload.version == version else { throw BundleError.unsupportedVersion }
        return payload
    }

    private static func randomData(count: Int) -> Data {
        var generator = SystemRandomNumberGenerator()
        return Data((0..<count).map { _ in UInt8.random(in: .min ... .max, using: &generator) })
    }

    private static func deriveKey(passphrase: String, salt: Data, rounds: Int) throws -> SymmetricKey {
        let password = Data(passphrase.utf8)
        var derived = Data(repeating: 0, count: 32)
        let keyLength = derived.count
        let status = password.withUnsafeBytes { passwordBytes in
            salt.withUnsafeBytes { saltBytes in
                derived.withUnsafeMutableBytes { keyBytes in
                    CCKeyDerivationPBKDF(
                        CCPBKDFAlgorithm(kCCPBKDF2),
                        passwordBytes.bindMemory(to: Int8.self).baseAddress,
                        password.count,
                        saltBytes.bindMemory(to: UInt8.self).baseAddress,
                        salt.count,
                        CCPseudoRandomAlgorithm(kCCPRFHmacAlgSHA256),
                        UInt32(rounds),
                        keyBytes.bindMemory(to: UInt8.self).baseAddress,
                        keyLength
                    )
                }
            }
        }
        guard status == kCCSuccess else { throw BundleError.encryptionFailed }
        return SymmetricKey(data: derived)
    }
}
