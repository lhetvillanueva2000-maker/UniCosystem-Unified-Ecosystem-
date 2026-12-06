package com.unicosystem.app.ui

import android.app.Activity
import android.content.Intent
import android.graphics.Canvas
import android.graphics.RenderEffect
import android.graphics.Shader
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.view.View
import android.widget.FrameLayout
import android.widget.Toast
import com.unicosystem.app.core.Diag
import com.unicosystem.app.core.Prefs
import com.unicosystem.app.core.Ui
import com.unicosystem.app.core.dp
import com.unicosystem.app.core.dpi
import com.unicosystem.app.core.Metrics
import com.unicosystem.app.core.net.Hub
import com.unicosystem.app.core.net.PeerLink
import com.unicosystem.app.core.net.PendingPair
import com.unicosystem.app.core.shizuku.Priv
import com.unicosystem.app.feature.aod.AodConfig
import com.unicosystem.app.feature.files.FileTransfer
import com.unicosystem.app.R
import com.unicosystem.app.service.EcosystemService
import com.unicosystem.app.ui.kit.AuroraView
import com.unicosystem.app.ui.kit.DockItem
import com.unicosystem.app.ui.kit.DockView
import com.unicosystem.app.ui.kit.GlassButton
import com.unicosystem.app.ui.kit.Icon
import com.unicosystem.app.ui.kit.Insets
import com.unicosystem.app.ui.kit.Page
import com.unicosystem.app.ui.kit.Scaffold
import com.unicosystem.app.ui.kit.SheetLayer
import com.unicosystem.app.ui.kit.Theme
import com.unicosystem.app.ui.kit.Transitions
import com.unicosystem.app.ui.kit.add
import com.unicosystem.app.ui.kit.body
import com.unicosystem.app.ui.kit.caption
import com.unicosystem.app.ui.kit.heading
import com.unicosystem.app.ui.kit.hbox
import com.unicosystem.app.ui.kit.label
import com.unicosystem.app.ui.pages.DevicesPage
import com.unicosystem.app.ui.pages.ControlPage
import com.unicosystem.app.ui.pages.HomePage
import com.unicosystem.app.ui.pages.IslandPage
import com.unicosystem.app.ui.pages.MenuPage
import com.unicosystem.app.ui.pages.SetupPage
import com.unicosystem.app.ui.pages.ToolsPage
import java.io.File

/** Single-activity shell: living background, six tabs in the dock, pushed sub-pages and sheets. */
class MainActivity : Activity(), AppHost {
    companion object {
        @Volatile var visible = false
            private set
        private const val REQ_FILES = 61
        private const val REQ_GIF = 62
        private const val REQ_DOC = 63
        const val TAB_HOME = 0; const val TAB_DEVICES = 1; const val TAB_CONTROL = 2
        const val TAB_TOOLS = 3; const val TAB_ISLAND = 4; const val TAB_MENU = 5
    }

    private lateinit var root: FrameLayout
    private lateinit var contentRoot: FrameLayout
    private lateinit var pageHost: FrameLayout
    private lateinit var dock: DockView
    private lateinit var aurora: AuroraView
    override lateinit var sheets: SheetLayer

    private val tabs = arrayOfNulls<Page>(6)
    private var docCallback: ((List<Uri>) -> Unit)? = null
    private var tab = 0
    private var current: Page? = null
    private val stack = ArrayList<Page>()
    private var pendingFileLink: PeerLink? = null
    private var splash: SplashView? = null

    private val hubListener = object : Hub.Listener {
        override fun onPairPrompt(p: PendingPair) { showPair(p) }
        override fun onPairFinished(name: String, ok: Boolean) {
            if (sheets.isOpen) sheets.dismiss()
            toast(if (ok) "Paired with $name" else "Pairing with $name was cancelled")
        }
    }

    override fun onCreate(b: Bundle?) {
        setTheme(R.style.Theme_Uni)
        super.onCreate(b)
        root = FrameLayout(this)
        root.setBackgroundColor(Theme.BG0)

        contentRoot = FrameLayout(this)
        aurora = AuroraView(this)
        contentRoot.addView(aurora, FrameLayout.LayoutParams(-1, -1))
        pageHost = FrameLayout(this)
        contentRoot.addView(pageHost, FrameLayout.LayoutParams(-1, -1))
        root.addView(contentRoot, FrameLayout.LayoutParams(-1, -1))

        dock = DockView(
            this,
            listOf(DockItem("Home", Icon.HOME), DockItem("Devices", Icon.DEVICES), DockItem("Control", Icon.CONTROL),
                DockItem("Tools", Icon.TOOLS), DockItem("Island", Icon.ISLAND), DockItem("Menu", Icon.MENU)),
            { selectTab(it) }
        )
        dock.backdrop.source = contentRoot
        aurora.frameListeners.add { dock.invalidate() }
        root.addView(dock, FrameLayout.LayoutParams(-2, -2, android.view.Gravity.BOTTOM or android.view.Gravity.CENTER_HORIZONTAL).also { it.setMargins(12.dpi, 0, 12.dpi, 12.dpi) })

        sheets = SheetLayer(this, contentRoot)
        root.addView(sheets, FrameLayout.LayoutParams(-1, -1))
        setContentView(root)
        Edge.apply(this, root) { onInsets() }

        showTab(0, 0)
        Ui.post { startupFlow() }
    }

    private fun startupFlow() {
        Perms_ensureService()
        if (Prefs.animationsOn) {
            val s = SplashView(this) {
                splash?.let { v -> root.removeView(v) }
                splash = null
                revealContent()
                firstRun()
            }
            splash = s
            root.addView(s, FrameLayout.LayoutParams(-1, -1))
            contentRoot.alpha = 0f
            dock.alpha = 0f
        } else firstRun()
    }

    private fun revealContent() {
        contentRoot.animate().alpha(1f).setDuration(420).start()
        dock.translationY = 60f.dp
        dock.animate().alpha(1f).translationY(0f).setDuration(if (Theme.liquid) 700 else 420)
            .setInterpolator(if (Theme.liquid) android.view.animation.OvershootInterpolator(1.1f) else android.view.animation.DecelerateInterpolator(2f)).start()
        if (Build.VERSION.SDK_INT >= 31 && Theme.animated) {
            val anim = android.animation.ValueAnimator.ofFloat(22f, 0f).apply {
                duration = 520
                addUpdateListener { v ->
                    val r = (v.animatedValue as Float).dp
                    contentRoot.setRenderEffect(if (r < 0.5f) null else RenderEffect.createBlurEffect(r, r, Shader.TileMode.CLAMP))
                }
            }
            anim.start()
        }
    }

    private fun firstRun() {
        if (!Prefs.bool("setupShown", false)) {
            Prefs.set("setupShown", true)
            push(SetupPage(this))
        }
    }

    @Suppress("FunctionName")
    private fun Perms_ensureService() {
        if (Prefs.bool("hubEnabled", true) && !EcosystemService.running) EcosystemService.start(this)
    }

    private fun onInsets() {
        (dock.layoutParams as FrameLayout.LayoutParams).let {
            it.bottomMargin = 10.dpi + Insets.bottom
            it.leftMargin = 12.dpi + Insets.left
            it.rightMargin = 12.dpi + Insets.right
        }
        dock.requestLayout()
        (current?.view as? Scaffold)?.applyInsets()
        sheets.onInsetsChanged()
    }

    // ---- navigation --------------------------------------------------------------------------

    private fun makeTab(i: Int): Page {
        val p: Page = when (i) {
            TAB_HOME -> HomePage(this)
            TAB_DEVICES -> DevicesPage(this)
            TAB_CONTROL -> ControlPage(this)
            TAB_TOOLS -> ToolsPage(this)
            TAB_ISLAND -> IslandPage(this)
            else -> MenuPage(this)
        }
        p.host = this
        return p
    }

    private fun showTab(i: Int, dir: Int) {
        val page = tabs[i] ?: makeTab(i).also { tabs[i] = it }
        val old = current
        old?.onHide()
        tab = i
        current = page
        stack.clear()
        page.onShow()
        (page.view as? Scaffold)?.applyInsets()
        dock.select(i)
        Transitions.swap(pageHost, old?.view, page.view, dir)
    }

    override fun selectTab(index: Int) {
        if (index == tab && stack.isEmpty()) { (current?.view as? android.widget.ScrollView)?.smoothScrollTo(0, 0); return }
        val dir = if (index > tab) 1 else -1
        showTab(index, dir)
    }

    override fun push(page: Page) {
        page.host = this
        val old = current
        old?.onHide()
        if (old != null) stack.add(old)
        current = page
        page.onShow()
        (page.view as? Scaffold)?.applyInsets()
        Transitions.swap(pageHost, old?.view, page.view, 1)
    }

    override fun pop() {
        if (stack.isEmpty()) return
        val old = current
        val back = stack.removeAt(stack.size - 1)
        old?.onHide()
        current = back
        back.onShow()
        (back.view as? Scaffold)?.applyInsets()
        if (back.view.parent != null) (back.view.parent as FrameLayout).removeView(back.view)
        Transitions.swap(pageHost, old?.view, back.view, -1)
    }

    @Deprecated("Deprecated in Java")
    override fun onBackPressed() {
        when {
            sheets.isOpen -> sheets.dismiss()
            stack.isNotEmpty() -> pop()
            tab != 0 -> selectTab(0)
            else -> super.onBackPressed()
        }
    }

    // ---- AppHost -----------------------------------------------------------------------------

    override fun toast(msg: String) { Toast.makeText(this, msg, Toast.LENGTH_SHORT).show() }

    override fun pickFiles(link: PeerLink) {
        pendingFileLink = link
        val i = Intent(Intent.ACTION_OPEN_DOCUMENT).addCategory(Intent.CATEGORY_OPENABLE).setType("*/*").putExtra(Intent.EXTRA_ALLOW_MULTIPLE, true)
        startActivityForResult(i, REQ_FILES)
    }

    override fun pickDocument(mime: String, multiple: Boolean, onResult: (List<Uri>) -> Unit) {
        docCallback = onResult
        val i = Intent(Intent.ACTION_OPEN_DOCUMENT).addCategory(Intent.CATEGORY_OPENABLE).setType(mime)
        if (multiple) i.putExtra(Intent.EXTRA_ALLOW_MULTIPLE, true)
        try { startActivityForResult(i, REQ_DOC) } catch (_: Throwable) { docCallback = null; toast("No file picker on this device") }
    }

    override fun restart() {
        Metrics.reload()
        recreate()
    }

    override fun pickGif() {
        val i = Intent(Intent.ACTION_OPEN_DOCUMENT).addCategory(Intent.CATEGORY_OPENABLE).setType("image/*")
        startActivityForResult(i, REQ_GIF)
    }

    @Deprecated("Deprecated in Java")
    override fun onActivityResult(req: Int, res: Int, data: Intent?) {
        super.onActivityResult(req, res, data)
        if (req == REQ_DOC) {
            val cb = docCallback; docCallback = null
            val uris = ArrayList<Uri>()
            if (res == RESULT_OK && data != null) {
                data.clipData?.let { cd -> for (i in 0 until cd.itemCount) uris.add(cd.getItemAt(i).uri) }
                if (uris.isEmpty()) data.data?.let { uris.add(it) }
            }
            cb?.invoke(uris)
            return
        }
        if (res != RESULT_OK || data == null) return
        when (req) {
            REQ_FILES -> {
                val link = pendingFileLink?.let { Hub.link(it.peerId) } ?: return toast("That device is no longer linked")
                val uris = ArrayList<Uri>()
                data.clipData?.let { cd -> for (i in 0 until cd.itemCount) uris.add(cd.getItemAt(i).uri) }
                data.data?.let { uris.add(it) }
                if (uris.isEmpty()) return
                FileTransfer.send(uris.map { FileTransfer.describe(this, it) }, link)
                toast("Sending ${uris.size} file${if (uris.size == 1) "" else "s"} to ${link.peerName}")
            }
            REQ_GIF -> {
                val uri = data.data ?: return
                try {
                    contentResolver.openInputStream(uri)?.use { input ->
                        val out = AodConfig.mediaFile(this)
                        out.outputStream().use { input.copyTo(it) }
                    }
                    Prefs.set("aod_gif_on", true)
                    AodConfig.onMediaChanged?.invoke()
                } catch (t: Throwable) { Diag.err("aod", "gif copy", t); toast("Couldn't read that file") }
            }
        }
    }

    @Deprecated("Deprecated in Java")
    override fun onRequestPermissionsResult(code: Int, perms: Array<out String>, res: IntArray) {
        super.onRequestPermissionsResult(code, perms, res)
        current?.onShow()
    }

    // ---- pairing sheet -----------------------------------------------------------------------

    private fun showPair(p: PendingPair) {
        val s = SheetLayer.body(this)
        s.add(heading(if (p.incoming) "${p.link.peerName} wants to pair" else "Pair with ${p.link.peerName}?"), bottom = 6)
        s.add(body("Check that this code is exactly the same on both devices. If it is not, tap Cancel."), bottom = 18)
        val code = p.code.substring(0, 3) + "  " + p.code.substring(3)
        val tv = label(code, 40f, Theme.TEXT, Theme.light, android.view.Gravity.CENTER)
        tv.letterSpacing = 0.12f
        s.add(tv, bottom = 22, top = 4)
        val row = hbox()
        row.add(GlassButton(this, "Cancel") { p.link.answerPair(false); sheets.dismiss() }, w = 0, weight = 1f, right = 10)
        row.add(GlassButton(this, "It matches", primary = true) { p.link.answerPair(true); toast("Waiting for the other device…") }, w = 0, weight = 1f)
        s.add(row)
        sheets.show(s)
    }

    // ---- lifecycle ---------------------------------------------------------------------------

    override fun onResume() {
        super.onResume()
        visible = true
        Hub.listeners.add(hubListener)
        Priv.reconnect()
        Hub.pendingPair?.let { showPair(it) }
        current?.onShow()
        (current?.view as? Scaffold)?.applyInsets()
    }

    override fun onPause() {
        visible = false
        Hub.listeners.remove(hubListener)
        current?.onHide()
        super.onPause()
    }
}
