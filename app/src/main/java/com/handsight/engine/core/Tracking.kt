package com.handsight.engine.core

import kotlin.math.abs
import kotlin.math.exp
import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.min

/** One raw detection mapped into display space. */
class Detection(
    @JvmField val lm: Array<Pt>,
    @JvmField val world: Array<Pt>,
    @JvmField val label: Handedness,
    @JvmField val score: Float
) {
    @JvmField val palm = Pt()
    @JvmField var size = 0.02f
    fun computeGeometry(aspect: Float): Detection {
        var px = 0f; var py = 0f
        for (j in HandTopology.PALM) { px += lm[j].x; py += lm[j].y }
        palm.set(px / 5f, py / 5f, 0f)
        size = max(hypot(lm[0].x - lm[9].x, (lm[0].y - lm[9].y) * aspect), 0.02f)
        return this
    }
}

/* ------------------------------------------------------------------ stats */

class RateCounter {
    private var n = 0
    private var t0 = 0.0
    @Volatile var value = 0f; private set
    @Synchronized fun tick(now: Double) {
        n++
        if (t0 == 0.0) t0 = now
        if (now - t0 >= 1.0) { value = (n / (now - t0)).toFloat(); n = 0; t0 = now }
    }
}

class TrackStats {
    @Volatile var drops = 0
    @Volatile var rescued = 0
    @Volatile var ghosts = 0
    @Volatile var longest = 0.0
    private val ring = BooleanArray(450)
    private var ringN = 0
    private var ringI = 0
    private var running = false
    private var runStart = 0.0

    @Synchronized fun aiFrame(t: Double, live: Boolean, coastNonEdge: Boolean) {
        if (live || coastNonEdge) { ring[ringI] = live; ringI = (ringI + 1) % ring.size; if (ringN < ring.size) ringN++ }
        if (live) {
            if (!running) { running = true; runStart = t }
            longest = max(longest, t - runStart)
        } else if (!coastNonEdge) running = false
    }

    @Synchronized fun lock(): Float? {
        if (ringN < 15) return null
        var s = 0; for (i in 0 until ringN) if (ring[i]) s++
        return s.toFloat() / ringN
    }

    @Synchronized fun reset() { drops = 0; rescued = 0; ghosts = 0; ringN = 0; ringI = 0; longest = 0.0; running = false }
}

/** Adaptive sensitivity: lowers tracking threshold when hands drop out, raises detection threshold on ghost hands. */
class AutoTune {
    @Volatile var det = 0f
    @Volatile var trk = 0f
    private var lastEval = 0.0
    var drops = 0
    var ghosts = 0
    private var presence = 0.0

    /** @return true if thresholds changed */
    fun onAiFrame(t: Double, dt: Double, live: Boolean, enabled: Boolean): Boolean {
        if (live) presence += min(dt, 0.25)
        if (!enabled || t - lastEval < 6.0) return false
        lastEval = t
        val pres = presence
        val dropRate = if (pres > 1.5) drops / pres else 0.0
        var dDet = 0f; var dTrk = 0f
        if (ghosts >= 3) dDet = 0.05f
        else if (pres > 1.5 && dropRate > 0.2) dTrk = -0.05f
        else if (pres > 3 && dropRate < 0.03) { dTrk = if (trk < 0) 0.02f else 0f; dDet = if (det > 0) -0.02f else 0f }
        val od = det; val ot = trk
        det = M.clamp(det + dDet, -0.1f, 0.2f); trk = M.clamp(trk + dTrk, -0.2f, 0.1f)
        drops = 0; ghosts = 0; presence = 0.0
        return od != det || ot != trk
    }

    fun reset() { det = 0f; trk = 0f; drops = 0; ghosts = 0; presence = 0.0 }

    fun options(cfg: HandSightConfig): DetectorOptions {
        val s = cfg.sensitivity
        fun r2(v: Float) = Math.round(v * 100f) / 100f
        return DetectorOptions(
            numHands = cfg.numHands.coerceIn(1, 2),
            minDetection = r2(M.clamp(M.lerp(0.75f, 0.3f, s) + det, 0.2f, 0.9f)),
            minPresence = r2(M.clamp(M.lerp(0.7f, 0.3f, s) + trk, 0.2f, 0.9f)),
            minTracking = r2(M.clamp(M.lerp(0.7f, 0.3f, s) + trk, 0.2f, 0.9f)),
            delegate = cfg.aiDelegate,
            modelAssetPath = cfg.modelAssetPath
        )
    }
}

/* ------------------------------------------------------------------ track */

interface TrackEnv {
    val aspect: Float
    val config: HandSightConfig
    val stats: TrackStats
    val tune: AutoTune
    val aiFps: Float
    /** wall clock seconds (System.nanoTime based) */
    fun now(): Double
    /** capture → screen delay, seconds */
    val imgAge: Double
    fun emit(g: MotionGesture, track: Track?)
    fun poseChanged(track: Track, previous: HandPose)
}

class Track internal constructor(det: Detection, t: Double, private val env: TrackEnv, @JvmField val id: Int) {
    enum class State { LIVE, COAST }

    private class Hist(@JvmField val t: Double, @JvmField val x: Float, @JvmField val y: Float)

    @JvmField var born = t
    @JvmField var seen = t
    @JvmField var state = State.LIVE
    @JvmField var coastSince = 0.0
    @JvmField var leaving = false
    private val f = Array(63) { OneEuro() }
    private val fw = Array(63) { OneEuro() }
    @JvmField val lm = Array(21) { det.lm[it].copy() }
    @JvmField val world = Array(21) { det.world[it].copy() }
    /** predicted landmarks for the current render time (written by [predictAt]) */
    @JvmField val draw = Array(21) { det.lm[it].copy() }
    private val corr = Array(21) { Pt() }
    private var corrT = 0.0
    private var drawn = false
    @JvmField var vx = 0f
    @JvmField var vy = 0f
    private var vote = 0f
    internal val voteStrength get() = abs(vote)
    @JvmField var label = det.label
    @JvmField val palm = Pt()
    /** x0, y0, x1, y1 */
    @JvmField val bbox = FloatArray(4)
    @JvmField var size = 0.1f
    @JvmField var liveFrames = 0
    private var lastRecover = -9.0
    private val ema = FloatArray(HandPose.values().size)
    private val sc = FloatArray(HandPose.values().size)
    @JvmField var cur = HandPose.NONE
    private var cand: HandPose? = null
    private var candSince = 0.0
    @JvmField var conf = 0f
    @JvmField var prev = HandPose.NONE
    private var lastOpenT = -9.0
    private var lastFistT = -9.0
    @JvmField val feat = HandFeatures()
    @JvmField var hasFeat = false
    private val hist = ArrayDeque<Hist>()
    @JvmField var pinchOn = false
    @JvmField var pinchStart = 0.0
    private var pinchPos: Pt? = null
    private var lastTap = -9.0
    private var lastSwipe = -9.0
    private var lastWave = -9.0

    init { ingest(det, t, 1.0 / 30.0) }

    fun predictedPalm(t: Double, out: Pt): Pt {
        val dt = max(0.0, t - seen)
        val k = (PRED_TAU * (1 - exp(-dt / PRED_TAU))).toFloat()
        return out.set(palm.x + vx * k, palm.y + vy * k, 0f)
    }

    /** Landmarks as they should appear at render time [tr]: velocity extrapolation + fading correction. */
    fun predictAt(tr: Double, nowW: Double) {
        val dt = M.clamp(tr - seen, 0.0, 0.35)
        val kf = (PRED_TAU * (1 - exp(-dt / PRED_TAU))).toFloat()
        val ox = vx * kf; val oy = vy * kf
        var cd = if (corrT != 0.0) exp(-(nowW - corrT) / 0.05).toFloat() else 0f
        if (cd < 0.01f) { cd = 0f; corrT = 0.0 }
        for (i in 0 until 21) {
            val d = draw[i]; val p = lm[i]
            d.x = p.x + ox + corr[i].x * cd
            d.y = p.y + oy + corr[i].y * cd
            d.z = p.z
        }
        drawn = true
    }

    internal fun ingest(det: Detection, t: Double, dt: Double) {
        val cfg = env.config
        val minC = M.lerp(6f, 0.8f, cfg.smoothing); val beta = 10f
        val wasCoast = state == State.COAST
        val hadDraw = drawn
        if (hadDraw) for (i in 0 until 21) { corr[i].x = draw[i].x; corr[i].y = draw[i].y }
        for (i in 0 until 21) {
            val p = det.lm[i]; val o = lm[i]
            o.x = f[i * 3].filter(p.x, t, minC, beta)
            o.y = f[i * 3 + 1].filter(p.y, t, minC, beta)
            o.z = f[i * 3 + 2].filter(p.z, t, minC, beta)
            val w = det.world[i]; val ow = world[i]
            ow.x = fw[i * 3].filter(w.x, t, 3.5f, 4f)
            ow.y = fw[i * 3 + 1].filter(w.y, t, 3.5f, 4f)
            ow.z = fw[i * 3 + 2].filter(w.z, t, 3.5f, 4f)
        }
        var px = 0f; var py = 0f
        for (i in HandTopology.PALM) { px += lm[i].x; py += lm[i].y }
        px /= 5f; py /= 5f
        val gdt = max(max(t - seen, dt), 1.0 / 120.0)
        if (liveFrames > 0 && !wasCoast) {
            val ivx = ((px - palm.x) / gdt).toFloat(); val ivy = ((py - palm.y) / gdt).toFloat()
            val a = M.expK(gdt, 0.06)
            vx += (ivx - vx) * a; vy += (ivy - vy) * a
        } else if (wasCoast) { vx *= 0.5f; vy *= 0.5f }
        palm.set(px, py, 0f)
        var x0 = 1f; var y0 = 1f; var x1 = 0f; var y1 = 0f
        for (p in lm) { if (p.x < x0) x0 = p.x; if (p.y < y0) y0 = p.y; if (p.x > x1) x1 = p.x; if (p.y > y1) y1 = p.y }
        bbox[0] = x0; bbox[1] = y0; bbox[2] = x1; bbox[3] = y1
        size = max(hypot(lm[0].x - lm[9].x, (lm[0].y - lm[9].y) * env.aspect), 0.02f)
        vote = vote * 0.9f + (if (det.label == Handedness.RIGHT) 1f else -1f) * max(0.2f, det.score)
        label = if (vote >= 0) Handedness.RIGHT else Handedness.LEFT
        if (wasCoast) { lastRecover = t; env.stats.rescued++ }
        state = State.LIVE; seen = t; liveFrames++
        if (hadDraw) {
            // what was on screen minus where the new estimate puts it -> fade that difference out (no visible snap)
            val nowW = env.now(); val tr = nowW - env.imgAge
            val pdt = M.clamp(tr - t, 0.0, 0.35)
            val kf = (PRED_TAU * (1 - exp(-pdt / PRED_TAU))).toFloat()
            var mx = 0f
            for (i in 0 until 21) {
                val c = corr[i]
                c.x -= lm[i].x + vx * kf; c.y -= lm[i].y + vy * kf
                mx = max(mx, max(abs(c.x), abs(c.y)))
            }
            corrT = if (mx < size * 0.8f) nowW else 0.0
        }
        updateGestures(t, dt)
    }

    internal fun coast(t: Double) {
        if (state != State.COAST) {
            state = State.COAST; coastSince = t
            val edge = palm.x < 0.07f || palm.x > 0.93f || palm.y < 0.07f || palm.y > 0.93f
            leaving = edge
            if (!edge) { env.stats.drops++; env.tune.drops++ }
        }
    }

    private fun updateGestures(t: Double, dt: Double) {
        GestureMath.features(world, lm, env.aspect, feat); hasFeat = true
        GestureMath.scores(feat, sc)
        val a = M.expK(dt, 0.09)
        var best = HandPose.NONE; var bv = 0f
        for (p in HandPose.values()) {
            val i = p.ordinal
            ema[i] += (sc[i] - ema[i]) * a
            if (ema[i] > bv) { bv = ema[i]; best = p }
        }
        val target = if (bv >= 0.5f) best else HandPose.NONE
        if (target != cur) {
            if (cand != target) { cand = target; candSince = t }
            else if (t - candSince >= 0.08) {
                val curV = if (cur == HandPose.NONE) 0.5f else ema[cur.ordinal]
                if (if (target == HandPose.NONE) curV < 0.42f else ema[target.ordinal] > curV + 0.04f) switchTo(target, t)
            }
        } else cand = null
        conf = if (cur == HandPose.NONE) 0f else ema[cur.ordinal]
        if (cur == HandPose.OPEN || cur == HandPose.FOUR) lastOpenT = t
        if (cur == HandPose.FIST) lastFistT = t
        dynamics(t)
    }

    private fun switchTo(g: HandPose, t: Double) {
        val p = cur
        prev = p; cur = g; cand = null
        env.poseChanged(this, p)
        if (g == HandPose.FIST && t - lastOpenT < 0.6) env.emit(MotionGesture.GRAB, this)
        if ((g == HandPose.OPEN || g == HandPose.FOUR) && t - lastFistT < 0.6) env.emit(MotionGesture.RELEASE, this)
    }

    private fun dynamics(t: Double) {
        val a = env.aspect
        hist.addLast(Hist(t, palm.x, palm.y * a))
        while (hist.isNotEmpty() && t - hist.first().t > 1.3) hist.removeFirst()
        // ---- pinch tap / double pinch ----
        val thr = if (pinchOn) 0.36f else 0.25f
        val on = feat.pinchR < thr
        if (on && !pinchOn) { pinchOn = true; pinchStart = t; pinchPos = lm[8].copy() }
        else if (!on && pinchOn) {
            pinchOn = false
            val dur = t - pinchStart
            val pp = pinchPos
            val moved = if (pp != null) hypot(lm[8].x - pp.x, (lm[8].y - pp.y) * a) else 1f
            if (dur > 0.04 && dur < 0.4 && moved < 0.07f) {
                if (t - lastTap < 0.5) { env.emit(MotionGesture.DOUBLE_PINCH, this); lastTap = -9.0 }
                else { env.emit(MotionGesture.PINCH_TAP, this); lastTap = t }
            }
        }
        if (t - lastRecover < 0.2 || liveFrames < 6) return
        // ---- swipes ----
        if (t - lastSwipe > 0.7 && !pinchOn && hist.size >= 2) {
            val win = M.clamp(3.2 / max(env.aiFps.toDouble(), 1.0), 0.3, 0.5)
            var i = hist.size - 1
            while (i > 0 && t - hist[i - 1].t <= win) i--
            val h0 = hist[i]; val h1 = hist[hist.size - 1]
            var maxStep = 0f
            for (j in i + 1 until hist.size) maxStep = max(maxStep, hypot(hist[j].x - hist[j - 1].x, hist[j].y - hist[j - 1].y))
            if (hist.size - i >= 3 && t - h0.t > 0.12) {
                val dx = h1.x - h0.x; val dy = h1.y - h0.y
                val ax = abs(dx); val ay = abs(dy)
                val far = ax > 0.18f + size * 0.3f || ay / a > 0.2f + size * 0.3f / a
                if (far && maxStep < 0.65f * hypot(dx, dy)) {
                    val g = when {
                        ax > ay * 1.8f -> if (dx > 0) MotionGesture.SWIPE_RIGHT else MotionGesture.SWIPE_LEFT
                        ay > ax * 1.8f -> if (dy > 0) MotionGesture.SWIPE_DOWN else MotionGesture.SWIPE_UP
                        else -> null
                    }
                    if (g != null) {
                        env.emit(g, this); lastSwipe = t
                        val last = hist.last(); hist.clear(); hist.addLast(last)
                        return
                    }
                }
            }
        }
        // ---- wave ----
        if ((cur == HandPose.OPEN || cur == HandPose.FOUR) && t - lastWave > 1.6 && hist.size > 8) {
            var rev = 0; var dir = 0; var ext = 0f; var lo = Float.MAX_VALUE; var hi = -Float.MAX_VALUE
            val th = max(0.035f, size * 0.4f)
            for (h in hist) {
                if (t - h.t > 1.2) continue
                when (dir) {
                    0 -> { lo = min(lo, h.x); hi = max(hi, h.x); if (h.x - lo > th) { dir = 1; ext = h.x } else if (hi - h.x > th) { dir = -1; ext = h.x } }
                    1 -> { if (h.x > ext) ext = h.x else if (ext - h.x > th) { rev++; dir = -1; ext = h.x } }
                    else -> { if (h.x < ext) ext = h.x else if (h.x - ext > th) { rev++; dir = 1; ext = h.x } }
                }
            }
            val net = abs(hist.last().x - hist.first().x)
            if (rev >= 2 && net < 0.22f) { env.emit(MotionGesture.WAVE, this); lastWave = t; lastSwipe = t }
        }
    }

    fun toState(predicted: Boolean): HandState {
        val src = if (predicted && drawn) draw else lm
        return HandState(
            id = id, handedness = label, pose = cur, poseConfidence = conf,
            landmarks = src.map { it.copy() }, worldLandmarks = world.map { it.copy() },
            fingerExtension = feat.ext.copyOf(), pinch = feat.pinch, pinching = pinchOn,
            predicted = state == State.COAST, palmX = palm.x, palmY = palm.y
        )
    }

    companion object { const val PRED_TAU = 0.12 }
}

/* ------------------------------------------------------------------ tracker */

class Tracker(private val envImpl: Env) {
    /** Everything the tracker needs from the engine. */
    interface Env {
        val config: HandSightConfig
        val aiFps: Float
        val imgAge: Double
        fun now(): Double
        fun emit(g: MotionGesture, track: Track?)
        fun poseChanged(track: Track, previous: HandPose)
    }

    class Lost(val x: Float, val y: Float, val t: Double)

    @Volatile var aspect = 9f / 16f
    val stats = TrackStats()
    val tune = AutoTune()
    val tracks = ArrayList<Track>()
    var lastLiveT = -9.0; private set
    var lastLost: Lost? = null; private set
    var lastT = 0.0
    private var nextId = 1
    private val tmp = Pt()

    // two-hand pinch zoom
    var twoHandActive = false; private set
    var twoHandRatio = 1f; private set
    private var twoD0 = 0f
    private var twoFired = 0

    private val env = object : TrackEnv {
        override val aspect get() = this@Tracker.aspect
        override val config get() = envImpl.config
        override val stats get() = this@Tracker.stats
        override val tune get() = this@Tracker.tune
        override val aiFps get() = envImpl.aiFps
        override fun now() = envImpl.now()
        override val imgAge get() = envImpl.imgAge
        override fun emit(g: MotionGesture, track: Track?) = envImpl.emit(g, track)
        override fun poseChanged(track: Track, previous: HandPose) = envImpl.poseChanged(track, previous)
    }

    fun reset() { tracks.clear(); lastT = 0.0; twoHandActive = false }
    fun liveCount(): Int { var n = 0; for (k in tracks) if (k.state == Track.State.LIVE) n++; return n }
    fun firstLive(): Track? = tracks.firstOrNull { it.state == Track.State.LIVE }

    /** Feed one AI result (display-space detections) stamped with the frame time [t]. */
    fun update(dets: List<Detection>, t: Double, dt: Double) {
        val a = aspect
        // de-duplicate overlapping detections
        val ds = ArrayList<Detection>()
        for (d in dets) {
            var dup = false
            for (e in ds) if (hypot(d.palm.x - e.palm.x, (d.palm.y - e.palm.y) * a) < 0.6f * max(d.size, e.size)) { dup = true; break }
            if (!dup) ds.add(d)
        }
        // greedy matching on predicted palm distance (in hand sizes)
        data class Pair(val cost: Float, val ti: Int, val di: Int)
        val pairs = ArrayList<Pair>()
        for ((ti, k) in tracks.withIndex()) {
            val pp = k.predictedPalm(t, tmp)
            for ((di, d) in ds.withIndex()) {
                val dist = hypot(d.palm.x - pp.x, (d.palm.y - pp.y) * a) / max(k.size, 0.05f)
                val cost = dist + if (d.label != k.label && k.voteStrength > 2f) 0.6f else 0f
                if (dist < 2.8f) pairs.add(Pair(cost, ti, di))
            }
        }
        pairs.sortBy { it.cost }
        val usedT = HashSet<Int>(); val usedD = HashSet<Int>()
        for (p in pairs) {
            if (p.ti in usedT || p.di in usedD) continue
            usedT.add(p.ti); usedD.add(p.di)
            tracks[p.ti].ingest(ds[p.di], t, dt)
        }
        val before = tracks.size
        for ((di, d) in ds.withIndex()) if (di !in usedD && tracks.size < 4) tracks.add(Track(d, t, env, nextId++))
        val hold = envImpl.config.holdMs / 1000.0
        for (i in before - 1 downTo 0) {
            val k = tracks[i]
            if (i in usedT) continue
            if (t - k.seen > hold) {
                if (k.liveFrames < 6 && k.seen - k.born < 0.2) { tune.ghosts++; stats.ghosts++ }
                lastLost = Lost(k.palm.x, k.palm.y, t)
                tracks.removeAt(i)
            } else k.coast(t)
        }
        if (tracks.any { it.state == Track.State.LIVE }) lastLiveT = t
        updateTwoHand(t)
    }

    private fun updateTwoHand(t: Double) {
        val live = tracks.filter { it.state == Track.State.LIVE }
        if (live.size == 2 && live[0].pinchOn && live[1].pinchOn) {
            fun mid(k: Track) = Pt((k.lm[4].x + k.lm[8].x) / 2f, (k.lm[4].y + k.lm[8].y) / 2f * aspect)
            val p = mid(live[0]); val q = mid(live[1])
            val d = hypot(p.x - q.x, p.y - q.y)
            if (!twoHandActive) { twoHandActive = true; twoD0 = d; twoFired = 0 }
            twoHandRatio = d / max(twoD0, 1e-3f)
            if (twoHandRatio > 1.3f && twoFired != 1) { envImpl.emit(MotionGesture.ZOOM_IN, null); twoFired = 1 }
            if (twoHandRatio < 0.77f && twoFired != -1) { envImpl.emit(MotionGesture.ZOOM_OUT, null); twoFired = -1 }
        } else twoHandActive = false
    }

    /** Skin sample points per hand (predicted to time t) for hand-priority metering. */
    fun meterPoints(t: Double): List<List<Pt>> {
        val out = ArrayList<List<Pt>>(tracks.size)
        for (k in tracks) {
            val dt = M.clamp(t - k.seen, 0.0, 0.35)
            val kf = (Track.PRED_TAU * (1 - exp(-dt / Track.PRED_TAU))).toFloat()
            val ox = k.vx * kf; val oy = k.vy * kf
            val pts = ArrayList<Pt>(12)
            for (i in HandTopology.METER_POINTS) pts.add(Pt(k.lm[i].x + ox, k.lm[i].y + oy))
            var cx = 0f; var cy = 0f
            for (i in HandTopology.PALM) { cx += k.lm[i].x; cy += k.lm[i].y }
            pts.add(Pt(cx / 5f + ox, cy / 5f + oy))
            pts.add(Pt((k.lm[0].x + k.lm[9].x) / 2f + ox, (k.lm[0].y + k.lm[9].y) / 2f + oy))
            out.add(pts)
        }
        return out
    }

    /** Up to two hand ellipses [cx, cy, rx, ry] (display space) for background taming. @return count */
    fun maskEllipses(t: Double, out: FloatArray): Int {
        var n = 0
        for (k in tracks) {
            if (n == 2) break
            val pdt = M.clamp(t - k.seen, 0.0, 0.35)
            val lead = (Track.PRED_TAU * (1 - exp(-pdt / Track.PRED_TAU)) + 0.03).toFloat()
            val ox = k.vx * lead; val oy = k.vy * lead
            val b = k.bbox
            val grow = if (k.state == Track.State.COAST) 1.5f else 1f
            out[n * 4] = (b[0] + b[2]) / 2f + ox
            out[n * 4 + 1] = (b[1] + b[3]) / 2f + oy
            out[n * 4 + 2] = ((b[2] - b[0]) / 2f * 1.3f + 0.035f) * grow
            out[n * 4 + 3] = ((b[3] - b[1]) / 2f * 1.3f + 0.035f / aspect) * grow
            n++
        }
        return n
    }
}
