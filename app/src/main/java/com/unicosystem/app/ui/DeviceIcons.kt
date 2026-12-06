package com.unicosystem.app.ui

import android.content.Context
import com.unicosystem.app.core.net.PeerInfo
import com.unicosystem.app.ui.kit.Icon

object DeviceIcons {
    /** Tablets are closer to square than phones. */
    fun iconFor(info: PeerInfo): Icon {
        if (info.width <= 0 || info.height <= 0) return Icon.PHONE
        val ratio = minOf(info.width, info.height).toFloat() / maxOf(info.width, info.height)
        return if (ratio > 0.62f || minOf(info.width, info.height) >= 1400) Icon.TABLET else Icon.PHONE
    }

    /** This device: smallest width of 600 dp or more counts as a tablet. */
    fun isTablet(ctx: Context): Boolean = ctx.resources.configuration.smallestScreenWidthDp >= 600
}
