package com.senvia.workspace.docs

import android.app.Activity
import android.app.Dialog
import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Path
import android.graphics.Typeface
import android.graphics.drawable.ColorDrawable
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.view.Window
import android.widget.Button
import android.widget.HorizontalScrollView
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import android.widget.Toast
import com.senvia.workspace.cad.SenviaCabGenerativeAssemblyDesigner
import com.senvia.workspace.grove.GroveBiomeEnvironment
import com.senvia.workspace.grove.SenviaBiomeStructuresAndWorldHeritage
import com.senvia.workspace.grove.SenviaNoaaBiomeAndWorldManager
import com.senvia.workspace.ui.SenviaUiChrome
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
            ),
        ),
    )

    private class FieldPlateCanvasView(context: Context) : View(context) {
        var plateKind: String = "LEAF"
            set(value) { field = value; invalidate() }
        private val bg = Paint().apply { color = 0xFF0A1D24.toInt() }
        private val line = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE; strokeWidth = 2.4f; color = SenviaUiChrome.ACCENT_GOLD }
        private val fill = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.FILL; color = 0xFF2B6B70.toInt() }
        private val path = Path()

        override fun onDraw(canvas: Canvas) {
            val w = width.toFloat().coerceAtLeast(10f)
            val h = height.toFloat().coerceAtLeast(10f)
            val d = resources.displayMetrics.density.coerceAtLeast(1f)
            val cx = w * 0.5f; val cy = h * 0.5f
            canvas.drawRoundRect(0f, 0f, w, h, 10f * d, 10f * d, bg)
            line.strokeWidth = 1.2f * d
            line.color = SenviaUiChrome.BORDER_TEAL
            canvas.drawRoundRect(1f, 1f, w - 1f, h - 1f, 10f * d, 10f * d, line)
            line.strokeWidth = 2.1f * d

            when (plateKind) {
                "LEAF" -> {
                    path.reset()
                    path.moveTo(cx - 48f * d, cy + 28f * d)
                    path.quadTo(cx - 14f * d, cy - 38f * d, cx + 52f * d, cy - 26f * d)
                    path.quadTo(cx + 22f * d, cy + 36f * d, cx - 48f * d, cy + 28f * d)
                    fill.color = 0xFF2E6B47.toInt(); canvas.drawPath(path, fill)
                    line.color = 0xFFA7F3D0.toInt(); canvas.drawPath(path, line)
                    canvas.drawLine(cx - 48f * d, cy + 28f * d, cx + 44f * d, cy - 20f * d, line)
                }
                "ADOBE_BOND" -> {
                    val bw = 36f * d; val bh = 16f * d
                    for (r in 0..3) {
                        val off = if ((r and 1) == 1) bw * 0.5f else 0f
                        for (c in -2..2) {
                            val lx = cx + c * (bw + 3f * d) + off - bw * 0.5f
                            val ty = cy - 34f * d + r * (bh + 3f * d)
                            fill.color = if ((r + c) % 2 == 0) 0xFFB8764C.toInt() else 0xFFA3623D.toInt()
                            canvas.drawRect(lx, ty, lx + bw, ty + bh, fill)
                            line.color = 0xFF6B4128.toInt(); canvas.drawRect(lx, ty, lx + bw, ty + bh, line)
                        }
                    }
                }
                "TRACK" -> {
                    fill.color = 0xFFD9A66A.toInt()
                    canvas.drawOval(cx - 20f * d, cy + 2f * d, cx + 20f * d, cy + 30f * d, fill)
                    val toes = listOf(-24f to -14f, -8f to -28f, 10f to -28f, 24f to -14f)
                    for ((tx, ty) in toes) {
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
                else -> {
                    fill.color = 0xFFD99B26.toInt()
                    canvas.drawRoundRect(cx - 14f * d, cy + 2f * d, cx + 14f * d, cy + 30f * d, 4f * d, 4f * d, fill)
                    fill.color = 0xFFFACC15.toInt()
                    canvas.drawOval(cx - 8f * d, cy - 28f * d, cx + 8f * d, cy + 4f * d, fill)
                }
            }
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
            background = SenviaUiChrome.roundedPanel(0xF606151B.toInt(), SenviaUiChrome.ACCENT_GOLD, 14f * d, 2)
            val p = (10f * d).roundToInt(); setPadding(p, p, p, p)
        }
        val hdr = LinearLayout(activity).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL }
        hdr.addView(TextView(activity).apply {
            text = "📖 FIELD GUIDES & HANDBOOKS"
            typeface = Typeface.create(tf, Typeface.BOLD); textSize = 12.6f
            setTextColor(SenviaUiChrome.ACCENT_GOLD)
            layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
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

        val plate = FieldPlateCanvasView(activity).apply {
            layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, (96 * d).roundToInt()).apply {
                bottomMargin = (6 * d).roundToInt()
            }
        }
        root.addView(plate)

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
                    background = SenviaUiChrome.roundedPanel(if (sel) 0xFF174A54.toInt() else 0xFF0A1D24.toInt(), if (sel) SenviaUiChrome.ACCENT_GOLD else SenviaUiChrome.BORDER_TEAL, 9f * d, if (sel) 2 else 1)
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
                    background = SenviaUiChrome.roundedPanel(if (sel) 0xFF143C42.toInt() else 0xFF07161C.toInt(), if (sel) SenviaUiChrome.PRIMARY_CYAN else SenviaUiChrome.BORDER_TEAL, 8f * d, 1)
                    setTextColor(if (sel) SenviaUiChrome.PRIMARY_CYAN else SenviaUiChrome.MUTED_SLATE)
                    layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply { rightMargin = (4 * d).roundToInt() }
                    setOnClickListener { entryIdx = idx; render() }
                })
            }
            plate.plateKind = entry.plateKind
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
