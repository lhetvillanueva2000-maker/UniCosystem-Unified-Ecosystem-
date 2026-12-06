package com.unicosystem.app.feature.remote

import android.Manifest
import android.content.Context
import android.content.pm.PackageManager
import android.media.AudioAttributes
import android.media.AudioFormat
import android.media.AudioRecord
import android.media.AudioTrack
import android.media.MediaRecorder
import android.os.SystemClock
import com.unicosystem.app.core.Diag
import com.unicosystem.app.core.net.Msg
import com.unicosystem.app.core.net.PeerLink
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.LinkedBlockingQueue
import java.util.concurrent.TimeUnit

/**
 * Push-to-talk intercom. Audio is raw 16 kHz mono 16-bit PCM in 20 ms frames (about 32 KB/s),
 * sent on the encrypted link. Only a device that was allowed ("open") may play sound here, for 10
 * minutes after the last permission.
 */
object Intercom {
    const val RATE = 16_000
    private const val FRAME = RATE / 50 * 2 // 20 ms, bytes
    private val allowed = ConcurrentHashMap<String, Long>()
    private val queue = LinkedBlockingQueue<ByteArray>(50)
    @Volatile private var player: Thread? = null
    @Volatile var lastFrom = ""
        private set
    var onSpeaking: ((String, Boolean) -> Unit)? = null

    fun allow(link: PeerLink) { allowed[link.peerId] = System.currentTimeMillis() + 10 * 60_000 }
    fun revoke(peerId: String) { allowed.remove(peerId) }

    /** AUDIO_FRAME from the network thread. */
    fun onFrame(link: PeerLink, body: ByteArray) {
        val until = allowed[link.peerId] ?: return
        if (until < System.currentTimeMillis()) { allowed.remove(link.peerId); return }
        lastFrom = link.peerName
        if (!queue.offer(body)) { queue.poll(); queue.offer(body) }
        ensurePlayer()
    }

    private fun ensurePlayer() {
        if (player != null) return
        synchronized(this) {
            if (player != null) return
            player = Thread {
                var track: AudioTrack? = null
                try {
                    val min = AudioTrack.getMinBufferSize(RATE, AudioFormat.CHANNEL_OUT_MONO, AudioFormat.ENCODING_PCM_16BIT)
                    track = AudioTrack.Builder()
                        .setAudioAttributes(AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_MEDIA).setContentType(AudioAttributes.CONTENT_TYPE_SPEECH).build())
                        .setAudioFormat(AudioFormat.Builder().setSampleRate(RATE).setChannelMask(AudioFormat.CHANNEL_OUT_MONO).setEncoding(AudioFormat.ENCODING_PCM_16BIT).build())
                        .setBufferSizeInBytes(maxOf(min, FRAME * 6))
                        .setTransferMode(AudioTrack.MODE_STREAM)
                        .build()
                    track.play()
                    onSpeaking?.invoke(lastFrom, true)
                    while (true) {
                        val f = queue.poll(1500, TimeUnit.MILLISECONDS) ?: break
                        track.write(f, 0, f.size)
                    }
                } catch (t: Throwable) { Diag.err("intercom", "play", t) }
                try { track?.stop(); track?.release() } catch (_: Throwable) {}
                player = null
                onSpeaking?.invoke(lastFrom, false)
            }.apply { name = "uni-intercom-play"; start() }
        }
    }

    /** Microphone side: records while [start]ed and streams to [link]. */
    class Talker(private val ctx: Context, private val link: PeerLink) {
        @Volatile private var on = false
        private var thread: Thread? = null

        fun canTalk() = ctx.checkSelfPermission(Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED

        @Suppress("MissingPermission")
        fun start(): Boolean {
            if (on || !canTalk()) return false
            on = true
            thread = Thread {
                var rec: AudioRecord? = null
                try {
                    val min = AudioRecord.getMinBufferSize(RATE, AudioFormat.CHANNEL_IN_MONO, AudioFormat.ENCODING_PCM_16BIT)
                    rec = AudioRecord(MediaRecorder.AudioSource.VOICE_COMMUNICATION, RATE, AudioFormat.CHANNEL_IN_MONO, AudioFormat.ENCODING_PCM_16BIT, maxOf(min, FRAME * 4))
                    rec.startRecording()
                    val buf = ByteArray(FRAME)
                    while (on && !link.isClosed) {
                        var got = 0
                        while (got < FRAME && on) { val n = rec.read(buf, got, FRAME - got); if (n <= 0) break; got += n }
                        if (got == FRAME) link.sendDroppable(Msg.AUDIO_FRAME, buf.copyOf(), 10)
                    }
                } catch (t: Throwable) { Diag.err("intercom", "record", t) }
                try { rec?.stop(); rec?.release() } catch (_: Throwable) {}
                SystemClock.sleep(1)
            }.apply { name = "uni-intercom-rec"; start() }
            return true
        }

        fun stop() { on = false; thread = null }
    }
}
