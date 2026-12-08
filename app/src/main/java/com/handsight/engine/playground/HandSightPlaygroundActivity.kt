package com.handsight.engine.playground

import android.Manifest
import android.annotation.SuppressLint
import android.content.pm.PackageManager
import android.graphics.Color
import android.graphics.Typeface
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.view.Gravity
import android.view.HapticFeedbackConstants
import android.view.View
import android.view.ViewGroup
import android.view.WindowManager
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.SeekBar
import android.widget.Switch
import android.widget.TextView
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.activity.result.contract.ActivityResultContracts
import com.handsight.engine.HandSightEngine
import com.handsight.engine.core.AiDelegate
import com.handsight.engine.core.CameraFacing
import com.handsight.engine.core.FitMode
import com.handsight.engine.core.GestureEvent
import com.handsight.engine.core.HandPose
import com.handsight.engine.core.HandSightConfig
import com.handsight.engine.core.HandSightListener
import com.handsight.engine.core.HandState
import com.handsight.engine.core.Handedness
import com.handsight.engine.core.MotionGesture
import com.handsight.engine.core.QualityMode
import com.handsight.engine.core.ViewMode
import com.handsight.engine.ui.HandSightView

/**
 * HandSight testing ground: live camera with the enhanced view, skeleton, gesture cards, motion-gesture feed,
 * track-lock metric, "what the AI sees" preview, and every engine setting (saved between launches).
 * Launch it like any Activity: startActivity(Intent(this, HandSightPlaygroundActivity::class.java))
 */
class HandSightPlaygroundActivity : ComponentActivity(), HandSightListener {

    private val cfg = HandSightConfig()
    private lateinit var engine: HandSightEngine
    private lateinit var handView: HandSightView
    private val ui = Handler(Looper.getMainLooper())
    private val d by lazy { resources.displayMetrics.density }
    private var started = false

    private lateinit var chipCam: TextView
    private lateinit var chipPerf: TextView
    private lateinit var chipScene: TextView
    private lateinit var chipExp: TextView
    private lateinit var lockRing: LockRingView
    private lateinit var lockSub: TextView
    private lateinit var cardRow: LinearLayout
    private val cards = ArrayList<GestureCardView>()
    private lateinit var feed: LinearLayout
    private lateinit var flash: TextView
    private lateinit var twoHand: TextView
    private lateinit var pip: ImageView
    private lateinit var hudTop: LinearLayout
    private lateinit var bottom: LinearLayout
    private lateinit var panel: FrameLayout
    private lateinit var panelContent: LinearLayout
    private lateinit var tabs: List<TextView>
    private var tab = 0
    private var diagText: TextView? = null
    private var aiView = false
    private lateinit var btnView: TextView
    private lateinit var btnBoost: TextView
    private lateinit var btnZoom: TextView
    @Volatile private var lastHands: List<HandState> = emptyList()
    private val seen = HashMap<String, Int>()
    private val gestureCells = HashMap<String, TextView>()
    private val cameraPermission = registerForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
        if (granted) startEngine()
        else cards.firstOrNull()?.showHint("Camera permission needed", "Allow camera access for this app", "in Settings, then reopen this screen")
    }

    // ================================================================== lifecycle

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        @Suppress("DEPRECATION")
        window.decorView.systemUiVisibility = View.SYSTEM_UI_FLAG_LAYOUT_STABLE or View.SYSTEM_UI_FLAG_LAYOUT_FULLSCREEN
        @Suppress("DEPRECATION")
        window.statusBarColor = Color.TRANSPARENT
        loadPrefs()
        engine = HandSightEngine(this, cfg)
        engine.listener = this
        setContentView(buildUi())
        engine.attachView(handView)
        if (checkSelfPermission(Manifest.permission.CAMERA) == PackageManager.PERMISSION_GRANTED) startEngine()
        else cameraPermission.launch(Manifest.permission.CAMERA)
    }

    private fun startEngine() {
        if (started) return
        started = true
        engine.start(this)
        ui.post(hudTick)
    }

    override fun onDestroy() {
        ui.removeCallbacksAndMessages(null)
        savePrefs()
        engine.release()
        super.onDestroy()
    }

    // ================================================================== engine callbacks (main thread)

    override fun onHands(hands: List<HandState>) { lastHands = hands }

    override fun onPoseChanged(hand: HandState, previous: HandPose) {
        if (hand.pose == HandPose.NONE) return
        bump(hand.pose.name)
    }

    override fun onGesture(event: GestureEvent) {
        val g = event.gesture
        bump(g.name)
        val side = when (event.handedness) { Handedness.RIGHT -> "R"; Handedness.LEFT -> "L"; else -> "2H" }
        val row = TextView(this).apply {
            text = "${g.emoji}  ${g.label}   $side"; setTextColor(Ui.TXT); textSize = 13f
            background = Ui.bg(context, Ui.PANEL2, 12f); setPadding(dp(10), dp(6), dp(10), dp(6))
            alpha = 0f; translationX = dp(30).toFloat()
        }
        feed.addView(row, 0, LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply { bottomMargin = dp(6); gravity = Gravity.END })
        row.animate().alpha(1f).translationX(0f).setDuration(220).start()
        row.postDelayed({ row.animate().alpha(0f).setDuration(600).withEndAction { feed.removeView(row) }.start() }, 2600)
        while (feed.childCount > 5) feed.removeViewAt(feed.childCount - 1)
        flash.text = "${g.emoji} ${g.label}"
        flash.animate().cancel()
        flash.alpha = 0f; flash.scaleX = 0.7f; flash.scaleY = 0.7f; flash.translationY = 0f
        flash.animate().alpha(1f).scaleX(1.05f).scaleY(1.05f).setDuration(140).withEndAction {
            flash.animate().alpha(0f).scaleX(1f).scaleY(1f).translationY(-dp(30).toFloat()).setStartDelay(500).setDuration(300).start()
        }.start()
        handView.performHapticFeedback(HapticFeedbackConstants.VIRTUAL_KEY)
    }

    override fun onMessage(message: String, isError: Boolean) {
        Toast.makeText(this, message, if (isError) Toast.LENGTH_LONG else Toast.LENGTH_SHORT).show()
    }

    private fun bump(key: String) {
        seen[key] = (seen[key] ?: 0) + 1
        gestureCells[key]?.let { cell ->
            cell.text = cellText(key)
            cell.background = Ui.bg(this, 0x293EF0FF, 12f, 0x8C3EF0FF.toInt())
            cell.postDelayed({ cell.background = Ui.bg(this, 0x09FFFFFF, 12f) }, 700)
        }
    }

    // ================================================================== HUD loop (10 Hz)

    private val hudTick = object : Runnable {
        override fun run() {
            updateHud()
            ui.postDelayed(this, 100)
        }
    }

    @SuppressLint("SetTextI18n")
    private fun updateHud() {
        val s = engine.status()
        chipCam.text = "● ${if (s.facingFront) "Front" else "Back"} ${if (s.frameHeight > 0) minOf(s.frameWidth, s.frameHeight).toString() + "p" else ""}"
        chipCam.setTextColor(if (s.cameraFps > 0) Ui.OK else Ui.BAD)
        chipPerf.text = "${s.screenFps.toInt()} fps · cam ${s.cameraFps.toInt()} · AI ${if (s.aiFps > 0) s.aiFps.toInt().toString() else "…"}"
        chipScene.text = "${s.scene.emoji} ${s.scene.label}"
        chipExp.text = if (cfg.enhance) "EV ${"%+.1f".format(s.softwareEv)}${s.hardwareComp?.let { " · cam %+.1f".format(it) } ?: ""}${if (s.handLuma != null) " · hand-lock" else ""}" else "AI boost off"
        lockRing.value = s.trackLock
        lockSub.text = "Track lock\ndrops ${s.drops} · saved ${s.rescued}"
        val hands = lastHands.sortedBy { it.palmX }.take(2)
        if (hands.isEmpty()) {
            cards[0].visibility = View.VISIBLE; cards[1].visibility = View.GONE
            cards[0].showHint("Show your hand", if (s.message != null) s.message else if (s.aiFps == 0f) "Starting the hand AI…" else if (s.searching) "Searching · ${s.profile}" else "Hold a hand up to the camera", "${s.scene.emoji} ${s.scene.tip}")
        } else for (i in 0..1) {
            if (i < hands.size) { cards[i].visibility = View.VISIBLE; cards[i].showHand(hands[i]) } else cards[i].visibility = View.GONE
        }
        val z = engine.twoHandZoom
        twoHand.visibility = if (z != null) View.VISIBLE else View.GONE
        if (z != null) twoHand.text = "🔎 Two-hand zoom ×${"%.2f".format(z)}"
        if (aiView) engine.debugBitmap()?.let { pip.setImageBitmap(it) }
        if (panel.visibility == View.VISIBLE && tab == 2) diagText?.text = diagnostics()
    }

    private fun diagnostics(): String {
        val s = engine.status()
        return buildString {
            appendLine("TRACKING QUALITY")
            appendLine("Track lock            ${s.trackLock?.let { "%.1f%%".format(it * 100) } ?: "—"}")
            appendLine("Dropouts / saved      ${s.drops} / ${s.rescued}")
            appendLine("Ghost detections      ${s.ghosts}")
            appendLine("Longest lock          ${"%.1f".format(s.longestLockSec)} s")
            appendLine("Screen / cam / AI     ${s.screenFps.toInt()} / ${s.cameraFps.toInt()} / ${"%.1f".format(s.aiFps)} fps")
            appendLine("Inference / latency   ${"%.1f".format(s.inferenceMs)} / ${"%.0f".format(s.latencyMs)} ms · ${s.delegate}")
            appendLine("Detector input        ${s.detectorWidth}×${s.detectorHeight} · crop ${"%.2f".format(s.cropZoom)}×")
            appendLine("Profile               ${s.profile}${if (s.searching) " (searching)" else ""}")
            appendLine("Thresholds d/p/t      ${s.thresholds}")
            appendLine("Quality               ${s.qualityLevel}")
            appendLine()
            appendLine("EXPOSURE BRAIN")
            appendLine("Scene                 ${s.scene.emoji} ${s.scene.label}")
            appendLine("Hand luma / mean      ${s.handLuma?.let { "%.2f".format(it) } ?: "—"} / ${"%.2f".format(s.sceneMean)}")
            appendLine("Clipped highlights    ${"%.1f".format(s.clipped * 100)}%")
            appendLine("Software EV / needed  ${"%+.2f".format(s.softwareEv)} / ${"%+.2f".format(s.neededEv)}")
            appendLine("Camera hardware       ${s.hardwareDesc}")
            appendLine()
            appendLine("CAMERA")
            appendLine("Facing                ${if (s.facingFront) "front (mirrored)" else "back"}")
            appendLine("Stream                ${s.frameWidth}×${s.frameHeight}")
            appendLine("Renderer              ${s.renderer}")
            s.message?.let { appendLine(); appendLine("⚠ $it") }
            appendLine()
            append("Test: hold one hand still for 10 s, then move it fast and in and out of shadow. Track lock above 95% with few drops = solid tracking.")
        }
    }

    // ================================================================== UI construction

    private fun dp(v: Int) = (v * d).toInt()
    private fun chip(): TextView = TextView(this).apply {
        setTextColor(Ui.TXT); textSize = 12f; typeface = Typeface.DEFAULT_BOLD; setSingleLine()
        background = Ui.bg(context, Ui.PANEL, 999f); setPadding(dp(9), dp(5), dp(9), dp(5))
    }
    private fun barButton(icon: String, label: String, on: Boolean = false, click: () -> Unit) = TextView(this).apply {
        text = "$icon\n$label"; gravity = Gravity.CENTER; textSize = 10.5f; setTextColor(if (on) Ui.ACC else Ui.MUT)
        setPadding(dp(8), dp(6), dp(8), dp(6)); minWidth = dp(58); setOnClickListener { click() }
    }

    private fun buildUi(): View {
        val root = FrameLayout(this).apply { setBackgroundColor(Ui.BG) }
        handView = HandSightView(this)
        root.addView(handView, FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT))

        // ---- top HUD
        hudTop = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL; setPadding(dp(10), dp(10), dp(10), 0) }
        val chips = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        val row1 = LinearLayout(this); val row2 = LinearLayout(this)
        chipCam = chip(); chipPerf = chip(); chipScene = chip(); chipExp = chip()
        row1.addView(chipCam); row1.addView(chipPerf, LinearLayout.LayoutParams(-2, -2).apply { leftMargin = dp(6) })
        row2.addView(chipScene); row2.addView(chipExp, LinearLayout.LayoutParams(-2, -2).apply { leftMargin = dp(6) })
        chips.addView(row1); chips.addView(row2, LinearLayout.LayoutParams(-2, -2).apply { topMargin = dp(6) })
        hudTop.addView(chips, LinearLayout.LayoutParams(0, -2, 1f))
        val lock = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL; background = Ui.bg(context, Ui.PANEL, 16f); setPadding(dp(6), dp(6), dp(10), dp(6)) }
        lockRing = LockRingView(this)
        lockSub = TextView(this).apply { setTextColor(Ui.MUT); textSize = 11f }
        lock.addView(lockRing, LinearLayout.LayoutParams(dp(40), dp(40)))
        lock.addView(lockSub, LinearLayout.LayoutParams(-2, -2).apply { leftMargin = dp(8) })
        hudTop.addView(lock, LinearLayout.LayoutParams(-2, -2))
        root.addView(hudTop, FrameLayout.LayoutParams(-1, -2, Gravity.TOP))

        // ---- AI view PiP
        pip = ImageView(this).apply { visibility = View.GONE; scaleType = ImageView.ScaleType.FIT_CENTER; background = Ui.bg(context, Color.BLACK, 12f, 0x803EF0FF.toInt()); setPadding(dp(2), dp(2), dp(2), dp(2)) }
        root.addView(pip, FrameLayout.LayoutParams(dp(130), dp(170), Gravity.TOP or Gravity.END).apply { topMargin = dp(100); rightMargin = dp(10) })

        // ---- event feed + flash + two-hand
        feed = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; gravity = Gravity.END }
        root.addView(feed, FrameLayout.LayoutParams(-2, -2, Gravity.TOP or Gravity.END).apply { topMargin = dp(280); rightMargin = dp(10) })
        flash = TextView(this).apply { setTextColor(Color.WHITE); textSize = 34f; typeface = Typeface.DEFAULT_BOLD; alpha = 0f; setShadowLayer(18f, 0f, 4f, 0xB3000000.toInt()) }
        root.addView(flash, FrameLayout.LayoutParams(-2, -2, Gravity.CENTER).apply { bottomMargin = dp(160) })
        twoHand = TextView(this).apply { setTextColor(Ui.TXT); textSize = 14f; typeface = Typeface.DEFAULT_BOLD; background = Ui.bg(context, Ui.PANEL2, 999f); setPadding(dp(12), dp(6), dp(12), dp(6)); visibility = View.GONE }
        root.addView(twoHand, FrameLayout.LayoutParams(-2, -2, Gravity.BOTTOM or Gravity.CENTER_HORIZONTAL).apply { bottomMargin = dp(220) })

        // ---- bottom: cards + bar
        bottom = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setPadding(dp(10), 0, dp(10), dp(12)) }
        cardRow = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
        for (i in 0..1) {
            val c = GestureCardView(this)
            cards.add(c)
            cardRow.addView(c, LinearLayout.LayoutParams(0, -2, 1f).apply { if (i == 1) leftMargin = dp(8) })
        }
        cards[0].showHint("Show your hand", "Starting the camera…", "")
        cards[1].visibility = View.GONE
        bottom.addView(cardRow)
        val bar = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER; background = Ui.bg(context, Ui.PANEL, 22f); setPadding(dp(6), dp(4), dp(6), dp(4)) }
        bar.addView(barButton("⟲", "Camera") { engine.switchCamera() })
        btnView = barButton("◐", viewLabel()) { cycleView() }; bar.addView(btnView)
        btnBoost = barButton("✦", "AI Boost", cfg.enhance) { cfg.enhance = !cfg.enhance; applyEffect(Effect.AI); refreshBar(); toast(if (cfg.enhance) "AI Boost on" else "AI Boost off (raw camera feed to the AI)") }; bar.addView(btnBoost)
        btnZoom = barButton("⌖", "Smart zoom", cfg.smartZoom) { cfg.smartZoom = !cfg.smartZoom; refreshBar(); toast(if (cfg.smartZoom) "Smart zoom on" else "Smart zoom off") }; bar.addView(btnZoom)
        bar.addView(barButton("⚙", "Settings") { showPanel(true) })
        bottom.addView(bar, LinearLayout.LayoutParams(-2, -2).apply { gravity = Gravity.CENTER_HORIZONTAL; topMargin = dp(8) })
        root.addView(bottom, FrameLayout.LayoutParams(-1, -2, Gravity.BOTTOM))

        // ---- settings panel
        panel = FrameLayout(this).apply { visibility = View.GONE }
        val scrim = View(this).apply { setBackgroundColor(0x73000000); setOnClickListener { showPanel(false) } }
        panel.addView(scrim, FrameLayout.LayoutParams(-1, -1))
        val sheet = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; background = Ui.bg(context, 0xFF0C111A.toInt(), 22f); isClickable = true }
        val grab = View(this).apply { background = Ui.bg(context, 0x2EFFFFFF, 3f, 0) }
        sheet.addView(grab, LinearLayout.LayoutParams(dp(42), dp(5)).apply { gravity = Gravity.CENTER_HORIZONTAL; topMargin = dp(8); bottomMargin = dp(6) })
        val tabRow = LinearLayout(this).apply { setPadding(dp(14), dp(4), dp(14), dp(10)) }
        tabs = listOf("Settings", "Gestures", "Diagnostics").mapIndexed { i, t ->
            TextView(this).apply { text = t; gravity = Gravity.CENTER; textSize = 14f; typeface = Typeface.DEFAULT_BOLD; setPadding(0, dp(9), 0, dp(9)); setOnClickListener { tab = i; renderPanel() } }
                .also { tabRow.addView(it, LinearLayout.LayoutParams(0, -2, 1f).apply { if (i > 0) leftMargin = dp(4) }) }
        }
        sheet.addView(tabRow)
        val scroll = ScrollView(this)
        panelContent = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setPadding(dp(14), 0, dp(14), dp(24)) }
        scroll.addView(panelContent)
        sheet.addView(scroll, LinearLayout.LayoutParams(-1, 0, 1f))
        panel.addView(sheet, FrameLayout.LayoutParams(-1, (resources.displayMetrics.heightPixels * 0.82f).toInt(), Gravity.BOTTOM))
        root.addView(panel, FrameLayout.LayoutParams(-1, -1))

        root.setOnApplyWindowInsetsListener { _, insets ->
            @Suppress("DEPRECATION") val top = insets.systemWindowInsetTop
            @Suppress("DEPRECATION") val bot = insets.systemWindowInsetBottom
            hudTop.setPadding(dp(10), dp(10) + top, dp(10), 0)
            bottom.setPadding(dp(10), 0, dp(10), dp(12) + bot)
            sheet.setPadding(0, 0, 0, bot)
            insets
        }
        return root
    }

    private fun toast(s: String) = Toast.makeText(this, s, Toast.LENGTH_SHORT).show()

    private fun viewLabel() = when { aiView -> "AI view"; cfg.viewMode == ViewMode.SPLIT -> "Split A/B"; cfg.viewMode == ViewMode.RAW -> "Raw"; else -> "Enhanced" }

    private fun cycleView() {
        when {
            aiView -> { aiView = false; cfg.viewMode = ViewMode.ENHANCED }
            cfg.viewMode == ViewMode.ENHANCED -> cfg.viewMode = ViewMode.SPLIT
            cfg.viewMode == ViewMode.SPLIT -> cfg.viewMode = ViewMode.RAW
            else -> { cfg.viewMode = ViewMode.ENHANCED; aiView = true }
        }
        engine.setDebugBitmapEnabled(aiView)
        pip.visibility = if (aiView) View.VISIBLE else View.GONE
        refreshBar(); toast("View: ${viewLabel()}")
    }

    private fun refreshBar() {
        btnView.text = "◐\n${viewLabel()}"
        btnBoost.setTextColor(if (cfg.enhance) Ui.ACC else Ui.MUT)
        btnZoom.setTextColor(if (cfg.smartZoom) Ui.ACC else Ui.MUT)
    }

    private fun showPanel(on: Boolean) { panel.visibility = if (on) View.VISIBLE else View.GONE; if (on) renderPanel() }

    // ================================================================== settings schema

    private enum class Effect { NONE, CAMERA, AI, LAYOUT }
    private sealed class Row(val key: String) {
        class Sec(val title: String) : Row("")
        class Tog(key: String, val title: String, val desc: String?, val get: () -> Boolean, val set: (Boolean) -> Unit, val fx: Effect = Effect.NONE) : Row(key)
        class Rng(key: String, val title: String, val desc: String?, val min: Float, val max: Float, val step: Float, val fmt: (Float) -> String, val get: () -> Float, val set: (Float) -> Unit, val fx: Effect = Effect.NONE) : Row(key)
        class Seg(key: String, val title: String, val desc: String?, val opts: List<Pair<String, String>>, val get: () -> String, val set: (String) -> Unit, val fx: Effect = Effect.NONE) : Row(key)
    }
    private val pct: (Float) -> String = { "${(it * 100).toInt()}%" }

    private val schema: List<Row> by lazy {
        listOf(
            Row.Sec("AI exposure & look"),
            Row.Tog("enhance", "AI Boost", "GPU enhancement pipeline that feeds the tracker", { cfg.enhance }, { cfg.enhance = it }, Effect.AI),
            Row.Tog("handPriority", "Hand-priority exposure", "Meters exposure on your skin instead of the whole scene", { cfg.handPriority }, { cfg.handPriority = it }),
            Row.Rng("exposureStrength", "Exposure correction", null, 0f, 1f, 0.05f, pct, { cfg.exposureStrength }, { cfg.exposureStrength = it }),
            Row.Rng("backgroundTame", "Background tame", "Darkens and calms everything around your hands", 0f, 1f, 0.05f, pct, { cfg.backgroundTame }, { cfg.backgroundTame = it }),
            Row.Rng("localToneMapping", "Local tone mapping (view)", "Lifts shadows, holds back bright windows. The AI input uses its own tuned profile.", 0f, 0.85f, 0.05f, pct, { cfg.localToneMapping }, { cfg.localToneMapping = it }),
            Row.Tog("denoiseView", "Low-light denoise (view)", "The AI input is always denoised when needed", { cfg.denoiseView }, { cfg.denoiseView = it }),
            Row.Tog("hardwareExposure", "Camera hardware control", "Exposure compensation + metering point on your hand", { cfg.hardwareExposure }, { cfg.hardwareExposure = it }, Effect.AI),
            Row.Sec("Tracking"),
            Row.Seg("numHands", "Max hands", "1 is faster: the model skips searching for a second hand", listOf("1" to "1", "2" to "2"), { cfg.numHands.toString() }, { cfg.numHands = it.toInt() }, Effect.AI),
            Row.Seg("aiDelegate", "AI processor", "GPU is usually fastest. Try CPU if the view stutters.", listOf("GPU" to "GPU", "CPU" to "CPU"), { cfg.aiDelegate.name }, { cfg.aiDelegate = AiDelegate.valueOf(it) }, Effect.AI),
            Row.Rng("sensitivity", "Detection sensitivity", "Higher = grabs hands sooner and holds on longer", 0f, 1f, 0.05f, pct, { cfg.sensitivity }, { cfg.sensitivity = it }, Effect.AI),
            Row.Tog("autoTune", "Adaptive sensitivity", "Auto-adjusts thresholds from dropouts and ghost hands", { cfg.autoTune }, { cfg.autoTune = it }),
            Row.Rng("holdMs", "Track hold (prediction)", "Keeps a hand alive through brief AI misses", 0f, 600f, 20f, { "${it.toInt()} ms" }, { cfg.holdMs.toFloat() }, { cfg.holdMs = it.toInt() }),
            Row.Rng("smoothing", "Smoothing", "One Euro filter: steady at rest, fast in motion", 0f, 1f, 0.05f, pct, { cfg.smoothing }, { cfg.smoothing = it }),
            Row.Tog("smartZoom", "Smart zoom", "More pixels for far-away hands + zoomed search tiles", { cfg.smartZoom }, { cfg.smartZoom = it }),
            Row.Tog("rescueSearch", "Rescue search", "When nothing is found, cycles exposure profiles and crops", { cfg.rescueSearch }, { cfg.rescueSearch = it }),
            Row.Tog("swapHandedness", "Swap Left/Right labels", "If your hands are labelled the wrong way round", { cfg.swapHandedness }, { cfg.swapHandedness = it }),
            Row.Sec("Camera & performance"),
            Row.Seg("facing", "Camera", null, listOf("FRONT" to "Front", "BACK" to "Back"), { cfg.facing.name }, { cfg.facing = CameraFacing.valueOf(it) }, Effect.CAMERA),
            Row.Seg("resolution", "Resolution", null, listOf("640" to "480p", "1280" to "720p", "1920" to "1080p"), { cfg.resolution.toString() }, { cfg.resolution = it.toInt() }, Effect.CAMERA),
            Row.Seg("targetFps", "Camera FPS", "Uses the fastest range the camera offers up to this", listOf("30" to "30", "60" to "60", "120" to "Max"), { cfg.targetFps.toString() }, { cfg.targetFps = it.toInt() }, Effect.CAMERA),
            Row.Seg("quality", "Performance", "Auto lowers internal resolution if the phone struggles", listOf("AUTO" to "Auto", "QUALITY" to "Quality", "SPEED" to "Speed"), { cfg.quality.name }, { cfg.quality = QualityMode.valueOf(it) }, Effect.AI),
            Row.Seg("fit", "Framing", null, listOf("CONTAIN" to "Fit", "COVER" to "Fill"), { cfg.fit.name }, { cfg.fit = FitMode.valueOf(it) }, Effect.LAYOUT),
            Row.Sec("Overlay"),
            Row.Tog("showSkeleton", "Hand skeleton", null, { cfg.showSkeleton }, { cfg.showSkeleton = it }),
            Row.Tog("showLabels", "Gesture labels on hands", null, { cfg.showLabels }, { cfg.showLabels = it }),
            Row.Tog("debugOverlay", "Debug overlay", "AI crop, search profile, background mask", { cfg.debugOverlay }, { cfg.debugOverlay = it })
        )
    }

    private fun applyEffect(fx: Effect) {
        when (fx) {
            Effect.CAMERA -> engine.applyConfig(cameraChanged = true)
            Effect.AI -> engine.applyConfig()
            Effect.LAYOUT -> handView.requestLayout()
            Effect.NONE -> {}
        }
        savePrefs()
    }

    private fun renderPanel() {
        tabs.forEachIndexed { i, t ->
            t.setTextColor(if (i == tab) Ui.ACC else Ui.MUT)
            t.background = if (i == tab) Ui.bg(this, 0x1F3EF0FF, 12f, 0x593EF0FF) else Ui.bg(this, Color.TRANSPARENT, 12f)
        }
        panelContent.removeAllViews(); gestureCells.clear(); diagText = null
        when (tab) {
            0 -> { schema.forEach { panelContent.addView(rowView(it)) }; panelContent.addView(resetRow()) }
            1 -> renderGestures()
            else -> {
                diagText = TextView(this).apply { setTextColor(Ui.TXT); textSize = 12f; typeface = Typeface.MONOSPACE; setTextIsSelectable(true); background = Ui.bg(context, 0x09FFFFFF, 14f); setPadding(dp(12), dp(10), dp(12), dp(10)) }
                diagText!!.text = diagnostics()
                panelContent.addView(diagText)
            }
        }
    }

    private fun titleBlock(title: String, desc: String?): LinearLayout = LinearLayout(this).apply {
        orientation = LinearLayout.VERTICAL
        addView(TextView(context).apply { text = title; setTextColor(Ui.TXT); textSize = 14f; typeface = Typeface.DEFAULT_BOLD })
        if (desc != null) addView(TextView(context).apply { text = desc; setTextColor(Ui.MUT); textSize = 11.5f })
    }

    private fun card(): LinearLayout = LinearLayout(this).apply {
        background = Ui.bg(context, 0x09FFFFFF, 14f); setPadding(dp(12), dp(11), dp(12), dp(11))
        layoutParams = LinearLayout.LayoutParams(-1, -2).apply { bottomMargin = dp(6) }
    }

    private fun rowView(r: Row): View = when (r) {
        is Row.Sec -> TextView(this).apply {
            text = r.title.uppercase(); setTextColor(Ui.MUT); textSize = 11f; typeface = Typeface.DEFAULT_BOLD; letterSpacing = 0.1f
            setPadding(dp(2), dp(14), dp(2), dp(6))
        }
        is Row.Tog -> card().apply {
            orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL
            addView(titleBlock(r.title, r.desc), LinearLayout.LayoutParams(0, -2, 1f))
            @Suppress("UseSwitchCompatOrMaterialCode")
            val sw = Switch(context).apply { isChecked = r.get(); setOnCheckedChangeListener { _, v -> r.set(v); applyEffect(r.fx); refreshBar() } }
            addView(sw)
        }
        is Row.Rng -> card().apply {
            orientation = LinearLayout.VERTICAL
            val head = LinearLayout(context).apply { gravity = Gravity.CENTER_VERTICAL }
            val value = TextView(context).apply { setTextColor(Ui.ACC); textSize = 12f; text = r.fmt(r.get()) }
            head.addView(titleBlock(r.title, r.desc), LinearLayout.LayoutParams(0, -2, 1f)); head.addView(value)
            addView(head)
            val steps = ((r.max - r.min) / r.step).toInt()
            addView(SeekBar(context).apply {
                max = steps; progress = ((r.get() - r.min) / r.step).toInt().coerceIn(0, steps)
                setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
                    override fun onProgressChanged(sb: SeekBar, p: Int, fromUser: Boolean) { if (!fromUser) return; val v = r.min + p * r.step; r.set(v); value.text = r.fmt(v) }
                    override fun onStartTrackingTouch(sb: SeekBar) {}
                    override fun onStopTrackingTouch(sb: SeekBar) { applyEffect(r.fx) }
                })
            }, LinearLayout.LayoutParams(-1, dp(32)))
        }
        is Row.Seg -> card().apply {
            orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL
            addView(titleBlock(r.title, r.desc), LinearLayout.LayoutParams(0, -2, 1f))
            val seg = LinearLayout(context)
            val btns = ArrayList<TextView>()
            fun paint() = btns.forEachIndexed { i, b -> val on = r.opts[i].first == r.get(); b.setTextColor(if (on) Ui.ACC else Ui.MUT); b.background = Ui.bg(context, if (on) 0x243EF0FF else Color.TRANSPARENT, 10f, if (on) 0x663EF0FF else Ui.LINE) }
            r.opts.forEach { (v, label) ->
                val b = TextView(context).apply { text = label; textSize = 13f; typeface = Typeface.DEFAULT_BOLD; gravity = Gravity.CENTER; minWidth = dp(44); setPadding(dp(10), dp(7), dp(10), dp(7)); setOnClickListener { r.set(v); paint(); applyEffect(r.fx) } }
                btns.add(b); seg.addView(b, LinearLayout.LayoutParams(-2, -2).apply { leftMargin = dp(4) })
            }
            paint(); addView(seg)
        }
    }

    private fun resetRow(): View = LinearLayout(this).apply {
        setPadding(0, dp(10), 0, 0)
        fun btn(t: String, f: () -> Unit) = TextView(context).apply { text = t; gravity = Gravity.CENTER; setTextColor(Ui.TXT); typeface = Typeface.DEFAULT_BOLD; background = Ui.bg(context, 0x0DFFFFFF, 12f); setPadding(0, dp(11), 0, dp(11)); setOnClickListener { f() } }
        addView(btn("Reset stats") { engine.resetStats(); seen.clear(); toast("Stats reset") }, LinearLayout.LayoutParams(0, -2, 1f))
        addView(btn("Reset settings") { cfg.copyFrom(HandSightConfig()); aiView = false; pip.visibility = View.GONE; engine.setDebugBitmapEnabled(false); engine.applyConfig(cameraChanged = true); handView.requestLayout(); refreshBar(); savePrefs(); renderPanel() }, LinearLayout.LayoutParams(0, -2, 1f).apply { leftMargin = dp(8) })
    }

    private fun cellText(key: String): String {
        val pose = HandPose.values().firstOrNull { it.name == key }
        val g = MotionGesture.values().firstOrNull { it.name == key }
        val emoji = pose?.emoji ?: g?.emoji ?: ""; val label = pose?.label ?: g?.label ?: key
        return "$emoji  $label\nseen ×${seen[key] ?: 0}"
    }

    private fun renderGestures() {
        fun section(t: String) = panelContent.addView(rowView(Row.Sec(t)))
        fun grid(keys: List<String>) {
            keys.chunked(2).forEach { pair ->
                val row = LinearLayout(this)
                pair.forEachIndexed { i, k ->
                    val cell = TextView(this).apply { text = cellText(k); setTextColor(Ui.TXT); textSize = 12.5f; background = Ui.bg(context, 0x09FFFFFF, 12f); setPadding(dp(10), dp(9), dp(10), dp(9)) }
                    gestureCells[k] = cell
                    row.addView(cell, LinearLayout.LayoutParams(0, -2, 1f).apply { if (i == 1) leftMargin = dp(6) })
                }
                if (pair.size == 1) row.addView(View(this), LinearLayout.LayoutParams(0, 1, 1f).apply { leftMargin = dp(6) })
                panelContent.addView(row, LinearLayout.LayoutParams(-1, -2).apply { bottomMargin = dp(6) })
            }
        }
        section("Hand poses (live)"); grid(HandPose.values().filter { it != HandPose.NONE }.map { it.name })
        section("Motion gestures (events)"); grid(MotionGesture.values().map { it.name })
        panelContent.addView(TextView(this).apply {
            setTextColor(Ui.MUT); textSize = 12f; setPadding(dp(2), dp(8), dp(2), 0)
            text = "Swipe: quick move across ~20% of the screen. Wave: open palm side to side 2+ times. Pinch tap: touch thumb and index briefly. Grab: open palm → fist. Two-hand zoom: pinch with both hands, then move them apart or together."
        })
    }

    // ================================================================== persistence

    private fun loadPrefs() {
        val p = getSharedPreferences(PREFS, MODE_PRIVATE)
        for (r in schema) runCatching {
            when (r) {
                is Row.Tog -> if (p.contains(r.key)) r.set(p.getBoolean(r.key, r.get()))
                is Row.Rng -> if (p.contains(r.key)) r.set(p.getFloat(r.key, r.get()))
                is Row.Seg -> p.getString(r.key, null)?.let { v -> if (r.opts.any { it.first == v }) r.set(v) }
                is Row.Sec -> {}
            }
            Unit
        }
    }

    private fun savePrefs() {
        val e = getSharedPreferences(PREFS, MODE_PRIVATE).edit()
        for (r in schema) when (r) {
            is Row.Tog -> e.putBoolean(r.key, r.get())
            is Row.Rng -> e.putFloat(r.key, r.get())
            is Row.Seg -> e.putString(r.key, r.get())
            is Row.Sec -> {}
        }
        e.apply()
    }

    @Deprecated("Deprecated in Java")
    override fun onBackPressed() {
        if (panel.visibility == View.VISIBLE) showPanel(false) else @Suppress("DEPRECATION") super.onBackPressed()
    }

    companion object {
        private const val PREFS = "handsight_playground"
    }
}
