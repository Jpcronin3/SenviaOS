package com.senvia.workspace.audio

import android.content.Context
import android.graphics.Typeface
import android.view.Gravity
import android.widget.Button
import android.widget.LinearLayout
import com.senvia.workspace.ui.SenviaUiChrome

/**
 * Shared Chrome builders for Engine Ear / SenviaAudioActivity panels (Section 22).
 */
object AudioPanelChrome {
    fun cardPanel(context: Context): LinearLayout =
        LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            background = SenviaUiChrome.roundedPanel(SenviaUiChrome.CARD_TOP, SenviaUiChrome.BORDER_TEAL, 20f, 1)
            setPadding(16, 14, 16, 16)
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT,
            ).apply { bottomMargin = 6 }
        }

    fun transportBtn(context: Context, label: String, tf: Typeface, highlight: Boolean = false, onClick: () -> Unit): Button =
        Button(context).apply {
            text = label
            typeface = tf
            textSize = 11f
            isAllCaps = false
            minHeight = 0; minimumHeight = 0; minWidth = 0; minimumWidth = 0
            setPadding(22, 12, 22, 12)
            background = SenviaUiChrome.roundedPanel(
                if (highlight) 0xFF194B53.toInt() else 0xFF0B1F24.toInt(),
                if (highlight) SenviaUiChrome.ACCENT_GOLD else SenviaUiChrome.PRIMARY_CYAN,
                15f,
                if (highlight) 2 else 1,
            )
            setTextColor(if (highlight) SenviaUiChrome.ACCENT_GOLD else SenviaUiChrome.TEXT_ICE)
            layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f).apply {
                setMargins(4, 0, 4, 0)
            }
            setOnClickListener { onClick() }
        }

    fun smallPill(
        context: Context,
        label: String,
        borderCol: Int,
        selected: Boolean,
        tf: Typeface,
        onClick: () -> Unit,
    ): Button =
        Button(context).apply {
            text = label
            typeface = tf
            textSize = 10.2f
            isAllCaps = false
            minHeight = 0; minimumHeight = 0; minWidth = 0; minimumWidth = 0
            setPadding(14, 8, 14, 8)
            background = SenviaUiChrome.roundedPanel(
                if (selected) 0xFF194B53.toInt() else 0xFF0A1A1E.toInt(),
                borderCol,
                14f,
                if (selected) 2 else 1,
            )
            setTextColor(if (selected) SenviaUiChrome.ACCENT_GOLD else SenviaUiChrome.TEXT_ICE)
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.WRAP_CONTENT,
                LinearLayout.LayoutParams.WRAP_CONTENT,
            ).apply { setMargins(3, 0, 3, 0) }
            setOnClickListener { onClick() }
        }
}
