# SenviaOS Allocator Code-to-Spec Mapping Document

This document establishes a formal, 1-to-1 semantic mapping between the TLA+ specification actions defined in `SenviaAllocator.tla` and the concrete C/C++ APIs of the **SenviaOS Physical Compute Layer / SFS (Senvia File System)**.

---

## 1. State Mapping Specifications

The global variables in the TLA+ specification map directly onto the active memory states and filesystem directories of SenviaOS:

| TLA+ Variable | C/C++ System Counterpart | Structural Purpose |
| :--- | :--- | :--- |
| `AllocMap` | `Senvia::SFS::SfsAllocator::block_bitmap` | Core memory heap representing active allocations (0 = free, 1 = allocated). |
| `FreeList` | Dynamic cache of idle blocks/sectors | Tracks available 5 MHz logic computing lanes or SFS disk sectors. |
| `Journal` | `.jan/LEDGER.csv` / SFS directory table | Append-only serialized record database of committed engrams. |
| `Threads` | Dynamic task scheduler threads | Active execution threads executing under specific Quadpartite roles. |
| `CrashFlag` | Hardware reboot/interlock interrupt | System-level state tracking kernel panics or power outages. |

---

## 2. Action Mapping Specifications

### Action 1: `Init` -> `senvia_init_universal_fabric()`
*   **Spec Logic**: Initializes all blocks in `AllocMap` to `"free"`, loads all indices into `FreeList`, and sets all threads to `"idle"`.
*   **C++ Execution**: Clears active allocation bitmaps, boots the hardware abstraction layer (HAL) to scan for UHD/SDR devices, and registers default computing lanes.

### Action 2: `Alloc(t)` -> `senvia_create_buffer()` / `learn_new_signal()`
*   **Spec Logic**: Thread `t` transitions from `"idle"` to `"allocating"`, appends an `"alloc"` record to `Journal`, and updates `AllocMap` for the chosen block.
*   **C++ Execution**: A processing thread requests a frequency lane (e.g. `OP_XOR` allocating `ZONE_24G_LANE_0`). The Spectrum Manager locks the lane, assigns a unique job ID, and updates the active allocation table.

### Action 3: `Free(t)` -> `forget_files_by_type()` / Garbage Collection
*   **Spec Logic**: Thread `t` transitions to `"freeing"`, appends `"free"` to `Journal`, and restores the block to `FreeList` and `AllocMap`.
*   **C++ Execution**: The system releases the frequency lane (or deletes `.blm` engrams during introspection sweeps) and marks the block as `IDLE` in the active bitmap pool.

### Action 4: `Crash` -> System-wide Interrupt/Power Loss
*   **Spec Logic**: Sets `CrashFlag` to `TRUE`, freezing all states.
*   **C++ Execution**: Models a catastrophic hardware interruption or sudden power loss, disrupting active volatile CPU registers.

### Action 5: `Recover` -> `germinate()` Memory Rebuild
*   **Spec Logic**: Replays `Journal` sequentially to reconstruct `AllocMap` and `FreeList`, and resets all thread states to `"idle"`.
*   **C++ Execution**: At boot time, SFS executes `germinate()`, scanning `./memory/registry/` for `.blm` engrams, validating their PRNG signatures, and hot-reloading them into active memory.

---

## 3. High-Assurance Invariant Proofs

*   **`NoDoubleAlloc`**: Guarantees that two concurrent threads cannot compile or allocate the same 5 MHz frequency block or SFS sector, preventing wave interference corruption.
*   **`NoDoubleFree`**: Prevents double-free faults during memory garbage collections.
*   **`DurableInvariant`**: Proves that your filesystem's active state is always a deterministic, uncorrupted replay of the committed engrams recorded in the append-only ledger database.
