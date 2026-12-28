SenviaGuard upgrade bundle (conservative, fail-closed)

Run from SenviaShellApp project root with the .py and .kt files together:
  python3 senvia_guard_upgrade.py --check
  python3 senvia_guard_upgrade.py --apply

Implemented in the installer:
 G1: reject invalid canonical ports; add pure policy evaluator.
 G2: prevent saved ALLOW from skipping destination containment in packet callback.
 G5: expire/cap retained connection observations.
 G6: replace unverified healthy/PASS assertion with INFO and explicit limitations.

NOT YET INTEGRATED:
 G1: connect pure policy evaluator to actual VPN enforcement path.
 G2: bind DNS resolution to the address actually connected (DNS rebinding protection).
 G3: transactional dual-store rule repository and migration.
 G4: actual firewall apply acknowledgments and socket attribution.
 G5: broader lock redesign and cancellation.
 G6: comprehensive structured audit evidence.
 G7: redesigned UI panels.

Important: The source may differ from the conversation. If --check fails, no files are written.
Do not claim that the above changes prove firewall enforcement. Run Gradle compilation and device tests.
Rollback: restore SenviaGuardEngine.kt from the timestamped .guard_backup_* file,
and remove SenviaGuardPolicyV3.kt if it was newly installed.
