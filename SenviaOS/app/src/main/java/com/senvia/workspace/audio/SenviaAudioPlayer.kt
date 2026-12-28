package com.senvia.workspace.audio

import android.Manifest
import android.app.Activity
import android.app.AlertDialog
import android.app.Dialog
import android.content.ContentUris
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.LinearGradient
import android.graphics.Matrix
import android.graphics.Paint
import android.graphics.Path
import android.graphics.PorterDuff
import android.graphics.PorterDuffXfermode
import android.graphics.RadialGradient
import android.graphics.RectF
import android.graphics.Shader
import android.graphics.SurfaceTexture
import android.graphics.Typeface
import android.graphics.drawable.ColorDrawable
import android.media.AudioAttributes
import android.media.AudioFormat
import android.media.AudioTrack
import android.media.MediaCodec
import android.media.MediaExtractor
import android.media.MediaFormat
import android.media.PlaybackParams
import android.net.Uri
import android.os.Build
import android.os.Environment
import android.os.Handler
import android.os.Looper
import android.provider.DocumentsContract
import android.provider.MediaStore
import android.text.TextUtils
import android.view.Gravity
import android.view.Surface
import android.view.TextureView
import android.view.View
import android.view.ViewGroup
import android.view.Window
import android.view.WindowInsets
import android.view.WindowInsetsController
import android.widget.Button
import android.widget.EditText
import android.widget.FrameLayout
import android.widget.HorizontalScrollView
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.SeekBar
import android.widget.TextView
import android.widget.Toast
import com.senvia.workspace.android.AndroidWorkspaceStorage
import com.senvia.workspace.android.SenviaRuntimeBootstrap
import com.senvia.workspace.config.SenviaPreferences
import com.senvia.workspace.files.SenviaFilesActivity
import com.senvia.workspace.ui.SenviaSafeUi
import com.senvia.workspace.ui.SenviaUiChrome
import com.senvia.workspace.ui.SenviaWrapFlowLayout
import java.io.File
import java.io.RandomAccessFile
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.util.Collections
import java.util.Locale
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicLong
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.exp
import kotlin.math.max
import kotlin.math.min
import kotlin.math.pow
import kotlin.math.roundToInt
import kotlin.math.sin
import kotlin.math.sqrt
import kotlin.math.tan

// Multi-Codec Audio & Video Decoder (FLAC, WAV, MP3, OGG, OPUS, M4A/AAC, MP4, MKV, WEBM, MOV, AVI, H.264/HEVC/VP9/AV1) & Playlist Queue
object SenviaAudioPlayer {

    enum class RepeatMode(val label: String) {
        ALL("Loop Queue"),
        ONE("Loop Track"),
        OFF("Play Once");

        fun next(): RepeatMode = when (this) {
            ALL -> ONE
            ONE -> OFF
            OFF -> ALL
        }
    }

    data class PlayerState(
        val playing: Boolean = false,
        val paused: Boolean = false,
        val trackTitle: String = "(No track loaded)",
        val codecInfo: String = "FLAC • WAV • MP3 • OGG • OPUS • M4A • MP4 • MKV • WEBM • MOV • H.264/HEVC/VP9",
        val positionSec: Int = 0,
        val durationSec: Int = 0,
        val currentIndex: Int = -1,
        val queueSize: Int = 0,
        val repeatMode: RepeatMode = RepeatMode.ALL,
        val shuffled: Boolean = false,
        val isVideo: Boolean = false,
        val videoWidth: Int = 0,
        val videoHeight: Int = 0,
        val playbackSpeed: Float = 1.0f,
    )

    val VIDEO_EXTS = setOf(
        "mp4", "mkv", "webm", "3gp", "3g2", "avi", "divx", "mov", "qt", "m4v",
        "ts", "m2ts", "mts", "flv", "f4v", "mpeg", "mpg", "mpe", "m1v", "m2v", "m2p", "vob", "ogv", "wmv", "asf",
    )

    val SUPPORTED_EXTS = setOf(
        "wav", "wave", "flac", "fla", "mp3", "mp2", "mpga", "ogg", "oga", "opus",
        "m4a", "m4b", "m4r", "aac", "alac", "mka", "amr", "awb", "3ga", "ac3", "eac3",
        "aif", "aiff", "aifc", "au", "snd", "mid", "midi", "smf",
        "mp4", "mkv", "webm", "3gp", "3g2", "avi", "divx", "mov", "qt", "m4v",
        "ts", "m2ts", "mts", "flv", "f4v", "mpeg", "mpg", "mpe", "m1v", "m2v", "m2p", "vob", "ogv", "wmv", "asf",
    )

    const val SENTINEL_MUSIC_AND_DOWNLOADS = "__SENVIA_MUSIC_AND_DOWNLOADS__"

    private val queue = CopyOnWriteArrayList<File>()
    private val contentUriByPath = ConcurrentHashMap<String, Uri>()
    @Volatile private var appContextRef: Context? = null
    @Volatile var currentIndex: Int = -1
        private set
    @Volatile var repeatMode: RepeatMode = RepeatMode.ALL
    @Volatile var shuffled: Boolean = false
        private set

    // Phase 1: generation-based ownership and worker-local cancellation.
    private val sessionGeneration = AtomicLong(0L)
    private val workerSession = ThreadLocal<Long>()
    private val mainHandler = Handler(Looper.getMainLooper())
    private val lifecycleLock = Any()
    private fun sessionAlive(): Boolean {
        val token = workerSession.get() ?: return active.get()
        return active.get() && sessionGeneration.get() == token &&
            !Thread.currentThread().isInterrupted
    }
    private fun publishFrame(
        token: Long,
        callback: ((PlayerState, EngineEarBridge.EarSnapshot?) -> Unit)?,
        snapshot: PlayerState,
        ear: EngineEarBridge.EarSnapshot?
    ) {
        if (callback == null || sessionGeneration.get() != token) return
        mainHandler.post {
            if (sessionGeneration.get() == token) callback(snapshot, ear)
        }
    }

    private val active = AtomicBoolean(false)
    private val paused = AtomicBoolean(false)
    private val seekRequestedUs = AtomicLong(-1L)
    @Volatile private var workerThread: Thread? = null
    @Volatile private var activeVideoSurface: Surface? = null
    @Volatile private var activeMediaPlayer: android.media.MediaPlayer? = null
    @Volatile internal var internalSmfFallbackActive: Boolean = false
    @Volatile var playbackSpeed: Float = 1.0f
        private set
    @Volatile private var speedChangePending: Boolean = false
    @Volatile var state: PlayerState = PlayerState()
        private set

    fun queueSnapshot(): List<File> = ArrayList(queue)

    fun isVideoFile(file: File?): Boolean {
        val ext = file?.extension?.lowercase(Locale.US) ?: return false
        return ext in VIDEO_EXTS
    }

    fun isCurrentTrackVideo(): Boolean = state.isVideo || isVideoFile(queue.getOrNull(currentIndex))

    fun attachVideoSurface(surface: Surface?) {
        activeVideoSurface = surface
        runCatching {
            activeMediaPlayer?.setSurface(surface)
        }
    }

    fun detachVideoSurface(surface: Surface?) {
        if (activeVideoSurface === surface) {
            activeVideoSurface = null
            runCatching { activeMediaPlayer?.setSurface(null) }
        }
    }

    fun seekBySeconds(deltaSec: Int) {
        val durSec = state.durationSec
        if (durSec <= 0) return
        val nextSec = (state.positionSec + deltaSec).coerceIn(0, max(0, durSec - 1))
        seekRequestedUs.set(nextSec.toLong() * 1_000_000L)
    }

    fun cyclePlaybackSpeed(): Float {
        val options = floatArrayOf(0.75f, 1.0f, 1.25f, 1.5f, 2.0f)
        val curIdx = options.indexOfFirst { abs(it - playbackSpeed) < 0.05f }
        val nextSpd = options[(if (curIdx >= 0) curIdx + 1 else 1) % options.size]
        playbackSpeed = nextSpd
        speedChangePending = true
        state = state.copy(playbackSpeed = nextSpd)
        return nextSpd
    }

    fun hasSharedAudioReadAccess(context: Context): Boolean {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R && Environment.isExternalStorageManager()) {
            return true
        }
        val hasLegacyRead = context.checkSelfPermission(Manifest.permission.READ_EXTERNAL_STORAGE) == PackageManager.PERMISSION_GRANTED
        if (Build.VERSION.SDK_INT >= 33) {
            val hasMediaAudio = context.checkSelfPermission("android.permission.READ_MEDIA_AUDIO") == PackageManager.PERMISSION_GRANTED
            val hasMediaVideo = context.checkSelfPermission("android.permission.READ_MEDIA_VIDEO") == PackageManager.PERMISSION_GRANTED
            return hasMediaAudio || hasMediaVideo || hasLegacyRead
        }
        return hasLegacyRead
    }

    fun isSharedPublicAudioFolder(folder: File): Boolean {
        val p = folder.path
        if (p.contains(SENTINEL_MUSIC_AND_DOWNLOADS)) return true
        val extPath = Environment.getExternalStorageDirectory().absolutePath
        val senviaPrefix = "$extPath/Senvia"
        if (folder.absolutePath.startsWith(senviaPrefix)) return false
        val low = folder.name.lowercase(Locale.US)
        return low == "music" || low == "download" || low == "downloads" || low == "movies" || low == "dcim" || low == "video"
    }

    fun requestSharedAudioReadAccessIfNeeded(activity: Activity, requestCode: Int): Boolean {
        if (hasSharedAudioReadAccess(activity)) return true
        val perms = if (Build.VERSION.SDK_INT >= 33) {
            arrayOf(
                "android.permission.READ_MEDIA_AUDIO",
                "android.permission.READ_MEDIA_VIDEO",
                Manifest.permission.READ_EXTERNAL_STORAGE,
            )
        } else {
            arrayOf(Manifest.permission.READ_EXTERNAL_STORAGE)
        }
        activity.requestPermissions(perms, requestCode)
        return false
    }

    fun discoverAudioFolders(context: Context): List<Pair<String, File>> {
        appContextRef = context.applicationContext ?: context
        val wsBase = AndroidWorkspaceStorage(context).sharedRoot()
        val ext = Environment.getExternalStorageDirectory()
        val pubMusic = Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_MUSIC) ?: File(ext, "Music")
        val pubDownload = Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_DOWNLOADS) ?: File(ext, "Download")
        val pubMovies = Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_MOVIES) ?: File(ext, "Movies")
        val pubDcim = Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_DCIM) ?: File(ext, "DCIM")

        val out = ArrayList<Pair<String, File>>()
        out.add("Music" to pubMusic)
        out.add("Movies / Video" to pubMovies)
        out.add("Downloads" to pubDownload)
        out.add("Music + Downloads" to File(ext, SENTINEL_MUSIC_AND_DOWNLOADS))
        out.add("DCIM Video" to pubDcim)
        out.add("Recordings" to File(wsBase, "Media/Audio/Recordings").apply { mkdirs() })
        out.add("Senvia Audio" to File(wsBase, "Media/Audio").apply { mkdirs() })
        out.add("Senvia Video" to File(wsBase, "Media/Video").apply { mkdirs() })
        out.add("MIDI Patterns" to EngineEarMidiEngine.midiPatternDir(context))

        val altDownloads = File(ext, "Downloads")
        if (altDownloads.isDirectory && altDownloads.absolutePath != pubDownload.absolutePath) {
            out.add("Downloads (Alt)" to altDownloads)
        }

        context.getExternalFilesDirs(null)?.filterNotNull()?.forEach { d ->
            val sdRoot = d.parentFile?.parentFile?.parentFile?.parentFile
            if (sdRoot != null && sdRoot.absolutePath != ext.absolutePath && sdRoot.canRead()) {
                val sdMusic = File(sdRoot, "Music")
                if (sdMusic.isDirectory) out.add("SD Music" to sdMusic)
                val sdMovies = File(sdRoot, "Movies")
                if (sdMovies.isDirectory) out.add("SD Movies" to sdMovies)
                val sdDown = File(sdRoot, "Download")
                if (sdDown.isDirectory) out.add("SD Downloads" to sdDown)
                val sdSenvia = File(sdRoot, "Senvia/Media/Audio")
                if (sdSenvia.isDirectory) out.add("SD Senvia" to sdSenvia)
            }
        }
        return out
    }

    private fun expandTargetDirectories(folder: File): List<File> {
        val ext = Environment.getExternalStorageDirectory()
        val pubMusic = Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_MUSIC) ?: File(ext, "Music")
        val pubDownload = Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_DOWNLOADS) ?: File(ext, "Download")
        val pubMovies = Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_MOVIES) ?: File(ext, "Movies")
        val altDownloads = File(ext, "Downloads")
        if (folder.path.contains(SENTINEL_MUSIC_AND_DOWNLOADS)) {
            return listOf(pubMusic, pubDownload, pubMovies, File(ext, "Music"), File(ext, "Download"), altDownloads, File(ext, "Movies")).distinctBy { it.absolutePath }
        }
        val low = folder.name.lowercase(Locale.US)
        if (low == "download" || low == "downloads") {
            return listOf(folder, pubDownload, File(ext, "Download"), altDownloads).distinctBy { it.absolutePath }
        }
        if (low == "music") {
            return listOf(folder, pubMusic, File(ext, "Music")).distinctBy { it.absolutePath }
        }
        if (low == "movies") {
            return listOf(folder, pubMovies, File(ext, "Movies")).distinctBy { it.absolutePath }
        }
        return listOf(folder)
    }

    @Suppress("DEPRECATION")
    private fun supplementFromMediaStore(context: Context, targetDirs: List<File>, outTracks: MutableList<File>) {
        val prefixes = targetDirs.map { it.absolutePath.trimEnd('/') + "/" }
        val matchMusic = targetDirs.any { it.name.equals("Music", ignoreCase = true) }
        val matchDownloads = targetDirs.any { it.name.equals("Download", ignoreCase = true) || it.name.equals("Downloads", ignoreCase = true) }
        val matchMovies = targetDirs.any { it.name.equals("Movies", ignoreCase = true) || it.name.equals("DCIM", ignoreCase = true) || it.name.equals("Video", ignoreCase = true) }
        if (!matchMusic && !matchDownloads && !matchMovies) return

        val storeSpecs = listOf(
            MediaStore.Audio.Media.EXTERNAL_CONTENT_URI to Triple(MediaStore.Audio.Media._ID, MediaStore.Audio.Media.DISPLAY_NAME, MediaStore.Audio.Media.DATA),
            MediaStore.Video.Media.EXTERNAL_CONTENT_URI to Triple(MediaStore.Video.Media._ID, MediaStore.Video.Media.DISPLAY_NAME, MediaStore.Video.Media.DATA),
        )
        for ((contentBaseUri, colTriple) in storeSpecs) {
            runCatching {
                val cols = arrayOf(colTriple.first, colTriple.second, colTriple.third)
                context.contentResolver.query(
                    contentBaseUri,
                    cols,
                    null,
                    null,
                    "${colTriple.second} ASC",
                )?.use { cur ->
                    val idIdx = cur.getColumnIndex(colTriple.first)
                    val nameIdx = cur.getColumnIndex(colTriple.second)
                    val dataIdx = cur.getColumnIndex(colTriple.third)
                    while (cur.moveToNext()) {
                        val id = if (idIdx >= 0) cur.getLong(idIdx) else -1L
                        val dispName = if (nameIdx >= 0) cur.getString(nameIdx).orEmpty() else ""
                        val rawPath = if (dataIdx >= 0) cur.getString(dataIdx).orEmpty() else ""
                        val ext = dispName.substringAfterLast('.', rawPath.substringAfterLast('.', "")).lowercase(Locale.US)
                        if (ext !in SUPPORTED_EXTS) continue

                        val inTarget = prefixes.any { pref -> rawPath.startsWith(pref, ignoreCase = true) } ||
                            (matchMusic && rawPath.contains("/Music/", ignoreCase = true)) ||
                            (matchMovies && (rawPath.contains("/Movies/", ignoreCase = true) || rawPath.contains("/DCIM/", ignoreCase = true))) ||
                            (matchDownloads && (rawPath.contains("/Download/", ignoreCase = true) || rawPath.contains("/Downloads/", ignoreCase = true)))
                        if (!inTarget) continue

                        val f = if (rawPath.isNotBlank()) File(rawPath) else File(targetDirs.first(), dispName.ifBlank { "media_$id.$ext" })
                        if (id >= 0L) {
                            contentUriByPath[f.absolutePath] = ContentUris.withAppendedId(contentBaseUri, id)
                        }
                        outTracks.add(f)
                    }
                }
            }
        }
    }

    @Synchronized
    fun loadFolderQueue(folder: File, context: Context? = null): Int {
        if (context != null) appContextRef = context.applicationContext ?: context
        val effCtx = context ?: appContextRef
        val targetDirs = expandTargetDirectories(folder)
        val tracks = ArrayList<File>()
        for (dir in targetDirs) {
            runCatching {
                if (dir.isDirectory) {
                    dir.walkTopDown().maxDepth(4).forEach { f ->
                        if (f.isFile) {
                            val ext = f.extension.lowercase(Locale.US)
                            if (ext in SUPPORTED_EXTS) {
                                tracks.add(f)
                            } else if (ext == "m3u" || ext == "m3u8") {
                                parseM3uPlaylist(f, tracks)
                            }
                        }
                    }
                }
            }
        }
        if (effCtx != null && hasSharedAudioReadAccess(effCtx)) {
            supplementFromMediaStore(effCtx, targetDirs, tracks)
        }
        val dedup = tracks.distinctBy { it.absolutePath }.sortedBy { it.name.lowercase(Locale.US) }
        stopPlaybackInternal()
        queue.clear()
        queue.addAll(dedup)
        if (shuffled && queue.size > 1) {
            val copy = ArrayList(queue)
            Collections.shuffle(copy)
            queue.clear()
            queue.addAll(copy)
        }
        currentIndex = if (queue.isNotEmpty()) 0 else -1
        updateStateIdle()
        return queue.size
    }

    @Synchronized
    fun enqueueSingleFile(file: File, playImmediately: Boolean, onFrame: ((PlayerState, EngineEarBridge.EarSnapshot?) -> Unit)? = null) {
        val existingIdx = queue.indexOfFirst { it.absolutePath == file.absolutePath }
        if (existingIdx >= 0) {
            currentIndex = existingIdx
        } else {
            queue.add(file)
            currentIndex = queue.size - 1
        }
        if (playImmediately) {
            playTrackAt(currentIndex, onFrame)
        } else {
            updateStateIdle()
        }
    }

    private fun parseM3uPlaylist(m3uFile: File, out: MutableList<File>) {
        val baseDir = m3uFile.parentFile ?: return
        runCatching {
            for (raw in m3uFile.readLines()) {
                val ln = raw.trim()
                if (ln.isEmpty() || ln.startsWith("#")) continue
                val f = if (ln.startsWith("/")) File(ln) else File(baseDir, ln)
                if (f.isFile && f.extension.lowercase() in SUPPORTED_EXTS) {
                    out.add(f)
                }
            }
        }
    }

    @Synchronized
    fun toggleShuffle() {
        shuffled = !shuffled
        if (queue.size > 1) {
            val curFile = queue.getOrNull(currentIndex)
            val copy = ArrayList(queue)
            if (shuffled) Collections.shuffle(copy) else copy.sortBy { it.name.lowercase() }
            queue.clear()
            queue.addAll(copy)
            currentIndex = if (curFile != null) queue.indexOf(curFile).coerceAtLeast(0) else 0
        }
        state = state.copy(shuffled = shuffled, currentIndex = currentIndex, queueSize = queue.size)
    }

    @Synchronized
    fun playTrackAt(
        index: Int,
        onFrame: ((PlayerState, EngineEarBridge.EarSnapshot?) -> Unit)? = null,
    ) {
        if (queue.isEmpty()) return
        if (!internalSmfFallbackActive && EngineEarMidiEngine.hasActiveSoundOrHold()) {
            EngineEarMidiEngine.stopSequencerAndPad()
        }
        var oldWorker: Thread? = null
        var token = -1L
        var snapshot: List<File> = emptyList()
        var targetIdx = 0
        synchronized(lifecycleLock) {
            // Invalidate the previous worker before requesting shutdown.
            token = sessionGeneration.incrementAndGet()
            active.set(false)
            paused.set(false)
            oldWorker = workerThread
            workerThread = null
            snapshot = ArrayList(queue)
            targetIdx = index.coerceIn(0, snapshot.lastIndex)
            currentIndex = targetIdx
            seekRequestedUs.set(-1L)
            active.set(true)
            val target = snapshot[targetIdx]
            if (isVideoFile(target)) SenviaVideoPlayerUi.cognitiveCorePopupVisible = true
            state = state.copy(
                playing = false, paused = false, trackTitle = target.name,
                currentIndex = targetIdx, queueSize = snapshot.size,
                isVideo = isVideoFile(target), positionSec = 0, durationSec = 0
            )
        }
        // The previous worker owns its MediaPlayer/AudioTrack and releases them in finally.
        // Never join on the UI thread; new worker waits before acquiring the pipeline.
        val worker = Thread({
            workerSession.set(token)
            var p3Session = -1L
            try {
                val previousWorker = oldWorker
                if (previousWorker != null && previousWorker !== Thread.currentThread()) {
                    previousWorker.join(3000L)
                    if (previousWorker.isAlive) {
                        android.util.Log.e("SenviaAudioPlayer", "Session $token: previous worker did not exit")
                        return@Thread
                    }
                }
                if (!sessionAlive()) return@Thread
                p3Session = SenviaPhase3Bus.beginSession()
                EngineEarActiveBus.setPlayerState(true, snapshot[targetIdx].name, keepPinnedWhenPaused = true)
                var idx = targetIdx
                val guardedFrame: ((PlayerState, EngineEarBridge.EarSnapshot?) -> Unit)? =
                    if (onFrame == null) null else { s, ear -> publishFrame(token, onFrame, s, ear) }
                while (sessionAlive() && idx in snapshot.indices) {
                    val item = snapshot[idx]
                    val liveIdx = queue.indexOfFirst { it.absolutePath == item.absolutePath }
                    if (liveIdx < 0) break
                    currentIndex = liveIdx
                    val finished = decodeAndPlayFile(item, guardedFrame)
                    if (!sessionAlive() || !finished) break
                    idx = when (repeatMode) {
                        RepeatMode.ONE -> idx
                        RepeatMode.ALL -> (idx + 1) % snapshot.size
                        RepeatMode.OFF -> idx + 1
                    }
                }
            } catch (e: InterruptedException) {
                Thread.currentThread().interrupt()
            } catch (e: Exception) {
                android.util.Log.e("SenviaAudioPlayer", "Session $token failed", e)
            } finally {
                if (p3Session >= 0L) SenviaPhase3Bus.stopSession(p3Session)
                workerSession.remove()
                synchronized(lifecycleLock) {
                    if (sessionGeneration.get() == token) {
                        active.set(false)
                        paused.set(false)
                        workerThread = null
                        EngineEarActiveBus.setPlayerState(false, "STOPPED")
                        updateStateIdle()
                        publishFrame(token, onFrame, state, null)
                    }
                }
            }
        }, "senvia-codec-player-$token").apply { isDaemon = true }
        synchronized(lifecycleLock) {
            if (sessionGeneration.get() == token) workerThread = worker
        }
        worker.start()
    }

    fun togglePlayPause(onFrame: ((PlayerState, EngineEarBridge.EarSnapshot?) -> Unit)? = null) {
        if (!active.get()) {
            if (queue.isNotEmpty()) {
                playTrackAt(currentIndex.coerceAtLeast(0), onFrame)
            }
            return
        }
        val nextPause = !paused.get()
        if (!nextPause && !internalSmfFallbackActive && EngineEarMidiEngine.hasActiveSoundOrHold()) {
            EngineEarMidiEngine.stopSequencerAndPad()
        }
        paused.set(nextPause)
        state = state.copy(playing = !nextPause, paused = nextPause)
        EngineEarActiveBus.setPlayerState(!nextPause, state.trackTitle, keepPinnedWhenPaused = true)
        onFrame?.invoke(state, null)
    }

    fun nextTrack(onFrame: ((PlayerState, EngineEarBridge.EarSnapshot?) -> Unit)? = null) {
        if (queue.isEmpty()) return
        val nextIdx = (currentIndex + 1) % queue.size
        playTrackAt(nextIdx, onFrame)
    }

    fun prevTrack(onFrame: ((PlayerState, EngineEarBridge.EarSnapshot?) -> Unit)? = null) {
        if (queue.isEmpty()) return
        val prevIdx = if (currentIndex - 1 < 0) queue.size - 1 else currentIndex - 1
        playTrackAt(prevIdx, onFrame)
    }

    fun seekToFraction(fraction: Float) {
        val durSec = state.durationSec
        if (durSec > 0) {
            val targetUs = (fraction.coerceIn(0f, 0.99f) * durSec * 1_000_000f).toLong()
            seekRequestedUs.set(targetUs)
        }
    }

    fun stop() {
        stopPlaybackInternal()
        updateStateIdle()
    }

    private fun stopPlaybackInternal() {
        synchronized(lifecycleLock) {
            // Invalidate callbacks and let the owning worker release decoder resources.
            sessionGeneration.incrementAndGet()
            active.set(false)
            paused.set(false)
            seekRequestedUs.set(-1L)
            EngineEarActiveBus.setPlayerState(false, "STOPPED")
            // Do not null workerThread here: the next worker must await its exit.
        }
    }

    private fun updateStateIdle() {
        val cur = queue.getOrNull(currentIndex)
        state = PlayerState(
            playing = false,
            paused = false,
            trackTitle = cur?.name ?: "(Queue empty — tap Queue Folder)",
            codecInfo = cur?.extension?.uppercase()?.let { "$it READY" } ?: "FLAC • WAV • MP3 • OGG • OPUS • M4A • MP4 • MKV • WEBM",
            positionSec = 0,
            durationSec = 0,
            currentIndex = currentIndex,
            queueSize = queue.size,
            repeatMode = repeatMode,
            shuffled = shuffled,
            isVideo = isVideoFile(cur),
            playbackSpeed = playbackSpeed,
        )
    }

    private fun decodeAndPlayFile(
        file: File,
        onFrame: ((PlayerState, EngineEarBridge.EarSnapshot?) -> Unit)?,
    ): Boolean {
        val mappedUri = contentUriByPath[file.absolutePath]
        val canReadDirect = file.isFile && file.canRead()
        if (!canReadDirect && mappedUri == null) return false
        val lowExt = file.extension.lowercase(Locale.US)
        if (lowExt in VIDEO_EXTS) {
            val handledVideo = playVideoWithMediaPlayer(file, mappedUri, canReadDirect, lowExt, onFrame)
            if (handledVideo != null) return handledVideo
        }
        if (lowExt == "mid" || lowExt == "midi") {
            return playStandardMidiFilePath(file, mappedUri, canReadDirect, onFrame)
        }
        if (canReadDirect && lowExt in setOf("wav", "wave", "aif", "aiff", "aifc", "au", "snd")) {
            if (lowExt == "wav" || lowExt == "wave") {
                val wavDone = playUncompressedWavFastPath(file, onFrame)
                if (wavDone != null) return wavDone
            }
            val pcmFallback = playUniversalPcmFallback(file, onFrame)
            if (pcmFallback != null) return pcmFallback
        }

        val extractor = MediaExtractor()
        var codec: MediaCodec? = null
        var track: AudioTrack? = null
        try {
            if (canReadDirect) {
                extractor.setDataSource(file.absolutePath)
            } else {
                val ctx = appContextRef ?: return false
                val u = mappedUri ?: return false
                val afd = ctx.contentResolver.openAssetFileDescriptor(u, "r") ?: return false
                afd.use { desc ->
                    if (desc.declaredLength >= 0L) {
                        extractor.setDataSource(desc.fileDescriptor, desc.startOffset, desc.declaredLength)
                    } else {
                        extractor.setDataSource(desc.fileDescriptor)
                    }
                }
            }
            var audioTrackIdx = -1
            var format: MediaFormat? = null
            var mime = ""
            for (i in 0 until extractor.trackCount) {
                val fmt = extractor.getTrackFormat(i)
                val m = fmt.getString(MediaFormat.KEY_MIME).orEmpty()
                if (m.startsWith("audio/")) {
                    audioTrackIdx = i
                    format = fmt
                    mime = m
                    break
                }
            }
            if (audioTrackIdx < 0 || format == null) return true
            extractor.selectTrack(audioTrackIdx)

            val sampleRate = if (format.containsKey(MediaFormat.KEY_SAMPLE_RATE)) format.getInteger(MediaFormat.KEY_SAMPLE_RATE) else 44100
            val channels = if (format.containsKey(MediaFormat.KEY_CHANNEL_COUNT)) format.getInteger(MediaFormat.KEY_CHANNEL_COUNT).coerceIn(1, 2) else 2
            val durationUs = if (format.containsKey(MediaFormat.KEY_DURATION)) format.getLong(MediaFormat.KEY_DURATION) else 0L
            val durSec = (durationUs / 1_000_000L).toInt().coerceAtLeast(0)
            val codecLabel = "${mime.substringAfter('/')} • ${sampleRate / 1000.0}kHz • ${channels}ch"

            codec = MediaCodec.createDecoderByType(mime)
            codec.configure(format, null, null, 0)
            codec.start()

            // SENVIA_PHASE2_PCM: create the sink from decoder output, not source metadata.
            var pcmChannels = channels
            var pcmRate = sampleRate
            fun configurePcm(output: MediaFormat) {
                val rate = if (output.containsKey(MediaFormat.KEY_SAMPLE_RATE))
                    output.getInteger(MediaFormat.KEY_SAMPLE_RATE) else sampleRate
                val count = if (output.containsKey(MediaFormat.KEY_CHANNEL_COUNT))
                    output.getInteger(MediaFormat.KEY_CHANNEL_COUNT) else channels
                val encoding = if (Build.VERSION.SDK_INT >= 24 && output.containsKey(MediaFormat.KEY_PCM_ENCODING))
                    output.getInteger(MediaFormat.KEY_PCM_ENCODING) else AudioFormat.ENCODING_PCM_16BIT
                require(rate in 8000..192000 && count in 1..2 && encoding == AudioFormat.ENCODING_PCM_16BIT) {
                    "Unsupported decoded PCM format: $rate Hz, $count channels, encoding=$encoding"
                }
                if (track != null && rate == pcmRate && count == pcmChannels) return
                runCatching { track?.pause(); track?.flush(); track?.release() }
                val mask = if (count == 1) AudioFormat.CHANNEL_OUT_MONO else AudioFormat.CHANNEL_OUT_STEREO
                val minimum = AudioTrack.getMinBufferSize(rate, mask, AudioFormat.ENCODING_PCM_16BIT)
                require(minimum > 0) { "Invalid AudioTrack buffer size: $minimum" }
                val sink = AudioTrack.Builder()
                    .setAudioAttributes(AudioAttributes.Builder()
                        .setUsage(AudioAttributes.USAGE_MEDIA)
                        .setContentType(AudioAttributes.CONTENT_TYPE_MUSIC).build())
                    .setAudioFormat(AudioFormat.Builder()
                        .setEncoding(AudioFormat.ENCODING_PCM_16BIT)
                        .setSampleRate(rate).setChannelMask(mask).build())
                    .setBufferSizeInBytes(max(minimum * 2, 8192))
                    .setTransferMode(AudioTrack.MODE_STREAM).build()
                require(sink.state == AudioTrack.STATE_INITIALIZED) { "AudioTrack initialization failed" }
                pcmRate = rate
                pcmChannels = count
                track = sink
                if (!paused.get()) sink.play()
            }
            configurePcm(codec.outputFormat)

            val info = MediaCodec.BufferInfo()
            var sawInputEOS = false
            var sawOutputEOS = false
            val monoAnalysis = ShortArray(1024)
            var p3Seq = 0L
            var lastUiPushMs = 0L

            while (sessionAlive() && !sawOutputEOS) {
                if (paused.get()) runCatching { track?.pause() }
                while (paused.get() && sessionAlive()) {
                    Thread.sleep(60)
                }
                if (sessionAlive() && track?.playState != AudioTrack.PLAYSTATE_PLAYING) {
                    runCatching { track?.play() }
                }
                if (!sessionAlive()) return false

                val seekUs = seekRequestedUs.getAndSet(-1L)
                if (seekUs >= 0L) {
                    extractor.seekTo(seekUs, MediaExtractor.SEEK_TO_CLOSEST_SYNC)
                    runCatching { track?.pause(); track?.flush() }
                    codec.flush()
                    sawInputEOS = false
                    sawOutputEOS = false
                    if (!paused.get()) runCatching { track?.play() }
                }

                if (!sawInputEOS) {
                    val inIdx = codec.dequeueInputBuffer(8_000)
                    if (inIdx >= 0) {
                        val inBuf = codec.getInputBuffer(inIdx)
                        if (inBuf != null) {
                            val sampleSize = extractor.readSampleData(inBuf, 0)
                            if (sampleSize < 0) {
                                codec.queueInputBuffer(inIdx, 0, 0, 0L, MediaCodec.BUFFER_FLAG_END_OF_STREAM)
                                sawInputEOS = true
                            } else {
                                val pts = extractor.sampleTime
                                codec.queueInputBuffer(inIdx, 0, sampleSize, pts, 0)
                                extractor.advance()
                            }
                        }
                    }
                }

                val outIdx = codec.dequeueOutputBuffer(info, 8_000)
                if (outIdx >= 0) {
                    val outBuf = codec.getOutputBuffer(outIdx)
                    if (outBuf != null && info.size > 0) {
                        val pcmBytes = ByteArray(info.size)
                        outBuf.position(info.offset)
                        outBuf.get(pcmBytes, 0, info.size)
                        var written = 0
                        while (written < pcmBytes.size && sessionAlive()) {
                            val count = track?.write(
                                pcmBytes, written, pcmBytes.size - written,
                                AudioTrack.WRITE_NON_BLOCKING
                            ) ?: -1
                            if (count < 0) throw IllegalStateException("AudioTrack write failed: $count")
                            if (count == 0) Thread.sleep(4)
                            written += count
                        }

                        val nowMs = System.currentTimeMillis()
                        if (nowMs - lastUiPushMs >= 55L) {
                            lastUiPushMs = nowMs
                            val nMono = extractMonoShorts(pcmBytes, pcmChannels, monoAnalysis)
                            val earSnap = if (!EngineEarBridge.isCapturing && nMono > 64) {
                                EngineEarBridge.analyzePlaybackPcm(monoAnalysis, nMono, pcmRate)
                            } else null
                            runCatching {
                                val ampFrame = SenviaPcmAmplitudeAnalyzer.analyze(
                                    pcm = pcmBytes,
                                    validBytes = pcmBytes.size,
                                    sampleRateHz = pcmRate.coerceIn(1, 384000),
                                    channels = pcmChannels.coerceIn(1, 32),
                                    sessionId = SenviaPhase3Bus.sessionId(),
                                    sequence = p3Seq++,
                                    presentationTimeUs = info.presentationTimeUs.coerceAtLeast(0L),
                                    source = SenviaAnalysisSource.PCM_DECODER,
                                )
                                SenviaPhase3Bus.publish(ampFrame)
                            }
                            val posSec = (info.presentationTimeUs / 1_000_000L).toInt().coerceAtLeast(0)
                            state = PlayerState(
                                playing = true,
                                paused = false,
                                trackTitle = file.name,
                                codecInfo = codecLabel,
                                positionSec = posSec,
                                durationSec = durSec,
                                currentIndex = currentIndex,
                                queueSize = queue.size,
                                repeatMode = repeatMode,
                                shuffled = shuffled,
                            )
                            onFrame?.invoke(state, earSnap)
                        }
                    }
                    codec.releaseOutputBuffer(outIdx, false)
                    if ((info.flags and MediaCodec.BUFFER_FLAG_END_OF_STREAM) != 0) {
                        sawOutputEOS = true
                    }
                } else if (outIdx == MediaCodec.INFO_OUTPUT_FORMAT_CHANGED) {
                    configurePcm(codec.outputFormat)
                }
            }
            return sessionAlive()
        } catch (e: Exception) {
            android.util.Log.e("SenviaAudioPlayer", "Audio decode failed", e)
            return false
        } finally {
            runCatching { track?.stop(); track?.release() }
            runCatching { codec?.stop(); codec?.release() }
            runCatching { extractor.release() }
        }
    }

    private fun playUniversalPcmFallback(
        file: File,
        onFrame: ((PlayerState, EngineEarBridge.EarSnapshot?) -> Unit)?,
    ): Boolean? {
        var demux: UniversalPcmAudioDemuxer? = null
        var track: AudioTrack? = null
        return try {
            demux = UniversalPcmAudioDemuxer(file)
            val d = demux
            val mask = if (d.channels == 1) AudioFormat.CHANNEL_OUT_MONO else AudioFormat.CHANNEL_OUT_STEREO
            val minBuf = AudioTrack.getMinBufferSize(d.sampleRate, mask, AudioFormat.ENCODING_PCM_16BIT).coerceAtLeast(4096)
            track = AudioTrack.Builder()
                .setAudioAttributes(AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_MEDIA).setContentType(AudioAttributes.CONTENT_TYPE_MUSIC).build())
                .setAudioFormat(AudioFormat.Builder().setEncoding(AudioFormat.ENCODING_PCM_16BIT).setSampleRate(d.sampleRate).setChannelMask(mask).build())
                .setBufferSizeInBytes(max(minBuf * 2, 8192))
                .setTransferMode(AudioTrack.MODE_STREAM).build().apply { play() }
            val framesPerSec = (d.sampleRate * d.channels).toDouble().coerceAtLeast(1.0)
            val durSec = (d.durationMs / 1000L).toInt().coerceAtLeast(0)
            var playedSamples = 0L
            var lastUiMs = 0L
            while (sessionAlive()) {
                while (paused.get() && sessionAlive()) Thread.sleep(60)
                if (!sessionAlive()) return false
                val sk = seekRequestedUs.getAndSet(-1L)
                if (sk >= 0L) {
                    val ms = sk / 1000L
                    d.seekMs(ms)
                    playedSamples = ((ms / 1000.0) * framesPerSec).toLong()
                    runCatching { track.pause(); track.flush(); track.play() }
                }
                val pcm = d.readNextPcm16(8192) ?: break
                if (pcm.isEmpty()) break
                track.write(pcm, 0, pcm.size)
                playedSamples += pcm.size
                val now = System.currentTimeMillis()
                if (now - lastUiMs >= 60L) {
                    lastUiMs = now
                    state = PlayerState(
                        playing = true,
                        paused = false,
                        trackTitle = file.name,
                        codecInfo = "${d.codecLabel} • ${d.sampleRate / 1000.0}kHz • ${d.channels}ch",
                        positionSec = (playedSamples / framesPerSec).toInt().coerceAtLeast(0),
                        durationSec = durSec,
                        currentIndex = currentIndex,
                        queueSize = queue.size,
                        repeatMode = repeatMode,
                        shuffled = shuffled,
                    )
                    onFrame?.invoke(state, null)
                }
            }
            sessionAlive()
        } catch (_: Throwable) {
            null
        } finally {
            runCatching { track?.stop(); track?.release() }
            runCatching { demux?.close() }
        }
    }

    private fun playStandardMidiFilePath(
        file: File,
        mappedUri: Uri?,
        canReadDirect: Boolean,
        onFrame: ((PlayerState, EngineEarBridge.EarSnapshot?) -> Unit)?,
    ): Boolean {
        // 1) Try Android's built-in GM Wavetable MediaPlayer unless a SoundFont2 (.sf2) pack is active
        var mp: android.media.MediaPlayer? = null
        try {
            if (SenviaInstrumentPackManager.hasActiveSamplePack()) {
                throw IllegalStateException("Active SF2 instrument pack routes SMF playback through EngineEarMidiEngine")
            }
            val player = android.media.MediaPlayer()
            mp = player
            player.setAudioAttributes(
                AudioAttributes.Builder()
                    .setUsage(AudioAttributes.USAGE_MEDIA)
                    .setContentType(AudioAttributes.CONTENT_TYPE_MUSIC)
                    .build()
            )
            if (canReadDirect) {
                player.setDataSource(file.absolutePath)
            } else {
                val ctx = appContextRef ?: return false
                val u = mappedUri ?: return false
                player.setDataSource(ctx, u)
            }
            player.prepare()
            val durMs = player.duration.coerceAtLeast(1000)
            val durSec = (durMs / 1000).coerceAtLeast(1)
            val visHolder = arrayOfNulls<android.media.audiofx.Visualizer>(1)
            runCatching {
                val sid = player.audioSessionId
                if (sid != 0) {
                    val vis = android.media.audiofx.Visualizer(sid)
                    val capRange = android.media.audiofx.Visualizer.getCaptureSizeRange()
                    val capSize = capRange.getOrNull(1)?.coerceIn(128, 1024) ?: 256
                    vis.captureSize = capSize
                    val rateHz = android.media.audiofx.Visualizer.getMaxCaptureRate().coerceIn(8000, 20000)
                    vis.setDataCaptureListener(
                        object : android.media.audiofx.Visualizer.OnDataCaptureListener {
                            override fun onWaveFormDataCapture(v: android.media.audiofx.Visualizer?, waveform: ByteArray?, samplingRate: Int) {
                                if (waveform != null && !EngineEarBridge.isCapturing && !SenviaPlaybackSpectrumBus.hasRecentLiveSpectrum(120L)) {
                                    val b = SenviaPlaybackSpectrumBus.ingestVisualizerWaveform(waveform, waveform.size, samplingRate)
                                    EngineEarBridge.pushVisualizerSpectrumToLatest(b, SenviaPlaybackSpectrumBus.latestRmsPermille)
                                }
                            }
                            override fun onFftDataCapture(v: android.media.audiofx.Visualizer?, fft: ByteArray?, samplingRate: Int) {
                                if (fft != null && !EngineEarBridge.isCapturing) {
                                    val b = SenviaPlaybackSpectrumBus.ingestVisualizerFft(fft, fft.size, samplingRate)
                                    EngineEarBridge.pushVisualizerSpectrumToLatest(b, SenviaPlaybackSpectrumBus.latestRmsPermille)
                                }
                            }
                        },
                        rateHz,
                        false,
                        true,
                    )
                    vis.enabled = true
                    visHolder[0] = vis
                }
            }
            player.start()
            try {
                while (sessionAlive()) {
                    if (paused.get()) {
                        if (player.isPlaying) runCatching { player.pause() }
                        Thread.sleep(60)
                        continue
                    } else if (!player.isPlaying) {
                        if (player.currentPosition >= durMs - 120) break
                        runCatching { player.start() }
                    }
                    val seekUs = seekRequestedUs.getAndSet(-1L)
                    if (seekUs >= 0L) {
                        runCatching { player.seekTo((seekUs / 1000L).toInt().coerceIn(0, durMs)) }
                    }
                    val posSec = (player.currentPosition / 1000).coerceIn(0, durSec)
                    state = PlayerState(
                        playing = true,
                        paused = false,
                        trackTitle = file.name,
                        codecInfo = "SMF MIDI • GM WAVETABLE",
                        positionSec = posSec,
                        durationSec = durSec,
                        currentIndex = currentIndex,
                        queueSize = queue.size,
                        repeatMode = repeatMode,
                        shuffled = shuffled,
                    )
                    onFrame?.invoke(state, if (SenviaPlaybackSpectrumBus.hasRecentLiveSpectrum(400L)) EngineEarBridge.latest else null)
                    if (!player.isPlaying && player.currentPosition >= durMs - 160) break
                    Thread.sleep(65)
                }
                return sessionAlive()
            } finally {
                runCatching { visHolder[0]?.enabled = false }
                runCatching { visHolder[0]?.release() }
            }
        } catch (_: Throwable) {
            // 2) Fallback: decode SMF bytes via SenviaMidiCodec and play directly on EngineEarMidiEngine DSP!
            runCatching { mp?.release() }
            mp = null
            val rawBytes = runCatching {
                if (canReadDirect) file.readBytes()
                else {
                    val ctx = appContextRef ?: return@runCatching null
                    val u = mappedUri ?: return@runCatching null
                    ctx.contentResolver.openInputStream(u)?.use { it.readBytes() }
                }
            }.getOrNull() ?: return false
            val snap = SenviaMidiCodec.decode(rawBytes) ?: return false
            internalSmfFallbackActive = true
            try {
                appContextRef?.let { EngineEarMidiEngine.ensureStarted(it) }
                EngineEarMidiEngine.loadAndPlayDecodedSnapshot(snap, file.name, appContextRef, autoStart = true)
                val cycleSec = ((60.0 / snap.bpm.coerceAtLeast(60)) * 16.0).toInt().coerceAtLeast(4)
                val startMs = System.currentTimeMillis()
                while (sessionAlive()) {
                    while (paused.get() && sessionAlive()) {
                        if (EngineEarMidiEngine.seqPlaying) EngineEarMidiEngine.stopSequencerAndPad()
                        Thread.sleep(65)
                    }
                    if (!sessionAlive()) break
                    if (!EngineEarMidiEngine.seqPlaying) EngineEarMidiEngine.startPlayback()
                    val elapsedSec = ((System.currentTimeMillis() - startMs) / 1000L).toInt()
                    if (elapsedSec >= cycleSec) break
                    state = PlayerState(
                        playing = true,
                        paused = false,
                        trackTitle = file.name,
                        codecInfo = "SENVIA MIDI DSP • ${snap.bpm} BPM",
                        positionSec = elapsedSec,
                        durationSec = cycleSec,
                        currentIndex = currentIndex,
                        queueSize = queue.size,
                        repeatMode = repeatMode,
                        shuffled = shuffled,
                    )
                    onFrame?.invoke(state, null)
                    Thread.sleep(70)
                }
                EngineEarMidiEngine.stopSequencerAndPad()
            } finally {
                internalSmfFallbackActive = false
            }
            return sessionAlive()
        } finally {
            runCatching { mp?.stop() }
            runCatching { mp?.release() }
        }
    }

    private fun playUncompressedWavFastPath(
        file: File,
        onFrame: ((PlayerState, EngineEarBridge.EarSnapshot?) -> Unit)?,
    ): Boolean? {
        var track: AudioTrack? = null
        return try {
            RandomAccessFile(file, "r").use { raf ->
                if (raf.length() < 44L) return null
                val hdr = ByteArray(44)
                raf.readFully(hdr)
                val bb = ByteBuffer.wrap(hdr).order(ByteOrder.LITTLE_ENDIAN)
                val riff = String(hdr, 0, 4, Charsets.US_ASCII)
                val wave = String(hdr, 8, 4, Charsets.US_ASCII)
                val audioFmt = bb.getShort(20).toInt() and 0xFFFF
                val channels = (bb.getShort(22).toInt() and 0xFFFF).coerceIn(1, 2)
                val sampleRate = bb.getInt(24).coerceIn(8000, 96000)
                val bits = bb.getShort(34).toInt() and 0xFFFF
                val fmtTag = String(hdr, 12, 4, Charsets.US_ASCII)
                val fmtSize = bb.getInt(16)
                val dataTag = String(hdr, 36, 4, Charsets.US_ASCII)
                val declaredDataSize = bb.getInt(40).toLong() and 0xFFFFFFFFL
                val rawChannels = bb.getShort(22).toInt() and 0xFFFF
                val rawRate = bb.getInt(24)
                if (riff != "RIFF" || wave != "WAVE" || fmtTag != "fmt " ||
                    fmtSize != 16 || dataTag != "data" || audioFmt != 1 || bits != 16 ||
                    rawChannels !in 1..2 || rawRate !in 8000..96000 ||
                    declaredDataSize > raf.length() - 44L) {
                    return null
                }

                val dataBytes = declaredDataSize
                val bytesPerSec = (sampleRate * channels * 2).coerceAtLeast(1)
                val durSec = (dataBytes / bytesPerSec).toInt()
                val outMask = if (channels == 1) AudioFormat.CHANNEL_OUT_MONO else AudioFormat.CHANNEL_OUT_STEREO
                val minBuf = AudioTrack.getMinBufferSize(sampleRate, outMask, AudioFormat.ENCODING_PCM_16BIT).coerceAtLeast(8192)

                track = AudioTrack.Builder()
                    .setAudioAttributes(
                        AudioAttributes.Builder()
                            .setUsage(AudioAttributes.USAGE_MEDIA)
                            .setContentType(AudioAttributes.CONTENT_TYPE_MUSIC)
                            .build()
                    )
                    .setAudioFormat(
                        AudioFormat.Builder()
                            .setEncoding(AudioFormat.ENCODING_PCM_16BIT)
                            .setSampleRate(sampleRate)
                            .setChannelMask(outMask)
                            .build()
                    )
                    .setBufferSizeInBytes(minBuf * 2)
                    .setTransferMode(AudioTrack.MODE_STREAM)
                    .build()
                track?.play()

                val buf = ByteArray(4096)
                val mono = ShortArray(1024)
                var playedBytes = 0L
                var wavSeq = 0L
                var lastUiMs = 0L

                while (sessionAlive()) {
                    while (paused.get() && sessionAlive()) Thread.sleep(60)
                    if (!sessionAlive()) return false

                    val seekUs = seekRequestedUs.getAndSet(-1L)
                    if (seekUs >= 0L) {
                        val byteOffset = (((seekUs / 1_000_000.0) * bytesPerSec).toLong() and -4L).coerceIn(0L, dataBytes)
                        raf.seek(44L + byteOffset)
                        playedBytes = byteOffset
                    }

                    val remaining = dataBytes - playedBytes
                    if (remaining <= 0L) break
                    val n = raf.read(buf, 0, min(buf.size.toLong(), remaining).toInt())
                    if (n <= 0) break
                    track?.write(buf, 0, n)
                    playedBytes += n

                    val now = System.currentTimeMillis()
                    if (now - lastUiMs >= 55L) {
                        lastUiMs = now
                        val nMono = extractMonoShorts(buf.copyOf(n), channels, mono)
                        val earSnap = if (!EngineEarBridge.isCapturing && nMono > 64) {
                            EngineEarBridge.analyzePlaybackPcm(mono, nMono, sampleRate)
                        } else null
                        runCatching {
                            val wavFrame = SenviaPcmAmplitudeAnalyzer.analyze(
                                pcm = buf,
                                validBytes = n,
                                sampleRateHz = sampleRate,
                                channels = channels,
                                sessionId = SenviaPhase3Bus.sessionId(),
                                sequence = wavSeq++,
                                presentationTimeUs = ((playedBytes * 1_000_000L) / bytesPerSec.coerceAtLeast(1)).coerceAtLeast(0L),
                                source = SenviaAnalysisSource.WAV_FAST_PATH,
                            )
                            SenviaPhase3Bus.publish(wavFrame)
                        }
                        state = PlayerState(
                            playing = true,
                            paused = false,
                            trackTitle = file.name,
                            codecInfo = "WAV PCM16 • ${sampleRate / 1000.0}kHz • ${channels}ch",
                            positionSec = (playedBytes / bytesPerSec).toInt(),
                            durationSec = durSec,
                            currentIndex = currentIndex,
                            queueSize = queue.size,
                            repeatMode = repeatMode,
                            shuffled = shuffled,
                        )
                        onFrame?.invoke(state, earSnap)
                    }
                }
                sessionAlive()
            }
        } catch (_: Throwable) {
            null
        } finally {
            runCatching { track?.stop(); track?.release() }
        }
    }

    private fun extractMonoShorts(pcmLe: ByteArray, channels: Int, outMono: ShortArray): Int {
        val frameBytes = 2 * channels.coerceAtLeast(1)
        val totalFrames = (pcmLe.size / frameBytes).coerceAtMost(outMono.size)
        var offset = 0
        for (i in 0 until totalFrames) {
            val s0 = ((pcmLe[offset].toInt() and 0xFF) or (pcmLe[offset + 1].toInt() shl 8)).toShort()
            if (channels >= 2 && offset + 3 < pcmLe.size) {
                val s1 = ((pcmLe[offset + 2].toInt() and 0xFF) or (pcmLe[offset + 3].toInt() shl 8)).toShort()
                outMono[i] = ((s0.toInt() + s1.toInt()) / 2).toShort()
            } else {
                outMono[i] = s0
            }
            offset += frameBytes
        }
        return totalFrames
    }

    /**
     * Multi-Codec Video & Audio Container Player (MP4, MKV, WEBM, MOV, AVI, 3GP, TS, FLV, OGV —
     * H.264/AVC, H.265/HEVC, VP8, VP9, AV1, MPEG-4 + AAC/Opus/Vorbis/MP3) with live Surface binding
     * and playback speed control.
     */
    private fun playVideoWithMediaPlayer(
        file: File,
        mappedUri: Uri?,
        canReadDirect: Boolean,
        lowExt: String,
        onFrame: ((PlayerState, EngineEarBridge.EarSnapshot?) -> Unit)?,
    ): Boolean? {
        var mp: android.media.MediaPlayer? = null
        var lastSurfaceBound: Surface? = null
        var mediaVisualizer: android.media.audiofx.Visualizer? = null
        try {
            val player = android.media.MediaPlayer()
            mp = player
            activeMediaPlayer = player
            player.setAudioAttributes(
                AudioAttributes.Builder()
                    .setUsage(AudioAttributes.USAGE_MEDIA)
                    .setContentType(AudioAttributes.CONTENT_TYPE_MOVIE)
                    .build()
            )
            if (canReadDirect) {
                player.setDataSource(file.absolutePath)
            } else {
                val ctx = appContextRef ?: return null
                val u = mappedUri ?: return null
                player.setDataSource(ctx, u)
            }
            activeVideoSurface?.let { surf ->
                if (surf.isValid) {
                    player.setSurface(surf)
                    lastSurfaceBound = surf
                }
            }
            player.prepare()
            val vw = player.videoWidth
            val vh = player.videoHeight
            if (vw <= 0 && lowExt == "mp4") {
                // Audio-only M4A/MP4 still plays fine here, keeping visualizer overlay cleanly
            }
            val durMs = player.duration.coerceAtLeast(1000)
            val durSec = (durMs / 1000).coerceAtLeast(1)
            val codecBadge = if (vw > 0) {
                "VIDEO ${lowExt.uppercase(Locale.US)} ${vw}x${vh} • H.264/HEVC/VP9"
            } else {
                "MEDIA ${lowExt.uppercase(Locale.US)} AUDIO"
            }
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M && abs(playbackSpeed - 1.0f) > 0.05f) {
                runCatching {
                    val pp = PlaybackParams()
                    pp.speed = playbackSpeed
                    player.playbackParams = pp
                }
            }
            speedChangePending = false
            runCatching {
                val sid = player.audioSessionId
                if (sid != 0) {
                    val vis = android.media.audiofx.Visualizer(sid)
                    val capRange = android.media.audiofx.Visualizer.getCaptureSizeRange()
                    vis.captureSize = capRange.getOrNull(1)?.coerceIn(128, 1024) ?: 256
                    val rateHz = android.media.audiofx.Visualizer.getMaxCaptureRate().coerceIn(8000, 20000)
                    vis.setDataCaptureListener(
                        object : android.media.audiofx.Visualizer.OnDataCaptureListener {
                            override fun onWaveFormDataCapture(v: android.media.audiofx.Visualizer?, waveform: ByteArray?, samplingRate: Int) {
                                if (waveform != null && !EngineEarBridge.isCapturing && !SenviaPlaybackSpectrumBus.hasRecentLiveSpectrum(140L)) {
                                    val b = SenviaPlaybackSpectrumBus.ingestVisualizerWaveform(waveform, waveform.size, samplingRate)
                                    EngineEarBridge.pushVisualizerSpectrumToLatest(b, SenviaPlaybackSpectrumBus.latestRmsPermille)
                                }
                            }
                            override fun onFftDataCapture(v: android.media.audiofx.Visualizer?, fft: ByteArray?, samplingRate: Int) {
                                if (fft != null && !EngineEarBridge.isCapturing) {
                                    val b = SenviaPlaybackSpectrumBus.ingestVisualizerFft(fft, fft.size, samplingRate)
                                    EngineEarBridge.pushVisualizerSpectrumToLatest(b, SenviaPlaybackSpectrumBus.latestRmsPermille)
                                }
                            }
                        },
                        rateHz,
                        false,
                        true,
                    )
                    vis.enabled = true
                    mediaVisualizer = vis
                }
            }
            player.start()

            while (sessionAlive()) {
                val curSurf = activeVideoSurface
                if (curSurf !== lastSurfaceBound) {
                    runCatching {
                        player.setSurface(if (curSurf != null && curSurf.isValid) curSurf else null)
                    }
                    lastSurfaceBound = curSurf
                }
                if (speedChangePending) {
                    speedChangePending = false
                    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M) {
                        runCatching {
                            val pp = PlaybackParams()
                            pp.speed = playbackSpeed
                            player.playbackParams = pp
                        }
                    }
                }
                if (paused.get()) {
                    if (player.isPlaying) runCatching { player.pause() }
                    state = state.copy(playing = false, paused = true, playbackSpeed = playbackSpeed)
                    onFrame?.invoke(state, null)
                    Thread.sleep(65)
                    continue
                } else if (!player.isPlaying) {
                    if (player.currentPosition >= durMs - 180) break
                    runCatching { player.start() }
                }
                val seekUs = seekRequestedUs.getAndSet(-1L)
                if (seekUs >= 0L) {
                    runCatching { player.seekTo((seekUs / 1000L).toInt().coerceIn(0, durMs)) }
                }
                val posSec = (player.currentPosition / 1000).coerceIn(0, durSec)
                state = PlayerState(
                    playing = true,
                    paused = false,
                    trackTitle = file.name,
                    codecInfo = codecBadge,
                    positionSec = posSec,
                    durationSec = durSec,
                    currentIndex = currentIndex,
                    queueSize = queue.size,
                    repeatMode = repeatMode,
                    shuffled = shuffled,
                    isVideo = vw > 0 || lowExt in VIDEO_EXTS,
                    videoWidth = vw,
                    videoHeight = vh,
                    playbackSpeed = playbackSpeed,
                )
                onFrame?.invoke(state, if (SenviaPlaybackSpectrumBus.hasRecentLiveSpectrum(450L)) EngineEarBridge.latest else null)
                if (!player.isPlaying && player.currentPosition >= durMs - 200) break
                Thread.sleep(75)
            }
            return sessionAlive()
        } catch (_: Throwable) {
            return null
        } finally {
            runCatching { mediaVisualizer?.enabled = false }
            runCatching { mediaVisualizer?.release() }
            if (activeMediaPlayer === mp) activeMediaPlayer = null
            runCatching { mp?.stop() }
            runCatching { mp?.release() }
        }
    }
}

/**
 * Reusable Embedded & Pop-Up Video Viewport (`SenviaEmbeddedVideoScreenView`):
 * Hosts a hardware-accelerated `TextureView` bound to `SenviaAudioPlayer.attachVideoSurface(...)`
 * plus a live animated waveform/video visualizer canvas for audio or pre-frame states,
 * overlaid with seek bar and transport controls (`|<<`, `-10s`, `PLAY/PAUSE`, `+10s`, `>>|`, speed, `[⛶ Fullscreen]`).
 */
