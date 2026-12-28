package com.senvia.workspace.cad

import android.app.Activity
import android.app.AlertDialog
import android.content.Context
import android.graphics.Canvas
import android.graphics.DashPathEffect
import android.graphics.Paint
import android.graphics.Path
import android.graphics.Typeface
import android.text.InputType
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.view.ViewGroup
import android.widget.Button
import android.widget.EditText
import android.widget.HorizontalScrollView
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import android.widget.Toast
import com.senvia.workspace.android.AndroidWorkspaceStorage
import com.senvia.workspace.ui.SenviaUiChrome
import java.io.File
import java.nio.charset.StandardCharsets
import java.util.Locale
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt
import kotlin.math.sin
import kotlin.math.sqrt

enum class CadSketchProcessMode(val shortLabel: String, val hint: String) {
    REVOLVE_LATHE_360(
        "🏺 Lathe 360°",
        "Draw the RIGHT half silhouette profile (X ≥ 0). It revolves 360° around the gold centerline.",
    ),
    CLOSED_EXTRUDE_BEVEL(
        "⬡ Extrude 2D",
        "Draw or tap a closed 2D outline (convex or concave). Extrudes along ±Z with chamfered bevels.",
    ),
    TUBE_PATH_SWEEP(
        "〰 Sweep Tube",
        "Draw a centerline curve for handles, pipes, hoops, or arches. Sweeps a capped 3D tube.",
    ),
}

/**
 * Interactive 2D-to-3D Stylus & Touch Drawing Process for Senvia CAD Studio:
 *   1. `REVOLVE_LATHE_360`     : Revolves a 2D silhouette curve (r, y) into a watertight 3D solid.
 *   2. `CLOSED_EXTRUDE_BEVEL`  : Shoelace-CCW + ear-clipping triangulation extruded with front/back bevels.
 *   3. `TUBE_PATH_SWEEP`       : Sweeps a circular cross-section along a 2D curve with end caps.
 * Supports multi-layer composition (`➕ Add Layer`) so e.g. a lathed lantern/vessel and a swept bail handle
 * can be sketched together and exported directly as a single Wavefront `.obj` or spawned into Sanctuary Grove.
 */
object SenviaCadSketchAndLatheStudio {

    fun smoothPolylineChaikin(
        pts: List<Pair<Float, Float>>,
        iterations: Int = 1,
        closed: Boolean = false,
    ): List<Pair<Float, Float>> {
        if (pts.size < 3 || iterations <= 0) return pts
        var cur = pts
        repeat(iterations.coerceIn(0, 3)) {
            if (cur.size < 3) return cur
            val next = ArrayList<Pair<Float, Float>>(cur.size * 2)
            if (closed) {
                for (i in cur.indices) {
                    val a = cur[i]
                    val b = cur[(i + 1) % cur.size]
                    next.add((0.75f * a.first + 0.25f * b.first) to (0.75f * a.second + 0.25f * b.second))
                    next.add((0.25f * a.first + 0.75f * b.first) to (0.25f * a.second + 0.75f * b.second))
                }
            } else {
                next.add(cur.first())
                for (i in 0 until cur.size - 1) {
                    val a = cur[i]
                    val b = cur[i + 1]
                    next.add((0.75f * a.first + 0.25f * b.first) to (0.75f * a.second + 0.25f * b.second))
                    next.add((0.25f * a.first + 0.75f * b.first) to (0.25f * a.second + 0.75f * b.second))
                }
                next.add(cur.last())
            }
            cur = next
        }
        return cur
    }

    fun buildLatheMesh(
        title: String,
        profilePts: List<Pair<Float, Float>>,
        radialSegments: Int = 28,
        smoothIterations: Int = 1,
        normalize: Boolean = true,
    ): WavefrontObjMesh {
        val cleaned = ArrayList<Pair<Float, Float>>(profilePts.size)
        for (p in profilePts) {
            val r = abs(p.first).coerceIn(0f, 1.4f)
            val y = p.second.coerceIn(-1.2f, 1.2f)
            if (cleaned.isEmpty() || hypot(r - cleaned.last().first, y - cleaned.last().second) > 0.012f) {
                cleaned.add(r to y)
            }
        }
        require(cleaned.size >= 2) { "Lathe profile needs at least 2 distinct points" }
        val smoothed = if (smoothIterations > 0 && cleaned.size >= 3) {
            smoothPolylineChaikin(cleaned, smoothIterations, closed = false)
        } else {
            cleaned
        }
        val segs = radialSegments.coerceIn(8, 48)
        val nRows = smoothed.size
        val verts = ArrayList<Float>((nRows * segs + 2) * 3)
        val tris = ArrayList<Int>(nRows * segs * 6)

        val ringStart = IntArray(nRows)
        val isPole = BooleanArray(nRows)
        for (row in 0 until nRows) {
            val (rRaw, y) = smoothed[row]
            if (rRaw <= 0.010f) {
                isPole[row] = true
                ringStart[row] = verts.size / 3
                verts.add(0f); verts.add(y); verts.add(0f)
            } else {
                isPole[row] = false
                ringStart[row] = verts.size / 3
                for (s in 0 until segs) {
                    val ang = s * (2.0 * PI / segs).toFloat()
                    verts.add(cos(ang) * rRaw)
                    verts.add(y)
                    verts.add(sin(ang) * rRaw)
                }
            }
        }

        fun addTri(a: Int, b: Int, c: Int) {
            if (a != b && b != c && c != a) {
                tris.add(a); tris.add(b); tris.add(c)
            }
        }

        for (row in 0 until nRows - 1) {
            val s0 = ringStart[row]
            val s1 = ringStart[row + 1]
            val p0 = isPole[row]
            val p1 = isPole[row + 1]
            if (p0 && p1) continue
            for (s in 0 until segs) {
                val sn = (s + 1) % segs
                when {
                    p0 && !p1 -> addTri(s0, s1 + sn, s1 + s)
                    !p0 && p1 -> addTri(s0 + s, s0 + sn, s1)
                    else -> {
                        addTri(s0 + s, s0 + sn, s1 + sn)
                        addTri(s0 + s, s1 + sn, s1 + s)
                    }
                }
            }
        }

        // Watertight center caps when endpoints are open (radius > 0.010f)
        if (!isPole[0]) {
            val botCenter = verts.size / 3
            verts.add(0f); verts.add(smoothed[0].second); verts.add(0f)
            val s0 = ringStart[0]
            for (s in 0 until segs) {
                addTri(botCenter, s0 + s, s0 + ((s + 1) % segs))
            }
        }
        if (!isPole[nRows - 1]) {
            val topCenter = verts.size / 3
            verts.add(0f); verts.add(smoothed[nRows - 1].second); verts.add(0f)
            val sLast = ringStart[nRows - 1]
            for (s in 0 until segs) {
                addTri(topCenter, sLast + ((s + 1) % segs), sLast + s)
            }
        }

        val vArr = FloatArray(verts.size) { verts[it] }
        val tArr = IntArray(tris.size) { tris[it] }
        return SenviaWavefrontObjIo.buildMeshFromRaw(title, vArr, tArr, normalize = normalize)
    }

    private fun signedPolygonArea(pts: List<Pair<Float, Float>>): Float {
        var area = 0f
        val n = pts.size
        for (i in 0 until n) {
            val a = pts[i]
            val b = pts[(i + 1) % n]
            area += a.first * b.second - b.first * a.second
        }
        return area * 0.5f
    }

    private fun cross2D(ax: Float, ay: Float, bx: Float, by: Float, cx: Float, cy: Float): Float =
        (bx - ax) * (cy - ay) - (by - ay) * (cx - ax)

    private fun pointInTri2D(
        px: Float, py: Float,
        ax: Float, ay: Float,
        bx: Float, by: Float,
        cx: Float, cy: Float,
    ): Boolean {
        val c1 = cross2D(ax, ay, bx, by, px, py)
        val c2 = cross2D(bx, by, cx, cy, px, py)
        val c3 = cross2D(cx, cy, ax, ay, px, py)
        return c1 >= -1e-5f && c2 >= -1e-5f && c3 >= -1e-5f
    }

    private fun triangulateCcwEarClip(ccw: List<Pair<Float, Float>>): IntArray {
        val n = ccw.size
        if (n < 3) return IntArray(0)
        val idx = MutableList(n) { it }
        val out = ArrayList<Int>((n - 2) * 3)
        var guard = 0
        while (idx.size > 3 && guard < n * n + 8) {
            guard++
            var clipped = false
            val m = idx.size
            for (i in 0 until m) {
                val iPrev = idx[(i + m - 1) % m]
                val iCur = idx[i]
                val iNext = idx[(i + 1) % m]
                val a = ccw[iPrev]; val b = ccw[iCur]; val c = ccw[iNext]
                if (cross2D(a.first, a.second, b.first, b.second, c.first, c.second) <= 1e-6f) continue
                var containsAny = false
                for (k in idx) {
                    if (k == iPrev || k == iCur || k == iNext) continue
                    val p = ccw[k]
                    if (pointInTri2D(p.first, p.second, a.first, a.second, b.first, b.second, c.first, c.second)) {
                        containsAny = true
                        break
                    }
                }
                if (!containsAny) {
                    out.add(iPrev); out.add(iCur); out.add(iNext)
                    idx.removeAt(i)
                    clipped = true
                    break
                }
            }
            if (!clipped) break
        }
        if (idx.size == 3) {
            out.add(idx[0]); out.add(idx[1]); out.add(idx[2])
        } else if (out.isEmpty()) {
            // Convex-fan fallback for self-crossing doodles
            for (i in 1 until n - 1) {
                out.add(0); out.add(i); out.add(i + 1)
            }
        }
        return IntArray(out.size) { out[it] }
    }

    fun buildExtrudedContourMesh(
        title: String,
        contourPts: List<Pair<Float, Float>>,
        depthNorm: Float = 0.28f,
        bevelNorm: Float = 0.032f,
        smoothIterations: Int = 0,
        normalize: Boolean = true,
    ): WavefrontObjMesh {
        val cleaned = ArrayList<Pair<Float, Float>>(contourPts.size)
        for (p in contourPts) {
            if (cleaned.isEmpty() || hypot(p.first - cleaned.last().first, p.second - cleaned.last().second) > 0.015f) {
                cleaned.add(p.first.coerceIn(-1.2f, 1.2f) to p.second.coerceIn(-1.2f, 1.2f))
            }
        }
        if (cleaned.size > 2 && hypot(cleaned.first().first - cleaned.last().first, cleaned.first().second - cleaned.last().second) < 0.02f) {
            cleaned.removeAt(cleaned.lastIndex)
        }
        require(cleaned.size >= 3) { "Extrude contour needs at least 3 points" }
        val smoothed = if (smoothIterations > 0) smoothPolylineChaikin(cleaned, smoothIterations, closed = true) else cleaned
        val ccw = if (signedPolygonArea(smoothed) < 0f) smoothed.reversed() else smoothed
        val n = ccw.size
        var cx = 0f; var cy = 0f
        for (p in ccw) { cx += p.first; cy += p.second }
        cx /= n; cy /= n

        val halfD = (depthNorm * 0.5f).coerceIn(0.04f, 0.9f)
        val bev = bevelNorm.coerceIn(0f, min(halfD * 0.45f, 0.14f))
        val zBack = -halfD
        val zBackMid = -halfD + bev
        val zFrontMid = halfD - bev
        val zFront = halfD

        // 4 rings: back bevel cap, back body, front body, front bevel cap
        val bevelScale = if (bev > 1e-4f) 0.91f else 1.0f
        val verts = FloatArray(n * 4 * 3)
        fun writeRing(ringIdx: Int, z: Float, scale: Float) {
            val base = ringIdx * n * 3
            for (i in 0 until n) {
                val px = cx + (ccw[i].first - cx) * scale
                val py = cy + (ccw[i].second - cy) * scale
                verts[base + i * 3] = px
                verts[base + i * 3 + 1] = py
                verts[base + i * 3 + 2] = z
            }
        }
        writeRing(0, zBack, bevelScale)
        writeRing(1, zBackMid, 1.0f)
        writeRing(2, zFrontMid, 1.0f)
        writeRing(3, zFront, bevelScale)

        val capTris = triangulateCcwEarClip(ccw)
        val tris = ArrayList<Int>(capTris.size * 2 + n * 18)
        // Back cap (CW looking from +Z so outward normal points -Z)
        for (t in capTris.indices step 3) {
            tris.add(capTris[t]); tris.add(capTris[t + 2]); tris.add(capTris[t + 1])
        }
        // Front cap (CCW looking from +Z)
        val frontBase = 3 * n
        for (t in capTris.indices step 3) {
            tris.add(frontBase + capTris[t]); tris.add(frontBase + capTris[t + 1]); tris.add(frontBase + capTris[t + 2])
        }
        // Side + bevel strips connecting rings 0->1->2->3
        for (r in 0 until 3) {
            val b0 = r * n
            val b1 = (r + 1) * n
            for (i in 0 until n) {
                val j = (i + 1) % n
                tris.add(b0 + i); tris.add(b0 + j); tris.add(b1 + j)
                tris.add(b0 + i); tris.add(b1 + j); tris.add(b1 + i)
            }
        }

        val tArr = IntArray(tris.size) { tris[it] }
        return SenviaWavefrontObjIo.buildMeshFromRaw(title, verts, tArr, normalize = normalize)
    }

    fun buildSweptTubeMesh(
        title: String,
        pathPts: List<Pair<Float, Float>>,
        tubeRadiusNorm: Float = 0.045f,
        ringSides: Int = 12,
        smoothIterations: Int = 1,
        normalize: Boolean = true,
    ): WavefrontObjMesh {
        val cleaned = ArrayList<Pair<Float, Float>>(pathPts.size)
        for (p in pathPts) {
            if (cleaned.isEmpty() || hypot(p.first - cleaned.last().first, p.second - cleaned.last().second) > 0.015f) {
                cleaned.add(p.first.coerceIn(-1.2f, 1.2f) to p.second.coerceIn(-1.2f, 1.2f))
            }
        }
        require(cleaned.size >= 2) { "Tube sweep needs at least 2 path points" }
        val smoothed = if (smoothIterations > 0 && cleaned.size >= 3) {
            smoothPolylineChaikin(cleaned, smoothIterations, closed = false)
        } else {
            cleaned
        }
        val nP = smoothed.size
        val sides = ringSides.coerceIn(6, 24)
        val rTube = tubeRadiusNorm.coerceIn(0.012f, 0.25f)
        val verts = FloatArray((nP * sides + 2) * 3)
        val tris = ArrayList<Int>((nP - 1) * sides * 6 + sides * 6)

        for (i in 0 until nP) {
            val prev = smoothed[max(0, i - 1)]
            val next = smoothed[min(nP - 1, i + 1)]
            var tx = next.first - prev.first
            var ty = next.second - prev.second
            val tLen = sqrt(tx * tx + ty * ty).coerceAtLeast(1e-5f)
            tx /= tLen; ty /= tLen
            // Orthonormal cross-section frame in XY plane + Z axis
            val nx = -ty; val ny = tx
            val cur = smoothed[i]
            val base = i * sides * 3
            for (s in 0 until sides) {
                val ang = s * (2.0 * PI / sides).toFloat()
                val ca = cos(ang) * rTube
                val sa = sin(ang) * rTube
                verts[base + s * 3] = cur.first + nx * ca
                verts[base + s * 3 + 1] = cur.second + ny * ca
                verts[base + s * 3 + 2] = sa
            }
        }

        for (i in 0 until nP - 1) {
            val b0 = i * sides
            val b1 = (i + 1) * sides
            for (s in 0 until sides) {
                val sn = (s + 1) % sides
                tris.add(b0 + s); tris.add(b0 + sn); tris.add(b1 + sn)
                tris.add(b0 + s); tris.add(b1 + sn); tris.add(b1 + s)
            }
        }

        // End caps for watertight manifold
        val startCenter = nP * sides
        verts[startCenter * 3] = smoothed.first().first
        verts[startCenter * 3 + 1] = smoothed.first().second
        verts[startCenter * 3 + 2] = 0f
        for (s in 0 until sides) {
            tris.add(startCenter); tris.add((s + 1) % sides); tris.add(s)
        }
        val endCenter = startCenter + 1
        verts[endCenter * 3] = smoothed.last().first
        verts[endCenter * 3 + 1] = smoothed.last().second
        verts[endCenter * 3 + 2] = 0f
        val endBase = (nP - 1) * sides
        for (s in 0 until sides) {
            tris.add(endCenter); tris.add(endBase + s); tris.add(endBase + ((s + 1) % sides))
        }

        val tArr = IntArray(tris.size) { tris[it] }
        return SenviaWavefrontObjIo.buildMeshFromRaw(title, verts, tArr, normalize = normalize)
    }

    fun buildSketchLayerMesh(
        title: String,
        mode: CadSketchProcessMode,
        points: List<Pair<Float, Float>>,
        smoothIterations: Int,
        normalize: Boolean,
    ): WavefrontObjMesh = when (mode) {
        CadSketchProcessMode.REVOLVE_LATHE_360 -> buildLatheMesh(title, points, radialSegments = 28, smoothIterations = smoothIterations, normalize = normalize)
        CadSketchProcessMode.CLOSED_EXTRUDE_BEVEL -> buildExtrudedContourMesh(title, points, depthNorm = 0.28f, bevelNorm = 0.032f, smoothIterations = smoothIterations, normalize = normalize)
        CadSketchProcessMode.TUBE_PATH_SWEEP -> buildSweptTubeMesh(title, points, tubeRadiusNorm = 0.044f, ringSides = 12, smoothIterations = smoothIterations, normalize = normalize)
    }

    fun saveObjToCadStorage(activity: Activity, mesh: WavefrontObjMesh): File {
        val cadDir = File(AndroidWorkspaceStorage(activity).sharedRoot(), "CAD").apply { mkdirs() }
        val slug = mesh.title.lowercase(Locale.US).replace(Regex("[^a-z0-9]+"), "_").trim('_').ifBlank { "sketch_model" }.take(36)
        val out = File(cadDir, "$slug.obj")
        out.writeText(SenviaWavefrontObjIo.exportToWavefrontObjString(mesh), StandardCharsets.UTF_8)
        return out
    }

    fun showSketchTo3dStudioDialog(
        activity: Activity,
        tf: Typeface,
        onApplyMesh: (WavefrontObjMesh, Boolean) -> Unit,
    ) {
        val d = activity.resources.displayMetrics.density.coerceAtLeast(1f)
        val padView = CadSketchDraftingPadView(activity, tf).apply {
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                (292 * d).roundToInt(),
            ).apply {
                topMargin = (6 * d).roundToInt()
                bottomMargin = (6 * d).roundToInt()
            }
        }
        val titleEd = EditText(activity).apply {
            typeface = tf
            textSize = 11.5f
            hint = "Model name (e.g. Sanctuary Oil Vessel)"
            setText("Sanctuary_Oil_Vessel")
            inputType = InputType.TYPE_CLASS_TEXT
            setTextColor(SenviaUiChrome.TEXT_ICE)
            setHintTextColor(0xFF64748B.toInt())
        }
        val statusTv = TextView(activity).apply {
            typeface = tf
            textSize = 10.2f
            setTextColor(SenviaUiChrome.ACCENT_GOLD)
        }
        val hintTv = TextView(activity).apply {
            typeface = tf
            textSize = 9.8f
            setTextColor(SenviaUiChrome.PRIMARY_CYAN)
            text = padView.processMode.hint
        }

        var stagedMesh: WavefrontObjMesh? = null
        var stagedLayers = 0
        var smoothEnabled = true

        fun updateStatus() {
            val ptsN = padView.points.size
            val layerTxt = if (stagedLayers > 0) " • Layers staged: $stagedLayers" else ""
            statusTv.text = "${padView.processMode.shortLabel} • Pts: $ptsN • Smooth: ${if (smoothEnabled) "ON" else "OFF"} • Snap: ${if (padView.snapGrid) "ON" else "OFF"}$layerTxt"
            hintTv.text = padView.processMode.hint
        }

        padView.onPointsChanged = { updateStatus() }

        fun mkPill(label: String, accent: Int, onClick: () -> Unit): Button = Button(activity).apply {
            text = label
            typeface = tf
            textSize = 10.5f
            isAllCaps = false
            minHeight = 0; minimumHeight = 0
            setPadding((9 * d).roundToInt(), (7 * d).roundToInt(), (9 * d).roundToInt(), (7 * d).roundToInt())
            background = SenviaUiChrome.roundedPanel(0xFF0A242E.toInt(), accent, 8f * d, 2)
            setTextColor(0xFFF8FAFC.toInt())
            layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
                marginEnd = (4 * d).roundToInt()
            }
            setOnClickListener { onClick() }
        }

        val modeScroll = HorizontalScrollView(activity).apply { isHorizontalScrollBarEnabled = false }
        val modeRow = LinearLayout(activity).apply { orientation = LinearLayout.HORIZONTAL }
        lateinit var rebuildModes: () -> Unit
        rebuildModes = {
            modeRow.removeAllViews()
            for (m in CadSketchProcessMode.values()) {
                val active = (padView.processMode == m)
                modeRow.addView(mkPill(m.shortLabel, if (active) SenviaUiChrome.ACCENT_GOLD else SenviaUiChrome.BORDER_TEAL) {
                    padView.processMode = m
                    rebuildModes()
                    updateStatus()
                    padView.invalidate()
                })
            }
        }
        modeScroll.addView(modeRow)
        rebuildModes()

        val toolScroll = HorizontalScrollView(activity).apply {
            isHorizontalScrollBarEnabled = false
            setPadding(0, (5 * d).roundToInt(), 0, 0)
        }
        val toolRow = LinearLayout(activity).apply { orientation = LinearLayout.HORIZONTAL }
        toolRow.addView(mkPill("〰 Smooth", SenviaUiChrome.PRIMARY_CYAN) {
            smoothEnabled = !smoothEnabled
            updateStatus()
        })
        toolRow.addView(mkPill("◎ Grid Snap", SenviaUiChrome.BORDER_TEAL) {
            padView.snapGrid = !padView.snapGrid
            updateStatus()
            padView.invalidate()
        })
        toolRow.addView(mkPill("↩ Undo", 0xFFF59E0B.toInt()) {
            padView.undoLastPoint()
        })
        toolRow.addView(mkPill("🗑 Clear", 0xFFEF4444.toInt()) {
            padView.clearPoints()
        })
        toolRow.addView(mkPill("✋ Stylus", 0xFF38BDF8.toInt()) {
            padView.palmRejectFinger = !padView.palmRejectFinger
            updateStatus()
            Toast.makeText(
                activity,
                "Stylus-only palm rejection: ${if (padView.palmRejectFinger) "ON" else "OFF"}",
                Toast.LENGTH_SHORT,
            ).show()
        })
        toolRow.addView(mkPill("➕ Add Layer", 0xFF34D399.toInt()) {
            val baseName = titleEd.text?.toString()?.trim().orEmpty().ifBlank { "Sketch_Model" }
            val minPts = if (padView.processMode == CadSketchProcessMode.CLOSED_EXTRUDE_BEVEL) 3 else 2
            if (padView.points.size < minPts) {
                Toast.makeText(activity, "Draw at least $minPts points before adding a layer.", Toast.LENGTH_SHORT).show()
                return@mkPill
            }
            val layerMesh = buildSketchLayerMesh(
                title = "${baseName}_L${stagedLayers + 1}",
                mode = padView.processMode,
                points = padView.points,
                smoothIterations = if (smoothEnabled) 1 else 0,
                normalize = false,
            )
            stagedMesh = if (stagedMesh == null) {
                layerMesh
            } else {
                SenviaWavefrontObjIo.mergeMeshes(stagedMesh!!, layerMesh, offsetX = 0f, offsetY = 0f, offsetZ = 0f, importScale = 1.0f).first
            }
            stagedLayers++
            padView.commitGhostOverlay()
            padView.clearPoints()
            updateStatus()
            Toast.makeText(activity, "➕ Staged layer #$stagedLayers (${layerMesh.triangleCount} tris)", Toast.LENGTH_SHORT).show()
        })
        toolScroll.addView(toolRow)

        fun assembleFinalMesh(): WavefrontObjMesh? {
            val baseName = titleEd.text?.toString()?.trim().orEmpty().ifBlank { "Sketch_Model" }
            val minPts = if (padView.processMode == CadSketchProcessMode.CLOSED_EXTRUDE_BEVEL) 3 else 2
            val activeLayer = if (padView.points.size >= minPts) {
                buildSketchLayerMesh(
                    title = if (stagedLayers == 0) baseName else "${baseName}_L${stagedLayers + 1}",
                    mode = padView.processMode,
                    points = padView.points,
                    smoothIterations = if (smoothEnabled) 1 else 0,
                    normalize = false,
                )
            } else {
                null
            }
            val combined = when {
                stagedMesh != null && activeLayer != null ->
                    SenviaWavefrontObjIo.mergeMeshes(stagedMesh!!, activeLayer, offsetX = 0f, offsetY = 0f, offsetZ = 0f, importScale = 1.0f).first
                stagedMesh != null -> stagedMesh!!
                activeLayer != null -> activeLayer
                else -> return null
            }
            return SenviaWavefrontObjIo.buildMeshFromRaw(baseName, combined.verticesXYZ, combined.triIndices, normalize = true)
        }

        val root = LinearLayout(activity).apply {
            orientation = LinearLayout.VERTICAL
            setPadding((12 * d).roundToInt(), (8 * d).roundToInt(), (12 * d).roundToInt(), (6 * d).roundToInt())
            addView(titleEd)
            addView(modeScroll)
            addView(hintTv)
            addView(padView)
            addView(statusTv)
            addView(toolScroll)
        }
        val scrollWrap = ScrollView(activity).apply { addView(root) }
        updateStatus()

        AlertDialog.Builder(activity)
            .setTitle("✏ Draw 2D → 3D CAD Studio")
            .setView(scrollWrap)
            .setPositiveButton("✓ Build 3D (Replace)") { _, _ ->
                val built = assembleFinalMesh()
                if (built == null) {
                    Toast.makeText(activity, "Draw a profile or contour first.", Toast.LENGTH_SHORT).show()
                } else {
                    val saved = runCatching { saveObjToCadStorage(activity, built) }.getOrNull()
                    SenviaCadCab01PipelineBridge.lastDrawingOrigin = SenviaCadCab01PipelineBridge.CadDrawingOrigin.SKETCH_LATHE_EXTRUDE_SWEEP
                    val audit = SenviaCadCab01PipelineBridge.auditMeshAndDrawings(activity, built, origin = SenviaCadCab01PipelineBridge.CadDrawingOrigin.SKETCH_LATHE_EXTRUDE_SWEEP)
                    onApplyMesh(built, false)
                    Toast.makeText(
                        activity,
                        "✓ Built ${built.title} | ${audit.formatCompactBadge()}" + (saved?.let { " → ${it.name}" } ?: ""),
                        Toast.LENGTH_LONG,
                    ).show()
                }
            }
            .setNeutralButton("⊕ Append to CAD") { _, _ ->
                val built = assembleFinalMesh()
                if (built == null) {
                    Toast.makeText(activity, "Draw a profile or contour first.", Toast.LENGTH_SHORT).show()
                } else {
                    runCatching { saveObjToCadStorage(activity, built) }
                    onApplyMesh(built, true)
                    Toast.makeText(activity, "⊕ Appended ${built.title} (${built.triangleCount} tris)", Toast.LENGTH_SHORT).show()
                }
            }
            .setNegativeButton("Cancel", null)
            .show()
    }
}

class CadSketchDraftingPadView(context: Context, private val tf: Typeface) : View(context) {
    var processMode: CadSketchProcessMode = CadSketchProcessMode.REVOLVE_LATHE_360
    var snapGrid: Boolean = false
    var palmRejectFinger: Boolean = false
    val points = ArrayList<Pair<Float, Float>>()
    private val ghostPolylines = ArrayList<Pair<CadSketchProcessMode, List<Pair<Float, Float>>>>()
    var onPointsChanged: (() -> Unit)? = null

    private val bgPaint = Paint().apply { style = Paint.Style.FILL; color = 0xFF041118.toInt() }
    private val borderPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE; strokeWidth = 2f; color = SenviaUiChrome.BORDER_TEAL }
    private val gridPaint = Paint().apply { style = Paint.Style.STROKE; strokeWidth = 1f; color = 0x2629A0B1 }
    private val axisPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeWidth = 2.2f
        color = SenviaUiChrome.ACCENT_GOLD
        pathEffect = DashPathEffect(floatArrayOf(16f, 8f, 4f, 8f), 0f)
    }
    private val strokePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeCap = Paint.Cap.ROUND
        strokeJoin = Paint.Join.ROUND
        color = SenviaUiChrome.PRIMARY_CYAN
    }
    private val mirrorPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        color = 0x7738BDF8
        pathEffect = DashPathEffect(floatArrayOf(8f, 8f), 0f)
    }
    private val ghostPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        color = 0x5534D399
    }
    private val nodePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.FILL; color = SenviaUiChrome.ACCENT_GOLD }
    private val labelPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = 0xAA93C5FD.toInt(); typeface = tf }
    private val pathScratch = Path()

    fun clearPoints() {
        points.clear()
        onPointsChanged?.invoke()
        invalidate()
    }

    fun undoLastPoint() {
        if (points.isNotEmpty()) {
            points.removeAt(points.lastIndex)
            onPointsChanged?.invoke()
            invalidate()
        }
    }

    fun commitGhostOverlay() {
        if (points.isNotEmpty()) {
            ghostPolylines.add(processMode to ArrayList(points))
        }
        invalidate()
    }

    private fun screenToNorm(sx: Float, sy: Float): Pair<Float, Float> {
        val hw = max(1f, width * 0.5f)
        val hh = max(1f, height * 0.5f)
        val scale = min(hw, hh) * 0.88f
        var nx = ((sx - hw) / scale).coerceIn(-1.0f, 1.0f)
        var ny = (-(sy - hh) / scale).coerceIn(-1.0f, 1.0f)
        if (processMode == CadSketchProcessMode.REVOLVE_LATHE_360 && nx < 0f) {
            nx = abs(nx)
        }
        if (snapGrid) {
            val step = 0.125f
            nx = (nx / step).roundToInt() * step
            ny = (ny / step).roundToInt() * step
        }
        return nx to ny
    }

    private fun normToScreenX(nx: Float): Float = width * 0.5f + nx * min(width, height) * 0.44f
    private fun normToScreenY(ny: Float): Float = height * 0.5f - ny * min(width, height) * 0.44f

    override fun onTouchEvent(event: MotionEvent): Boolean {
        val toolType = event.getToolType(0)
        if (palmRejectFinger && toolType == MotionEvent.TOOL_TYPE_FINGER) {
            return false
        }
        val minStep = if (toolType == MotionEvent.TOOL_TYPE_STYLUS) 0.024f else 0.048f
        val ptCap = if (toolType == MotionEvent.TOOL_TYPE_STYLUS) 240 else 160
        val pt = screenToNorm(event.x, event.y)
        when (event.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                parent?.requestDisallowInterceptTouchEvent(true)
                if (points.isEmpty() || hypot(pt.first - points.last().first, pt.second - points.last().second) > minStep * 0.52f) {
                    points.add(pt)
                    onPointsChanged?.invoke()
                    invalidate()
                }
                return true
            }
            MotionEvent.ACTION_MOVE -> {
                parent?.requestDisallowInterceptTouchEvent(true)
                var added = false
                for (i in 0 until event.historySize) {
                    val hpt = screenToNorm(event.getHistoricalX(i), event.getHistoricalY(i))
                    val lastH = points.lastOrNull()
                    if (lastH == null || hypot(hpt.first - lastH.first, hpt.second - lastH.second) > minStep) {
                        if (points.size < ptCap) {
                            points.add(hpt)
                            added = true
                        }
                    }
                }
                val last = points.lastOrNull()
                if (last == null || hypot(pt.first - last.first, pt.second - last.second) > minStep) {
                    if (points.size < ptCap) {
                        points.add(pt)
                        added = true
                    }
                }
                if (added) {
                    onPointsChanged?.invoke()
                    invalidate()
                }
                return true
            }
            MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                parent?.requestDisallowInterceptTouchEvent(false)
                invalidate()
                return true
            }
        }
        return super.onTouchEvent(event)
    }

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        val w = width.toFloat()
        val h = height.toFloat()
        if (w < 10f || h < 10f) return
        val d = resources.displayMetrics.density.coerceAtLeast(1f)
        strokePaint.strokeWidth = 2.6f * d
        mirrorPaint.strokeWidth = 1.6f * d
        ghostPaint.strokeWidth = 1.8f * d
        labelPaint.textSize = 9.2f * d

        canvas.drawRoundRect(0f, 0f, w, h, 10f * d, 10f * d, bgPaint)
        // ISO drafting grid
        val steps = 8
        for (k in -steps..steps) {
            val v = k * 0.125f
            val gx = normToScreenX(v)
            val gy = normToScreenY(v)
            if (gx in 0f..w) canvas.drawLine(gx, 0f, gx, h, gridPaint)
            if (gy in 0f..h) canvas.drawLine(0f, gy, w, gy, gridPaint)
        }
        // Center Y axis (gold chain-line for lathe revolution axis) & X midline
        canvas.drawLine(w * 0.5f, 0f, w * 0.5f, h, axisPaint)
        canvas.drawLine(0f, h * 0.5f, w, h * 0.5f, gridPaint)
        if (processMode == CadSketchProcessMode.REVOLVE_LATHE_360) {
            canvas.drawText("AXIS X=0", w * 0.5f + 5f * d, 13f * d, labelPaint)
            canvas.drawText("DRAW RIGHT →", w * 0.5f + 6f * d, h - 7f * d, labelPaint)
        } else {
            canvas.drawText("+Y", w * 0.5f + 5f * d, 13f * d, labelPaint)
        }

        // Committed ghost layers
        for ((gMode, gPts) in ghostPolylines) {
            if (gPts.size < 2) continue
            pathScratch.reset()
            pathScratch.moveTo(normToScreenX(gPts[0].first), normToScreenY(gPts[0].second))
            for (i in 1 until gPts.size) pathScratch.lineTo(normToScreenX(gPts[i].first), normToScreenY(gPts[i].second))
            if (gMode == CadSketchProcessMode.CLOSED_EXTRUDE_BEVEL) pathScratch.close()
            canvas.drawPath(pathScratch, ghostPaint)
            if (gMode == CadSketchProcessMode.REVOLVE_LATHE_360) {
                pathScratch.reset()
                pathScratch.moveTo(normToScreenX(-gPts[0].first), normToScreenY(gPts[0].second))
                for (i in 1 until gPts.size) pathScratch.lineTo(normToScreenX(-gPts[i].first), normToScreenY(gPts[i].second))
                canvas.drawPath(pathScratch, ghostPaint)
            }
        }

        // Active curve + mirrored ghost silhouette for Lathe mode
        if (points.isNotEmpty()) {
            pathScratch.reset()
            pathScratch.moveTo(normToScreenX(points[0].first), normToScreenY(points[0].second))
            for (i in 1 until points.size) {
                pathScratch.lineTo(normToScreenX(points[i].first), normToScreenY(points[i].second))
            }
            if (processMode == CadSketchProcessMode.CLOSED_EXTRUDE_BEVEL && points.size >= 3) {
                pathScratch.close()
            }
            canvas.drawPath(pathScratch, strokePaint)

            if (processMode == CadSketchProcessMode.REVOLVE_LATHE_360) {
                pathScratch.reset()
                pathScratch.moveTo(normToScreenX(-points[0].first), normToScreenY(points[0].second))
                for (i in 1 until points.size) {
                    pathScratch.lineTo(normToScreenX(-points[i].first), normToScreenY(points[i].second))
                }
                canvas.drawPath(pathScratch, mirrorPaint)
            }

            for (i in points.indices) {
                if (points.size > 36 && i != 0 && i != points.lastIndex && (i % 4) != 0) continue
                canvas.drawCircle(normToScreenX(points[i].first), normToScreenY(points[i].second), 2.8f * d, nodePaint)
            }
        }
        canvas.drawRoundRect(1f, 1f, w - 1f, h - 1f, 10f * d, 10f * d, borderPaint)
    }
}
