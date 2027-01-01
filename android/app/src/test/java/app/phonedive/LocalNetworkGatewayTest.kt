package app.phonedive

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class LocalNetworkGatewayTest {
    private fun dnsQuery(domain: String): ByteArray {
        val labels = domain.split(".")
        val encoded = ArrayList<Byte>()
        for (label in labels) {
            val bytes = label.toByteArray(Charsets.US_ASCII)
            encoded.add(bytes.size.toByte())
            bytes.forEach { encoded.add(it) }
        }
        encoded.add(0)
        val dns = ByteArray(12 + encoded.size + 4)
        dns[0] = 0x12
        dns[1] = 0x34
        dns[2] = 0x01
        dns[5] = 0x01
        var at = 12
        encoded.forEach { dns[at++] = it }
        dns[at++] = 0
        dns[at++] = 1
        dns[at++] = 0
        dns[at] = 1
        return dns
    }

    @Test fun parsesSingleDnsQuestion() {
        assertEquals("www.example.com", DnsFirewallCodec.questionDomain(dnsQuery("www.example.com")))
    }

    @Test fun rejectsTruncatedAndCompressedNames() {
        assertNull(DnsFirewallCodec.questionDomain(byteArrayOf(0x12, 0x34, 1)))
        val compressed = dnsQuery("example.com")
        compressed[12] = 0xc0.toByte()
        assertNull(DnsFirewallCodec.questionDomain(compressed))
    }

    @Test fun domainRulesMatchExactAndSubdomainsOnly() {
        val rules = DnsFirewallCodec.parseRules("example.com\n*.bad.test\ninvalid value\n")
        assertTrue(DnsFirewallCodec.isBlocked("example.com", rules))
        assertTrue(DnsFirewallCodec.isBlocked("a.example.com", rules))
        assertTrue(DnsFirewallCodec.isBlocked("x.bad.test", rules))
        assertFalse(DnsFirewallCodec.isBlocked("notexample.com", rules))
        assertFalse(DnsFirewallCodec.isBlocked("example.org", rules))
    }

    @Test fun createsNxdomainResponseAndKeepsTransactionId() {
        val reply = DnsFirewallCodec.makeDnsErrorReply(dnsQuery("ads.example.com"), 3)!!
        assertEquals(0x12, reply[0].toInt() and 0xff)
        assertEquals(0x34, reply[1].toInt() and 0xff)
        assertEquals(0x81, reply[2].toInt() and 0xff)
        assertEquals(0x83, reply[3].toInt() and 0xff)
        assertEquals(3, reply[3].toInt() and 0x0f)
    }
}
