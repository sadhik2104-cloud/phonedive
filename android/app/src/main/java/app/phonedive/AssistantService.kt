package app.phonedive

import android.content.Context
import android.os.Bundle
import android.service.voice.VoiceInteractionSession
import android.service.voice.VoiceInteractionSessionService
import android.service.voice.VoiceInteractionService

/**
 * Android assistant entry point only. It does not run a microphone listener or wake-word loop.
 * Voice starts only from an explicit in-app control.
 */
class PhoneDiveVoiceInteractionService : VoiceInteractionService() {
    override fun onReady() {
        super.onReady()
        instance = this
    }

    // Compatibility no-ops: the always-on wake-word listener has been removed.
    fun startNovaListener() = Unit
    fun pauseNovaListener() = Unit
    fun shutdownNovaListener() = Unit

    override fun onShutdown() {
        if (instance === this) instance = null
        super.onShutdown()
    }

    companion object {
        @Volatile var instance: PhoneDiveVoiceInteractionService? = null
            private set
    }
}

class PhoneDiveAssistSessionService : VoiceInteractionSessionService() {
    override fun onNewSession(args: Bundle?): VoiceInteractionSession = PhoneDiveAssistSession(this)
}

class PhoneDiveAssistSession(context: Context) : VoiceInteractionSession(context) {
    override fun onShow(args: Bundle?, showFlags: Int) {
        super.onShow(args, showFlags)
        val svc = AgentService.instance
        if (svc != null) {
            svc.startSession(listenNow = true)
        } else {
            context.startActivity(android.content.Intent(context, MainActivity::class.java)
                .addFlags(android.content.Intent.FLAG_ACTIVITY_NEW_TASK or android.content.Intent.FLAG_ACTIVITY_SINGLE_TOP))
        }
        hide()
    }
}
