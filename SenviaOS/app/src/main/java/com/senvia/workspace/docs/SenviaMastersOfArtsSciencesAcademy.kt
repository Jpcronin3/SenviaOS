package com.senvia.workspace.docs

import android.app.Activity
import android.app.AlertDialog
import android.graphics.Typeface
import android.view.ViewGroup
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import com.senvia.workspace.shell.SenviaQuickNavAndAdbStream
import com.senvia.workspace.ui.SenviaUiChrome
import kotlin.math.roundToInt

/**
 * 7-Pillar "Masters of Arts and Sciences, Engineering and Design" unified academy dialog.
 * Connects classical arts, harmonic acoustics, natural philosophy, descriptive geometry,
 * multi-level generative assemblies, circuit callout metrology, and epistemic ethics
 * directly to their live interactive SenviaOS studio walkthroughs.
 */
object SenviaMastersOfArtsSciencesAcademy {

    data class MastersAcademyPillar(
        val pillarNum: Int,
        val disciplineBadge: String,
        val title: String,
        val mastersLineage: String,
        val corePrinciple: String,
        val capstoneExercise: String,
        val targetRoute: String,
        val targetCmd: String,
    )

    val PILLARS: List<MastersAcademyPillar> = listOf(
        MastersAcademyPillar(
            1, "ARTS & DESIGN", "Arts, Light & Proportion",
            "Vitruvius • Leonardo da Vinci • Bauhaus • Dieter Rams",
            "Firmitas, Utilitas, Venustas — honest form, balanced ratio, and tactile clarity.",
            "Paint a procedural UV texture & export a companion .MTL material.",
            "cad_paint", "",
        ),
        MastersAcademyPillar(
            2, "MUSIC & DSP", "Harmonic Acoustics & Composition",
            "J.S. Bach • Clara Schumann • Miles Davis • Wendy Carlos",
            "Clean -6 dBFS headroom, register separation, and zero-aliasing synthesis.",
            "Step through Stages 0–5 to produce the 4-bar I–vi–IV–V étude.",
            "midi_walkthrough", "midi_play_stage_5",
        ),
        MastersAcademyPillar(
            3, "SCIENCE & HISTORY", "Natural Philosophy, Glass & Chemistry",
            "Alhazen • Robert Boyle • van Loon • Rachel Carson",
            "Every claim cross-references OER against primary historical witnesses & field notes.",
            "Inspect composite context frames (Talos/Glass/Aesop) in Predicate Timelines.",
            "timelines", "",
        ),
        MastersAcademyPillar(
            4, "GEOMETRY & CAD", "Descriptive Geometry & Solid Mechanics",
            "Gaspard Monge • Pierre Bézier • Edwin Catmull",
            "Verify watertight manifolds across TOP/FRONT/RIGHT/ISO orthographic views.",
            "Load a 4-View Masters study mesh & run the CAB-01 7-D SI audit.",
            "cad_masters", "cab01_cad_demo",
        ),
        MastersAcademyPillar(
            5, "MANUFACTURING", "Generative Assemblies & Manufacturing",
            "Henry Maudslay • Eli Whitney • Toyota Production System",
            "Choose L0..L4 assembly depth by function; plan Op 10..Op N routing, fits & BOM.",
            "Walk Idea → Napkin Sketch → Materials → L3 Rover Assembly → Rev B refinement.",
            "cab_designer", "cab_design:cell_phone_robot_rover",
        ),
        MastersAcademyPillar(
            6, "ELECTRONICS", "Circuit Design & Callout Metrology",
            "Ohm • Kirchhoff • Claude Shannon • Robert Widlar",
            "Verify nodal voltages via MNA, catch ERC faults early, and issue callouts ①..⑧.",
            "Solve CellBot Power/LDO/E-Stop, inject a fault, export BOM/CPL/PNG & 3D PCB.",
            "circuit_lab", "circuit_load:cellbot_power_and_estop",
        ),
        MastersAcademyPillar(
            7, "ETHICS & ROBOTICS", "Epistemic Humility & Responsible Automata",
            "Aesop • Talos Oral Tradition • William James • James Gibson",
            "Never assume unverified pins or pose (UNDETERMINED_ABSTAIN). Verify before acting.",
            "Turn an abstained robot board into a CRC-16 bench-attested proposition + .INO.",
            "abstain_walkthrough", "abstain_propose:esp32_devkitc_3v3",
        ),
    )

    fun showAcademyDialog(activity: Activity, tf: Typeface) {
        val d = activity.resources.displayMetrics.density.coerceAtLeast(1f)
        val col = LinearLayout(activity).apply {
            orientation = LinearLayout.VERTICAL
            setBackgroundColor(0xFF061318.toInt())
            val p = (12 * d).roundToInt(); setPadding(p, p, p, p)
        }
        col.addView(TextView(activity).apply {
            typeface = tf; textSize = 9.8f; setTextColor(SenviaUiChrome.ACCENT_GOLD)
            text = "Idea → Napkin Sketch → Material → Multi-Level Assembly + Circuit Callouts → CAB-01 & Bench Verification.\nTap any pillar below to launch its live SenviaOS studio:"
            setPadding(0, 0, 0, (8 * d).roundToInt())
        })
        var dlg: AlertDialog? = null
        for (p in PILLARS) {
            val card = LinearLayout(activity).apply {
                orientation = LinearLayout.VERTICAL
                val cp = (10 * d).roundToInt(); setPadding(cp, cp, cp, cp)
                background = SenviaUiChrome.roundedPanel(0xFF0A1D24.toInt(), SenviaUiChrome.BORDER_TEAL, 10f * d, 1)
                layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
                    bottomMargin = (7 * d).roundToInt()
                }
                setOnClickListener {
                    dlg?.dismiss()
                    SenviaQuickNavAndAdbStream.dispatchRoute(activity, p.targetRoute)
                }
            }
            card.addView(TextView(activity).apply {
                typeface = tf; textSize = 10.6f; setTextColor(SenviaUiChrome.PRIMARY_CYAN)
                text = "${p.pillarNum}. [${p.disciplineBadge}] ${p.title}"
            })
            card.addView(TextView(activity).apply {
                typeface = tf; textSize = 9.0f; setTextColor(SenviaUiChrome.TEXT_ICE)
                text = "Lineage: ${p.mastersLineage}\nPrinciple: ${p.corePrinciple}\nCapstone: ${p.capstoneExercise} → route '${p.targetRoute}'"
            })
            col.addView(card)
        }
        dlg = AlertDialog.Builder(activity)
            .setTitle("🏛 Masters of Arts & Sciences, Eng & Design")
            .setView(ScrollView(activity).apply { addView(col) })
            .setPositiveButton("Open MAN(7) Manual") { _, _ ->
                SenviaDocsAndRegistry.openDocsOverlay(activity, "docs/man/masters_arts_sciences.7.txt")
            }
            .setNegativeButton("Close", null)
            .create()
        dlg.show()
    }
}
