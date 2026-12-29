package com.senvia.workspace.terminal

import java.io.File

object TerminalAutocomplete {

    private val BUILTIN_COMMANDS = listOf(
        "senvia-ctl",
        "senvia-workspace",
        "senvia-cc",
        "senvia-js",
        "senvia-lua",
        "python3",
        "python",
        "qjs",
        "node",
        "lua",
        "tcc",
        "clang",
        "gcc",
        "bash",
        "sh",
        "llama-cli",
        "llama-server",
        "ssh", "ssh-info", "ollama", "senvia-pack-installer", "senvia-uninstall", "whisper-cli",
        "sentia", "netstat", "ss", "firewall", "pty", "tiles", "home-ctl", "apps", "open-app",
        "netdb", "whois", "sim-pause", "screen-poll", "cam-poll", "peace",
        "rammap", "treemap", "iostat", "rom-forge",
        "ls", "cd", "pwd", "cat", "grep", "find", "cp", "mv", "rm", "mkdir",
        "chmod", "ps", "top", "df", "du", "free", "ip", "ping", "curl", "wget", "clear", "exit",
    )

    private val SENVIA_CTL_SUBS = listOf(
        "status",
        "langs-status",
        "install-langs",
        "heritage-sources",
        "crash-log",
        "clear-crash-log",
        "setup-llama",
        "setup-pack",
        "install-curl",
        "install-wget",
        "install-ollama",
        "install-audio",
        "uninstall",
        "chat",
        "start-llama",
        "stop-llama",
        "init-workspace",
        "start",
        "stop",
        "import-gguf",
        "tune-android",
    )

    private val SENVIA_WS_SUBS = listOf(
        "open-files",
        "open-terminal",
        "open-linux",
        "open-path",
    )

    private val LLAMA_FLAGS = listOf(
        "-m", "-c", "-n", "-t", "-cnv", "--temp", "--mmap", "--ctx-size", "--version", "--help",
    )

    private val cachedBinaries: List<String> by lazy {
        val bins = LinkedHashSet<String>(BUILTIN_COMMANDS)
        val dirs = listOf(
            "/data/local/senvia/bin",
            "/system_ext/bin",
            "/system/bin",
            "/data/data/com.termux/files/usr/bin",
        )
        for (d in dirs) {
            val list = runCatching { File(d).list() }.getOrNull() ?: continue
            for (name in list) {
                if (name.isNotEmpty() && !name.startsWith(".")) {
                    bins.add(name)
                }
            }
        }
        bins.sorted()
    }

    data class CompletionSet(
        val tokenStart: Int,
        val currentToken: String,
        val candidates: List<String>,
    ) {
        fun applyCandidate(fullInput: String, candidate: String): String {
            val prefix = fullInput.substring(0, tokenStart)
            val suffix = if (candidate.endsWith("/")) candidate else "$candidate "
            return prefix + suffix
        }
    }

    fun suggest(input: String, cwdPath: String, maxResults: Int = 8): CompletionSet {
        if (input.isEmpty()) {
            return CompletionSet(
                0,
                "",
                listOf("senvia-ctl ", "python3 ", "senvia-js ", "senvia-lua ", "senvia-cc ", "ls -la", "cd /sdcard/Senvia/"),
            )
        }

        val lastSpace = input.lastIndexOf(' ')
        val tokenStart = if (lastSpace < 0) 0 else lastSpace + 1
        val token = input.substring(tokenStart)
        val headCmd = input.trimStart().substringBefore(' ')

        // 1. First token (command position) unless typing a path (`./`, `/`, `~/`)
        if (lastSpace < 0 && '/' !in token && !token.startsWith(".")) {
            val matches = cachedBinaries
                .filter { it.startsWith(token, ignoreCase = false) && it != token }
                .take(maxResults)
            return CompletionSet(tokenStart, token, matches)
        }

        // 2. Context-aware subcommands for `senvia-ctl`, `senvia-workspace`, and `llama-cli`
        val priorTokens = input.substring(0, tokenStart).trim().split(Regex("\\s+")).filter { it.isNotEmpty() }
        if (headCmd == "senvia-ctl" && priorTokens.size == 1 && '/' !in token) {
            val matches = SENVIA_CTL_SUBS.filter { it.startsWith(token) }.take(maxResults)
            if (matches.isNotEmpty()) return CompletionSet(tokenStart, token, matches)
        }
        if (headCmd == "senvia-workspace" && priorTokens.size == 1 && '/' !in token) {
            val matches = SENVIA_WS_SUBS.filter { it.startsWith(token) }.take(maxResults)
            if (matches.isNotEmpty()) return CompletionSet(tokenStart, token, matches)
        }
        if ((headCmd == "llama-cli" || headCmd == "llama-server") && token.startsWith("-")) {
            val matches = LLAMA_FLAGS.filter { it.startsWith(token) }.take(maxResults)
            if (matches.isNotEmpty()) return CompletionSet(tokenStart, token, matches)
        }

        // 3. Filesystem & `.gguf` model path completion relative to active `cwdPath`
        return completePath(tokenStart, token, cwdPath, maxResults)
    }

    private fun completePath(tokenStart: Int, token: String, cwdPath: String, maxResults: Int): CompletionSet {
        val expandedBase = when {
            token.startsWith("~/") -> "/data/local/senvia/home/" + token.removePrefix("~/")
            token == "~" -> "/data/local/senvia/home/"
            token.startsWith("/") -> token
            else -> "${cwdPath.trimEnd('/')}/$token"
        }

        val slashIdx = expandedBase.lastIndexOf('/')
        val parentDirPath = if (slashIdx <= 0) "/" else expandedBase.substring(0, slashIdx)
        val leafPrefix = if (slashIdx < 0) expandedBase else expandedBase.substring(slashIdx + 1)

        val userDirPrefix = if ('/' in token) token.substring(0, token.lastIndexOf('/') + 1) else ""
        val dirFile = File(parentDirPath)
        val children = runCatching { dirFile.listFiles() }.getOrNull()
            ?: return CompletionSet(tokenStart, token, emptyList())

        val matches = children
            .filter { it.name.startsWith(leafPrefix) && (leafPrefix.startsWith(".") || !it.name.startsWith(".")) }
            .sortedWith(compareBy<File>({ !it.isDirectory }, { it.name.lowercase() }))
            .take(maxResults)
            .map { f ->
                val slash = if (f.isDirectory) "/" else ""
                "$userDirPrefix${f.name}$slash"
            }

        return CompletionSet(tokenStart, token, matches)
    }
}
