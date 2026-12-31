package com.senvia.workspace.docs

import android.app.Activity
import android.app.Dialog
import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.Path
import android.graphics.Rect
import android.graphics.RectF
import android.graphics.Shader
import android.graphics.Typeface
import android.graphics.drawable.ColorDrawable
import android.util.LruCache
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.view.Window
import android.widget.Button
import android.widget.FrameLayout
import android.widget.HorizontalScrollView
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import android.widget.Toast
import com.senvia.workspace.cad.SenviaCabGenerativeAssemblyDesigner
import com.senvia.workspace.grove.GroveBiomeEnvironment
import com.senvia.workspace.grove.SenviaBiomeStructuresAndWorldHeritage
import com.senvia.workspace.grove.SenviaNoaaBiomeAndWorldManager
import com.senvia.workspace.ui.SenviaUiChrome
import com.senvia.workspace.ui.provenanceStatusPill
import com.senvia.workspace.ui.reticlePanelDrawable
import kotlin.math.cos
import kotlin.math.roundToInt
import kotlin.math.sin

data class FieldGuideEntry(
    val id: String,
    val title: String,
    val subtitle: String,
    val plateKind: String, // "LEAF", "ADOBE_BOND", "TRACK", "SOLSTICE", "COMPASS", "CANDLE"
    val bodyText: String,
    val cabArchetypeId: String? = null,
    val targetBiomeId: String? = null,
    val targetHeritageId: String? = null,
    val imageAssetPath: String = "field_guides/$id.jpg",
    val photoCaption: String = subtitle,
)

data class FieldGuideVolume(
    val id: String,
    val title: String,
    val entries: List<FieldGuideEntry>,
)

/**
 * Integrated Field Guides & Handbooks Companion (Dendrology, Biome Fauna & Tracks,
 * Vernacular Earthen & Timber Craft, World Heritage Archaeoastronomy, Celestial/Weather
 * Navigation, and Sanctuary Stewardship) styled with SenviaOS Two-Layer Toolbox chrome.
 */
object SenviaFieldGuidesAndHandbooks {

    val VOLUMES: List<FieldGuideVolume> = listOf(
        FieldGuideVolume(
            id = "flora",
            title = "🌿 Flora & Trees",
            entries = listOf(
                FieldGuideEntry(
                    "thuja_plicata",
                    "Western Red Cedar (Thuja plicata)",
                    "Salish & PNW Coastal Rainforest • Scale-leaf evergreen",
                    "LEAF",
                    "Diagnostic Key: Drooping feathery sprays with flat, glossy green scale-leaves and whitish butterfly stomatal bands underneath. Bark forms long fibrous cinnamon-red strips.\n\nCraft & Ecology: Natural thujaplicin fungicidal oils allow split cedar longhouse planks and dugout canoes to endure decades of coastal rain without rot.",
                    cabArchetypeId = "salish_cedar_longhouse",
                    targetBiomeId = "COASTAL_ESTUARY",
                ),
                FieldGuideEntry(
                    "pseudotsuga_menziesii",
                    "Douglas-Fir (Pseudotsuga menziesii)",
                    "Cascadia Conifer • Furrowed bark & 3-pronged cone bracts",
                    "LEAF",
                    "Diagnostic Key: Soft radiating flat needles with rounded tips; pendulous cones uniquely carry three-toothed protruding bracts.\n\nEngineering: High strength-to-weight modulus (~13.4 GPa MOE) ideal for mortised sanctuary bents and long-span ridge beams.",
                    targetBiomeId = "PNW_FOREST",
                ),
                FieldGuideEntry(
                    "carnegiea_gigantea",
                    "Saguaro & Joshua Tree",
                    "Sonoran & Mojave Deserts • CAM Photosynthesis",
                    "LEAF",
                    "Diagnostic Key: Accordion-pleated ribs expand after monsoon rains; woody inner ribs support nesting Gila woodpeckers. Crassulacean Acid Metabolism (CAM) opens stomata strictly at night to minimize transpiration loss.",
                    cabArchetypeId = "sonoran_desert_adobe_hut",
                    targetBiomeId = "SONORAN_DESERT",
                ),
                FieldGuideEntry(
                    "phyllostachys_edulis",
                    "Moso Bamboo & Hinoki Cypress",
                    "Arashiyama, Kyoto • Hollow nodular culms",
                    "LEAF",
                    "Diagnostic Key: Segmented hollow culms reinforced by diaphragmed nodes achieve tensile strengths rivaling mild steel per unit mass. Hinoki sill timbers resist moisture and fungal decay.",
                    targetBiomeId = "KYOTO_BAMBOO",
                ),
            ),
        ),
        FieldGuideVolume(
            id = "fauna",
            title = "🐾 Fauna & Tracks",
            entries = SenviaBiomeStructuresAndWorldHeritage.BIOME_PROFILES.map { bp ->
                FieldGuideEntry(
                    id = "fauna_${bp.biome.id.lowercase()}",
                    title = bp.biome.localeName,
                    subtitle = "${bp.nativeFauna.size} signature species • ${bp.structureName}",
                    plateKind = "TRACK",
                    bodyText = bp.nativeFauna.joinToString("\n\n") { f ->
                        "• ${f.commonName} (${f.scientificName})\n  Track: ${f.trackMm}\n  Field Sign: ${f.nicheAndGait}"
                    } + "\n\nEthical Observation: Maintain >= 30 m buffer from dens and nesting cavities; record compass azimuth, substrate, and dew-point.",
                    targetBiomeId = bp.biome.id,
                )
            },
        ),
        FieldGuideVolume(
            id = "craft",
            title = "🧱 Earthen & Timber",
            entries = listOf(
                FieldGuideEntry(
                    "adobe_masonry",
                    "Sun-Dried Adobe Mudbrick Handbook",
                    "Sonoran & Arid Vernacular • Thermal Flywheel Masonry",
                    "ADOBE_BOND",
                    "Mix Ratio (Field Jar Test):\n• 65–75% sharp sand (skeleton, prevents shrinkage cracks)\n• 15–22% clay (binder)\n• 10–15% silt\n• 1–2% chopped straw by volume (tensile fiber arrest)\n\nProperties: Dry compressive strength 2.1–3.4 MPa. Thick 35–45 cm walls produce a 10–12 hour thermal phase lag, damping 20°C diurnal desert swings.\n\nDetailing: Elevate walls on a stone plinth above splashback zone; crown with lime/earth parapet and projecting pine vigas + canales waterspouts.",
                    cabArchetypeId = "sonoran_desert_adobe_hut",
                    targetBiomeId = "SONORAN_DESERT",
                ),
                FieldGuideEntry(
                    "salish_plankhouse",
                    "Coast Salish Cedar Longhouse Joinery",
                    "Pacific Northwest Marine • Modular Split-Plank Frame",
                    "ADOBE_BOND",
                    "Structural System: Permanent carved corner house-posts support massive ridge beams; horizontal adze-split Western Red Cedar planks overlap clapboard-style between paired vertical clamping poles tied with steamed cedar withes.\n\nVentilation: Roof boards are slid aside above the central hearth to establish a gentle Bernoulli buoyant draft without soaking sleeping platforms.",
                    cabArchetypeId = "salish_cedar_longhouse",
                    targetBiomeId = "COASTAL_ESTUARY",
                ),
                FieldGuideEntry(
                    "dry_stone_batter",
                    "Dry-Stone Masonry & Batter Rules",
                    "Alpine, Patagonia & Megalithic Sites",
                    "ADOBE_BOND",
                    "Golden Rules: One over two, two over one (running bond breaks vertical seams). Tie-stones span full wall depth every 1.2 m. Maintain 1:6 inward batter for frost-heave and wind-load stability with zero mortar.",
                    cabArchetypeId = "stonehenge_sarsen_trilithon",
                    targetBiomeId = "ALPINE_RIVER",
                ),
            ),
        ),
        FieldGuideVolume(
            id = "heritage",
            title = "🏛 World Heritage",
            entries = SenviaBiomeStructuresAndWorldHeritage.WORLD_HERITAGE_LOCALES.map { loc ->
                FieldGuideEntry(
                    id = loc.id,
                    title = loc.title,
                    subtitle = "${loc.eraLabel} • ${"%.2f".format(loc.latDeg)}°, ${"%.2f".format(loc.lonDeg)}°",
                    plateKind = "SOLSTICE",
                    bodyText = "Archaeoastronomical Alignment:\n${loc.astronomicalAlignment}\n\nMaterial & Engineering Notes:\n${loc.fieldNotes}\n\nProcedural Texture Preset: ${loc.primaryTexture.label} + ${loc.accentTexture.label}.",
                    cabArchetypeId = loc.cabArchetypeId,
                    targetHeritageId = loc.id,
                )
            },
        ),
        FieldGuideVolume(
            id = "celestial",
            title = "🧭 Sky & Weather",
            entries = listOf(
                FieldGuideEntry(
                    "magnus_mist",
                    "Magnus-Tetens Dew Point & Valley Mist",
                    "Psychrometric Atmosphere Field Sheet",
                    "COMPASS",
                    "Formula: gamma = ln(RH) + 17.625·T / (243.04 + T)\nDew Point Td = 243.04·gamma / (17.625 - gamma)\n\nField Rule: When air temperature T drops within 2.5°C of Td under calm winds (< 2.5 m/s), radiation fog pools inside pond hollows and river valleys.",
                ),
                FieldGuideEntry(
                    "s3_celestial",
                    "S³ Glome Celestial Azimuth & Latitude",
                    "True-North Navigation & Solstice Bearings",
                    "COMPASS",
                    "Northern Hemisphere Polaris altitude equals observer latitude (e.g. 48.75° at Bellingham KBLI, 29.98° at Giza, 51.18° at Stonehenge). Summer Solstice sunrise azimuth shifts from ~51.2° NE (Stonehenge) to ~61.5° NE (Giza).",
                ),
            ),
        ),
        FieldGuideVolume(
            id = "steward",
            title = "🕯 Stewardship",
            entries = listOf(
                FieldGuideEntry(
                    "predicate_field_notes",
                    "Epistemic Humility & Predicate Field Notes",
                    "Sanctuary Observation Protocol",
                    "CANDLE",
                    "Never assume an unverified measurement. Separate:\n1) Observed Evidence (time, azimuth, substrate, sensor reading)\n2) Context & Frame (biome, season, instrument drift)\n3) Falsifiable Hypothesis\n\nOral Traditions & Written Heritage: Cross-reference historical texts (5000 Years of Glass, Aesop's Fables, Ranger Rick naturalism) alongside direct outdoor observation.",
                ),
                FieldGuideEntry(
                    "sanctuary_origin_locus",
                    "The Origin (0 • 1 • φ • π) NW Moss Glade",
                    "Sanctuary Source Orb & Winding Rune Trail",
                    "COMPASS",
                    "Original Velmira Sanctuary Cartography: Positioned in the northwestern mossy bank overlooking the Reflecting Pond, linked to the Sanctuary Pavilion by a 24-node curved cyan moss-rune trail.\n\nLogarithmic Threshold: r(θ) = a · e^(b·θ). Approaching or tapping launches a harmonic C4+G4 fifth pulse along the trail into the Pavilion Dodecagram.",
                    targetBiomeId = "PNW_FOREST",
                ),
                FieldGuideEntry(
                    "sanctuary_dodecagram_lattice",
                    "Dodecagram {12/5} & {12/4} Resonance Lattice",
                    "12-Tone Chromatic Stewardship Star",
                    "DODECAGRAM",
                    "Sacred Star-Polygon Geometry: Because gcd(12, 5) = 1, stepping by 5 across 12 vertices forms a single unbroken star cycle linking Trust, Curiosity, Scent & Dew, Reverence, Canopy Breath, Memory Anchoring, Sanctuary Boundary, Seasonal Cadence, Sound Propagation, Harmonic Web, Descent Clearance, and Forgiveness & Stillness.\n\nAudio Coupling: Each vertex binds 1-to-1 to DODECAGRAM_HZ (261.63–493.88 Hz).",
                    targetBiomeId = "PNW_FOREST",
                ),
                FieldGuideEntry(
                    "droplet_crown_acoustics",
                    "Droplet Crown & Damped Surface-Tension Ripples",
                    "Oct 30 Fluid Acoustics Field Sheet",
                    "COMPASS",
                    "Wave Packet Equation: A(r,t) = A₀ · sin(ωt − k·r) · e^(−γ·r)\n\nImpact Sequence: Calm -> Impact -> Crown Bloom (6-bead radial splash crown) -> Reverberate (3 concentric damped rings) -> Rest. Toggle schematic overlay to inspect the harmonic wave profile.",
                ),
            ),
        ),
    )

    private val plateCache = object : LruCache<String, Bitmap>(24) {}

    private fun loadPlateBitmap(context: Context, assetPath: String): Bitmap? {
        if (assetPath.isBlank()) return null
        plateCache.get(assetPath)?.let { if (!it.isRecycled) return it }
        val bmp = runCatching {
            context.assets.open(assetPath).use { BitmapFactory.decodeStream(it) }
        }.getOrNull()
        if (bmp != null) plateCache.put(assetPath, bmp)
        return bmp
    }

    private fun showPhotoLightbox(activity: Activity, tf: Typeface, entry: FieldGuideEntry, bmp: Bitmap) {
        val d = activity.resources.displayMetrics.density.coerceAtLeast(1f)
        val dm = activity.resources.displayMetrics
        val lb = Dialog(activity)
        lb.requestWindowFeature(Window.FEATURE_NO_TITLE)
        lb.window?.setBackgroundDrawable(ColorDrawable(0xEE02080B.toInt()))
        val box = LinearLayout(activity).apply {
            orientation = LinearLayout.VERTICAL
            background = SenviaUiChrome.reticlePanelDrawable(
                0xF406151B.toInt(), 0xF8030B0E.toInt(),
                SenviaUiChrome.BORDER_TEAL, SenviaUiChrome.ACCENT_GOLD,
                14f * d, d, topGlowBar = true,
            )
            val p = (12 * d).roundToInt(); setPadding(p, p, p, p)
        }
        val top = LinearLayout(activity).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL }
        top.addView(TextView(activity).apply {
            text = entry.title
            typeface = Typeface.create(tf, Typeface.BOLD); textSize = 12.2f
            setTextColor(SenviaUiChrome.SPECULAR_CYAN)
            layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
        })
        top.addView(Button(activity).apply {
            text = "✕ Close"; isAllCaps = false; textSize = 10.5f
            minHeight = 0; minimumHeight = 0
            setPadding((10 * d).roundToInt(), (5 * d).roundToInt(), (10 * d).roundToInt(), (5 * d).roundToInt())
            background = SenviaUiChrome.roundedPanel(0xFF281216.toInt(), 0xFFEF4444.toInt(), 8f * d, 1)
            setTextColor(Color.WHITE)
            setOnClickListener { lb.dismiss() }
        })
        box.addView(top)
        box.addView(ImageView(activity).apply {
            setImageBitmap(bmp)
            scaleType = ImageView.ScaleType.FIT_CENTER
            adjustViewBounds = true
            layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, (dm.heightPixels * 0.42f).roundToInt()).apply {
                topMargin = (8 * d).roundToInt(); bottomMargin = (6 * d).roundToInt()
            }
        })
        box.addView(TextView(activity).apply {
            text = entry.photoCaption
            typeface = Typeface.MONOSPACE; textSize = 9.4f
            setTextColor(SenviaUiChrome.ACCENT_GOLD)
        })
        box.addView(ScrollView(activity).apply {
            layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, (dm.heightPixels * 0.22f).roundToInt()).apply {
                topMargin = (6 * d).roundToInt()
            }
            addView(TextView(activity).apply {
                text = entry.bodyText
                typeface = Typeface.MONOSPACE; textSize = 9.4f
                setTextColor(SenviaUiChrome.TEXT_ICE)
                setTextIsSelectable(true)
            })
        })
        lb.setContentView(box)
        lb.window?.setLayout((dm.widthPixels * 0.95f).roundToInt(), ViewGroup.LayoutParams.WRAP_CONTENT)
        lb.show()
    }

    private class FieldPlateCanvasView(context: Context) : View(context) {
        var plateKind: String = "LEAF"
            set(value) { field = value; invalidate() }
        var imageAssetPath: String = ""
            set(value) { field = value; photoBitmap = loadPlateBitmap(context, value); invalidate() }
        var photoCaption: String = ""
            set(value) { field = value; invalidate() }
        var showDiagramOverlay: Boolean = false
            set(value) { field = value; invalidate() }
        var photoBitmap: Bitmap? = null
            private set

        private val bg = Paint().apply { color = 0xFF0A1D24.toInt() }
        private val imgPaint = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG)
        private val line = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE; strokeWidth = 2.4f; color = SenviaUiChrome.ACCENT_GOLD }
        private val fill = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.FILL; color = 0xFF2B6B70.toInt() }
        private val capPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { typeface = Typeface.MONOSPACE; color = 0xFFF2FAFB.toInt() }
        private val path = Path()
        private val clipPath = Path()
        private val srcRect = Rect()
        private val dstRect = RectF()

        override fun onDraw(canvas: Canvas) {
            val w = width.toFloat().coerceAtLeast(10f)
            val h = height.toFloat().coerceAtLeast(10f)
            val d = resources.displayMetrics.density.coerceAtLeast(1f)
            val cx = w * 0.5f; val cy = h * 0.5f
            val r = 10f * d
            dstRect.set(0f, 0f, w, h)
            clipPath.reset(); clipPath.addRoundRect(dstRect, r, r, Path.Direction.CW)
            canvas.save()
            canvas.clipPath(clipPath)
            canvas.drawRect(dstRect, bg)

            val bmp = photoBitmap
            if (bmp != null && !bmp.isRecycled) {
                val bmpRatio = bmp.width.toFloat() / bmp.height.coerceAtLeast(1).toFloat()
                val viewRatio = w / h
                if (bmpRatio > viewRatio) {
                    val cropW = (bmp.height * viewRatio).roundToInt().coerceIn(1, bmp.width)
                    val sx = (bmp.width - cropW) / 2
                    srcRect.set(sx, 0, sx + cropW, bmp.height)
                } else {
                    val cropH = (bmp.width / viewRatio).roundToInt().coerceIn(1, bmp.height)
                    val sy = ((bmp.height - cropH) * 0.38f).roundToInt().coerceIn(0, bmp.height - cropH)
                    srcRect.set(0, sy, bmp.width, sy + cropH)
                }
                canvas.drawBitmap(bmp, srcRect, dstRect, imgPaint)
                // Dim slightly if user toggles schematic overlay
                if (showDiagramOverlay) {
                    fill.shader = null
                    fill.color = 0xAA041116.toInt()
                    canvas.drawRect(dstRect, fill)
                }
            }

            // Vector diagram shown either when image missing OR when user toggles [Overlay]
            if (bmp == null || bmp.isRecycled || showDiagramOverlay) {
                line.strokeWidth = 2.1f * d
                when (plateKind) {
                    "LEAF" -> {
                        path.reset()
                        path.moveTo(cx - 48f * d, cy + 28f * d)
                        path.quadTo(cx - 14f * d, cy - 38f * d, cx + 52f * d, cy - 26f * d)
                        path.quadTo(cx + 22f * d, cy + 36f * d, cx - 48f * d, cy + 28f * d)
                        fill.color = 0xBB2E6B47.toInt(); canvas.drawPath(path, fill)
                        line.color = 0xFFA7F3D0.toInt(); canvas.drawPath(path, line)
                        canvas.drawLine(cx - 48f * d, cy + 28f * d, cx + 44f * d, cy - 20f * d, line)
                    }
                    "ADOBE_BOND" -> {
                        val bw = 36f * d; val bh = 16f * d
                        for (row in 0..3) {
                            val off = if ((row and 1) == 1) bw * 0.5f else 0f
                            for (c in -2..2) {
                                val lx = cx + c * (bw + 3f * d) + off - bw * 0.5f
                                val ty = cy - 34f * d + row * (bh + 3f * d)
                                fill.color = if ((row + c) % 2 == 0) 0xCCB8764C.toInt() else 0xCCA3623D.toInt()
                                canvas.drawRect(lx, ty, lx + bw, ty + bh, fill)
                                line.color = 0xFF6B4128.toInt(); canvas.drawRect(lx, ty, lx + bw, ty + bh, line)
                            }
                        }
                    }
                    "TRACK" -> {
                        fill.color = 0xCCD9A66A.toInt()
                        canvas.drawOval(cx - 20f * d, cy + 2f * d, cx + 20f * d, cy + 30f * d, fill)
                        for ((tx, ty) in listOf(-24f to -14f, -8f to -28f, 10f to -28f, 24f to -14f)) {
                            canvas.drawCircle(cx + tx * d, cy + ty * d, 8.5f * d, fill)
                        }
                    }
                    "SOLSTICE" -> {
                        line.color = SenviaUiChrome.ACCENT_GOLD
                        canvas.drawCircle(cx, cy + 4f * d, 32f * d, line)
                        val azRad = -Math.toRadians(51.2)
                        canvas.drawLine(cx, cy + 4f * d, cx + (cos(azRad) * 44f * d).toFloat(), cy + 4f * d + (sin(azRad) * 44f * d).toFloat(), line)
                        fill.color = 0xFFFACC15.toInt()
                        canvas.drawCircle(cx + (cos(azRad) * 44f * d).toFloat(), cy + 4f * d + (sin(azRad) * 44f * d).toFloat(), 5.5f * d, fill)
                    }
                    "COMPASS" -> {
                        line.color = SenviaUiChrome.PRIMARY_CYAN
                        canvas.drawCircle(cx, cy, 30f * d, line)
                        canvas.drawLine(cx, cy - 36f * d, cx, cy + 36f * d, line)
                        canvas.drawLine(cx - 36f * d, cy, cx + 36f * d, cy, line)
                        fill.color = 0xFFEF4444.toInt()
                        path.reset(); path.moveTo(cx, cy - 26f * d); path.lineTo(cx - 7f * d, cy); path.lineTo(cx + 7f * d, cy); path.close()
                        canvas.drawPath(path, fill)
                    }
                    "DODECAGRAM" -> {
                        val rD = 36f * d
                        line.color = SenviaUiChrome.ACCENT_GOLD
                        canvas.drawCircle(cx, cy, rD + 4f * d, line)
                        line.color = SenviaUiChrome.PRIMARY_CYAN
                        for (m in 0 until 12) {
                            val a0 = -Math.PI / 2.0 + m * (2.0 * Math.PI / 12.0)
                            val a1 = -Math.PI / 2.0 + ((m + 5) % 12) * (2.0 * Math.PI / 12.0)
                            canvas.drawLine(
                                cx + (cos(a0) * rD).toFloat(), cy + (sin(a0) * rD).toFloat(),
                                cx + (cos(a1) * rD).toFloat(), cy + (sin(a1) * rD).toFloat(),
                                line,
                            )
                        }
                        fill.color = 0xFFFACC15.toInt()
                        canvas.drawCircle(cx, cy, 4f * d, fill)
                    }
                    else -> {
                        fill.color = 0xFFD99B26.toInt()
                        canvas.drawRoundRect(cx - 14f * d, cy + 2f * d, cx + 14f * d, cy + 30f * d, 4f * d, 4f * d, fill)
                        fill.color = 0xFFFACC15.toInt()
                        canvas.drawOval(cx - 8f * d, cy - 28f * d, cx + 8f * d, cy + 4f * d, fill)
                    }
                }
            }

            // Bottom gradient scrim + caption / provenance indicator
            fill.shader = LinearGradient(0f, h * 0.58f, 0f, h, 0x00000000, 0xDA030D12.toInt(), Shader.TileMode.CLAMP)
            canvas.drawRect(0f, h * 0.58f, w, h, fill)
            fill.shader = null
            capPaint.textSize = 8.4f * d
            capPaint.color = if (bmp != null) 0xFF7CE8F8.toInt() else SenviaUiChrome.ACCENT_GOLD
            val badge = if (bmp != null) "● AUTHENTIC PLATE  •  TAP TO ZOOM" else "◆ SCHEMATIC PLATE"
            canvas.drawText(badge, 9f * d, h - 18f * d, capPaint)
            capPaint.textSize = 8.8f * d
            capPaint.color = 0xFFEAF8FA.toInt()
            val trimmed = if (photoCaption.length > 52) photoCaption.take(51) + "…" else photoCaption
            canvas.drawText(trimmed, 9f * d, h - 6.5f * d, capPaint)

            canvas.restore()

            // Outer frame + Cognitive Architecture `[ ]` corner reticle ticks
            line.strokeWidth = 1.2f * d
            line.color = SenviaUiChrome.BORDER_TEAL
            canvas.drawRoundRect(1f, 1f, w - 1f, h - 1f, r, r, line)
            val tk = 9f * d
            line.color = SenviaUiChrome.ACCENT_GOLD
            line.strokeWidth = 1.6f * d
            canvas.drawLine(3f * d, 3f * d, 3f * d + tk, 3f * d, line)
            canvas.drawLine(3f * d, 3f * d, 3f * d, 3f * d + tk, line)
            canvas.drawLine(w - 3f * d, 3f * d, w - 3f * d - tk, 3f * d, line)
            canvas.drawLine(w - 3f * d, 3f * d, w - 3f * d, 3f * d + tk, line)
            canvas.drawLine(3f * d, h - 3f * d, 3f * d + tk, h - 3f * d, line)
            canvas.drawLine(3f * d, h - 3f * d, 3f * d, h - 3f * d - tk, line)
            canvas.drawLine(w - 3f * d, h - 3f * d, w - 3f * d - tk, h - 3f * d, line)
            canvas.drawLine(w - 3f * d, h - 3f * d, w - 3f * d, h - 3f * d - tk, line)
        }
    }

    fun showFieldGuidesDialog(
        activity: Activity,
        tf: Typeface,
        initialVolumeId: String? = null,
        onNavigateBiome: ((GroveBiomeEnvironment) -> Unit)? = null,
        onLaunchCabLive: ((String) -> Unit)? = null,
    ) {
        val d = activity.resources.displayMetrics.density.coerceAtLeast(1f)
        val dm = activity.resources.displayMetrics
        val dialog = Dialog(activity)
        dialog.requestWindowFeature(Window.FEATURE_NO_TITLE)
        dialog.window?.setBackgroundDrawable(ColorDrawable(Color.TRANSPARENT))

        val root = LinearLayout(activity).apply {
            orientation = LinearLayout.VERTICAL
            background = SenviaUiChrome.reticlePanelDrawable(
                0xF6081A22.toInt(), 0xFA040E13.toInt(),
                SenviaUiChrome.BORDER_TEAL, SenviaUiChrome.ACCENT_GOLD,
                14f * d, d, topGlowBar = true,
            )
            val p = (10f * d).roundToInt(); setPadding(p, p, p, p)
        }
        val hdr = LinearLayout(activity).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL }
        hdr.addView(LinearLayout(activity).apply {
            orientation = LinearLayout.VERTICAL
            layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
            addView(TextView(activity).apply {
                text = "📖 FIELD GUIDES & HANDBOOKS"
                typeface = Typeface.create(tf, Typeface.BOLD); textSize = 12.2f
                setTextColor(SenviaUiChrome.ACCENT_GOLD)
            })
            addView(SenviaUiChrome.provenanceStatusPill(activity, "GROUNDED FIELD ARCHIVE", 0xFF34D399.toInt(), tf).apply {
                layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
                    topMargin = (2 * d).roundToInt()
                }
            })
        })
        hdr.addView(Button(activity).apply {
            text = "✕ Done"; isAllCaps = false; textSize = 11f
            minHeight = 0; minimumHeight = 0
            setPadding((10 * d).roundToInt(), (6 * d).roundToInt(), (10 * d).roundToInt(), (6 * d).roundToInt())
            background = SenviaUiChrome.roundedPanel(0xFF281216.toInt(), 0xFFEF4444.toInt(), 9f * d, 1)
            setTextColor(Color.WHITE)
            setOnClickListener { dialog.dismiss() }
        })
        root.addView(hdr)

        var volIdx = VOLUMES.indexOfFirst { it.id == initialVolumeId }.coerceAtLeast(0)
        var entryIdx = 0

        val volScroll = HorizontalScrollView(activity).apply { isHorizontalScrollBarEnabled = false; setPadding(0, (6 * d).roundToInt(), 0, (4 * d).roundToInt()) }
        val volRow = LinearLayout(activity).apply { orientation = LinearLayout.HORIZONTAL }
        volScroll.addView(volRow)
        root.addView(volScroll)

        val entryScroll = HorizontalScrollView(activity).apply { isHorizontalScrollBarEnabled = false; setPadding(0, 0, 0, (6 * d).roundToInt()) }
        val entryRow = LinearLayout(activity).apply { orientation = LinearLayout.HORIZONTAL }
        entryScroll.addView(entryRow)
        root.addView(entryScroll)

        val plateHost = FrameLayout(activity).apply {
            layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, (154 * d).roundToInt()).apply {
                bottomMargin = (6 * d).roundToInt()
            }
        }
        val plate = FieldPlateCanvasView(activity).apply {
            layoutParams = FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT)
        }
        val overlayToggle = Button(activity).apply {
            text = "📐 Overlay"
            typeface = tf; textSize = 8.4f; isAllCaps = false
            minHeight = 0; minimumHeight = 0; minWidth = 0; minimumWidth = 0
            setPadding((7 * d).roundToInt(), (3 * d).roundToInt(), (7 * d).roundToInt(), (3 * d).roundToInt())
            background = SenviaUiChrome.roundedPanel(0xCC061820.toInt(), SenviaUiChrome.PRIMARY_CYAN, 7f * d, 1)
            setTextColor(SenviaUiChrome.PRIMARY_CYAN)
            layoutParams = FrameLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT, Gravity.TOP or Gravity.END).apply {
                topMargin = (7 * d).roundToInt(); rightMargin = (7 * d).roundToInt()
            }
            setOnClickListener {
                plate.showDiagramOverlay = !plate.showDiagramOverlay
                text = if (plate.showDiagramOverlay) "📷 Photo" else "📐 Overlay"
                setTextColor(if (plate.showDiagramOverlay) SenviaUiChrome.ACCENT_GOLD else SenviaUiChrome.PRIMARY_CYAN)
            }
        }
        plateHost.addView(plate)
        plateHost.addView(overlayToggle)
        root.addView(plateHost)

        val bodyTv = TextView(activity).apply {
            typeface = Typeface.MONOSPACE; textSize = 9.8f
            setTextColor(SenviaUiChrome.TEXT_ICE)
            setTextIsSelectable(true)
        }
        val titleTv = TextView(activity).apply {
            typeface = Typeface.create(tf, Typeface.BOLD); textSize = 12f
            setTextColor(SenviaUiChrome.PRIMARY_CYAN)
        }
        val subTv = TextView(activity).apply {
            typeface = tf; textSize = 9.6f
            setTextColor(SenviaUiChrome.ACCENT_GOLD)
            setPadding(0, 0, 0, (6 * d).roundToInt())
        }
        val bodyScroll = ScrollView(activity).apply {
            layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, (dm.heightPixels * 0.30f).roundToInt().coerceIn((160 * d).roundToInt(), (290 * d).roundToInt()))
            addView(LinearLayout(activity).apply {
                orientation = LinearLayout.VERTICAL
                addView(titleTv); addView(subTv); addView(bodyTv)
            })
        }
        root.addView(bodyScroll)

        val actRow = LinearLayout(activity).apply { orientation = LinearLayout.HORIZONTAL; setPadding(0, (8 * d).roundToInt(), 0, 0) }
        root.addView(actRow)
        root.addView(TextView(activity).apply {
            text = "OBSERVE  •  UNDERSTAND  •  CONNECT  •  BUILD  •  PRESERVE"
            typeface = Typeface.MONOSPACE; textSize = 7.4f; gravity = Gravity.CENTER
            setTextColor(SenviaUiChrome.MUTED_SLATE)
            setPadding(0, (7 * d).roundToInt(), 0, (1 * d).roundToInt())
        })

        fun render() {
            val vol = VOLUMES[volIdx]
            entryIdx = entryIdx.coerceIn(0, vol.entries.lastIndex)
            val entry = vol.entries[entryIdx]
            volRow.removeAllViews()
            VOLUMES.forEachIndexed { idx, v ->
                val sel = idx == volIdx
                volRow.addView(Button(activity).apply {
                    text = v.title; typeface = tf; textSize = 9.8f; isAllCaps = false
                    minHeight = 0; minimumHeight = 0
                    setPadding((9 * d).roundToInt(), (6 * d).roundToInt(), (9 * d).roundToInt(), (6 * d).roundToInt())
                    background = if (sel) {
                        SenviaUiChrome.reticlePanelDrawable(0xFF174A54.toInt(), 0xFF0A242B.toInt(), SenviaUiChrome.BORDER_TEAL, SenviaUiChrome.ACCENT_GOLD, 9f * d, d, topGlowBar = true)
                    } else {
                        SenviaUiChrome.roundedPanel(0xFF0A1D24.toInt(), SenviaUiChrome.BORDER_TEAL, 9f * d, 1)
                    }
                    setTextColor(if (sel) SenviaUiChrome.ACCENT_GOLD else SenviaUiChrome.TEXT_ICE)
                    layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply { rightMargin = (4 * d).roundToInt() }
                    setOnClickListener { volIdx = idx; entryIdx = 0; render() }
                })
            }
            entryRow.removeAllViews()
            vol.entries.forEachIndexed { idx, e ->
                val sel = idx == entryIdx
                entryRow.addView(Button(activity).apply {
                    text = e.title.substringBefore(" ("); typeface = tf; textSize = 9.0f; isAllCaps = false
                    minHeight = 0; minimumHeight = 0
                    setPadding((8 * d).roundToInt(), (5 * d).roundToInt(), (8 * d).roundToInt(), (5 * d).roundToInt())
                    background = if (sel) {
                        SenviaUiChrome.reticlePanelDrawable(0xFF143C42.toInt(), 0xFF082026.toInt(), SenviaUiChrome.BORDER_TEAL, SenviaUiChrome.PRIMARY_CYAN, 8f * d, d, topGlowBar = true)
                    } else {
                        SenviaUiChrome.roundedPanel(0xFF07161C.toInt(), SenviaUiChrome.BORDER_TEAL, 8f * d, 1)
                    }
                    setTextColor(if (sel) SenviaUiChrome.PRIMARY_CYAN else SenviaUiChrome.MUTED_SLATE)
                    layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply { rightMargin = (4 * d).roundToInt() }
                    setOnClickListener { entryIdx = idx; render() }
                })
            }
            plate.plateKind = entry.plateKind
            plate.photoCaption = entry.photoCaption
            plate.imageAssetPath = entry.imageAssetPath
            plate.setOnClickListener {
                plate.photoBitmap?.let { bmp -> showPhotoLightbox(activity, tf, entry, bmp) }
            }
            titleTv.text = entry.title
            subTv.text = entry.subtitle
            bodyTv.text = entry.bodyText
            actRow.removeAllViews()
            entry.cabArchetypeId?.let { archId ->
                actRow.addView(Button(activity).apply {
                    text = "▶ Live Build in CAB"; typeface = tf; textSize = 9.8f; isAllCaps = false
                    minHeight = 0; minimumHeight = 0
                    setPadding((10 * d).roundToInt(), (7 * d).roundToInt(), (10 * d).roundToInt(), (7 * d).roundToInt())
                    background = SenviaUiChrome.roundedPanel(0xFF14392C.toInt(), 0xFF34D399.toInt(), 9f * d, 1)
                    setTextColor(0xFF6EE7B7.toInt())
                    layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f).apply { rightMargin = (5 * d).roundToInt() }
                    setOnClickListener {
                        dialog.dismiss()
                        if (onLaunchCabLive != null) onLaunchCabLive(archId)
                        else SenviaCabGenerativeAssemblyDesigner.showDesignerWalkthroughDialog(activity, tf) { }
                    }
                })
            }
            val bId = entry.targetBiomeId
            val hId = entry.targetHeritageId
            if (bId != null || hId != null) {
                actRow.addView(Button(activity).apply {
                    text = if (hId != null) "🏛 Place in Grove" else "🌍 Visit Biome"
                    typeface = tf; textSize = 9.8f; isAllCaps = false
                    minHeight = 0; minimumHeight = 0
                    setPadding((10 * d).roundToInt(), (7 * d).roundToInt(), (10 * d).roundToInt(), (7 * d).roundToInt())
                    background = SenviaUiChrome.roundedPanel(0xFF173A4A.toInt(), SenviaUiChrome.PRIMARY_CYAN, 9f * d, 1)
                    setTextColor(SenviaUiChrome.PRIMARY_CYAN)
                    layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
                    setOnClickListener {
                        if (hId != null) {
                            com.senvia.workspace.grove.SenviaWorldHeritageAndSiteGrading.activateHeritageOrBiomeSite(
                                com.senvia.workspace.grove.GroveSimulationHub.simulation,
                                hId,
                            )
                            Toast.makeText(activity, "Placed World Heritage monument: $hId", Toast.LENGTH_SHORT).show()
                        } else if (bId != null) {
                            val b = GroveBiomeEnvironment.fromId(bId)
                            com.senvia.workspace.grove.SenviaWorldHeritageAndSiteGrading.activateHeritageOrBiomeSite(
                                com.senvia.workspace.grove.GroveSimulationHub.simulation,
                                null,
                                explicitBiome = b,
                            )
                            onNavigateBiome?.invoke(b)
                            Toast.makeText(activity, "Switched Grove biome: ${b.localeName}", Toast.LENGTH_SHORT).show()
                        }
                        dialog.dismiss()
                    }
                })
            }
        }
        render()
        dialog.setContentView(root)
        dialog.window?.setLayout((dm.widthPixels * 0.94f).roundToInt(), ViewGroup.LayoutParams.WRAP_CONTENT)
        dialog.show()
    }
}
