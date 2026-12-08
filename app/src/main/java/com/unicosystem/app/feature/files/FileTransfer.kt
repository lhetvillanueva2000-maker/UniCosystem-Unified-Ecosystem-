package com.unicosystem.app.feature.files

import android.content.ContentValues
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.os.Environment
import android.provider.MediaStore
import android.provider.OpenableColumns
import com.unicosystem.app.core.Diag
import com.unicosystem.app.core.Prefs
import com.unicosystem.app.core.Ui
import com.unicosystem.app.core.net.Hub
import com.unicosystem.app.core.net.Msg
import com.unicosystem.app.core.net.PacketReader
import com.unicosystem.app.core.net.PacketWriter
import com.unicosystem.app.core.net.PeerLink
import java.io.File
import java.io.FileOutputStream
import java.io.InputStream
import java.io.OutputStream
import java.security.MessageDigest
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.CountDownLatch
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit

data class TransferState(
    val id: Long,
    val name: String,
    val size: Long,
    val peerName: String,
    val outgoing: Boolean,
    var done: Long = 0,
    var finished: Boolean = false,
    var failed: Boolean = false,
    var resultUri: Uri? = null,
    var mime: String = "",
    var purpose: Int = 0
)

data class PickedFile(val uri: Uri, val name: String, val size: Long, val mime: String)

/**
 * File sharing in both directions. Files are streamed in 64 KB encrypted chunks with a SHA-256
 * check at the end; incoming files land in Downloads/UniCosystem.
 */
object FileTransfer {

    const val PURPOSE_SAVE = 0
    const val PURPOSE_VIEW = 1
    private const val CHUNK = 64 * 1024

    interface Listener {
        fun onTransfer(t: TransferState) {}
        fun onViewFile(t: TransferState, file: File) {}
    }

    private lateinit var app: Context
    private var started = false
    val listeners = CopyOnWriteArrayList<Listener>()
    val transfers = ConcurrentHashMap<Long, TransferState>()
    private val acceptLatches = ConcurrentHashMap<Long, CountDownLatch>()
    private val accepted = ConcurrentHashMap<Long, Boolean>()
    private val pool = Executors.newCachedThreadPool { r -> Thread(r, "uni-file").also { it.isDaemon = true } }

    private class Incoming(
        val state: TransferState,
        val out: OutputStream,
        val digest: MessageDigest,
        val uri: Uri?,
        val tmp: File?
    )
    private val incoming = ConcurrentHashMap<Long, Incoming>()
    private val offers = ConcurrentHashMap<Long, Triple<PeerLink, String, Long>>()

    fun start(ctx: Context) {
        if (started) return
        started = true
        app = ctx.applicationContext
        Hub.on(Msg.FILE_OFFER) { l, b -> onOffer(l, b) }
        Hub.on(Msg.FILE_ACCEPT) { _, b -> onAccept(b) }
        Hub.on(Msg.FILE_CHUNK) { _, b -> onChunk(b) }
        Hub.on(Msg.FILE_END) { _, b -> onEnd(b) }
        Hub.on(Msg.FILE_CANCEL) { _, b -> onCancel(b) }
    }

    private fun fire(t: TransferState) { Ui.post { for (l in listeners) l.onTransfer(t) } }

    // ---- picking metadata ------------------------------------------------------------------

    fun describe(ctx: Context, uri: Uri): PickedFile {
        var name = uri.lastPathSegment ?: "file"
        var size = -1L
        try {
            ctx.contentResolver.query(uri, null, null, null, null)?.use { c ->
                if (c.moveToFirst()) {
                    val ni = c.getColumnIndex(OpenableColumns.DISPLAY_NAME)
                    val si = c.getColumnIndex(OpenableColumns.SIZE)
                    if (ni >= 0 && !c.isNull(ni)) name = c.getString(ni)
                    if (si >= 0 && !c.isNull(si)) size = c.getLong(si)
                }
            }
        } catch (_: Throwable) {}
        val mime = ctx.contentResolver.getType(uri) ?: "application/octet-stream"
        return PickedFile(uri, name.replace('/', '_'), size, mime)
    }

    // ---- sending ---------------------------------------------------------------------------

    fun send(files: List<PickedFile>, link: PeerLink, purpose: Int = PURPOSE_SAVE) {
        for (f in files) pool.execute { sendOne(f, link, purpose) }
    }

    /** Sends a file that lives on disk (used by remote viewing). */
    fun sendStream(name: String, size: Long, mime: String, link: PeerLink, purpose: Int, open: () -> InputStream?) {
        pool.execute { sendStreamBlocking(name, size, mime, link, purpose, open) }
    }

    private fun sendOne(f: PickedFile, link: PeerLink, purpose: Int) {
        sendStreamBlocking(f.name, f.size, f.mime, link, purpose) {
            try { app.contentResolver.openInputStream(f.uri) } catch (_: Throwable) { null }
        }
    }

    private fun sendStreamBlocking(name: String, size: Long, mime: String, link: PeerLink, purpose: Int, open: () -> InputStream?) {
        val id = (System.nanoTime() xor (Math.random() * Long.MAX_VALUE).toLong()) and Long.MAX_VALUE
        val st = TransferState(id, name, size, link.peerName, true, mime = mime, purpose = purpose)
        transfers[id] = st
        fire(st)
        val latch = CountDownLatch(1)
        acceptLatches[id] = latch
        link.send(Msg.FILE_OFFER, PacketWriter().long(id).str(name).long(size).str(mime).byte(purpose).build())
        try {
            val ok = latch.await(90, TimeUnit.SECONDS) && accepted[id] == true
            if (!ok) { st.failed = true; st.finished = true; fire(st); return }
            val inp = open() ?: throw IllegalStateException("cannot open file")
            val md = MessageDigest.getInstance("SHA-256")
            inp.use { s ->
                val buf = ByteArray(CHUNK)
                while (true) {
                    val n = s.read(buf)
                    if (n < 0) break
                    md.update(buf, 0, n)
                    if (link.isClosed) throw IllegalStateException("link closed")
                    while (link.queuedAt(2) > 40 && !link.isClosed) Thread.sleep(4)
                    link.send(Msg.FILE_CHUNK, PacketWriter().long(id).raw(buf, 0, n).build())
                    st.done += n
                    if (st.done % (CHUNK * 8) < CHUNK) fire(st)
                }
            }
            link.send(Msg.FILE_END, PacketWriter().long(id).bytes(md.digest()).build())
            st.finished = true
            fire(st)
        } catch (t: Throwable) {
            Diag.err("files", "send failed", t)
            link.send(Msg.FILE_CANCEL, PacketWriter().long(id).build())
            st.failed = true; st.finished = true
            fire(st)
        } finally {
            acceptLatches.remove(id); accepted.remove(id)
        }
    }

    private fun onAccept(b: ByteArray) {
        val r = PacketReader(b)
        val id = r.long()
        val ok = r.bool()
        accepted[id] = ok
        acceptLatches[id]?.countDown()
    }

    // ---- receiving -------------------------------------------------------------------------

    private fun onOffer(link: PeerLink, b: ByteArray) {
        val r = PacketReader(b)
        val id = r.long()
        val name = com.unicosystem.app.core.SafeUri.cleanName(r.str())
        val size = r.long()
        val mime = r.str()
        val purpose = r.byte()
        if (!Prefs.moduleOn(Prefs.Module.FILES, true)) {
            link.send(Msg.FILE_ACCEPT, PacketWriter().long(id).bool(false).build())
            return
        }
        // Viewing requests are only honoured if WE asked for the file (see RemoteFiles).
        if (purpose == PURPOSE_VIEW && !RemoteFiles.expectingView(link.peerId)) {
            link.send(Msg.FILE_ACCEPT, PacketWriter().long(id).bool(false).build())
            return
        }
        val st = TransferState(id, name, size, link.peerName, false, mime = mime, purpose = purpose)
        transfers[id] = st
        try {
            val inc = openIncoming(st)
            incoming[id] = inc
            link.send(Msg.FILE_ACCEPT, PacketWriter().long(id).bool(true).build())
            fire(st)
        } catch (t: Throwable) {
            Diag.err("files", "cannot open target", t)
            link.send(Msg.FILE_ACCEPT, PacketWriter().long(id).bool(false).build())
            st.failed = true; st.finished = true
            fire(st)
        }
    }

    private fun openIncoming(st: TransferState): Incoming {
        if (st.purpose == PURPOSE_VIEW) {
            val dir = File(app.cacheDir, "remote_view").also { it.mkdirs() }
            val f = File(dir, st.id.toString() + "_" + st.name)
            return Incoming(st, FileOutputStream(f), MessageDigest.getInstance("SHA-256"), null, f)
        }
        val md = MessageDigest.getInstance("SHA-256")
        if (Build.VERSION.SDK_INT >= 29) {
            val cv = ContentValues().apply {
                put(MediaStore.Downloads.DISPLAY_NAME, st.name)
                put(MediaStore.Downloads.MIME_TYPE, st.mime.ifEmpty { "application/octet-stream" })
                put(MediaStore.Downloads.RELATIVE_PATH, Environment.DIRECTORY_DOWNLOADS + "/UniCosystem")
                put(MediaStore.Downloads.IS_PENDING, 1)
            }
            val uri = app.contentResolver.insert(MediaStore.Downloads.EXTERNAL_CONTENT_URI, cv)
                ?: throw IllegalStateException("MediaStore insert failed")
            val out = app.contentResolver.openOutputStream(uri) ?: throw IllegalStateException("no output stream")
            return Incoming(st, out, md, uri, null)
        }
        val dir = File(Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_DOWNLOADS), "UniCosystem")
        dir.mkdirs()
        var f = File(dir, st.name)
        var n = 1
        while (f.exists()) { f = File(dir, "${n++}_${st.name}") }
        return Incoming(st, FileOutputStream(f), md, null, f)
    }

    private fun onChunk(b: ByteArray) {
        if (b.size < 9) return
        val id = java.nio.ByteBuffer.wrap(b, 0, 8).long
        val inc = incoming[id] ?: return
        try {
            inc.out.write(b, 8, b.size - 8)
            inc.digest.update(b, 8, b.size - 8)
            inc.state.done += (b.size - 8).toLong()
            if (inc.state.done % (CHUNK * 8) < CHUNK) fire(inc.state)
        } catch (t: Throwable) {
            Diag.err("files", "write failed", t)
            fail(id)
        }
    }

    private fun onEnd(b: ByteArray) {
        val r = PacketReader(b)
        val id = r.long()
        val expect = r.bytes()
        val inc = incoming.remove(id) ?: return
        try { inc.out.flush(); inc.out.close() } catch (_: Throwable) {}
        val ok = MessageDigest.isEqual(expect, inc.digest.digest())
        val st = inc.state
        if (!ok) {
            st.failed = true; st.finished = true
            inc.uri?.let { try { app.contentResolver.delete(it, null, null) } catch (_: Throwable) {} }
            inc.tmp?.delete()
            fire(st)
            return
        }
        if (st.purpose == PURPOSE_VIEW) {
            st.finished = true
            fire(st)
            val f = inc.tmp!!
            Ui.post { for (l in listeners) l.onViewFile(st, f) }
            return
        }
        if (inc.uri != null) {
            val cv = ContentValues().apply { put(MediaStore.Downloads.IS_PENDING, 0) }
            try { app.contentResolver.update(inc.uri, cv, null, null) } catch (_: Throwable) {}
            st.resultUri = inc.uri
        } else if (inc.tmp != null) {
            st.resultUri = Uri.fromFile(inc.tmp)
            try {
                app.sendBroadcast(Intent(Intent.ACTION_MEDIA_SCANNER_SCAN_FILE).setData(Uri.fromFile(inc.tmp)))
            } catch (_: Throwable) {}
        }
        st.finished = true
        fire(st)
    }

    private fun onCancel(b: ByteArray) {
        val id = PacketReader(b).long()
        fail(id)
    }

    private fun fail(id: Long) {
        val inc = incoming.remove(id) ?: return
        try { inc.out.close() } catch (_: Throwable) {}
        inc.uri?.let { try { app.contentResolver.delete(it, null, null) } catch (_: Throwable) {} }
        inc.tmp?.delete()
        inc.state.failed = true; inc.state.finished = true
        fire(inc.state)
    }

    /** Intent that opens a received file (APKs go to the package installer). */
    fun openIntent(t: TransferState): Intent? {
        val uri = t.resultUri ?: return null
        val mime = if (t.name.endsWith(".apk", true)) "application/vnd.android.package-archive"
        else t.mime.ifEmpty { "*/*" }
        return Intent(Intent.ACTION_VIEW).setDataAndType(uri, mime)
            .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_ACTIVITY_NEW_TASK)
    }

    /** Copies a cached file into Downloads/UniCosystem so other apps can open it. */
    fun saveToDownloads(ctx: Context, file: File, name: String, mime: String): Uri? {
        return try {
            if (Build.VERSION.SDK_INT >= 29) {
                val cv = ContentValues().apply {
                    put(MediaStore.Downloads.DISPLAY_NAME, name)
                    put(MediaStore.Downloads.MIME_TYPE, mime.ifEmpty { "application/octet-stream" })
                    put(MediaStore.Downloads.RELATIVE_PATH, Environment.DIRECTORY_DOWNLOADS + "/UniCosystem")
                }
                val uri = ctx.contentResolver.insert(MediaStore.Downloads.EXTERNAL_CONTENT_URI, cv) ?: return null
                ctx.contentResolver.openOutputStream(uri)?.use { out -> file.inputStream().use { it.copyTo(out) } }
                uri
            } else {
                val dir = File(Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_DOWNLOADS), "UniCosystem")
                dir.mkdirs()
                val f = File(dir, name)
                file.copyTo(f, true)
                Uri.fromFile(f)
            }
        } catch (t: Throwable) {
            Diag.err("files", "save to downloads", t)
            null
        }
    }
}
