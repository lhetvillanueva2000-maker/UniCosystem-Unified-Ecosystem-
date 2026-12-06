package com.unicosystem.app.feature.island

import android.app.PendingIntent
import android.graphics.Bitmap

enum class CardKind { CALL, ECO, MEDIA, CHARGING, NOTIF, BLUETOOTH, TEST, TIMER, PROGRESS, SLIDER, SHORTCUTS }

class Shortcut(val pkg: String, val label: String, val icon: Bitmap?)

/** One thing the island can show. Higher [priority] wins the collapsed slot. */
class IslandCard(
    val id: String,
    val kind: CardKind,
    val priority: Int,
    var title: String,
    var subtitle: String = "",
    var icon: Bitmap? = null,
    var art: Bitmap? = null,
    /** 0..1 progress, negative = none */
    var progress: Float = -1f,
    var playing: Boolean = false,
    /** Wall clock when the card expires, 0 = stays until removed by its source. */
    var expiresAt: Long = 0L,
    var startedAt: Long = 0L,
    var pkg: String = "",
    var intent: PendingIntent? = null,
    var onTap: (() -> Unit)? = null,
    var ringing: Boolean = false,
    var number: Int = 0,
    /** TIMER: wall-clock end. */
    var endAt: Long = 0L,
    /** SLIDER: "volume" or "brightness"; value 0..1. */
    var slider: String = "",
    var value: Float = 0f,
    var shortcuts: List<Shortcut> = emptyList(),
    /** Colour picked from the art / icon, used when the cover colour is "From content". 0 = none. */
    var tint: Int = 0,
    /** CALL relayed from another device: its peer id (answer / hang up go there). */
    var remotePeer: String = ""
)

object CardPriority {
    const val CALL = 100
    const val SLIDER = 95
    const val SHORTCUTS = 94
    const val ECO = 80
    const val TIMER = 70
    const val MEDIA = 60
    const val CHARGING = 50
    const val PROGRESS = 45
    const val BLUETOOTH = 40
    const val NOTIF = 30
}
