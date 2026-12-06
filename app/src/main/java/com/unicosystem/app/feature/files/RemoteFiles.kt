package com.unicosystem.app.feature.files

import android.content.ContentUris
import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.net.Uri
import android.os.Build
import android.provider.MediaStore
import android.util.Size
import com.unicosystem.app.core.Diag
import com.unicosystem.app.core.Perms
import com.unicosystem.app.core.Ui
import com.unicosystem.app.core.net.Hub
import com.unicosystem.app.core.net.Msg
import com.unicosystem.app.core.net.PacketReader
import com.unicosystem.app.core.net.PacketWriter
import com.unicosystem.app.core.net.PeerLink
import com.unicosystem.app.feature.screen.ScreenState
import java.io.ByteArrayOutputStream
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicInteger

data class RemoteEntry(val token: String, val name: String, val size: Long, val mime: String, val date: Long)

/**
 * "Viewing" half of file sharing: while a screen share with a device is running, you can browse
 * that device's photos / received files from the other device and open them. Outside of a running
 * screen share the host refuses every request.
 */
object RemoteFiles {
    const val KIND_PHOTOS = 0
    const val KIND_RECEIVED = 1

    private lateinit var app: Context
    private var started = false
    private val ids = AtomicInteger(1)
    private val listCbs = ConcurrentHashMap<Int, (List<RemoteEntry>) -> Unit>()
    private val thumbCbs = ConcurrentHashMap<Int, (ByteArray?) -> Unit>()
    private val viewExpect = ConcurrentHashMap<String, Long>()
    private val pool = Executors.newFixedThreadPool(2) { r -> Thread(r, "uni-remote").also { it.isDaemon = true } }

    fun start(ctx: Context) {
        if (started) return
        started = true
        app = ctx.applicationContext
        Hub.on(Msg.LS_REQ) { l, b -> pool.execute { onList(l, b) } }
        Hub.on(Msg.LS_RESP) { _, b -> onListResp(b) }
        Hub.on(Msg.THUMB_REQ) { l, b -> pool.execute { onThumb(l, b) } }
        Hub.on(Msg.THUMB_RESP) { _, b -> onThumbResp(b) }
        Hub.on(Msg.GET_REQ) { l, b -> pool.execute { onGet(l, b) } }
    }

    fun expectingView(peerId: String): Boolean {
        val t = viewExpect[peerId] ?: return false
        return System.currentTimeMillis() - t < 60_000
    }

    // ---- client side ------------------------------------------------------------------------

    fun list(link: PeerLink, kind: Int, cb: (List<RemoteEntry>) -> Unit) {
        val id = ids.getAndIncrement()
        listCbs[id] = cb
        link.send(Msg.LS_REQ, PacketWriter().int(id).byte(kind).build())
        Ui.postDelayed(15_000) { listCbs.remove(id)?.invoke(emptyList()) }
    }

    fun thumb(link: PeerLink, token: String, cb: (ByteArray?) -> Unit) {
        val id = ids.getAndIncrement()
        thumbCbs[id] = cb
        link.send(Msg.THUMB_REQ, PacketWriter().int(id).str(token).int(256).build())
        Ui.postDelayed(15_000) { thumbCbs.remove(id)?.invoke(null) }
    }

    fun open(link: PeerLink, e: RemoteEntry) {
        viewExpect[link.peerId] = System.currentTimeMillis()
        link.send(Msg.GET_REQ, PacketWriter().str(e.token).build())
    }

    private fun onListResp(b: ByteArray) {
        val r = PacketReader(b)
        val id = r.int()
        val n = r.int()
        val out = ArrayList<RemoteEntry>(n)
        for (i in 0 until n) out.add(RemoteEntry(r.str(), r.str(), r.long(), r.str(), r.long()))
        val cb = listCbs.remove(id) ?: return
        Ui.post { cb(out) }
    }

    private fun onThumbResp(b: ByteArray) {
        val r = PacketReader(b)
        val id = r.int()
        val data = r.bytes()
        val cb = thumbCbs.remove(id) ?: return
        Ui.post { cb(if (data.isEmpty()) null else data) }
    }

    // ---- host side --------------------------------------------------------------------------

    private fun allowed(link: PeerLink) = ScreenState.hostingPeer == link.peerId &&
        com.unicosystem.app.feature.remote.Features.policy("browse") != com.unicosystem.app.feature.remote.Policy.NEVER

    private fun tokenOk(t: String) =
        t.startsWith("content://media/external/images/media/") ||
            t.startsWith("content://media/external/downloads/") ||
            t.startsWith("content://media/external_primary/images/media/") ||
            t.startsWith("content://media/external_primary/downloads/")

    private fun onList(link: PeerLink, b: ByteArray) {
        val r = PacketReader(b)
        val id = r.int()
        val kind = r.byte()
        val out = ArrayList<RemoteEntry>()
        if (allowed(link)) {
            try {
                if (kind == KIND_PHOTOS && Perms.mediaImages(app)) queryImages(out)
                if (kind == KIND_RECEIVED && Build.VERSION.SDK_INT >= 29) queryReceived(out)
            } catch (t: Throwable) { Diag.err("remote", "list", t) }
        }
        val w = PacketWriter().int(id).int(out.size)
        for (e in out) w.str(e.token).str(e.name).long(e.size).str(e.mime).long(e.date)
        link.send(Msg.LS_RESP, w.build())
    }

    private fun queryImages(out: MutableList<RemoteEntry>) {
        val proj = arrayOf(
            MediaStore.Images.Media._ID, MediaStore.Images.Media.DISPLAY_NAME, MediaStore.Images.Media.SIZE,
            MediaStore.Images.Media.MIME_TYPE, MediaStore.Images.Media.DATE_ADDED
        )
        app.contentResolver.query(
            MediaStore.Images.Media.EXTERNAL_CONTENT_URI, proj, null, null, MediaStore.Images.Media.DATE_ADDED + " DESC"
        )?.use { c ->
            var n = 0
            while (c.moveToNext() && n < 300) {
                val uri = ContentUris.withAppendedId(MediaStore.Images.Media.EXTERNAL_CONTENT_URI, c.getLong(0))
                out.add(RemoteEntry(uri.toString(), c.getString(1) ?: "image", c.getLong(2), c.getString(3) ?: "image/*", c.getLong(4)))
                n++
            }
        }
    }

    private fun queryReceived(out: MutableList<RemoteEntry>) {
        val proj = arrayOf(
            MediaStore.Downloads._ID, MediaStore.Downloads.DISPLAY_NAME, MediaStore.Downloads.SIZE,
            MediaStore.Downloads.MIME_TYPE, MediaStore.Downloads.DATE_ADDED
        )
        app.contentResolver.query(
            MediaStore.Downloads.EXTERNAL_CONTENT_URI, proj,
            MediaStore.Downloads.RELATIVE_PATH + " LIKE ?", arrayOf("%UniCosystem%"),
            MediaStore.Downloads.DATE_ADDED + " DESC"
        )?.use { c ->
            var n = 0
            while (c.moveToNext() && n < 300) {
                val uri = ContentUris.withAppendedId(MediaStore.Downloads.EXTERNAL_CONTENT_URI, c.getLong(0))
                out.add(RemoteEntry(uri.toString(), c.getString(1) ?: "file", c.getLong(2), c.getString(3) ?: "*/*", c.getLong(4)))
                n++
            }
        }
    }

    private fun onThumb(link: PeerLink, b: ByteArray) {
        val r = PacketReader(b)
        val id = r.int()
        val token = r.str()
        val size = r.int().coerceIn(64, 512)
        var data = ByteArray(0)
        if (allowed(link) && tokenOk(token)) {
            try {
                val uri = Uri.parse(token)
                val bmp: Bitmap? = if (Build.VERSION.SDK_INT >= 29) {
                    app.contentResolver.loadThumbnail(uri, Size(size, size), null)
                } else {
                    app.contentResolver.openInputStream(uri)?.use { s ->
                        val o = BitmapFactory.Options().apply { inSampleSize = 8 }
                        BitmapFactory.decodeStream(s, null, o)
                    }
                }
                if (bmp != null) {
                    val bos = ByteArrayOutputStream()
                    bmp.compress(Bitmap.CompressFormat.JPEG, 72, bos)
                    data = bos.toByteArray()
                }
            } catch (_: Throwable) {}
        }
        link.send(Msg.THUMB_RESP, PacketWriter().int(id).bytes(data).build())
    }

    private fun onGet(link: PeerLink, b: ByteArray) {
        val token = PacketReader(b).str()
        if (!allowed(link) || !tokenOk(token)) return
        val uri = Uri.parse(token)
        var name = "file"
        var size = -1L
        var mime = "*/*"
        try {
            app.contentResolver.query(uri, arrayOf("_display_name", "_size", "mime_type"), null, null, null)?.use { c ->
                if (c.moveToFirst()) { name = c.getString(0) ?: name; size = c.getLong(1); mime = c.getString(2) ?: mime }
            }
        } catch (_: Throwable) {}
        FileTransfer.sendStream(name, size, mime, link, FileTransfer.PURPOSE_VIEW) {
            try { app.contentResolver.openInputStream(uri) } catch (_: Throwable) { null }
        }
    }
}
