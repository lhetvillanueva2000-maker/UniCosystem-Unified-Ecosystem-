package com.unicosystem.app.feature.island

import android.app.PendingIntent
import android.graphics.Bitmap

enum class CardKind {
    CALL, ECO, MEDIA, CHARGING, NOTIF, BLUETOOTH, TEST, TIMER, PROGRESS, SLIDER, SHORTCUTS,
    // v2.1 island engine
    NAV, TORCH, RINGER, UNLOCK, CHRONO,
    // v2.2: a linked device's battery is low
    BATTERY
}

/** A button taken from the source notification (Dismiss, Snooze, Reply, Answer...). */
class CardAction(val label: String, val intent: PendingIntent?)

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
    var remotePeer: String = "",
    /** Up to three buttons from the source notification, shown when the card is expanded. */
    var actions: List<CardAction> = emptyList(),
    /** A third line (navigation ETA, the app's name...). */
    var extra: String = "",
    /** CHRONO: 1 = counts down to [endAt], 2 = counts up from [endAt]. */
    var chrono: Int = 0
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
    const val UNLOCK = 92
    const val RINGER = 90
    const val CHRONO = 68
    const val NAV = 65
    const val TORCH = 55
    const val ALARM = 98
    const val BATTERY = 52
}
