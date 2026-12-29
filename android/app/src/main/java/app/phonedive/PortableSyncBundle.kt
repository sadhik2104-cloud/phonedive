package app.phonedive

import android.util.Base64
import org.json.JSONObject
import java.security.SecureRandom
import javax.crypto.Cipher
import javax.crypto.SecretKeyFactory
import javax.crypto.spec.GCMParameterSpec
import javax.crypto.spec.PBEKeySpec
import javax.crypto.spec.SecretKeySpec

/** Interoperable Android/iOS AES-GCM encrypted sync bundle. No keychain/API tokens are included. */
object PortableSyncBundle {
    private const val FORMAT = "SADHIK_JARVIS_SYNC"
    private const val VERSION = 1
    private const val ITERATIONS = 210_000
    private const val KEY_BYTES = 32
    private const val SALT_BYTES = 16
    private const val NONCE_BYTES = 12

    fun encrypt(payload: JSONObject, passphrase: String): ByteArray {
        require(passphrase.length >= 10) { "Use a sync passphrase with at least 10 characters." }
        val salt = ByteArray(SALT_BYTES).also(SecureRandom()::nextBytes)
        val nonce = ByteArray(NONCE_BYTES).also(SecureRandom()::nextBytes)
        val key = deriveKey(passphrase, salt)
        val cipher = Cipher.getInstance("AES/GCM/NoPadding")
        cipher.init(Cipher.ENCRYPT_MODE, key, GCMParameterSpec(128, nonce))
        val ciphertextAndTag = cipher.doFinal(payload.toString().toByteArray(Charsets.UTF_8))
        val combined = nonce + ciphertextAndTag
        val envelope = JSONObject()
            .put("format", FORMAT)
            .put("version", VERSION)
            .put("kdf", "PBKDF2-HMAC-SHA256")
            .put("iterations", ITERATIONS)
            .put("salt", Base64.encodeToString(salt, Base64.NO_WRAP))
            .put("combined", Base64.encodeToString(combined, Base64.NO_WRAP))
        return envelope.toString(2).toByteArray(Charsets.UTF_8)
    }

    fun decrypt(bytes: ByteArray, passphrase: String): JSONObject {
        require(passphrase.length >= 10) { "Enter the passphrase used to encrypt this sync bundle." }
        require(bytes.size in 1..2_000_000) { "This sync bundle is too large or empty." }
        val envelope = JSONObject(bytes.toString(Charsets.UTF_8))
        require(envelope.optString("format") == FORMAT) { "This is not a SADHIK JARVIS sync bundle." }
        require(envelope.optInt("version", -1) == VERSION) { "This sync bundle version is not supported." }
        require(envelope.optString("kdf") == "PBKDF2-HMAC-SHA256") { "Unsupported sync encryption format." }
        val iterations = envelope.optInt("iterations", -1)
        require(iterations in 100_000..1_000_000) { "Invalid sync encryption parameters." }
        val salt = Base64.decode(envelope.getString("salt"), Base64.NO_WRAP)
        val combined = Base64.decode(envelope.getString("combined"), Base64.NO_WRAP)
        require(salt.size == SALT_BYTES && combined.size > NONCE_BYTES + 16) { "Sync bundle is corrupted." }
        val nonce = combined.copyOfRange(0, NONCE_BYTES)
        val ciphertextAndTag = combined.copyOfRange(NONCE_BYTES, combined.size)
        val factory = SecretKeyFactory.getInstance("PBKDF2WithHmacSHA256")
        val spec = PBEKeySpec(passphrase.toCharArray(), salt, iterations, KEY_BYTES * 8)
        val encoded = try { factory.generateSecret(spec).encoded } finally { spec.clearPassword() }
        val cipher = Cipher.getInstance("AES/GCM/NoPadding")
        cipher.init(Cipher.DECRYPT_MODE, SecretKeySpec(encoded, "AES"), GCMParameterSpec(128, nonce))
        val clear = cipher.doFinal(ciphertextAndTag)
        val payload = JSONObject(clear.toString(Charsets.UTF_8))
        require(payload.optInt("version", -1) == VERSION) { "Sync payload version is not supported." }
        require(payload.optJSONObject("app_notes") != null) { "Sync bundle is missing its notes section." }
        return payload
    }

    private fun deriveKey(passphrase: String, salt: ByteArray): SecretKeySpec {
        val factory = SecretKeyFactory.getInstance("PBKDF2WithHmacSHA256")
        val spec = PBEKeySpec(passphrase.toCharArray(), salt, ITERATIONS, KEY_BYTES * 8)
        val encoded = try { factory.generateSecret(spec).encoded } finally { spec.clearPassword() }
        return SecretKeySpec(encoded, "AES")
    }
}
