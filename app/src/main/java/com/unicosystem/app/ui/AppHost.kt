package com.unicosystem.app.ui

import android.net.Uri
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
    /** Opens the system file picker for [mime] and hands back what the user chose (empty if nothing). */
    fun pickDocument(mime: String, multiple: Boolean = false, onResult: (List<Uri>) -> Unit)
    /** Opens the system "save as" picker (Google Drive is one of its places) and hands back the chosen file. */
    fun createDocument(name: String, mime: String, onResult: (Uri?) -> Unit)
    fun toast(msg: String)
    fun selectTab(index: Int)
    /** Rebuilds the whole UI (after the interface size changes). */
    fun restart()
}
