package com.senvia.workspace.firewall

import android.content.Context
import android.graphics.Color
import android.view.Gravity
import android.view.ViewGroup
import android.widget.LinearLayout
import android.widget.TextView

/** G7: optional read-only diagnostic panel; does not replace existing Guard UI. */
class SenviaGuardDashboardV3(context: Context) : LinearLayout(context) {
    private val heading = TextView(context)
    private val details = TextView(context)
    init {
        orientation = VERTICAL
        gravity = Gravity.CENTER_VERTICAL
        setPadding(20, 16, 20, 16)
        setBackgroundColor(0xFF06151B.toInt())
        heading.text = "SENVIA GUARD / VERIFICATION"
        heading.setTextColor(0xFF67E8F9.toInt())
        heading.textSize = 16f
        details.setTextColor(Color.WHITE)
        details.textSize = 12f
        addView(heading, LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT))
        addView(details, LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT))
        refresh()
    }
    fun refresh() {
        val records = SenviaGuardEnforcementEvidenceV3.snapshot()
        val confirmed = records.count { it.state == SenviaGuardEnforcementEvidenceV3.State.APPLIED_CONFIRMED }
        val requested = records.count { it.state == SenviaGuardEnforcementEvidenceV3.State.APPLY_REQUESTED }
        details.text = "Evidence records: ${records.size}\nConfirmed by reporting backend: $confirmed\n" +
            "Apply requests awaiting confirmation: $requested\n" +
            "Note: no VPN enforcement is inferred from policy rules or passive socket scans."
    }
}
