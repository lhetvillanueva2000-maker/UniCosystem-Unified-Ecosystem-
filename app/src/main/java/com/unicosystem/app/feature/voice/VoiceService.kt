package com.unicosystem.app.feature.voice

import android.app.Notification
import android.app.PendingIntent
import android.app.Service
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.PackageManager
import android.content.pm.ServiceInfo
import android.os.IBinder
import android.speech.SpeechRecognizer
import com.unicosystem.app.core.Diag
import com.unicosystem.app.core.Notif
import com.unicosystem.app.core.Ui
import com.unicosystem.app.ui.MainActivity

/**
 * Microphone foreground service for voice gestures.
 *  - ONCE: listen for one phrase (speech recogniser if the phone has one, else your samples).
 *  - START / STOP: keep listening while the screen is on (samples only, nothing leaves the phone).
 */
class VoiceService : Service() {
    private var mic: MicListener? = null
    private var recognizer: SpeechRecognizer? = null
    private var onceActive = false
    private var screenReceiver: BroadcastReceiver? = null

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (checkSelfPermission(android.Manifest.permission.RECORD_AUDIO) != PackageManager.PERMISSION_GRANTED) {
            VoiceGestures.toast(this, "Allow the microphone for voice gestures")
            stopSelf(); return START_NOT_STICKY
        }
        when (intent?.action) {
            ACT_STOP -> { stopAll(); return START_NOT_STICKY }
            ACT_START -> { if (!foreground(notif(false))) return START_NOT_STICKY; startContinuous() }
            else -> { if (!foreground(notif(true))) return START_NOT_STICKY; once() }
        }
        return START_NOT_STICKY
    }

    private fun foreground(n: Notification): Boolean = try {
        startForeground(Notif.ID_GESTURE + 7, n, ServiceInfo.FOREGROUND_SERVICE_TYPE_MICROPHONE)
        true
    } catch (t: Throwable) {
        Diag.log("voice", "can't start mic service: ${t.message}")
        VoiceGestures.toast(this, "Android didn't allow listening from the background. Open UniCosystem and try again.")
        stopSelf(); false
    }

    private fun notif(listening: Boolean): Notification {
        Notif.ensureVoice(this)
        val open = PendingIntent.getActivity(this, 0, Intent(this, MainActivity::class.java), PendingIntent.FLAG_IMMUTABLE)
        val stop = PendingIntent.getService(this, 1, Intent(this, VoiceService::class.java).setAction(ACT_STOP), PendingIntent.FLAG_IMMUTABLE)
        val listen = PendingIntent.getService(this, 2, Intent(this, VoiceService::class.java).setAction(ACT_ONCE), PendingIntent.FLAG_IMMUTABLE)
        val b = Notif.builder(this, Notif.CH_VOICE)
            .setSmallIcon(android.R.drawable.ic_btn_speak_now)
            .setContentIntent(open)
            .setOngoing(true)
            .setContentTitle(if (listening) "Listening… say your phrase" else "Voice gestures are listening")
            .setContentText(if (listening) "Say the phrase of a voice gesture" else "Only while the screen is on. Audio never leaves this device.")
        if (!listening) b.addAction(Notification.Action.Builder(null, "Listen now", listen).build())
        b.addAction(Notification.Action.Builder(null, "Stop", stop).build())
        return b.build()
    }

    private fun startContinuous() {
        running = true
        if (mic?.isRunning == true) return
        val m = MicListener(onUtterance = { pcm -> onUtterance(pcm) })
        if (!m.start()) { VoiceGestures.toast(this, "The microphone is busy"); stopAll(); return }
        mic = m
        if (screenReceiver == null) {
            val r = object : BroadcastReceiver() {
                override fun onReceive(c: Context, i: Intent) { mic?.paused = i.action == Intent.ACTION_SCREEN_OFF }
            }
            registerReceiver(r, IntentFilter().apply { addAction(Intent.ACTION_SCREEN_OFF); addAction(Intent.ACTION_SCREEN_ON) })
            screenReceiver = r
        }
        changed()
    }

    private fun onUtterance(pcm: ShortArray) {
        val f = VoiceFeatures.mfcc(pcm)
        val m = VoiceGestures.matchAudio(this, f) ?: return
        Ui.post { fire(m) }
    }

    private fun fire(m: VoiceGestures.Match) {
        VoiceGestures.toast(this, "▶ ${m.cmd.phrase.ifBlank { "Voice gesture" }}")
        Ui.main.postDelayed({
            if (!VoiceGestures.play(this, m.cmd)) VoiceGestures.toast(this, "Turn on the accessibility service (or Shizuku) so the movement can play")
        }, 350)
    }

    private fun once() {
        if (onceActive) return
        onceActive = true
        // free the microphone first (keep-listening mode holds it)
        mic?.stop(); mic = null
        val haveText = VoiceGestures.all(this).any { it.enabled && it.phrase.isNotBlank() }
        if (haveText && VoiceGestures.recognizerAvailable(this)) {
            Ui.main.postDelayed({
                recognizer = VoiceGestures.recognize(this) { heard, why ->
                    recognizer = null
                    val m = VoiceGestures.matchText(this, heard)
                    if (m != null) fire(m) else VoiceGestures.toast(this, why ?: "No voice gesture matches \"${heard.firstOrNull() ?: ""}\"")
                    endOnce()
                }
            }, 150)
        } else {
            // samples only
            var done = false
            val l = MicListener(once = true, onUtterance = { pcm ->
                done = true
                val m = VoiceGestures.matchAudio(this, VoiceFeatures.mfcc(pcm))
                Ui.post { if (m != null) fire(m) else VoiceGestures.toast(this, "No voice gesture matched"); endOnce() }
            })
            if (!l.start()) { VoiceGestures.toast(this, "The microphone is busy"); endOnce(); return }
            Ui.main.postDelayed({ if (!done) { l.stop(); VoiceGestures.toast(this, "Didn't hear anything"); endOnce() } }, 6000)
        }
    }

    private fun endOnce() {
        if (!onceActive) return
        onceActive = false
        if (running) {
            Ui.main.postDelayed({ if (running && mic == null && !onceActive) startContinuous() }, 300)
            try { startForeground(Notif.ID_GESTURE + 7, notif(false), ServiceInfo.FOREGROUND_SERVICE_TYPE_MICROPHONE) } catch (_: Throwable) {}
        } else stopAll()
    }

    private fun stopAll() {
        running = false
        mic?.stop(); mic = null
        try { recognizer?.destroy() } catch (_: Throwable) {}
        recognizer = null
        screenReceiver?.let { try { unregisterReceiver(it) } catch (_: Throwable) {} }
        screenReceiver = null
        try { stopForeground(STOP_FOREGROUND_REMOVE) } catch (_: Throwable) {}
        stopSelf()
        changed()
    }

    override fun onDestroy() {
        running = false
        mic?.stop(); mic = null
        screenReceiver?.let { try { unregisterReceiver(it) } catch (_: Throwable) {} }
        screenReceiver = null
        changed()
        super.onDestroy()
    }

    companion object {
        const val ACT_ONCE = "once"
        const val ACT_START = "start"
        const val ACT_STOP = "stop"

        @Volatile var running = false
            private set
        val listeners = java.util.concurrent.CopyOnWriteArrayList<() -> Unit>()
        private fun changed() = Ui.post { listeners.forEach { it() } }

        fun once(ctx: Context) = send(ctx, ACT_ONCE)
        fun start(ctx: Context) = send(ctx, ACT_START)
        fun stop(ctx: Context) { if (running) send(ctx, ACT_STOP) }

        private fun send(ctx: Context, a: String) {
            try { ctx.startForegroundService(Intent(ctx, VoiceService::class.java).setAction(a)) }
            catch (t: Throwable) { VoiceGestures.toast(ctx, "Open UniCosystem first, then try again") }
        }
    }
}
