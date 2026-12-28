# Scroll of the Mechanic's & Electrician's Trained Ear — Engines, Electric Motors & Drift

## 1. Per-Machine Baseline Isolation
Every machine has its own normal acoustic voice: a `3,450 RPM` 2-pole `60 Hz` AC bench grinder, a `BLDC` hub motor driven by a `PWM` inverter, a portable `3,600 RPM` generator, and a manual-transmission truck cannot share a single drift baseline. Isolating each named machine in its own archetype slot ensures that `200 ms` confirmation and drift alerts reflect real changes in *that* specific machine.

## 2. Internal Combustion Powertrain Grammar (`COMP_093..COMP_099`)
- **RPM Climb -> Clutch Release (Uncouple) -> Free-Rev Drop -> Friction Bite & Re-engage**:
  - Knocks vanishing immediately on uncouple implicate torque-loaded rod/main clearances or combustion detonation (`COMP_094`).
  - `1.5–4.5 kHz` whine appearing *only* while disengaged isolates clutch release (throwout) or pilot bearings (`COMP_093`).
  - Growing slip duration (`+90 ms` or more) or low-frequency shudder during bite indicates disc glazing or pressure-plate hot spots (`COMP_093`).

## 3. Electric Motor & Generator Acoustic Physics (`COMP_101..COMP_104`)
- **AC Induction Motors (`60 Hz` / `50 Hz`, Single-Phase & Three-Phase, `COMP_101`)**:
  - **The Power-Cut Coast Test**: `2 * f_line` (`120 Hz` / `100 Hz`) electromagnetic stator magnetostriction hum **vanishes the instant power switches off**, whereas mechanical rotor unbalance (`1x f_r`) and dry rolling-element bearing noise **coast down gradually** with shaft speed.
  - **Start-Capacitor / Single-Phase Locked-Rotor Stall Buzz**: Powering on into a loud, flat `120 Hz` / `100 Hz` hum with zero upward `RPM_CLIMB` spin-up warns of an open start capacitor, stuck centrifugal switch, lost phase, or seized load—shut off immediately before stator windings overheat.
  - **Broken Rotor Bar Slip-Beat (`2 * s * f_line`)**: A rhythmic `1–6 Hz` slow pulsing ("wah-wah" amplitude modulation) riding on the steady motor hum under load indicates rotor-bar or end-ring resistance asymmetry.
- **BLDC, PMSM, VFD Spindles & Brushed Universal Motors (`COMP_102..COMP_103`)**:
  - **BLDC / VFD Phase-Loss or Hall Cogging (`COMP_102`)**: Stuttering torque ripple and ratcheting on takeoff indicates a missing inverter phase leg, loose motor phase bullet connector, or faulty Hall/encoder edge; frosted `2–4 kHz` raceway fluting whine on VFD motors points to shaft-voltage EDM bearing pitting.
  - **Brushed Universal / DC Commutator Arcing (`COMP_103`)**: High-crest broadband `2–7 kHz` frying/crackling alongside `N_bars * f_r` bar-pass whine under load points to worn carbon brushes, weak brush springs, high mica, or a shorted armature turn.
- **Generators & Air Compressors (`COMP_104`)**:
  - Governor droop & recovery time across a sudden electrical kW step separates healthy throttle/AVR response from a surging carburetor jet or overloaded stator; post-shutoff unloader hiss verifies tank check-valve seating.
