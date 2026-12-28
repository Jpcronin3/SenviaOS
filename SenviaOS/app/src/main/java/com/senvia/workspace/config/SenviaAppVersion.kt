package com.senvia.workspace.config

import android.content.Context

/**
 * Dynamic application version metadata reader.
 * Derives human-readable version labels from installed APK PackageInfo rather than hardcoding
 * release numbers across UI screens, keeping file/schema format versions strictly separate.
 */
object SenviaAppVersion {
    const val FALLBACK_CHANNEL = "universal"

    fun fullVersionName(context: Context): String =
        runCatching {
            val pi = context.packageManager.getPackageInfo(context.packageName, 0)
            pi.versionName?.takeIf { it.isNotBlank() } ?: FALLBACK_CHANNEL
        }.getOrDefault(FALLBACK_CHANNEL)

    fun shortVersion(context: Context): String =
        fullVersionName(context).substringBefore('-').ifBlank { FALLBACK_CHANNEL }

    fun bannerTag(context: Context): String =
        "v${shortVersion(context)}"
}
