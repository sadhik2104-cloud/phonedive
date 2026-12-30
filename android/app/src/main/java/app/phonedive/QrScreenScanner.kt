package app.phonedive

import android.graphics.Bitmap
import com.google.mlkit.vision.barcode.common.Barcode
import com.google.mlkit.vision.barcode.BarcodeScannerOptions
import com.google.mlkit.vision.barcode.BarcodeScanning
import com.google.mlkit.vision.common.InputImage
import kotlinx.coroutines.suspendCancellableCoroutine
import java.net.URI
import java.net.URLDecoder
import java.nio.charset.StandardCharsets
import java.util.concurrent.atomic.AtomicBoolean
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException

/**
 * Reads QR codes from the current Android screen locally with ML Kit.
 * The bitmap and decoded payload stay on-device; this class never opens or executes QR contents.
 */
object QrScreenScanner {
    private val options = BarcodeScannerOptions.Builder()
        .setBarcodeFormats(Barcode.FORMAT_QR_CODE)
        .build()

    fun isScanRequest(raw: String): Boolean {
        val words = Words.norm(raw).split(' ').toSet()
        val hasQr = words.any { it in setOf("qr", "qrcode", "barcode", "க்யூஆர்") }
        if (!hasQr) return false
        return words.any {
            it in setOf(
                "scan", "read", "decode", "check", "identify", "inside", "contains",
                "content", "this", "enna", "ennathu", "ithu", "intha", "indha",
                "sollu", "sollunga", "pannu", "pannitu", "paathu", "paaru",
                "irukku", "irukura", "irukkura", "screen", "ஸ்கேன்", "படி", "சொல்லு"
            )
        }
    }

    /** null means screen capture failed; an empty list means the screen had no readable QR code. */
    suspend fun scanScreen(screen: Screen): List<String>? {
        val bitmap = screen.captureBitmapClean(maxDim = 1920) ?: return null
        return try {
            scan(bitmap)
        } finally {
            if (!bitmap.isRecycled) bitmap.recycle()
        }
    }

    suspend fun scan(bitmap: Bitmap): List<String> = suspendCancellableCoroutine { continuation ->
        val scanner = BarcodeScanning.getClient(options)
        val closed = AtomicBoolean(false)
        fun closeScanner() {
            if (closed.compareAndSet(false, true)) runCatching { scanner.close() }
        }
        continuation.invokeOnCancellation { closeScanner() }
        try {
            scanner.process(InputImage.fromBitmap(bitmap, 0))
                .addOnSuccessListener { barcodes ->
                    val values = barcodes.mapNotNull { it.rawValue?.trim()?.takeIf(String::isNotEmpty) }.distinct()
                    if (continuation.isActive) continuation.resume(values)
                    closeScanner()
                }
                .addOnFailureListener { error ->
                    if (continuation.isActive) continuation.resumeWithException(error)
                    closeScanner()
                }
        } catch (error: Exception) {
            if (continuation.isActive) continuation.resumeWithException(error)
            closeScanner()
        }
    }

    fun describeScreenScan(values: List<String>?): String {
        if (values == null) {
            return "தற்போதைய screen-ஐ capture செய்ய முடியவில்லை. QR code தெரியும் screen-ஐ open-ஆக வைத்துவிட்டு மீண்டும் scan QR சொல்லுங்கள்."
        }
        if (values.isEmpty()) {
            return "தற்போதைய screen-ல் readable QR code கிடைக்கவில்லை. QR முழுமையாகத் தெளிவாகத் தெரியும்படி வைத்து மீண்டும் scan QR சொல்லுங்கள்."
        }
        val entries = values.take(4).mapIndexed { index, value ->
            val heading = if (values.size == 1) "" else "QR ${index + 1}: "
            heading + describeValue(value)
        }
        val count = if (values.size > 1) "மொத்தம் ${values.size} QR codes கண்டுபிடித்தேன். " else ""
        return count + entries.joinToString(" ")
    }

    fun describeValue(raw: String): String {
        val value = raw.trim()
        if (value.startsWith("WIFI:", ignoreCase = true)) {
            val ssid = wifiField(value, "S") ?: "பெயர் குறிப்பிடப்படவில்லை"
            val security = wifiField(value, "T")
            return "இது Wi-Fi join QR. Network name: ${ssid}. ${if (security.isNullOrBlank() || security.equals("nopass", true)) "Password தேவையில்லை." else "இதில் Wi-Fi password உள்ளது; பாதுகாப்புக்காக அதை வெளிப்படுத்தவில்லை."} நான் network-க்கு connect செய்யவில்லை."
        }
        if (value.startsWith("otpauth://", ignoreCase = true)) {
            val label = value.substringAfter("otpauth://").substringAfter('/').substringBefore('?').replace("%3A", ":")
            return "இது Authenticator setup QR. Account label: ${label.take(90)}. இதில் தனிப்பட்ட setup secret உள்ளது; அதை வெளிப்படுத்தவில்லை."
        }
        if (value.startsWith("upi://pay", ignoreCase = true)) {
            val payee = queryValue(value, "pn").ifBlank { queryValue(value, "pa") }.ifBlank { "பெயர் இல்லை" }
            val upiId = queryValue(value, "pa")
            val amount = queryValue(value, "am")
            val amountText = if (amount.isNotBlank()) "Amount: ₹${amount}. " else "Amount குறிப்பிடப்படவில்லை. "
            val idText = if (upiId.isNotBlank() && payee != upiId) "UPI ID: ${upiId}. " else ""
            return "இது UPI payment QR. Recipient: ${payee}. ${idText}${amountText}எந்த payment-உம் செய்யவில்லை."
        }
        if (value.startsWith("BEGIN:VCARD", ignoreCase = true)) {
            val name = value.lineSequence().firstOrNull { it.startsWith("FN:", true) }?.substringAfter(':')?.trim()
            return "இது contact card QR.${name?.takeIf(String::isNotBlank)?.let { " Contact name: ${it}." } ?: ""} Contact details இதில் உள்ளன."
        }
        if (value.startsWith("https://", true) || value.startsWith("http://", true) || value.startsWith("www.", true)) {
            val uri = runCatching { URI(if (value.startsWith("www.", true)) "https://$value" else value) }.getOrNull()
            val host = uri?.host ?: value.removePrefix("https://").removePrefix("http://").substringBefore('/').substringBefore('?')
            val path = uri?.rawPath?.takeIf { it.isNotBlank() && it != "/" }?.take(70)
            return "இந்த QR code ஒரு website link-ஐ கொண்டுள்ளது. Website: ${host}.${path?.let { " Path: ${it}." } ?: ""} Link-ஐ நான் open செய்யவில்லை."
        }
        if (value.startsWith("tel:", true)) return "இது phone number QR. Number: ${value.substringAfter(':').take(50)}. Call செய்யவில்லை."
        if (value.startsWith("mailto:", true)) return "இது email QR. Address: ${value.substringAfter(':').substringBefore('?').take(100)}. Email அனுப்பவில்லை."
        if (value.startsWith("sms:", true) || value.startsWith("smsto:", true)) {
            return "இது SMS QR. Number/message தகவல் இதில் உள்ளது; எந்த message-உம் அனுப்பவில்லை."
        }
        if (value.startsWith("geo:", true)) return "இது location QR. Location coordinates: ${value.substringAfter(':').take(100)}. Maps திறக்கவில்லை."
        return "இந்த QR code-ல் text தகவல் உள்ளது: ${value.take(260)}${if (value.length > 260) " (மீதமுள்ள text சுருக்கப்பட்டுள்ளது.)" else ""}"
    }

    private fun wifiField(raw: String, key: String): String? {
        val start = raw.indexOf("$key:")
        if (start < 0) return null
        val result = StringBuilder()
        var index = start + key.length + 1
        while (index < raw.length && raw[index] != ';') {
            if (raw[index] == '\\' && index + 1 < raw.length) index++
            result.append(raw[index])
            index++
        }
        return result.toString()
    }

    private fun queryValue(raw: String, key: String): String =
        raw.substringAfter('?', "").substringBefore('#')
            .split('&')
            .firstOrNull { it.substringBefore('=').equals(key, true) }
            ?.substringAfter('=', "")
            ?.let { runCatching { URLDecoder.decode(it, StandardCharsets.UTF_8.name()) }.getOrDefault(it) }
            .orEmpty()
}
