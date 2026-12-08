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
import android.os.SystemClock
import android.speech.SpeechRecognizer
import com.unicosystem.app.core.Diag
import com.unicosystem.app.core.Notif
import com.unicosystem.app.core.Ui
import com.unicosystem.app.ui.MainActivity

/**
 * Microphone foreground service for voice gestures. Nothing runs until the wake phrase is heard.
 *  - ONCE: listen for "<wake phrase> <command>" (speech recogniser if the phone has one, else your
 *    samples: wake phrase, chime, command).
 *  - START / STOP: keep listening while the screen is on: wake phrase (your samples, on-device),
 *    chime, then one command within 5 s. Nothing leaves the phone.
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
            .setContentTitle(if (listening) "Listening… say the command" else "Voice gestures: say “${VoiceWake.phrase(this).ifBlank { "your wake phrase" }}”")
            .setContentText(if (listening) "Say the phrase of a voice gesture" else "Then the command. Only while the screen is on; audio never leaves this device.")
        if (!listening) b.addAction(Notification.Action.Builder(null, "Listen now", listen).build())
        b.addAction(Notification.Action.Builder(null, "Stop", stop).build())
        return b.build()
    }

    @Volatile private var awakeUntil = 0L
    @Volatile private var cooldownUntil = 0L

    private fun setNotif(listening: Boolean) {
        try { startForeground(Notif.ID_GESTURE + 7, notif(listening), ServiceInfo.FOREGROUND_SERVICE_TYPE_MICROPHONE) } catch (_: Throwable) {}
    }

    private fun startContinuous() {
        if (!VoiceWake.readyForListening(this)) {
            VoiceGestures.toast(this, "Record your wake phrase (3 samples) first: Tools → Voice gestures")
            stopAll(); return
        }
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

    /** Keep-listening mode (mic thread): wake phrase first, then one command within a few seconds. */
    private fun onUtterance(pcm: ShortArray) {
        val now = SystemClock.elapsedRealtime()
        if (now < cooldownUntil) return
        val f = VoiceFeatures.mfcc(pcm)
        if (now < awakeUntil) {
            awakeUntil = 0L
            val m = VoiceGestures.matchAudio(this, f)
            Ui.post {
                if (m != null) { cooldownUntil = SystemClock.elapsedRealtime() + 1500; fire(m) }
                else VoiceGestures.toast(this, "No voice gesture matched")
                setNotif(false)
            }
            return
        }
        if (VoiceWake.matches(this, f)) Ui.post { onWake() }
    }

    private fun onWake() {
        if (onceActive) return
        cooldownUntil = SystemClock.elapsedRealtime() + 300
        mic?.paused = true
        VoiceWake.chime(this)
        setNotif(true)
        val cmds = VoiceGestures.all(this).filter { it.enabled && it.path.isNotEmpty() }
        // commands that only have a typed phrase need the speech recogniser
        val useRecognizer = VoiceGestures.recognizerAvailable(this) &&
            (cmds.any { it.samples.size < 2 && it.phrase.isNotBlank() } || RemoteVoice.any(this))
        if (useRecognizer) {
            mic?.stop(); mic = null
            onceActive = true
            Ui.main.postDelayed({ recognizeCommand(alreadyWoke = true) }, 250)
        } else {
            Ui.main.postDelayed({ mic?.paused = false; awakeUntil = SystemClock.elapsedRealtime() + VoiceWake.COMMAND_WINDOW_MS }, 250)
            Ui.main.postDelayed({
                if (awakeUntil != 0L && SystemClock.elapsedRealtime() >= awakeUntil) { awakeUntil = 0L; setNotif(false) }
            }, VoiceWake.COMMAND_WINDOW_MS + 500)
        }
    }

    private fun fire(m: VoiceGestures.Match) {
        VoiceGestures.toast(this, "▶ ${m.cmd.phrase.ifBlank { "Voice gesture" }}")
        Ui.main.postDelayed({
            if (!VoiceGestures.play(this, m.cmd)) VoiceGestures.toast(this, "Turn on the accessibility service (or Shizuku) so the movement can play")
        }, 350)
    }

    /** A voice command for another device: runs like a shortcut, result on the island. */
    private fun fireRemote(cmd: RemoteVoiceCommand) {
        com.unicosystem.app.feature.island.IslandController.eco("“${cmd.phrase}”", cmd.describe())
        RemoteVoice.run(this, cmd) { msg ->
            Ui.post {
                if (com.unicosystem.app.feature.island.IslandController.isStarted) com.unicosystem.app.feature.island.IslandController.eco(cmd.phrase, msg)
                else VoiceGestures.toast(this, msg)
            }
        }
    }

    /** Listen once (button, air gesture, notification). The wake phrase is still required. */
    private fun once() {
        if (onceActive) return
        if (!VoiceWake.ready(this)) {
            VoiceGestures.toast(this, "Set up your wake phrase first: Tools → Voice gestures")
            if (!running) stopAll()
            return
        }
        onceActive = true
        // free the microphone first (keep-listening mode holds it)
        mic?.stop(); mic = null
        awakeUntil = 0L
        val wakeText = VoiceWake.phrase(this)
        val haveText = VoiceGestures.all(this).any { it.enabled && it.phrase.isNotBlank() } || RemoteVoice.any(this)
        if (wakeText.isNotBlank() && haveText && VoiceGestures.recognizerAvailable(this)) {
            Ui.main.postDelayed({ recognizeCommand(alreadyWoke = false) }, 150)
        } else samplesOnce()
    }

    /** Speech recogniser: "<wake phrase> <command>" in one go, or just the command after the chime. */
    private fun recognizeCommand(alreadyWoke: Boolean) {
        recognizer = VoiceGestures.recognize(this) { heard, why ->
            recognizer = null
            if (heard.isEmpty()) { VoiceGestures.toast(this, why ?: "Didn't catch that"); endOnce(); return@recognize }
            val candidates: List<String>
            if (alreadyWoke) candidates = heard
            else {
                val wake = VoiceWake.phrase(this)
                val (found, rest) = VoiceWake.splitText(heard, wake)
                if (!found) { VoiceGestures.toast(this, "Say your wake phrase first: “$wake”"); endOnce(); return@recognize }
                val said = rest.filter { it.isNotBlank() }
                if (said.isEmpty()) {
                    // only the wake phrase: chime, then listen for the command
                    VoiceWake.chime(this); setNotif(true)
                    Ui.main.postDelayed({ recognizeCommand(alreadyWoke = true) }, 300)
                    return@recognize
                }
                candidates = said
            }
            val m = VoiceGestures.matchText(this, candidates)
            val r = RemoteVoice.match(this, candidates)
            when {
                r != null && (m == null || r.score > m.score) -> fireRemote(r.cmd)
                m != null -> fire(m)
                else -> VoiceGestures.toast(this, "No voice command matches “${candidates.first()}”")
            }
            endOnce()
        }
    }

    /** Samples only: the wake phrase, a chime, then the command. */
    private fun samplesOnce() {
        if (!VoiceWake.readyForListening(this)) {
            VoiceGestures.toast(this, "Record 3 samples of your wake phrase first")
            endOnce(); return
        }
        var stage = 0 // 0 = waiting for the wake phrase, 1 = waiting for the command
        var done = false
        lateinit var l: MicListener
        l = MicListener(onUtterance = { pcm ->
            if (!done) {
                val f = VoiceFeatures.mfcc(pcm)
                if (stage == 0) {
                    if (VoiceWake.matches(this, f)) {
                        stage = 1
                        l.paused = true
                        Ui.post { VoiceWake.chime(this); setNotif(true) }
                        Ui.main.postDelayed({ l.paused = false }, 250)
                    }
                } else {
                    done = true; l.stop()
                    val m = VoiceGestures.matchAudio(this, f)
                    Ui.post { if (m != null) fire(m) else VoiceGestures.toast(this, "No voice gesture matched"); endOnce() }
                }
            }
        })
        if (!l.start()) { VoiceGestures.toast(this, "The microphone is busy"); endOnce(); return }
        Ui.main.postDelayed({
            if (!done) { done = true; l.stop(); VoiceGestures.toast(this, if (stage == 0) "Didn't hear your wake phrase" else "Didn't hear a command"); endOnce() }
        }, 9000)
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
