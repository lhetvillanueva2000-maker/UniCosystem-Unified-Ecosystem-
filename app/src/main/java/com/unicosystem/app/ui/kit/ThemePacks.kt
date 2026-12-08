package com.unicosystem.app.ui.kit

import com.unicosystem.app.core.Prefs

/** How cards, rows and buttons are painted. */
enum class Surface { FROSTED, LIQUID, SOLID, OUTLINE, NEON }

/** What the living background draws. FLAT draws once and never animates (the battery-friendly one). */
enum class Scenery { BLOBS, CURTAINS, GRID, STARS, FLAT }

/** How the dock's selection moves from tab to tab. Every pack has its own. */
enum class DockMotion { MORPH, SLIDE, UNDERLINE, DOT, FADE, POP, ELASTIC, GLOW, GLITCH, ORBIT, RIPPLE, SNAP }

/** How one screen replaces another. */
enum class PageMotion { SPRING, SLIDE, FADE, ZOOM, RISE }

/**
 * A complete look: colours, surface, corner shape, background, dock motion and page motion.
 * Picked in Settings → Look & themes. The old Frosted / Liquid glass switch became two of these.
 */
class ThemePack(
    val id: String,
    val name: String,
    val blurb: String,
    val bg0: Int,
    val bg1: Int,
    val accent: Int,
    /** Four background colours (BLOBS / CURTAINS) or the two GRID / STARS colours first. */
    val glow: IntArray,
    val scenery: Scenery,
    val surface: Surface,
    /** The panel colour for SOLID and the line colour for OUTLINE / NEON (NEON lines use the accent). */
    val surfaceColor: Int,
    /** 1 = the usual round corners, lower = sharper. */
    val corner: Float,
    val dock: DockMotion,
    val page: PageMotion,
    /** Springs that overshoot (true) or settle firmly (false). */
    val bouncy: Boolean
)

object ThemePacks {
    val all = listOf(
        ThemePack(
            "midnight", "Midnight Glass", "The original. Deep navy, liquid glass that bends the light, a selection that stretches as it moves.",
            0xFF04060F.toInt(), 0xFF0A1230.toInt(), 0xFF6C8CFF.toInt(),
            intArrayOf(0xFF6C8CFF.toInt(), 0xFF8A86F0.toInt(), 0xFF2447C8.toInt(), 0xFF4FB8E0.toInt()),
            Scenery.BLOBS, Surface.LIQUID, 0, 1f, DockMotion.MORPH, PageMotion.SPRING, true
        ),
        ThemePack(
            "frost", "Frost", "Calm frosted glass with an even milky finish. The selection glides and settles without a bounce.",
            0xFF060A12.toInt(), 0xFF0F1828.toInt(), 0xFF8FB8F0.toInt(),
            intArrayOf(0xFF5D7FB0.toInt(), 0xFF6E8DB8.toInt(), 0xFF253C66.toInt(), 0xFF7FA6C8.toInt()),
            Scenery.BLOBS, Surface.FROSTED, 0, 1f, DockMotion.SLIDE, PageMotion.SLIDE, false
        ),
        ThemePack(
            "graphite", "Graphite", "Minimal. Flat charcoal panels, no glass, a still background and a thin line under the tab you're on.",
            0xFF0C0C0D.toInt(), 0xFF141416.toInt(), 0xFF9AA4B2.toInt(),
            intArrayOf(0xFF1C1C20.toInt(), 0xFF18181B.toInt(), 0xFF141416.toInt(), 0xFF1A1A1D.toInt()),
            Scenery.FLAT, Surface.SOLID, 0xFF19191C.toInt(), 0.55f, DockMotion.UNDERLINE, PageMotion.FADE, false
        ),
        ThemePack(
            "mono", "Mono OLED", "Pure black with hairline outlines. Pixels stay off on OLED screens, so it is the lightest on the battery.",
            0xFF000000.toInt(), 0xFF000000.toInt(), 0xFFF2F2F2.toInt(),
            intArrayOf(0, 0, 0, 0),
            Scenery.FLAT, Surface.OUTLINE, 0x33FFFFFF, 0.4f, DockMotion.SNAP, PageMotion.FADE, false
        ),
        ThemePack(
            "fjord", "Fjord", "Cool slate and sea-grey. Quiet frosted panels; tabs cross-fade instead of sliding.",
            0xFF0B1117.toInt(), 0xFF16222D.toInt(), 0xFF88C0D0.toInt(),
            intArrayOf(0xFF3B5566.toInt(), 0xFF4C6A7A.toInt(), 0xFF22323F.toInt(), 0xFF5E8A99.toInt()),
            Scenery.BLOBS, Surface.FROSTED, 0, 0.85f, DockMotion.FADE, PageMotion.FADE, false
        ),
        ThemePack(
            "paper", "Ink & Paper", "Warm dark ink with fine outlined cards. A small dot hops to the tab you pick.",
            0xFF12100E.toInt(), 0xFF1A1714.toInt(), 0xFFE0B97A.toInt(),
            intArrayOf(0, 0, 0, 0),
            Scenery.FLAT, Surface.OUTLINE, 0x2EF5E6D3, 0.7f, DockMotion.DOT, PageMotion.RISE, false
        ),
        ThemePack(
            "sakura", "Sakura", "Dusky plum and blossom pink in liquid glass. The selection pops out of one tab and into the next.",
            0xFF0E070C.toInt(), 0xFF1F0F1A.toInt(), 0xFFF29BBE.toInt(),
            intArrayOf(0xFFE07BA5.toInt(), 0xFFB7679A.toInt(), 0xFF5A2A4C.toInt(), 0xFFF0B3C8.toInt()),
            Scenery.BLOBS, Surface.LIQUID, 0, 1.1f, DockMotion.POP, PageMotion.ZOOM, true
        ),
        ThemePack(
            "moss", "Moss", "Deep forest green, soft solid cards. The selection stretches like a caterpillar: front first, back catches up.",
            0xFF060C08.toInt(), 0xFF0F1B13.toInt(), 0xFF8BD17C.toInt(),
            intArrayOf(0xFF2F5E3A.toInt(), 0xFF497A3F.toInt(), 0xFF1B3523.toInt(), 0xFF6FA35C.toInt()),
            Scenery.BLOBS, Surface.SOLID, 0xFF142219.toInt(), 1f, DockMotion.ELASTIC, PageMotion.RISE, true
        ),
        ThemePack(
            "ember", "Ember", "Charcoal with a low fire glow. Panels have a warm lit edge; the selected tab glows from behind.",
            0xFF0D0705.toInt(), 0xFF1C0D08.toInt(), 0xFFFF8A4C.toInt(),
            intArrayOf(0xFFB8431E.toInt(), 0xFFD9682B.toInt(), 0xFF4A160A.toInt(), 0xFFFFA24C.toInt()),
            Scenery.BLOBS, Surface.NEON, 0, 0.9f, DockMotion.GLOW, PageMotion.ZOOM, false
        ),
        ThemePack(
            "aurora", "Borealis", "Northern-lights curtains drifting over a polar night. Picking a tab sends a ripple across the dock.",
            0xFF03080B.toInt(), 0xFF071820.toInt(), 0xFF5EE6B5.toInt(),
            intArrayOf(0xFF2BD99A.toInt(), 0xFF39C2D6.toInt(), 0xFF7B6CF0.toInt(), 0xFF1E8F7A.toInt()),
            Scenery.CURTAINS, Surface.LIQUID, 0, 1f, DockMotion.RIPPLE, PageMotion.SPRING, true
        ),
        ThemePack(
            "orbital", "Orbital", "Futuristic. A slow starfield, outlined panels with a cool rim, and a ring that orbits over to the tab you pick.",
            0xFF020308.toInt(), 0xFF070B18.toInt(), 0xFF8EC5FF.toInt(),
            intArrayOf(0xFFBFD6FF.toInt(), 0xFF5C7CFF.toInt(), 0, 0),
            Scenery.STARS, Surface.OUTLINE, 0x3D8EC5FF, 0.75f, DockMotion.ORBIT, PageMotion.ZOOM, true
        ),
        ThemePack(
            "synth", "Neon Grid", "Futuristic retro. A neon horizon grid, sharp panels with lit edges, and a selection that glitches into place.",
            0xFF07020F.toInt(), 0xFF170630.toInt(), 0xFF2CF5E2.toInt(),
            intArrayOf(0xFFFF3EA5.toInt(), 0xFF2CF5E2.toInt(), 0, 0),
            Scenery.GRID, Surface.NEON, 0, 0.35f, DockMotion.GLITCH, PageMotion.SLIDE, false
        )
    )

    fun byId(id: String): ThemePack = all.firstOrNull { it.id == id } ?: all[0]

    /** The pack in use. Upgrades the 2.2 glass switch the first time: Frosted → Frost, Liquid → Midnight. */
    val current: ThemePack
        get() {
            val id = Prefs.str("theme_pack", "")
            if (id.isNotEmpty()) return byId(id)
            return if (Prefs.int("glassStyle", 1) == 0) byId("frost") else byId("midnight")
        }

    fun apply(p: ThemePack) {
        Prefs.set("theme_pack", p.id)
        Prefs.accent = -1   // the pack's own accent until another colour is picked
        cached = p
    }

    @Volatile private var cached: ThemePack? = null

    /** Fast path for drawing code (called many times per frame). A pack change restarts the UI. */
    fun now(): ThemePack = cached ?: current.also { cached = it }
}
