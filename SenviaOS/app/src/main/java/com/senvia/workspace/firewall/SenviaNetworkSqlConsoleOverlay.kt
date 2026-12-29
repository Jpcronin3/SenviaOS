package com.senvia.workspace.firewall

import android.app.Activity
import android.app.AlertDialog
import android.graphics.Color
import android.text.TextUtils
import android.view.Gravity
import android.view.ViewGroup
import android.widget.Button
import android.widget.EditText
import android.widget.HorizontalScrollView
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import android.widget.Toast
import com.senvia.workspace.android.AndroidWorkspaceStorage
import com.senvia.workspace.config.SenviaPreferences
import com.senvia.workspace.ui.SenviaSafeUi
import com.senvia.workspace.ui.SenviaUiChrome
import java.io.File
import java.nio.charset.StandardCharsets
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import kotlin.math.roundToInt

/**
 * Inspectable Guard UI Overlay for `senvia_network_intel.db`:
 * sort/filter tracked sockets by deterministic traffic type, inspect WHOIS org/ASN/CIDR,
 * review LLM-independent purpose rationale & occasional packet inspections, and manage rules.
 */
object SenviaNetworkSqlConsoleOverlay {

    private val timeFmt = SimpleDateFormat("HH:mm:ss", Locale.US)

    fun open(activity: Activity) {
        val d = activity.resources.displayMetrics.density.coerceAtLeast(1f)
        fun dp(v: Int) = (v * d).roundToInt()
        val tf = SenviaPreferences.activeTypeface(activity)

        var activeTypeFilter = "all"
        var activeSort = "type"
        var dialogRef: AlertDialog? = null

        val outer = LinearLayout(activity).apply {
            orientation = LinearLayout.VERTICAL
            setBackgroundColor(SenviaUiChrome.BG_ABYSS)
            setPadding(dp(10), dp(10), dp(10), dp(10))
        }

        val summaryTv = TextView(activity).apply {
            typeface = tf
            textSize = 10.2f
            setTextColor(SenviaUiChrome.TEXT_ICE)
            background = SenviaUiChrome.roundedPanel(0xFF071B22.toInt(), SenviaUiChrome.PRIMARY_CYAN, 10f * d, 1)
            setPadding(dp(10), dp(8), dp(10), dp(8))
        }
        outer.addView(summaryTv)

        fun chip(label: String, active: Boolean, accent: Int, onClick: () -> Unit): Button = Button(activity).apply {
            text = label
            typeface = tf
            textSize = 9.8f
            isAllCaps = false
            maxLines = 1
            ellipsize = TextUtils.TruncateAt.END
            minHeight = 0; minimumHeight = 0
            minWidth = 0; minimumWidth = 0
            setPadding(dp(9), dp(6), dp(9), dp(6))
            setTextColor(if (active) Color.parseColor("#FEF08A") else SenviaUiChrome.TEXT_ICE)
            background = SenviaUiChrome.roundedPanel(
                if (active) 0xFF164A55.toInt() else 0xFF0A2028.toInt(),
                if (active) accent else SenviaUiChrome.BORDER_TEAL,
                9f * d,
                1,
            )
            layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
                rightMargin = dp(5)
            }
            setOnClickListener { onClick() }
        }

        val actionScroll = HorizontalScrollView(activity).apply {
            isHorizontalScrollBarEnabled = false
            layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
                topMargin = dp(7)
            }
        }
        val actionRow = LinearLayout(activity).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL }
        actionScroll.addView(actionRow)
        outer.addView(actionScroll)

        val filterScroll = HorizontalScrollView(activity).apply {
            isHorizontalScrollBarEnabled = false
            layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
                topMargin = dp(6)
            }
        }
        val filterRow = LinearLayout(activity).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL }
        filterScroll.addView(filterRow)
        outer.addView(filterScroll)

        val sortScroll = HorizontalScrollView(activity).apply {
            isHorizontalScrollBarEnabled = false
            layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
                topMargin = dp(5)
                bottomMargin = dp(6)
            }
        }
        val sortRow = LinearLayout(activity).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL }
        sortScroll.addView(sortRow)
        outer.addView(sortScroll)

        val listScroll = ScrollView(activity).apply {
            layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(360))
        }
        val listCol = LinearLayout(activity).apply { orientation = LinearLayout.VERTICAL }
        listScroll.addView(listCol)
        outer.addView(listScroll)

        lateinit var refreshUi: () -> Unit

        fun showFlowDetailDialog(f: TrackedNetworkFlow) {
            val detail = buildString {
                appendLine("Type       : ${f.trafficType.badge}")
                appendLine("App / Pkg  : ${f.appLabel} (${f.packageName}, sys=${f.isSystem})")
                appendLine("Socket     : ${f.protocol} ${f.localEp} -> ${f.remoteIp}:${f.remotePort} [${f.socketState}]")
                appendLine("Guard      : ${f.guardStatus}  |  Risk=${f.riskScore}/100")
                appendLine("WHOIS Org  : ${f.whoisOrg.ifBlank { "(pending)" }}  ${f.whoisAsn}")
                appendLine("Purpose    : ${f.purpose}")
                appendLine("Rationale  : ${f.rationale}")
                appendLine("Counters   : hits=${f.hitCount} | blocked=${f.blockedPackets}pkts (${f.blockedBytes}B) | UID rx=${f.uidRxBytes / 1024}KB tx=${f.uidTxBytes / 1024}KB")
                if (f.lastInspectNote.isNotBlank()) appendLine("Inspection : ${f.lastInspectNote}")
                appendLine("Last Seen  : ${timeFmt.format(Date(f.lastSeenMs))}")
            }.trimEnd()

            AlertDialog.Builder(activity)
                .setTitle("${f.appLabel} :${f.remotePort}")
                .setMessage(detail)
                .setPositiveButton("WHOIS :43") { _, _ ->
                    Thread {
                        val w = SenviaNetworkSqlAndWhoisEngine.resolveWhois(activity, f.remoteIp, allowNetworkPort43 = true)
                        SenviaSafeUi.runOnUiIfAlive(activity, "SqlNet#whois") {
                            Toast.makeText(activity, "${w.ipKey}: ${w.orgName} ${w.asn} (${w.source})", Toast.LENGTH_LONG).show()
                            refreshUi()
                        }
                    }.start()
                }
                .setNeutralButton("Allow Port") { _, _ ->
                    val k = SenviaGuardEngine.setExplicitCanonicalPortRule(activity, f.packageName, f.protocol, f.remotePort.coerceIn(1, 65535), true)
                    Toast.makeText(activity, "Allowed $k", Toast.LENGTH_SHORT).show()
                    refreshUi()
                }
                .setNegativeButton("Block Port") { _, _ ->
                    val k = SenviaGuardEngine.setExplicitCanonicalPortRule(activity, f.packageName, f.protocol, f.remotePort.coerceIn(1, 65535), false)
                    Toast.makeText(activity, "Blocked $k", Toast.LENGTH_SHORT).show()
                    refreshUi()
                }
                .show()
        }

        fun runAsyncPoll(deep: Boolean) {
            Toast.makeText(activity, if (deep) "Polling + deep WHOIS…" else "Polling live sockets -> SQLite…", Toast.LENGTH_SHORT).show()
            Thread {
                SenviaNetworkSqlAndWhoisEngine.pollNetworkSnapshotOnce(activity, runOccasionalDeepInspect = deep)
                SenviaSafeUi.runOnUiIfAlive(activity, "SqlNet#poll") { refreshUi() }
            }.start()
        }

        fun showManualWhoisPrompt() {
            val et = EditText(activity).apply {
                hint = "1.1.1.1 or 8.8.8.8"
                setText("1.1.1.1")
            }
            AlertDialog.Builder(activity)
                .setTitle("WHOIS Lookup (Offline CIDR + :43)")
                .setView(et)
                .setPositiveButton("Lookup") { _, _ ->
                    val q = et.text?.toString()?.trim().orEmpty()
                    if (q.isNotEmpty()) {
                        Thread {
                            val w = SenviaNetworkSqlAndWhoisEngine.resolveWhois(activity, q, allowNetworkPort43 = true)
                            SenviaSafeUi.runOnUiIfAlive(activity, "SqlNet#manualWhois") {
                                AlertDialog.Builder(activity)
                                    .setTitle("WHOIS: ${w.ipKey}")
                                    .setMessage("Org: ${w.orgName}\nASN: ${w.asn}\nCIDR: ${w.cidr}\nNetName: ${w.netName}\nCountry: ${w.country}\nSource: ${w.source}\n\n${w.rawExcerpt}")
                                    .setPositiveButton("Close", null)
                                    .show()
                                refreshUi()
                            }
                        }.start()
                    }
                }
                .setNegativeButton("Cancel", null)
                .show()
        }

        refreshUi = {
            summaryTv.text = SenviaNetworkSqlAndWhoisEngine.queryTypeBreakdownSummary(activity)
            actionRow.removeAllViews()
            val curPoll = SenviaNetworkSqlAndWhoisEngine.autoPollIntervalSec(activity)
            actionRow.addView(chip("🔄 Poll Snapshot", false, SenviaUiChrome.PRIMARY_CYAN) { runAsyncPoll(false) })
            actionRow.addView(chip("🔍 Deep + WHOIS", false, SenviaUiChrome.ACCENT_GOLD) { runAsyncPoll(true) })
            actionRow.addView(chip("⏱ Auto: ${if (curPoll == 0) "OFF" else "${curPoll}s"}", curPoll > 0, 0xFF34D399.toInt()) {
                val next = when (curPoll) { 0 -> 20; 20 -> 60; else -> 0 }
                SenviaNetworkSqlAndWhoisEngine.setAutoPollIntervalSec(activity, next)
                refreshUi()
            })
            actionRow.addView(chip("🌐 WHOIS IP", false, SenviaUiChrome.PRIMARY_CYAN) { showManualWhoisPrompt() })
            actionRow.addView(chip("🧹 Prune", false, SenviaUiChrome.BORDER_TEAL) {
                val removed = SenviaNetworkSqlAndWhoisEngine.pruneDatabase(activity)
                Toast.makeText(activity, "Pruned $removed stale row(s)", Toast.LENGTH_SHORT).show()
                refreshUi()
            })
            actionRow.addView(chip("📤 Export JSON", false, 0xFF34D399.toInt()) {
                val json = SenviaNetworkSqlAndWhoisEngine.exportSqlLedgerJson(activity).toString(2)
                val out = File(AndroidWorkspaceStorage(activity).sharedRoot(), "Config/network_sql_intel_export.json")
                runCatching { out.parentFile?.mkdirs(); out.writeText(json, StandardCharsets.UTF_8) }
                Toast.makeText(activity, "Exported ${out.name}", Toast.LENGTH_LONG).show()
            })

            filterRow.removeAllViews()
            val filterChips = listOf(
                "all" to "All",
                "restricted_hazard" to "⚠ Hazard",
                "loopback_ipc" to "🔄 Loopback",
                "lan_cluster_mesh" to "🖧 LAN",
                "dns_resolver" to "🧭 DNS",
                "tls_https" to "🔒 TLS",
                "quic_media" to "⚡ QUIC",
                "cleartext_http" to "🌐 HTTP",
                "ephemeral_other" to "📡 Other",
            )
            for ((k, lbl) in filterChips) {
                filterRow.addView(chip(lbl, activeTypeFilter == k, SenviaUiChrome.ACCENT_GOLD) {
                    activeTypeFilter = k
                    refreshUi()
                })
            }

            sortRow.removeAllViews()
            for ((k, lbl) in listOf("type" to "Sort: By Type", "risk" to "By Risk", "traffic" to "By Traffic", "recent" to "By Recent")) {
                sortRow.addView(chip(lbl, activeSort == k, SenviaUiChrome.PRIMARY_CYAN) {
                    activeSort = k
                    refreshUi()
                })
            }

            listCol.removeAllViews()
            val flows = SenviaNetworkSqlAndWhoisEngine.queryTrackedFlows(activity, activeTypeFilter, activeSort, 60)
            if (flows.isEmpty()) {
                listCol.addView(TextView(activity).apply {
                    typeface = tf; textSize = 10.6f; setTextColor(SenviaUiChrome.MUTED_SLATE)
                    text = "No matching flows in SQLite yet — tap '🔄 Poll Snapshot'."
                    setPadding(dp(6), dp(14), dp(6), dp(14))
                })
            } else {
                for (f in flows) {
                    val accent = when {
                        f.riskScore >= 70 -> Color.parseColor("#EF4444")
                        f.riskScore >= 45 -> SenviaUiChrome.ACCENT_GOLD
                        else -> SenviaUiChrome.PRIMARY_CYAN
                    }
                    listCol.addView(LinearLayout(activity).apply {
                        orientation = LinearLayout.VERTICAL
                        background = SenviaUiChrome.roundedPanel(0xFF0A1F27.toInt(), accent, 9f * d, 1)
                        setPadding(dp(9), dp(7), dp(9), dp(7))
                        layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
                            bottomMargin = dp(5)
                        }
                        addView(TextView(activity).apply {
                            typeface = tf; textSize = 10.4f; setTextColor(accent)
                            text = "${f.trafficType.badge}  •  ${f.appLabel} (${f.protocol} :${f.remotePort})  [R${f.riskScore}]"
                            maxLines = 1; ellipsize = TextUtils.TruncateAt.END
                        })
                        addView(TextView(activity).apply {
                            typeface = tf; textSize = 9.4f; setTextColor(SenviaUiChrome.TEXT_ICE)
                            text = "${f.remoteIp} • ${f.whoisOrg.ifBlank { "Offline/Pending" }} ${f.whoisAsn} • hits=${f.hitCount}${if (f.blockedPackets > 0) " • blk=${f.blockedPackets}" else ""}"
                            maxLines = 1; ellipsize = TextUtils.TruncateAt.END
                        })
                        addView(TextView(activity).apply {
                            typeface = tf; textSize = 9.0f; setTextColor(SenviaUiChrome.MUTED_SLATE)
                            text = f.purpose
                            maxLines = 2; ellipsize = TextUtils.TruncateAt.END
                        })
                        setOnClickListener { showFlowDetailDialog(f) }
                    })
                }
            }

            val pkts = SenviaNetworkSqlAndWhoisEngine.queryRecentPacketInspections(activity, 8)
            if (pkts.isNotEmpty()) {
                listCol.addView(TextView(activity).apply {
                    typeface = tf; textSize = 10.0f; setTextColor(SenviaUiChrome.ACCENT_GOLD)
                    text = "Recent Occasional Packet Inspections (${pkts.size}):"
                    setPadding(dp(2), dp(8), dp(2), dp(3))
                })
                for (p in pkts) {
                    listCol.addView(TextView(activity).apply {
                        typeface = tf; textSize = 9.0f; setTextColor(SenviaUiChrome.TEXT_ICE)
                        text = "• [${timeFmt.format(Date(p.tsMs))}] ${p.protocol} ${p.dstEp} (${p.pktLen}B) ${p.flagsOrHint} | ${p.payloadHint}"
                        setPadding(dp(4), dp(2), dp(4), dp(2))
                    })
                }
            }
        }

        refreshUi()
        dialogRef = AlertDialog.Builder(activity)
            .setTitle("🗄 SQLite Network Tracker & WHOIS")
            .setView(outer)
            .setNegativeButton("Close") { dI, _ -> dI.dismiss() }
            .create()
        dialogRef?.show()
        runAsyncPoll(false)
    }
}
