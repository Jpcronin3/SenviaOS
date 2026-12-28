package com.senvia.workspace.net

import java.io.BufferedInputStream
import java.io.File
import java.io.FileInputStream
import java.io.FileOutputStream
import java.io.OutputStream
import java.io.PrintStream
import java.net.HttpURLConnection
import java.net.URL
import java.nio.charset.StandardCharsets
import java.security.KeyStore
import java.security.SecureRandom
import java.security.cert.CertificateFactory
import java.security.cert.X509Certificate
import javax.net.ssl.HttpsURLConnection
import javax.net.ssl.SSLContext
import javax.net.ssl.TrustManagerFactory
import javax.net.ssl.X509TrustManager
import kotlin.system.exitProcess

/**
 * Built-in APK-Native `curl` & `wget` Engine (`SenviaCliNet` v1.8.3).
 */
object SenviaCliNet {

    const val VERSION_BANNER_CURL = "curl 8.11.0-senvia (aarch64-linux-android) BoringSSL/TLS1.3 SenviaCliNet/1.8.3"
    const val VERSION_BANNER_WGET = "GNU Wget 1.24.5-senvia built on linux-android (BoringSSL SenviaCliNet/1.8.3)"

    @JvmStatic
    fun main(args: Array<String>) {
        if (args.isEmpty()) {
            System.err.println("Usage: SenviaCliNet <curl|wget> [args...]")
            exitProcess(2)
        }
        val tool = args[0].lowercase()
        val subArgs = args.sliceArray(1 until args.size).toList()
        val cwd = File(System.getProperty("user.dir") ?: "/").let { if (it.isDirectory) it else File("/") }
        val code = when (tool) {
            "wget" -> runWget(subArgs, cwd, System.out, System.err)
            else -> runCurl(subArgs, cwd, System.out, System.err)
        }
        exitProcess(code)
    }

    fun executeInProcess(
        tool: String,
        args: List<String>,
        cwd: File,
        stdout: OutputStream,
        stderr: OutputStream,
    ): Int {
        val psOut = PrintStream(stdout, true, "UTF-8")
        val psErr = PrintStream(stderr, true, "UTF-8")
        return if (tool == "wget") {
            runWget(args, cwd, psOut, psErr)
        } else {
            runCurl(args, cwd, psOut, psErr)
        }
    }

    fun downloadUrlToFile(
        urlStr: String,
        dest: File,
        caCertFile: File? = null,
        insecure: Boolean = false,
        retries: Int = 2,
        onProgress: ((Long, Long) -> Unit)? = null,
    ): Pair<Boolean, String> {
        dest.parentFile?.mkdirs()
        val tmp = File(dest.parentFile, "${dest.name}.part.${System.nanoTime()}")
        var lastErr = "unknown"
        for (attempt in 0..retries.coerceAtLeast(0)) {
            try {
                val conn = openFollowingRedirects(
                    initialUrl = urlStr,
                    method = "GET",
                    headers = mapOf("User-Agent" to "Mozilla/5.0 SenviaOS/1.8.3"),
                    bodyBytes = null,
                    connectTimeoutMs = 15_000,
                    readTimeoutMs = 180_000,
                    caCertFile = caCertFile,
                    insecure = insecure,
                )
                val code = conn.responseCode
                if (code !in 200..299) {
                    lastErr = "HTTP $code from ${conn.url.host}"
                    if (code in 400..499 && code != 429) break
                    continue
                }
                val totalLen = conn.contentLengthLong
                var copied = 0L
                BufferedInputStream(conn.inputStream).use { ins ->
                    FileOutputStream(tmp).use { outs ->
                        val buf = ByteArray(16 * 1024)
                        while (true) {
                            val n = ins.read(buf)
                            if (n <= 0) break
                            outs.write(buf, 0, n)
                            copied += n
                            onProgress?.invoke(copied, totalLen)
                        }
                    }
                }
                if (copied <= 0L) {
                    tmp.delete()
                    lastErr = "empty response body (0 bytes)"
                    continue
                }
                dest.delete()
                if (!tmp.renameTo(dest)) {
                    tmp.copyTo(dest, overwrite = true)
                    tmp.delete()
                }
                return true to "OK ($copied bytes)"
            } catch (t: Throwable) {
                tmp.delete()
                lastErr = "${t.javaClass.simpleName}: ${t.message}"
                if (attempt < retries) runCatching { Thread.sleep(450L * (attempt + 1)) }
            }
        }
        tmp.delete()
        return false to lastErr
    }

    private fun runCurl(
        args: List<String>,
        cwd: File,
        out: PrintStream,
        err: PrintStream,
    ): Int {
        var failOnHttpError = false
        var silent = false
        var showErr = false
        var followRedirects = false
        var insecure = false
        var headOnly = false
        var remoteName = false
        var outPath: String? = null
        var method: String? = null
        var userAgent = "curl/8.11.0-senvia SenviaOS/1.8.3"
        var caCertPath: String? = System.getenv("CURL_CA_BUNDLE")
        var retryCount = 0
        var connectTimeoutSec = 15
        val headers = LinkedHashMap<String, String>()
        var dataPayload: ByteArray? = null
        val urls = ArrayList<String>()

        var i = 0
        while (i < args.size) {
            val a = args[i]
            when {
                a == "--version" || a == "-V" -> {
                    out.println(VERSION_BANNER_CURL)
                    return 0
                }
                a == "--help" || a == "-h" -> {
                    if (i + 1 < args.size && args[i + 1] == "dns") {
                        out.println("SenviaCliNet uses Android OS DNS resolver natively")
                        return 0
                    }
                    out.println("Usage: curl [-fsSLkIO] [-o file] [-X METHOD] [-H 'K: V'] [-d data] <url>")
                    return 0
                }
                a == "-o" || a == "--output" -> { outPath = args.getOrNull(++i) }
                a == "-X" || a == "--request" -> { method = args.getOrNull(++i)?.uppercase() }
                a == "-A" || a == "--user-agent" -> { userAgent = args.getOrNull(++i) ?: userAgent }
                a == "-H" || a == "--header" -> {
                    val h = args.getOrNull(++i).orEmpty()
                    val colon = h.indexOf(':')
                    if (colon > 0) headers[h.substring(0, colon).trim()] = h.substring(colon + 1).trim()
                }
                a == "-d" || a == "--data" || a == "--data-raw" || a == "--data-binary" -> {
                    val raw = args.getOrNull(++i).orEmpty()
                    dataPayload = if (raw.startsWith("@")) {
                        val f = resolvePath(cwd, raw.substring(1))
                        if (f.isFile) f.readBytes() else ByteArray(0)
                    } else {
                        raw.toByteArray(StandardCharsets.UTF_8)
                    }
                    if (method == null) method = "POST"
                    headers.putIfAbsent("Content-Type", "application/x-www-form-urlencoded")
                }
                a == "--cacert" -> { caCertPath = args.getOrNull(++i) }
                a == "--retry" -> { retryCount = args.getOrNull(++i)?.toIntOrNull() ?: 0 }
                a == "--connect-timeout" -> { connectTimeoutSec = args.getOrNull(++i)?.toIntOrNull() ?: 15 }
                a.startsWith("--dns-servers") -> { if (a == "--dns-servers") i++ }
                a == "-L" || a == "--location" -> followRedirects = true
                a == "-f" || a == "--fail" -> failOnHttpError = true
                a == "-s" || a == "--silent" -> silent = true
                a == "-S" || a == "--show-error" -> showErr = true
                a == "-k" || a == "--insecure" -> insecure = true
                a == "-I" || a == "--head" -> { headOnly = true; method = "HEAD" }
                a == "-O" || a == "--remote-name" -> remoteName = true
                a.startsWith("-") && !a.startsWith("--") && a.length > 2 -> {
                    for (ch in a.substring(1)) {
                        when (ch) {
                            'f' -> failOnHttpError = true
                            's' -> silent = true
                            'S' -> showErr = true
                            'L' -> followRedirects = true
                            'k' -> insecure = true
                            'I' -> { headOnly = true; method = "HEAD" }
                            'O' -> remoteName = true
                        }
                    }
                }
                !a.startsWith("-") -> urls.add(a)
            }
            i++
        }

        if (urls.isEmpty()) {
            err.println("curl: no URL specified!")
            return 2
        }

        val targetUrl = normalizeUrl(urls.first())
        headers.putIfAbsent("User-Agent", userAgent)
        val reqMethod = method ?: if (headOnly) "HEAD" else "GET"
        val caFile = caCertPath?.let { File(it) }?.takeIf { it.isFile }

        var attempt = 0
        while (true) {
            try {
                val conn = if (followRedirects) {
                    openFollowingRedirects(
                        initialUrl = targetUrl,
                        method = reqMethod,
                        headers = headers,
                        bodyBytes = dataPayload,
                        connectTimeoutMs = connectTimeoutSec * 1000,
                        readTimeoutMs = 180_000,
                        caCertFile = caFile,
                        insecure = insecure,
                    )
                } else {
                    openSingleConnection(
                        urlStr = targetUrl,
                        method = reqMethod,
                        headers = headers,
                        bodyBytes = dataPayload,
                        connectTimeoutMs = connectTimeoutSec * 1000,
                        readTimeoutMs = 180_000,
                        caCertFile = caFile,
                        insecure = insecure,
                        autoRedirect = false,
                    )
                }

                val code = conn.responseCode
                if (headOnly) {
                    out.println("HTTP/1.1 $code ${conn.responseMessage.orEmpty()}")
                    for ((k, vals) in conn.headerFields) {
                        if (k != null) {
                            for (v in vals) out.println("$k: $v")
                        }
                    }
                    out.println()
                    return if (failOnHttpError && code >= 400) 22 else 0
                }

                if (failOnHttpError && code >= 400) {
                    if (!silent || showErr) {
                        err.println("curl: (22) The requested URL returned error: $code")
                    }
                    return 22
                }

                val stream = if (code in 200..399) conn.inputStream else (conn.errorStream ?: conn.inputStream)
                val destFile: File? = when {
                    outPath == "-" -> null
                    !outPath.isNullOrBlank() -> resolvePath(cwd, outPath)
                    remoteName -> {
                        val leaf = URL(targetUrl).path.substringAfterLast('/').ifBlank { "index.html" }
                        resolvePath(cwd, leaf)
                    }
                    else -> null
                }

                if (destFile != null) {
                    destFile.parentFile?.mkdirs()
                    FileOutputStream(destFile).use { fos -> stream.copyTo(fos) }
                } else {
                    stream.copyTo(out)
                    out.flush()
                }
                return 0
            } catch (t: Throwable) {
                if (attempt < retryCount) {
                    attempt++
                    runCatching { Thread.sleep(500L * attempt) }
                    continue
                }
                if (!silent || showErr) {
                    err.println("curl: (7) ${t.javaClass.simpleName}: ${t.message}")
                }
                return 7
            }
        }
    }

    private fun runWget(
        args: List<String>,
        cwd: File,
        out: PrintStream,
        err: PrintStream,
    ): Int {
        var quiet = false
        var insecure = false
        var continueResume = false
        var outDoc: String? = null
        var dirPrefix: String? = null
        var userAgent = "Wget/1.24.5-senvia (linux-android)"
        var timeoutSec = 30
        val headers = LinkedHashMap<String, String>()
        val urls = ArrayList<String>()

        var i = 0
        while (i < args.size) {
            val a = args[i]
            when {
                a == "--version" || a == "-V" -> {
                    out.println(VERSION_BANNER_WGET)
                    return 0
                }
                a == "--help" || a == "-h" -> {
                    out.println("Usage: wget [-q] [-c] [-O file|-] [-P dir] [--no-check-certificate] <url>")
                    return 0
                }
                a == "-q" || a == "--quiet" -> quiet = true
                a == "-c" || a == "--continue" -> continueResume = true
                a == "--no-check-certificate" -> insecure = true
                a == "-O" || a == "--output-document" -> { outDoc = args.getOrNull(++i) }
                a.startsWith("-O") && a.length > 2 -> { outDoc = a.substring(2) }
                a == "-qO-" || a == "-O-" -> { quiet = true; outDoc = "-" }
                a == "-P" || a == "--directory-prefix" -> { dirPrefix = args.getOrNull(++i) }
                a == "-U" || a == "--user-agent" -> { userAgent = args.getOrNull(++i) ?: userAgent }
                a.startsWith("--header=") -> {
                    val h = a.removePrefix("--header=")
                    val c = h.indexOf(':')
                    if (c > 0) headers[h.substring(0, c).trim()] = h.substring(c + 1).trim()
                }
                a.startsWith("--timeout=") -> {
                    timeoutSec = a.removePrefix("--timeout=").toIntOrNull() ?: 30
                }
                !a.startsWith("-") -> urls.add(a)
            }
            i++
        }

        if (urls.isEmpty()) {
            err.println("wget: missing URL")
            return 1
        }

        val targetUrl = normalizeUrl(urls.first())
        headers.putIfAbsent("User-Agent", userAgent)

        val toStdout = outDoc == "-"
        val destFile: File? = if (toStdout) {
            null
        } else if (!outDoc.isNullOrBlank()) {
            resolvePath(cwd, outDoc)
        } else {
            val baseDir = if (!dirPrefix.isNullOrBlank()) resolvePath(cwd, dirPrefix) else cwd
            val leaf = URL(targetUrl).path.substringAfterLast('/').ifBlank { "index.html" }
            File(baseDir, leaf)
        }

        val existingBytes = if (continueResume && destFile != null && destFile.isFile) destFile.length() else 0L
        if (existingBytes > 0L) {
            headers["Range"] = "bytes=$existingBytes-"
        }

        return try {
            val conn = openFollowingRedirects(
                initialUrl = targetUrl,
                method = "GET",
                headers = headers,
                bodyBytes = null,
                connectTimeoutMs = timeoutSec * 1000,
                readTimeoutMs = 180_000,
                caCertFile = null,
                insecure = insecure,
            )
            val code = conn.responseCode
            if (code !in 200..299 && code != 416) {
                if (!quiet) err.println("wget: server returned error: HTTP $code")
                return 8
            }
            if (code == 416) return 0

            if (toStdout) {
                conn.inputStream.use { it.copyTo(out) }
                out.flush()
            } else if (destFile != null) {
                destFile.parentFile?.mkdirs()
                val append = continueResume && code == 206 && existingBytes > 0L
                FileOutputStream(destFile, append).use { fos ->
                    conn.inputStream.use { it.copyTo(fos) }
                }
                if (!quiet) {
                    err.println("Saved '${destFile.path}' (${destFile.length()} bytes)")
                }
            }
            0
        } catch (t: Throwable) {
            if (!quiet) err.println("wget: ${t.javaClass.simpleName}: ${t.message}")
            4
        }
    }

    fun openFollowingRedirects(
        initialUrl: String,
        method: String,
        headers: Map<String, String>,
        bodyBytes: ByteArray?,
        connectTimeoutMs: Int,
        readTimeoutMs: Int,
        caCertFile: File?,
        insecure: Boolean,
    ): HttpURLConnection {
        var curUrl = initialUrl
        var curMethod = method
        var curBody = bodyBytes
        var hops = 0
        while (true) {
            val conn = openSingleConnection(
                urlStr = curUrl,
                method = curMethod,
                headers = headers,
                bodyBytes = curBody,
                connectTimeoutMs = connectTimeoutMs,
                readTimeoutMs = readTimeoutMs,
                caCertFile = caCertFile,
                insecure = insecure,
                autoRedirect = false,
            )
            val code = conn.responseCode
            if (code in intArrayOf(301, 302, 303, 307, 308) && hops < 10) {
                val loc = conn.getHeaderField("Location") ?: return conn
                curUrl = if (loc.startsWith("http://") || loc.startsWith("https://")) {
                    loc
                } else {
                    URL(URL(curUrl), loc).toString()
                }
                if (code == 303 || ((code == 301 || code == 302) && curMethod == "POST")) {
                    curMethod = "GET"
                    curBody = null
                }
                hops++
            } else {
                return conn
            }
        }
    }

    private fun openSingleConnection(
        urlStr: String,
        method: String,
        headers: Map<String, String>,
        bodyBytes: ByteArray?,
        connectTimeoutMs: Int,
        readTimeoutMs: Int,
        caCertFile: File?,
        insecure: Boolean,
        autoRedirect: Boolean,
    ): HttpURLConnection {
        val conn = (URL(urlStr).openConnection() as HttpURLConnection).apply {
            requestMethod = method
            connectTimeout = connectTimeoutMs
            readTimeout = readTimeoutMs
            instanceFollowRedirects = autoRedirect
            for ((k, v) in headers) setRequestProperty(k, v)
        }
        if (conn is HttpsURLConnection) {
            if (insecure) {
                val trustAll = arrayOf<X509TrustManager>(object : X509TrustManager {
                    override fun checkClientTrusted(chain: Array<X509Certificate>, authType: String) = Unit
                    override fun checkServerTrusted(chain: Array<X509Certificate>, authType: String) = Unit
                    override fun getAcceptedIssuers(): Array<X509Certificate> = emptyArray()
                })
                val sc = SSLContext.getInstance("TLS")
                sc.init(null, trustAll, SecureRandom())
                conn.sslSocketFactory = sc.socketFactory
                conn.hostnameVerifier = javax.net.ssl.HostnameVerifier { _, _ -> true }
            } else if (caCertFile != null && caCertFile.isFile && caCertFile.length() > 512L) {
                runCatching {
                    val cf = CertificateFactory.getInstance("X.509")
                    val ks = KeyStore.getInstance(KeyStore.getDefaultType()).apply { load(null, null) }
                    val defaultTmf = TrustManagerFactory.getInstance(TrustManagerFactory.getDefaultAlgorithm()).apply {
                        init(null as KeyStore?)
                    }
                    for (tm in defaultTmf.trustManagers) {
                        if (tm is X509TrustManager) {
                            tm.acceptedIssuers.forEachIndexed { idx, cert -> ks.setCertificateEntry("sys-$idx", cert) }
                        }
                    }
                    FileInputStream(caCertFile).use { fis ->
                        val certs = cf.generateCertificates(fis)
                        var idx = 0
                        for (c in certs) ks.setCertificateEntry("pem-${idx++}", c)
                    }
                    val mergedTmf = TrustManagerFactory.getInstance(TrustManagerFactory.getDefaultAlgorithm()).apply {
                        init(ks)
                    }
                    val sc = SSLContext.getInstance("TLS")
                    sc.init(null, mergedTmf.trustManagers, SecureRandom())
                    conn.sslSocketFactory = sc.socketFactory
                }
            }
        }
        if (bodyBytes != null && method != "GET" && method != "HEAD") {
            conn.doOutput = true
            conn.setFixedLengthStreamingMode(bodyBytes.size)
            conn.outputStream.use { it.write(bodyBytes) }
        }
        return conn
    }

    private fun normalizeUrl(u: String): String =
        if (u.contains("://")) u else "https://$u"

    private fun resolvePath(cwd: File, raw: String): File =
        if (raw.startsWith("/")) File(raw) else File(cwd, raw)
}
