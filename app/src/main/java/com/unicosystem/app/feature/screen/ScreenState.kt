package com.unicosystem.app.feature.screen

/** Which peer is currently watching us / which peer we are watching. */
object ScreenState {
    @Volatile var hostingPeer: String? = null
    @Volatile var viewingPeer: String? = null
}
