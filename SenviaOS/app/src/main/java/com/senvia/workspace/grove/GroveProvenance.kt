package com.senvia.workspace.grove

sealed interface GroveProvenance {
    val kindWire: String
    val refWire: String

    data class VendorSeed(val version: String) : GroveProvenance {
        override val kindWire: String = "VENDOR_SEED"
        override val refWire: String = version
    }

    data class UserCreated(val createdAtMs: Long, val derivedFrom: GroveId? = null) : GroveProvenance {
        override val kindWire: String = "USER_CREATED"
        override val refWire: String = derivedFrom?.value ?: "user:$createdAtMs"
    }

    data class Imported(val source: String, val importedAtMs: Long) : GroveProvenance {
        override val kindWire: String = "IMPORTED"
        override val refWire: String = "$source@$importedAtMs"
    }

    data class Generated(
        val engine: String,
        val model: String,
        val createdAtMs: Long,
        val proposalRef: String = "",
    ) : GroveProvenance {
        override val kindWire: String = "GENERATED"
        override val refWire: String = if (proposalRef.isNotEmpty()) {
            "$proposalRef|$engine:$model"
        } else {
            "$engine:$model@$createdAtMs"
        }
    }

    companion object {
        fun fromStorage(kind: String, ref: String, createdAtMs: Long, derivedFrom: String?): GroveProvenance =
            when (kind) {
                "VENDOR_SEED" -> VendorSeed(version = ref)
                "USER_CREATED" -> UserCreated(
                    createdAtMs = createdAtMs,
                    derivedFrom = derivedFrom?.takeIf { it.isNotBlank() }?.let { GroveId(it) },
                )
                "IMPORTED" -> Imported(
                    source = ref.substringBefore('@'),
                    importedAtMs = ref.substringAfter('@', "").toLongOrNull() ?: createdAtMs,
                )
                "GENERATED" -> {
                    val prop = if ('|' in ref) ref.substringBefore('|') else ""
                    val engPart = ref.substringAfter('|').substringBefore('@')
                    val eng = engPart.substringBefore(':', "local")
                    val mdl = engPart.substringAfter(':', "unknown")
                    Generated(engine = eng, model = mdl, createdAtMs = createdAtMs, proposalRef = prop)
                }
                else -> Imported(source = ref, importedAtMs = createdAtMs)
            }
    }
}
