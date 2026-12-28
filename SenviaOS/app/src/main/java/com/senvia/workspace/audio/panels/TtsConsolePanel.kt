package com.senvia.workspace.audio

import android.app.Activity
import android.app.AlertDialog
import android.graphics.Color
import android.graphics.Typeface
import android.view.Gravity
import android.view.View
import android.widget.Button
import android.widget.EditText
import android.widget.HorizontalScrollView
import android.widget.LinearLayout
import android.widget.SeekBar
import android.widget.TextView
import android.widget.Toast
import com.senvia.workspace.config.SenviaLocaleManager
import com.senvia.workspace.config.SenviaPreferences
import com.senvia.workspace.ui.SenviaUiChrome
import java.util.Locale
import kotlin.math.roundToInt

/**
 * Extracted Multi-Language Google TTS Console & 3-Column Voice Modulator panel builder (Section 22).
 */
class TtsConsolePanelHandles(
    val card: LinearLayout,
    val modulatorView: ConsoleVoiceModulatorView,
    val engineSummaryTv: TextView,
    val genderRow: LinearLayout,
    val ttsInput: EditText,
    val speakBtn: Button,
)

object TtsConsolePanel {
    fun build(
        activity: Activity,
        tf: Typeface,
        previousPhrase: String,
        onVoiceChanged: () -> Unit,
    ): TtsConsolePanelHandles = with(activity) {
        SenviaSystemTts.init(this)
        val activeLang = SenviaLocaleManager.activeLanguageSpec(this)
        val curGender = SenviaPreferences.ttsVoiceGender(this)
        val isMale = curGender == SenviaPreferences.TTS_GENDER_MALE
        val ttsCard = AudioPanelChrome.cardPanel(this)

        val modulator = ConsoleVoiceModulatorView(this).apply {
            setModulatorPalette(if (curGender == SenviaPreferences.TTS_GENDER_FEMALE) "DRY_TACTICAL" else "CONSOLE_BARITONE")
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                196,
            ).apply { bottomMargin = 8 }
        }
        ttsCard.addView(modulator)

        val ttsSumTv = TextView(this).apply {
            typeface = tf
            textSize = 10.5f
            setTextColor(SenviaUiChrome.PRIMARY_CYAN)
            setPadding(4, 0, 4, 6)
            text = "ACTIVE ENGINE: ${SenviaSystemTts.activeVoiceSummary}"
        }
        ttsCard.addView(ttsSumTv)

        val genderScroll = HorizontalScrollView(this).apply { isHorizontalScrollBarEnabled = false }
        val genderRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(0, 2, 0, 6)
        }
        populateTtsGenderRow(this, genderRow, tf, onVoiceChanged)
        genderScroll.addView(genderRow)
        ttsCard.addView(genderScroll)

        val curPitch = SenviaPreferences.ttsGooglePitch(this)
        val pitchLbl = TextView(this).apply {
            typeface = tf
            textSize = 10.5f
            setTextColor(SenviaUiChrome.PRIMARY_CYAN)
            setPadding(4, 6, 4, 2)
            text = String.format(Locale.US, "Voice Pitch Multiplier: %.2fx  (0.65x deep .. 1.45x bright)", curPitch)
        }
        ttsCard.addView(pitchLbl)
        ttsCard.addView(
            SeekBar(this).apply {
                max = 80
                progress = ((curPitch - 0.65f) * 100f).roundToInt().coerceIn(0, 80)
                setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
                    override fun onProgressChanged(sb: SeekBar?, p: Int, fromUser: Boolean) {
                        val mult = 0.65f + (p / 100f)
                        pitchLbl.text = String.format(Locale.US, "Voice Pitch Multiplier: %.2fx  (0.65x deep .. 1.45x bright)", mult)
                        if (fromUser) SenviaPreferences.setTtsGooglePitch(activity, mult)
                    }
                    override fun onStartTrackingTouch(sb: SeekBar?) = Unit
                    override fun onStopTrackingTouch(sb: SeekBar?) = Unit
                })
            }
        )

        val curSpd = SenviaPreferences.ttsCadenceSpeed(this)
        val spdLbl = TextView(this).apply {
            typeface = tf
            textSize = 10.5f
            setTextColor(SenviaUiChrome.ACCENT_GOLD)
            setPadding(4, 6, 4, 2)
            text = String.format(Locale.US, "Speech Rate: %.2fx  (Google Speech Services)", curSpd)
        }
        ttsCard.addView(spdLbl)
        ttsCard.addView(
            SeekBar(this).apply {
                max = 60
                progress = ((curSpd - 0.75f) * 100f).toInt().coerceIn(0, 60)
                setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
                    override fun onProgressChanged(sb: SeekBar?, p: Int, fromUser: Boolean) {
                        val sp = 0.75f + (p / 100f)
                        spdLbl.text = String.format(Locale.US, "Speech Rate: %.2fx  (Google Speech Services)", sp)
                        if (fromUser) SenviaPreferences.setTtsCadenceSpeed(activity, sp)
                    }
                    override fun onStartTrackingTouch(sb: SeekBar?) = Unit
                    override fun onStopTrackingTouch(sb: SeekBar?) = Unit
                })
            }
        )

        val defaultSamples = SenviaLocaleManager.ALL_LANGUAGES.map { it.sampleConsolePhrase }.toSet()
        val initialPhrase = if (previousPhrase.isBlank() || previousPhrase in defaultSamples) {
            activeLang.sampleConsolePhrase
        } else {
            previousPhrase
        }

        val inputBox = EditText(this).apply {
            typeface = tf
            textSize = 12.5f
            setTextColor(SenviaUiChrome.TEXT_ICE)
            setHintTextColor(SenviaUiChrome.MUTED_SLATE)
            this.setTextDirection(if (activeLang.isRtl) View.TEXT_DIRECTION_RTL else View.TEXT_DIRECTION_LTR)
            setText(initialPhrase)
            background = SenviaUiChrome.roundedPanel(0xFF061316.toInt(), SenviaUiChrome.BORDER_TEAL, 16f, 1)
            setPadding(18, 14, 18, 14)
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT,
            ).apply { topMargin = 8 }
        }

        val samplePhraseScroll = HorizontalScrollView(this).apply { isHorizontalScrollBarEnabled = false }
        val samplePhraseRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            setPadding(0, 6, 0, 2)
        }
        for ((chipLbl, sampleTxt) in listOf(
            "Console Check" to activeLang.sampleConsolePhrase,
            "Telemetry" to activeLang.sampleTelemetryPhrase,
            "Mechanic Cue" to activeLang.sampleMechanicPhrase,
        )) {
            samplePhraseRow.addView(AudioPanelChrome.smallPill(this, chipLbl, SenviaUiChrome.PRIMARY_CYAN, false, tf) {
                val curSpec = SenviaLocaleManager.activeLanguageSpec(activity)
                val dynamicSample = when (chipLbl) {
                    "Telemetry" -> curSpec.sampleTelemetryPhrase
                    "Mechanic Cue" -> curSpec.sampleMechanicPhrase
                    else -> curSpec.sampleConsolePhrase
                }
                inputBox.setTextDirection(if (curSpec.isRtl) View.TEXT_DIRECTION_RTL else View.TEXT_DIRECTION_LTR)
                inputBox.setText(dynamicSample)
                SenviaSystemTts.speak(activity, dynamicSample, urgentFlush = true, forceSpeakEvenIfSystemMuted = true)
            })
        }
        samplePhraseScroll.addView(samplePhraseRow)
        ttsCard.addView(samplePhraseScroll)
        ttsCard.addView(inputBox)

        val speakRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(0, 10, 0, 0)
        }
        val speakBtnView = Button(this).apply {
            text = "Speak (Google ${if (isMale) "Male" else "Female"} • ${activeLang.bcp47Tag})"
            typeface = tf
            textSize = 11f
            isAllCaps = false
            background = SenviaUiChrome.roundedPanel(0xFF16363D.toInt(), SenviaUiChrome.ACCENT_GOLD, 16f, 1)
            setTextColor(SenviaUiChrome.ACCENT_GOLD)
            setPadding(14, 13, 14, 13)
            layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1.2f).apply { rightMargin = 5 }
            setOnClickListener {
                val curSpec = SenviaLocaleManager.activeLanguageSpec(activity)
                val phrase = inputBox.text?.toString().orEmpty().ifBlank { curSpec.ttsReadyGreeting }
                SenviaSystemTts.speak(activity, phrase, urgentFlush = true, forceSpeakEvenIfSystemMuted = true)
            }
        }
        speakRow.addView(speakBtnView)
        speakRow.addView(
            Button(this).apply {
                text = "Stop"
                typeface = tf
                textSize = 11f
                isAllCaps = false
                background = SenviaUiChrome.roundedPanel(0xFF231114.toInt(), Color.parseColor("#EF4444"), 16f, 1)
                setTextColor(Color.parseColor("#FCA5A5"))
                setPadding(12, 13, 12, 13)
                layoutParams = LinearLayout.LayoutParams(LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT).apply { rightMargin = 5 }
                setOnClickListener {
                    SenviaSystemTts.stop()
                }
            }
        )
        speakRow.addView(
            Button(this).apply {
                text = "Save WAV"
                typeface = tf
                textSize = 10.5f
                isAllCaps = false
                background = SenviaUiChrome.roundedPanel(0xFF0E252B.toInt(), SenviaUiChrome.PRIMARY_CYAN, 16f, 1)
                setTextColor(SenviaUiChrome.PRIMARY_CYAN)
                setPadding(12, 13, 12, 13)
                layoutParams = LinearLayout.LayoutParams(LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT)
                setOnClickListener {
                    val curSpec = SenviaLocaleManager.activeLanguageSpec(activity)
                    val phrase = inputBox.text?.toString().orEmpty().ifBlank { curSpec.ttsReadyGreeting }
                    SenviaSystemTts.exportGoogleTtsWav(activity, phrase) { savedFile ->
                        Toast.makeText(
                            activity,
                            if (savedFile != null) "Saved ${savedFile.name} to Senvia/Media/Audio" else "Google TTS initializing — try Save WAV again",
                            Toast.LENGTH_LONG,
                        ).show()
                    }
                }
            }
        )
        ttsCard.addView(speakRow)

        TtsConsolePanelHandles(
            card = ttsCard,
            modulatorView = modulator,
            engineSummaryTv = ttsSumTv,
            genderRow = genderRow,
            ttsInput = inputBox,
            speakBtn = speakBtnView,
        )
    }

    fun populateTtsGenderRow(
        activity: Activity,
        row: LinearLayout,
        tf: Typeface,
        onVoiceChanged: () -> Unit,
    ) {
        row.removeAllViews()
        val activeLang = SenviaLocaleManager.activeLanguageSpec(activity)
        val isMale = SenviaPreferences.ttsVoiceGender(activity) == SenviaPreferences.TTS_GENDER_MALE

        row.addView(AudioPanelChrome.smallPill(activity, "Lang: ${activeLang.nativeName}", SenviaUiChrome.PRIMARY_CYAN, true, tf) {
            SenviaLocaleManager.showLanguagePickerDialog(activity) { chosen ->
                SenviaSystemTts.init(activity, forceRebind = false)
                onVoiceChanged()
            }
        })
        row.addView(AudioPanelChrome.smallPill(activity, "Google Male Voice", if (isMale) SenviaUiChrome.ACCENT_GOLD else SenviaUiChrome.BORDER_TEAL, isMale, tf) {
            SenviaPreferences.setTtsVoiceGender(activity, SenviaPreferences.TTS_GENDER_MALE)
            SenviaPreferences.setTtsEngineMode(activity, SenviaPreferences.TTS_ENGINE_GOOGLE)
            SenviaSystemTts.init(activity, forceRebind = false)
            onVoiceChanged()
        })
        row.addView(AudioPanelChrome.smallPill(activity, "Google Female Voice", if (!isMale) SenviaUiChrome.PRIMARY_CYAN else SenviaUiChrome.BORDER_TEAL, !isMale, tf) {
            SenviaPreferences.setTtsVoiceGender(activity, SenviaPreferences.TTS_GENDER_FEMALE)
            SenviaPreferences.setTtsEngineMode(activity, SenviaPreferences.TTS_ENGINE_GOOGLE)
            SenviaSystemTts.init(activity, forceRebind = false)
            onVoiceChanged()
        })
        row.addView(AudioPanelChrome.smallPill(activity, "Pick Voice Pack...", SenviaUiChrome.BORDER_TEAL, false, tf) {
            val langVoices = SenviaSystemTts.listInstalledVoicesForActiveLanguage(activity)
            val voices = langVoices.ifEmpty { SenviaSystemTts.listAllInstalledVoices(activity) }
            if (voices.isEmpty()) {
                Toast.makeText(activity, "Google TTS voices initializing — tap again in a moment", Toast.LENGTH_SHORT).show()
            } else {
                val scopeNote = if (langVoices.isNotEmpty()) activeLang.nativeName else "All Installed"
                val labels = (listOf("Auto Best ${SenviaPreferences.ttsVoiceGender(activity)} Voice (${activeLang.bcp47Tag})") +
                    voices.map { v -> "[${v.genderTag}] ${v.name} (${v.localeTag}${if (v.offline) " • Offline" else " • Net"})" }).toTypedArray()
                AlertDialog.Builder(activity)
                    .setTitle("Google TTS Voices ($scopeNote)")
                    .setItems(labels) { _, which ->
                        if (which == 0) {
                            SenviaPreferences.setTtsExplicitVoiceName(activity, "")
                        } else {
                            val v = voices[which - 1]
                            if (v.genderTag == SenviaPreferences.TTS_GENDER_FEMALE || v.genderTag == SenviaPreferences.TTS_GENDER_MALE) {
                                SenviaPreferences.setTtsVoiceGender(activity, v.genderTag)
                            }
                            SenviaPreferences.setTtsExplicitVoiceName(activity, v.name)
                        }
                        onVoiceChanged()
                    }
                    .setNegativeButton("Close", null)
                    .show()
            }
        })
    }
}
