package com.senvia.workspace.stylus

import java.util.Locale
import java.util.zip.CRC32
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.min
import kotlin.math.round
import kotlin.math.sin

/**
 * Senvia Stylus Studio (SSD-001) — Portable Pure-Kotlin Core Models, Input/Palm-Rejection
 * Engine, Bijective Coordinate Transforms, Deterministic Undo/Redo Stack, Lossless
 * `senvia.stylus.document.v1` Codec, and SVG 1.1 Exporter.
 *
 * ZERO `android.*` or `org.json.*` dependencies so Linux, desktop, and host JVM tests
 * run the exact same geometry, nib dynamics, and document format byte-for-byte.
 */
enum class StylusInputSource {
    ACTIVE_STYLUS,
    STYLUS_ERASER,
    TOUCH_FINGER,
    MOUSE_POINTER,
    SYNTHETIC_STAMP,
}

enum class StylusToolKind(
    val id: String,
    val label: String,
    val baseWidthMm: Float,
    val isGeometryTool: Boolean = false,
) {
    TECHNICAL_FINELINER("fineliner", "Fineliner", 0.45f),
    EAGLE_FEATHER_QUILL("quill", "Eagle Quill", 1.35f),
    RIVER_REED_QALAM("reed_qalam", "Reed Qalam", 2.15f),
    CARBON_INK_BRUSH("brush", "Soot Brush", 1.85f),
    WOODBLOCK_TYPESET_STAMP("typeset", "Woodblock Type", 0.60f, isGeometryTool = true),
    GEOMETRY_RULER_LINE("ruler_line", "Ruler Line", 0.42f, isGeometryTool = true),
    GEOMETRY_CIRCLE_ARC("circle", "Compass Circle", 0.42f, isGeometryTool = true),
    CAD_DIMENSION_CALLOUT("dimension", "Dimension (mm)", 0.35f, isGeometryTool = true),
    VECTOR_ERASER("eraser", "Eraser", 4.0f),
}

enum class StylusPaperSubstrate(
    val id: String,
    val label: String,
    val bgArgb: Int,
    val defaultInkArgb: Int,
    val gridArgb: Int,
) {
    ARK_DARK_DRAFTING("ark_dark", "Drafting Slate", 0xFF06151C.toInt(), 0xFFE2F5FA.toInt(), 0x2638BDF8),
    HANDMADE_FLAX_RAG("flax_rag", "Flax Rag Paper", 0xFFF4ECDA.toInt(), 0xFF1F1915.toInt(), 0x287A5B36),
    NILE_PAPYRUS_REED("nile_papyrus", "Nile Papyrus", 0xFFE8D5AD.toInt(), 0xFF281D12.toInt(), 0x2A8A6533),
    JIANGNAN_MULBERRY_XUAN("mulberry_xuan", "Mulberry Xuan", 0xFFF2ECE0.toInt(), 0xFF18181B.toInt(), 0x244B5563),
}

enum class StylusGridMode(val id: String, val label: String, val stepMm: Float) {
    NONE("none", "Plain", 0f),
    ISO_5MM_GRID("iso_5mm", "5mm Grid", 5.0f),
    ISOMETRIC_30DEG("iso_30", "Isometric 30°", 6.0f),
    RULED_MANUSCRIPT("ruled", "Ruled 8mm", 8.0f),
}

data class StylusRawSample(
    val rawXPx: Float,
    val rawYPx: Float,
    val pressure01: Float,
    val tiltRad: Float,
    val orientationRad: Float,
    val touchMajorPx: Float,
    val timestampMs: Long,
    val source: StylusInputSource,
)

data class StylusCanvasPointMm(
    val xMm: Float,
    val yMm: Float,
    val pressure01: Float,
    val tiltRad: Float,
    val orientationRad: Float,
    val widthMm: Float,
    val dtMs: Int,
)

data class StylusViewportTransform(
    val panXMm: Float = 0f,
    val panYMm: Float = 0f,
    val zoom: Float = 1.0f,
    val pxPerMm: Float = 6.0f,
    val worldMetersPerMm: Float = 0.001f,
) {
    fun rawPxToCanvasMm(rawXPx: Float, rawYPx: Float): Pair<Float, Float> {
        val effScale = (pxPerMm * zoom).coerceAtLeast(0.05f)
        return (rawXPx / effScale + panXMm) to (rawYPx / effScale + panYMm)
    }

    fun canvasMmToRawPx(xMm: Float, yMm: Float): Pair<Float, Float> {
        val effScale = (pxPerMm * zoom).coerceAtLeast(0.05f)
        return ((xMm - panXMm) * effScale) to ((yMm - panYMm) * effScale)
    }

    fun canvasMmToWorldM(xMm: Float, yMm: Float): Pair<Float, Float> =
        (xMm * worldMetersPerMm) to (yMm * worldMetersPerMm)

    fun worldMToCanvasMm(wxM: Float, wyM: Float): Pair<Float, Float> {
        val s = worldMetersPerMm.coerceAtLeast(1e-6f)
        return (wxM / s) to (wyM / s)
    }

    fun snapMm(xMm: Float, yMm: Float, grid: StylusGridMode): Pair<Float, Float> {
        if (grid == StylusGridMode.NONE || grid.stepMm <= 0.1f) return xMm to yMm
        val st = grid.stepMm
        return if (grid == StylusGridMode.RULED_MANUSCRIPT) {
            xMm to (round(yMm / st) * st)
        } else {
            (round(xMm / st) * st) to (round(yMm / st) * st)
        }
    }
}

data class StylusVectorStroke(
    val id: String,
    val layerId: String,
    val tool: StylusToolKind,
    val colorArgb: Int,
    val points: List<StylusCanvasPointMm>,
    val createdAtMs: Long,
)

data class StylusGeometryEntity(
    val id: String,
    val layerId: String,
    val kind: String, // "line" | "circle" | "dimension" | "stamp"
    val x0Mm: Float,
    val y0Mm: Float,
    val x1Mm: Float,
    val y1Mm: Float,
    val strokeWidthMm: Float,
    val colorArgb: Int,
    val textLabel: String = "",
)

data class StylusLayer(
    val id: String,
    val name: String,
    val visible: Boolean = true,
    val locked: Boolean = false,
    val opacity01: Float = 1.0f,
    val strokes: MutableList<StylusVectorStroke> = mutableListOf(),
    val entities: MutableList<StylusGeometryEntity> = mutableListOf(),
)

data class StylusDocumentSnapshot(
    val schemaVersion: String,
    val docId: String,
    val title: String,
    val pageWidthMm: Float,
    val pageHeightMm: Float,
    val substrate: StylusPaperSubstrate,
    val gridMode: StylusGridMode,
    val layers: List<StylusLayer>,
    val updatedAtMs: Long,
)

/**
 * Pure-Kotlin input processor with active-stylus palm rejection, touch/mouse fallback,
 * and pressure/tilt calligraphic nib width solver.
 */
class StylusInputEngine(
    var palmRejectionEnabled: Boolean = true,
    val stylusHoldoffWindowMs: Long = 950L,
    val palmMajorThresholdPx: Float = 68f,
) {
    private var lastActiveStylusTimestampMs: Long = Long.MIN_VALUE / 4
    private var sawAnyStylusInSession: Boolean = false

    fun shouldAcceptSample(sample: StylusRawSample): Boolean {
        return when (sample.source) {
            StylusInputSource.ACTIVE_STYLUS, StylusInputSource.STYLUS_ERASER -> {
                sawAnyStylusInSession = true
                lastActiveStylusTimestampMs = max(lastActiveStylusTimestampMs, sample.timestampMs)
                true
            }
            StylusInputSource.MOUSE_POINTER, StylusInputSource.SYNTHETIC_STAMP -> true
            StylusInputSource.TOUCH_FINGER -> {
                if (!palmRejectionEnabled) return true
                if (sample.touchMajorPx >= palmMajorThresholdPx) return false
                if (sawAnyStylusInSession && sample.timestampMs - lastActiveStylusTimestampMs in 0L..stylusHoldoffWindowMs) {
                    return false
                }
                true
            }
        }
    }

    fun convertSample(
        sample: StylusRawSample,
        transform: StylusViewportTransform,
        tool: StylusToolKind,
        prevPoint: StylusCanvasPointMm?,
        prevTimestampMs: Long,
        snapToGrid: StylusGridMode = StylusGridMode.NONE,
    ): StylusCanvasPointMm {
        val (rawXMm, rawYMm) = transform.rawPxToCanvasMm(sample.rawXPx, sample.rawYPx)
        val (xMm, yMm) = if (tool.isGeometryTool) transform.snapMm(rawXMm, rawYMm, snapToGrid) else (rawXMm to rawYMm)
        val p = sample.pressure01.coerceIn(0.08f, 1.0f)
        val tangent = if (prevPoint != null) atan2(yMm - prevPoint.yMm, xMm - prevPoint.xMm) else 0.0f
        val wMm = computeNibStrokeWidthMm(tool, p, sample.tiltRad, sample.orientationRad, tangent)
        val dt = (sample.timestampMs - prevTimestampMs).coerceIn(0L, 5000L).toInt()
        return StylusCanvasPointMm(xMm, yMm, p, sample.tiltRad, sample.orientationRad, wMm, dt)
    }

    companion object {
        /** Computes physical stroke width in millimeters from tool nib physics, pressure, and tilt. */
        fun computeNibStrokeWidthMm(
            tool: StylusToolKind,
            pressure01: Float,
            tiltRad: Float,
            orientationRad: Float,
            strokeTangentRad: Float,
        ): Float {
            val p = pressure01.coerceIn(0.08f, 1.0f)
            val tiltBoost = 1.0f + (tiltRad.coerceIn(0f, 1.2f) / 1.2f) * 0.48f
            return when (tool) {
                StylusToolKind.TECHNICAL_FINELINER -> (tool.baseWidthMm * (0.85f + 0.30f * p)).coerceIn(0.18f, 1.2f)
                StylusToolKind.EAGLE_FEATHER_QUILL -> {
                    val nibAngle = (32.0 * PI / 180.0).toFloat()
                    val edge = 0.24f + 0.76f * abs(sin(strokeTangentRad - nibAngle))
                    (tool.baseWidthMm * edge * (0.45f + 0.95f * p) * tiltBoost).coerceIn(0.22f, 4.2f)
                }
                StylusToolKind.RIVER_REED_QALAM -> {
                    val nibAngle = (38.0 * PI / 180.0).toFloat() + orientationRad * 0.12f
                    val edge = 0.20f + 0.80f * abs(sin(strokeTangentRad - nibAngle))
                    (tool.baseWidthMm * edge * (0.65f + 0.55f * p) * tiltBoost).coerceIn(0.30f, 5.4f)
                }
                StylusToolKind.CARBON_INK_BRUSH -> (tool.baseWidthMm * (0.28f + 1.55f * p) * tiltBoost).coerceIn(0.35f, 7.5f)
                StylusToolKind.VECTOR_ERASER -> tool.baseWidthMm
                else -> tool.baseWidthMm
            }
        }
    }
}

/** Deterministic undo/redo session container over layered vector strokes and geometry entities. */
class StylusDocumentSession(
    var docId: String = "ssd001_untitled",
    var title: String = "Senvia Field Notebook",
    var pageWidthMm: Float = 210f,
    var pageHeightMm: Float = 297f,
    var substrate: StylusPaperSubstrate = StylusPaperSubstrate.ARK_DARK_DRAFTING,
    var gridMode: StylusGridMode = StylusGridMode.ISO_5MM_GRID,
) {
    val layers: MutableList<StylusLayer> = mutableListOf(
        StylusLayer(id = "layer_1", name = "Ink & Notes"),
    )
    var activeLayerIndex: Int = 0
        private set
    private val undoStack = ArrayDeque<StylusDocumentSnapshot>()
    private val redoStack = ArrayDeque<StylusDocumentSnapshot>()
    private var seq: Int = 1

    fun activeLayer(): StylusLayer {
        if (layers.isEmpty()) layers.add(StylusLayer("layer_1", "Ink & Notes"))
        activeLayerIndex = activeLayerIndex.coerceIn(0, layers.lastIndex)
        return layers[activeLayerIndex]
    }

    fun selectLayer(index: Int) {
        if (index in layers.indices) activeLayerIndex = index
    }

    fun addLayer(name: String = "Layer ${layers.size + 1}"): StylusLayer {
        pushUndo()
        val l = StylusLayer("layer_${++seq}_${layers.size + 1}", name)
        layers.add(l)
        activeLayerIndex = layers.lastIndex
        return l
    }

    fun toggleLayerVisibility(index: Int) {
        if (index !in layers.indices) return
        pushUndo()
        val cur = layers[index]
        layers[index] = cur.copy(visible = !cur.visible)
    }

    private fun cloneSnapshot(): StylusDocumentSnapshot = StylusDocumentSnapshot(
        schemaVersion = StylusDocumentCodec.SCHEMA_VERSION,
        docId = docId,
        title = title,
        pageWidthMm = pageWidthMm,
        pageHeightMm = pageHeightMm,
        substrate = substrate,
        gridMode = gridMode,
        layers = layers.map { l ->
            l.copy(
                strokes = l.strokes.map { s -> s.copy(points = s.points.toList()) }.toMutableList(),
                entities = l.entities.map { e -> e.copy() }.toMutableList(),
            )
        },
        updatedAtMs = System.currentTimeMillis(),
    )

    private fun restoreSnapshot(snap: StylusDocumentSnapshot) {
        docId = snap.docId
        title = snap.title
        pageWidthMm = snap.pageWidthMm
        pageHeightMm = snap.pageHeightMm
        substrate = snap.substrate
        gridMode = snap.gridMode
        layers.clear()
        snap.layers.forEach { l ->
            layers.add(
                l.copy(
                    strokes = l.strokes.map { s -> s.copy(points = s.points.toList()) }.toMutableList(),
                    entities = l.entities.map { e -> e.copy() }.toMutableList(),
                ),
            )
        }
        activeLayerIndex = activeLayerIndex.coerceIn(0, (layers.size - 1).coerceAtLeast(0))
    }

    private fun pushUndo() {
        undoStack.addLast(cloneSnapshot())
        while (undoStack.size > 48) undoStack.removeFirst()
        redoStack.clear()
    }

    fun snapshotNow(): StylusDocumentSnapshot = cloneSnapshot()
    fun loadFromSnapshot(snap: StylusDocumentSnapshot) {
        undoStack.clear()
        redoStack.clear()
        restoreSnapshot(snap)
    }

    fun canUndo(): Boolean = undoStack.isNotEmpty()
    fun canRedo(): Boolean = redoStack.isNotEmpty()

    fun undo(): Boolean {
        if (undoStack.isEmpty()) return false
        redoStack.addLast(cloneSnapshot())
        restoreSnapshot(undoStack.removeLast())
        return true
    }

    fun redo(): Boolean {
        if (redoStack.isEmpty()) return false
        undoStack.addLast(cloneSnapshot())
        restoreSnapshot(redoStack.removeLast())
        return true
    }

    fun addStroke(tool: StylusToolKind, colorArgb: Int, points: List<StylusCanvasPointMm>, createdAtMs: Long = System.currentTimeMillis()): StylusVectorStroke? {
        if (points.isEmpty()) return null
        val layer = activeLayer()
        if (layer.locked) return null
        pushUndo()
        val stroke = StylusVectorStroke("stk_${++seq}", layer.id, tool, colorArgb, points.toList(), createdAtMs)
        layer.strokes.add(stroke)
        return stroke
    }

    fun addGeometryEntity(
        kind: String,
        x0Mm: Float,
        y0Mm: Float,
        x1Mm: Float,
        y1Mm: Float,
        strokeWidthMm: Float,
        colorArgb: Int,
        textLabel: String = "",
    ): StylusGeometryEntity? {
        val layer = activeLayer()
        if (layer.locked) return null
        pushUndo()
        val autoLabel = if (kind == "dimension" && textLabel.isBlank()) {
            "%.1f mm".format(Locale.US, hypot(x1Mm - x0Mm, y1Mm - y0Mm))
        } else {
            textLabel
        }
        val ent = StylusGeometryEntity("geo_${++seq}", layer.id, kind, x0Mm, y0Mm, x1Mm, y1Mm, strokeWidthMm, colorArgb, autoLabel)
        layer.entities.add(ent)
        return ent
    }

    fun eraseNearMm(xMm: Float, yMm: Float, radiusMm: Float = 5.0f): Int {
        val layer = activeLayer()
        if (layer.locked) return 0
        val hitStrokes = layer.strokes.filter { s -> s.points.any { pt -> hypot(pt.xMm - xMm, pt.yMm - yMm) <= radiusMm + pt.widthMm * 0.5f } }
        val hitEnts = layer.entities.filter { e -> hypot((e.x0Mm + e.x1Mm) * 0.5f - xMm, (e.y0Mm + e.y1Mm) * 0.5f - yMm) <= radiusMm * 1.4f }
        if (hitStrokes.isEmpty() && hitEnts.isEmpty()) return 0
        pushUndo()
        layer.strokes.removeAll(hitStrokes.toSet())
        layer.entities.removeAll(hitEnts.toSet())
        return hitStrokes.size + hitEnts.size
    }

    fun totalStrokeCount(): Int = layers.sumOf { it.strokes.size }
    fun totalEntityCount(): Int = layers.sumOf { it.entities.size }

    fun stateDigestCrc32(): Long {
        val crc = CRC32()
        val txt = StylusDocumentCodec.encodePortableJson(snapshotNow(), includeTimestamp = false)
        crc.update(txt.toByteArray(Charsets.UTF_8))
        return crc.value
    }
}

/**
 * Lossless pure-Kotlin JSON encoder/decoder (`senvia.stylus.document.v1`) and SVG 1.1 exporter
 * shared verbatim across Android Studio UI, host JVM tests, and `linux/senvia_stylus_studio.py`.
 */
object StylusDocumentCodec {
    const val SCHEMA_VERSION = "senvia.stylus.document.v1"

    private fun esc(s: String): String = buildString(s.length + 8) {
        for (ch in s) {
            when (ch) {
                '\\' -> append("\\\\")
                '"' -> append("\\\"")
                '\n' -> append("\\n")
                '\r' -> append("\\r")
                '\t' -> append("\\t")
                else -> append(ch)
            }
        }
    }

    private fun xmlEsc(s: String): String = s
        .replace("&", "&amp;")
        .replace("<", "&lt;")
        .replace(">", "&gt;")
        .replace("\"", "&quot;")

    private fun fmt(v: Float): String = "%.4f".format(Locale.US, v)
    private fun hexRgb(argb: Int): String = "#%06X".format(Locale.US, argb and 0x00FFFFFF)

    fun encodePortableJson(doc: StylusDocumentSnapshot, includeTimestamp: Boolean = true): String = buildString(4096) {
        append('{')
        append("\"schemaVersion\":\"").append(SCHEMA_VERSION).append("\",")
        append("\"docId\":\"").append(esc(doc.docId)).append("\",")
        append("\"title\":\"").append(esc(doc.title)).append("\",")
        append("\"pageWidthMm\":").append(fmt(doc.pageWidthMm)).append(',')
        append("\"pageHeightMm\":").append(fmt(doc.pageHeightMm)).append(',')
        append("\"substrate\":\"").append(doc.substrate.id).append("\",")
        append("\"gridMode\":\"").append(doc.gridMode.id).append("\",")
        append("\"updatedAtMs\":").append(if (includeTimestamp) doc.updatedAtMs else 0L).append(',')
        append("\"layers\":[")
        doc.layers.forEachIndexed { li, layer ->
            if (li > 0) append(',')
            append("{\"id\":\"").append(esc(layer.id)).append("\",")
            append("\"name\":\"").append(esc(layer.name)).append("\",")
            append("\"visible\":").append(layer.visible).append(',')
            append("\"locked\":").append(layer.locked).append(',')
            append("\"opacity01\":").append(fmt(layer.opacity01)).append(',')
            append("\"strokes\":[")
            layer.strokes.forEachIndexed { si, stk ->
                if (si > 0) append(',')
                append("{\"id\":\"").append(esc(stk.id)).append("\",")
                append("\"tool\":\"").append(stk.tool.id).append("\",")
                append("\"colorArgb\":").append(stk.colorArgb).append(',')
                append("\"createdAtMs\":").append(if (includeTimestamp) stk.createdAtMs else 0L).append(',')
                append("\"points\":[")
                stk.points.forEachIndexed { pi, pt ->
                    if (pi > 0) append(',')
                    append('[').append(fmt(pt.xMm)).append(',').append(fmt(pt.yMm)).append(',')
                        .append(fmt(pt.pressure01)).append(',').append(fmt(pt.tiltRad)).append(',')
                        .append(fmt(pt.orientationRad)).append(',').append(fmt(pt.widthMm)).append(',')
                        .append(pt.dtMs).append(']')
                }
                append("]}")
            }
            append("],\"entities\":[")
            layer.entities.forEachIndexed { ei, ent ->
                if (ei > 0) append(',')
                append("{\"id\":\"").append(esc(ent.id)).append("\",")
                append("\"kind\":\"").append(esc(ent.kind)).append("\",")
                append("\"x0Mm\":").append(fmt(ent.x0Mm)).append(',')
                append("\"y0Mm\":").append(fmt(ent.y0Mm)).append(',')
                append("\"x1Mm\":").append(fmt(ent.x1Mm)).append(',')
                append("\"y1Mm\":").append(fmt(ent.y1Mm)).append(',')
                append("\"strokeWidthMm\":").append(fmt(ent.strokeWidthMm)).append(',')
                append("\"colorArgb\":").append(ent.colorArgb).append(',')
                append("\"textLabel\":\"").append(esc(ent.textLabel)).append("\"}")
            }
            append("]}")
        }
        append("]}")
    }

    private class JsonScanner(private val src: String) {
        var pos = 0
        private fun skipWs() { while (pos < src.length && src[pos].isWhitespace()) pos++ }
        private fun expect(ch: Char) {
            skipWs()
            if (pos >= src.length || src[pos] != ch) error("Expected '$ch' at $pos")
            pos++
        }
        fun parseValue(): Any? {
            skipWs()
            if (pos >= src.length) error("Unexpected EOF")
            return when (src[pos]) {
                '{' -> parseObj()
                '[' -> parseArr()
                '"' -> parseStr()
                't' -> { pos += 4; true }
                'f' -> { pos += 5; false }
                'n' -> { pos += 4; null }
                else -> parseNum()
            }
        }
        fun parseObj(): Map<String, Any?> {
            expect('{'); val m = LinkedHashMap<String, Any?>(); skipWs()
            if (pos < src.length && src[pos] == '}') { pos++; return m }
            while (true) {
                val k = parseStr(); expect(':'); m[k] = parseValue(); skipWs()
                if (pos < src.length && src[pos] == ',') { pos++; continue }
                expect('}'); return m
            }
        }
        fun parseArr(): List<Any?> {
            expect('['); val a = ArrayList<Any?>(); skipWs()
            if (pos < src.length && src[pos] == ']') { pos++; return a }
            while (true) {
                a.add(parseValue()); skipWs()
                if (pos < src.length && src[pos] == ',') { pos++; continue }
                expect(']'); return a
            }
        }
        fun parseStr(): String {
            expect('"'); val sb = StringBuilder()
            while (pos < src.length) {
                val c = src[pos++]
                if (c == '"') return sb.toString()
                if (c == '\\' && pos < src.length) {
                    val e = src[pos++]
                    sb.append(when (e) { 'n' -> '\n'; 'r' -> '\r'; 't' -> '\t'; '"' -> '"'; '\\' -> '\\'; else -> e })
                } else sb.append(c)
            }
            error("Unterminated string")
        }
        fun parseNum(): Double {
            skipWs(); val start = pos
            while (pos < src.length && src[pos] in "-+0123456789.eE") pos++
            return src.substring(start, pos).toDouble()
        }
    }

    @Suppress("UNCHECKED_CAST")
    fun decodePortableJson(jsonText: String): StylusDocumentSnapshot {
        val root = JsonScanner(jsonText).parseValue() as Map<String, Any?>
        val schema = (root["schemaVersion"] as? String).orEmpty()
        if (schema != SCHEMA_VERSION) error("Unsupported schemaVersion: $schema")
        val subId = (root["substrate"] as? String).orEmpty()
        val gridId = (root["gridMode"] as? String).orEmpty()
        val rawLayers = root["layers"] as? List<Map<String, Any?>> ?: emptyList()
        val layers = rawLayers.map { lm ->
            val lid = lm["id"] as? String ?: "layer_1"
            val strokes = (lm["strokes"] as? List<Map<String, Any?>> ?: emptyList()).map { sm ->
                val toolId = sm["tool"] as? String ?: "fineliner"
                val pts = (sm["points"] as? List<List<Number>> ?: emptyList()).map { arr ->
                    StylusCanvasPointMm(
                        arr[0].toFloat(), arr[1].toFloat(), arr[2].toFloat(),
                        arr[3].toFloat(), arr[4].toFloat(), arr[5].toFloat(), arr[6].toInt(),
                    )
                }
                StylusVectorStroke(
                    id = sm["id"] as? String ?: "stk",
                    layerId = lid,
                    tool = StylusToolKind.values().firstOrNull { it.id == toolId } ?: StylusToolKind.TECHNICAL_FINELINER,
                    colorArgb = (sm["colorArgb"] as? Number)?.toInt() ?: 0xFFE2F5FA.toInt(),
                    points = pts,
                    createdAtMs = (sm["createdAtMs"] as? Number)?.toLong() ?: 0L,
                )
            }.toMutableList()
            val entities = (lm["entities"] as? List<Map<String, Any?>> ?: emptyList()).map { em ->
                StylusGeometryEntity(
                    id = em["id"] as? String ?: "geo",
                    layerId = lid,
                    kind = em["kind"] as? String ?: "line",
                    x0Mm = (em["x0Mm"] as? Number)?.toFloat() ?: 0f,
                    y0Mm = (em["y0Mm"] as? Number)?.toFloat() ?: 0f,
                    x1Mm = (em["x1Mm"] as? Number)?.toFloat() ?: 0f,
                    y1Mm = (em["y1Mm"] as? Number)?.toFloat() ?: 0f,
                    strokeWidthMm = (em["strokeWidthMm"] as? Number)?.toFloat() ?: 0.4f,
                    colorArgb = (em["colorArgb"] as? Number)?.toInt() ?: 0xFFE2F5FA.toInt(),
                    textLabel = em["textLabel"] as? String ?: "",
                )
            }.toMutableList()
            StylusLayer(
                id = lid,
                name = lm["name"] as? String ?: "Layer",
                visible = lm["visible"] as? Boolean ?: true,
                locked = lm["locked"] as? Boolean ?: false,
                opacity01 = (lm["opacity01"] as? Number)?.toFloat() ?: 1f,
                strokes = strokes,
                entities = entities,
            )
        }
        return StylusDocumentSnapshot(
            schemaVersion = schema,
            docId = root["docId"] as? String ?: "ssd001",
            title = root["title"] as? String ?: "Untitled",
            pageWidthMm = (root["pageWidthMm"] as? Number)?.toFloat() ?: 210f,
            pageHeightMm = (root["pageHeightMm"] as? Number)?.toFloat() ?: 297f,
            substrate = StylusPaperSubstrate.values().firstOrNull { it.id == subId } ?: StylusPaperSubstrate.ARK_DARK_DRAFTING,
            gridMode = StylusGridMode.values().firstOrNull { it.id == gridId } ?: StylusGridMode.ISO_5MM_GRID,
            layers = layers.ifEmpty { listOf(StylusLayer("layer_1", "Ink & Notes")) },
            updatedAtMs = (root["updatedAtMs"] as? Number)?.toLong() ?: 0L,
        )
    }

    fun exportSvg11(doc: StylusDocumentSnapshot): String = buildString(4096) {
        append("""<?xml version="1.0" encoding="UTF-8"?>""").append('\n')
        append("""<svg xmlns="http://www.w3.org/2000/svg" width="${fmt(doc.pageWidthMm)}mm" height="${fmt(doc.pageHeightMm)}mm" viewBox="0 0 ${fmt(doc.pageWidthMm)} ${fmt(doc.pageHeightMm)}">""").append('\n')
        append("""  <title>${xmlEsc(doc.title)}</title>""").append('\n')
        append("""  <rect width="${fmt(doc.pageWidthMm)}" height="${fmt(doc.pageHeightMm)}" fill="${hexRgb(doc.substrate.bgArgb)}"/>""").append('\n')
        for (layer in doc.layers) {
            if (!layer.visible) continue
            append("""  <g id="${xmlEsc(layer.id)}" opacity="${fmt(layer.opacity01)}">""").append('\n')
            for (stk in layer.strokes) {
                val col = hexRgb(stk.colorArgb)
                if (stk.points.size == 1) {
                    val p = stk.points[0]
                    append("""    <circle cx="${fmt(p.xMm)}" cy="${fmt(p.yMm)}" r="${fmt(max(0.15f, p.widthMm * 0.5f))}" fill="$col"/>""").append('\n')
                } else {
                    for (i in 0 until stk.points.lastIndex) {
                        val a = stk.points[i]; val b = stk.points[i + 1]
                        val w = max(0.18f, 0.5f * (a.widthMm + b.widthMm))
                        append("""    <line x1="${fmt(a.xMm)}" y1="${fmt(a.yMm)}" x2="${fmt(b.xMm)}" y2="${fmt(b.yMm)}" stroke="$col" stroke-width="${fmt(w)}" stroke-linecap="round"/>""").append('\n')
                    }
                }
            }
            for (ent in layer.entities) {
                val col = hexRgb(ent.colorArgb)
                when (ent.kind) {
                    "circle" -> {
                        val r = hypot(ent.x1Mm - ent.x0Mm, ent.y1Mm - ent.y0Mm)
                        append("""    <circle cx="${fmt(ent.x0Mm)}" cy="${fmt(ent.y0Mm)}" r="${fmt(r)}" fill="none" stroke="$col" stroke-width="${fmt(ent.strokeWidthMm)}"/>""").append('\n')
                    }
                    "dimension" -> {
                        val mx = 0.5f * (ent.x0Mm + ent.x1Mm); val my = 0.5f * (ent.y0Mm + ent.y1Mm) - 1.8f
                        append("""    <line x1="${fmt(ent.x0Mm)}" y1="${fmt(ent.y0Mm)}" x2="${fmt(ent.x1Mm)}" y2="${fmt(ent.y1Mm)}" stroke="$col" stroke-width="${fmt(ent.strokeWidthMm)}" stroke-dasharray="1.6,0.9"/>""").append('\n')
                        append("""    <text x="${fmt(mx)}" y="${fmt(my)}" font-family="monospace" font-size="3.6" text-anchor="middle" fill="$col">${xmlEsc(ent.textLabel)}</text>""").append('\n')
                    }
                    "stamp" -> {
                        append("""    <text x="${fmt(ent.x0Mm)}" y="${fmt(ent.y0Mm)}" font-family="serif" font-size="6.4" font-weight="bold" fill="$col">${xmlEsc(ent.textLabel)}</text>""").append('\n')
                    }
                    else -> {
                        append("""    <line x1="${fmt(ent.x0Mm)}" y1="${fmt(ent.y0Mm)}" x2="${fmt(ent.x1Mm)}" y2="${fmt(ent.y1Mm)}" stroke="$col" stroke-width="${fmt(ent.strokeWidthMm)}" stroke-linecap="round"/>""").append('\n')
                    }
                }
            }
            append("  </g>\n")
        }
        append("</svg>\n")
    }
}
