package com.senvia.workspace.keypad

import android.Manifest
import android.app.Activity
import android.app.AlertDialog
import android.app.role.RoleManager
import android.content.ContentProviderOperation
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.Color
import android.graphics.Typeface
import android.media.AudioManager
import android.media.ToneGenerator
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.provider.CallLog
import android.provider.ContactsContract
import android.provider.Telephony
import android.telecom.Call
import android.telecom.TelecomManager
import android.telephony.SmsManager
import android.text.Editable
import android.text.TextWatcher
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.Button
import android.widget.EditText
import android.widget.HorizontalScrollView
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import android.widget.Toast
import com.senvia.workspace.audio.EngineEarBridge
import com.senvia.workspace.config.SenviaPreferences
import com.senvia.workspace.core.SenviaWorkspaceRoot
import com.senvia.workspace.log.SenviaActivityLog
import com.senvia.workspace.terminal.SenviaTerminalActivity
import com.senvia.workspace.ui.SenviaDialerAndRolesConciergeOverlay
import com.senvia.workspace.ui.SenviaPreferredAppsAndPermissionsManager
import com.senvia.workspace.ui.SenviaSafeUi
import com.senvia.workspace.ui.SenviaTwoLayerToolboxPopup
import com.senvia.workspace.ui.SenviaUiChrome
import com.senvia.workspace.ui.SenviaWrapFlowLayout
import com.senvia.workspace.ui.WorkspaceNavBar
import com.senvia.workspace.webui.SenviaLlmBridge
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import org.json.JSONArray
import org.json.JSONObject

class SenviaKeypadActivity : Activity() {

    enum class DisplaySection(val label: String) {
        COMPOSE("DIAL / SMS"),
        CONTACTS("CONTACTS"),
        MESSAGES("MESSAGES"),
        RECENTS("RECENTS"),
    }

    private data class ContactHit(val name: String, val number: String, val t9Name: String)
    private data class SmsEntry(
        val address: String,
        val contactName: String,
        val body: String,
        val dateMs: Long,
        val incoming: Boolean,
    )

    private val uiHandler = Handler(Looper.getMainLooper())
    private var inputMode = KeypadAlphabetEngine.InputMode.DIAL_123
    private var activeSection = DisplaySection.COMPOSE
    private var caseState = KeypadAlphabetEngine.CaseState.SENTENCE

    private val dialDigits = StringBuilder()
    private val committedText = StringBuilder()
    private var multiTapKey: Char = '\u0000'
    private var multiTapIndex: Int = 0
    private var multiTapLastMs: Long = 0L
    private val t9DigitBuffer = StringBuilder()

    private val threadOrRecents = ArrayList<String>()
    private val cachedContacts = ArrayList<ContactHit>()
    private val cachedSmsEntries = ArrayList<SmsEntry>()
    private var contactSearchFilter: String = ""
    private var selectedConversationAddress: String = ""

    private var pendingCallNumber: String? = null
    private var pendingSmsPair: Pair<String, String>? = null
    private var toneGen: ToneGenerator? = null

    private lateinit var inCallBanner: LinearLayout
    private lateinit var inCallStatusText: TextView
    private lateinit var recipientInput: EditText
    private lateinit var touchSmsInput: EditText
    private lateinit var composeView: TextView
    private lateinit var candidateRow: LinearLayout
    private lateinit var displayBodyCol: LinearLayout
    private lateinit var modeBadge: TextView

    private val commitTimer = Runnable {
        flushPendingMultiTap()
        refreshDisplay()
    }

    private val callListener = SenviaInCallService.CallStateListener {
        refreshInCallBanner()
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        KeypadAlphabetEngine.ensureLoaded(this)
        SenviaUiChrome.applyImmersiveSystemBars(this)
        toneGen = runCatching { ToneGenerator(AudioManager.STREAM_DTMF, 75) }.getOrNull()

        handleIncomingDialIntent(intent)
        renderUi()
        loadContactsSmsAndCallLogAsync()
    }

    override fun onNewIntent(intent: Intent?) {
        super.onNewIntent(intent)
        setIntent(intent)
        handleIncomingDialIntent(intent)
        renderUi()
        loadContactsSmsAndCallLogAsync()
    }

    override fun onResume() {
        super.onResume()
        SenviaInCallService.addListener(callListener)
        refreshInCallBanner()
        loadContactsSmsAndCallLogAsync()
    }

    override fun onPause() {
        KeypadAlphabetEngine.saveState(this)
        SenviaInCallService.removeListener(callListener)
        super.onPause()
    }

    override fun onDestroy() {
        runCatching { toneGen?.release() }
        toneGen = null
        super.onDestroy()
    }

    private fun handleIncomingDialIntent(src: Intent?) {
        if (src == null) return
        val startSms = src.getBooleanExtra(EXTRA_START_SMS_MODE, false) ||
            src.action == Intent.ACTION_SENDTO
        if (src.getBooleanExtra(EXTRA_FORCE_DIALER, false) && !startSms) {
            inputMode = KeypadAlphabetEngine.InputMode.DIAL_123
            activeSection = DisplaySection.COMPOSE
        }

        val initPhone = src.getStringExtra(EXTRA_INITIAL_PHONE)?.trim()
            ?.ifEmpty { src.getStringExtra("address")?.trim() }
            .orEmpty()
        if (initPhone.isNotEmpty()) {
            dialDigits.clear()
            dialDigits.append(initPhone)
            selectedConversationAddress = initPhone
            if (::recipientInput.isInitialized) {
                recipientInput.setText(initPhone)
            }
        }

        val initSms = src.getStringExtra(EXTRA_INITIAL_SMS_BODY)?.trim()
            ?.ifEmpty { src.getStringExtra("sms_body")?.trim() }
            ?.ifEmpty { src.getStringExtra(Intent.EXTRA_TEXT)?.trim() }
            .orEmpty()

        val dataUri = src.data
        if (dataUri != null) {
            val scheme = dataUri.scheme?.lowercase(Locale.US).orEmpty()
            val ssp = Uri.decode(dataUri.schemeSpecificPart.orEmpty()).substringBefore('?').trim()
            if (scheme in setOf("sms", "smsto", "mms", "mmsto")) {
                if (ssp.isNotEmpty()) {
                    dialDigits.clear()
                    dialDigits.append(ssp)
                    selectedConversationAddress = ssp
                }
                inputMode = KeypadAlphabetEngine.InputMode.T9_PREDICT
                activeSection = DisplaySection.MESSAGES
            } else if (scheme == "tel" && !startSms) {
                if (ssp.isNotEmpty()) {
                    inputMode = KeypadAlphabetEngine.InputMode.DIAL_123
                    activeSection = DisplaySection.COMPOSE
                    dialDigits.clear()
                    dialDigits.append(ssp)
                }
            }
        }

        if (startSms || initSms.isNotEmpty()) {
            if (inputMode == KeypadAlphabetEngine.InputMode.DIAL_123) {
                inputMode = KeypadAlphabetEngine.InputMode.T9_PREDICT
            }
            activeSection = DisplaySection.MESSAGES
            if (initSms.isNotEmpty()) {
                committedText.clear()
                committedText.append(initSms)
            }
        }
    }

    private fun missingPhoneSmsPermissions(): List<String> = listOf(
        Manifest.permission.READ_CONTACTS,
        Manifest.permission.WRITE_CONTACTS,
        Manifest.permission.READ_SMS,
        Manifest.permission.RECEIVE_SMS,
        Manifest.permission.SEND_SMS,
        Manifest.permission.READ_CALL_LOG,
        Manifest.permission.CALL_PHONE,
        Manifest.permission.READ_PHONE_STATE,
    ).filter { checkSelfPermission(it) != PackageManager.PERMISSION_GRANTED }

    private fun renderUi() {
        val tf = SenviaPreferences.activeTypeface(this)
        val isDialer = inputMode == KeypadAlphabetEngine.InputMode.DIAL_123 && activeSection == DisplaySection.COMPOSE

        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setBackgroundColor(SenviaUiChrome.BG_ABYSS)
            setPadding(16, 28, 16, 12)
        }
        root.addView(WorkspaceNavBar.create(this, activeTab = "keypad"))

        // Live In-Call Banner
        inCallBanner = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            visibility = View.GONE
            background = SenviaUiChrome.roundedPanel(0xFF14352A.toInt(), 0xFF22C55E.toInt(), 18f, 2)
            setPadding(14, 10, 14, 10)
            layoutParams = LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT).apply {
                topMargin = 8
            }
        }
        inCallStatusText = TextView(this).apply {
            typeface = tf; textSize = 12.5f; setTextColor(SenviaUiChrome.TEXT_ICE); text = "ACTIVE CALL"
        }
        inCallBanner.addView(inCallStatusText)

        val callCtlRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL; setPadding(0, 8, 0, 0)
        }
        callCtlRow.addView(colorActionPill("ANSWER", 0xFF166534.toInt(), 0xFF22C55E.toInt(), tf) {
            SenviaInCallService.answerRingingCall(this); refreshInCallBanner()
        })
        callCtlRow.addView(colorActionPill("HANG UP", 0xFF7F1D1D.toInt(), 0xFFEF4444.toInt(), tf) {
            SenviaInCallService.hangUpCall(this); refreshInCallBanner()
        })
        callCtlRow.addView(smallPill("SPEAKER", SenviaInCallService.speakerOn, tf) {
            val on = SenviaInCallService.toggleSpeakerphone(this)
            Toast.makeText(this, if (on) "Speakerphone ON" else "Earpiece Audio", Toast.LENGTH_SHORT).show()
            renderUi()
        })
        callCtlRow.addView(smallPill("MUTE", SenviaInCallService.micMuted, tf) {
            val muted = SenviaInCallService.toggleMicMute(this)
            Toast.makeText(this, if (muted) "Mic Muted" else "Mic Unmuted", Toast.LENGTH_SHORT).show()
            renderUi()
        })
        inCallBanner.addView(callCtlRow)
        root.addView(inCallBanner)

        // Row 1: 100%-Visible Section Hub + Inline Mode Badge + 🧰 Tools ▾ (Zero Stacked Redundant Strip)
        val hubRow = SenviaWrapFlowLayout(this, 5f, 5f).apply {
            setPadding(0, 6, 0, 4)
        }
        for (sec in DisplaySection.values()) {
            hubRow.addView(smallPill(sec.label, activeSection == sec, tf) {
                flushAllPending()
                activeSection = sec
                if (sec == DisplaySection.MESSAGES && inputMode == KeypadAlphabetEngine.InputMode.DIAL_123) {
                    inputMode = KeypadAlphabetEngine.InputMode.T9_PREDICT
                }
                requestDialerPermissionsIfNeeded()
                loadContactsSmsAndCallLogAsync()
                renderUi()
            })
        }
        val modeOptions = listOf(
            KeypadAlphabetEngine.InputMode.DIAL_123,
            KeypadAlphabetEngine.InputMode.ABC_MULTITAP,
            KeypadAlphabetEngine.InputMode.T9_PREDICT,
        )
        hubRow.addView(smallPill("⌨ ${inputMode.label}", true, tf) {
            flushAllPending()
            val nextIdx = (modeOptions.indexOf(inputMode) + 1).mod(modeOptions.size)
            inputMode = modeOptions[nextIdx]
            if (inputMode == KeypadAlphabetEngine.InputMode.DIAL_123 && activeSection == DisplaySection.MESSAGES) {
                activeSection = DisplaySection.COMPOSE
            }
            renderUi()
        })
        modeBadge = TextView(this).apply {
            typeface = tf; textSize = 9.8f; setTextColor(SenviaUiChrome.ACCENT_GOLD)
            setPadding(8, 4, 6, 4)
            text = if (inputMode == KeypadAlphabetEngine.InputMode.DIAL_123) "123 DIAL" else "SMS (${caseState.label})"
        }
        val keypadToolboxBtn = colorActionPill("⚙ Options ▾", 0xFF163D46.toInt(), SenviaUiChrome.ACCENT_GOLD, tf) {}
        keypadToolboxBtn.setOnClickListener { anchorView ->
            SenviaTwoLayerToolboxPopup.show(
                context = this,
                anchor = anchorView,
                title = "PHONE & SMS // OPTIONS",
                categories = listOf(
                    SenviaTwoLayerToolboxPopup.ToolboxCategory(
                        title = "Keypad Input & Contacts",
                        accentArgb = SenviaUiChrome.ACCENT_GOLD,
                        items = modeOptions.map { m ->
                            SenviaTwoLayerToolboxPopup.ToolboxItem(
                                labelProvider = { m.label },
                                activeProvider = { inputMode == m },
                                accentArgb = SenviaUiChrome.ACCENT_GOLD,
                                closeOnSelect = true,
                            ) {
                                flushAllPending()
                                inputMode = m
                                if (m == KeypadAlphabetEngine.InputMode.DIAL_123 && activeSection == DisplaySection.MESSAGES) {
                                    activeSection = DisplaySection.COMPOSE
                                }
                                renderUi()
                            }
                        } + listOf(
                            SenviaTwoLayerToolboxPopup.ToolboxItem(
                                labelProvider = { "+ Add New Contact" },
                                accentArgb = SenviaUiChrome.PRIMARY_CYAN,
                                closeOnSelect = true,
                            ) { showAddContactDialog() },
                        ),
                    ),
                    SenviaTwoLayerToolboxPopup.ToolboxCategory(
                        title = "Roles & Permissions",
                        accentArgb = SenviaUiChrome.BORDER_TEAL,
                        items = listOf(
                            SenviaTwoLayerToolboxPopup.ToolboxItem(
                                labelProvider = { "❓ Intro & Default Roles Concierge" },
                                accentArgb = SenviaUiChrome.ACCENT_GOLD,
                                closeOnSelect = true,
                            ) { SenviaDialerAndRolesConciergeOverlay.open(this) { renderUi() } },
                            SenviaTwoLayerToolboxPopup.ToolboxItem(
                                labelProvider = { "🏠 Request Preferred Home Role" },
                                activeProvider = { SenviaPreferredAppsAndPermissionsManager.isDefaultHomeApp(this) },
                                accentArgb = SenviaUiChrome.PRIMARY_CYAN,
                                closeOnSelect = true,
                            ) { SenviaPreferredAppsAndPermissionsManager.requestPreferredHomeScreenRole(this) },
                            SenviaTwoLayerToolboxPopup.ToolboxItem(
                                labelProvider = { "📞 Request Preferred Phone Dialer" },
                                activeProvider = { isDefaultDialer() },
                                accentArgb = SenviaUiChrome.PRIMARY_CYAN,
                                closeOnSelect = true,
                            ) { SenviaPreferredAppsAndPermissionsManager.requestPreferredPhoneDialerRole(this) },
                            SenviaTwoLayerToolboxPopup.ToolboxItem(
                                labelProvider = { "🔐 Request Contacts & SMS Access" },
                                activeProvider = { missingPhoneSmsPermissions().isEmpty() },
                                accentArgb = SenviaUiChrome.ACCENT_GOLD,
                                closeOnSelect = true,
                            ) { requestDialerPermissionsIfNeeded(forcePrompt = true) },
                        ),
                    ),
                ),
            )
        }
        hubRow.addView(keypadToolboxBtn)
        hubRow.addView(modeBadge)
        root.addView(hubRow)

        // Recipient Phone Bar (always visible in SMS / Messages / ABC / T9 modes)
        recipientInput = EditText(this).apply {
            typeface = tf
            textSize = 12f
            hint = "SMS Recipient / Phone Number (tap a Contact or enter +1360...)"
            setHintTextColor(SenviaUiChrome.MUTED_SLATE)
            setTextColor(SenviaUiChrome.TEXT_ICE)
            setSingleLine(true)
            setText(dialDigits.toString())
            visibility = if (isDialer || activeSection == DisplaySection.CONTACTS) View.GONE else View.VISIBLE
            background = SenviaUiChrome.roundedPanel(SenviaUiChrome.CARD_TOP, SenviaUiChrome.BORDER_TEAL, 14f, 1)
            setPadding(14, 8, 14, 8)
        }
        root.addView(recipientInput)

        // Main Phone Display Card (switches cleanly between Compose/Log, Contacts Browser, SMS Conversations, and Recents!)
        val displayCard = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            background = SenviaUiChrome.roundedPanel(0xF4040D10.toInt(), SenviaUiChrome.PRIMARY_CYAN, 20f, 2)
            setPadding(12, 8, 12, 8)
            layoutParams = LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, 0, 1f).apply {
                topMargin = 4; bottomMargin = 4
            }
        }

        val displayScroll = ScrollView(this).apply {
            layoutParams = LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, 0, 1f)
        }
        displayBodyCol = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            descendantFocusability = ViewGroup.FOCUS_BLOCK_DESCENDANTS
        }
        displayScroll.addView(displayBodyCol)
        displayCard.addView(displayScroll)

        // Touch + Keypad SMS Draft / Number Readout Bar
        touchSmsInput = EditText(this).apply {
            typeface = tf
            textSize = 12.5f
            hint = "Type SMS here or use 2..9 T9/ABC keypad below..."
            setHintTextColor(SenviaUiChrome.MUTED_SLATE)
            setTextColor(SenviaUiChrome.TEXT_ICE)
            setText(committedText.toString())
            visibility = if (inputMode != KeypadAlphabetEngine.InputMode.DIAL_123 || activeSection == DisplaySection.MESSAGES) View.VISIBLE else View.GONE
            background = SenviaUiChrome.roundedPanel(0xFF08191E.toInt(), SenviaUiChrome.PRIMARY_CYAN, 12f, 1)
            setPadding(12, 8, 12, 8)
            maxLines = 3
            addTextChangedListener(object : TextWatcher {
                override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) = Unit
                override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) = Unit
                override fun afterTextChanged(s: Editable?) {
                    val cur = s?.toString().orEmpty()
                    if (cur != committedText.toString()) {
                        committedText.clear()
                        committedText.append(cur)
                    }
                }
            })
        }
        displayCard.addView(touchSmsInput)

        composeView = TextView(this).apply {
            typeface = tf
            textSize = if (inputMode == KeypadAlphabetEngine.InputMode.DIAL_123) 19f else 13.5f
            gravity = if (inputMode == KeypadAlphabetEngine.InputMode.DIAL_123) Gravity.CENTER else Gravity.START
            setTextColor(SenviaUiChrome.TEXT_ICE)
            background = SenviaUiChrome.roundedPanel(0xFF0A1D22.toInt(), SenviaUiChrome.ACCENT_GOLD, 12f, 1)
            setPadding(12, 7, 12, 7)
            visibility = if (activeSection == DisplaySection.CONTACTS) View.GONE else View.VISIBLE
        }
        displayCard.addView(composeView)
        root.addView(displayCard)

        // Contact Matches / T9 Word Candidates + Backspace Row
        val candBar = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL; setPadding(0, 2, 0, 4)
        }
        val candScroll = HorizontalScrollView(this).apply {
            isHorizontalScrollBarEnabled = false
            layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
        }
        candidateRow = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
        candScroll.addView(candidateRow)
        candBar.addView(candScroll)
        candBar.addView(smallPill("⌫ DEL", false, tf) { handleBackspace() }.apply {
            setOnLongClickListener {
                flushAllPending()
                if (inputMode == KeypadAlphabetEngine.InputMode.DIAL_123) dialDigits.clear() else committedText.clear()
                if (::touchSmsInput.isInitialized) touchSmsInput.setText(committedText.toString())
                refreshDisplay()
                true
            }
        })
        root.addView(candBar)

        // Tactile 3x4 Phone Keypad (compact when browsing Contacts/Messages so display has generous room)
        val padWrap = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            visibility = if (activeSection == DisplaySection.CONTACTS) View.GONE else View.VISIBLE
        }
        for (rowCaps in KeypadAlphabetEngine.KEYPAD_GRID) {
            val row = LinearLayout(this).apply {
                orientation = LinearLayout.HORIZONTAL
                layoutParams = LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT).apply {
                    setMargins(0, 2, 0, 2)
                }
            }
            for (cap in rowCaps) row.addView(createKeypadButton(cap, tf))
            padWrap.addView(row)
        }
        root.addView(padWrap)

        // Primary Action Bar: Distinct SEND SMS (Cyan) vs CALL (Green with SMS-Draft Safety Guard!)
        val actScroll = HorizontalScrollView(this).apply { isHorizontalScrollBarEnabled = false; setPadding(0, 5, 0, 0) }
        val actRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL
        }
        actRow.addView(colorActionPill("✉ SEND SMS", 0xFF0C3B4E.toInt(), 0xFF38BDF8.toInt(), tf) {
            dispatchDirectOrComposerSms()
        })
        actRow.addView(colorActionPill("📞 CALL", 0xFF14532D.toInt(), 0xFF22C55E.toInt(), tf) {
            confirmOrPlaceDirectCall()
        })
        actRow.addView(colorActionPill("✕ END", 0xFF7F1D1D.toInt(), 0xFFEF4444.toInt(), tf) {
            val ended = SenviaInCallService.hangUpCall(this)
            Toast.makeText(this, if (ended) "Call ended" else "No active call", Toast.LENGTH_SHORT).show()
            refreshInCallBanner()
        })
        actRow.addView(smallPill("Ask Sentia AI", false, tf) { dispatchSentiaAi() })
        actRow.addView(smallPill("Pipe -> Shell", false, tf) { dispatchToShell() })
        actScroll.addView(actRow)
        root.addView(actScroll)

        setContentView(root)
        refreshInCallBanner()
        refreshDisplaySectionBody()
        refreshDisplay()
    }

    private fun refreshDisplaySectionBody() {
        if (!::displayBodyCol.isInitialized) return
        displayBodyCol.removeAllViews()
        val tf = SenviaPreferences.activeTypeface(this)

        when (activeSection) {
            DisplaySection.CONTACTS -> renderContactsSection(tf)
            DisplaySection.MESSAGES -> renderMessagesSection(tf)
            DisplaySection.RECENTS, DisplaySection.COMPOSE -> {
                val tv = TextView(this).apply {
                    typeface = tf
                    textSize = 11.2f
                    setTextColor(SenviaUiChrome.MUTED_SLATE)
                    text = if (threadOrRecents.isEmpty()) {
                        "Senvia Phone, Contacts & SMS Hub ready.\n• Tap CONTACTS above to browse/text/call contacts directly.\n• Tap MESSAGES above to read & reply to SMS conversations.\n• Tap ✉ SEND SMS to send a text message, or 📞 CALL for voice."
                    } else {
                        threadOrRecents.takeLast(24).joinToString("\n")
                    }
                }
                displayBodyCol.addView(tv)
            }
        }
    }

    private fun renderContactsSection(tf: Typeface) {
        val searchEt = EditText(this).apply {
            typeface = tf; textSize = 11.5f
            hint = "Search contacts by name or phone..."
            setHintTextColor(SenviaUiChrome.MUTED_SLATE)
            setTextColor(SenviaUiChrome.TEXT_ICE)
            setSingleLine(true)
            setText(contactSearchFilter)
            background = SenviaUiChrome.roundedPanel(0xFF0A1D22.toInt(), SenviaUiChrome.BORDER_TEAL, 12f, 1)
            setPadding(12, 8, 12, 8)
        }
        val listHost = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setPadding(0, 6, 0, 4) }

        fun populateContacts(query: String) {
            listHost.removeAllViews()
            if (checkSelfPermission(Manifest.permission.READ_CONTACTS) != PackageManager.PERMISSION_GRANTED) {
                listHost.addView(Button(this).apply {
                    text = "Grant Contacts Permission to View Phonebook"
                    typeface = tf; textSize = 11f; isAllCaps = false
                    background = SenviaUiChrome.roundedPanel(0xFF17363D.toInt(), SenviaUiChrome.ACCENT_GOLD, 12f, 1)
                    setTextColor(SenviaUiChrome.ACCENT_GOLD)
                    setOnClickListener { requestDialerPermissionsIfNeeded(forcePrompt = true) }
                })
                return
            }
            val snap = synchronized(cachedContacts) { ArrayList(cachedContacts) }
            val q = query.trim().lowercase(Locale.US)
            val filtered = if (q.isEmpty()) snap else snap.filter {
                it.name.lowercase(Locale.US).contains(q) || it.number.contains(q) || it.t9Name.contains(q)
            }
            if (filtered.isEmpty()) {
                listHost.addView(TextView(this).apply {
                    typeface = tf; textSize = 11f; setTextColor(SenviaUiChrome.MUTED_SLATE)
                    text = "No matching contacts (${snap.size} total). Tap '+ New Contact' above to add one."
                })
                return
            }
            for (c in filtered.take(80)) {
                val row = LinearLayout(this).apply {
                    orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL
                    background = SenviaUiChrome.roundedPanel(0xFF091A1E.toInt(), SenviaUiChrome.BORDER_TEAL, 12f, 1)
                    setPadding(10, 7, 10, 7)
                    layoutParams = LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT).apply {
                        bottomMargin = 4
                    }
                }
                row.addView(TextView(this).apply {
                    typeface = tf; textSize = 11f; setTextColor(SenviaUiChrome.TEXT_ICE)
                    text = "${c.name}\n${c.number}"
                    layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
                })
                // Explicit separate SMS vs Call buttons so texting NEVER triggers a voice call!
                row.addView(colorActionPill("✉ Text", 0xFF0C3B4E.toInt(), 0xFF38BDF8.toInt(), tf) {
                    dialDigits.clear()
                    dialDigits.append(c.number)
                    selectedConversationAddress = c.number
                    inputMode = KeypadAlphabetEngine.InputMode.T9_PREDICT
                    activeSection = DisplaySection.MESSAGES
                    renderUi()
                })
                row.addView(colorActionPill("📞 Call", 0xFF14532D.toInt(), 0xFF22C55E.toInt(), tf) {
                    dialDigits.clear()
                    dialDigits.append(c.number)
                    inputMode = KeypadAlphabetEngine.InputMode.DIAL_123
                    activeSection = DisplaySection.COMPOSE
                    confirmOrPlaceDirectCall(explicitTarget = c.number)
                })
                listHost.addView(row)
            }
        }

        searchEt.addTextChangedListener(object : TextWatcher {
            override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) = Unit
            override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) = Unit
            override fun afterTextChanged(s: Editable?) {
                contactSearchFilter = s?.toString().orEmpty()
                populateContacts(contactSearchFilter)
            }
        })
        displayBodyCol.addView(searchEt)
        populateContacts(contactSearchFilter)
        displayBodyCol.addView(listHost)
    }

    private fun normalizePhoneTail(num: String): String {
        val digits = num.filter { it.isDigit() }
        return if (digits.length > 10) digits.takeLast(10) else digits
    }

    private fun renderMessagesSection(tf: Typeface) {
        if (checkSelfPermission(Manifest.permission.READ_SMS) != PackageManager.PERMISSION_GRANTED) {
            displayBodyCol.addView(Button(this).apply {
                text = "Grant SMS Read Permission to Review Conversations"
                typeface = tf; textSize = 11f; isAllCaps = false
                background = SenviaUiChrome.roundedPanel(0xFF17363D.toInt(), SenviaUiChrome.ACCENT_GOLD, 12f, 1)
                setTextColor(SenviaUiChrome.ACCENT_GOLD)
                setPadding(14, 10, 14, 10)
                setOnClickListener { requestDialerPermissionsIfNeeded(forcePrompt = true) }
            })
        }

        val allSms = synchronized(cachedSmsEntries) { ArrayList(cachedSmsEntries) }
        val df = SimpleDateFormat("MM/dd HH:mm", Locale.US)

        if (selectedConversationAddress.isNotBlank()) {
            val normSel = normalizePhoneTail(selectedConversationAddress)
            val hdr = LinearLayout(this).apply {
                orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL; setPadding(0, 0, 0, 6)
            }
            val contactTitle = resolveContactNameForNumber(selectedConversationAddress)
            hdr.addView(smallPill("◄ All Threads", false, tf) {
                selectedConversationAddress = ""
                refreshDisplaySectionBody()
            })
            hdr.addView(TextView(this).apply {
                typeface = tf; textSize = 11f; setTextColor(SenviaUiChrome.ACCENT_GOLD)
                setPadding(8, 0, 4, 0)
                text = if (contactTitle.isNotEmpty()) "$contactTitle ($selectedConversationAddress)" else selectedConversationAddress
                layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
            })
            displayBodyCol.addView(hdr)

            val msgs = allSms.filter {
                val n = normalizePhoneTail(it.address)
                (normSel.isNotEmpty() && n == normSel) || it.address == selectedConversationAddress
            }.sortedBy { it.dateMs }.takeLast(30)

            if (msgs.isEmpty()) {
                displayBodyCol.addView(TextView(this).apply {
                    typeface = tf; textSize = 10.8f; setTextColor(SenviaUiChrome.MUTED_SLATE)
                    text = "New SMS conversation with $selectedConversationAddress — type below and tap ✉ SEND SMS."
                })
            } else {
                for (m in msgs) {
                    displayBodyCol.addView(TextView(this).apply {
                        typeface = tf; textSize = 10.8f
                        setTextColor(if (m.incoming) SenviaUiChrome.TEXT_ICE else SenviaUiChrome.PRIMARY_CYAN)
                        background = SenviaUiChrome.roundedPanel(
                            if (m.incoming) 0xFF0A1B20.toInt() else 0xFF0E2C36.toInt(),
                            if (m.incoming) SenviaUiChrome.BORDER_TEAL else 0xFF38BDF8.toInt(),
                            10f,
                            1,
                        )
                        setPadding(10, 7, 10, 7)
                        text = "${if (m.incoming) "↙ " else "↗ "}${df.format(Date(m.dateMs))}: ${m.body}"
                        layoutParams = LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT).apply {
                            bottomMargin = 4
                        }
                    })
                }
            }
            return
        }

        // Thread overview list grouped by normalized phone tail
        val grouped = LinkedHashMap<String, SmsEntry>()
        for (entry in allSms) {
            val key = normalizePhoneTail(entry.address).ifEmpty { entry.address }
            if (!grouped.containsKey(key)) grouped[key] = entry
        }
        if (grouped.isEmpty()) {
            displayBodyCol.addView(TextView(this).apply {
                typeface = tf; textSize = 10.8f; setTextColor(SenviaUiChrome.MUTED_SLATE)
                text = "No SMS conversations loaded yet. Tap CONTACTS to pick a recipient or enter a phone number above and tap ✉ SEND SMS."
            })
            return
        }
        for ((_, latestMsg) in grouped.entries.take(40)) {
            val row = LinearLayout(this).apply {
                orientation = LinearLayout.VERTICAL
                background = SenviaUiChrome.roundedPanel(0xFF091A1E.toInt(), SenviaUiChrome.BORDER_TEAL, 12f, 1)
                setPadding(12, 8, 12, 8)
                layoutParams = LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT).apply {
                    bottomMargin = 5
                }
                setOnClickListener {
                    selectedConversationAddress = latestMsg.address
                    dialDigits.clear()
                    dialDigits.append(latestMsg.address)
                    if (::recipientInput.isInitialized) recipientInput.setText(latestMsg.address)
                    inputMode = KeypadAlphabetEngine.InputMode.T9_PREDICT
                    refreshDisplaySectionBody()
                }
            }
            val who = if (latestMsg.contactName.isNotEmpty()) "${latestMsg.contactName} (${latestMsg.address})" else latestMsg.address
            row.addView(TextView(this).apply {
                typeface = tf; textSize = 11f; setTextColor(SenviaUiChrome.ACCENT_GOLD)
                text = "$who • ${df.format(Date(latestMsg.dateMs))}"
            })
            row.addView(TextView(this).apply {
                typeface = tf; textSize = 10.5f; maxLines = 2; setTextColor(SenviaUiChrome.TEXT_ICE)
                text = "${if (latestMsg.incoming) "↙ " else "↗ "}${latestMsg.body}"
            })
            displayBodyCol.addView(row)
        }
    }

    private fun showAddContactDialog() {
        val tf = SenviaPreferences.activeTypeface(this)
        val form = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setPadding(36, 20, 36, 12) }
        val nameEt = EditText(this).apply {
            hint = "Contact Name"; typeface = tf; setTextColor(SenviaUiChrome.TEXT_ICE); setHintTextColor(SenviaUiChrome.MUTED_SLATE)
        }
        val phoneEt = EditText(this).apply {
            hint = "Phone Number (e.g. +13605550199)"; typeface = tf; setText(resolveActivePhoneNumber())
            setTextColor(SenviaUiChrome.TEXT_ICE); setHintTextColor(SenviaUiChrome.MUTED_SLATE)
        }
        form.addView(nameEt)
        form.addView(phoneEt)
        AlertDialog.Builder(this)
            .setTitle("Save Contact to Phonebook")
            .setView(form)
            .setPositiveButton("Save Contact") { _, _ ->
                val nm = nameEt.text?.toString()?.trim().orEmpty()
                val ph = phoneEt.text?.toString()?.trim().orEmpty()
                if (nm.isEmpty() || ph.isEmpty()) return@setPositiveButton
                if (checkSelfPermission(Manifest.permission.WRITE_CONTACTS) == PackageManager.PERMISSION_GRANTED) {
                    val savedDirect = runCatching {
                        val ops = ArrayList<ContentProviderOperation>()
                        ops.add(
                            ContentProviderOperation.newInsert(ContactsContract.RawContacts.CONTENT_URI)
                                .withValue(ContactsContract.RawContacts.ACCOUNT_TYPE, null)
                                .withValue(ContactsContract.RawContacts.ACCOUNT_NAME, null)
                                .build()
                        )
                        ops.add(
                            ContentProviderOperation.newInsert(ContactsContract.Data.CONTENT_URI)
                                .withValueBackReference(ContactsContract.Data.RAW_CONTACT_ID, 0)
                                .withValue(ContactsContract.Data.MIMETYPE, ContactsContract.CommonDataKinds.StructuredName.CONTENT_ITEM_TYPE)
                                .withValue(ContactsContract.CommonDataKinds.StructuredName.DISPLAY_NAME, nm)
                                .build()
                        )
                        ops.add(
                            ContentProviderOperation.newInsert(ContactsContract.Data.CONTENT_URI)
                                .withValueBackReference(ContactsContract.Data.RAW_CONTACT_ID, 0)
                                .withValue(ContactsContract.Data.MIMETYPE, ContactsContract.CommonDataKinds.Phone.CONTENT_ITEM_TYPE)
                                .withValue(ContactsContract.CommonDataKinds.Phone.NUMBER, ph)
                                .withValue(ContactsContract.CommonDataKinds.Phone.TYPE, ContactsContract.CommonDataKinds.Phone.TYPE_MOBILE)
                                .build()
                        )
                        contentResolver.applyBatch(ContactsContract.AUTHORITY, ops)
                        true
                    }.getOrDefault(false)
                    if (savedDirect) {
                        Toast.makeText(this, "Saved $nm ($ph)", Toast.LENGTH_SHORT).show()
                        loadContactsSmsAndCallLogAsync()
                        return@setPositiveButton
                    }
                }
                runCatching {
                    startActivity(
                        Intent(ContactsContract.Intents.Insert.ACTION).apply {
                            type = ContactsContract.RawContacts.CONTENT_TYPE
                            putExtra(ContactsContract.Intents.Insert.NAME, nm)
                            putExtra(ContactsContract.Intents.Insert.PHONE, ph)
                        }
                    )
                }
            }
            .setNegativeButton("Cancel", null)
            .show()
    }

    private fun resolveContactNameForNumber(rawNum: String): String {
        val tail = normalizePhoneTail(rawNum)
        if (tail.length < 7) return ""
        return synchronized(cachedContacts) {
            cachedContacts.firstOrNull { normalizePhoneTail(it.number) == tail }?.name.orEmpty()
        }
    }

    private fun refreshInCallBanner() {
        if (!::inCallBanner.isInitialized) return
        val call = SenviaInCallService.activeCall
        val cState = SenviaInCallService.callStateOf(call)
        if (call != null && cState != Call.STATE_DISCONNECTED) {
            inCallBanner.visibility = View.VISIBLE
            val num = SenviaInCallService.extractHandleNumber(call)
            val st = SenviaInCallService.stateLabel(cState)
            inCallStatusText.text = "$st • $num"
        } else {
            inCallBanner.visibility = View.GONE
        }
    }

    private fun playKeyDtmf(key: Char) {
        val tone = when (key) {
            '0' -> ToneGenerator.TONE_DTMF_0
            '1' -> ToneGenerator.TONE_DTMF_1
            '2' -> ToneGenerator.TONE_DTMF_2
            '3' -> ToneGenerator.TONE_DTMF_3
            '4' -> ToneGenerator.TONE_DTMF_4
            '5' -> ToneGenerator.TONE_DTMF_5
            '6' -> ToneGenerator.TONE_DTMF_6
            '7' -> ToneGenerator.TONE_DTMF_7
            '8' -> ToneGenerator.TONE_DTMF_8
            '9' -> ToneGenerator.TONE_DTMF_9
            '*' -> ToneGenerator.TONE_DTMF_S
            '#' -> ToneGenerator.TONE_DTMF_P
            else -> -1
        }
        if (tone >= 0) runCatching { toneGen?.startTone(tone, 85) }
        if (SenviaInCallService.activeCall != null) {
            SenviaInCallService.sendCallDtmf(key)
        }
    }

    private fun createKeypadButton(cap: KeypadAlphabetEngine.KeyCap, tf: Typeface): LinearLayout =
        LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER
            background = SenviaUiChrome.roundedPanel(0xFF0B1F24.toInt(), SenviaUiChrome.BORDER_TEAL, 16f, 2)
            setPadding(8, 8, 8, 8)
            layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f).apply { setMargins(3, 0, 3, 0) }
            addView(TextView(this@SenviaKeypadActivity).apply {
                text = cap.primary; typeface = tf; textSize = 16.5f; gravity = Gravity.CENTER; setTextColor(SenviaUiChrome.PRIMARY_CYAN)
            })
            addView(TextView(this@SenviaKeypadActivity).apply {
                text = cap.sub; typeface = tf; textSize = 9.5f; gravity = Gravity.CENTER; setTextColor(SenviaUiChrome.ACCENT_GOLD)
            })
            setOnClickListener { onKeypadPress(cap.key) }
            setOnLongClickListener {
                flushAllPending()
                val longCh = if (cap.key == '0') '+' else cap.key
                if (inputMode == KeypadAlphabetEngine.InputMode.DIAL_123) dialDigits.append(longCh) else committedText.append(longCh)
                if (::touchSmsInput.isInitialized && inputMode != KeypadAlphabetEngine.InputMode.DIAL_123) {
                    touchSmsInput.setText(committedText.toString())
                    touchSmsInput.setSelection(touchSmsInput.text.length)
                }
                refreshDisplay()
                true
            }
        }

    private fun onKeypadPress(key: Char) {
        playKeyDtmf(key)
        uiHandler.removeCallbacks(commitTimer)

        if (inputMode == KeypadAlphabetEngine.InputMode.DIAL_123) {
            dialDigits.append(key)
            refreshDisplay()
            return
        }

        if (key == '*') {
            flushAllPending()
            caseState = when (caseState) {
                KeypadAlphabetEngine.CaseState.SENTENCE -> KeypadAlphabetEngine.CaseState.LOWER
                KeypadAlphabetEngine.CaseState.LOWER -> KeypadAlphabetEngine.CaseState.UPPER
                KeypadAlphabetEngine.CaseState.UPPER -> KeypadAlphabetEngine.CaseState.SENTENCE
            }
            modeBadge.text = "SMS (${caseState.label})"
            refreshDisplay()
            return
        }
        if (key == '#') {
            if (multiTapKey != '\u0000' || t9DigitBuffer.isNotEmpty()) flushAllPending() else committedText.append('\n')
            syncTouchInputFromCommitted()
            refreshDisplay()
            return
        }

        when (inputMode) {
            KeypadAlphabetEngine.InputMode.ABC_MULTITAP -> {
                val now = SystemClock.uptimeMillis()
                if (multiTapKey == key && (now - multiTapLastMs) <= 820L) {
                    multiTapIndex++
                } else {
                    flushPendingMultiTap()
                    multiTapKey = key
                    multiTapIndex = 0
                }
                multiTapLastMs = now
                uiHandler.postDelayed(commitTimer, 820L)
            }
            KeypadAlphabetEngine.InputMode.T9_PREDICT -> {
                if (key == '0') {
                    currentT9Candidates().firstOrNull()?.let { committedText.append(it); t9DigitBuffer.clear() }
                    committedText.append(' ')
                    syncTouchInputFromCommitted()
                } else if (key == '1') {
                    currentT9Candidates().firstOrNull()?.let { committedText.append(it); t9DigitBuffer.clear() }
                    committedText.append('.')
                    syncTouchInputFromCommitted()
                } else if (key in '2'..'9') {
                    t9DigitBuffer.append(key)
                }
            }
            else -> Unit
        }
        refreshDisplay()
    }

    private fun syncTouchInputFromCommitted() {
        if (::touchSmsInput.isInitialized && touchSmsInput.text?.toString() != committedText.toString()) {
            touchSmsInput.setText(committedText.toString())
            touchSmsInput.setSelection(touchSmsInput.text.length)
        }
    }

    private fun handleBackspace() {
        uiHandler.removeCallbacks(commitTimer)
        if (inputMode == KeypadAlphabetEngine.InputMode.DIAL_123) {
            if (dialDigits.isNotEmpty()) dialDigits.deleteCharAt(dialDigits.length - 1)
        } else if (multiTapKey != '\u0000') {
            multiTapKey = '\u0000'; multiTapIndex = 0
        } else if (t9DigitBuffer.isNotEmpty()) {
            t9DigitBuffer.deleteCharAt(t9DigitBuffer.length - 1)
        } else if (committedText.isNotEmpty()) {
            committedText.deleteCharAt(committedText.length - 1)
            syncTouchInputFromCommitted()
        }
        refreshDisplay()
    }

    private fun isAtSentenceStart(): Boolean {
        val t = committedText.toString().trimEnd()
        return t.isEmpty() || t.endsWith(".") || t.endsWith("!") || t.endsWith("?") || t.endsWith("\n")
    }

    private fun flushPendingMultiTap() {
        if (multiTapKey == '\u0000') return
        val ch = KeypadAlphabetEngine.cycleCharForKey(multiTapKey, multiTapIndex, caseState, isAtSentenceStart())
        committedText.append(ch)
        if (!ch.isLetter()) {
            val lastWord = committedText.dropLast(1).toString().substringAfterLast(' ').substringAfterLast('\n')
            KeypadAlphabetEngine.recordWordSelection(lastWord)
        }
        multiTapKey = '\u0000'; multiTapIndex = 0
        syncTouchInputFromCommitted()
    }

    private fun flushAllPending() {
        uiHandler.removeCallbacks(commitTimer)
        flushPendingMultiTap()
        if (t9DigitBuffer.isNotEmpty()) {
            val chosen = currentT9Candidates().firstOrNull() ?: t9DigitBuffer.toString()
            KeypadAlphabetEngine.recordWordSelection(chosen)
            committedText.append(chosen)
            t9DigitBuffer.clear()
            syncTouchInputFromCommitted()
        }
        if (::recipientInput.isInitialized && recipientInput.visibility == View.VISIBLE) {
            val rec = recipientInput.text?.toString()?.trim().orEmpty()
            if (rec.isNotEmpty()) {
                dialDigits.clear()
                dialDigits.append(rec)
            }
        }
    }

    private fun currentT9Candidates(): List<String> =
        KeypadAlphabetEngine.predictT9(t9DigitBuffer.toString(), caseState, isAtSentenceStart())

    private fun refreshDisplay() {
        if (!::composeView.isInitialized) return
        val tf = SenviaPreferences.activeTypeface(this)
        if (inputMode == KeypadAlphabetEngine.InputMode.DIAL_123) {
            val raw = dialDigits.toString()
            composeView.text = if (raw.isEmpty()) {
                "Dial number or T9 name • Hold 0 for '+' • Tap ❓ Intro"
            } else {
                SenviaPreferredAppsAndPermissionsManager.formatIntuitiveDialDisplay(raw, "", inputMode)
            }
            candidateRow.removeAllViews()
            if (raw.length >= 2) {
                val snap = synchronized(cachedContacts) { ArrayList(cachedContacts) }
                val matches = snap.filter {
                    it.number.contains(raw) || (it.t9Name.isNotEmpty() && it.t9Name.contains(raw))
                }.take(6)
                for (m in matches) {
                    candidateRow.addView(smallPill("${m.name} (${m.number})", true, tf) {
                        dialDigits.clear()
                        dialDigits.append(m.number)
                        refreshDisplay()
                    })
                }
            }
            return
        }

        composeView.text = buildString {
            append(committedText)
            if (multiTapKey != '\u0000') {
                append('[').append(KeypadAlphabetEngine.cycleCharForKey(multiTapKey, multiTapIndex, caseState, isAtSentenceStart())).append(']')
            } else if (t9DigitBuffer.isNotEmpty()) {
                append('[').append(currentT9Candidates().firstOrNull() ?: t9DigitBuffer.toString()).append(']')
            }
            append('█')
        }

        candidateRow.removeAllViews()
        if (inputMode == KeypadAlphabetEngine.InputMode.T9_PREDICT) {
            for (cand in currentT9Candidates()) {
                candidateRow.addView(smallPill(cand, true, tf) {
                    KeypadAlphabetEngine.recordWordSelection(cand)
                    committedText.append(cand).append(' ')
                    t9DigitBuffer.clear()
                    syncTouchInputFromCommitted()
                    refreshDisplay()
                })
            }
        } else if (multiTapKey != '\u0000') {
            val cap = KeypadAlphabetEngine.KEYPAD_GRID.flatten().firstOrNull { it.key == multiTapKey }
            if (cap != null) {
                for (ch in cap.cycleChars) {
                    val cased = if (caseState == KeypadAlphabetEngine.CaseState.UPPER) ch.uppercaseChar() else ch
                    candidateRow.addView(smallPill(cased.toString(), false, tf) {
                        multiTapKey = '\u0000'; committedText.append(cased); syncTouchInputFromCommitted(); refreshDisplay()
                    })
                }
            }
        }
    }

    private fun formatPhoneDisplay(raw: String): String {
        val digitsOnly = raw.all { it.isDigit() }
        if (digitsOnly && raw.length == 10) {
            return "(${raw.substring(0, 3)}) ${raw.substring(3, 6)}-${raw.substring(6)}"
        }
        return raw
    }

    private fun resolveActivePhoneNumber(): String {
        val fromField = if (::recipientInput.isInitialized && recipientInput.visibility == View.VISIBLE) {
            recipientInput.text?.toString()?.trim().orEmpty()
        } else ""
        return fromField.ifBlank { dialDigits.toString().trim() }
    }

    /**
     * Prevents accidental voice calls when the user is composing an SMS message!
     */
    private fun confirmOrPlaceDirectCall(explicitTarget: String? = null) {
        flushAllPending()
        val target = explicitTarget ?: resolveActivePhoneNumber()
        val hasUnsentSms = committedText.toString().isNotBlank() &&
            (inputMode != KeypadAlphabetEngine.InputMode.DIAL_123 || activeSection == DisplaySection.MESSAGES)
        if (hasUnsentSms && explicitTarget == null) {
            AlertDialog.Builder(this)
                .setTitle("Send SMS or Place Voice Call?")
                .setMessage("You have an unsent text message typed for ${target.ifBlank { "this contact" }}. Would you like to send the SMS instead of placing a voice call?")
                .setPositiveButton("✉ Send SMS") { _, _ -> dispatchDirectOrComposerSms() }
                .setNeutralButton("📞 Place Voice Call") { _, _ -> placeDirectCall(target) }
                .setNegativeButton("Cancel", null)
                .show()
            return
        }
        placeDirectCall(target)
    }

    private fun placeDirectCall(explicitTarget: String? = null) {
        val target = (explicitTarget ?: resolveActivePhoneNumber()).trim()
        if (target.isEmpty()) {
            val lastLine = threadOrRecents.lastOrNull { it.contains("tel:") }
            if (lastLine != null) {
                val extracted = lastLine.substringAfter("tel:").substringBefore(' ').trim()
                if (extracted.isNotEmpty()) {
                    dialDigits.clear(); dialDigits.append(extracted); refreshDisplay()
                    return
                }
            }
            Toast.makeText(this, "Enter a phone number or select a contact first", Toast.LENGTH_SHORT).show()
            return
        }

        if (checkSelfPermission(Manifest.permission.CALL_PHONE) != PackageManager.PERMISSION_GRANTED) {
            pendingCallNumber = target
            requestPermissions(
                arrayOf(
                    Manifest.permission.CALL_PHONE,
                    Manifest.permission.READ_PHONE_STATE,
                    Manifest.permission.ANSWER_PHONE_CALLS,
                    Manifest.permission.READ_CALL_LOG,
                    Manifest.permission.READ_CONTACTS,
                ),
                REQ_CALL_PERMS,
            )
            return
        }

        executeDirectCallNow(target)
    }

    private fun executeDirectCallNow(number: String) {
        val uri = Uri.fromParts("tel", number, null)
        SenviaActivityLog.emit(SenviaActivityLog.Tag.MSG, "Placing voice call -> $number")
        threadOrRecents.add("↗ CALLING tel:$number (${SimpleDateFormat("HH:mm:ss", Locale.US).format(Date())})")
        refreshDisplaySectionBody()

        val placedViaTelecom = runCatching {
            val tm = getSystemService(Context.TELECOM_SERVICE) as? TelecomManager
            if (tm != null && checkSelfPermission(Manifest.permission.CALL_PHONE) == PackageManager.PERMISSION_GRANTED) {
                tm.placeCall(uri, Bundle())
                true
            } else false
        }.getOrDefault(false)

        if (!placedViaTelecom) {
            runCatching {
                startActivity(Intent(Intent.ACTION_CALL, uri).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
            }.onFailure {
                runCatching { startActivity(Intent(Intent.ACTION_DIAL, uri).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) }
            }
        }
    }

    private fun dispatchDirectOrComposerSms() {
        flushAllPending()
        val number = resolveActivePhoneNumber()
        if (inputMode == KeypadAlphabetEngine.InputMode.DIAL_123 && committedText.isEmpty()) {
            inputMode = KeypadAlphabetEngine.InputMode.T9_PREDICT
            activeSection = DisplaySection.MESSAGES
            selectedConversationAddress = number
            renderUi()
            Toast.makeText(this, "SMS Composer open — type message & tap ✉ SEND SMS", Toast.LENGTH_SHORT).show()
            return
        }

        val body = consumeMessageBody()
        if (body.isEmpty()) {
            Toast.makeText(this, "Type an SMS message in the box or 2..9 keys first", Toast.LENGTH_SHORT).show()
            return
        }

        if (number.isBlank()) {
            activeSection = DisplaySection.CONTACTS
            renderUi()
            Toast.makeText(this, "Pick a contact with '✉ Text' or enter a recipient phone number above", Toast.LENGTH_LONG).show()
            return
        }

        if (checkSelfPermission(Manifest.permission.SEND_SMS) != PackageManager.PERMISSION_GRANTED) {
            pendingSmsPair = number to body
            requestPermissions(
                arrayOf(Manifest.permission.SEND_SMS, Manifest.permission.READ_SMS, Manifest.permission.RECEIVE_SMS),
                REQ_SMS_PERMS,
            )
            return
        }

        sendDirectCellularSms(number, body)
    }

    private fun sendDirectCellularSms(number: String, body: String) {
        val sentDirect = runCatching {
            @Suppress("DEPRECATION")
            val sms = SmsManager.getDefault()
            val parts = sms.divideMessage(body)
            sms.sendMultipartTextMessage(number, null, parts, null, null)
            true
        }.getOrDefault(false)

        if (sentDirect) {
            SenviaActivityLog.emit(SenviaActivityLog.Tag.MSG, "Sent cellular SMS -> $number (${body.length} chars)")
            threadOrRecents.add("✉ SMS SENT -> $number: $body")
            synchronized(cachedSmsEntries) {
                cachedSmsEntries.add(
                    0,
                    SmsEntry(
                        address = number,
                        contactName = resolveContactNameForNumber(number),
                        body = body,
                        dateMs = System.currentTimeMillis(),
                        incoming = false,
                    ),
                )
            }
            selectedConversationAddress = number
            committedText.clear()
            syncTouchInputFromCommitted()
            refreshDisplaySectionBody()
            refreshDisplay()
            Toast.makeText(this, "SMS sent to $number", Toast.LENGTH_SHORT).show()
        } else {
            runCatching {
                startActivity(
                    Intent(Intent.ACTION_SENDTO, Uri.parse("smsto:$number")).apply {
                        putExtra("sms_body", body)
                        addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                    }
                )
            }
        }
    }

    private fun requestDialerPermissionsIfNeeded(forcePrompt: Boolean = false) {
        val needed = missingPhoneSmsPermissions()
        if (needed.isNotEmpty()) {
            requestPermissions(needed.toTypedArray(), if (forcePrompt) REQ_HUB_PERMS else REQ_HUB_PERMS)
        }
    }

    private fun isDefaultDialer(): Boolean =
        runCatching {
            val tm = getSystemService(Context.TELECOM_SERVICE) as? TelecomManager
            tm?.defaultDialerPackage == packageName
        }.getOrDefault(false)

    private fun requestDefaultDialerRole() {
        runCatching {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                val rm = getSystemService(RoleManager::class.java)
                if (rm != null && rm.isRoleAvailable(RoleManager.ROLE_DIALER)) {
                    startActivityForResult(rm.createRequestRoleIntent(RoleManager.ROLE_DIALER), REQ_ROLE_DIALER)
                    return
                }
            }
            startActivityForResult(
                Intent(TelecomManager.ACTION_CHANGE_DEFAULT_DIALER)
                    .putExtra(TelecomManager.EXTRA_CHANGE_DEFAULT_DIALER_PACKAGE_NAME, packageName),
                REQ_ROLE_DIALER,
            )
        }.onFailure { err ->
            Toast.makeText(this, "Default Phone role prompt unavailable: ${err.message}", Toast.LENGTH_SHORT).show()
        }
    }

    override fun onRequestPermissionsResult(requestCode: Int, permissions: Array<out String>, grantResults: IntArray) {
        super.onRequestPermissionsResult(requestCode, permissions, grantResults)
        loadContactsSmsAndCallLogAsync()
        if (requestCode == REQ_CALL_PERMS) {
            val num = pendingCallNumber
            pendingCallNumber = null
            if (!num.isNullOrBlank()) {
                if (checkSelfPermission(Manifest.permission.CALL_PHONE) == PackageManager.PERMISSION_GRANTED) {
                    executeDirectCallNow(num)
                } else {
                    runCatching { startActivity(Intent(Intent.ACTION_DIAL, Uri.fromParts("tel", num, null))) }
                }
            }
        } else if (requestCode == REQ_SMS_PERMS) {
            val pair = pendingSmsPair
            pendingSmsPair = null
            if (pair != null) {
                sendDirectCellularSms(pair.first, pair.second)
            }
        } else if (requestCode == REQ_HUB_PERMS) {
            renderUi()
        }
    }

    private fun loadContactsSmsAndCallLogAsync(forceShowRecents: Boolean = false) {
        Thread({
            if (checkSelfPermission(Manifest.permission.READ_CONTACTS) == PackageManager.PERMISSION_GRANTED) {
                runCatching {
                    val list = ArrayList<ContactHit>()
                    contentResolver.query(
                        ContactsContract.CommonDataKinds.Phone.CONTENT_URI,
                        arrayOf(
                            ContactsContract.CommonDataKinds.Phone.DISPLAY_NAME,
                            ContactsContract.CommonDataKinds.Phone.NUMBER,
                        ),
                        null, null,
                        ContactsContract.CommonDataKinds.Phone.DISPLAY_NAME + " ASC",
                    )?.use { cur ->
                        var count = 0
                        while (cur.moveToNext() && count < 500) {
                            val nm = cur.getString(0)?.trim().orEmpty()
                            val num = cur.getString(1)?.replace(" ", "")?.replace("-", "").orEmpty()
                            if (nm.isNotEmpty() && num.isNotEmpty()) {
                                val t9 = KeypadAlphabetEngine.wordToDigits(nm.filter { it in 'A'..'Z' || it in 'a'..'z' })
                                list.add(ContactHit(nm, num, t9))
                                count++
                            }
                        }
                    }
                    synchronized(cachedContacts) {
                        cachedContacts.clear()
                        cachedContacts.addAll(list)
                    }
                }
            }

            if (checkSelfPermission(Manifest.permission.READ_SMS) == PackageManager.PERMISSION_GRANTED) {
                runCatching {
                    val smsList = ArrayList<SmsEntry>()
                    contentResolver.query(
                        Telephony.Sms.CONTENT_URI,
                        arrayOf(
                            Telephony.Sms.ADDRESS,
                            Telephony.Sms.BODY,
                            Telephony.Sms.DATE,
                            Telephony.Sms.TYPE,
                        ),
                        null, null,
                        Telephony.Sms.DATE + " DESC",
                    )?.use { cur ->
                        var count = 0
                        while (cur.moveToNext() && count < 250) {
                            val addr = cur.getString(0)?.trim().orEmpty()
                            val body = cur.getString(1).orEmpty()
                            val dt = cur.getLong(2)
                            val tp = cur.getInt(3)
                            if (addr.isNotEmpty()) {
                                smsList.add(
                                    SmsEntry(
                                        address = addr,
                                        contactName = resolveContactNameForNumber(addr),
                                        body = body,
                                        dateMs = dt,
                                        incoming = (tp == Telephony.Sms.MESSAGE_TYPE_INBOX),
                                    )
                                )
                                count++
                            }
                        }
                    }
                    synchronized(cachedSmsEntries) {
                        cachedSmsEntries.clear()
                        cachedSmsEntries.addAll(smsList)
                    }
                }
            }

            if (checkSelfPermission(Manifest.permission.READ_CALL_LOG) == PackageManager.PERMISSION_GRANTED) {
                runCatching {
                    val recents = ArrayList<String>()
                    contentResolver.query(
                        CallLog.Calls.CONTENT_URI,
                        arrayOf(CallLog.Calls.NUMBER, CallLog.Calls.CACHED_NAME, CallLog.Calls.TYPE, CallLog.Calls.DATE, CallLog.Calls.DURATION),
                        null, null,
                        CallLog.Calls.DATE + " DESC",
                    )?.use { cur ->
                        var n = 0
                        val df = SimpleDateFormat("MM/dd HH:mm", Locale.US)
                        while (cur.moveToNext() && n < 20) {
                            val num = cur.getString(0)?.trim().orEmpty().ifEmpty { "Unknown" }
                            val cname = cur.getString(1)?.trim().orEmpty()
                            val ctype = cur.getInt(2)
                            val dt = df.format(Date(cur.getLong(3)))
                            val dur = cur.getLong(4)
                            val arrow = when (ctype) {
                                CallLog.Calls.INCOMING_TYPE -> "↙ IN "
                                CallLog.Calls.OUTGOING_TYPE -> "↗ OUT"
                                CallLog.Calls.MISSED_TYPE -> "✕ MIS"
                                else -> "• LOG"
                            }
                            val who = if (cname.isNotEmpty()) "$cname (tel:$num)" else "tel:$num"
                            recents.add("$dt $arrow $who [${dur}s]")
                            n++
                        }
                    }
                    if (recents.isNotEmpty()) {
                        SenviaSafeUi.runOnUiIfAlive(this@SenviaKeypadActivity, "SenviaKeypadActivity#callLog") {
                            if (threadOrRecents.isEmpty() || forceShowRecents || activeSection == DisplaySection.RECENTS) {
                                threadOrRecents.clear()
                                threadOrRecents.add("=== RECENT CALL LOG ===")
                                threadOrRecents.addAll(recents.reversed())
                            }
                        }
                    }
                }
            }

            SenviaSafeUi.runOnUiIfAlive(this@SenviaKeypadActivity, "SenviaKeypadActivity#refreshContactsSms") {
                refreshDisplaySectionBody()
            }
        }, "senvia-dialer-contacts-sms").apply { isDaemon = true; start() }
    }

    private fun consumeMessageBody(): String {
        flushAllPending()
        val msg = committedText.toString().trim()
        KeypadAlphabetEngine.ingestSentence(msg, pathway = "sms_chat")
        KeypadAlphabetEngine.saveState(this, lastSentence = msg)
        return msg
    }

    private fun dispatchSentiaAi() {
        val body = consumeMessageBody().ifBlank { resolveActivePhoneNumber() }
        if (body.isEmpty()) {
            Toast.makeText(this, "Switch to ABC / T9 mode and type a prompt first", Toast.LENGTH_SHORT).show()
            return
        }
        committedText.clear()
        syncTouchInputFromCommitted()
        activeSection = DisplaySection.COMPOSE
        threadOrRecents.add("YOU: $body")
        threadOrRecents.add("SENTIA: [thinking...]")
        refreshDisplaySectionBody(); refreshDisplay()

        Thread({
            val req = JSONObject().apply {
                put("messages", JSONArray().put(JSONObject().put("role", "user").put("content", body)))
                put("useGroveAxioms", true)
            }
            val res = SenviaLlmBridge.executeChatCompletion(this, req)
            val reply = if (res.optBoolean("ok", false)) res.optString("reply", "").trim() else res.optString("error", "Start a local model in WebUI or Cfg first.")
            SenviaSafeUi.runOnUiIfAlive(this@SenviaKeypadActivity, "SenviaKeypadActivity#sentiaReply") {
                if (threadOrRecents.isNotEmpty() && threadOrRecents.last().startsWith("SENTIA: [thinking")) {
                    threadOrRecents.removeAt(threadOrRecents.lastIndex)
                }
                threadOrRecents.add("SENTIA: $reply")
                refreshDisplaySectionBody()
                if (res.optBoolean("ok", false)) EngineEarBridge.speakBaritonePreset(this@SenviaKeypadActivity, reply.take(180))
            }
        }, "senvia-keypad-ai").apply { isDaemon = true; start() }
    }

    private fun dispatchToShell() {
        val body = consumeMessageBody().ifBlank { resolveActivePhoneNumber() }
        if (body.isEmpty()) {
            Toast.makeText(this, "Compose a command or text first", Toast.LENGTH_SHORT).show()
            return
        }
        val existing = SenviaWorkspaceRoot.get(this).terminals.sessions().lastOrNull()
        existing?.submitCommand(body)
        committedText.clear()
        syncTouchInputFromCommitted()
        threadOrRecents.add("YOU -> SHELL: $body")
        refreshDisplaySectionBody(); refreshDisplay()
        startActivity(Intent(this, SenviaTerminalActivity::class.java).putExtra(SenviaTerminalActivity.EXTRA_PREFILL_CMD, if (existing == null) body else ""))
    }

    private fun colorActionPill(label: String, bgCol: Int, borderCol: Int, tf: Typeface, onClick: () -> Unit): Button =
        Button(this).apply {
            text = label; typeface = tf; textSize = 10.5f; isAllCaps = false
            minHeight = 0; minimumHeight = 0; minWidth = 0; minimumWidth = 0
            setPadding(16, 9, 16, 9)
            background = SenviaUiChrome.roundedPanel(bgCol, borderCol, 14f, 2)
            setTextColor(Color.WHITE)
            layoutParams = LinearLayout.LayoutParams(LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT).apply { setMargins(3, 0, 3, 0) }
            setOnClickListener { onClick() }
        }

    private fun smallPill(label: String, accent: Boolean, tf: Typeface, onClick: () -> Unit): Button =
        Button(this).apply {
            text = label; typeface = tf; textSize = 10f; isAllCaps = false
            minHeight = 0; minimumHeight = 0; minWidth = 0; minimumWidth = 0
            setPadding(13, 8, 13, 8)
            background = SenviaUiChrome.roundedPanel(
                fillColor = if (accent) 0xFF17363D.toInt() else SenviaUiChrome.CARD_TOP,
                strokeColor = if (accent) SenviaUiChrome.ACCENT_GOLD else SenviaUiChrome.BORDER_TEAL,
                radiusPx = 13f, strokeWidthPx = 1,
            )
            setTextColor(if (accent) SenviaUiChrome.ACCENT_GOLD else SenviaUiChrome.TEXT_ICE)
            layoutParams = LinearLayout.LayoutParams(LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT).apply { setMargins(3, 0, 3, 0) }
            setOnClickListener { onClick() }
        }

    companion object {
        const val EXTRA_FORCE_DIALER = "senvia.keypad.force_dialer"
        const val EXTRA_START_SMS_MODE = "senvia.keypad.start_sms_mode"
        const val EXTRA_INITIAL_PHONE = "senvia.keypad.initial_phone"
        const val EXTRA_INITIAL_SMS_BODY = "senvia.keypad.initial_sms_body"
        private const val REQ_CALL_PERMS = 6101
        private const val REQ_SMS_PERMS = 6102
        private const val REQ_ROLE_DIALER = 6103
        private const val REQ_HUB_PERMS = 6104
    }
}
