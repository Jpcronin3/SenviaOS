package com.senvia.workspace.audio

import java.io.File

/**
 * Permanent 18-Domain POTOS-to-SenviaOS Concept-to-Code-to-Test Regression Registry.
 *
 * Pure Kotlin (zero `android.*`, zero `org.json.*`) so host JVM tests verify on every build
 * that every domain binds to existing Android source files, symbols, Linux counterparts,
 * JUnit test methods, and explicit ethical/privacy boundary rules.
 */
object PotosConceptTraceabilityRegistry {
    enum class AuditEvidenceCategory(val label: String) {
        CODE_VERIFIED("CODE_VERIFIED"),
        PARTIAL_HARDWARE_GATED("PARTIAL_HARDWARE_GATED"),
        BOUNDED_SPEC_CONTRACT("BOUNDED_SPEC_CONTRACT"),
    }

    data class DomainTraceRecord(
        val id: String,
        val domainName: String,
        val checklistItem: String,
        val category: AuditEvidenceCategory,
        val androidFile: String,
        val androidSymbol: String,
        val linuxFile: String,
        val testMethodName: String,
        val boundaryRule: String,
    )

    val DOMAINS_18: List<DomainTraceRecord> = listOf(
        DomainTraceRecord(
            id = "D01",
            domainName = "Biometric authentication",
            checklistItem = "P0",
            category = AuditEvidenceCategory.CODE_VERIFIED,
            androidFile = "SenviaOS/app/src/main/java/com/senvia/workspace/ui/SenviaCustomLockScreen.kt",
            androidSymbol = "requestDismissKeyguard",
            linuxFile = "linux/senvia_xfce_hud.py",
            testMethodName = "potos18DomainConceptToCodeToTestTraceabilityAndP0AuditTest",
            boundaryRule = "Delegate PIN/pattern/biometric verification to platform OS Keyguard; never store raw biometric templates.",
        ),
        DomainTraceRecord(
            id = "D02",
            domainName = "Physiological sensing",
            checklistItem = "P0",
            category = AuditEvidenceCategory.PARTIAL_HARDWARE_GATED,
            androidFile = "SenviaOS/app/src/main/java/com/senvia/workspace/audio/PotosSensorValidationAndPrivacy.kt",
            androidSymbol = "PotosPpgSignalValidator",
            linuxFile = "linux/potos_biometric_hub.py",
            testMethodName = "potosPpgValidatorBleHrsParserAndZeroRetentionPrivacyTest",
            boundaryRule = "Accept MEASURED_VALIDATED only when SQI >= 0.65f and >= 3 RR intervals; BLE strap loop requires hardware testing.",
        ),
        DomainTraceRecord(
            id = "D03",
            domainName = "Sentia user-state engine",
            checklistItem = "P1",
            category = AuditEvidenceCategory.CODE_VERIFIED,
            androidFile = "SenviaOS/app/src/main/java/com/senvia/workspace/audio/SentiaUserStateAndSystemHeart.kt",
            androidSymbol = "SentiaUserStateModel",
            linuxFile = "linux/senvia_sentia_brain_studio.py",
            testMethodName = "potos18DomainConceptToCodeToTestTraceabilityAndP0AuditTest",
            boundaryRule = "Heuristics (driving/sleep) are provisional estimates overridden immediately by manual user posture selection.",
        ),
        DomainTraceRecord(
            id = "D04",
            domainName = "Personality-informed dialogue",
            checklistItem = "P1",
            category = AuditEvidenceCategory.BOUNDED_SPEC_CONTRACT,
            androidFile = "SenviaOS/app/src/main/java/com/senvia/workspace/audio/PotosHumanCoordinationHub.kt",
            androidSymbol = "PotosCommunicationStyle",
            linuxFile = "linux/potos_biometric_hub.py",
            testMethodName = "potosFourSpokeCoordinationHubAndGapRegistryTest",
            boundaryRule = "Opt-in user communication/learning style preference + classical psychology library; covert psychological profiling forbidden.",
        ),
        DomainTraceRecord(
            id = "D05",
            domainName = "Persistent memory",
            checklistItem = "P0",
            category = AuditEvidenceCategory.CODE_VERIFIED,
            androidFile = "SenviaOS/app/src/main/java/com/senvia/workspace/audio/SentiaUserStateAndSystemHeart.kt",
            androidSymbol = "SentiaUserMemoryAndCareEngine",
            linuxFile = "linux/senvia_sentia_brain_studio.py",
            testMethodName = "potos18DomainConceptToCodeToTestTraceabilityAndP0AuditTest",
            boundaryRule = "App-private filesDir only, 30-day TTL, passive capture OFF by default, physiological telemetry always rejected.",
        ),
        DomainTraceRecord(
            id = "D06",
            domainName = "Animated system heart",
            checklistItem = "P0",
            category = AuditEvidenceCategory.CODE_VERIFIED,
            androidFile = "SenviaOS/app/src/main/java/com/senvia/workspace/audio/PotosBiometricBootAndVisor.kt",
            androidSymbol = "HeartDisplayMode",
            linuxFile = "linux/senvia_xfce_hud.py",
            testMethodName = "potos18DomainConceptToCodeToTestTraceabilityAndP0AuditTest",
            boundaryRule = "Separate SYS•SYN synthetic telemetry heart wave strictly from SYS•TAP tactile and SYS•BIO validated heart readings.",
        ),
        DomainTraceRecord(
            id = "D07",
            domainName = "Biometric boot synchronization",
            checklistItem = "P0",
            category = AuditEvidenceCategory.PARTIAL_HARDWARE_GATED,
            androidFile = "SenviaOS/app/src/main/java/com/senvia/workspace/audio/PotosBiometricBootAndVisor.kt",
            androidSymbol = "PotosKuramotoHeartEntrainer",
            linuxFile = "tools/generate_bootanimation.py",
            testMethodName = "potosKuramotoHeartEntrainmentAndConsentGovernanceTest",
            boundaryRule = "Phase 1 SurfaceFlinger boot animation is pre-SensorService synthetic 72->64 BPM; Phase 2 post-launch visor enables opt-in sync.",
        ),
        DomainTraceRecord(
            id = "D08",
            domainName = "Adaptive light and color",
            checklistItem = "P1",
            category = AuditEvidenceCategory.CODE_VERIFIED,
            androidFile = "SenviaOS/app/src/main/java/com/senvia/workspace/ui/SenviaAmbientThemeOverlayView.kt",
            androidSymbol = "currentAmbientWashArgb",
            linuxFile = "linux/bin/senvia-display-ctl",
            testMethodName = "potosKuramotoHeartEntrainmentAndConsentGovernanceTest",
            boundaryRule = "Opt-in toggleable Kelvin wash (2200..5400K) informed by real Sensor.TYPE_LIGHT with low-lux rest safety.",
        ),
        DomainTraceRecord(
            id = "D09",
            domainName = "Full-field visor and HUD",
            checklistItem = "P1",
            category = AuditEvidenceCategory.PARTIAL_HARDWARE_GATED,
            androidFile = "SenviaOS/app/src/main/java/com/senvia/workspace/audio/PotosBiometricBootAndVisor.kt",
            androidSymbol = "PotosBiometricVisorOverlay",
            linuxFile = "linux/senvia_xfce_hud.py",
            testMethodName = "potosPpgValidatorBleHrsParserAndZeroRetentionPrivacyTest",
            boundaryRule = "Interactive visor & TalkBack verified; Oct 25 2025 PDF comparison awaits local archive copy in docs/archive/potos/.",
        ),
        DomainTraceRecord(
            id = "D10",
            domainName = "Expressive glyph and ASCII system",
            checklistItem = "P1",
            category = AuditEvidenceCategory.CODE_VERIFIED,
            androidFile = "SenviaOS/app/src/main/java/com/senvia/workspace/audio/PotosBiometricBootAndVisor.kt",
            androidSymbol = "VISOR_GLYPHS",
            linuxFile = "linux/senvia_sentia_brain_studio.py",
            testMethodName = "potosKuramotoHeartEntrainmentAndConsentGovernanceTest",
            boundaryRule = "Shared 6-glyph shimmering visor ring, Braille heart export, and SENVIA_ASCII_EXPRESSION_V1 state tags without claiming emotions.",
        ),
        DomainTraceRecord(
            id = "D11",
            domainName = "Grove ecology and physics",
            checklistItem = "P1",
            category = AuditEvidenceCategory.CODE_VERIFIED,
            androidFile = "SenviaOS/app/src/main/java/com/senvia/workspace/grove/SanctuaryGroveSimulation.kt",
            androidSymbol = "SanctuaryGroveSimulation",
            linuxFile = "linux/src/senvia_quadrivium_grove.c",
            testMethodName = "openWorldEighteenAreasCraftLineageAndStylusStudioSsd001Audit",
            boundaryRule = "Deterministic sector coordinates and physical units across 18 connected biomes and stewardship craft cycles.",
        ),
        DomainTraceRecord(
            id = "D12",
            domainName = "Alpheu-Vision reconstruction",
            checklistItem = "P2",
            category = AuditEvidenceCategory.PARTIAL_HARDWARE_GATED,
            androidFile = "SenviaOS/app/src/main/java/com/senvia/workspace/cad/SenviaCompositeImageModelingWorkflow.kt",
            androidSymbol = "processCompositeImageWorkflow",
            linuxFile = "linux/senvia_stylus_studio.py",
            testMethodName = "potos18DomainConceptToCodeToTestTraceabilityAndP0AuditTest",
            boundaryRule = "Android Sobel/DoG/flow + watertight relief mesh (openBoundaryEdges == 0); native Linux Alpheu-Vision daemon still pending.",
        ),
        DomainTraceRecord(
            id = "D13",
            domainName = "Glyphstream provenance",
            checklistItem = "P2",
            category = AuditEvidenceCategory.CODE_VERIFIED,
            androidFile = "SenviaOS/app/src/main/java/com/senvia/workspace/glyphstream/GlyphstreamIntegrity.kt",
            androidSymbol = "GlyphstreamIntegrityEvaluator",
            linuxFile = "linux/senvia_glyphstream_bus.py",
            testMethodName = "potos18DomainConceptToCodeToTestTraceabilityAndP0AuditTest",
            boundaryRule = "Android GS/1 evidence ledger + Linux chained SHA-256 JSONL with deterministic tamper detection verified in self-test.",
        ),
        DomainTraceRecord(
            id = "D14",
            domainName = "Heritage and education",
            checklistItem = "P2",
            category = AuditEvidenceCategory.CODE_VERIFIED,
            androidFile = "SenviaOS/app/src/main/java/com/senvia/workspace/grove/PotosHeritageGovernance.kt",
            androidSymbol = "ConsentState",
            linuxFile = "linux/senvia_sentia_brain_studio.py",
            testMethodName = "potos18DomainConceptToCodeToTestTraceabilityAndP0AuditTest",
            boundaryRule = "8-state cultural consent model where UNKNOWN != OPEN, Sacred != Public, and SOURCE layer is immutable.",
        ),
        DomainTraceRecord(
            id = "D15",
            domainName = "Engine Ear adaptive audio",
            checklistItem = "P1",
            category = AuditEvidenceCategory.CODE_VERIFIED,
            androidFile = "SenviaOS/app/src/main/java/com/senvia/workspace/audio/SenviaAudioBeatSyncAndBpmEngine.kt",
            androidSymbol = "syncMasterBpmToValidatedPotosHeart",
            linuxFile = "linux/potos_biometric_hub.py",
            testMethodName = "potosFourSpokeCoordinationHubAndGapRegistryTest",
            boundaryRule = "Adaptive heart-to-BPM sync is opt-in (default OFF) and strictly rejects readings with SQI < 0.65f.",
        ),
        DomainTraceRecord(
            id = "D16",
            domainName = "Biometric privacy and consent",
            checklistItem = "P0",
            category = AuditEvidenceCategory.CODE_VERIFIED,
            androidFile = "SenviaOS/app/src/main/java/com/senvia/workspace/audio/PotosSensorValidationAndPrivacy.kt",
            androidSymbol = "PotosPrivacyAndRetentionGuard",
            linuxFile = "linux/potos_biometric_hub.py",
            testMethodName = "potosPpgValidatorBleHrsParserAndZeroRetentionPrivacyTest",
            boundaryRule = "Zero disk retention for physiological samples (RAM / /dev/shm only) and one-tap zeroize revocation across sensors and memory.",
        ),
        DomainTraceRecord(
            id = "D17",
            domainName = "Cross-platform parity",
            checklistItem = "P1",
            category = AuditEvidenceCategory.PARTIAL_HARDWARE_GATED,
            androidFile = "SenviaOS/app/src/main/java/com/senvia/workspace/audio/SentiaMindTriadStatespaceAndLegend.kt",
            androidSymbol = "SentiaTriadStateSpaceEngine",
            linuxFile = "linux/os_builder/build_senvia_sfs.sh",
            testMethodName = "sentiaTriadStateSpaceVectorsScenariosAndLegendAudit",
            boundaryRule = "Linux SFS builder now stages potos_biometric_hub.py, senvia_stylus_studio.py, senvia_tvm_shinbashira.c (v1.8.5); ISO boot tests require HW.",
        ),
        DomainTraceRecord(
            id = "D18",
            domainName = "Unified implementation traceability",
            checklistItem = "P2",
            category = AuditEvidenceCategory.BOUNDED_SPEC_CONTRACT,
            androidFile = "SenviaOS/app/src/main/java/com/senvia/workspace/audio/PotosConceptTraceabilityRegistry.kt",
            androidSymbol = "verifyRegistryAgainstWorkspace",
            linuxFile = "linux/os_builder/verify_os_builder.py",
            testMethodName = "potos18DomainConceptToCodeToTestTraceabilityAndP0AuditTest",
            boundaryRule = "Automated JUnit regression test fails immediately if any domain's Android file, symbol, Linux file, or bound test goes missing.",
        ),
    )

    fun verifyRegistryAgainstWorkspace(repoRoot: File): List<String> {
        val errors = ArrayList<String>()
        val testFile = File(repoRoot, "SenviaOS/app/src/test/java/com/senvia/workspace/SenviaSimAndLibraryUpgradesTest.kt")
        val testSrc = if (testFile.isFile) testFile.readText() else ""
        if (DOMAINS_18.size != 18) errors.add("Expected 18 domains, found ${DOMAINS_18.size}")
        val seenIds = HashSet<String>()
        for (rec in DOMAINS_18) {
            if (!seenIds.add(rec.id)) errors.add("Duplicate domain id: ${rec.id}")
            val af = File(repoRoot, rec.androidFile)
            if (!af.isFile) {
                errors.add("${rec.id}: missing Android file ${rec.androidFile}")
            } else if (!af.readText().contains(rec.androidSymbol)) {
                errors.add("${rec.id}: symbol '${rec.androidSymbol}' not found in ${rec.androidFile}")
            }
            val lf = File(repoRoot, rec.linuxFile)
            if (!lf.isFile) {
                errors.add("${rec.id}: missing Linux/tool file ${rec.linuxFile}")
            }
            if (!testSrc.contains("fun ${rec.testMethodName}(")) {
                errors.add("${rec.id}: missing JUnit test method fun ${rec.testMethodName}(")
            }
        }
        return errors
    }
}
