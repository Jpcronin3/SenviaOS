package com.senvia.workspace.firewall

import android.content.Context
import android.graphics.Color
import android.view.Gravity
import android.view.ViewGroup
import android.widget.Button
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import android.widget.Toast

/** Optional grouped navigation console. Add to a Guard screen when ready.
 * It reads existing Guard APIs but does not claim that a policy is enforced.
 */
class SenviaGuardGroupedConsoleV3(context: Context) : ScrollView(context) {
    private val column = LinearLayout(context).apply {
        orientation = LinearLayout.VERTICAL
        setPadding(16, 12, 16, 16)
        setBackgroundColor(0xFF06151B.toInt())
    }
    private val sections = linkedMapOf<String, LinearLayout>()
    private val open = mutableSetOf("Overview")
    init {
        isFillViewport = true
        addView(column, LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT))
        section("Overview", "Status, pending approvals and evidence") { body ->
            action(body, "Refresh overview") { refreshOverview() }
            action(body, "Review pending requests") { showPending() }
        }
        section("Rules & approvals", "G3: saved rules, import and export") { body ->
            action(body, "Rule count") { message("Saved port rules: ${SenviaGuardEngine.rememberedRuleCount(context)}") }
            action(body, "Export rules and connections") {
                val (json, csv) = SenviaGuardEngine.exportNetworkRulesAndList(context)
                message("Export targets: ${json.name}, ${csv.name}. Verify the Guard activity log for write results.")
            }
            action(body, "Inspect pending approvals") { showPending() }
        }
        section("Connections & enforcement", "G4: observations are not proof of blocking") { body ->
            action(body, "Inspect connection snapshot") {
                val rows = SenviaGuardEngine.scanLiveAndRetainedConnections(context)
                val active = rows.count { it.status == "LIVE_ACTIVE" }
                val restricted = rows.count { it.status == "RESTRICTED" }
                message("Snapshot: ${rows.size} entries; $active labeled live, $restricted labeled restricted. These are not confirmed packet drops.")
            }
            action(body, "Review enforcement evidence") {
                val records = SenviaGuardEnforcementEvidenceV3.snapshot()
                val confirmed = records.count { it.state == SenviaGuardEnforcementEvidenceV3.State.APPLIED_CONFIRMED }
                message("Evidence records: ${records.size}; backend-reported confirmations: $confirmed. No confirmation is inferred from a rule alone.")
            }
        }
        section("Security diagnostics", "Audits, network tests and integrity") { body ->
            action(body, "Run network test") {
                SenviaGuardEngine.runNetworkSocketTestAsync(context) { message(it) }
                message("Network test requested")
            }
            action(body, "Run integrity scan") {
                SenviaGuardEngine.runGuardIntegrityScanAsync(context) { message(it.summary) }
                message("Integrity scan requested")
            }
        }
        section("Advanced & development", "Endpoint diagnostics and local development") { body ->
            action(body, "Local endpoint diagnostic") {
                message(SenviaGuardEngine.diagnoseEndpointAndPortRule(context, "127.0.0.1:8088"))
            }
            action(body, "Show current posture") { message("Configured posture: ${SenviaGuardEngine.activePosture.badge}. Enforcement must be verified separately.") }
        }
        refreshOverview()
    }
    private fun section(name: String, subtitle: String, populate: (LinearLayout) -> Unit) {
        val header = Button(context).apply {
            isAllCaps = false; textSize = 14f
            setTextColor(0xFF99F6E4.toInt())
            setBackgroundColor(0xFF12313B.toInt())
            text = "$name  |  $subtitle"
        }
        val body = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(8, 8, 8, 12)
            visibility = if (name in open) VISIBLE else GONE
        }
        populate(body)
        header.setOnClickListener {
            if (!open.add(name)) open.remove(name)
            body.visibility = if (name in open) VISIBLE else GONE
        }
        column.addView(header, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply { bottomMargin = 4 })
        column.addView(body)
        sections[name] = body
    }
    private fun action(parent: LinearLayout, label: String, click: () -> Unit) {
        parent.addView(Button(context).apply {
            text = label; isAllCaps = false; textSize = 12f
            setTextColor(Color.WHITE); setBackgroundColor(0xFF174251.toInt())
            setOnClickListener { click() }
        }, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply { bottomMargin = 5 })
    }
    private fun message(text: String) {
        val tv = TextView(context).apply {
            setTextColor(Color.WHITE); textSize = 12f; this.text = text.take(3000)
            setPadding(10, 8, 10, 12)
        }
        val overview = sections["Overview"] ?: return
        if (overview.childCount > 2) overview.removeViewAt(2)
        overview.addView(tv)
    }
    private fun refreshOverview() {
        val count = SenviaGuardEngine.listPendingAlerts(context).size
        val evidence = SenviaGuardEnforcementEvidenceV3.snapshot().size
        message("Pending approvals: $count | Evidence records: $evidence\nPolicy and observation do not prove active VPN enforcement.")
    }
    private fun showPending() {
        val pending = SenviaGuardEngine.listPendingAlerts(context)
        message(if (pending.isEmpty()) "No pending requests reported." else pending.take(12).joinToString("\n") {
            "${it.shortAppName}: ${it.protocol}:${it.port} | ${it.reason}"
        })
    }
}
