package com.unicosystem.app.feature.shortcuts

import android.app.PendingIntent
import android.app.StatusBarManager
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.graphics.drawable.Icon
import android.os.Build
import android.service.quicksettings.Tile
import android.service.quicksettings.TileService
import com.unicosystem.app.R
import com.unicosystem.app.core.Prefs
import com.unicosystem.app.core.Ui

/**
 * Quick-panel tiles: four slots ("Shortcut 1" … "Shortcut 4") you add from the quick panel's edit
 * screen, each running the shortcut you put in it. An empty slot opens UniCosystem to pick one.
 */
object Tiles {
    const val SLOTS = 4

    fun get(slot: Int): String = Prefs.str("tile_slot_$slot", "")

    fun set(c: Context, slot: Int, shortcutId: String) {
        Prefs.set("tile_slot_$slot", shortcutId)
        refresh(c, slot)
    }

    fun component(c: Context, slot: Int): ComponentName = ComponentName(c, when (slot) {
        1 -> ShortcutTile1::class.java
        2 -> ShortcutTile2::class.java
        3 -> ShortcutTile3::class.java
        else -> ShortcutTile4::class.java
    })

    fun refresh(c: Context, slot: Int) { try { TileService.requestListeningState(c, component(c, slot)) } catch (_: Throwable) {} }
    fun refreshAll(c: Context) { for (s in 1..SLOTS) refresh(c, s) }

    /** The slot [shortcutId] is in, or 0. */
    fun slotOf(shortcutId: String): Int = (1..SLOTS).firstOrNull { get(it) == shortcutId } ?: 0

    /**
     * Puts [shortcutId] in [slot] and, on Android 13+, asks to add that tile to the quick panel
     * (Android shows its own "Add tile?" prompt). [done] gets a line for a toast.
     */
    fun add(c: Context, slot: Int, shortcutId: String, done: (String) -> Unit) {
        set(c, slot, shortcutId)
        val name = Shortcuts.byId(shortcutId)?.name ?: "Shortcut"
        if (Build.VERSION.SDK_INT < 33) { done("In slot $slot. Now open the quick panel, tap ✎ (edit) and drag \"$name\" in"); return }
        try {
            val sbm = c.getSystemService(StatusBarManager::class.java)
            sbm.requestAddTileService(component(c, slot), name, Icon.createWithBitmap(Shortcuts.bitmap(Shortcuts.byId(shortcutId)?.icon ?: com.unicosystem.app.ui.kit.Icon.BOLT, 96)),
                { r -> r.run() }) { result ->
                Ui.post {
                    done(when (result) {
                        StatusBarManager.TILE_ADD_REQUEST_RESULT_TILE_ADDED -> "\"$name\" is in your quick panel"
                        StatusBarManager.TILE_ADD_REQUEST_RESULT_TILE_ALREADY_ADDED -> "Slot $slot is already in your quick panel; it now runs \"$name\""
                        else -> "In slot $slot. You can add it from the quick panel's edit screen"
                    })
                }
            }
        } catch (_: Throwable) { done("In slot $slot. Add \"Shortcut $slot\" from the quick panel's edit screen") }
    }
}

/** One quick-panel tile slot. */
abstract class ShortcutTileBase(private val slot: Int) : TileService() {
    override fun onStartListening() { draw(null) }

    private fun draw(status: String?) {
        val t = qsTile ?: return
        val s = Shortcuts.byId(Tiles.get(slot))
        if (s == null) {
            t.label = "Shortcut $slot"
            if (Build.VERSION.SDK_INT >= 29) t.subtitle = "Tap to pick"
            t.icon = Icon.createWithResource(this, R.drawable.ic_tile)
            t.state = Tile.STATE_INACTIVE
        } else {
            t.label = s.name
            if (Build.VERSION.SDK_INT >= 29) t.subtitle = status ?: "UniCosystem"
            t.icon = Icon.createWithBitmap(Shortcuts.bitmap(s.icon, 96))
            t.state = if (status != null && Shortcuts.runningId == s.id) Tile.STATE_ACTIVE else Tile.STATE_INACTIVE
        }
        t.updateTile()
    }

    override fun onClick() {
        Widgets.init(this)
        val s = Shortcuts.byId(Tiles.get(slot))
        if (s == null) { openApp(); return }
        draw("Running…")
        Shortcuts.run(this, s) { msg ->
            draw(msg)
            Ui.postDelayed(4000) { draw(null) }
        }
    }

    @android.annotation.SuppressLint("StartActivityAndCollapseDeprecated") // the Intent form is only used below Android 14
    private fun openApp() {
        val i = Intent(this, com.unicosystem.app.ui.MainActivity::class.java).putExtra("open", "shortcuts").addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        if (Build.VERSION.SDK_INT >= 34) startActivityAndCollapse(PendingIntent.getActivity(this, 8800 + slot, i, PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT))
        else @Suppress("DEPRECATION") startActivityAndCollapse(i)
    }
}

class ShortcutTile1 : ShortcutTileBase(1)
class ShortcutTile2 : ShortcutTileBase(2)
class ShortcutTile3 : ShortcutTileBase(3)
class ShortcutTile4 : ShortcutTileBase(4)
