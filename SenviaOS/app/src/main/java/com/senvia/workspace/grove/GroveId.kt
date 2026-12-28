package com.senvia.workspace.grove

@JvmInline
value class GroveId(val value: String) {
    init {
        require(value.isNotBlank() && ':' in value && '/' !in value && '\u0000' !in value) {
            "Invalid GroveId: expected '<namespace>:<slug>'"
        }
    }

    fun forkedForUser(): GroveId =
        if (value.endsWith("@user")) this else GroveId("$value@user")
}

@JvmInline
value class GroveProposalId(val value: String) {
    init {
        require(value.isNotBlank() && '/' !in value && '\u0000' !in value) {
            "Invalid GroveProposalId"
        }
    }
}
