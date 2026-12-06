package com.unicosystem.app.feature.files

import android.app.Activity
import android.content.Intent
import android.graphics.BitmapFactory
import android.graphics.Color
import android.os.Bundle
import android.view.Gravity
import android.view.View
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.Toast
import com.unicosystem.app.core.Prefs
import com.unicosystem.app.core.dp
import com.unicosystem.app.core.dpi
import com.unicosystem.app.core.net.Hub
import com.unicosystem.app.feature.screen.ScreenState
import com.unicosystem.app.ui.Edge
import com.unicosystem.app.ui.kit.AuroraView
import com.unicosystem.app.ui.kit.Scaffold
import com.unicosystem.app.ui.kit.Segmented
import com.unicosystem.app.ui.kit.Theme
import com.unicosystem.app.ui.kit.add
import com.unicosystem.app.ui.kit.body
import com.unicosystem.app.ui.kit.caption
import com.unicosystem.app.ui.kit.label

/**
 * Browse the other device's photos / received files. Only works while a screen share with that
 * device is running (the host refuses requests otherwise).
 */
class RemoteBrowserActivity : Activity() {
    private lateinit var scaffold: Scaffold
    private lateinit var grid: LinearLayout
    private var entries: List<RemoteEntry> = emptyList()
    private var shown = 0
    private var kind = RemoteFiles.KIND_PHOTOS
    private var listener: FileTransfer.Listener? = null

    private var peerId: String? = null

    override fun onCreate(b: Bundle?) {
        super.onCreate(b)
        Prefs.init(this)
        val root = FrameLayout(this)
        root.addView(AuroraView(this), FrameLayout.LayoutParams(-1, -1))
        scaffold = Scaffold(this, "Their files", "Viewing works while the screen is being shared.", back = { finish() })
        root.addView(scaffold, FrameLayout.LayoutParams(-1, -1))
        setContentView(root)
        Edge.apply(this, root) { scaffold.applyInsets() }

        peerId = intent.getStringExtra("peer") ?: ScreenState.viewingPeer
        val link = peerId?.let { Hub.link(it) }
        if (link == null) {
            scaffold.content.add(body("Start a screen share with a device first, then come back here."), top = 8)
            return
        }
        val seg = Segmented(this, listOf("Photos", "Received"))
        seg.onSelect = { kind = it; load() }
        scaffold.content.add(seg, bottom = 14)
        grid = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        scaffold.content.add(grid)

        listener = object : FileTransfer.Listener {
            override fun onViewFile(t: TransferState, file: java.io.File) {
                val isImg = t.mime.startsWith("image/") || BitmapFactory.Options().let { o ->
                    o.inJustDecodeBounds = true; BitmapFactory.decodeFile(file.absolutePath, o); o.outWidth > 0
                }
                if (isImg) startActivity(Intent(this@RemoteBrowserActivity, FileViewerActivity::class.java).putExtra(FileViewerActivity.EXTRA_PATH, file.absolutePath))
                else {
                    val uri = FileTransfer.saveToDownloads(this@RemoteBrowserActivity, file, t.name, t.mime)
                    if (uri != null) try {
                        startActivity(Intent(Intent.ACTION_VIEW).setDataAndType(uri, t.mime.ifEmpty { "*/*" }).addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION))
                    } catch (_: Throwable) { Toast.makeText(this@RemoteBrowserActivity, "Saved to Downloads/UniCosystem", Toast.LENGTH_LONG).show() }
                }
            }
        }
        FileTransfer.listeners.add(listener!!)
        load()
    }

    private fun load() {
        val link = peerId?.let { Hub.link(it) } ?: return
        grid.removeAllViews()
        grid.add(caption("Loading…"))
        RemoteFiles.list(link, kind) { list ->
            entries = list
            shown = 0
            grid.removeAllViews()
            if (list.isEmpty()) {
                grid.add(body(if (kind == RemoteFiles.KIND_PHOTOS) "No photos found, or photo access isn't allowed on that device." else "Nothing received yet."))
            } else showMore()
        }
    }

    private fun showMore() {
        val link = peerId?.let { Hub.link(it) } ?: return
        val side = ((resources.displayMetrics.widthPixels - 44.dpi - 12.dpi) / 3f).toInt()
        val end = minOf(entries.size, shown + 60)
        var i = shown
        while (i < end) {
            val row = LinearLayout(this)
            for (c in 0 until 3) {
                val idx = i + c
                val cell = FrameLayout(this)
                if (idx < end) {
                    val e = entries[idx]
                    val iv = ImageView(this)
                    iv.scaleType = ImageView.ScaleType.CENTER_CROP
                    iv.setBackgroundColor(Theme.withAlpha(Color.WHITE, 0.07f))
                    iv.clipToOutline = true
                    iv.outlineProvider = object : android.view.ViewOutlineProvider() {
                        override fun getOutline(v: View, o: android.graphics.Outline) { o.setRoundRect(0, 0, v.width, v.height, 14f.dp) }
                    }
                    cell.addView(iv, FrameLayout.LayoutParams(-1, -1))
                    if (!e.mime.startsWith("image/")) {
                        cell.addView(label(e.name, 11f, Theme.TEXT2, Theme.regular, Gravity.CENTER).also { it.setPadding(8.dpi, 8.dpi, 8.dpi, 8.dpi) }, FrameLayout.LayoutParams(-1, -1))
                    } else {
                        RemoteFiles.thumb(link, e.token) { bytes ->
                            if (bytes != null) BitmapFactory.decodeByteArray(bytes, 0, bytes.size)?.let { iv.setImageBitmap(it) }
                        }
                    }
                    cell.setOnClickListener {
                        Toast.makeText(this, "Opening ${e.name}…", Toast.LENGTH_SHORT).show()
                        RemoteFiles.open(link, e)
                    }
                }
                row.addView(cell, LinearLayout.LayoutParams(side, side).also { it.setMargins(0, 0, if (c < 2) 6.dpi else 0, 6.dpi) })
            }
            grid.addView(row)
            i += 3
        }
        shown = end
    }

    override fun onDestroy() {
        listener?.let { FileTransfer.listeners.remove(it) }
        super.onDestroy()
    }
}
