package com.senvia.workspace.firewall

import android.app.Activity
import android.app.AlertDialog
import android.graphics.Color
import android.text.Editable
import android.text.TextWatcher
import android.view.Gravity
import android.view.ViewGroup
import android.widget.Button
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import com.senvia.workspace.config.SenviaPreferences
import com.senvia.workspace.ui.SenviaUiChrome
import java.util.Locale

object SystemPackageGuide {

    enum class AccessTier(val badge: String, val borderColor: Int) {
        ESSENTIAL_CHAT_SIGNIN("NEEDED FOR CHAT & SIGN-IN", 0xFF22C55E.toInt()),
        CORE_CONNECTIVITY("CORE WI-FI / DNS / OS", 0xFF38BDF8.toInt()),
        CALLS_AND_SMS("NEEDED FOR CALLS / SMS", 0xFFA78BFA.toInt()),
        SHARED_APP_ENGINE("SHARED APP DEPENDENCY", 0xFFD9C598.toInt()),
        LOCAL_DEV_ROOT("LOCAL SHELL / ON-DEMAND NET", 0xFFF59E0B.toInt()),
        SAFE_TO_RESTRICT("OPTIONAL / SAFE TO RESTRICT", 0xFF94A3B8.toInt()),
        USER_OR_APP("APP / REVIEW AS NEEDED", 0xFF63D5D8.toInt()),
    }

    data class PackageInsight(
        val packageName: String,
        val friendlyTitle: String,
        val tier: AccessTier,
        val plainSummary: String,
        val appDependencies: String,
        val safeAdvice: String,
    )

    val KNOWN_PACKAGES: List<PackageInsight> = listOf(
        // Google Play & Cloud Chat / Auth Stack
        PackageInsight(
            "com.google.android.gms",
            "Google Play Services",
            AccessTier.ESSENTIAL_CHAT_SIGNIN,
            "Core Google account sign-in, TLS security certificates, push notifications (FCM), and cloud API bridge.",
            "Required by Gemini & cloud AI chat apps, Gmail, Chrome sync, Google Drive, YouTube, Maps, banking apps, and most messaging apps for background push alerts.",
            "APPROVE if you use Gemini/Google chat, Google sign-in, Drive, or push notifications.",
        ),
        PackageInsight(
            "com.google.android.gsf",
            "Google Services Framework",
            AccessTier.ESSENTIAL_CHAT_SIGNIN,
            "Manages your device's Google registration token and account authentication handshake alongside Play Services.",
            "Play Services, Play Store, Gemini, Gmail, and any app signing in with a Google account.",
            "APPROVE alongside Google Play Services so Google sign-in and push tokens do not stall.",
        ),
        PackageInsight(
            "com.android.vending",
            "Google Play Store",
            AccessTier.SHARED_APP_ENGINE,
            "Downloads app updates, verifies paid/licensed apps, and delivers Play Asset packs.",
            "Any Play-installed app that checks Play licensing on launch or updates automatically.",
            "APPROVE when installing/updating apps; safe to restrict temporarily on metered data.",
        ),
        PackageInsight(
            "com.google.android.googlequicksearchbox",
            "Google App & Gemini Assistant Host",
            AccessTier.ESSENTIAL_CHAT_SIGNIN,
            "Hosts the Google Search app, voice recognition, Lens, and the Android Gemini assistant overlay.",
            "Gemini app/overlay, Google voice typing (online mode), and Assistant routines.",
            "APPROVE if you use the Gemini Android app or Google voice search.",
        ),
        // Core Android Networking, DNS, DHCP & Time
        PackageInsight(
            "com.android.networkstack",
            "Android Network Stack",
            AccessTier.CORE_CONNECTIVITY,
            "Handles DHCP IP leases, IPv6 neighbor discovery, DNS validation, and Wi-Fi/cellular link setup.",
            "Every app on the phone — if blocked, Wi-Fi may show 'Connected, no internet' or drop routes.",
            "ALWAYS APPROVE so Wi-Fi and mobile data stay connected.",
        ),
        PackageInsight(
            "com.google.android.networkstack",
            "Mainline Network Stack",
            AccessTier.CORE_CONNECTIVITY,
            "Google Mainline module that runs DHCP, DNS reachability probes, and Wi-Fi link validation.",
            "All internet-using apps, browsers, and chat sessions.",
            "ALWAYS APPROVE for reliable Wi-Fi and cellular routing.",
        ),
        PackageInsight(
            "com.android.networkstack.tethering",
            "Hotspot & USB Tethering",
            AccessTier.CORE_CONNECTIVITY,
            "Routes NAT/DHCP traffic when sharing your phone's connection via Wi-Fi hotspot or USB tethering.",
            "Laptops or tablets tethered to your phone.",
            "APPROVE if you use Wi-Fi Hotspot or USB tethering; otherwise optional.",
        ),
        PackageInsight(
            "com.google.android.networkstack.tethering",
            "Mainline Tethering Service",
            AccessTier.CORE_CONNECTIVITY,
            "Mainline hotspot and USB tethering packet forwarder.",
            "Connected hotspot/tethered devices.",
            "APPROVE when tethering; safe to restrict if you never use hotspot.",
        ),
        PackageInsight(
            "com.android.captiveportallogin",
            "Captive Portal Sign-In",
            AccessTier.CORE_CONNECTIVITY,
            "Opens the login page on hotel, cafe, airport, or campus Wi-Fi networks.",
            "Browser & system Wi-Fi sign-in prompt on public Wi-Fi.",
            "APPROVE so public Wi-Fi login screens can open cleanly.",
        ),
        PackageInsight(
            "com.google.android.captiveportallogin",
            "Mainline Captive Portal Login",
            AccessTier.CORE_CONNECTIVITY,
            "Displays public Wi-Fi sign-in portals before internet access unlocks.",
            "System Wi-Fi manager on guest/public networks.",
            "APPROVE if you connect to cafe, hotel, or public Wi-Fi.",
        ),
        PackageInsight(
            "com.google.android.resolv",
            "Android DNS Resolver (resolv)",
            AccessTier.CORE_CONNECTIVITY,
            "Translates domain names (like gemini.google.com) into IP addresses, including Private DNS (DoT).",
            "Every app that connects by domain name rather than raw IP.",
            "ALWAYS APPROVE — blocking breaks domain-name lookups systemwide.",
        ),
        PackageInsight(
            "android",
            "Android OS Kernel & System Server",
            AccessTier.CORE_CONNECTIVITY,
            "Core Android framework: NTP clock sync, connectivity checks, A-GPS ephemeris, and socket management.",
            "System clock accuracy (needed for HTTPS TLS certificates!) and all apps.",
            "APPROVE so TLS clock sync and OS connectivity checks work.",
        ),
        // WebView, Browsers & Download Provider
        PackageInsight(
            "com.google.android.webview",
            "Android System WebView",
            AccessTier.SHARED_APP_ENGINE,
            "Embedded Chromium engine used inside apps to render web pages, login screens, and live dashboards.",
            "Senvia Web Tiles, OAuth sign-in popups, email viewers, and chat apps rendering rich web cards.",
            "APPROVE if apps use embedded web views or sign-in pages (each host app's own rule still applies).",
        ),
        PackageInsight(
            "com.android.webview",
            "AOSP System WebView",
            AccessTier.SHARED_APP_ENGINE,
            "Embedded browser component for in-app web pages and login dialogs.",
            "Apps displaying web content or OAuth sign-in screens.",
            "APPROVE when updating or testing standalone WebView shells.",
        ),
        PackageInsight(
            "com.android.chrome",
            "Google Chrome Browser",
            AccessTier.ESSENTIAL_CHAT_SIGNIN,
            "Primary web browser and Custom Tabs provider used by many apps for secure web login.",
            "Web browsing, Gemini web chat, and 'Sign in with Browser' flows in other apps.",
            "APPROVE if you browse the web or use web-based chat in Chrome.",
        ),
        PackageInsight(
            "com.android.providers.downloads",
            "Android Download Manager",
            AccessTier.SHARED_APP_ENGINE,
            "System background file download service used when apps or browsers download files, APKs, or models.",
            "Browsers, Play Store updates, podcast apps, and system updaters.",
            "APPROVE — blocking silently stalls background downloads inside many apps!",
        ),
        // Telephony, VoLTE, Wi-Fi Calling, SMS/MMS & Contacts
        PackageInsight(
            "com.android.phone",
            "Cellular Phone & Radio Service",
            AccessTier.CALLS_AND_SMS,
            "Manages SIM radio state, VoLTE carrier provisioning, visual voicemail, and carrier config.",
            "Senvia Phone Dialer, incoming/outgoing voice calls, and carrier VoLTE.",
            "APPROVE to keep VoLTE and carrier call provisioning reliable.",
        ),
        PackageInsight(
            "com.android.mms.service",
            "SMS & MMS Carrier Messaging",
            AccessTier.CALLS_AND_SMS,
            "Sends and receives cellular MMS picture/group messages via your carrier APN.",
            "Senvia SMS/Messages hub and stock Messaging apps when sending/receiving MMS.",
            "APPROVE so picture and group text messages work over cellular data.",
        ),
        PackageInsight(
            "com.google.android.ims",
            "Carrier Services (IMS / VoLTE / RCS)",
            AccessTier.CALLS_AND_SMS,
            "Handles IP Multimedia Subsystem registration for VoLTE voice calls, Wi-Fi Calling, and RCS chat.",
            "Voice calls on LTE/5G, Wi-Fi Calling, and Google Messages RCS.",
            "APPROVE if your carrier uses VoLTE, Wi-Fi Calling, or RCS.",
        ),
        PackageInsight(
            "com.google.android.apps.messaging",
            "Google Messages",
            AccessTier.CALLS_AND_SMS,
            "Stock SMS/MMS and RCS chat client (network is used for RCS chat and web pairing).",
            "RCS rich messaging (plain cellular SMS works even without internet).",
            "APPROVE if you use RCS chat; safe to restrict if you only want offline cellular SMS.",
        ),
        PackageInsight(
            "com.google.android.dialer",
            "Google Phone App",
            AccessTier.CALLS_AND_SMS,
            "Stock dialer app (uses network only for caller-ID spam lookup and visual voicemail).",
            "Spam caller lookup (standard cellular voice calls work without internet).",
            "OPTIONAL — safe to restrict if you use Senvia Phone Dialer and don't want cloud caller-ID lookup.",
        ),
        PackageInsight(
            "com.android.providers.contacts",
            "Contacts Storage Provider",
            AccessTier.SAFE_TO_RESTRICT,
            "Local SQLite database storing your phonebook contacts on the device.",
            "Senvia Contacts tab & Phone Dialer read this locally (Google cloud sync happens via Play Services/Contacts Sync).",
            "SAFE TO RESTRICT direct internet unless using DAVx5/CardDAV directly.",
        ),
        PackageInsight(
            "com.google.android.syncadapters.contacts",
            "Google Contacts Cloud Sync",
            AccessTier.SHARED_APP_ENGINE,
            "Syncs your phonebook contacts two-way with your Google Account.",
            "Senvia Contacts & Google Contacts cloud backup.",
            "APPROVE if you want Google Contacts cloud sync; RESTRICT to keep contacts strictly local on-device.",
        ),
        PackageInsight(
            "com.android.providers.calendar",
            "Calendar Storage",
            AccessTier.SAFE_TO_RESTRICT,
            "Local database storing calendar events.",
            "Calendar apps (local read/write works offline).",
            "SAFE TO RESTRICT unless syncing directly from the storage provider.",
        ),
        // Local Linux, Root, Terminal & Senvia Companion Tools
        PackageInsight(
            "com.termux",
            "Termux Linux Environment",
            AccessTier.LOCAL_DEV_ROOT,
            "On-device POSIX/Linux terminal, ssh, git, python, and clang/llama build tools.",
            "Senvia Component Manager (Whisper/llama builds), pkg/apt installs, git clone, and SSH.",
            "APPROVE when downloading packages/models or using SSH; RESTRICT for pure air-gapped local shell.",
        ),
        PackageInsight(
            "com.topjohnwu.magisk",
            "Magisk Root Manager",
            AccessTier.LOCAL_DEV_ROOT,
            "Manages root superuser grants and Magisk modules (uses internet only to check module/app updates).",
            "Root `su` grants work 100% offline; internet is only for checking Magisk updates.",
            "SAFE TO RESTRICT during normal daily use; APPROVE briefly when checking module updates.",
        ),
        PackageInsight(
            "com.android.shell",
            "ADB & Local Shell (uid 2000)",
            AccessTier.LOCAL_DEV_ROOT,
            "Android Debug Bridge shell user (`adb shell` and wireless debugging).",
            "USB/Wi-Fi ADB debugging and shell `curl`/`ping` tests.",
            "APPROVE if testing network tools from ADB or wireless debugging; RESTRICT otherwise.",
        ),
        // Media, Bluetooth, NFC, Print & Optional Telemetry/OEM Bloat
        PackageInsight(
            "com.android.bluetooth",
            "Bluetooth Stack",
            AccessTier.SAFE_TO_RESTRICT,
            "Handles Bluetooth audio headsets, MIDI controllers, BLE sensors, and file transfer.",
            "Bluetooth headphones & BLE MIDI work locally over radio without internet.",
            "SAFE TO RESTRICT internet access (local Bluetooth audio & MIDI still work!).",
        ),
        PackageInsight(
            "com.android.nfc",
            "NFC Service",
            AccessTier.SAFE_TO_RESTRICT,
            "Reads/writes NFC tags and tap-to-pay hardware radio.",
            "NFC tags (Google Wallet uses Play Services for token refresh).",
            "SAFE TO RESTRICT direct internet access.",
        ),
        PackageInsight(
            "com.android.printspooler",
            "Android Print Spooler",
            AccessTier.LOCAL_DEV_ROOT,
            "Discovers and sends jobs to LAN Wi-Fi printers (IPP/mDNS).",
            "Printing PDFs/photos over local Wi-Fi.",
            "APPROVE on home Wi-Fi if you print from your phone; SAFE TO RESTRICT otherwise.",
        ),
        PackageInsight(
            "com.google.android.tts",
            "Speech Recognition & Synthesis (Google TTS)",
            AccessTier.SHARED_APP_ENGINE,
            "Offline & online text-to-speech voices and speech-to-text voice packs.",
            "Senvia 'Speak (System Voice)' works offline once a voice pack is downloaded.",
            "APPROVE once to download offline English voice data, then SAFE TO RESTRICT for 100% offline speech!",
        ),
        PackageInsight(
            "com.google.android.inputmethod.latin",
            "Gboard Keyboard",
            AccessTier.SAFE_TO_RESTRICT,
            "On-screen touch keyboard (uses internet only for GIF search, cloud voice typing, and telemetry).",
            "Touch typing works 100% offline without internet.",
            "SAFE TO RESTRICT for privacy (prevents keyboard telemetry while keeping typing & offline glide working!).",
        ),
        PackageInsight(
            "com.android.inputmethod.latin",
            "AOSP Keyboard",
            AccessTier.SAFE_TO_RESTRICT,
            "Open-source on-screen touch keyboard.",
            "Offline typing across all apps.",
            "SAFE TO RESTRICT — keyboards never need internet to type.",
        ),
        PackageInsight(
            "com.google.android.as",
            "Android System Intelligence",
            AccessTier.SAFE_TO_RESTRICT,
            "Background smart-reply, live caption model downloads, and usage prediction.",
            "Optional smart-selection features; no core apps break if restricted.",
            "SAFE TO RESTRICT if you prefer minimal background Google traffic.",
        ),
        PackageInsight(
            "com.google.android.adservices.api",
            "Android AdServices / Privacy Sandbox",
            AccessTier.SAFE_TO_RESTRICT,
            "Ad-attribution and ad-topic tracking module.",
            "Ad networks only — zero functional apps require this to work.",
            "SAFE TO RESTRICT (recommended for privacy).",
        ),
        PackageInsight(
            "com.google.android.feedback",
            "Google Crash & Feedback Reporter",
            AccessTier.SAFE_TO_RESTRICT,
            "Uploads crash logs and diagnostic telemetry to Google.",
            "None — purely diagnostic reporting.",
            "SAFE TO RESTRICT.",
        ),
        PackageInsight(
            "com.google.android.onetimeinitializer",
            "One-Time Setup Initializer",
            AccessTier.SAFE_TO_RESTRICT,
            "First-boot app setup helper.",
            "Only used during factory setup.",
            "SAFE TO RESTRICT after phone setup.",
        ),
        PackageInsight(
            "com.google.android.partnersetup",
            "Google Partner Setup",
            AccessTier.SAFE_TO_RESTRICT,
            "OEM carrier/partner configuration reporter.",
            "None needed for daily chat, browsing, or calls.",
            "SAFE TO RESTRICT.",
        ),
        PackageInsight(
            "com.android.dynsystem",
            "Dynamic System Updates (DSU)",
            AccessTier.SAFE_TO_RESTRICT,
            "Developer GSI image loader.",
            "None in daily use.",
            "SAFE TO RESTRICT.",
        ),
        PackageInsight(
            "com.mediatek.ims",
            "MediaTek VoLTE / IMS Radio (NUU X7)",
            AccessTier.CALLS_AND_SMS,
            "Hardware-level VoLTE and Wi-Fi Calling SIP/RTP stack on MediaTek Helio chipsets (including NUU X7).",
            "Cellular voice calls over 4G LTE and SMS-over-IMS.",
            "APPROVE on NUU X7 so 4G VoLTE calls and SMS stay rock-solid.",
        ),
        PackageInsight(
            "com.mediatek.location.lppe.main",
            "MediaTek Assisted-GPS (A-GPS)",
            AccessTier.SHARED_APP_ENGINE,
            "Downloads satellite ephemeris tables to speed up GPS lock on MediaTek devices.",
            "Maps, compass, and navigation apps.",
            "APPROVE if you use GPS navigation; SAFE TO RESTRICT if GPS is off.",
        ),
        PackageInsight(
            "com.debug.loggerui",
            "MediaTek Debug Logger",
            AccessTier.SAFE_TO_RESTRICT,
            "Vendor diagnostic modem/kernel log collector.",
            "None.",
            "SAFE TO RESTRICT.",
        ),
    )

    private val BY_PKG: Map<String, PackageInsight> = KNOWN_PACKAGES.associateBy { it.packageName }

    fun explainPackage(pkg: String, appLabel: String = "", isSystemApp: Boolean = false): PackageInsight {
        val clean = pkg.trim()
        BY_PKG[clean]?.let { return it }

        val low = clean.lowercase(Locale.US)
        return when {
            low.startsWith("com.android.networkstack") || low.startsWith("com.google.android.networkstack") ->
                PackageInsight(
                    clean,
                    appLabel.ifBlank { "Android Network Stack" },
                    AccessTier.CORE_CONNECTIVITY,
                    "Core Android DHCP, DNS, and Wi-Fi/mobile link validation component.",
                    "All internet-connected apps on the device.",
                    "APPROVE to keep Wi-Fi and cellular routing healthy.",
                )
            low.contains("ims") || low.contains("telephony") || low.contains("mms") || low.contains("incallui") ->
                PackageInsight(
                    clean,
                    appLabel.ifBlank { "Carrier Telephony / IMS Service" },
                    AccessTier.CALLS_AND_SMS,
                    "Handles VoLTE voice calls, carrier provisioning, or MMS messaging.",
                    "Phone calls, VoLTE, Wi-Fi Calling, and MMS picture texts.",
                    "APPROVE so cellular calls and MMS work reliably.",
                )
            low.contains("adservices") || low.contains("analytics") || low.contains("telemetry") || low.contains("feedback") || low.contains("bugreport") ->
                PackageInsight(
                    clean,
                    appLabel.ifBlank { "System Telemetry / Diagnostic Service" },
                    AccessTier.SAFE_TO_RESTRICT,
                    "Background diagnostic, crash-reporting, or ad-attribution package.",
                    "No user apps require this for chat, calls, or browsing.",
                    "SAFE TO RESTRICT.",
                )
            low.startsWith("com.android.providers.") ->
                PackageInsight(
                    clean,
                    appLabel.ifBlank { "Android Content Storage Provider" },
                    if ("downloads" in low) AccessTier.SHARED_APP_ENGINE else AccessTier.SAFE_TO_RESTRICT,
                    if ("downloads" in low) "System Download Manager used by browsers and updaters." else "Local on-device database provider (media, settings, contacts, or calendar).",
                    if ("downloads" in low) "Browser & app file downloads." else "Apps read/write this database locally without needing direct internet.",
                    if ("downloads" in low) "APPROVE so file downloads complete." else "Usually SAFE TO RESTRICT direct internet access.",
                )
            low.startsWith("com.mediatek.") || low.startsWith("com.qualcomm.") ->
                PackageInsight(
                    clean,
                    appLabel.ifBlank { "Chipset Hardware Service" },
                    AccessTier.SAFE_TO_RESTRICT,
                    "Chipset vendor background service (radio/sensor helper).",
                    "Hardware radio works locally; only IMS/A-GPS helpers need network.",
                    "SAFE TO RESTRICT unless related to VoLTE (`ims`) or GPS (`location`).",
                )
            low.startsWith("com.google.android.") ->
                PackageInsight(
                    clean,
                    appLabel.ifBlank { "Google System Component" },
                    AccessTier.SHARED_APP_ENGINE,
                    "Google system app or Mainline module.",
                    "Used by Google ecosystem apps; core chat/sign-in mainly relies on Play Services (`gms`) and `gsf`.",
                    "APPROVE if you actively use this Google feature; otherwise safe to test restricting.",
                )
            low.startsWith("com.android.") ->
                PackageInsight(
                    clean,
                    appLabel.ifBlank { "Android System Component" },
                    AccessTier.SAFE_TO_RESTRICT,
                    "Standard AOSP Android system package.",
                    "Most UI/hardware `com.android.*` packages work purely on-device; only NetworkStack, CaptivePortal, Downloads, Chrome/WebView, and Phone/MMS need network.",
                    "SAFE TO RESTRICT unless you notice a specific system download or carrier feature waiting.",
                )
            else ->
                PackageInsight(
                    clean,
                    appLabel.ifBlank { clean },
                    if (isSystemApp) AccessTier.SHARED_APP_ENGINE else AccessTier.USER_OR_APP,
                    if (isSystemApp) "Pre-installed system/vendor application." else "User-installed application.",
                    "Direct network traffic for ${appLabel.ifBlank { clean }} itself (may also call Google Play Services for push notifications).",
                    "APPROVE if you want this app online; REJECT to keep it offline.",
                )
        }
    }

    fun showDependencyGuideDialog(activity: Activity) {
        val tf = SenviaPreferences.activeTypeface(activity)
        val root = LinearLayout(activity).apply {
            orientation = LinearLayout.VERTICAL
            setBackgroundColor(SenviaUiChrome.BG_ABYSS)
            setPadding(24, 20, 24, 12)
        }
        root.addView(TextView(activity).apply {
            typeface = tf; textSize = 11f; setTextColor(SenviaUiChrome.ACCENT_GOLD)
            text = "Quick Rule of Thumb for Chat (like Gemini):\n• ALLOW: Google Play Services (gms), Google Services Framework (gsf), DNS/NetworkStack, and your browser/chat app.\n• SAFE TO RESTRICT: Keyboards (Gboard), AdServices, Feedback, Bluetooth, Contacts Storage, and OEM loggers."
            setPadding(4, 0, 4, 10)
        })

        val searchEt = EditText(activity).apply {
            typeface = tf; textSize = 11.5f
            hint = "Filter by com.android.*, Play Services, chat, SMS, Wi-Fi..."
            setHintTextColor(SenviaUiChrome.MUTED_SLATE)
            setTextColor(SenviaUiChrome.TEXT_ICE)
            setSingleLine(true)
            background = SenviaUiChrome.roundedPanel(0xFF0A1D22.toInt(), SenviaUiChrome.BORDER_TEAL, 12f, 1)
            setPadding(14, 9, 14, 9)
        }
        root.addView(searchEt)

        val listCol = LinearLayout(activity).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(0, 10, 0, 10)
        }
        fun populate(qRaw: String) {
            listCol.removeAllViews()
            val q = qRaw.trim().lowercase(Locale.US)
            val hits = if (q.isEmpty()) KNOWN_PACKAGES else KNOWN_PACKAGES.filter {
                it.packageName.lowercase(Locale.US).contains(q) ||
                    it.friendlyTitle.lowercase(Locale.US).contains(q) ||
                    it.plainSummary.lowercase(Locale.US).contains(q) ||
                    it.appDependencies.lowercase(Locale.US).contains(q) ||
                    it.tier.badge.lowercase(Locale.US).contains(q)
            }
            for (info in hits) {
                val card = LinearLayout(activity).apply {
                    orientation = LinearLayout.VERTICAL
                    background = SenviaUiChrome.roundedPanel(0xFF08181C.toInt(), info.tier.borderColor, 12f, 1)
                    setPadding(12, 9, 12, 9)
                    layoutParams = LinearLayout.LayoutParams(
                        ViewGroup.LayoutParams.MATCH_PARENT,
                        ViewGroup.LayoutParams.WRAP_CONTENT,
                    ).apply { bottomMargin = 6 }
                }
                card.addView(TextView(activity).apply {
                    typeface = tf; textSize = 11f; setTextColor(Color.WHITE)
                    text = "${info.friendlyTitle}  [${info.tier.badge}]\n${info.packageName}"
                })
                card.addView(TextView(activity).apply {
                    typeface = tf; textSize = 10.2f; setTextColor(SenviaUiChrome.TEXT_ICE)
                    setPadding(0, 4, 0, 2)
                    text = "What it does: ${info.plainSummary}\nApps that depend on it: ${info.appDependencies}\nAdvice: ${info.safeAdvice}"
                })
                listCol.addView(card)
            }
        }
        searchEt.addTextChangedListener(object : TextWatcher {
            override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) = Unit
            override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) = Unit
            override fun afterTextChanged(s: Editable?) { populate(s?.toString().orEmpty()) }
        })
        populate("")

        val sv = ScrollView(activity).apply {
            layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 900)
            addView(listCol)
        }
        root.addView(sv)

        AlertDialog.Builder(activity)
            .setTitle("Android & System Package Dependency Guide")
            .setView(root)
            .setPositiveButton("Close", null)
            .show()
    }
}
