package com.senvia.workspace.core
import kotlin.math.sin
import kotlin.math.sqrt

import java.io.File

object WorkspaceInitializer {
    private val MODEL_DOMAINS = listOf("Language", "Vision", "Image", "Audio", "Video", "Embeddings")
    private val MEDIA_DOMAINS = listOf("Images", "Audio", "Video")
    private val EXCHANGE_DIRECTIONS = listOf("Android-to-Linux", "Linux-to-Android")
    private val USER_GROVE_SUBDIRS = listOf(
        "Library", "Heritage", "Heritage/Sources", "Archive", "Archive/Proposals", "Scrolls", "Glyphs", "Curriculum", "Artifacts", "Exports",
    )

    fun initialize(paths: WorkspacePaths) {
        // Gracefully initialize on stock ROM even before MANAGE_EXTERNAL_STORAGE is granted
        runCatching {
            ensureDirectory(paths.linuxPrivateRoot)
            ensureDirectory(paths.sharedRoot)
            ensureDirectory(File(paths.sharedRoot, "Config"))
            for (wp in paths.all()) ensureDirectory(wp.androidFile)
            val modelsBase = paths[WorkspaceLocation.MODELS].androidFile
            for (sub in MODEL_DOMAINS) ensureDirectory(File(modelsBase, sub))
            val mediaBase = paths[WorkspaceLocation.MEDIA].androidFile
            for (sub in MEDIA_DOMAINS) ensureDirectory(File(mediaBase, sub))
            val exchangeBase = paths[WorkspaceLocation.EXCHANGE].androidFile
            for (sub in EXCHANGE_DIRECTIONS) ensureDirectory(File(exchangeBase, sub))
            val groveBase = paths[WorkspaceLocation.GROVE].androidFile
            for (sub in USER_GROVE_SUBDIRS) ensureDirectory(File(groveBase, sub))
            seedStarterFilesIfAbsent(paths)
        }
    }

    private fun seedStarterFilesIfAbsent(paths: WorkspacePaths) {
        val homeReadme = File(paths[WorkspaceLocation.HOME].androidFile, "Senvia_Workspace_Guide.md")
        if (!homeReadme.exists()) {
            runCatching {
                homeReadme.writeText(
                    "# SenviaOS Sovereign Workspace\n\n" +
                        "- Use the **Files** tab to browse storage roots, run **OCR Scan** across 13 human languages, and edit scripts or notes with live line numbers.\n" +
                        "- Use **Run in Term** or **Term Ops** on `.sh`, `.py`, `.js`, `.lua`, or `.c` files to execute Shell, Python 3, JavaScript (`senvia-js`), Lua 5.4 (`senvia-lua`), or C11 (`senvia-cc`).\n" +
                        "- Switch UI, Google TTS, OCR & Sentia AI across 13 human languages (including RTL Arabic) in **Cfg -> Section 0A**, and stage programming runtimes in **Cfg -> Section 5B**.\n" +
                        "- Use **+ Grove** on Markdown or text notes to promote field observations into Grove.\n"
                )
            }
        }
        val projectsDir = paths[WorkspaceLocation.PROJECTS].androidFile
        val starterScripts = listOf(
            "hello_senvia.sh" to (
                "#!/system/bin/sh\n" +
                    "# Sample SenviaOS POSIX shell diagnostic script\n" +
                    "echo \"SenviaOS Host: \$(uname -a)\"\n" +
                    "echo \"Locale:        \${LANG:-en_US.UTF-8}\"\n" +
                    "echo \"Working Dir:   \$(pwd)\"\n"
            ),
            "telemetry_check.py" to (
                "#!/usr/bin/env python3\n" +
                    "# Sample SenviaOS Python 3 UTF-8 & acoustic RPM check\n" +
                    "import math, os, platform\n\n" +
                    "print(f'Python {platform.python_version()} on {platform.machine()} (LANG={os.environ.get(\"LANG\", \"UTF-8\")})')\n" +
                    "fundamental_hz = 47.5\n" +
                    "print(f'4-stroke engine RPM @ {fundamental_hz} Hz firing fundamental: {fundamental_hz * 120.0:.0f} RPM')\n"
            ),
            "acoustic_calc.js" to (
                "// Sample SenviaOS JavaScript (QuickJS / NodeJS) harmonic calculator — run via senvia-js\n" +
                    "const baseHz = 120.0;\n" +
                    "const harmonics = [1, 2, 3, 4].map(k => (k + 'x=' + (baseHz * k).toFixed(1) + 'Hz'));\n" +
                    "console.log('SenviaOS JS Harmonics:', harmonics.join(', '));\n"
            ),
            "grove_probe.lua" to (
                "-- Sample SenviaOS Lua 5.4 script — run via senvia-lua\n" +
                    "local lang = os.getenv('LANG') or 'en_US.UTF-8'\n" +
                    "print(string.format('SenviaOS Lua (%s) active | LANG=%s', _VERSION, lang))\n"
            ),
            "dsp_rms_bench.c" to (
                "/* Sample SenviaOS C11 DSP RMS benchmark — compile & run in 1 tap via senvia-cc */\n" +
                    "#include <math.h>\n" +
                    "#include <stdio.h>\n\n" +
                    "int main(void) {\n" +
                    "    double acc = 0.0;\n" +
                    "    const int n = 1024;\n" +
                    "    for (int i = 0; i < n; ++i) {\n" +
                    "        double s = sin(2.0 * 3.141592653589793 * 440.0 * i / 48000.0);\n" +
                    "        acc += s * s;\n" +
                    "    }\n" +
                    "    printf(\"SenviaOS C11 440Hz sine RMS = %.6f\\n\", sqrt(acc / n));\n" +
                    "    return 0;\n" +
                    "}\n"
            ),
        )
        val heritageCovenant = File(File(paths[WorkspaceLocation.GROVE].androidFile, "Heritage"), "POTOS_CULTURAL_HERITAGE_COVENANT.md")
        if (!heritageCovenant.exists()) {
            runCatching {
                heritageCovenant.parentFile?.mkdirs()
                heritageCovenant.writeText(
                    "# POTOS Cultural Heritage Preservation Covenant\n\n" +
                        "Constitutional Principle: **Preserve. Attribute. Ask. Return.**\n\n" +
                        "- Preservation does not confer ownership; legal rights and cultural authority are tracked independently (CARE Principles, UNESCO FPIC, Local Contexts TK/BC).\n" +
                        "- Three separated epistemic layers: `SOURCE` != `DERIVED` != `COMPARATIVE_INTERPRETATION` (AI Humility Protocol).\n" +
                        "- `UNKNOWN` consent NEVER means `OPEN`; community-restricted sacred records preserve existence & provenance with `content = NOT STORED`.\n" +
                        "- Open the **Grove -> Heritage Library** or **Cfg -> Heritage Covenant / Credits** tabs to inspect witnesses, record community corrections, or update protocols.\n"
                )
            }
        }
        for ((name, content) in starterScripts) {
            val f = File(projectsDir, name)
            if (!f.exists()) {
                runCatching {
                    f.writeText(content)
                    if (name.endsWith(".sh") || name.endsWith(".py")) f.setExecutable(true)
                }
            }
        }
    }

    private fun ensureDirectory(file: File) {
        if (file.isDirectory) return
        file.mkdirs()
    }
}
