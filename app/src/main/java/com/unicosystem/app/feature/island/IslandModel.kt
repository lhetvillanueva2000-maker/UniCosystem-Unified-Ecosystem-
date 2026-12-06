package com.unicosystem.app.feature.island

import android.graphics.Bitmap
import android.app.PendingIntent

enum class CardKind { CALL, ECO, MEDIA, CHARGING, NOTIF, BLUETOOTH, TEST }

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
    var number: Int = 0
)

object CardPriority {
    const val CALL = 100
    const val ECO = 80
    const val MEDIA = 60
    const val CHARGING = 50
    const val BLUETOOTH = 40
    const val NOTIF = 30
}
