package com.unicosystem.app.ui

import com.unicosystem.app.core.net.PeerLink
import com.unicosystem.app.ui.kit.Page
import com.unicosystem.app.ui.kit.SheetLayer

/** What pages can ask of the activity that hosts them. */
interface AppHost {
    val sheets: SheetLayer
    fun push(page: Page)
    fun pop()
    fun pickFiles(link: PeerLink)
    fun pickGif()
    fun toast(msg: String)
    fun selectTab(index: Int)
}
