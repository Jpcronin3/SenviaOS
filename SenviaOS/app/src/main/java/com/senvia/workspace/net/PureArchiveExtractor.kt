package com.senvia.workspace.net

import java.io.BufferedInputStream
import java.io.File
import java.io.FileInputStream
import java.io.FileOutputStream
import java.io.InputStream
import java.nio.charset.StandardCharsets
import java.util.zip.GZIPInputStream
import java.util.zip.ZipInputStream

/**
 * Pure-JVM `.tar.gz`, `.tgz`, `.tar`, and `.zip` extractor + ELF64 magic header validator.
 * Eliminates stock Android Toybox `tar -xzf` failures and prevents HTML 404 / Git LFS pointers
 * from ever being saved as executable `.bin` files.
 */
object PureArchiveExtractor {

    fun isElfBinary(file: File, minBytes: Long = 4096L): Boolean {
        if (!file.isFile || !file.canRead() || file.length() < minBytes) return false
        return try {
            FileInputStream(file).use { fis ->
                val hdr = ByteArray(4)
                val n = fis.read(hdr)
                n == 4 &&
                    hdr[0] == 0x7F.toByte() &&
                    hdr[1] == 'E'.code.toByte() &&
                    hdr[2] == 'L'.code.toByte() &&
                    hdr[3] == 'F'.code.toByte()
            }
        } catch (_: Throwable) {
            false
        }
    }

    fun isShellWrapper(file: File): Boolean {
        if (!file.isFile || !file.canRead() || file.length() < 16L) return false
        return try {
            FileInputStream(file).use { fis ->
                val b0 = fis.read()
                val b1 = fis.read()
                b0 == '#'.code && b1 == '!'.code
            }
        } catch (_: Throwable) {
            false
        }
    }

    fun isValidExecutablePayload(file: File): Boolean =
        isElfBinary(file) || isShellWrapper(file)

    fun extractTarGz(archive: File, destDir: File): Boolean {
        if (!archive.isFile || archive.length() < 32L) return false
        destDir.mkdirs()
        return try {
            GZIPInputStream(BufferedInputStream(FileInputStream(archive))).use { gzis ->
                extractTarStream(gzis, destDir) > 0
            }
        } catch (_: Throwable) {
            extractArchive(archive, destDir) > 0
        }
    }

    fun extractArchive(archive: File, destDir: File): Int {
        destDir.mkdirs()
        val low = archive.name.lowercase()
        return when {
            low.endsWith(".zip") -> extractZip(archive, destDir)
            low.endsWith(".tar.gz") || low.endsWith(".tgz") ->
                GZIPInputStream(BufferedInputStream(FileInputStream(archive))).use { gzis ->
                    extractTarStream(gzis, destDir)
                }
            low.endsWith(".tar") ->
                BufferedInputStream(FileInputStream(archive)).use { tis ->
                    extractTarStream(tis, destDir)
                }
            low.endsWith(".tar.xz") || low.endsWith(".txz") -> extractTarXzBestEffort(archive, destDir)
            else -> 0
        }
    }

    private fun extractZip(zipFile: File, destDir: File): Int {
        var count = 0
        val canonDest = destDir.canonicalPath + File.separator
        ZipInputStream(BufferedInputStream(FileInputStream(zipFile))).use { zis ->
            while (true) {
                val entry = zis.nextEntry ?: break
                val out = File(destDir, entry.name)
                if (out.canonicalPath.startsWith(canonDest)) {
                    if (entry.isDirectory) {
                        out.mkdirs()
                    } else {
                        out.parentFile?.mkdirs()
                        FileOutputStream(out).use { fos -> zis.copyTo(fos) }
                        out.setReadable(true, false)
                        count++
                    }
                }
                zis.closeEntry()
            }
        }
        return count
    }

    fun extractTarStream(ins: InputStream, destDir: File): Int {
        var extracted = 0
        val canonDest = destDir.canonicalPath + File.separator
        val header = ByteArray(512)
        var gnuLongName: String? = null

        while (true) {
            val readHdr = readFully(ins, header, 512)
            if (readHdr < 512 || isAllZero(header)) break

            val rawName = parseNullTermString(header, 0, 100)
            val prefix = parseNullTermString(header, 345, 155)
            val size = parseOctalOrBinaryLong(header, 124, 12)
            val typeFlag = header[156].toInt().toChar()

            val fullName = gnuLongName ?: if (prefix.isNotEmpty()) "$prefix/$rawName" else rawName
            gnuLongName = null

            if (typeFlag == 'L') {
                val nameBytes = ByteArray(size.toInt().coerceIn(0, 4096))
                readFully(ins, nameBytes, nameBytes.size)
                skipTarPadding(ins, size)
                gnuLongName = parseNullTermString(nameBytes, 0, nameBytes.size)
                continue
            }

            if (typeFlag == 'x' || typeFlag == 'g') {
                skipBytesExact(ins, size)
                skipTarPadding(ins, size)
                continue
            }

            val cleanRel = fullName.trimStart('/').replace("../", "")
            val outFile = File(destDir, cleanRel)
            val safe = cleanRel.isNotEmpty() && outFile.canonicalPath.startsWith(canonDest)

            when (typeFlag) {
                '5' -> if (safe) outFile.mkdirs()
                '0', '\u0000' -> {
                    if (safe) {
                        outFile.parentFile?.mkdirs()
                        FileOutputStream(outFile).use { fos ->
                            copyExact(ins, fos, size)
                        }
                        outFile.setReadable(true, false)
                        extracted++
                    } else {
                        skipBytesExact(ins, size)
                    }
                    skipTarPadding(ins, size)
                }
                else -> {
                    if (size > 0L) {
                        skipBytesExact(ins, size)
                        skipTarPadding(ins, size)
                    }
                }
            }
        }
        return extracted
    }

    private fun extractTarXzBestEffort(archive: File, destDir: File): Int {
        for (cmd in listOf(
            listOf("/system/bin/tar", "-xJf", archive.absolutePath, "-C", destDir.absolutePath),
            listOf("/data/data/com.termux/files/usr/bin/tar", "-xJf", archive.absolutePath, "-C", destDir.absolutePath),
            listOf("/system/bin/sh", "-c", "xz -dc '${archive.absolutePath}' | tar -xf - -C '${destDir.absolutePath}'"),
        )) {
            val ok = runCatching {
                ProcessBuilder(cmd).redirectErrorStream(true).start().waitFor() == 0
            }.getOrDefault(false)
            if (ok) {
                val files = destDir.walkTopDown().count { it.isFile }
                if (files > 0) return files
            }
        }
        return 0
    }

    private fun readFully(ins: InputStream, buf: ByteArray, len: Int): Int {
        var total = 0
        while (total < len) {
            val n = ins.read(buf, total, len - total)
            if (n <= 0) break
            total += n
        }
        return total
    }

    private fun copyExact(ins: InputStream, outs: FileOutputStream, count: Long) {
        val buf = ByteArray(8192)
        var rem = count
        while (rem > 0L) {
            val step = minOf(rem, buf.size.toLong()).toInt()
            val n = ins.read(buf, 0, step)
            if (n <= 0) break
            outs.write(buf, 0, n)
            rem -= n
        }
    }

    private fun skipBytesExact(ins: InputStream, count: Long) {
        val buf = ByteArray(4096)
        var rem = count
        while (rem > 0L) {
            val step = minOf(rem, buf.size.toLong()).toInt()
            val n = ins.read(buf, 0, step)
            if (n <= 0) break
            rem -= n
        }
    }

    private fun skipTarPadding(ins: InputStream, size: Long) {
        val rem = (size % 512L).toInt()
        if (rem > 0) skipBytesExact(ins, (512 - rem).toLong())
    }

    private fun isAllZero(b: ByteArray): Boolean {
        for (v in b) if (v.toInt() != 0) return false
        return true
    }

    private fun parseNullTermString(buf: ByteArray, off: Int, maxLen: Int): String {
        var end = off
        val lim = (off + maxLen).coerceAtMost(buf.size)
        while (end < lim && buf[end].toInt() != 0) end++
        return String(buf, off, end - off, StandardCharsets.UTF_8).trim()
    }

    private fun parseOctalOrBinaryLong(buf: ByteArray, off: Int, len: Int): Long {
        if ((buf[off].toInt() and 0x80) != 0) {
            var v = 0L
            for (i in 1 until len) {
                v = (v shl 8) or (buf[off + i].toLong() and 0xFFL)
            }
            return v
        }
        val str = parseNullTermString(buf, off, len).trim()
        if (str.isEmpty()) return 0L
        return str.toLongOrNull(8) ?: 0L
    }
}
