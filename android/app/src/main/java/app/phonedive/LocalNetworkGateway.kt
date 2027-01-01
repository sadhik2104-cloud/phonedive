package app.phonedive

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.content.Intent
import android.content.pm.ServiceInfo
import android.net.VpnService
import android.os.Build
import android.os.ParcelFileDescriptor
import java.io.FileInputStream
import java.io.FileOutputStream
import java.net.DatagramPacket
import java.net.DatagramSocket
import java.net.InetAddress
import java.net.SocketTimeoutException
import java.util.concurrent.atomic.AtomicLong

/**
 * User-approved DNS-only VPN. It routes a single synthetic resolver address into the TUN
 * interface; it deliberately does not claim to be a full packet-forwarding VPN.
 */
class LocalGatewayVpnService : VpnService() {
    @Volatile private var tunnel: ParcelFileDescriptor? = null
    @Volatile private var worker: Thread? = null
    @Volatile private var active = false

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (intent?.action == ACTION_STOP) {
            stopTunnel()
            stopSelf()
            return START_NOT_STICKY
        }
        startTunnel()
        return START_STICKY
    }

    private fun startTunnel() {
        if (active) return
        try {
            // Establish the user-authorized VPN first. On Android 14+, systemExempted
            // foreground eligibility includes apps that are already active VPN apps.
            val descriptor = Builder()
                .setSession("SADHIK JARVIS DNS Firewall")
                .setMtu(1500)
                .addAddress(LOCAL_DNS, 32)
                .addDnsServer(LOCAL_DNS)
                .addRoute(LOCAL_DNS, 32)
                .setBlocking(true)
                .establish() ?: error("Android did not create the local VPN interface.")
            tunnel = descriptor
            active = true
            ensureNotificationChannel()
            val notification = buildNotification()
            if (Build.VERSION.SDK_INT >= 34) {
                startForeground(NOTIFICATION_ID, notification, ServiceInfo.FOREGROUND_SERVICE_TYPE_SYSTEM_EXEMPTED)
            } else {
                startForeground(NOTIFICATION_ID, notification)
            }
            LocalGatewayState.reset()
            worker = Thread({ processPackets(descriptor) }, "JARVIS-DNS-Firewall").apply {
                isDaemon = true
                start()
            }
        } catch (error: Exception) {
            stopTunnel()
            LocalGatewayState.lastError = error.message ?: "VPN start failed"
            LocalGatewayState.running = false
            stopSelf()
        }
    }

    private fun processPackets(descriptor: ParcelFileDescriptor) {
        val preferences = getSharedPreferences("phonedive", MODE_PRIVATE)
        val upstreamText = preferences.getString("local_gateway_dns", DEFAULT_UPSTREAM).orEmpty()
        val upstream = ipv4Address(upstreamText) ?: ipv4Address(DEFAULT_UPSTREAM)!!
        val blockedRules = DnsFirewallCodec.parseRules(
            preferences.getString("local_gateway_blocklist", "").orEmpty()
        )
        LocalGatewayState.running = true
        LocalGatewayState.lastError = null
        try {
            val input = FileInputStream(descriptor.fileDescriptor)
            val output = FileOutputStream(descriptor.fileDescriptor)
            val buffer = ByteArray(32767)
            while (active && !Thread.currentThread().isInterrupted) {
                val length = input.read(buffer)
                if (length <= 0) continue
                val query = DnsFirewallCodec.parseIpv4DnsPacket(buffer, length) ?: continue
                val blocked = DnsFirewallCodec.isBlocked(query.domain, blockedRules)
                LocalGatewayState.lastDecision = if (blocked) "BLOCK" else "ALLOW"
                if (blocked) {
                    LocalGatewayState.blocked.incrementAndGet()
                    LocalGatewayState.queries.incrementAndGet()
                } else {
                    LocalGatewayState.allowed.incrementAndGet()
                    LocalGatewayState.queries.incrementAndGet()
                }
                val dnsReply = if (blocked) {
                    DnsFirewallCodec.makeDnsErrorReply(query.dnsPayload, 3)
                } else {
                    relayDns(query.dnsPayload, upstream)
                        ?: DnsFirewallCodec.makeDnsErrorReply(query.dnsPayload, 2).also {
                            LocalGatewayState.failures.incrementAndGet()
                        }
                }
                if (dnsReply != null) {
                    val packet = DnsFirewallCodec.makeIpv4UdpReply(
                        query.sourceIp, query.sourcePort, dnsReply
                    )
                    runCatching { output.write(packet); output.flush() }
                        .onFailure {
                            LocalGatewayState.failures.incrementAndGet()
                            LocalGatewayState.lastError = it.message ?: "TUN write failed"
                        }
                }
            }
        } catch (error: Exception) {
            if (active) LocalGatewayState.lastError = error.message ?: error.javaClass.simpleName
        } finally {
            LocalGatewayState.running = false
        }
    }

    private fun relayDns(query: ByteArray, upstream: InetAddress): ByteArray? {
        val socket = DatagramSocket()
        return try {
            if (!protect(socket)) error("Could not protect DNS relay socket from the VPN.")
            socket.soTimeout = 2200
            socket.connect(upstream, 53)
            socket.send(DatagramPacket(query, query.size))
            val replyBuffer = ByteArray(8192)
            val reply = DatagramPacket(replyBuffer, replyBuffer.size)
            socket.receive(reply)
            reply.data.copyOf(reply.length)
        } catch (_: SocketTimeoutException) {
            null
        } catch (_: Exception) {
            null
        } finally {
            socket.close()
        }
    }

    private fun ipv4Address(value: String): InetAddress? {
        val parts = value.trim().split(".")
        if (parts.size != 4 || parts.any { it.isEmpty() || it.length > 3 || it.any { c -> !c.isDigit() } }) return null
        val octets = parts.map { it.toIntOrNull() ?: return null }
        if (octets.any { it !in 0..255 }) return null
        return runCatching { InetAddress.getByAddress(octets.map { it.toByte() }.toByteArray()) }.getOrNull()
    }

    private fun buildNotification(): Notification {
        val builder = if (Build.VERSION.SDK_INT >= 26) Notification.Builder(this, CHANNEL_ID)
            else @Suppress("DEPRECATION") Notification.Builder(this)
        return builder
            .setSmallIcon(android.R.drawable.stat_sys_warning)
            .setContentTitle("JARVIS Local DNS Firewall")
            .setContentText("DNS filtering active · other traffic uses Android's normal route")
            .setOngoing(true)
            .build()
    }

    private fun ensureNotificationChannel() {
        if (Build.VERSION.SDK_INT >= 26) {
            val manager = getSystemService(NotificationManager::class.java)
            manager.createNotificationChannel(
                NotificationChannel(CHANNEL_ID, "JARVIS Network Firewall", NotificationManager.IMPORTANCE_LOW)
            )
        }
    }

    private fun stopTunnel() {
        active = false
        LocalGatewayState.running = false
        runCatching { tunnel?.close() }
        tunnel = null
        worker?.interrupt()
        worker = null
        stopForeground(STOP_FOREGROUND_REMOVE)
    }

    override fun onRevoke() {
        stopTunnel()
        stopSelf()
        super.onRevoke()
    }

    override fun onDestroy() {
        stopTunnel()
        super.onDestroy()
    }

    companion object {
        const val ACTION_START = "app.phonedive.network.START_DNS_FIREWALL"
        const val ACTION_STOP = "app.phonedive.network.STOP_DNS_FIREWALL"
        const val LOCAL_DNS = "10.111.0.1"
        const val DEFAULT_UPSTREAM = "1.1.1.1"
        private const val CHANNEL_ID = "jarvis_local_network"
        private const val NOTIFICATION_ID = 721
    }
}

internal object LocalGatewayState {
    val queries = AtomicLong(0)
    val allowed = AtomicLong(0)
    val blocked = AtomicLong(0)
    val failures = AtomicLong(0)
    @Volatile var running: Boolean = false
    @Volatile var lastDecision: String? = null
    @Volatile var lastError: String? = null

    fun reset() {
        queries.set(0)
        allowed.set(0)
        blocked.set(0)
        failures.set(0)
        lastDecision = null
        lastError = null
        running = false
    }
}

internal object DnsFirewallCodec {
    data class DnsQuery(
        val sourceIp: ByteArray,
        val sourcePort: Int,
        val dnsPayload: ByteArray,
        val domain: String
    )

    fun parseIpv4DnsPacket(packet: ByteArray, length: Int): DnsQuery? {
        if (length < 28 || (packet[0].toInt() ushr 4 and 0x0f) != 4) return null
        val ipHeaderLength = (packet[0].toInt() and 0x0f) * 4
        if (ipHeaderLength < 20 || length < ipHeaderLength + 8) return null
        if ((packet[9].toInt() and 0xff) != 17) return null
        if (packet[16] != 10.toByte() || packet[17] != 111.toByte() ||
            packet[18] != 0.toByte() || packet[19] != 1.toByte()) return null
        val udpOffset = ipHeaderLength
        val sourcePort = readU16(packet, udpOffset)
        val destinationPort = readU16(packet, udpOffset + 2)
        val udpLength = readU16(packet, udpOffset + 4)
        if (destinationPort != 53 || udpLength < 20 || udpOffset + udpLength > length) return null
        val dns = packet.copyOfRange(udpOffset + 8, udpOffset + udpLength)
        val domain = questionDomain(dns) ?: return null
        return DnsQuery(packet.copyOfRange(12, 16), sourcePort, dns, domain)
    }

    fun questionDomain(dns: ByteArray): String? {
        if (dns.size < 17 || readU16(dns, 4) != 1 || (readU16(dns, 2) and 0x8000) != 0) return null
        var position = 12
        val labels = ArrayList<String>()
        while (position < dns.size) {
            val size = dns[position++].toInt() and 0xff
            if (size == 0) break
            if (size > 63 || (size and 0xc0) != 0 || position + size > dns.size) return null
            val label = String(dns, position, size, Charsets.US_ASCII)
            if (label.any { it.code !in 33..126 }) return null
            labels += label
            position += size
        }
        if (labels.isEmpty() || position + 4 > dns.size) return null
        return labels.joinToString(".").lowercase(java.util.Locale.ROOT)
    }

    fun parseRules(raw: String): Set<String> = raw.lineSequence()
        .map { it.trim().removePrefix("*.").trim().trim('.').lowercase(java.util.Locale.ROOT) }
        .filter { it.length in 1..253 && it.contains('.') && it.matches(Regex("[a-z0-9.-]+")) }
        .toSet()

    fun isBlocked(domain: String, rules: Set<String>): Boolean {
        val normalized = domain.trim().trimEnd('.').lowercase(java.util.Locale.ROOT)
        return rules.any { normalized == it || normalized.endsWith("." + it) }
    }

    fun makeDnsErrorReply(query: ByteArray, responseCode: Int): ByteArray? {
        if (query.size < 17 || readU16(query, 4) != 1) return null
        var position = 12
        while (position < query.size) {
            val size = query[position++].toInt() and 0xff
            if (size == 0) break
            if (size > 63 || (size and 0xc0) != 0 || position + size > query.size) return null
            position += size
        }
        if (position + 4 > query.size) return null
        val reply = query.copyOf(position + 4)
        val queryFlags = readU16(query, 2)
        val replyFlags = (queryFlags and 0x7900) or 0x8080 or (responseCode and 0x0f)
        writeU16(reply, 2, replyFlags)
        writeU16(reply, 4, 1)
        writeU16(reply, 6, 0)
        writeU16(reply, 8, 0)
        writeU16(reply, 10, 0)
        return reply
    }

    fun makeIpv4UdpReply(clientIp: ByteArray, clientPort: Int, dns: ByteArray): ByteArray {
        require(clientIp.size == 4 && dns.size <= 65000)
        val packet = ByteArray(28 + dns.size)
        packet[0] = 0x45
        writeU16(packet, 2, packet.size)
        writeU16(packet, 4, 0)
        writeU16(packet, 6, 0)
        packet[8] = 64
        packet[9] = 17
        packet[12] = 10
        packet[13] = 111
        packet[14] = 0
        packet[15] = 1
        System.arraycopy(clientIp, 0, packet, 16, 4)
        writeU16(packet, 10, ipv4Checksum(packet, 0, 20))
        writeU16(packet, 20, 53)
        writeU16(packet, 22, clientPort)
        writeU16(packet, 24, 8 + dns.size)
        writeU16(packet, 26, 0)
        System.arraycopy(dns, 0, packet, 28, dns.size)
        return packet
    }

    private fun ipv4Checksum(data: ByteArray, offset: Int, length: Int): Int {
        var sum = 0L
        var index = offset
        while (index < offset + length) {
            sum += (((data[index].toInt() and 0xff) shl 8) or (data[index + 1].toInt() and 0xff)).toLong()
            index += 2
        }
        while ((sum ushr 16) != 0L) sum = (sum and 0xffff) + (sum ushr 16)
        return sum.inv().toInt() and 0xffff
    }

    private fun readU16(data: ByteArray, offset: Int): Int =
        ((data[offset].toInt() and 0xff) shl 8) or (data[offset + 1].toInt() and 0xff)

    private fun writeU16(data: ByteArray, offset: Int, value: Int) {
        data[offset] = (value ushr 8).toByte()
        data[offset + 1] = value.toByte()
    }
}

object LocalNetworkDiagnostics {
    fun snapshot(context: android.content.Context): String {
        val connectivity = context.getSystemService(android.net.ConnectivityManager::class.java)
        val network = connectivity.activeNetwork
        val properties = if (network != null) connectivity.getLinkProperties(network) else null
        val routes = properties?.routes.orEmpty()
        val defaultRoute = routes.firstOrNull { it.isDefaultRoute }
        val gateway = defaultRoute?.gateway?.hostAddress ?: "not exposed"
        val routeText = if (routes.isEmpty()) "not available" else routes.take(8).joinToString("; ") {
            it.destination.toString() + " via " + (it.gateway?.hostAddress ?: "direct")
        }
        return buildString {
            append("Local DNS VPN: ").append(if (LocalGatewayState.running) "ON" else "OFF")
            append(" · queries ").append(LocalGatewayState.queries.get())
            append(" · blocked ").append(LocalGatewayState.blocked.get())
            append(" · errors ").append(LocalGatewayState.failures.get())
            append("\nPhysical interface: ").append(properties?.interfaceName ?: "unavailable")
            append("\nDefault gateway: ").append(gateway)
            append("\nSystem DNS: ").append(properties?.dnsServers?.joinToString { it.hostAddress ?: it.toString() } ?: "unavailable")
            append("\nRoutes (read-only): ").append(routeText)
            LocalGatewayState.lastError?.takeIf { it.isNotBlank() }?.let { append("\nVPN status: ").append(it) }
            append("\nOnly ").append(LOCAL_ROUTE_DESCRIPTION)
        }
    }

    private const val LOCAL_ROUTE_DESCRIPTION = "10.111.0.1/32 is routed into JARVIS; the Android default route is unchanged."
}

/** Small opt-in tabular Q-learner; feedback changes suggestions only, never active firewall rules. */
object NetworkPolicyLearner {
    fun recordFeedback(context: android.content.Context, wasCorrect: Boolean): String {
        val preferences = context.getSharedPreferences("phonedive", android.content.Context.MODE_PRIVATE)
        if (!preferences.getBoolean("local_gateway_learning_enabled", false)) {
            return "Enable policy learning first."
        }
        val decision = LocalGatewayState.lastDecision
            ?: return "No DNS decision is available yet. Start the VPN and make a DNS request first."
        val key = if (decision == "BLOCK") "network_q_block" else "network_q_allow"
        val oldValue = preferences.getFloat(key, 0f)
        val reward = if (wasCorrect) 1f else -1f
        val alpha = 0.2f
        val gamma = 0.8f
        val nextStateMax = 0f
        val updated = oldValue + alpha * (reward + gamma * nextStateMax - oldValue)
        val count = preferences.getInt("network_q_feedback_count", 0) + 1
        preferences.edit().putFloat(key, updated).putInt("network_q_feedback_count", count).apply()
        return "Feedback stored for " + decision.lowercase() + ". Q-score " +
            String.format(java.util.Locale.US, "%.2f", updated) + " · samples " + count +
            ". Suggestions only; rules were not changed."
    }

    fun summary(context: android.content.Context): String {
        val preferences = context.getSharedPreferences("phonedive", android.content.Context.MODE_PRIVATE)
        val allow = preferences.getFloat("network_q_allow", 0f)
        val block = preferences.getFloat("network_q_block", 0f)
        val count = preferences.getInt("network_q_feedback_count", 0)
        val preference = when {
            count == 0 -> "no feedback yet"
            block > allow -> "stronger block-policy preference"
            allow > block -> "stronger allow-policy preference"
            else -> "balanced"
        }
        return "Policy learner: " + preference + " · feedback " + count +
            " · Q(allow) " + String.format(java.util.Locale.US, "%.2f", allow) +
            " · Q(block) " + String.format(java.util.Locale.US, "%.2f", block)
    }
}
