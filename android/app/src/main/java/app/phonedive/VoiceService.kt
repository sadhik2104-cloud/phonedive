package app.phonedive

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Intent
import android.content.pm.ServiceInfo
import android.os.IBinder
import android.os.PowerManager
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.withTimeoutOrNull

/** A foreground service of type microphone / mediaProjection so Android lets PhoneDive listen and capture while another app is in front. */
class VoiceService : Service() {
    private var sessionWakeLock: PowerManager.WakeLock? = null

    override fun onBind(intent: Intent?): IBinder? = null

    private fun acquireSessionWakeLock() {
        runCatching {
            val power = getSystemService(PowerManager::class.java) ?: return
            if (sessionWakeLock?.isHeld == true) return
            sessionWakeLock = power.newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "$packageName:BackgroundVoice").apply {
                setReferenceCounted(false)
                acquire()
            }
        }.onFailure { L.w("PhoneDive", "background voice wake lock unavailable: ${it.message}") }
    }

    private fun releaseSessionWakeLock() {
        runCatching {
            sessionWakeLock?.takeIf { it.isHeld }?.release()
            sessionWakeLock = null
        }.onFailure { L.w("PhoneDive", "background voice wake lock release failed: ${it.message}") }
    }

    override fun onDestroy() {
        releaseSessionWakeLock()
        micFgsReady.value = false
        projectionFgsReady.value = false
        super.onDestroy()
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (intent?.action == ACTION_END) {
            micFgsReady.value = false
            projectionFgsReady.value = false
            PhoneDiveVoiceInteractionService.instance?.pauseNovaListener()
            AgentService.instance?.endSession("notification")
            stopSelf()
            return START_NOT_STICKY
        }
        val res = Strings.of(this, Prefs(this))
        val nm = getSystemService(NotificationManager::class.java)
        nm.createNotificationChannel(
            NotificationChannel(CHANNEL, res.getString(R.string.notif_channel_session), NotificationManager.IMPORTANCE_LOW)
        )
        val open = PendingIntent.getActivity(this, 0, Intent(this, MainActivity::class.java), PendingIntent.FLAG_IMMUTABLE)
        val end = PendingIntent.getService(this, 1, Intent(this, VoiceService::class.java).setAction(ACTION_END), PendingIntent.FLAG_IMMUTABLE)
        val notification = Notification.Builder(this, CHANNEL)
            .setSmallIcon(android.R.drawable.ic_btn_speak_now)
            .setContentTitle(res.getString(R.string.notif_listening_title))
            .setContentText(res.getString(R.string.notif_listening_text))
            .setContentIntent(open)
            .addAction(Notification.Action.Builder(null, res.getString(R.string.notif_action_end), end).build())
            .setOngoing(true)
            .build()
        val wantProjection = intent?.getBooleanExtra(EXTRA_WITH_PROJECTION, false) == true
        val hasMic = checkSelfPermission(android.Manifest.permission.RECORD_AUDIO) == android.content.pm.PackageManager.PERMISSION_GRANTED
        var fgType = 0
        if (hasMic) fgType = fgType or ServiceInfo.FOREGROUND_SERVICE_TYPE_MICROPHONE
        if (wantProjection) fgType = fgType or ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PROJECTION
        if (fgType == 0) {
            micFgsReady.value = false
            projectionFgsReady.value = false
            L.i("PhoneDive", "voice service not started: neither microphone permission nor screen projection active")
            stopSelf()
            return START_NOT_STICKY
        }
        runCatching { startForeground(1, notification, fgType) }
            .onSuccess {
                micFgsReady.value = hasMic
                projectionFgsReady.value = wantProjection
                L.i("PhoneDive", "microphone foreground service ready=$hasMic")
                acquireSessionWakeLock()
            }
            .onFailure {
                micFgsReady.value = false
                projectionFgsReady.value = false
                L.i("PhoneDive", "voice service failed with type=$fgType (${it.message}); retrying mic-only")
                if (hasMic && wantProjection) {
                    runCatching { startForeground(1, notification, ServiceInfo.FOREGROUND_SERVICE_TYPE_MICROPHONE) }
                        .onSuccess {
                            micFgsReady.value = true
                            L.i("PhoneDive", "microphone foreground service ready=true (projection fallback)")
                            acquireSessionWakeLock()
                        }
                        .onFailure {
                            micFgsReady.value = false
                            stopSelf()
                        }
                } else {
                    stopSelf()
                }
            }
        return START_NOT_STICKY
    }

    companion object {
        const val CHANNEL = "session"
        const val ACTION_END = "app.phonedive.END"
        const val EXTRA_WITH_PROJECTION = "with_projection"
        val micFgsReady = MutableStateFlow(false)
        val projectionFgsReady = MutableStateFlow(false)

        suspend fun awaitMicReady(timeoutMs: Long = 2_500L): Boolean {
            if (micFgsReady.value) return true
            return withTimeoutOrNull(timeoutMs) { micFgsReady.first { it } } == true
        }

        suspend fun awaitProjectionReady(timeoutMs: Long = 2_500L): Boolean {
            if (projectionFgsReady.value) return true
            return withTimeoutOrNull(timeoutMs) { projectionFgsReady.first { it } } == true
        }
    }
}
