package com.senvia.workspace.core

import android.content.Context
import android.database.sqlite.SQLiteDatabase
import java.io.BufferedInputStream
import java.io.BufferedOutputStream
import java.io.ByteArrayOutputStream
import java.io.DataInputStream
import java.io.DataOutputStream
import java.io.File
import java.io.FileInputStream
import java.io.FileOutputStream
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.util.Locale

/**
 * SenviaOS v1.8.5 Android RAM-Backed Modular `SNV_SFS` Workspace Engine.
 *
 * Uses off-heap `ByteBuffer.allocateDirect(...)` arenas (zero Java GC pressure, works on 100%
 * of unrooted Android 8-16 devices and host JVM unit tests) structured with `SNV_SFS`
 * superblocks (`0x534E56AA`, `512 B` blocks, seed `0xA3F1C9B7`), Xorshift64 extent integrity
 * checks, TLA+-style journal rings, and self-verifying `.snvsfs` disk checkpointing.
 *
 * Explicitly distinct from Linux Mariner SquashFS `.sfs` OS layers. Zero `org.json.*` imports.
 */
object SenviaRamSfsWorkspaceEngine {
    const val MAGIC: Int = 0x534E56AA
    const val BLOCK_SIZE: Int = 512
    const val SEED: Long = 0xA3F1C9B7L

    enum class ModularSfsPackId(
        val id: String,
        val fileName: String,
        val title: String,
        val defaultBlocks: Int,
    ) {
        GROVE_DB_HOTCACHE("grove_db", "01_grove_db_hotcache.snvsfs", "01 · Grove SQLite & Locus Hot-Cache", 512),
        SANCTUARY_SECTOR_SIM("sanctuary_sim", "02_sanctuary_sector_sim.snvsfs", "02 · Sanctuary 18-Sector Sim Arena", 1024),
        SIMULATORS_STATE_RING("sims_ring", "03_simulators_state_ring.snvsfs", "03 · 3D Simulators Corridor Ring", 512),
        CAD_TEXTURES_STYLUS("cad_stylus", "04_cad_textures_stylus.snvsfs", "04 · CAD, Textures & Stylus Arena", 512),
        AUDIO_DSP_TELEMETRY("audio_telem", "05_audio_dsp_telemetry.snvsfs", "05 · Engine-Ear & Telemetry Ring", 256),
    }

    data class SfsExtentEntry(
        val key: String,
        val startBlock: Int,
        val blockCount: Int,
        val sizeBytes: Int,
        val xorshift64Hash: Long,
        val shorthandTag: Int,
        var dirty: Boolean,
        var lastAccessNs: Long,
    )

    class RamSfsVolume(
        val pack: ModularSfsPackId,
        val totalBlocks: Int = pack.defaultBlocks,
    ) {
        private val arena: ByteBuffer = ByteBuffer.allocateDirect(totalBlocks * BLOCK_SIZE).order(ByteOrder.LITTLE_ENDIAN)
        private val bitmap = ByteArray(totalBlocks)
        private val entries = LinkedHashMap<String, SfsExtentEntry>()
        private val journal = ArrayDeque<String>(64)
        private var journalSeq: Long = 0L

        @Volatile var ramHits: Long = 0L
            private set
        @Volatile var ramMisses: Long = 0L
            private set
        @Volatile var tamperRejections: Long = 0L
            private set
        @Volatile var evictions: Long = 0L
            private set

        init {
            bitmap[0] = 1
            writeSuperblockLocked()
        }

        private fun writeSuperblockLocked() {
            arena.putInt(0, MAGIC)
            arena.putInt(4, BLOCK_SIZE)
            arena.putInt(8, totalBlocks)
            arena.putLong(12, SEED)
            arena.putLong(20, journalSeq)
        }

        private fun recordJournalLocked(line: String) {
            journalSeq++
            if (journal.size >= 64) journal.removeFirst()
            journal.addLast("#$journalSeq $line")
            arena.putLong(20, journalSeq)
        }

        private fun allocateContiguousLocked(count: Int, fileSeed: Long): Int {
            if (count <= 0 || count >= totalBlocks) return -1
            val start = (((fileSeed % totalBlocks.toLong()) + totalBlocks.toLong()) % totalBlocks.toLong()).toInt()
            for (step in 0 until totalBlocks) {
                val cand = (start + step) % totalBlocks
                if (cand == 0 || cand + count > totalBlocks) continue
                var free = true
                for (i in 0 until count) {
                    if (bitmap[cand + i].toInt() != 0) { free = false; break }
                }
                if (free) {
                    for (i in 0 until count) bitmap[cand + i] = 1
                    return cand
                }
            }
            return -1
        }

        private fun freeLocked(startBlock: Int, blockCount: Int) {
            for (i in 0 until blockCount) {
                val idx = startBlock + i
                if (idx in 1 until totalBlocks) bitmap[idx] = 0
            }
        }

        @Synchronized
        fun putEntry(key: String, payload: ByteArray, shorthandTag: Int = 0x01, markDirty: Boolean = true): Boolean {
            if (key.isBlank() || payload.size > (totalBlocks - 1) * BLOCK_SIZE) return false
            val blocksNeeded = ((payload.size + BLOCK_SIZE - 1) / BLOCK_SIZE).coerceAtLeast(1)
            entries.remove(key)?.let { old ->
                freeLocked(old.startBlock, old.blockCount)
                recordJournalLocked("FREE $key ${old.startBlock} ${old.blockCount}")
            }
            val keySeed = SenviaIntegratedCorePackages.xorshift64LivenessHash(key.toByteArray(Charsets.UTF_8), SEED)
            var start = allocateContiguousLocked(blocksNeeded, keySeed)
            var attempts = 0
            while (start < 0 && entries.isNotEmpty() && attempts < 16) {
                val oldestKey = entries.entries.minByOrNull { it.value.lastAccessNs }?.key ?: break
                val evicted = entries.remove(oldestKey) ?: break
                freeLocked(evicted.startBlock, evicted.blockCount)
                recordJournalLocked("EVICT $oldestKey ${evicted.startBlock} ${evicted.blockCount}")
                evictions++
                start = allocateContiguousLocked(blocksNeeded, keySeed)
                attempts++
            }
            if (start < 0) return false
            val byteOff = start * BLOCK_SIZE
            for (i in payload.indices) {
                arena.put(byteOff + i, payload[i])
            }
            val hash = SenviaIntegratedCorePackages.xorshift64LivenessHash(payload, SEED)
            entries[key] = SfsExtentEntry(
                key = key,
                startBlock = start,
                blockCount = blocksNeeded,
                sizeBytes = payload.size,
                xorshift64Hash = hash,
                shorthandTag = shorthandTag,
                dirty = markDirty,
                lastAccessNs = System.nanoTime(),
            )
            recordJournalLocked("ALLOC $key $start $blocksNeeded 0x${hash.toULong().toString(16)}")
            return true
        }

        @Synchronized
        fun getEntry(key: String, verifyIntegrity: Boolean = true): ByteArray? {
            val ent = entries[key] ?: run {
                ramMisses++
                return null
            }
            val out = ByteArray(ent.sizeBytes)
            val byteOff = ent.startBlock * BLOCK_SIZE
            for (i in out.indices) {
                out[i] = arena.get(byteOff + i)
            }
            if (verifyIntegrity) {
                val actual = SenviaIntegratedCorePackages.xorshift64LivenessHash(out, SEED)
                if (actual != ent.xorshift64Hash) {
                    entries.remove(key)
                    freeLocked(ent.startBlock, ent.blockCount)
                    tamperRejections++
                    recordJournalLocked("QUARANTINE $key")
                    return null
                }
            }
            ent.lastAccessNs = System.nanoTime()
            ramHits++
            return out
        }

        @Synchronized
        fun removeEntry(key: String): Boolean {
            val ent = entries.remove(key) ?: return false
            freeLocked(ent.startBlock, ent.blockCount)
            recordJournalLocked("FREE $key ${ent.startBlock} ${ent.blockCount}")
            return true
        }

        @Synchronized
        fun clearAll() {
            entries.clear()
            bitmap.fill(0)
            bitmap[0] = 1
            journal.clear()
            writeSuperblockLocked()
        }

        @Synchronized
        fun hasDirtyEntries(): Boolean = entries.values.any { it.dirty }

        @Synchronized
        fun usedBlocks(): Int = entries.values.sumOf { it.blockCount } + 1

        @Synchronized
        fun entryCount(): Int = entries.size

        @Synchronized
        fun allocatedBytes(): Long = totalBlocks.toLong() * BLOCK_SIZE.toLong()

        @Synchronized
        fun flipFirstPayloadByteForTest(key: String): Boolean {
            val ent = entries[key] ?: return false
            if (ent.sizeBytes <= 0) return false
            val off = ent.startBlock * BLOCK_SIZE
            arena.put(off, (arena.get(off).toInt() xor 0x01).toByte())
            return true
        }

        @Synchronized
        fun flushToDisk(dir: File): File {
            dir.mkdirs()
            val target = File(dir, pack.fileName)
            val tmp = File(dir, "${pack.fileName}.tmp")
            val bodyOut = ByteArrayOutputStream()
            DataOutputStream(bodyOut).use { dos ->
                dos.writeInt(MAGIC)
                dos.writeInt(BLOCK_SIZE)
                dos.writeInt(totalBlocks)
                dos.writeLong(SEED)
                dos.writeInt(entries.size)
                for (ent in entries.values) {
                    val data = ByteArray(ent.sizeBytes)
                    val byteOff = ent.startBlock * BLOCK_SIZE
                    for (i in data.indices) data[i] = arena.get(byteOff + i)
                    dos.writeUTF(ent.key)
                    dos.writeInt(ent.shorthandTag)
                    dos.writeInt(ent.sizeBytes)
                    dos.writeLong(ent.xorshift64Hash)
                    dos.write(data)
                }
            }
            val bodyBytes = bodyOut.toByteArray()
            val trailerHash = SenviaIntegratedCorePackages.xorshift64LivenessHash(bodyBytes, SEED)
            DataOutputStream(BufferedOutputStream(FileOutputStream(tmp))).use { out ->
                out.writeInt(bodyBytes.size)
                out.write(bodyBytes)
                out.writeLong(trailerHash)
                out.flush()
            }
            if (target.exists()) target.delete()
            check(tmp.renameTo(target)) { "Atomic rename failed for ${target.name}" }
            entries.values.forEach { it.dirty = false }
            return target
        }

        @Synchronized
        fun hydrateFromDisk(dir: File): Boolean {
            val src = File(dir, pack.fileName)
            if (!src.isFile || src.length() < 24L) return false
            return runCatching {
                val (bodyBytes, expectedTrailer) = DataInputStream(BufferedInputStream(FileInputStream(src))).use { inp ->
                    val len = inp.readInt()
                    if (len <= 0 || len > 32 * 1024 * 1024) return false
                    val body = ByteArray(len)
                    inp.readFully(body)
                    val trailer = inp.readLong()
                    body to trailer
                }
                val actualTrailer = SenviaIntegratedCorePackages.xorshift64LivenessHash(bodyBytes, SEED)
                if (actualTrailer != expectedTrailer) return false
                clearAll()
                DataInputStream(bodyBytes.inputStream()).use { dis ->
                    if (dis.readInt() != MAGIC) return false
                    if (dis.readInt() != BLOCK_SIZE) return false
                    dis.readInt() // stored totalBlocks
                    if (dis.readLong() != SEED) return false
                    val count = dis.readInt()
                    if (count < 0 || count > totalBlocks) return false
                    repeat(count) {
                        val key = dis.readUTF()
                        val tag = dis.readInt()
                        val sz = dis.readInt()
                        val storedHash = dis.readLong()
                        if (sz < 0 || sz > (totalBlocks - 1) * BLOCK_SIZE) return false
                        val data = ByteArray(sz)
                        dis.readFully(data)
                        val checkHash = SenviaIntegratedCorePackages.xorshift64LivenessHash(data, SEED)
                        if (checkHash == storedHash) {
                            putEntry(key, data, tag, markDirty = false)
                        } else {
                            tamperRejections++
                        }
                    }
                }
                true
            }.getOrDefault(false)
        }
    }

    private val mounted = LinkedHashMap<ModularSfsPackId, RamSfsVolume>()
    @Volatile var lastSqlPragmaSummary: String = "pending"
        private set
    @Volatile private var lastTmpfsProbeCache: String? = null

    fun persistDir(context: Context): File = File(context.applicationContext.filesDir, "sfs_volumes")

    @Synchronized
    fun mountPack(pack: ModularSfsPackId, persistDir: File? = null): RamSfsVolume {
        mounted[pack]?.let { return it }
        val vol = RamSfsVolume(pack)
        if (persistDir != null) vol.hydrateFromDisk(persistDir)
        mounted[pack] = vol
        return vol
    }

    @Synchronized
    fun getMounted(pack: ModularSfsPackId): RamSfsVolume? = mounted[pack]

    @Synchronized
    fun unmountPack(pack: ModularSfsPackId, persistDir: File? = null, flushDirty: Boolean = true): Boolean {
        val vol = mounted.remove(pack) ?: return false
        if (flushDirty && persistDir != null && vol.hasDirtyEntries()) {
            runCatching { vol.flushToDisk(persistDir) }
        }
        vol.clearAll()
        return true
    }

    @Synchronized
    fun trimForMemoryPressure(persistDir: File?, keepActive: Set<ModularSfsPackId> = emptySet()): Int {
        var released = 0
        val toDrop = mounted.keys.filter { it !in keepActive }
        for (p in toDrop) {
            if (unmountPack(p, persistDir, flushDirty = true)) released++
        }
        return released
    }

    @Synchronized
    fun totalAllocatedBytes(): Long = mounted.values.sumOf { it.allocatedBytes() }

    fun probeTmpfsStatus(): String {
        lastTmpfsProbeCache?.let { return it }
        val detected = runCatching {
            val f = File("/proc/mounts")
            if (!f.isFile) "host_no_proc_mounts"
            else f.readLines()
                .filter { it.contains(" tmpfs ") }
                .mapNotNull { it.split(' ').getOrNull(1) }
                .filter { it == "/dev/shm" || it.startsWith("/mnt") || it == "/tmp" }
                .distinct()
                .joinToString(",")
                .ifBlank { "direct_bytebuffer_only" }
        }.getOrDefault("direct_bytebuffer_only")
        val shmNote = if (runCatching { File("/dev/shm").canWrite() }.getOrDefault(false)) "dev_shm_rw" else "offheap_direct_bb"
        return "$shmNote ($detected)".also { lastTmpfsProbeCache = it }
    }

    fun applyAdaptiveSqlRamPragmas(db: SQLiteDatabase, lowRamEco: Boolean): String {
        val cacheKb = if (lowRamEco) -1536 else -6144
        val mmapBytes = if (lowRamEco) 0L else 25_165_824L
        val applied = mutableListOf<String>()
        for ((label, sql) in listOf(
            "temp=MEM" to "PRAGMA temp_store = MEMORY;",
            "sync=NORM" to "PRAGMA synchronous = NORMAL;",
            "cache=${-cacheKb}KB" to "PRAGMA cache_size = $cacheKb;",
            "mmap=${mmapBytes / (1024L * 1024L)}MB" to "PRAGMA mmap_size = $mmapBytes;",
        )) {
            val ok = runCatching { db.rawQuery(sql, null).use { it.moveToFirst() } }.isSuccess
            if (ok) applied.add(label)
        }
        val summary = if (applied.isEmpty()) "default_sqlite" else applied.joinToString(" ")
        lastSqlPragmaSummary = summary
        return summary
    }

    fun onActivityFocused(context: Context, activitySimpleName: String) {
        val pDir = persistDir(context)
        when (activitySimpleName) {
            "SenviaGroveActivity" -> {
                mountPack(ModularSfsPackId.GROVE_DB_HOTCACHE, pDir)
                mountPack(ModularSfsPackId.SANCTUARY_SECTOR_SIM, pDir)
            }
            "SenviaAudioActivity" -> mountPack(ModularSfsPackId.AUDIO_DSP_TELEMETRY, pDir)
            "SenviaHomeActivity" -> mountPack(ModularSfsPackId.GROVE_DB_HOTCACHE, pDir)
        }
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

    @Synchronized
    fun statusJson(includeNativeBench: Boolean = false): String {
        val nativeBench = if (includeNativeBench) SenviaIntegratedCorePackages.runNativeRamSfsBenchJson(512) else null
        val allocKb = totalAllocatedBytes() / 1024L
        return buildString {
            append("{\"ok\":true,\"magic\":\"0x").append(String.format(Locale.US, "%08X", MAGIC)).append('"')
            append(",\"blockSize\":").append(BLOCK_SIZE)
            append(",\"mountedCount\":").append(mounted.size)
            append(",\"totalPacks\":").append(ModularSfsPackId.values().size)
            append(",\"allocatedKb\":").append(allocKb)
            append(",\"sqlPragmas\":\"").append(jsonEsc(lastSqlPragmaSummary)).append('"')
            append(",\"tmpfsProbe\":\"").append(jsonEsc(probeTmpfsStatus())).append('"')
            append(",\"packs\":[")
            append(mounted.entries.joinToString(",") { (id, v) ->
                "{\"id\":\"${id.id}\",\"file\":\"${id.fileName}\",\"entries\":${v.entryCount()},\"usedBlocks\":${v.usedBlocks()},\"totalBlocks\":${v.totalBlocks},\"hits\":${v.ramHits},\"misses\":${v.ramMisses},\"tamperRejects\":${v.tamperRejections},\"dirty\":${v.hasDirtyEntries()}}"
            })
            append(']')
            if (nativeBench != null) append(",\"nativeMmapBench\":").append(nativeBench)
            append('}')
        }
    }

    fun runCliSubcommand(context: Context, args: List<String>): String {
        val sub = args.firstOrNull()?.lowercase(Locale.US) ?: "status"
        val pDir = persistDir(context)
        return when (sub) {
            "bench" -> statusJson(includeNativeBench = true)
            "mount" -> {
                val id = args.getOrNull(1)?.lowercase(Locale.US)
                val target = ModularSfsPackId.values().firstOrNull { it.id == id }
                if (target != null) {
                    mountPack(target, pDir)
                } else {
                    ModularSfsPackId.values().forEach { mountPack(it, pDir) }
                }
                statusJson(includeNativeBench = false)
            }
            "unmount" -> {
                val id = args.getOrNull(1)?.lowercase(Locale.US)
                val target = ModularSfsPackId.values().firstOrNull { it.id == id }
                if (target != null) unmountPack(target, pDir, flushDirty = true)
                statusJson(includeNativeBench = false)
            }
            "trim" -> {
                val n = trimForMemoryPressure(pDir, emptySet())
                "{\"trimmed\":$n,\"status\":${statusJson(false)}}"
            }
            else -> statusJson(includeNativeBench = false)
        }
    }
}
