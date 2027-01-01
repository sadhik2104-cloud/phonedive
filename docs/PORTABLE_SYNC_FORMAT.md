# Portable JARVIS Sync Bundle

Android and iOS exchange .sjx files using the same versioned JSON envelope and cryptographic parameters.

## Envelope

- format: SADHIK_JARVIS_SYNC
- version: 1
- kdf: PBKDF2-HMAC-SHA256
- iterations: 210000
- salt: Base64-encoded 16-byte salt
- combined: Base64-encoded bytes nonce(12) || ciphertext || GCM-tag(16)

The password is encoded as UTF-8 bytes on both platforms. PBKDF2 derives a 32-byte AES-256 key. AES-GCM uses a 12-byte random nonce and a 128-bit authentication tag, with no additional authenticated data. A passphrase of at least 10 characters is required.

## Portable payload

- version
- personal_memory
- app_notes
- language_mode
- affective_adaptation

Android may include additional response preference fields; clients ignore fields they do not understand. The sync payload never contains AI API keys, OAuth tokens, device identifiers, Android permissions, iOS entitlements, learned action scripts or activity logs.

## Safety

- The user explicitly chooses the export destination or import file.
- Import requires the same passphrase and an explicit confirmation before applying.
- Personal memory is replaced by the imported profile; app notes are merged.
- The passphrase is not saved by JARVIS.
- This is manual encrypted transfer; no server or background sync is involved.
