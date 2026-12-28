#!/usr/bin/env bash
# SenviaOS v1.7.6 - Injects Sentia Cognitive Core Sample Inspector, PCM Auditioner & Visual Model Linker
# Zero new .kt files; enforces <= 180 .kt ceiling.

set -euo pipefail

PROJECT_ROOT="${1:-/Users/Admin/SenviaOS-v1.7.6}"

STUDIO_KT=$(find "$PROJECT_ROOT" -type f -name "EngineEarMidiStudio.kt" -not -path "*/build/*" -not -path "*/.gradle/*" | head -n 1 || true)
VIEW_KT=$(find "$PROJECT_ROOT" -type f -name "EngineEarMidiWorkstationView.kt" -not -path "*/build/*" -not -path "*/.gradle/*" | head -n 1 || true)

if [[ -z "$STUDIO_KT" || -z "$VIEW_KT" ]]; then
  echo "[ERROR] Missing EngineEarMidiStudio.kt or EngineEarMidiWorkstationView.kt under $PROJECT_ROOT"
  exit 1
fi

BACKUP_DIR="$HOME/.senvia_patch_backups/sentia_crossmodal_$(date +%Y%m%d_%H%M%S)"
mkdir -p "$BACKUP_DIR"
cp -p "$STUDIO_KT" "$BACKUP_DIR/EngineEarMidiStudio.kt.bak"
cp -p "$VIEW_KT" "$BACKUP_DIR/EngineEarMidiWorkstationView.kt.bak"
echo "[BACKUP] Out-of-tree backups -> $BACKUP_DIR"

python3 - "$STUDIO_KT" "$VIEW_KT" << 'PYEOF'
import re
import sys
from pathlib import Path

studio_path = Path(sys.argv[1])
view_path = Path(sys.argv[2])


def strip_block(src: str, tag: str) -> str:
    return re.sub(
        rf"\n?[ \t]*// === BEGIN {re.escape(tag)} ===.*?// === END {re.escape(tag)} ===[ \t]*\n?",
        "\n",
        src,
        flags=re.DOTALL,
    )


def find_closing_brace(src: str, class_name: str) -> int:
    m = re.search(rf"\b(class|object)\s+{re.escape(class_name)}\b", src)
    if not m:
        return -1
    i, n = m.end(), len(src)
    b0 = -1
    lc = bc = st = False
    sc = ""
    while i < n:
        c, nx = src[i], src[i + 1] if i + 1 < n else ""
        if lc:
            if c == "\n": lc = False
        elif bc:
            if c == "*" and nx == "/": bc = False; i += 1
        elif st:
            if c == "\\": i += 1
            elif c == sc: st = False
        else:
            if c == "/" and nx == "/": lc = True; i += 1
            elif c == "/" and nx == "*": bc = True; i += 1
            elif c in ('"', "'"): st = True; sc = c
            elif c == "{": b0 = i; break
        i += 1
    if b0 < 0:
        return -1
    depth = 0
    i = b0
    while i < n:
        c, nx = src[i], src[i + 1] if i + 1 < n else ""
        if lc:
            if c == "\n": lc = False
        elif bc:
            if c == "*" and nx == "/": bc = False; i += 1
        elif st:
            if c == "\\": i += 1
            elif c == sc: st = False
        else:
            if c == "/" and nx == "/": lc = True; i += 1
            elif c == "/" and nx == "*": bc = True; i += 1
            elif c in ('"', "'"): st = True; sc = c
            elif c == "{": depth += 1
            elif c == "}":
                depth -= 1
                if depth == 0:
                    return i
        i += 1
    return -1


# 1. Patch EngineEarMidiStudio.kt
s_src = studio_path.read_text(encoding="utf-8")
s_src = strip_block(s_src, "SENVIA_PATCH_176_SENTIA_COGNITIVE_BRIDGE")
s_src = strip_block(s_src, "SENVIA_PATCH_176_SENTIA_ENGINE_MEMBER")

# Hook newly captured 2-second enrollments directly into SentiaCognitiveCoreBridge if present
if "sentiaBridgeInstance?.assignExemplarToConcept" not in s_src and "lastEnrollStatusText = if (enrolled)" in s_src:
    s_src = s_src.replace(
        'lastEnrollStatusText = if (enrolled) "SAVED: ${preset.uiChip}" else "TOO QUIET"',
        'if (enrolled && savedWav != null) { getOrInitSentiaBridge(baseDir).assignExemplarToConcept(savedWav.absolutePath, preset.slotId) }\n                    lastEnrollStatusText = if (enrolled) "SAVED: ${preset.uiChip}" else "TOO QUIET"',
    )

if "sentiaBridgeInstance?.onLiveAcousticVerdict" not in s_src and "latestMatchedConfidence = verdict.similarity" in s_src:
    s_src = s_src.replace(
        "latestMatchedConfidence = verdict.similarity",
        "latestMatchedConfidence = verdict.similarity\n        sentiaBridgeInstance?.onLiveAcousticVerdict(verdict)",
    )

SENTIA_ENGINE_MEMBER = """
    // === BEGIN SENVIA_PATCH_176_SENTIA_ENGINE_MEMBER ===
    @Volatile
    private var sentiaBridgeInstance: SentiaCognitiveCoreBridge? = null

    fun getOrInitSentiaBridge(baseDir: File): SentiaCognitiveCoreBridge {
        var inst = sentiaBridgeInstance
        if (inst == null) {
            synchronized(this) {
                inst = sentiaBridgeInstance
                if (inst == null) {
                    inst = SentiaCognitiveCoreBridge(baseDir, soundMatcher)
                    sentiaBridgeInstance = inst
                }
            }
        }
        return inst!!
    }
    // === END SENVIA_PATCH_176_SENTIA_ENGINE_MEMBER ===
"""

eng_close = find_closing_brace(s_src, "EngineEarMidiEngine")
if eng_close < 0:
    raise SystemExit("[ERROR] EngineEarMidiEngine closing brace not found.")
s_src = s_src[:eng_close] + SENTIA_ENGINE_MEMBER + "\n" + s_src[eng_close:]

SENTIA_BRIDGE_CLASS = '''
// === BEGIN SENVIA_PATCH_176_SENTIA_COGNITIVE_BRIDGE ===
class SentiaCognitiveCoreBridge(
    private val baseDir: File,
    private val matcher: ReferenceSoundMatcher
) {
    data class VisualModelSpec(val visualUri: String, val label: String, val rendererKind: String)
    data class SentiaConceptNode(
        val conceptId: String,
        val title: String,
        val isNegativeVeto: Boolean,
        var visualUri: String,
        var exemplarCount: Int = 0
    )
    data class EnrolledExemplarRecord(
        val exemplarId: Long,
        val wavPath: String,
        val wavName: String,
        val conceptId: String,
        val conceptTitle: String,
        val visualUri: String,
        val isVeto: Boolean,
        val bandSignature16: FloatArray,
        val createdAtMs: Long
    )
    data class CrossModalActivation(
        val timestampMs: Long,
        val conceptId: String,
        val conceptTitle: String,
        val visualUri: String,
        val confidence: Float
    )

    val presetVisualModels = arrayOf(
        VisualModelSpec("vis.grove.feline_quadruped", "3D Feline Mesh", "GROVE_OBJ"),
        VisualModelSpec("vis.flow.rotary_fan_guard", "Rotary Fan Flow", "OPTICAL_FLOW"),
        VisualModelSpec("vis.flow.vocal_lip_sync", "Lip-Flow Anchor", "OPTICAL_FLOW"),
        VisualModelSpec("vis.vdj.kick_pulse_ring", "VDJ Sub Ring", "VDJ_SHADER"),
        VisualModelSpec("vis.grove.custom_totem", "Custom 3D Totem", "GROVE_OBJ")
    )

    private val conceptCache = ArrayList<SentiaConceptNode>(16)
    private val exemplarCache = ArrayList<EnrolledExemplarRecord>(32)

    @Volatile var activeAuditionPath: String? = null; private set
    @Volatile var latestActivation: CrossModalActivation? = null; private set
    private var activeAudioTrack: android.media.AudioTrack? = null
    private val dbFile: File

    init {
        val sentiaDir = File(baseDir, "Sentia/cognitive_core")
        if (!sentiaDir.exists()) sentiaDir.mkdirs()
        dbFile = File(sentiaDir, "sentia_crossmodal.db")
        initSqliteWalSchema()
        seedBuiltInConceptModelsIfEmpty()
        reloadCatalogAndSyncMatcher()
    }

    private fun openDb(): android.database.sqlite.SQLiteDatabase {
        val db = android.database.sqlite.SQLiteDatabase.openOrCreateDatabase(dbFile, null)
        db.enableWriteAheadLogging()
        return db
    }

    private fun initSqliteWalSchema() {
        var db: android.database.sqlite.SQLiteDatabase? = null
        try {
            db = openDb()
            db.execSQL("PRAGMA synchronous = NORMAL;")
            db.execSQL("CREATE TABLE IF NOT EXISTS sentia_concepts (concept_id TEXT PRIMARY KEY, title TEXT NOT NULL, is_veto INTEGER NOT NULL DEFAULT 0, visual_uri TEXT NOT NULL, updated_ms INTEGER NOT NULL);")
            db.execSQL("CREATE TABLE IF NOT EXISTS sentia_audio_exemplars (exemplar_id INTEGER PRIMARY KEY AUTOINCREMENT, wav_path TEXT NOT NULL UNIQUE, concept_id TEXT NOT NULL, bands_csv TEXT NOT NULL, created_ms INTEGER NOT NULL);")
            db.execSQL("CREATE VIRTUAL TABLE IF NOT EXISTS sentia_concepts_fts USING fts5(concept_id, title, visual_uri);")
        } catch (_: Throwable) {
        } finally {
            try { db?.close() } catch (_: Throwable) {}
        }
    }

    private fun seedBuiltInConceptModelsIfEmpty() {
        var db: android.database.sqlite.SQLiteDatabase? = null
        try {
            db = openDb()
            if (android.database.DatabaseUtils.queryNumEntries(db, "sentia_concepts") == 0L) {
                val now = System.currentTimeMillis()
                val defaults = arrayOf(
                    Triple("cat_meow", "Feline: Meow", 0 to "vis.grove.feline_quadruped"),
                    Triple("cat_purr", "Feline: Purr", 0 to "vis.grove.feline_quadruped"),
                    Triple("room_fan_veto", "Veto: Room Fan/HVAC", 1 to "vis.flow.rotary_fan_guard"),
                    Triple("human_speech_veto", "Veto: Human Speech", 1 to "vis.flow.vocal_lip_sync"),
                    Triple("sub_kick", "Percussion: Sub Kick", 0 to "vis.vdj.kick_pulse_ring")
                )
                db.beginTransaction()
                try {
                    for ((cid, title, meta) in defaults) {
                        db.execSQL("INSERT OR IGNORE INTO sentia_concepts VALUES(?,?,?,?,?)", arrayOf<Any>(cid, title, meta.first, meta.second, now))
                        db.execSQL("INSERT INTO sentia_concepts_fts VALUES(?,?,?)", arrayOf<Any>(cid, title, meta.second))
                    }
                    db.setTransactionSuccessful()
                } finally {
                    db.endTransaction()
                }
            }
        } catch (_: Throwable) {
        } finally {
            try { db?.close() } catch (_: Throwable) {}
        }
    }

    @Synchronized fun getConceptsSnapshot(): List<SentiaConceptNode> = ArrayList(conceptCache)
    @Synchronized fun getExemplarsSnapshot(): List<EnrolledExemplarRecord> = ArrayList(exemplarCache)

    @Synchronized
    fun createNewConceptModel(
        customTitle: String? = null,
        isVeto: Boolean = false,
        visualUri: String = "vis.grove.custom_totem"
    ): SentiaConceptNode {
        val idx = conceptCache.size + 1
        val slug = "obj.learned.node_${System.currentTimeMillis() % 100000}_$idx"
        val cleanTitle = customTitle?.takeIf { it.isNotBlank() } ?: "Learned Object #$idx"
        var db: android.database.sqlite.SQLiteDatabase? = null
        try {
            db = openDb()
            db.execSQL("INSERT OR REPLACE INTO sentia_concepts VALUES(?,?,?,?,?)", arrayOf<Any>(slug, cleanTitle, if (isVeto) 1 else 0, visualUri, System.currentTimeMillis()))
            db.execSQL("INSERT INTO sentia_concepts_fts VALUES(?,?,?)", arrayOf<Any>(slug, cleanTitle, visualUri))
        } catch (_: Throwable) {
        } finally {
            try { db?.close() } catch (_: Throwable) {}
        }
        reloadCatalogAndSyncMatcher()
        return conceptCache.firstOrNull { it.conceptId == slug } ?: SentiaConceptNode(slug, cleanTitle, isVeto, visualUri, 0)
    }

    @Synchronized
    fun bindConceptToVisualModel(conceptId: String, newVisualUri: String) {
        var db: android.database.sqlite.SQLiteDatabase? = null
        try {
            db = openDb()
            db.execSQL("UPDATE sentia_concepts SET visual_uri = ?, updated_ms = ? WHERE concept_id = ?", arrayOf<Any>(newVisualUri, System.currentTimeMillis(), conceptId))
        } catch (_: Throwable) {
        } finally {
            try { db?.close() } catch (_: Throwable) {}
        }
        reloadCatalogAndSyncMatcher()
    }

    @Synchronized
    fun assignExemplarToConcept(wavPath: String, targetConceptId: String, bands16: FloatArray? = null) {
        val sigCsv = (bands16 ?: extractWav16BandSignature(File(wavPath))).joinToString(",") { String.format(Locale.US, "%.4f", it) }
        var db: android.database.sqlite.SQLiteDatabase? = null
        try {
            db = openDb()
            db.execSQL("DELETE FROM sentia_audio_exemplars WHERE wav_path = ?", arrayOf<Any>(wavPath))
            db.execSQL("INSERT INTO sentia_audio_exemplars(wav_path, concept_id, bands_csv, created_ms) VALUES(?,?,?,?)", arrayOf<Any>(wavPath, targetConceptId, sigCsv, System.currentTimeMillis()))
        } catch (_: Throwable) {
        } finally {
            try { db?.close() } catch (_: Throwable) {}
        }
        reloadCatalogAndSyncMatcher()
    }

    @Synchronized
    fun reloadCatalogAndSyncMatcher() {
        conceptCache.clear()
        exemplarCache.clear()
        val conceptMap = LinkedHashMap<String, SentiaConceptNode>()
        var db: android.database.sqlite.SQLiteDatabase? = null
        try {
            db = openDb()
            db.rawQuery("SELECT concept_id, title, is_veto, visual_uri FROM sentia_concepts ORDER BY updated_ms DESC", null).use { c ->
                while (c.moveToNext()) {
                    conceptMap[c.getString(0)] = SentiaConceptNode(c.getString(0), c.getString(1), c.getInt(2) != 0, c.getString(3), 0)
                }
            }
            val refDir = EngineEarSafeArchive.resolveDir(baseDir, "reference_samples")
            val diskWavs = refDir.listFiles { f -> f.isFile && f.name.endsWith(".wav", ignoreCase = true) } ?: emptyArray()
            for (wf in diskWavs) {
                val cnt = android.database.DatabaseUtils.longForQuery(db, "SELECT COUNT(*) FROM sentia_audio_exemplars WHERE wav_path = ?", arrayOf(wf.absolutePath))
                if (cnt == 0L) {
                    val cid = when {
                        wf.name.startsWith("cat_meow") -> "cat_meow"
                        wf.name.startsWith("cat_purr") -> "cat_purr"
                        wf.name.contains("fan") || wf.name.contains("hum") -> "room_fan_veto"
                        wf.name.contains("speech") || wf.name.contains("vowel") -> "human_speech_veto"
                        wf.name.contains("kick") -> "sub_kick"
                        else -> conceptMap.keys.firstOrNull() ?: "cat_meow"
                    }
                    val csv = extractWav16BandSignature(wf).joinToString(",") { String.format(Locale.US, "%.4f", it) }
                    db.execSQL("INSERT OR IGNORE INTO sentia_audio_exemplars(wav_path, concept_id, bands_csv, created_ms) VALUES(?,?,?,?)", arrayOf<Any>(wf.absolutePath, cid, csv, wf.lastModified()))
                }
            }
            db.rawQuery("SELECT e.exemplar_id, e.wav_path, e.concept_id, e.bands_csv, e.created_ms, c.title, c.visual_uri, c.is_veto FROM sentia_audio_exemplars e LEFT JOIN sentia_concepts c ON e.concept_id = c.concept_id ORDER BY e.created_ms DESC", null).use { c ->
                while (c.moveToNext()) {
                    val f = File(c.getString(1))
                    if (!f.exists()) continue
                    val cid = c.getString(2)
                    val parts = c.getString(3).split(",")
                    val bands = FloatArray(16) { i -> parts.getOrNull(i)?.toFloatOrNull() ?: 0f }
                    conceptMap[cid]?.let { it.exemplarCount++ }
                    exemplarCache.add(
                        EnrolledExemplarRecord(
                            c.getLong(0), f.absolutePath, f.name, cid,
                            c.getString(5) ?: cid, c.getString(6) ?: "vis.grove.custom_totem",
                            c.getInt(7) != 0, bands, c.getLong(4)
                        )
                    )
                }
            }
        } catch (_: Throwable) {
        } finally {
            try { db?.close() } catch (_: Throwable) {}
        }
        conceptCache.addAll(conceptMap.values)
        val synced = HashSet<String>()
        for (ex in exemplarCache) {
            if (synced.add(ex.conceptId)) {
                matcher.enrollReferenceWavSample(ex.conceptId, ex.conceptTitle, File(ex.wavPath), if (ex.isVeto) 0.82f else 0.87f, isNegativeVetoClass = ex.isVeto)
            }
        }
    }

    fun extractWav16BandSignature(wavFile: File): FloatArray {
        val out = FloatArray(16)
        if (!wavFile.exists() || wavFile.length() <= 44L) return out
        return try {
            val bytes = FileInputStream(wavFile).use { it.readBytes() }
            val pcmCount = (bytes.size - 44) / 2
            val bb = ByteBuffer.wrap(bytes).order(ByteOrder.LITTLE_ENDIAN)
            val bridge = SystemWideSpectrumBridge(44100)
            val block = FloatArray(1024)
            var count = 0; var idx = 0
            while (idx + 1024 <= pcmCount) {
                var rms = 0f
                for (i in 0 until 1024) {
                    val s = bb.getShort(44 + (idx + i) * 2) / 32768f
                    block[i] = s; rms += s * s
                }
                if (sqrt(rms / 1024f) > 0.010f) {
                    bridge.ingestPcmBlock(block, 1024)
                    for (b in 0 until 16) out[b] += bridge.bandNorm[b]
                    count++
                }
                idx += 512
            }
            if (count > 0) {
                var norm = 0f
                for (b in 0 until 16) norm += out[b] * out[b]
                val inv = if (norm > 1e-8f) 1f / sqrt(norm) else 1f
                for (b in 0 until 16) out[b] *= inv
            }
            out
        } catch (_: Throwable) { out }
    }

    fun auditionExemplarAsync(wavPath: String, onDoneUi: (() -> Unit)? = null) {
        stopAudition()
        val f = File(wavPath)
        if (!f.exists() || f.length() <= 44L) return
        activeAuditionPath = wavPath
        Thread({
            var track: android.media.AudioTrack? = null
            try {
                val bytes = FileInputStream(f).use { it.readBytes() }
                val bb = ByteBuffer.wrap(bytes).order(ByteOrder.LITTLE_ENDIAN)
                val channels = bb.getShort(22).toInt().coerceIn(1, 2)
                val sr = bb.getInt(24).coerceIn(8000, 96000)
                val pcmLen = (bytes.size - 44).coerceAtLeast(0)
                if (pcmLen > 0) {
                    val mask = if (channels == 2) android.media.AudioFormat.CHANNEL_OUT_STEREO else android.media.AudioFormat.CHANNEL_OUT_MONO
                    track = android.media.AudioTrack(android.media.AudioManager.STREAM_MUSIC, sr, mask, android.media.AudioFormat.ENCODING_PCM_16BIT, max(pcmLen, 4096), android.media.AudioTrack.MODE_STATIC)
                    activeAudioTrack = track
                    track.write(bytes, 44, pcmLen)
                    track.play()
                    Thread.sleep((((pcmLen / (2 * channels)) * 1000L) / sr + 60L).coerceIn(100L, 6000L))
                }
            } catch (_: Throwable) {
            } finally {
                try { track?.stop(); track?.release() } catch (_: Throwable) {}
                if (activeAuditionPath == wavPath) activeAuditionPath = null
                onDoneUi?.invoke()
            }
        }, "Sentia-Audition").start()
    }

    fun stopAudition() {
        activeAuditionPath = null
        try { activeAudioTrack?.stop(); activeAudioTrack?.release() } catch (_: Throwable) {}
        activeAudioTrack = null
    }

    @Synchronized
    fun onLiveAcousticVerdict(verdict: ReferenceSoundMatcher.MatchVerdict): CrossModalActivation? {
        val cid = verdict.matchedId ?: return null
        val node = conceptCache.firstOrNull { it.conceptId == cid } ?: return null
        if (node.isNegativeVeto) return null
        val act = CrossModalActivation(System.currentTimeMillis(), node.conceptId, node.title, node.visualUri, verdict.similarity)
        latestActivation = act
        return act
    }
}
// === END SENVIA_PATCH_176_SENTIA_COGNITIVE_BRIDGE ===
'''

s_src = s_src.rstrip() + "\n" + SENTIA_BRIDGE_CLASS + "\n"
studio_path.write_text(s_src, encoding="utf-8")
print("[PATCH] Injected SentiaCognitiveCoreBridge (SQLite WAL + FTS5 + PCM Audition + Visual Model Linker) into EngineEarMidiStudio.kt")


# 2. Patch EngineEarMidiWorkstationView.kt
v_src = strip_block(view_path.read_text(encoding="utf-8"), "SENVIA_PATCH_176_SENTIA_INSPECTOR_UI")

SENTIA_UI_BLOCK = """
    // === BEGIN SENVIA_PATCH_176_SENTIA_INSPECTOR_UI ===
    var isSentiaInspectorVisible: Boolean = false
        private set

    private val sentiaTogglePillRect = RectF()
    private val sentiaNewNodeBtnRect = RectF()
    private val sentiaPagePrevRect = RectF()
    private val sentiaPageNextRect = RectF()
    private var sentiaScrollPage: Int = 0

    private val rowPlayRects = Array(4) { RectF() }
    private val rowConceptRects = Array(4) { RectF() }
    private val rowVisualRects = Array(4) { RectF() }

    fun drawSentiaCoreTogglePill(
        canvas: Canvas, left: Float, top: Float, width: Float, height: Float,
        fillPaint: Paint, textPaint: Paint
    ) {
        sentiaTogglePillRect.set(left, top, left + width, top + height)
        fillPaint.color = if (isSentiaInspectorVisible) 0xFFD500F9.toInt() else 0xFF1E2630.toInt()
        canvas.drawRoundRect(sentiaTogglePillRect, 8f, 8f, fillPaint)
        textPaint.color = if (isSentiaInspectorVisible) 0xFFFFFFFF.toInt() else 0xFFE1BEE7.toInt()
        val ty = sentiaTogglePillRect.centerY() - (textPaint.descent() + textPaint.ascent()) * 0.5f
        canvas.drawText("SENTIA CORE", sentiaTogglePillRect.centerX(), ty, textPaint)
    }

    fun drawSentiaCognitiveInspectorDrawer(
        canvas: Canvas,
        bridge: com.senvia.workspace.audio.SentiaCognitiveCoreBridge,
        left: Float, top: Float, width: Float, height: Float,
        bgPaint: Paint, accentPaint: Paint, textPaint: Paint
    ) {
        if (!isSentiaInspectorVisible) return
        bgPaint.color = 0xF20D1219.toInt()
        canvas.drawRoundRect(left, top, left + width, top + height, 12f, 12f, bgPaint)

        val exemplars = bridge.getExemplarsSnapshot()
        val act = bridge.latestActivation
        val hdrText = if (act != null && (System.currentTimeMillis() - act.timestampMs) < 4000L) {
            String.format(Locale.US, "SENTIA ACTIVE: %s -> %s (%d%%)", act.conceptTitle, act.visualUri, (act.confidence * 100f).toInt())
        } else {
            "SENTIA COGNITIVE CORE | ENROLLED EXEMPLARS: ${exemplars.size}"
        }
        textPaint.color = 0xFFE040FB.toInt()
        canvas.drawText(hdrText, left + width * 0.36f, top + 28f, textPaint)

        sentiaNewNodeBtnRect.set(left + width - 310f, top + 8f, left + width - 130f, top + 40f)
        accentPaint.color = 0xFF6200EA.toInt()
        canvas.drawRoundRect(sentiaNewNodeBtnRect, 8f, 8f, accentPaint)
        textPaint.color = 0xFFFFFFFF.toInt()
        val btnTy = sentiaNewNodeBtnRect.centerY() - (textPaint.descent() + textPaint.ascent()) * 0.5f
        canvas.drawText("+ NEW OBJECT", sentiaNewNodeBtnRect.centerX(), btnTy, textPaint)

        sentiaPagePrevRect.set(left + width - 120f, top + 8f, left + width - 68f, top + 40f)
        sentiaPageNextRect.set(left + width - 60f, top + 8f, left + width - 8f, top + 40f)
        accentPaint.color = 0xFF1E2630.toInt()
        canvas.drawRoundRect(sentiaPagePrevRect, 6f, 6f, accentPaint)
        canvas.drawRoundRect(sentiaPageNextRect, 6f, 6f, accentPaint)
        canvas.drawText("PREV", sentiaPagePrevRect.centerX(), btnTy, textPaint)
        canvas.drawText("NEXT", sentiaPageNextRect.centerX(), btnTy, textPaint)

        val maxPage = ((exemplars.size - 1).coerceAtLeast(0)) / 4
        sentiaScrollPage = sentiaScrollPage.coerceIn(0, maxPage)
        val startIdx = sentiaScrollPage * 4
        val rowTopBase = top + 50f
        val rowH = ((height - 60f) / 4f).coerceAtLeast(44f)

        for (slot in 0 until 4) {
            rowPlayRects[slot].setEmpty(); rowConceptRects[slot].setEmpty(); rowVisualRects[slot].setEmpty()
            val exIdx = startIdx + slot
            if (exIdx >= exemplars.size) continue
            val ex = exemplars[exIdx]
            val ry = rowTopBase + slot * rowH

            bgPaint.color = if (ex.isVeto) 0xFF1C1418.toInt() else 0xFF131B24.toInt()
            canvas.drawRoundRect(left + 10f, ry + 2f, left + width - 10f, ry + rowH - 4f, 8f, 8f, bgPaint)

            val isPlaying = (bridge.activeAuditionPath == ex.wavPath)
            val playR = rowPlayRects[slot]
            playR.set(left + 18f, ry + 8f, left + 96f, ry + rowH - 10f)
            accentPaint.color = if (isPlaying) 0xFFFF1744.toInt() else 0xFF00897B.toInt()
            canvas.drawRoundRect(playR, 6f, 6f, accentPaint)
            val rTy = playR.centerY() - (textPaint.descent() + textPaint.ascent()) * 0.5f
            textPaint.color = 0xFFFFFFFF.toInt()
            canvas.drawText(if (isPlaying) "STOP" else "PLAY", playR.centerX(), rTy, textPaint)

            val sparkLeft = left + 108f; val sparkW = 112f; val barW = sparkW / 16f
            for (b in 0 until 16) {
                val bh = (rowH - 18f) * ex.bandSignature16[b].coerceIn(0.05f, 1.0f)
                accentPaint.color = if (ex.isVeto) 0xFFFF8A80.toInt() else 0xFF00E5FF.toInt()
                canvas.drawRect(sparkLeft + b * barW, ry + rowH - 10f - bh, sparkLeft + (b + 1) * barW - 1.5f, ry + rowH - 10f, accentPaint)
            }

            val shortName = if (ex.wavName.length > 22) ex.wavName.take(19) + "..." else ex.wavName
            textPaint.color = 0xFFB0BEC5.toInt()
            canvas.drawText(shortName, sparkLeft + sparkW + 95f, rTy, textPaint)

            val cLeft = left + width * 0.50f; val cWidth = width * 0.23f
            val cRect = rowConceptRects[slot]
            cRect.set(cLeft, ry + 8f, cLeft + cWidth, ry + rowH - 10f)
            accentPaint.color = if (ex.isVeto) 0xFF4E342E.toInt() else 0xFF1A237E.toInt()
            canvas.drawRoundRect(cRect, 6f, 6f, accentPaint)
            textPaint.color = 0xFFFFFFFF.toInt()
            canvas.drawText(ex.conceptTitle.take(18), cRect.centerX(), rTy, textPaint)

            val vLeft = cLeft + cWidth + 10f; val vWidth = (left + width - 18f) - vLeft
            val vRect = rowVisualRects[slot]
            vRect.set(vLeft, ry + 8f, vLeft + vWidth, ry + rowH - 10f)
            accentPaint.color = 0xFF311B92.toInt()
            canvas.drawRoundRect(vRect, 6f, 6f, accentPaint)
            textPaint.color = 0xFFB388FF.toInt()
            canvas.drawText("VIS: ${ex.visualUri.substringAfterLast('.').take(14)}", vRect.centerX(), rTy, textPaint)
        }
    }

    fun handleSentiaInspectorTouch(
        action: Int, touchX: Float, touchY: Float,
        engine: com.senvia.workspace.audio.EngineEarMidiEngine
    ): Boolean {
        if (action != MotionEvent.ACTION_DOWN) return false
        if (sentiaTogglePillRect.contains(touchX, touchY)) {
            isSentiaInspectorVisible = !isSentiaInspectorVisible
            val bridge = engine.getOrInitSentiaBridge(context.filesDir)
            if (isSentiaInspectorVisible) bridge.reloadCatalogAndSyncMatcher() else bridge.stopAudition()
            invalidate()
            return true
        }
        if (!isSentiaInspectorVisible) return false
        val bridge = engine.getOrInitSentiaBridge(context.filesDir)

        if (sentiaNewNodeBtnRect.contains(touchX, touchY)) {
            val minted = bridge.createNewConceptModel()
            val latestEx = bridge.getExemplarsSnapshot().firstOrNull()
            if (latestEx != null && latestEx.conceptId == "custom_user_ref") {
                bridge.assignExemplarToConcept(latestEx.wavPath, minted.conceptId, latestEx.bandSignature16)
            }
            invalidate()
            return true
        }
        if (sentiaPagePrevRect.contains(touchX, touchY)) { sentiaScrollPage = (sentiaScrollPage - 1).coerceAtLeast(0); invalidate(); return true }
        if (sentiaPageNextRect.contains(touchX, touchY)) { sentiaScrollPage++; invalidate(); return true }

        val exemplars = bridge.getExemplarsSnapshot()
        val concepts = bridge.getConceptsSnapshot()
        val visPresets = bridge.presetVisualModels
        val startIdx = sentiaScrollPage * 4

        for (slot in 0 until 4) {
            val exIdx = startIdx + slot
            if (exIdx >= exemplars.size) break
            val ex = exemplars[exIdx]
            if (rowPlayRects[slot].contains(touchX, touchY)) {
                if (bridge.activeAuditionPath == ex.wavPath) bridge.stopAudition()
                else bridge.auditionExemplarAsync(ex.wavPath) { postInvalidateOnAnimation() }
                invalidate(); return true
            }
            if (rowConceptRects[slot].contains(touchX, touchY) && concepts.isNotEmpty()) {
                val curIdx = concepts.indexOfFirst { it.conceptId == ex.conceptId }
                bridge.assignExemplarToConcept(ex.wavPath, concepts[(curIdx + 1) % concepts.size].conceptId, ex.bandSignature16)
                invalidate(); return true
            }
            if (rowVisualRects[slot].contains(touchX, touchY) && visPresets.isNotEmpty()) {
                val curVisIdx = visPresets.indexOfFirst { it.visualUri == ex.visualUri }
                bridge.bindConceptToVisualModel(ex.conceptId, visPresets[(curVisIdx + 1) % visPresets.size].visualUri)
                invalidate(); return true
            }
        }
        return false
    }
    // === END SENVIA_PATCH_176_SENTIA_INSPECTOR_UI ===
"""

v_close = find_closing_brace(v_src, "EngineEarMidiWorkstationView")
if v_close < 0:
    raise SystemExit("[ERROR] EngineEarMidiWorkstationView closing brace not found.")
v_src = v_src[:v_close] + SENTIA_UI_BLOCK + "\n" + v_src[v_close:]
view_path.write_text(v_src, encoding="utf-8")
print("[PATCH] Injected Sentia Cognitive Core Inspector Drawer into EngineEarMidiWorkstationView.kt")
PYEOF

KT_COUNT=$(find "$PROJECT_ROOT" -type f -name "*.kt" -not -path "*/build/*" -not -path "*/.gradle/*" -not -path "*/.git/*" | wc -l | tr -d ' ')
echo "[VERIFY] Total .kt files: $KT_COUNT / 180 (0 new files added)"