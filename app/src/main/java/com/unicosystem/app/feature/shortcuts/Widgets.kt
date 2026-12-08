package com.unicosystem.app.feature.shortcuts

import android.app.Activity
import android.app.PendingIntent
import android.appwidget.AppWidgetManager
import android.appwidget.AppWidgetProvider
import android.content.BroadcastReceiver
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.os.Bundle
import android.view.View
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.RemoteViews
import android.widget.ScrollView
import android.widget.Toast
import com.unicosystem.app.R
import com.unicosystem.app.core.Prefs
import com.unicosystem.app.core.Ui
import com.unicosystem.app.core.dpi
import com.unicosystem.app.core.net.Hub
import com.unicosystem.app.core.net.Pairing
import com.unicosystem.app.feature.remote.FindNet
import com.unicosystem.app.ui.kit.GlassButton
import com.unicosystem.app.ui.kit.GlassPanel
import com.unicosystem.app.ui.kit.GlassRow
import com.unicosystem.app.ui.kit.Theme
import com.unicosystem.app.ui.kit.add
import com.unicosystem.app.ui.kit.caption
import com.unicosystem.app.ui.kit.heading
import com.unicosystem.app.ui.kit.vbox

/**
 * Home-screen widgets:
 *  - [ShortcutWidget]: one shortcut, one tap.
 *  - [ShortcutsGridWidget]: up to 8 shortcuts (4 per row; make it 2 rows tall for 8).
 *  - [DevicesWidget]: your devices, linked or not, and their battery.
 * Taps go to [ShortcutRunReceiver], so nothing opens on screen.
 */
object Widgets {
    const val ACTION_RUN = "com.unicosystem.app.shortcut.RUN"
    private val ids = intArrayOf(R.id.cell0, R.id.cell1, R.id.cell2, R.id.cell3, R.id.cell4, R.id.cell5, R.id.cell6, R.id.cell7)
    private val icons = intArrayOf(R.id.ic0, R.id.ic1, R.id.ic2, R.id.ic3, R.id.ic4, R.id.ic5, R.id.ic6, R.id.ic7)
    private val texts = intArrayOf(R.id.tx0, R.id.tx1, R.id.tx2, R.id.tx3, R.id.tx4, R.id.tx5, R.id.tx6, R.id.tx7)
    private val devRows = intArrayOf(R.id.dev0, R.id.dev1, R.id.dev2, R.id.dev3)
    private val devDots = intArrayOf(R.id.dot0, R.id.dot1, R.id.dot2, R.id.dot3)
    private val devNames = intArrayOf(R.id.name0, R.id.name1, R.id.name2, R.id.name3)
    private val devBatt = intArrayOf(R.id.batt0, R.id.batt1, R.id.batt2, R.id.batt3)

    /** Short-lived result line shown on single-shortcut widgets ("Done", "Tablet isn't linked"). */
    private val flashes = HashMap<String, Pair<String, Long>>()
    private var app: Context? = null

    fun init(c: Context) { if (app == null) app = c.applicationContext }

    fun runIntent(c: Context, shortcutId: String, code: Int): PendingIntent {
        val i = Intent(c, ShortcutRunReceiver::class.java).setAction(ACTION_RUN).putExtra("id", shortcutId)
        return PendingIntent.getBroadcast(c, code, i, PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)
    }

    private fun openApp(c: Context, code: Int, page: String = "shortcuts"): PendingIntent {
        val i = Intent(c, com.unicosystem.app.ui.MainActivity::class.java).putExtra("open", page).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        return PendingIntent.getActivity(c, code, i, PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)
    }

    // ---- which shortcut each widget shows -----------------------------------------------------

    fun bound(widgetId: Int): String = Prefs.str("widget_sc_$widgetId", "")
    fun bind(widgetId: Int, shortcutId: String) = Prefs.set("widget_sc_$widgetId", shortcutId)
    fun gridIds(widgetId: Int): List<String> = Prefs.str("widget_grid_$widgetId", "").split(',').filter { it.isNotEmpty() }
    fun bindGrid(widgetId: Int, list: List<String>) = Prefs.set("widget_grid_$widgetId", list.joinToString(","))

    // ---- drawing ------------------------------------------------------------------------------

    fun single(c: Context, widgetId: Int): RemoteViews {
        val v = RemoteViews(c.packageName, R.layout.widget_shortcut)
        val s = Shortcuts.byId(bound(widgetId))
        if (s == null) {
            v.setTextViewText(R.id.name, "Tap to pick a shortcut")
            v.setImageViewBitmap(R.id.icon, Shortcuts.bitmap(com.unicosystem.app.ui.kit.Icon.PLUS, 96))
            val cfg = Intent(c, WidgetConfigActivity::class.java).putExtra(AppWidgetManager.EXTRA_APPWIDGET_ID, widgetId).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            v.setOnClickPendingIntent(R.id.root, PendingIntent.getActivity(c, 9000 + widgetId, cfg, PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT))
            v.setViewVisibility(R.id.status, View.GONE)
            return v
        }
        v.setTextViewText(R.id.name, s.name)
        v.setImageViewBitmap(R.id.icon, Shortcuts.bitmap(s.icon, 96))
        val f = flashes[s.id]?.takeIf { System.currentTimeMillis() - it.second < 6000 }?.first
            ?: if (Shortcuts.runningId == s.id) "Running…" else null
        if (f != null) { v.setTextViewText(R.id.status, f); v.setViewVisibility(R.id.status, View.VISIBLE) } else v.setViewVisibility(R.id.status, View.GONE)
        v.setOnClickPendingIntent(R.id.root, runIntent(c, s.id, 9000 + widgetId))
        return v
    }

    fun grid(c: Context, widgetId: Int, opts: Bundle?): RemoteViews {
        val v = RemoteViews(c.packageName, R.layout.widget_grid)
        // Smart (most used) or Manual (your picks): set in Settings → Widget
        val list = WidgetItems.current()
        val tall = (opts?.getInt(AppWidgetManager.OPTION_APPWIDGET_MIN_HEIGHT) ?: 0) >= 100
        val slots = if (tall) 8 else 4
        v.setViewVisibility(R.id.row2, if (tall) View.VISIBLE else View.GONE)
        v.setViewVisibility(R.id.empty, if (list.isEmpty()) View.VISIBLE else View.GONE)
        v.setViewVisibility(R.id.row1, if (list.isEmpty()) View.GONE else View.VISIBLE)
        if (list.isEmpty()) v.setOnClickPendingIntent(R.id.empty, openApp(c, 9500 + widgetId, "widget"))
        for (k in 0 until 8) {
            val s = list.getOrNull(k)
            if (s == null || k >= slots) { v.setViewVisibility(ids[k], if (k < slots) View.INVISIBLE else View.GONE); continue }
            v.setViewVisibility(ids[k], View.VISIBLE)
            val flash = flashes[s.id]?.takeIf { System.currentTimeMillis() - it.second < 6000 }?.first
            v.setTextViewText(texts[k], when {
                Shortcuts.runningId == s.id -> "Running…"
                flash != null -> flash.take(18)
                else -> s.name
            })
            v.setImageViewBitmap(icons[k], Shortcuts.bitmap(s.icon, 72, if (WidgetItems.linked(s.id)) 0xFFFFFFFF.toInt() else 0x80FFFFFF.toInt()))
            val code = 20_000 + widgetId * 10 + k
            v.setOnClickPendingIntent(ids[k], s.opensApp?.let { openApp(c, code, it) } ?: runIntent(c, s.id, code))
        }
        return v
    }

    fun devices(c: Context, widgetId: Int): RemoteViews {
        val v = RemoteViews(c.packageName, R.layout.widget_devices)
        val list = Pairing.list().sortedWith(compareByDescending<com.unicosystem.app.core.net.PairedDevice> { Hub.link(it.id) != null }.thenBy { it.name.lowercase() })
        v.setViewVisibility(R.id.empty, if (list.isEmpty()) View.VISIBLE else View.GONE)
        for (k in 0 until 4) {
            val d = list.getOrNull(k)
            if (d == null) { v.setViewVisibility(devRows[k], View.GONE); continue }
            v.setViewVisibility(devRows[k], View.VISIBLE)
            val link = Hub.link(d.id)
            val batt = link?.info?.battery?.takeIf { it >= 0 } ?: FindNet.lastBattery(d.id)
            v.setTextViewText(devNames[k], d.name)
            v.setTextColor(devDots[k], when { link == null -> 0xFF5A6488.toInt(); link.viaBluetooth -> Theme.WARN; else -> Theme.GOOD })
            v.setTextViewText(devBatt[k], when {
                batt < 0 -> if (link == null) "offline" else ""
                link?.info?.charging == true -> "⚡ $batt%"
                link == null -> "$batt% · offline"
                else -> "$batt%"
            })
            v.setOnClickPendingIntent(devRows[k], openApp(c, 9700 + widgetId * 4 + k, "devices"))
        }
        v.setTextViewText(R.id.updated, android.text.format.DateFormat.getTimeFormat(c).format(java.util.Date()))
        v.setOnClickPendingIntent(R.id.root, openApp(c, 9690 + widgetId, "devices"))
        return v
    }

    // ---- refreshing ---------------------------------------------------------------------------

    private var lastDevices = 0L

    /** Redraws every UniCosystem widget (after a shortcut changed or ran). */
    fun refreshAll(c: Context) {
        val m = AppWidgetManager.getInstance(c) ?: return
        try {
            for (id in m.getAppWidgetIds(ComponentName(c, ShortcutWidget::class.java))) m.updateAppWidget(id, single(c, id))
            for (id in m.getAppWidgetIds(ComponentName(c, ShortcutsGridWidget::class.java))) m.updateAppWidget(id, grid(c, id, m.getAppWidgetOptions(id)))
        } catch (_: Throwable) {}
        refreshDevices(c, force = true)
    }

    /** Devices widget: on link changes and battery news, at most every 20 s unless [force]. */
    fun refreshDevices(c: Context, force: Boolean = false) {
        val now = System.currentTimeMillis()
        if (!force && now - lastDevices < 20_000) return
        lastDevices = now
        val m = AppWidgetManager.getInstance(c) ?: return
        try { for (id in m.getAppWidgetIds(ComponentName(c, DevicesWidget::class.java))) m.updateAppWidget(id, devices(c, id)) } catch (_: Throwable) {}
    }

    /** A shortcut finished: show its result briefly on its widgets. */
    fun flash(shortcutId: String, msg: String) {
        val c = app ?: return
        flashes[shortcutId] = msg to System.currentTimeMillis()
        Ui.post { refreshAll(c) }
        Ui.postDelayed(6500) { refreshAll(c) }
    }

    /** Asks the launcher to place a widget for [shortcutId] (Android shows its own prompt). */
    fun pin(c: Context, shortcutId: String?): Boolean {
        val m = AppWidgetManager.getInstance(c) ?: return false
        if (!m.isRequestPinAppWidgetSupported) return false
        val provider = ComponentName(c, if (shortcutId == null) DevicesWidget::class.java else ShortcutWidget::class.java)
        val cb = if (shortcutId != null) {
            val i = Intent(c, ShortcutRunReceiver::class.java).setAction(ACTION_PINNED).putExtra("id", shortcutId)
            PendingIntent.getBroadcast(c, 9900, i, PendingIntent.FLAG_MUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)
        } else null
        return try { m.requestPinAppWidget(provider, null, cb) } catch (_: Throwable) { false }
    }

    const val ACTION_PINNED = "com.unicosystem.app.shortcut.PINNED"
}

class ShortcutWidget : AppWidgetProvider() {
    override fun onUpdate(c: Context, m: AppWidgetManager, ids: IntArray) {
        Widgets.init(c)
        for (id in ids) m.updateAppWidget(id, Widgets.single(c, id))
    }
    override fun onDeleted(c: Context, ids: IntArray) { for (id in ids) Prefs.set("widget_sc_$id", "") }
}

class ShortcutsGridWidget : AppWidgetProvider() {
    override fun onUpdate(c: Context, m: AppWidgetManager, ids: IntArray) {
        Widgets.init(c)
        for (id in ids) m.updateAppWidget(id, Widgets.grid(c, id, m.getAppWidgetOptions(id)))
    }
    override fun onAppWidgetOptionsChanged(c: Context, m: AppWidgetManager, id: Int, opts: Bundle?) {
        m.updateAppWidget(id, Widgets.grid(c, id, opts))
    }
    override fun onDeleted(c: Context, ids: IntArray) { for (id in ids) Prefs.set("widget_grid_$id", "") }
}

class DevicesWidget : AppWidgetProvider() {
    override fun onUpdate(c: Context, m: AppWidgetManager, ids: IntArray) {
        Widgets.init(c)
        for (id in ids) m.updateAppWidget(id, Widgets.devices(c, id))
    }
}

/** Widget taps (run a shortcut) and "widget placed" callbacks. Not exported. */
class ShortcutRunReceiver : BroadcastReceiver() {
    override fun onReceive(c: Context, i: Intent) {
        Widgets.init(c)
        val id = i.getStringExtra("id") ?: return
        when (i.action) {
            Widgets.ACTION_RUN -> {
                val pending = goAsync()
                WidgetItems.run(c, id)
                // the run carries on in the app's own process; the receiver only needs to start it
                Ui.postDelayed(300) { try { pending.finish() } catch (_: Throwable) {} }
            }
            Widgets.ACTION_PINNED -> {
                val w = i.getIntExtra(AppWidgetManager.EXTRA_APPWIDGET_ID, -1)
                if (w >= 0) { Widgets.bind(w, id); Widgets.refreshAll(c) }
            }
        }
    }
}

/** Home-screen icons for shortcuts (pinned shortcuts): runs one and closes straight away. */
class ShortcutRunActivity : Activity() {
    override fun onCreate(b: Bundle?) {
        super.onCreate(b)
        Widgets.init(this)
        val id = intent?.getStringExtra("id")
        if (id != null) Shortcuts.run(this, id)
        finish()
        @Suppress("DEPRECATION") overridePendingTransition(0, 0)
    }
}

/** Picks the shortcut(s) a widget shows (when it is placed, or when you change it). */
class WidgetConfigActivity : Activity() {
    private var widgetId = AppWidgetManager.INVALID_APPWIDGET_ID

    override fun onCreate(b: Bundle?) {
        setTheme(R.style.Theme_Uni)
        super.onCreate(b)
        Widgets.init(this)
        widgetId = intent?.getIntExtra(AppWidgetManager.EXTRA_APPWIDGET_ID, AppWidgetManager.INVALID_APPWIDGET_ID) ?: AppWidgetManager.INVALID_APPWIDGET_ID
        setResult(RESULT_CANCELED, Intent().putExtra(AppWidgetManager.EXTRA_APPWIDGET_ID, widgetId))
        if (widgetId == AppWidgetManager.INVALID_APPWIDGET_ID) { finish(); return }
        val m = AppWidgetManager.getInstance(this)
        // only configure widgets that really are ours (this screen is reachable by the launcher)
        if (m.getAppWidgetInfo(widgetId)?.provider?.packageName != packageName) { finish(); return }
        val grid = m.getAppWidgetInfo(widgetId)?.provider?.className == ShortcutsGridWidget::class.java.name
        if (grid) {
            // the shortcut widget is set up in Settings → Widget (Smart or Manual, up to 8)
            setResult(RESULT_OK, Intent().putExtra(AppWidgetManager.EXTRA_APPWIDGET_ID, widgetId))
            Widgets.refreshAll(this)
            startActivity(Intent(this, com.unicosystem.app.ui.MainActivity::class.java).putExtra("open", "widget").addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
            finish()
            return
        }
        val all = Shortcuts.all()

        val root = ScrollView(this)
        root.setBackgroundColor(Theme.BG0)
        val col = vbox(20)
        root.addView(col)
        col.add(heading(if (grid) "Shortcuts on this widget" else "Pick a shortcut"), top = 24, bottom = 6)
        col.add(caption(if (grid) "Tap to add or remove (up to 8, in the order you tap them). None picked: your first 8." else "Tap one. Make your own in UniCosystem → Tools → Shortcuts."), bottom = 14)
        val picked = Widgets.gridIds(widgetId).toMutableList()
        val rows = ArrayList<Pair<GlassRow, String>>()
        fun mark() { for ((r, id) in rows) { val n = picked.indexOf(id); r.subtitleView.text = if (n >= 0) "On the widget · #${n + 1}" else Shortcuts.byId(id)?.summary() ?: "" } }
        if (all.isEmpty()) col.add(caption("No shortcuts yet. Pair a device or make one in the app first."), bottom = 12)
        for (s in all) {
            val r = GlassRow(this, s.icon, s.name, s.summary())
            r.pressable = true
            r.setOnClickListener {
                if (!grid) { Widgets.bind(widgetId, s.id); done(); return@setOnClickListener }
                if (s.id in picked) picked.remove(s.id) else if (picked.size < 8) picked.add(s.id) else Toast.makeText(this, "8 at most", Toast.LENGTH_SHORT).show()
                mark()
            }
            rows.add(r to s.id)
            col.add(r, bottom = 8)
        }
        if (grid) {
            mark()
            col.add(GlassButton(this, "Done", primary = true) { Widgets.bindGrid(widgetId, picked); done() }, top = 8, bottom = 8)
        }
        col.add(GlassButton(this, "Cancel") { finish() }, bottom = 24)
        setContentView(root)
    }

    private fun done() {
        Widgets.refreshAll(this)
        setResult(RESULT_OK, Intent().putExtra(AppWidgetManager.EXTRA_APPWIDGET_ID, widgetId))
        finish()
    }
}
