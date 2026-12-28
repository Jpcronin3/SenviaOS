package com.senvia.workspace.terminal

data class PtyHandle(val masterFd: Int, val childPid: Int)

object PtyBridge {
    private val loaded: Boolean = runCatching {
        System.loadLibrary("senviapty")
        true
    }.getOrDefault(false)

    fun create(
        executable: String,
        arguments: List<String>,
        environment: Map<String, String>,
        workingDirectory: String,
        rows: Int,
        columns: Int,
    ): PtyHandle? {
        if (!loaded || !executable.startsWith("/")) return null
        val envArray = environment.entries.map { "${it.key}=${it.value}" }.toTypedArray()
        val packed = nativeCreate(executable, arguments.toTypedArray(), envArray, workingDirectory, rows, columns)
        if (packed < 0L) return null
        return PtyHandle((packed ushr 32).toInt(), (packed and 0xFFFFFFFFL).toInt())
    }

    fun read(fd: Int, buffer: ByteArray, offset: Int = 0, length: Int = buffer.size): Int =
        if (loaded) nativeRead(fd, buffer, offset, length) else -1

    fun write(fd: Int, buffer: ByteArray, offset: Int = 0, length: Int = buffer.size): Int =
        if (loaded) nativeWrite(fd, buffer, offset, length) else -1

    fun resize(fd: Int, rows: Int, cols: Int, pxW: Int = 0, pxH: Int = 0) {
        if (loaded) nativeResize(fd, rows, cols, pxW, pxH)
    }

    fun signal(pid: Int, sig: Int) { if (loaded) nativeSignal(pid, sig) }
    fun waitFor(pid: Int): Int = if (loaded) nativeWaitFor(pid) else -1
    fun close(fd: Int) { if (loaded) nativeClose(fd) }

    @JvmStatic private external fun nativeCreate(
        executable: String, argv: Array<String>, env: Array<String>, workingDirectory: String, rows: Int, cols: Int,
    ): Long
    @JvmStatic private external fun nativeRead(fd: Int, buf: ByteArray, offset: Int, len: Int): Int
    @JvmStatic private external fun nativeWrite(fd: Int, buf: ByteArray, offset: Int, len: Int): Int
    @JvmStatic private external fun nativeResize(fd: Int, rows: Int, cols: Int, pw: Int, ph: Int)
    @JvmStatic private external fun nativeSignal(pid: Int, sig: Int)
    @JvmStatic private external fun nativeWaitFor(pid: Int): Int
    @JvmStatic private external fun nativeClose(fd: Int)
}
