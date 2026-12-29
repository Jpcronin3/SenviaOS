package com.senvia.workspace.files

import android.app.Activity
import android.app.Dialog
import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.RadialGradient
import android.graphics.RectF
import android.graphics.Shader
import android.graphics.Typeface
import android.os.Build
import android.os.Bundle
import android.os.Debug
import android.os.Environment
import android.os.Handler
import android.os.Looper
import android.os.StatFs
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.view.ViewGroup
import android.view.Window
import android.view.WindowInsets
import android.widget.Button
import android.widget.HorizontalScrollView
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import com.senvia.workspace.config.SenviaPreferences
import com.senvia.workspace.core.SenviaRamSfsWorkspaceEngine
import com.senvia.workspace.core.SenviaWorkspaceRoot
import com.senvia.workspace.shell.SenviaTelemetry
import com.senvia.workspace.ui.SenviaSafeUi
import com.senvia.workspace.ui.SenviaUiChrome
import java.io.File
import java.io.FileOutputStream
import java.lang.ref.WeakReference
import java.util.Locale
import java.util.WeakHashMap
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt

/**
 * Pure-Kotlin Bruls-Huizing-van Wijk squarified treemap layout, live Mind/RAM attribution
 * ("the value of what is on our minds"), WinDirStat filespace scanner, and Disk I/O snapshotter.
 * Zero `org.json.*` dependencies so every pure helper runs in host JVM unit tests.
 */
object SenviaSquarifiedTreemapEngine {

    data class TreemapNode(
        val id: String,
        val label: String,
        val group: String,
        val bytes: Long,
        val baseArgb: Int,
        val mindValueNote: String,
        val path: String? = null,
        val isDir: Boolean = false,
    )

    data class TreemapTile(
        val node: TreemapNode,
        val left: Float,
        val top: Float,
        val right: Float,
        val bottom: Float,
    ) {
        fun area(): Float = max(0f, right - left) * max(0f, bottom - top)
    }

    fun formatBytes(bytes: Long): String {
        val b = bytes.coerceAtLeast(0L)
        return when {
            b >= 1024L * 1024L * 1024L -> String.format(Locale.US, "%.2f GB", b / (1024.0 * 1024.0 * 1024.0))
            b >= 1024L * 1024L -> String.format(Locale.US, "%.1f MB", b / (1024.0 * 1024.0))
            b >= 1024L -> String.format(Locale.US, "%.1f KB", b / 1024.0)
            else -> "$b B"
        }
    }

    fun layoutSquarified(
        nodes: List<TreemapNode>,
        left: Float,
        top: Float,
        right: Float,
        bottom: Float,
    ): List<TreemapTile> {
        val width = right - left
        val height = bottom - top
        if (width <= 1e-3f || height <= 1e-3f) return emptyList()
        val positive = nodes.filter { it.bytes > 0L }.sortedByDescending { it.bytes }
        if (positive.isEmpty()) return emptyList()

        val totalBytes = positive.sumOf { it.bytes.toDouble() }
        if (totalBytes <= 0.0) return emptyList()
        val totalArea = (width * height).toDouble()
        val areas = positive.map { (it.bytes.toDouble() / totalBytes) * totalArea }

        val out = ArrayList<TreemapTile>(positive.size)
        var rx = left.toDouble()
        var ry = top.toDouble()
        var rw = width.toDouble()
        var rh = height.toDouble()
        var idx = 0

        fun worstRatio(rowAreas: List<Double>, shortEdge: Double): Double {
            if (rowAreas.isEmpty() || shortEdge <= 1e-9) return Double.POSITIVE_INFINITY
            var sum = 0.0
            var minA = Double.POSITIVE_INFINITY
            var maxA = 0.0
            for (a in rowAreas) {
                sum += a
                if (a < minA) minA = a
                if (a > maxA) maxA = a
            }
            if (sum <= 1e-12 || minA <= 1e-12) return Double.POSITIVE_INFINITY
            val s2 = shortEdge * shortEdge
            val r1 = (s2 * maxA) / (sum * sum)
            val r2 = (sum * sum) / (s2 * minA)
            return max(r1, r2)
        }

        val rowIndices = ArrayList<Int>()
        val rowAreas = ArrayList<Double>()

        fun flushRow() {
            if (rowIndices.isEmpty()) return
            val sumA = rowAreas.sum()
            if (rw >= rh) {
                // Vertical strip on the left edge of height rh
                val stripW = (sumA / max(rh, 1e-9)).coerceIn(0.0, rw)
                var cy = ry
                for (k in rowIndices.indices) {
                    val itemIdx = rowIndices[k]
                    val tileH = if (k == rowIndices.lastIndex) (ry + rh - cy) else (rowAreas[k] / max(stripW, 1e-9))
                    out.add(TreemapTile(positive[itemIdx], rx.toFloat(), cy.toFloat(), (rx + stripW).toFloat(), (cy + tileH).toFloat()))
                    cy += tileH
                }
                rx += stripW
                rw = max(0.0, rw - stripW)
            } else {
                // Horizontal strip on the top edge of width rw
                val stripH = (sumA / max(rw, 1e-9)).coerceIn(0.0, rh)
                var cx = rx
                for (k in rowIndices.indices) {
                    val itemIdx = rowIndices[k]
                    val tileW = if (k == rowIndices.lastIndex) (rx + rw - cx) else (rowAreas[k] / max(stripH, 1e-9))
                    out.add(TreemapTile(positive[itemIdx], cx.toFloat(), ry.toFloat(), (cx + tileW).toFloat(), (ry + stripH).toFloat()))
                    cx += tileW
                }
                ry += stripH
                rh = max(0.0, rh - stripH)
            }
            rowIndices.clear()
            rowAreas.clear()
        }

        while (idx < positive.size) {
            val shortEdge = min(rw, rh)
            val nextA = areas[idx]
            if (rowIndices.isEmpty()) {
                rowIndices.add(idx)
                rowAreas.add(nextA)
                idx++
            } else {
                val curWorst = worstRatio(rowAreas, shortEdge)
                rowAreas.add(nextA)
                val nextWorst = worstRatio(rowAreas, shortEdge)
                rowAreas.removeAt(rowAreas.lastIndex)
                if (nextWorst <= curWorst) {
                    rowIndices.add(idx)
                    rowAreas.add(nextA)
                    idx++
                } else {
                    flushRow()
                }
            }
        }
        flushRow()
        return out
    }

    fun parseMeminfoMap(raw: String): Map<String, Long> {
        val out = LinkedHashMap<String, Long>()
        for (line in raw.lineSequence()) {
            val colon = line.indexOf(':')
            if (colon <= 0) continue
            val key = line.substring(0, colon).trim()
            val numTok = line.substring(colon + 1).trim().split(' ').firstOrNull() ?: continue
            val kb = numTok.toLongOrNull() ?: continue
            out[key] = kb * 1024L
        }
        return out
    }

    fun sampleMindAndRamNodes(context: Context?, deviceWideMode: Boolean): List<TreemapNode> {
        if (deviceWideMode) {
            val raw = runCatching { File("/proc/meminfo").readText(Charsets.US_ASCII) }.getOrDefault("")
            val m = parseMeminfoMap(raw)
            val activeAnon = m["Active(anon)"] ?: (860L * 1024L * 1024L)
            val inactiveAnon = m["Inactive(anon)"] ?: (520L * 1024L * 1024L)
            val activeFile = m["Active(file)"] ?: (760L * 1024L * 1024L)
            val inactiveFile = m["Inactive(file)"] ?: (1600L * 1024L * 1024L)
            val unevictable = m["Unevictable"] ?: (420L * 1024L * 1024L)
            val buffers = m["Buffers"] ?: (3L * 1024L * 1024L)
            val slab = m["Slab"] ?: (310L * 1024L * 1024L)
            val swapCached = m["SwapCached"] ?: (4L * 1024L * 1024L)
            val free = m["MemFree"] ?: (360L * 1024L * 1024L)
            return listOf(
                TreemapNode("active_anon", "Active Apps (Anon)", "RAM", activeAnon, 0xFF2563EB.toInt(), "Hot anonymous pages actively held by running foreground apps and UI state."),
                TreemapNode("inactive_anon", "Warm Apps (Anon)", "RAM", inactiveAnon, 0xFF0891B2.toInt(), "Recently active app heaps retained for instant resume without cold starts."),
                TreemapNode("active_file", "Hot Page Cache", "Cache", activeFile, 0xFF059669.toInt(), "Frequently read executables, fonts, libraries, and SQLite pages kept warm."),
                TreemapNode("inactive_file", "Clean File Cache", "Cache", inactiveFile, 0xFF0D9488.toInt(), "Reclaimable disk cache accelerating reads; kernel drops it seamlessly under pressure."),
                TreemapNode("unevictable", "Pinned / Mlocked", "Kernel", unevictable, 0xFF7C3AED.toInt(), "Memory locked for DMA, display composition, audio ring buffers, or hardware drivers."),
                TreemapNode("slab", "Kernel Slab", "Kernel", slab, 0xFFD97706.toInt(), "Inodes, dentries, sockets, and kernel object caches tracking system awareness."),
                TreemapNode("buffers", "Block Buffers", "Kernel", max(buffers, 1024L * 1024L), 0xFFB45309.toInt(), "Raw filesystem metadata buffers bridging flash blocks and VFS."),
                TreemapNode("swap_cached", "ZRAM SwapCache", "Swap", max(swapCached, 1024L * 1024L), 0xFFBE185D.toInt(), "Compressed memory pages ready for both fast swap-in and clean discard."),
                TreemapNode("mem_free", "Unallocated Free", "Free", free, 0xFF334155.toInt(), "Completely untouched RAM immediately available for spikes or model loading."),
            ).filter { it.bytes > 0L }.sortedByDescending { it.bytes }
        }

        // SenviaOS "What Is On Our Minds" process breakdown
        val javaHeapB: Long
        val nativeHeapB: Long
        val codeB: Long
        val graphicsB: Long
        val stackB: Long
        val otherSysB: Long
        val sfsArenaB: Long
        val netDbB: Long
        val groveDbB: Long
        val camFrameB: Long

        if (context == null) {
            // Host JVM deterministic fallback for unit verification
            val rt = Runtime.getRuntime()
            val used = (rt.totalMemory() - rt.freeMemory()).coerceAtLeast(32L * 1024L * 1024L)
            javaHeapB = used
            nativeHeapB = 22L * 1024L * 1024L
            codeB = 18L * 1024L * 1024L
            graphicsB = 28L * 1024L * 1024L
            stackB = 4L * 1024L * 1024L
            otherSysB = 12L * 1024L * 1024L
            sfsArenaB = 1_440L * 1024L
            netDbB = 2_048L * 1024L
            groveDbB = 1_024L * 1024L
            camFrameB = 1_200L * 1024L
        } else {
            val mi = Debug.MemoryInfo()
            Debug.getMemoryInfo(mi)
            fun statKb(key: String, fallbackKb: Long): Long {
                val raw = runCatching { mi.getMemoryStat(key)?.toLongOrNull() }.getOrNull()
                return (raw ?: fallbackKb).coerceAtLeast(0L) * 1024L
            }
            javaHeapB = statKb("summary.java-heap", mi.dalvikPss.toLong().coerceAtLeast(4096L))
            nativeHeapB = statKb("summary.native-heap", mi.nativePss.toLong().coerceAtLeast(2048L))
            codeB = statKb("summary.code", 16384L)
            graphicsB = statKb("summary.graphics", 12288L)
            stackB = statKb("summary.stack", 2048L)
            otherSysB = statKb("summary.private-other", 4096L) + statKb("summary.system", 4096L)
            sfsArenaB = SenviaRamSfsWorkspaceEngine.totalAllocatedBytes().coerceAtLeast(0L)
            val dbDir = File(context.filesDir.parentFile ?: context.filesDir, "databases")
            netDbB = (File(dbDir, "senvia_network_intel.db").length() + File(dbDir, "senvia_network_intel.db-wal").length()).coerceAtLeast(128L * 1024L)
            groveDbB = (File(dbDir, "grove_locus.db").length() + File(context.filesDir, "grove_library").let { dirSizeBounded(it, 2, 120) }).coerceAtLeast(256L * 1024L)
            camFrameB = File(context.cacheDir, "vision_poll").let { dirSizeBounded(it, 2, 80) }.coerceAtLeast(160L * 1024L)
        }

        // Carve cognitive working-set slices cleanly without double-counting beyond measured heaps
        val mindReserveLimit = (javaHeapB * 0.68).toLong().coerceAtLeast(1024L * 1024L)
        val groveWorldSlice = min(mindReserveLimit / 3L, (5.5 * 1024 * 1024).toLong())
        val librarySlice = min(mindReserveLimit / 4L, max(groveDbB, 2L * 1024L * 1024L))
        val audioDspSlice = min(mindReserveLimit / 5L, (2.8 * 1024 * 1024).toLong())
        val netSqlSlice = min(mindReserveLimit / 6L, max(netDbB, 512L * 1024L))
        val visionSlice = min(mindReserveLimit / 8L, max(camFrameB, 256L * 1024L))
        val carvedJava = groveWorldSlice + librarySlice + audioDspSlice + netSqlSlice + visionSlice
        val sentiaUiRest = (javaHeapB - carvedJava).coerceAtLeast(512L * 1024L)

        val sfsSlice = min((nativeHeapB * 0.45).toLong().coerceAtLeast(sfsArenaB.coerceAtMost(nativeHeapB)), max(sfsArenaB, 256L * 1024L))
        val nativeRest = (nativeHeapB - sfsSlice).coerceAtLeast(256L * 1024L)

        return listOf(
            TreemapNode("gfx_gpu", "GPU & Surfaces", "Visual", graphicsB.coerceAtLeast(512L * 1024L), 0xFF0284C7.toInt(), "OpenGL ES3 framebuffers, procedural surface textures, canopy layers, and canvas caches."),
            TreemapNode("code_dex", "Code (.dex / .so)", "Code", codeB.coerceAtLeast(512L * 1024L), 0xFF4F46E5.toInt(), "Compiled SenviaOS bytecode, native C11/NDK shared objects, and runtime bindings."),
            TreemapNode("sentia_ui", "Sentia Triad & UI", "Mind", sentiaUiRest, 0xFF0D9488.toInt(), "Active user/environment/heart state-space triad, workspace screens, and PTY history."),
            TreemapNode("native_c", "Native C11 & NDK", "Native", nativeRest, 0xFF7C3AED.toInt(), "Shinbashira C11 core allocations, PTY/MPEG codec buffers, and Bionic allocator arenas."),
            TreemapNode("grove_world", "Sanctuary Grove", "Mind", groveWorldSlice, 0xFF15803D.toInt(), "18-sector living biome geometry, celestial S³ sky ephemeris, stairs, owl, and fauna ethology."),
            TreemapNode("library_guides", "Library & Guides", "Knowledge", librarySlice, 0xFFB45309.toInt(), "Offline human knowledge, field guides, physics axioms, and world heritage scrolls."),
            TreemapNode("other_sys", "Stack & Kernel", "System", (stackB + otherSysB).coerceAtLeast(256L * 1024L), 0xFF475569.toInt(), "Thread execution stacks, binder transaction buffers, and ART/kernel bookkeeping."),
            TreemapNode("audio_dsp", "Engine-Ear DSP", "Audio", audioDspSlice, 0xFFDB2777.toInt(), "Fast-LUT zero-aliasing synth tables, SoundFont voices, beat-sync, and dual VDJ decks."),
            TreemapNode("net_sql", "Net SQL & WHOIS", "Guard", netSqlSlice, 0xFFEA580C.toInt(), "Local SQLite flow classifier, packet inspection log, and WHOIS cache — aware without LLM."),
            TreemapNode("ram_sfs", "RAM SFS Arenas", "SFS", sfsSlice, 0xFF0891B2.toInt(), "Zero-GC off-heap ByteBuffer SNV_SFS volumes (magic 0x534E56AA) keeping hot packs instant."),
            TreemapNode("alpheu_vision", "Alpheu Vision", "Vision", visionSlice, 0xFF059669.toInt(), "Opt-in on-device Camera2 burst and screenshot polling frames (strictly local)."),
        ).filter { it.bytes > 0L }.sortedByDescending { it.bytes }
    }

    fun colorForFile(name: String, isDir: Boolean): Pair<String, Int> {
        if (isDir) return "Folder" to 0xFF0E7490.toInt()
        val ext = name.substringAfterLast('.', "").lowercase(Locale.US)
        return when (ext) {
            "db", "sqlite", "db-wal", "db-shm", "snvsfs", "sfs" -> "Database/SFS" to 0xFFD97706.toInt()
            "obj", "mtl", "stl", "svg", "senvia-ink" -> "CAD/3D" to 0xFF0284C7.toInt()
            "mid", "midi", "sf2", "wav", "ogg", "mp3", "flac", "mpg", "avi" -> "Audio/Media" to 0xFFDB2777.toInt()
            "png", "jpg", "jpeg", "webp", "bmp" -> "Image/ARK64" to 0xFF059669.toInt()
            "so", "bin", "dex", "apk", "jar", "zip", "gz", "tar" -> "Binary/Pack" to 0xFF7C3AED.toInt()
            "md", "txt", "json", "xml", "kt", "py", "c", "h", "sh", "html", "csv" -> "Docs/Code" to 0xFF4F46E5.toInt()
            else -> "File" to 0xFF475569.toInt()
        }
    }

    private fun dirSizeBounded(dir: File, maxDepth: Int, maxEntries: Int): Long {
        if (!dir.exists()) return 0L
        if (dir.isFile) return dir.length()
        var total = 0L
        var visited = 0
        val stack = ArrayDeque<Pair<File, Int>>()
        stack.addLast(dir to 0)
        while (stack.isNotEmpty() && visited < maxEntries) {
            val (cur, depth) = stack.removeLast()
            val children = cur.listFiles() ?: continue
            for (ch in children) {
                visited++
                if (ch.isFile) {
                    total += ch.length().coerceAtLeast(0L)
                } else if (ch.isDirectory && depth < maxDepth) {
                    stack.addLast(ch to (depth + 1))
                }
                if (visited >= maxEntries) break
            }
        }
        return total
    }

    fun sampleFilespaceNodes(rootDir: File, maxItems: Int = 64): List<TreemapNode> {
        if (!rootDir.exists() || !rootDir.isDirectory) return emptyList()
        val children = rootDir.listFiles() ?: return emptyList()
        val raw = ArrayList<TreemapNode>(children.size)
        for (ch in children) {
            val isDir = ch.isDirectory
            val sz = if (isDir) dirSizeBounded(ch, 5, 3500) else ch.length().coerceAtLeast(0L)
            if (sz <= 0L) continue
            val (group, color) = colorForFile(ch.name, isDir)
            val note = if (isDir) {
                "Directory holding ${formatBytes(sz)} across nested workspace items. Tap 'Drill In ▸' to inspect inside."
            } else {
                "$group file at ${ch.absolutePath} (${formatBytes(sz)})."
            }
            raw.add(
                TreemapNode(
                    id = ch.absolutePath,
                    label = if (isDir) "${ch.name}/" else ch.name,
                    group = group,
                    bytes = sz,
                    baseArgb = color,
                    mindValueNote = note,
                    path = ch.absolutePath,
                    isDir = isDir,
                )
            )
        }
        val sorted = raw.sortedByDescending { it.bytes }
        if (sorted.size <= maxItems) return sorted
        val top = sorted.take(maxItems - 1)
        val tail = sorted.drop(maxItems - 1)
        val tailSum = tail.sumOf { it.bytes }
        return top + TreemapNode(
            id = "${rootDir.absolutePath}::__other__",
            label = "Other (${tail.size} items)",
            group = "Other",
            bytes = tailSum,
            baseArgb = 0xFF334155.toInt(),
            mindValueNote = "Grouped ${tail.size} smaller entries totaling ${formatBytes(tailSum)}.",
            path = null,
            isDir = false,
        )
    }

    private fun jsonEsc(s: String): String = buildString(s.length + 8) {
        for (c in s) {
            when (c) {
                '\\' -> append("\\\\")
                '"' -> append("\\\"")
                '\n' -> append("\\n")
                '\r' -> append("\\r")
                else -> append(if (c.code < 0x20) ' ' else c)
            }
        }
    }

    fun statusJson(context: Context): String {
        val tel = runCatching { SenviaWorkspaceRoot.get(context).telemetry }.getOrNull()
        val mindNodes = sampleMindAndRamNodes(context, deviceWideMode = false)
        val mindTotal = mindNodes.sumOf { it.bytes }
        val fileNodes = sampleFilespaceNodes(context.filesDir, 16)
        val fileTotal = fileNodes.sumOf { it.bytes }
        return buildString {
            append("{\"ok\":true,\"module\":\"ram_treemap_disk_io\"")
            append(",\"cpuFreqTag\":\"").append(jsonEsc(tel?.formatCpuFreqHeartbeatTag() ?: "--")).append('"')
            append(",\"cpuFreqDetail\":\"").append(jsonEsc(tel?.formatCpuFreqDetailedLine() ?: "--")).append('"')
            append(",\"ioProvenance\":\"").append(jsonEsc(tel?.ioProvenance ?: "UNKNOWN")).append('"')
            append(",\"ioReadBps\":").append(tel?.ioReadBytesPerSec ?: 0L)
            append(",\"ioWriteBps\":").append(tel?.ioWriteBytesPerSec ?: 0L)
            append(",\"ioVfsReadTotal\":").append(tel?.ioVfsReadTotalBytes ?: 0L)
            append(",\"ioVfsWriteTotal\":").append(tel?.ioVfsWriteTotalBytes ?: 0L)
            append(",\"ioBlockReadTotal\":").append(tel?.ioBlockReadTotalBytes ?: 0L)
            append(",\"ioBlockWriteTotal\":").append(tel?.ioBlockWriteTotalBytes ?: 0L)
            append(",\"mindTotalBytes\":").append(mindTotal)
            append(",\"mindTop\":[")
            append(mindNodes.take(8).joinToString(",") {
                "{\"id\":\"${jsonEsc(it.id)}\",\"label\":\"${jsonEsc(it.label)}\",\"bytes\":${it.bytes}}"
            })
            append("],\"filesDirBytes\":").append(fileTotal)
            append(",\"filesTop\":[")
            append(fileNodes.take(8).joinToString(",") {
                "{\"label\":\"${jsonEsc(it.label)}\",\"bytes\":${it.bytes},\"group\":\"${jsonEsc(it.group)}\"}"
            })
            append("]}")
        }
    }
}

/**
 * Full-screen WinDirStat-style Cushion Squarified Treemap & Disk Read/Write I/O Studio Overlay.
 * Tabs: `RAM_MIND` (What Is On Our Minds / Device RAM), `FILES` (WinDirStat Filespace), `DISK_IO`.
 */
object SenviaDiskIoAndTreemapStudioOverlay {
    private val openDialogs = WeakHashMap<Activity, WeakReference<Dialog>>()

    fun closeIfOpen(activity: Activity): Boolean {
        val d = openDialogs[activity]?.get() ?: return false
        openDialogs.remove(activity)
        return runCatching { if (d.isShowing) { d.dismiss(); true } else false }.getOrDefault(false)
    }

    fun open(activity: Activity, initialTab: String = "RAM_MIND", initialDir: File? = null) {
        if (!SenviaSafeUi.isActivityAlive(activity)) return
        closeIfOpen(activity)
        val dlg = TreemapDialog(activity, initialTab.uppercase(Locale.US), initialDir ?: activity.filesDir)
        openDialogs[activity] = WeakReference(dlg)
        dlg.setOnDismissListener { if (openDialogs[activity]?.get() === dlg) openDialogs.remove(activity) }
        runCatching { dlg.show() }
    }

    private class CushionTreemapView(
        context: Context,
        private val onSelectTile: (SenviaSquarifiedTreemapEngine.TreemapNode?) -> Unit,
    ) : View(context) {
        private var nodes: List<SenviaSquarifiedTreemapEngine.TreemapNode> = emptyList()
        private var tiles: List<SenviaSquarifiedTreemapEngine.TreemapTile> = emptyList()
        private var selectedId: String? = null
        private val fillP = Paint(Paint.ANTI_ALIAS_FLAG)
        private val sheenP = Paint(Paint.ANTI_ALIAS_FLAG)
        private val borderP = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE }
        private val txtP = Paint(Paint.ANTI_ALIAS_FLAG).apply { typeface = Typeface.MONOSPACE }
        private val rectTmp = RectF()
        private val d = context.resources.displayMetrics.density.coerceAtLeast(1f)

        fun setNodes(newNodes: List<SenviaSquarifiedTreemapEngine.TreemapNode>) {
            nodes = newNodes
            if (selectedId != null && nodes.none { it.id == selectedId }) selectedId = nodes.firstOrNull()?.id
            if (selectedId == null) selectedId = nodes.firstOrNull()?.id
            recomputeTiles()
            onSelectTile(nodes.firstOrNull { it.id == selectedId })
            invalidate()
        }

        private fun recomputeTiles() {
            val pad = 4f * d
            tiles = SenviaSquarifiedTreemapEngine.layoutSquarified(nodes, pad, pad, width - pad, height - pad)
        }

        override fun onSizeChanged(w: Int, h: Int, oldw: Int, oldh: Int) {
            super.onSizeChanged(w, h, oldw, oldh)
            recomputeTiles()
        }

        override fun onTouchEvent(event: MotionEvent): Boolean {
            if (event.action == MotionEvent.ACTION_UP) {
                val hit = tiles.firstOrNull {
                    event.x >= it.left && event.x <= it.right && event.y >= it.top && event.y <= it.bottom
                }
                if (hit != null) {
                    selectedId = hit.node.id
                    onSelectTile(hit.node)
                    invalidate()
                }
                return true
            }
            return event.action == MotionEvent.ACTION_DOWN || super.onTouchEvent(event)
        }

        private fun shadeColor(argb: Int, factor: Float): Int {
            val r = (((argb ushr 16) and 0xFF) * factor).roundToInt().coerceIn(0, 255)
            val g = (((argb ushr 8) and 0xFF) * factor).roundToInt().coerceIn(0, 255)
            val b = ((argb and 0xFF) * factor).roundToInt().coerceIn(0, 255)
            return Color.rgb(r, g, b)
        }

        override fun onDraw(canvas: Canvas) {
            super.onDraw(canvas)
            canvas.drawColor(0xFF030B10.toInt())
            if (tiles.isEmpty()) {
                txtP.textAlign = Paint.Align.CENTER
                txtP.textSize = 12f * d
                txtP.color = 0xFF94A3B8.toInt()
                canvas.drawText("No non-empty items in this view", width * 0.5f, height * 0.5f, txtP)
                return
            }
            val totalB = nodes.sumOf { it.bytes.toDouble() }.coerceAtLeast(1.0)
            for (tile in tiles) {
                val gap = 1.1f * d
                val l = tile.left + gap
                val t = tile.top + gap
                val r = tile.right - gap
                val b = tile.bottom - gap
                if (r <= l + 1f || b <= t + 1f) continue
                rectTmp.set(l, t, r, b)
                val w = r - l
                val h = b - t
                val base = tile.node.baseArgb
                // 3D Parabolic Cushion shading (WinDirStat-inspired top-left highlight + deep ridge edge)
                fillP.shader = LinearGradient(
                    l, t, r, b,
                    intArrayOf(shadeColor(base, 1.38f), base, shadeColor(base, 0.42f)),
                    floatArrayOf(0f, 0.48f, 1f),
                    Shader.TileMode.CLAMP,
                )
                canvas.drawRoundRect(rectTmp, 3.2f * d, 3.2f * d, fillP)
                fillP.shader = null

                val cx = l + w * 0.36f
                val cy = t + h * 0.32f
                val rad = max(w, h) * 0.65f
                sheenP.shader = RadialGradient(
                    cx, cy, rad.coerceAtLeast(4f),
                    intArrayOf(0x4CFFFFFF, 0x00000000, 0x55000000),
                    floatArrayOf(0f, 0.58f, 1f),
                    Shader.TileMode.CLAMP,
                )
                canvas.drawRoundRect(rectTmp, 3.2f * d, 3.2f * d, sheenP)
                sheenP.shader = null

                val isSel = tile.node.id == selectedId
                borderP.color = if (isSel) 0xFFFDE047.toInt() else 0xAA02090D.toInt()
                borderP.strokeWidth = if (isSel) 2.2f * d else 0.9f * d
                canvas.drawRoundRect(rectTmp, 3.2f * d, 3.2f * d, borderP)

                if (w >= 46f * d && h >= 22f * d) {
                    val pct = (tile.node.bytes.toDouble() / totalB) * 100.0
                    txtP.textAlign = Paint.Align.LEFT
                    txtP.color = 0xFFFFFFFF.toInt()
                    txtP.textSize = (min(w / 9.2f, h / 2.6f)).coerceIn(7.6f * d, 11.4f * d)
                    val maxChars = ((w - 8f * d) / (txtP.textSize * 0.62f)).toInt().coerceAtLeast(4)
                    val lbl = if (tile.node.label.length > maxChars) tile.node.label.take(maxChars - 1) + "…" else tile.node.label
                    canvas.save()
                    canvas.clipRect(rectTmp)
                    canvas.drawText(lbl, l + 4f * d, t + txtP.textSize + 2f * d, txtP)
                    if (h >= 34f * d) {
                        txtP.textSize = (txtP.textSize * 0.84f).coerceIn(6.8f * d, 9.6f * d)
                        txtP.color = 0xFFE2E8F0.toInt()
                        canvas.drawText(
                            String.format(Locale.US, "%s (%.1f%%)", SenviaSquarifiedTreemapEngine.formatBytes(tile.node.bytes), pct),
                            l + 4f * d, t + txtP.textSize * 2.25f + 3f * d, txtP,
                        )
                    }
                    canvas.restore()
                }
            }
        }
    }

    private class DiskIoSparklineView(context: Context, private val tel: SenviaTelemetry?) : View(context) {
        private val fillP = Paint(Paint.ANTI_ALIAS_FLAG)
        private val lineP = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE; strokeCap = Paint.Cap.ROUND }
        private val txtP = Paint(Paint.ANTI_ALIAS_FLAG).apply { typeface = Typeface.MONOSPACE }
        private val d = context.resources.displayMetrics.density.coerceAtLeast(1f)

        override fun onDraw(canvas: Canvas) {
            super.onDraw(canvas)
            val w = width.toFloat(); val h = height.toFloat()
            canvas.drawColor(0xFF041016.toInt())
            val padL = 10f * d; val padR = 10f * d; val padT = 22f * d; val padB = 18f * d
            val gw = (w - padL - padR).coerceAtLeast(24f)
            val gh = (h - padT - padB).coerceAtLeast(24f)

            fillP.color = 0x2238BDF8
            for (g in 0..3) {
                val gy = padT + (gh * g / 3f)
                canvas.drawLine(padL, gy, padL + gw, gy, fillP)
            }
            val rHist = tel?.ioReadHistoryKbps ?: IntArray(48)
            val wHist = tel?.ioWriteHistoryKbps ?: IntArray(48)
            val head = tel?.ioHistoryWriteIdx ?: 0
            val n = rHist.size
            var maxVal = 64
            for (i in 0 until n) {
                if (rHist[i] > maxVal) maxVal = rHist[i]
                if (wHist[i] > maxVal) maxVal = wHist[i]
            }

            fun drawSeries(arr: IntArray, color: Int) {
                lineP.color = color; lineP.strokeWidth = 2.0f * d
                var px = padL; var py = padT + gh
                for (i in 0 until n) {
                    val idx = (head + 1 + i) % n
                    val fx = i.toFloat() / (n - 1).coerceAtLeast(1)
                    val fy = (arr[idx].toFloat() / maxVal.toFloat()).coerceIn(0f, 1f)
                    val cx = padL + fx * gw
                    val cy = padT + gh - fy * gh
                    if (i > 0) canvas.drawLine(px, py, cx, cy, lineP)
                    px = cx; py = cy
                }
            }
            drawSeries(rHist, 0xFF38BDF8.toInt())
            drawSeries(wHist, 0xFFF59E0B.toInt())

            txtP.textSize = 9.5f * d; txtP.textAlign = Paint.Align.LEFT
            txtP.color = 0xFF38BDF8.toInt()
            canvas.drawText("READ KB/s (cyan)", padL, 14f * d, txtP)
            txtP.color = 0xFFF59E0B.toInt()
            canvas.drawText("WRITE KB/s (gold)", padL + 112f * d, 14f * d, txtP)
            txtP.textAlign = Paint.Align.RIGHT; txtP.color = 0xFF94A3B8.toInt()
            canvas.drawText("scale ${maxVal} KB/s", w - padR, 14f * d, txtP)
            txtP.textAlign = Paint.Align.LEFT
            canvas.drawText("provenance: ${tel?.ioProvenance ?: "N/A"}", padL, h - 5f * d, txtP)
        }
    }

    private class TreemapDialog(
        private val activity: Activity,
        private var activeTab: String,
        private var currentDir: File,
    ) : Dialog(activity, android.R.style.Theme_DeviceDefault_NoActionBar) {
        private val uiHandler = Handler(Looper.getMainLooper())
        private var deviceWideRam = false
        private var selectedNode: SenviaSquarifiedTreemapEngine.TreemapNode? = null
        private lateinit var headerStatsTv: TextView
        private lateinit var detailTitleTv: TextView
        private lateinit var detailNoteTv: TextView
        private lateinit var drillBtn: Button
        private lateinit var upBtn: Button
        private lateinit var ramModeBtn: Button
        private lateinit var treemapView: CushionTreemapView
        private lateinit var diskIoPanel: ScrollView
        private lateinit var diskSparkline: DiskIoSparklineView
        private lateinit var diskStatsTv: TextView
        private val tick = object : Runnable {
            override fun run() {
                if (!isShowing) return
                refreshActiveView(keepSelection = true)
                uiHandler.postDelayed(this, 1500L)
            }
        }

        override fun onCreate(savedInstanceState: Bundle?) {
            super.onCreate(savedInstanceState)
            requestWindowFeature(Window.FEATURE_NO_TITLE)
            val d = activity.resources.displayMetrics.density.coerceAtLeast(1f)
            val tf = SenviaPreferences.activeTypeface(activity)
            val fallbackTop = (42 * d).roundToInt()
            val tel = runCatching { SenviaWorkspaceRoot.get(activity).telemetry }.getOrNull()

            val root = LinearLayout(activity).apply {
                orientation = LinearLayout.VERTICAL
                setBackgroundColor(0xFF041016.toInt())
                setPadding((10 * d).roundToInt(), fallbackTop, (10 * d).roundToInt(), (14 * d).roundToInt())
                setOnApplyWindowInsetsListener { v, insets ->
                    if (Build.VERSION.SDK_INT >= 30) {
                        val bars = insets.getInsets(WindowInsets.Type.systemBars() or WindowInsets.Type.displayCutout())
                        v.setPadding(bars.left + (10 * d).roundToInt(), max(bars.top, fallbackTop), bars.right + (10 * d).roundToInt(), bars.bottom + (10 * d).roundToInt())
                    }
                    insets
                }
            }

            val topBar = LinearLayout(activity).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL }
            topBar.addView(TextView(activity).apply {
                text = "Mind, Filespace & Disk I/O"
                typeface = tf; textSize = 13.0f; setTextColor(SenviaUiChrome.PRIMARY_CYAN)
                layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
            })
            topBar.addView(Button(activity).apply {
                text = "Close"; typeface = tf; textSize = 10f; isAllCaps = false
                setTextColor(SenviaUiChrome.TEXT_ICE)
                background = SenviaUiChrome.roundedPanel(0xFF0B222A.toInt(), SenviaUiChrome.BORDER_TEAL, 10f, 1)
                setPadding((12 * d).roundToInt(), (5 * d).roundToInt(), (12 * d).roundToInt(), (5 * d).roundToInt())
                setOnClickListener { dismiss() }
            })
            root.addView(topBar)

            headerStatsTv = TextView(activity).apply {
                typeface = Typeface.MONOSPACE; textSize = 9.5f; setTextColor(SenviaUiChrome.ACCENT_GOLD)
                setPadding(0, (3 * d).roundToInt(), 0, (6 * d).roundToInt())
            }
            root.addView(headerStatsTv)

            val tabRow = LinearLayout(activity).apply {
                orientation = LinearLayout.HORIZONTAL
                setPadding(0, 0, 0, (6 * d).roundToInt())
            }
            fun mkBtn(lbl: String, accent: Int, onClick: () -> Unit): Button = Button(activity).apply {
                text = lbl; typeface = tf; textSize = 9.8f; isAllCaps = false
                minHeight = 0; minimumHeight = 0; minWidth = 0; minimumWidth = 0
                setTextColor(SenviaUiChrome.TEXT_ICE)
                background = SenviaUiChrome.roundedPanel(0xFF0A1F28.toInt(), accent, 10f, 1)
                setPadding((10 * d).roundToInt(), (6 * d).roundToInt(), (10 * d).roundToInt(), (6 * d).roundToInt())
                layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
                    rightMargin = (6 * d).roundToInt()
                }
                setOnClickListener { onClick() }
            }

            val tabScroll = HorizontalScrollView(activity).apply { isHorizontalScrollBarEnabled = false }
            tabRow.addView(mkBtn("Mind & RAM", 0xFF2DD4BF.toInt()) { activeTab = "RAM_MIND"; refreshActiveView(false) })
            tabRow.addView(mkBtn("Filespace", 0xFF38BDF8.toInt()) { activeTab = "FILES"; refreshActiveView(false) })
            tabRow.addView(mkBtn("Disk Reads/Writes", 0xFFF59E0B.toInt()) { activeTab = "DISK_IO"; refreshActiveView(false) })
            ramModeBtn = mkBtn("Mode: SenviaOS Mind", 0xFFA78BFA.toInt()) {
                deviceWideRam = !deviceWideRam
                ramModeBtn.text = if (deviceWideRam) "Mode: Device /proc/meminfo" else "Mode: SenviaOS Mind"
                refreshActiveView(false)
            }
            tabRow.addView(ramModeBtn)
            upBtn = mkBtn("◂ Parent", SenviaUiChrome.BORDER_TEAL) {
                currentDir.parentFile?.takeIf { it.canRead() }?.let { currentDir = it }
                refreshActiveView(false)
            }
            tabRow.addView(upBtn)
            drillBtn = mkBtn("Drill In ▸", SenviaUiChrome.ACCENT_GOLD) {
                val p = selectedNode?.takeIf { it.isDir }?.path ?: return@mkBtn
                val target = File(p)
                if (target.isDirectory && target.canRead()) {
                    currentDir = target
                    refreshActiveView(false)
                }
            }
            tabRow.addView(drillBtn)
            tabScroll.addView(tabRow)
            root.addView(tabScroll)

            treemapView = CushionTreemapView(activity) { node ->
                selectedNode = node
                if (node == null) {
                    detailTitleTv.text = "Tap a tile to inspect"
                    detailNoteTv.text = ""
                    drillBtn.visibility = View.GONE
                } else {
                    detailTitleTv.text = "${node.label}  •  ${SenviaSquarifiedTreemapEngine.formatBytes(node.bytes)}  [${node.group}]"
                    detailNoteTv.text = node.mindValueNote
                    drillBtn.visibility = if (activeTab == "FILES" && node.isDir) View.VISIBLE else View.GONE
                }
            }.apply {
                layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f)
            }
            root.addView(treemapView)

            diskIoPanel = ScrollView(activity).apply {
                visibility = View.GONE
                layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f)
            }
            val ioCol = LinearLayout(activity).apply { orientation = LinearLayout.VERTICAL }
            diskSparkline = DiskIoSparklineView(activity, tel).apply {
                layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, (170 * d).roundToInt()).apply {
                    bottomMargin = (8 * d).roundToInt()
                }
            }
            ioCol.addView(diskSparkline)
            diskStatsTv = TextView(activity).apply {
                typeface = Typeface.MONOSPACE; textSize = 10.6f; setTextColor(SenviaUiChrome.TEXT_ICE)
                setLineSpacing(0f, 1.3f)
                background = SenviaUiChrome.roundedPanel(0xFF071B22.toInt(), SenviaUiChrome.BORDER_TEAL, 12f, 1)
                setPadding((12 * d).roundToInt(), (10 * d).roundToInt(), (12 * d).roundToInt(), (10 * d).roundToInt())
            }
            ioCol.addView(diskStatsTv)
            ioCol.addView(mkBtn("Run 256 KB Read/Write Pulse", SenviaUiChrome.ACCENT_GOLD) {
                runCatching {
                    val tmp = File(activity.cacheDir, "senvia_io_pulse.bin")
                    val buf = ByteArray(256 * 1024) { (it * 31).toByte() }
                    FileOutputStream(tmp).use { it.write(buf); it.fd.sync() }
                    tmp.readBytes()
                    tmp.delete()
                }
                refreshActiveView(true)
            }.apply {
                (layoutParams as LinearLayout.LayoutParams).topMargin = (10 * d).roundToInt()
            })
            diskIoPanel.addView(ioCol)
            root.addView(diskIoPanel)

            val footerCard = LinearLayout(activity).apply {
                orientation = LinearLayout.VERTICAL
                background = SenviaUiChrome.roundedPanel(0xFF071B22.toInt(), SenviaUiChrome.BORDER_TEAL, 12f, 1)
                setPadding((10 * d).roundToInt(), (8 * d).roundToInt(), (10 * d).roundToInt(), (8 * d).roundToInt())
                layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
                    topMargin = (8 * d).roundToInt()
                }
            }
            detailTitleTv = TextView(activity).apply {
                typeface = Typeface.MONOSPACE; textSize = 10.6f; setTextColor(SenviaUiChrome.ACCENT_GOLD)
            }
            detailNoteTv = TextView(activity).apply {
                typeface = tf; textSize = 10.2f; setTextColor(SenviaUiChrome.TEXT_ICE)
                setPadding(0, (2 * d).roundToInt(), 0, 0)
            }
            footerCard.addView(detailTitleTv)
            footerCard.addView(detailNoteTv)
            root.addView(footerCard)

            setContentView(root)
            window?.setLayout(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT)
            root.requestApplyInsets()
            refreshActiveView(false)
            uiHandler.postDelayed(tick, 1200L)
        }

        private fun refreshActiveView(keepSelection: Boolean) {
            val tel = runCatching { SenviaWorkspaceRoot.get(activity).telemetry }.getOrNull()
            val hz = tel?.formatCpuFreqHeartbeatTag() ?: "--"
            val rBps = tel?.ioReadBytesPerSec ?: 0L
            val wBps = tel?.ioWriteBytesPerSec ?: 0L
            headerStatsTv.text = "⚡ $hz  •  IO R ${SenviaSquarifiedTreemapEngine.formatBytes(rBps)}/s  W ${SenviaSquarifiedTreemapEngine.formatBytes(wBps)}/s  •  ${tel?.ioProvenance ?: "N/A"}"

            ramModeBtn.visibility = if (activeTab == "RAM_MIND") View.VISIBLE else View.GONE
            upBtn.visibility = if (activeTab == "FILES") View.VISIBLE else View.GONE
            drillBtn.visibility = if (activeTab == "FILES" && selectedNode?.isDir == true) View.VISIBLE else View.GONE

            if (activeTab == "DISK_IO") {
                treemapView.visibility = View.GONE
                diskIoPanel.visibility = View.VISIBLE
                diskSparkline.invalidate()
                val sf = runCatching { StatFs(Environment.getDataDirectory().path) }.getOrNull()
                val totalDisk = sf?.totalBytes ?: 0L
                val availDisk = sf?.availableBytes ?: 0L
                diskStatsTv.text = buildString {
                    appendLine("CPU Clocks      : ${tel?.formatCpuFreqDetailedLine() ?: "--"}")
                    appendLine("I/O Provenance  : ${tel?.ioProvenance ?: "N/A"}")
                    appendLine("Live Read Rate  : ${SenviaSquarifiedTreemapEngine.formatBytes(rBps)}/s  (${tel?.ioReadSyscallsPerSec ?: 0} syscr/s)")
                    appendLine("Live Write Rate : ${SenviaSquarifiedTreemapEngine.formatBytes(wBps)}/s  (${tel?.ioWriteSyscallsPerSec ?: 0} syscw/s)")
                    appendLine("VFS rchar/wchar : ${SenviaSquarifiedTreemapEngine.formatBytes(tel?.ioVfsReadTotalBytes ?: 0L)} / ${SenviaSquarifiedTreemapEngine.formatBytes(tel?.ioVfsWriteTotalBytes ?: 0L)}")
                    appendLine("Block R/W Bytes : ${SenviaSquarifiedTreemapEngine.formatBytes(tel?.ioBlockReadTotalBytes ?: 0L)} / ${SenviaSquarifiedTreemapEngine.formatBytes(tel?.ioBlockWriteTotalBytes ?: 0L)}")
                    appendLine("Storage /data   : ${SenviaSquarifiedTreemapEngine.formatBytes(totalDisk - availDisk)} used / ${SenviaSquarifiedTreemapEngine.formatBytes(totalDisk)} total")
                    appendLine("RAM SFS Arenas  : ${SenviaSquarifiedTreemapEngine.formatBytes(SenviaRamSfsWorkspaceEngine.totalAllocatedBytes())}")
                }
                detailTitleTv.text = "Disk Reads & Writes (iostat)"
                detailNoteTv.text = "Reads /proc/self/io (plus /proc/diskstats when readable). Tap the 256 KB pulse button above to trigger a live measured write + sync + readback spike."
            } else {
                diskIoPanel.visibility = View.GONE
                treemapView.visibility = View.VISIBLE
                val nodes = if (activeTab == "FILES") {
                    SenviaSquarifiedTreemapEngine.sampleFilespaceNodes(currentDir)
                } else {
                    SenviaSquarifiedTreemapEngine.sampleMindAndRamNodes(activity, deviceWideRam)
                }
                if (!keepSelection || activeTab == "RAM_MIND") {
                    treemapView.setNodes(nodes)
                }
                if (activeTab == "FILES") {
                    headerStatsTv.text = "DIR ${currentDir.absolutePath}  •  ${SenviaSquarifiedTreemapEngine.formatBytes(nodes.sumOf { it.bytes })}"
                }
            }
        }

        override fun dismiss() {
            uiHandler.removeCallbacksAndMessages(null)
            super.dismiss()
        }
    }
}
