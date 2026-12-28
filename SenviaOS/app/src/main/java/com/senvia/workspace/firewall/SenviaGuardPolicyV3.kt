package com.senvia.workspace.firewall

/** Pure policy evaluator. A decision is not proof that a VPN rule was enforced. */
object SenviaGuardPolicyV3 {
    enum class Decision { ALLOW, DENY, REQUIRE_APPROVAL }
    enum class Posture { SOVEREIGN_STRICT, BALANCED_SHIELD, LAN_DEV_STUDIO, AIRGAP_LOCKDOWN }
    enum class Evidence { POLICY_ONLY, APPLY_REQUESTED, APPLIED_CONFIRMED, UNAVAILABLE }
    data class Input(
        val packageName: String,
        val protocol: String,
        val port: Int,
        val isSystemPackage: Boolean,
        val destinationDenied: Boolean,
        val destinationVerified: Boolean,
        val globalRule: Boolean?,
        val appRule: Boolean?,
        val posture: Posture,
        val approvedLocalDevelopment: Boolean = false
    )
    data class Result(val decision: Decision, val reason: String,
                      val evidence: Evidence = Evidence.POLICY_ONLY)
    fun evaluate(i: Input): Result {
        if (i.packageName.isBlank() || i.protocol.uppercase() !in setOf("TCP", "UDP", "TCP6", "UDP6") || i.port !in 1..65535)
            return Result(Decision.DENY, "INVALID_REQUEST")
        if (i.globalRule == false) return Result(Decision.DENY, "GLOBAL_DENY")
        if (i.appRule == false) return Result(Decision.DENY, "APP_DENY")
        if (!i.destinationVerified) return Result(Decision.DENY, "DESTINATION_UNVERIFIED")
        if (i.destinationDenied && !i.approvedLocalDevelopment)
            return Result(Decision.DENY, "DESTINATION_CONTAINMENT")
        if (i.posture == Posture.AIRGAP_LOCKDOWN)
            return Result(Decision.DENY, "AIRGAP")
        if (i.posture == Posture.SOVEREIGN_STRICT && !i.isSystemPackage && i.appRule != true)
            return Result(Decision.DENY, "STRICT_DEFAULT_DENY")
        if (i.appRule == true) return Result(Decision.ALLOW, "EXPLICIT_ALLOW")
        if (i.posture == Posture.LAN_DEV_STUDIO && i.approvedLocalDevelopment)
            return Result(Decision.ALLOW, "LOCAL_DEV_EXCEPTION")
        if (i.isSystemPackage) return Result(Decision.ALLOW, "SYSTEM_DEFAULT")
        return Result(Decision.REQUIRE_APPROVAL, "UNKNOWN_APP")
    }
}
