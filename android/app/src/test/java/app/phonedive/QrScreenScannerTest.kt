package app.phonedive

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class QrScreenScannerTest {
    @Test
    fun detectsEnglishAndTanglishQrScanRequests() {
        assertTrue(QrScreenScanner.isScanRequest("scan the QR code on screen"))
        assertTrue(QrScreenScanner.isScanRequest("qr scan panni sollu"))
        assertTrue(QrScreenScanner.isScanRequest("intha QR la enna irukku"))
        assertFalse(QrScreenScanner.isScanRequest("explain what a QR code is"))
    }

    @Test
    fun identifiesWebLinkWithoutOpeningIt() {
        val summary = QrScreenScanner.describeValue("https://example.com/pay?token=secret")
        assertTrue(summary.contains("example.com"))
        assertTrue(summary.contains("open செய்யவில்லை"))
        assertFalse(summary.contains("token=secret"))
    }

    @Test
    fun identifiesUpiPaymentButDoesNotPay() {
        val summary = QrScreenScanner.describeValue("upi://pay?pa=shop%40upi&pn=Shop&am=125.00&cu=INR")
        assertTrue(summary.contains("UPI payment QR"))
        assertTrue(summary.contains("shop@upi"))
        assertTrue(summary.contains("₹125.00"))
        assertTrue(summary.contains("payment-உம் செய்யவில்லை"))
    }

    @Test
    fun wifiPasswordIsNeverRepeated() {
        val summary = QrScreenScanner.describeValue("WIFI:T:WPA;S:OfficeNet;P:secret123;;")
        assertTrue(summary.contains("OfficeNet"))
        assertTrue(summary.contains("password உள்ளது"))
        assertFalse(summary.contains("secret123"))
    }

    @Test
    fun distinguishesNoQrFromCaptureFailure() {
        assertTrue(QrScreenScanner.describeScreenScan(null).contains("capture"))
        assertTrue(QrScreenScanner.describeScreenScan(emptyList()).contains("QR code கிடைக்கவில்லை"))
        assertTrue(QrScreenScanner.describeScreenScan(listOf("plain text")).contains("plain text"))
    }
}
