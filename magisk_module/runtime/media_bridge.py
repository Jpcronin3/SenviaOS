#!/usr/bin/env python3
'''COMP_092 — Media & EngineEarBridge hook (aural-primary, Q15.16 Lucas-Kanade optical confirmation) for SenviaOS v1.2.9.'''
ENGINE_EAR_MODE = "aural_primary_optical_confirm"

def get_bridge_config() -> dict:
    return {
        "version": "1.2.9",
        "mode": ENGINE_EAR_MODE,
        "primary": "aural",
        "confirmation": "optical",
        "optical_flow": "q15_16_lucas_kanade",
    }
