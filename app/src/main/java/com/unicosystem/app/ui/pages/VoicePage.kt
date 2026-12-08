package com.unicosystem.app.ui.pages

import android.Manifest
import android.animation.ValueAnimator
import android.app.Activity
import android.content.Context
import android.content.pm.PackageManager
import android.graphics.Canvas
import android.graphics.DashPathEffect
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RectF
import android.os.SystemClock
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.view.animation.LinearInterpolator
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.TextView
import com.unicosystem.app.core.Ui
import com.unicosystem.app.core.dp
import com.unicosystem.app.core.dpi
import com.unicosystem.app.feature.remote.Features
import com.unicosystem.app.feature.voice.MicListener
import com.unicosystem.app.feature.voice.VoiceCommand
import com.unicosystem.app.feature.voice.VoiceFeatures
import com.unicosystem.app.feature.voice.VoiceGestures
import com.unicosystem.app.feature.voice.VoiceService
import com.unicosystem.app.feature.voice.VoiceWake
import com.unicosystem.app.ui.kit.ChipRow
import com.unicosystem.app.ui.kit.GlassButton
import com.unicosystem.app.ui.kit.GlassField
import com.unicosystem.app.ui.kit.GlassPanel
import com.unicosystem.app.ui.kit.GlassProgress
import com.unicosystem.app.ui.kit.GlassRow
import com.unicosystem.app.ui.kit.Icon
import com.unicosystem.app.ui.kit.IconView
import com.unicosystem.app.ui.kit.Page
import com.unicosystem.app.ui.kit.Scaffold
import com.unicosystem.app.ui.kit.Theme
import com.unicosystem.app.ui.kit.add
import kotlin.math.max
import kotlin.math.min

private fun Context.micGranted() = checkSelfPermission(Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED

/** Voice gestures: say your wake phrase, then a phrase you chose, and a movement you drew plays on the screen. */
class VoicePage(ctx: Context) : Page(ctx) {
    private val scaffold = Scaffold(ctx, "Voice gestures", "Say your wake phrase, then a command: a touch movement you drew plays on the screen", back = { host.pop() })
    override val view: View get() = scaffold
    private val box = vbox()
    private var live = false
    private val svcListener: () -> Unit = { if (live) rebuild() }
    private var testMic: MicListener? = null

    init { scaffold.content.add(box) }

    override fun onShow() { live = true; VoiceService.listeners.add(svcListener); rebuild() }
    override fun onHide() { live = false; VoiceService.listeners.remove(svcListener); testMic?.stop(); testMic = null }

    private fun rebuild() {
        box.removeAllViews()
        val st = Features.status(ctx, "voice_gestures")
        val card = GlassPanel(ctx).apply { cornerDp = 22f; tint = Theme.accent }
        val cc = vbox(); cc.setPadding(16.dpi, 14.dpi, 16.dpi, 14.dpi)
        cc.add(label(st.support.label, 13f, st.support.color, Theme.medium))
        cc.add(caption(st.reason), top = 4)
        if (!ctx.micGranted()) cc.add(GlassButton(ctx, "Allow the microphone", primary = true) { (ctx as? Activity)?.requestPermissions(arrayOf(Manifest.permission.RECORD_AUDIO), 72) }, top = 10)
        if (!VoiceGestures.canPlay()) cc.add(GlassButton(ctx, "Turn on the accessibility service") { com.unicosystem.app.core.Perms.openAccessibility(ctx) }, top = 8)
        card.addView(cc, FrameLayout.LayoutParams(-1, -2))
        box.add(card, bottom = 16)

        // wake phrase (required)
        box.add(sectionLabel("Wake phrase"), bottom = 8)
        val w = VoiceWake.get(ctx)
        val ready = VoiceWake.ready(ctx)
        val wsub = when {
            w.retrain -> "Record it again: the voice engine was improved"
            !ready -> "Required. Voice gestures only run after you say it"
            else -> "${w.samples.size} recording${if (w.samples.size == 1) "" else "s"} · ${VoiceWake.negatives(ctx).size} words to ignore" +
                if (!VoiceWake.readyForListening(ctx)) " · record 3 for Keep listening" else ""
        }
        val wr = GlassRow(ctx, Icon.MIC, if (w.phrase.isBlank()) (if (w.samples.isEmpty()) "Set up your wake phrase" else "(recorded wake phrase)") else "“${w.phrase}”", wsub)
        wr.pressable = true
        wr.setOnClickListener { host.push(WakePage(ctx)) }
        box.add(wr, bottom = 6)
        box.add(caption("Say it first, wait for the chime, then say the command. With the speech recogniser you can say both in one go: “${w.phrase.ifBlank { "hey uni" }} scroll down”."), bottom = 16)

        // test words
        box.add(sectionLabel("Test words"), bottom = 8)
        val tp = GlassPanel(ctx).apply { cornerDp = 22f }
        val tc = vbox(); tc.setPadding(16.dpi, 14.dpi, 16.dpi, 14.dpi)
        val heard = body("Say something to see what the phone hears and which voice gesture it would run. Nothing is played while testing.")
        val level = GlassProgress(ctx)
        tc.add(heard, bottom = 10)
        tc.add(level, bottom = 10)
        val tr = hbox()
        tr.add(GlassButton(ctx, "Say something", primary = true) { testRecognizer(heard, level) }, w = 0, weight = 1f, right = 8)
        tr.add(GlassButton(ctx, "Test samples") { testSamples(heard, level) }, w = 0, weight = 1f)
        tc.add(tr)
        tp.addView(tc, FrameLayout.LayoutParams(-1, -2))
        box.add(tp, bottom = 16)

        // listening
        box.add(sectionLabel("Listening"), bottom = 8)
        box.add(ctx.switchRow(Icon.MIC, "Keep listening while the screen is on", "Listens for your wake phrase (your recordings only) · costs some battery", VoiceService.running) { on ->
            if (on && !ctx.micGranted()) { host.toast("Allow the microphone first"); rebuild(); return@switchRow }
            if (on && !VoiceWake.readyForListening(ctx)) { host.toast("Record your wake phrase 3 times first"); rebuild(); return@switchRow }
            if (on) VoiceService.start(ctx) else VoiceService.stop(ctx)
        }, bottom = 8)
        box.add(ctx.sliderRow("Sensitivity", 70f, 140f, VoiceGestures.sensitivity * 100f, 5f, { v -> when { v < 90 -> "Strict"; v > 115 -> "Lenient"; else -> "Normal" } }) {
            VoiceGestures.sensitivity = it / 100f
        }, bottom = 8)
        box.add(caption("Other ways to start listening once: the 'Listen for a voice gesture' action in Air gestures, or 'Listen now' in the notification."), bottom = 18)

        // voice commands that act on other devices live in Settings
        val rv = GlassRow(ctx, Icon.DEVICES, "Voice commands for other devices", "“Ring my tablet”, “pause my TV”… (${com.unicosystem.app.feature.voice.RemoteVoice.all(ctx).size} set up)", IconView(ctx, Icon.CHEVRON, Theme.TEXT3, 18f))
        rv.pressable = true
        rv.setOnClickListener { host.push(SettingsPage(ctx, SettingsPage.TAB_VOICE)) }
        box.add(rv, bottom = 18)

        // commands
        box.add(sectionLabel("Your voice gestures"), bottom = 8)
        val cmds = VoiceGestures.all(ctx)
        if (cmds.isEmpty()) box.add(caption("None yet."), bottom = 8)
        for (c in cmds) {
            val sub = buildString {
                append(if (c.isTap) "Tap" else "Movement %.1f s".format(c.durationMs / 1000f / c.speed))
                append(" · ${c.samples.size} sample${if (c.samples.size == 1) "" else "s"}")
                if (c.retrain) append(" · record samples again")
                if (!c.enabled) append(" · off")
            }
            val r = GlassRow(ctx, Icon.WAVE, if (c.phrase.isBlank()) "(samples only)" else "“${c.phrase}”", sub, PathThumb(ctx, c))
            r.pressable = true
            r.setOnClickListener { host.push(VoiceEditPage(ctx, c)) }
            box.add(r, bottom = 8)
        }
        box.add(GlassButton(ctx, "New voice gesture", primary = true) { host.push(VoiceEditPage(ctx, null)) }, top = 4)
    }

    private fun testRecognizer(out: TextView, level: GlassProgress) {
        if (!ctx.micGranted()) { host.toast("Allow the microphone first"); return }
        if (!VoiceGestures.recognizerAvailable(ctx)) { testSamples(out, level); return }
        out.text = "Get ready…"
        VoiceGestures.recognize(ctx, onReady = { out.text = "Listening… speak now" }, onLevel = { level.progress = it }) { heard, why ->
            level.progress = 0f
            if (heard.isEmpty()) { out.text = why ?: "Didn't catch that"; return@recognize }
            val wake = VoiceWake.phrase(ctx)
            val (found, rest) = VoiceWake.splitText(heard, wake)
            val said = rest.filter { it.isNotBlank() }
            val m = if (said.isNotEmpty()) VoiceGestures.matchText(ctx, said) else null
            out.text = "Heard: “${heard[0]}”" + (if (heard.size > 1) "\nAlso maybe: " + heard.drop(1).take(2).joinToString(" / ") { "“$it”" } else "") +
                "\n" + when {
                    wake.isBlank() -> "Set up a typed wake phrase to use the recogniser"
                    !found -> "No wake phrase, so nothing would run (say “$wake” first)"
                    said.isEmpty() -> "Wake phrase heard. The command would come after the chime"
                    m != null -> "Wake phrase heard. Would run “${m.cmd.phrase}” (${(m.score * 100).toInt()}% match)"
                    else -> "Wake phrase heard, but no voice gesture matches “${said[0]}”"
                }
        }
    }

    private fun testSamples(out: TextView, level: GlassProgress) {
        if (!ctx.micGranted()) { host.toast("Allow the microphone first"); return }
        testMic?.stop()
        out.text = "Listening… say a phrase (samples only)"
        var got = false
        val m = MicListener(once = true, onLevel = { v -> Ui.post { level.progress = v } }, onUtterance = { pcm ->
            got = true
            val f = VoiceFeatures.mfcc(pcm)
            val best = VoiceGestures.all(ctx).filter { it.samples.isNotEmpty() }.map { c -> c to (c.samples.minOfOrNull { VoiceFeatures.dtw(f, it) } ?: Float.MAX_VALUE) }.minByOrNull { it.second }
            val match = VoiceGestures.matchAudio(ctx, f)
            val isWake = VoiceWake.matches(ctx, f)
            Ui.post {
                level.progress = 0f
                out.text = "Heard %.1f s of speech.\n".format(pcm.size / 16000f) + when {
                    isWake -> "That's your wake phrase: the chime would sound now"
                    match != null -> "Would run “${match.cmd.phrase.ifBlank { "samples-only gesture" }}”"
                    best == null -> "No samples recorded yet"
                    else -> "No match. Closest: “${best.first.phrase}” (distance %.1f, needs under %.1f)".format(best.second, best.first.threshold * VoiceGestures.sensitivity)
                }
            }
        })
        if (!m.start()) { out.text = "The microphone is busy"; return }
        testMic = m
        Ui.main.postDelayed({ if (!got && testMic === m) { m.stop(); out.text = "Didn't hear anything"; level.progress = 0f } }, 6000)
    }
}

/** Small preview of a voice gesture's movement, used in the list. */
private class PathThumb(ctx: Context, private val c: VoiceCommand) : View(ctx) {
    private val p = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE; strokeWidth = 2f.dp; color = Theme.accent; strokeCap = Paint.Cap.ROUND }
    private val f = Paint(Paint.ANTI_ALIAS_FLAG)
    private val frame = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE; strokeWidth = 1f.dp; color = Theme.withAlpha(Theme.WHITE, 0.25f) }
    override fun onMeasure(w: Int, h: Int) = setMeasuredDimension(28.dpi, 46.dpi)
    override fun onDraw(cv: Canvas) {
        val w = width.toFloat(); val h = height.toFloat()
        cv.drawRoundRect(1f, 1f, w - 1, h - 1, 5f.dp, 5f.dp, frame)
        val a = c.path
        if (a.size < 3) return
        val path = Path()
        path.moveTo(a[0] * w, a[1] * h)
        var i = 3
        while (i + 2 < a.size) { path.lineTo(a[i] * w, a[i + 1] * h); i += 3 }
        cv.drawPath(path, p)
        f.color = 0xFF4ADE9A.toInt(); cv.drawCircle(a[0] * w, a[1] * h, 2.5f.dp, f)
        f.color = 0xFFFF6B7A.toInt(); cv.drawCircle(a[a.size - 3] * w, a[a.size - 2] * h, 2.5f.dp, f)
    }
}

/** Make or change one voice gesture: phrase, samples, drawn movement. */
class VoiceEditPage(ctx: Context, existing: VoiceCommand?) : Page(ctx) {
    private val cmd = existing?.let { VoiceCommand.fromJson(it.toJson()) } ?: VoiceCommand()
    private val isNew = existing == null
    private val scaffold = Scaffold(ctx, if (isNew) "New voice gesture" else "Voice gesture", null, back = { host.pop() })
    override val view: View get() = scaffold
    private var mic: MicListener? = null
    private val sampleBox = hbox()
    private val sampleStatus = caption("")
    private val level = GlassProgress(ctx)
    private val canvas = PathCanvas(ctx)
    private val moveInfo = caption("")

    init { build() }

    override fun onHide() { mic?.stop(); mic = null; canvas.stopPreview() }

    private fun build() {
        val c = scaffold.content
        // 1. phrase
        c.add(sectionLabel("1 · Trigger phrase"), bottom = 8)
        val field = GlassField(ctx, "e.g. “scroll down”", cmd.phrase)
        c.add(field, bottom = 8)
        field.edit.addTextChangedListener(object : android.text.TextWatcher {
            override fun afterTextChanged(s: android.text.Editable?) { cmd.phrase = s?.toString()?.trim() ?: "" }
            override fun beforeTextChanged(s: CharSequence?, a: Int, b: Int, d: Int) {}
            override fun onTextChanged(s: CharSequence?, a: Int, b: Int, d: Int) {}
        })
        if (VoiceGestures.recognizerAvailable(ctx)) {
            c.add(GlassButton(ctx, "Say it to fill in") {
                if (!ctx.micGranted()) { (ctx as? Activity)?.requestPermissions(arrayOf(Manifest.permission.RECORD_AUDIO), 72); return@GlassButton }
                host.toast("Listening…")
                VoiceGestures.recognize(ctx, onLevel = { level.progress = it }) { heard, why ->
                    level.progress = 0f
                    if (heard.isNotEmpty()) field.edit.setText(heard[0].lowercase()) else host.toast(why ?: "Didn't catch that")
                }
            }, bottom = 6)
            c.add(caption("Recognised with the phone's speech recogniser${if (VoiceGestures.onDeviceAvailable(ctx)) " (on this device, works offline)" else " (may need the internet on some phones)"}."), bottom = 18)
        } else c.add(caption("This device has no speech recogniser, so record at least 2 samples below."), bottom = 18)

        // 2. samples
        c.add(sectionLabel("2 · Record samples"), bottom = 8)
        c.add(caption("Say the phrase 3 times, the way you will say it later (normal speed, normal voice). Samples work fully offline and are needed for 'Keep listening'. More samples = fewer mistakes."), bottom = 8)
        c.add(sampleBox, bottom = 8)
        c.add(level, bottom = 6)
        c.add(sampleStatus, bottom = 18)
        drawSamples()

        // 3. movement
        c.add(sectionLabel("3 · Draw the movement"), bottom = 8)
        c.add(caption("The box is your screen. Draw with one finger: where you touch down is the start (green), where you lift is the end (red). A quick touch is a tap."), bottom = 10)
        canvas.points = cmd.path
        canvas.onChanged = { cmd.path = canvas.points; showMoveInfo() }
        val cp = GlassPanel(ctx).apply { cornerDp = 22f; density = 0.6f }
        val wrap = FrameLayout(ctx); wrap.setPadding(10.dpi, 10.dpi, 10.dpi, 10.dpi)
        wrap.addView(canvas, FrameLayout.LayoutParams(-2, -2, Gravity.CENTER))
        cp.addView(wrap, FrameLayout.LayoutParams(-1, -2))
        c.add(cp, bottom = 8)
        c.add(moveInfo, bottom = 8)
        val speeds = listOf(0.5f to "Slower", 1f to "As drawn", 2f to "Faster")
        c.add(ChipRow(ctx, speeds.map { it.second }, speeds.indexOfFirst { it.first == cmd.speed }.let { if (it < 0) 1 else it }) { i -> cmd.speed = speeds[i].first; showMoveInfo() }, bottom = 8)
        val mr = hbox()
        mr.add(GlassButton(ctx, "Preview") { canvas.preview(cmd.speed) }, w = 0, weight = 1f, right = 6)
        mr.add(GlassButton(ctx, "Clear") { canvas.points = FloatArray(0); cmd.path = canvas.points; showMoveInfo() }, w = 0, weight = 1f, right = 6)
        mr.add(GlassButton(ctx, "Try it") { tryIt() }, w = 0, weight = 1f)
        c.add(mr, bottom = 18)
        showMoveInfo()

        // 4. save
        c.add(ctx.switchRow(Icon.CHECK, "On", null, cmd.enabled) { cmd.enabled = it }, bottom = 10)
        c.add(GlassButton(ctx, "Save", primary = true) { save() }, bottom = 8)
        if (!isNew) c.add(GlassButton(ctx, "Delete") { VoiceGestures.delete(ctx, cmd.id); host.toast("Deleted"); host.pop() })
    }

    private fun showMoveInfo() {
        moveInfo.text = when {
            cmd.path.isEmpty() -> "No movement yet"
            cmd.isTap -> "A tap"
            else -> "A movement of %.1f s (%d points)".format(cmd.durationMs / 1000f / cmd.speed, cmd.path.size / 3)
        }
    }

    private fun drawSamples() {
        sampleBox.removeAllViews()
        for (i in 0 until 3) {
            val has = i < cmd.samples.size
            val p = GlassPanel(ctx).apply { cornerDp = 18f; pressable = true; if (has) tint = Theme.accent }
            val col = vbox(); col.gravity = Gravity.CENTER; col.setPadding(6.dpi, 10.dpi, 6.dpi, 10.dpi)
            col.add(IconView(ctx, if (has) Icon.CHECK else Icon.MIC, Theme.TEXT, 20f), w = 26.dpi, h = 26.dpi)
            col.add(label(if (has) "Sample ${i + 1}" else "Record", 12f, Theme.TEXT2, Theme.regular, Gravity.CENTER), top = 4)
            p.addView(col, FrameLayout.LayoutParams(-1, -2))
            p.setOnClickListener { record(i) }
            sampleBox.add(p, w = 0, weight = 1f, right = if (i < 2) 8 else 0)
        }
        cmd.calibrate()
        sampleStatus.text = when (cmd.samples.size) {
            0 -> "No samples yet."
            1 -> "1 sample. Record one more so it can be matched without the recogniser."
            else -> "${cmd.samples.size} samples. Tap one to record it again."
        } + if (cmd.retrain) "\nThe voice engine was improved: record the samples again." else ""
    }

    private fun record(slot: Int) {
        if (!ctx.micGranted()) { (ctx as? Activity)?.requestPermissions(arrayOf(Manifest.permission.RECORD_AUDIO), 72); return }
        mic?.stop()
        sampleStatus.text = "Listening… say the phrase now"
        var got = false
        val m = MicListener(once = true, onLevel = { v -> Ui.post { level.progress = v } }, onUtterance = { pcm ->
            got = true
            val f = VoiceFeatures.mfcc(pcm)
            Ui.post {
                level.progress = 0f
                if (f.size < 8) { sampleStatus.text = "Too short, try again"; return@post }
                if (slot < cmd.samples.size) cmd.samples[slot] = f else cmd.samples.add(f)
                drawSamples()
            }
        })
        if (!m.start()) { sampleStatus.text = "The microphone is busy"; return }
        mic = m
        Ui.main.postDelayed({ if (!got && mic === m) { m.stop(); sampleStatus.text = "Didn't hear anything. Speak a little louder."; level.progress = 0f } }, 6000)
    }

    private fun tryIt() {
        if (cmd.path.isEmpty()) { host.toast("Draw a movement first"); return }
        if (!VoiceGestures.canPlay()) { host.toast("Turn on the accessibility service (or Shizuku) first"); return }
        host.toast("Playing in 3 s — switch to the app you want")
        Ui.main.postDelayed({ VoiceGestures.play(ctx, cmd) }, 3000)
    }

    private fun save() {
        if (cmd.path.isEmpty()) { host.toast("Draw a movement first"); return }
        if (cmd.phrase.isBlank() && cmd.samples.size < 2) { host.toast("Type a phrase or record 2 samples"); return }
        if (!VoiceGestures.recognizerAvailable(ctx) && cmd.samples.size < 2) { host.toast("This device has no speech recogniser: record 2 samples"); return }
        cmd.calibrate()
        VoiceGestures.save(ctx, cmd)
        host.toast("Saved")
        host.pop()
    }
}

/** A box shaped like this screen to draw a movement in; shows start / end markers. */
class PathCanvas(ctx: Context) : View(ctx) {
    var points: FloatArray = FloatArray(0)
        set(v) { field = v; invalidate() }
    var onChanged: (() -> Unit)? = null

    private val screen = ctx.resources.displayMetrics.let { max(it.widthPixels, 1).toFloat() / max(it.heightPixels, 1) }
    private val bg = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Theme.withAlpha(0xFF000000.toInt(), 0.35f) }
    private val grid = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Theme.withAlpha(Theme.WHITE, 0.08f); strokeWidth = 1f.dp; pathEffect = DashPathEffect(floatArrayOf(4f.dp, 4f.dp), 0f) }
    private val stroke = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE; strokeWidth = 4f.dp; strokeCap = Paint.Cap.ROUND; strokeJoin = Paint.Join.ROUND }
    private val dot = Paint(Paint.ANTI_ALIAS_FLAG)
    private val text = Paint(Paint.ANTI_ALIAS_FLAG).apply { textSize = 11f.dp; color = Theme.WHITE; typeface = Theme.medium }
    private val chrome = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Theme.withAlpha(Theme.WHITE, 0.3f) }
    private val rect = RectF()
    private val path = Path()
    private var rec = ArrayList<Float>()
    private var t0 = 0L
    private var previewT = -1f
    private var anim: ValueAnimator? = null

    override fun onMeasure(wSpec: Int, hSpec: Int) {
        val maxW = MeasureSpec.getSize(wSpec).let { if (it == 0) 300.dpi else it }
        val maxH = (resources.displayMetrics.heightPixels * 0.5f).toInt()
        var w = maxW; var h = (w / screen).toInt()
        if (h > maxH) { h = maxH; w = (h * screen).toInt() }
        setMeasuredDimension(w, h)
    }

    override fun onDraw(c: Canvas) {
        val w = width.toFloat(); val h = height.toFloat()
        rect.set(0f, 0f, w, h)
        c.drawRoundRect(rect, 16f.dp, 16f.dp, bg)
        for (i in 1..2) c.drawLine(w * i / 3, 0f, w * i / 3, h, grid)
        for (i in 1..5) c.drawLine(0f, h * i / 6, w, h * i / 6, grid)
        c.drawRoundRect(w / 2 - 14f.dp, 7f.dp, w / 2 + 14f.dp, 11f.dp, 2f.dp, 2f.dp, chrome) // camera
        c.drawRoundRect(w / 2 - 22f.dp, h - 9f.dp, w / 2 + 22f.dp, h - 6f.dp, 2f.dp, 2f.dp, chrome) // nav pill
        val a = points
        if (a.size < 3) {
            text.color = Theme.TEXT3; text.textAlign = Paint.Align.CENTER
            c.drawText("Draw here", w / 2, h / 2, text)
            return
        }
        stroke.shader = android.graphics.LinearGradient(a[0] * w, a[1] * h, a[a.size - 3] * w, a[a.size - 2] * h, 0xFF4ADE9A.toInt(), Theme.accent, android.graphics.Shader.TileMode.CLAMP)
        path.reset(); path.moveTo(a[0] * w, a[1] * h)
        var i = 3
        while (i + 2 < a.size) { path.lineTo(a[i] * w, a[i + 1] * h); i += 3 }
        if (a.size > 3) c.drawPath(path, stroke)
        text.textAlign = Paint.Align.LEFT
        val tap = a.size == 3
        dot.color = 0xFF4ADE9A.toInt(); dot.style = Paint.Style.FILL
        c.drawCircle(a[0] * w, a[1] * h, 8f.dp, dot)
        text.color = Theme.WHITE
        c.drawText(if (tap) "Tap" else "Start", a[0] * w + 11f.dp, a[1] * h - 8f.dp, text)
        if (!tap) {
            dot.color = 0xFFFF6B7A.toInt()
            val ex = a[a.size - 3] * w; val ey = a[a.size - 2] * h
            c.drawCircle(ex, ey, 8f.dp, dot)
            c.drawText("End", ex + 11f.dp, ey + 16f.dp, text)
        }
        if (previewT >= 0f) {
            // find the point at time previewT
            var k = 0
            while (k + 5 < a.size && a[k + 5] <= previewT) k += 3
            val x: Float; val y: Float
            if (k + 5 < a.size) {
                val tA = a[k + 2]; val tB = a[k + 5]
                val f = if (tB > tA) ((previewT - tA) / (tB - tA)).coerceIn(0f, 1f) else 1f
                x = (a[k] + (a[k + 3] - a[k]) * f) * w; y = (a[k + 1] + (a[k + 4] - a[k + 1]) * f) * h
            } else { x = a[a.size - 3] * w; y = a[a.size - 2] * h }
            dot.color = Theme.withAlpha(Theme.WHITE, 0.35f); c.drawCircle(x, y, 16f.dp, dot)
            dot.color = Theme.WHITE; c.drawCircle(x, y, 7f.dp, dot)
        }
    }

    override fun onTouchEvent(e: MotionEvent): Boolean {
        parent?.requestDisallowInterceptTouchEvent(true)
        val x = (e.x / width).coerceIn(0f, 1f); val y = (e.y / height).coerceIn(0f, 1f)
        when (e.actionMasked) {
            MotionEvent.ACTION_DOWN -> { stopPreview(); rec = arrayListOf(x, y, 0f); t0 = SystemClock.uptimeMillis(); points = rec.toFloatArray() }
            MotionEvent.ACTION_MOVE -> {
                for (h in 0 until e.historySize) add((e.getHistoricalX(h) / width).coerceIn(0f, 1f), (e.getHistoricalY(h) / height).coerceIn(0f, 1f), e.getHistoricalEventTime(h))
                add(x, y, e.eventTime)
                points = rec.toFloatArray()
            }
            MotionEvent.ACTION_UP -> {
                add(x, y, e.eventTime)
                // a short touch that barely moved is a tap
                val dur = SystemClock.uptimeMillis() - t0
                var span = 0f
                var i = 0
                while (i + 2 < rec.size) { span = max(span, max(kotlin.math.abs(rec[i] - rec[0]), kotlin.math.abs(rec[i + 1] - rec[1]))); i += 3 }
                if (span < 0.015f && dur < 400) rec = arrayListOf(rec[0], rec[1], 0f)
                points = simplify(rec.toFloatArray())
                onChanged?.invoke()
            }
            MotionEvent.ACTION_CANCEL -> { points = rec.toFloatArray(); onChanged?.invoke() }
        }
        return true
    }

    private fun add(x: Float, y: Float, at: Long) {
        val n = rec.size
        if (n >= 3 && kotlin.math.abs(rec[n - 3] - x) < 0.002f && kotlin.math.abs(rec[n - 2] - y) < 0.002f) return
        rec.add(x); rec.add(y); rec.add((at - t0).toFloat().coerceAtLeast(if (n >= 3) rec[n - 1] else 0f))
    }

    /** Keeps at most ~240 points so a long movement stays light to store and play. */
    private fun simplify(a: FloatArray): FloatArray {
        val n = a.size / 3
        if (n <= 240) return a
        val step = n / 240f
        val out = ArrayList<Float>()
        var i = 0f
        while (i.toInt() < n) { val k = i.toInt() * 3; out.add(a[k]); out.add(a[k + 1]); out.add(a[k + 2]); i += step }
        if ((out.size / 3 - 1) * 3 != a.size - 3) { out.add(a[a.size - 3]); out.add(a[a.size - 2]); out.add(a[a.size - 1]) }
        return out.toFloatArray()
    }

    fun preview(speed: Float) {
        val a = points
        if (a.size < 3) return
        stopPreview()
        val total = max(a[a.size - 1], 300f)
        anim = ValueAnimator.ofFloat(0f, total).apply {
            duration = (total / speed.coerceIn(0.25f, 4f)).toLong().coerceIn(300L, 10_000L)
            interpolator = LinearInterpolator()
            addUpdateListener { previewT = it.animatedValue as Float; invalidate() }
            addListener(object : android.animation.AnimatorListenerAdapter() {
                override fun onAnimationEnd(an: android.animation.Animator) { postDelayed({ previewT = -1f; invalidate() }, 400) }
            })
            start()
        }
    }

    fun stopPreview() { anim?.cancel(); anim = null; previewT = -1f; invalidate() }
}

/**
 * The wake phrase: its text (for the speech recogniser), 3–5 recordings (for listening on the
 * device) and optional "words to ignore" recordings that must never count.
 */
class WakePage(ctx: Context) : Page(ctx) {
    private val wake = VoiceWake.get(ctx)
    private val ignore = VoiceWake.negatives(ctx).toMutableList()
    private val scaffold = Scaffold(ctx, "Wake phrase", "Say it before every voice gesture", back = { host.pop() })
    override val view: View get() = scaffold
    private var mic: MicListener? = null
    private val sampleBox = hbox()
    private val ignoreBox = hbox()
    private val status = caption("")
    private val ignoreStatus = caption("")
    private val tryStatus = caption("")
    private val level = GlassProgress(ctx)

    init { build() }

    override fun onHide() { mic?.stop(); mic = null }

    private fun build() {
        val c = scaffold.content
        c.add(sectionLabel("1 · The phrase"), bottom = 8)
        val field = GlassField(ctx, "e.g. “hey uni”", wake.phrase)
        field.edit.addTextChangedListener(object : android.text.TextWatcher {
            override fun afterTextChanged(s: android.text.Editable?) { wake.phrase = s?.toString()?.trim() ?: "" }
            override fun beforeTextChanged(s: CharSequence?, a: Int, b: Int, d: Int) {}
            override fun onTextChanged(s: CharSequence?, a: Int, b: Int, d: Int) {}
        })
        c.add(field, bottom = 8)
        c.add(caption("Pick 2–4 syllables you don't say in normal talk, like “hey uni” or “okay phone”. One short word is easy to trigger by mistake."), bottom = 8)
        if (VoiceGestures.recognizerAvailable(ctx)) {
            c.add(GlassButton(ctx, "Say it to fill in") {
                if (!ctx.micGranted()) { (ctx as? Activity)?.requestPermissions(arrayOf(Manifest.permission.RECORD_AUDIO), 72); return@GlassButton }
                host.toast("Listening…")
                VoiceGestures.recognize(ctx, onLevel = { level.progress = it }) { heard, why ->
                    level.progress = 0f
                    if (heard.isNotEmpty()) field.edit.setText(heard[0].lowercase()) else host.toast(why ?: "Didn't catch that")
                }
            }, bottom = 18)
        } else c.add(caption("This device has no speech recogniser, so the recordings below are what count."), bottom = 18)

        c.add(sectionLabel("2 · Record it (at least ${VoiceWake.MIN_SAMPLES} times)"), bottom = 8)
        c.add(caption("Say it the way you will later, at your normal distance from the phone. Recordings stay on this device and are needed for 'Keep listening'."), bottom = 8)
        c.add(sampleBox, bottom = 8)
        c.add(level, bottom = 6)
        c.add(status, bottom = 18)

        c.add(sectionLabel("3 · Words to ignore (optional)"), bottom = 8)
        c.add(caption("If it wakes up by mistake, record what set it off: other things you say often, a similar word, the TV. These never count as the wake phrase or a command."), bottom = 8)
        c.add(ignoreBox, bottom = 8)
        c.add(ignoreStatus, bottom = 18)

        val tr = hbox()
        tr.add(GlassButton(ctx, "Try it") { tryIt() }, w = 0, weight = 1f, right = 8)
        tr.add(GlassButton(ctx, "Save", primary = true) { save() }, w = 0, weight = 1f)
        c.add(tr, bottom = 8)
        c.add(tryStatus, bottom = 8)
        draw()
    }

    private fun slots(box: LinearLayout, count: Int, list: List<Array<FloatArray>>, name: String, onTap: (Int) -> Unit) {
        box.removeAllViews()
        for (i in 0 until count) {
            val has = i < list.size
            val p = GlassPanel(ctx).apply { cornerDp = 16f; pressable = true; if (has) tint = Theme.accent }
            val col = vbox(); col.gravity = Gravity.CENTER; col.setPadding(4.dpi, 10.dpi, 4.dpi, 10.dpi)
            col.add(IconView(ctx, if (has) Icon.CHECK else Icon.MIC, Theme.TEXT, 18f), w = 22.dpi, h = 22.dpi)
            col.add(label(if (has) "$name ${i + 1}" else "Record", 11f, Theme.TEXT2, Theme.regular, Gravity.CENTER), top = 4)
            p.addView(col, FrameLayout.LayoutParams(-1, -2))
            p.setOnClickListener { onTap(i) }
            box.add(p, w = 0, weight = 1f, right = if (i < count - 1) 6 else 0)
        }
    }

    private fun draw() {
        slots(sampleBox, VoiceWake.MAX_SAMPLES, wake.samples, "Take") { i -> record(i, false) }
        slots(ignoreBox, VoiceWake.MAX_NEGATIVES, ignore, "Other") { i -> record(i, true) }
        wake.calibrate()
        val n = wake.samples.size
        status.text = when {
            wake.retrain && n == 0 -> "The voice engine was improved: record your wake phrase again."
            n == 0 -> "No recordings yet."
            n < VoiceWake.MIN_SAMPLES -> "$n of ${VoiceWake.MIN_SAMPLES}. Record ${VoiceWake.MIN_SAMPLES - n} more."
            else -> "$n recordings. Tap one to record it again. More takes = fewer mistakes."
        }
        ignoreStatus.text = if (ignore.isEmpty()) "None." else "${ignore.size} recorded. Tap one to record it again."
    }

    private fun record(slot: Int, negative: Boolean) {
        if (!ctx.micGranted()) { (ctx as? Activity)?.requestPermissions(arrayOf(Manifest.permission.RECORD_AUDIO), 72); return }
        mic?.stop()
        val out = if (negative) ignoreStatus else status
        out.text = if (negative) "Listening… say something it should ignore" else "Listening… say your wake phrase now"
        var got = false
        val m = MicListener(once = true, onLevel = { v -> Ui.post { level.progress = v } }, onUtterance = { pcm ->
            got = true
            val f = VoiceFeatures.mfcc(pcm)
            Ui.post {
                level.progress = 0f
                if (f.size < 8) { out.text = "Too short, try again"; return@post }
                val list = if (negative) ignore else wake.samples
                if (slot < list.size) list[slot] = f else list.add(f)
                if (!negative) wake.retrain = false
                draw()
            }
        })
        if (!m.start()) { out.text = "The microphone is busy"; return }
        mic = m
        Ui.main.postDelayed({ if (!got && mic === m) { m.stop(); out.text = "Didn't hear anything. Speak a little louder."; level.progress = 0f } }, 6000)
    }

    private fun tryIt() {
        if (!ctx.micGranted()) { (ctx as? Activity)?.requestPermissions(arrayOf(Manifest.permission.RECORD_AUDIO), 72); return }
        if (wake.samples.size < VoiceWake.MIN_SAMPLES) { tryStatus.text = "Record it ${VoiceWake.MIN_SAMPLES} times first"; return }
        mic?.stop()
        wake.calibrate()
        tryStatus.text = "Listening… say anything (your wake phrase or something else)"
        var got = false
        val m = MicListener(once = true, onLevel = { v -> Ui.post { level.progress = v } }, onUtterance = { pcm ->
            got = true
            val f = VoiceFeatures.mfcc(pcm)
            val d = wake.accept(f, VoiceGestures.sensitivity * 0.95f, ignore)
            Ui.post {
                level.progress = 0f
                tryStatus.text = if (d != null) "✓ That's your wake phrase (distance %.1f, limit %.1f)".format(d, wake.threshold * VoiceGestures.sensitivity * 0.95f)
                else "✗ Not the wake phrase. If it was, record another take or lower the strictness in Sensitivity."
            }
        })
        if (!m.start()) { tryStatus.text = "The microphone is busy"; return }
        mic = m
        Ui.main.postDelayed({ if (!got && mic === m) { m.stop(); tryStatus.text = "Didn't hear anything"; level.progress = 0f } }, 6000)
    }

    private fun save() {
        if (wake.phrase.isBlank() && wake.samples.size < VoiceWake.MIN_SAMPLES) { host.toast("Type the phrase or record it ${VoiceWake.MIN_SAMPLES} times"); return }
        if (!VoiceGestures.recognizerAvailable(ctx) && wake.samples.size < VoiceWake.MIN_SAMPLES) { host.toast("This device has no speech recogniser: record it ${VoiceWake.MIN_SAMPLES} times"); return }
        if (wake.samples.isNotEmpty() && wake.samples.size < VoiceWake.MIN_SAMPLES) host.toast("Saved. Record ${VoiceWake.MIN_SAMPLES - wake.samples.size} more take(s) to use Keep listening")
        else host.toast("Saved")
        VoiceWake.save(ctx, wake, ignore)
        host.pop()
    }
}
