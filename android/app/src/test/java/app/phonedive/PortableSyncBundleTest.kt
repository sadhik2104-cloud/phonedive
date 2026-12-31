package app.phonedive

import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class PortableSyncBundleTest {
    @Test fun encryptedBundleRoundTripsPortableData() {
        val payload = JSONObject()
            .put("version", 1)
            .put("personal_memory", "Use simple Tamil and English.")
            .put("app_notes", JSONObject().put("calculator", "Use equals after typing."))
            .put("language_mode", "ta-IN")
            .put("affective_adaptation", true)
        val encrypted = PortableSyncBundle.encrypt(payload, "sadhik-secure-sync-2026")
        val restored = PortableSyncBundle.decrypt(encrypted, "sadhik-secure-sync-2026")
        assertEquals("Use simple Tamil and English.", restored.getString("personal_memory"))
        assertEquals("Use equals after typing.", restored.getJSONObject("app_notes").getString("calculator"))
        assertEquals("ta-IN", restored.getString("language_mode"))
        assertTrue(restored.getBoolean("affective_adaptation"))
        val envelope = JSONObject(encrypted.toString(Charsets.UTF_8))
        assertEquals("SADHIK_JARVIS_SYNC", envelope.getString("format"))
        assertEquals(1, envelope.getInt("version"))
        assertEquals("PBKDF2-HMAC-SHA256", envelope.getString("kdf"))
    }

    @Test fun wrongPassphraseCannotDecryptBundle() {
        val payload = JSONObject()
            .put("version", 1)
            .put("personal_memory", "private")
            .put("app_notes", JSONObject())
            .put("language_mode", "en")
            .put("affective_adaptation", true)
        val encrypted = PortableSyncBundle.encrypt(payload, "sadhik-secure-sync-2026")
        org.junit.Assert.assertThrows(Exception::class.java) {
            PortableSyncBundle.decrypt(encrypted, "incorrect-passphrase")
        }
    }

    @Test fun shortPassphraseIsRejected() {
        val payload = JSONObject().put("version", 1).put("app_notes", JSONObject())
        org.junit.Assert.assertThrows(IllegalArgumentException::class.java) {
            PortableSyncBundle.encrypt(payload, "short")
        }
    }
}
