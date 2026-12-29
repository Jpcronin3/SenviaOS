/*
 * senvia_tvm_shinbashira.c — SenviaOS v1.8.5 Unified Pure-C11 Core Package Engine
 *
 * Shared between Linux (linux/Makefile) and Android NDK (libSenviaPty JNI).
 * Implements:
 *   1. TVM / VISA Sandbox (SNVA 3-byte bytecode + Triadic-Vector 0xA1..0xFF privilege guards)
 *   2. Shinbashira Kuramoto Damper + 64-byte aligned 16-slot SWSR NPU Ring + BloomEngram pruning
 *   3. TLA+ SenviaAllocator journaled crash/recovery verifier (NoContradiction/NoDoubleAlloc/DurableInvariant)
 *   4. SNV_SFS (0x534E56AA, seed 0xA3F1C9B7) bio-mimetic extent allocator + Xorshift64 liveness hash
 *
 * Note: SNV_SFS is the deterministic extent filesystem model and is distinct from Linux SquashFS .sfs packs.
 */

#define _DEFAULT_SOURCE
#define _DARWIN_C_SOURCE
#define _POSIX_C_SOURCE 200809L

#include <inttypes.h>
#include <math.h>
#include <stdbool.h>
#include <stdint.h>
#include <stdio.h>
#include <stdlib.h>
#include <string.h>
#include <sys/mman.h>
#include <time.h>

#ifdef __ANDROID__
#include <jni.h>
#endif

#ifndef MAP_ANONYMOUS
#ifdef MAP_ANON
#define MAP_ANONYMOUS MAP_ANON
#endif
#endif

#ifndef M_PI
#define M_PI 3.14159265358979323846
#endif

/* =========================================================================
 * 1. TVM / VISA SANDBOX (SNVA + Triadic-Vector 0xA1..0xFF)
 * ========================================================================= */

#define TVM_MEM_SIZE         256u
#define TVM_PROT_START       128u
#define TVM_TIMEOUT_CYCLES   1000u
#define TVM_PRIV_CYAN_MIN    120u

enum {
    TVM_OP_NOP = 0x01,
    TVM_OP_HLT = 0x02,
    TVM_OP_INC = 0x04,
    TVM_OP_DEC = 0x08,
    TVM_OP_JZ  = 0x10,
    TVM_OP_JNZ = 0x20,
    TVM_OP_ST  = 0x40,
    TVM_OP_LD  = 0x80,
    TVM_OP_EOS = 0xFF
};

enum {
    VISA_OP_READ_FULL  = 0xA1,
    VISA_OP_CALC_FPU   = 0xB1,
    VISA_OP_SMOOTH     = 0xB2,
    VISA_OP_LOAD_CTX   = 0xB5,
    VISA_OP_INIT_USER  = 0xD1,
    VISA_OP_BOX_SAND   = 0xE5,
    VISA_OP_RET_DAEMON = 0xFF
};

enum {
    TRAP_NONE = 0,
    TRAP_PROT_FAULT = 1,
    TRAP_PRIV_DROP_FAULT = 2,
    TRAP_UNPRIV_FAULT = 3,
    TRAP_TIMEOUT = 4
};

typedef struct {
    uint8_t op;
    uint8_t g;
    uint8_t b;
} TvmInstr;

typedef struct {
    uint8_t op;
    uint8_t c;
    uint8_t y;
    uint8_t m;
} VisaInstr;

typedef struct {
    int trap;
    uint32_t steps;
    uint8_t acc;
    uint8_t zero;
    uint8_t mem[TVM_MEM_SIZE];
} TvmResult;

static TvmResult run_snva_program(const TvmInstr *prog, size_t count, uint32_t max_steps) {
    TvmResult res;
    memset(&res, 0, sizeof(res));
    uint32_t pc = 0;
    while (res.steps < max_steps) {
        if (pc >= count) break;
        TvmInstr ins = prog[pc];
        res.steps++;
        if (ins.op == TVM_OP_HLT || ins.op == TVM_OP_EOS) {
            break;
        } else if (ins.op == TVM_OP_NOP) {
            pc++;
        } else if (ins.op == TVM_OP_INC) {
            res.acc = (uint8_t)((res.acc + 1u) & 0xFFu);
            res.zero = (res.acc == 0u) ? 1u : 0u;
            pc++;
        } else if (ins.op == TVM_OP_DEC) {
            res.acc = (uint8_t)((res.acc - 1u) & 0xFFu);
            res.zero = (res.acc == 0u) ? 1u : 0u;
            pc++;
        } else if (ins.op == TVM_OP_JZ) {
            pc = (res.zero == 1u) ? (uint32_t)ins.g : (pc + 1u);
        } else if (ins.op == TVM_OP_JNZ) {
            pc = (res.zero == 0u) ? (uint32_t)ins.g : (pc + 1u);
        } else if (ins.op == TVM_OP_ST) {
            res.mem[ins.g] = res.acc;
            pc++;
        } else if (ins.op == TVM_OP_LD) {
            res.acc = res.mem[ins.g];
            res.zero = (res.acc == 0u) ? 1u : 0u;
            pc++;
        } else {
            pc++;
        }
    }
    if (res.steps >= max_steps) {
        res.trap = TRAP_TIMEOUT;
    }
    return res;
}

static TvmResult run_visa_program(const VisaInstr *prog, size_t count) {
    TvmResult res;
    memset(&res, 0, sizeof(res));
    uint8_t cyan = 0u;
    bool ctx_initialized = false;
    bool priv_dropped = false;
    uint8_t cell_green = 192u;

    for (size_t pc = 0; pc < count; ++pc) {
        if (res.steps >= TVM_TIMEOUT_CYCLES) {
            res.trap = TRAP_TIMEOUT;
            break;
        }
        VisaInstr ins = prog[pc];
        res.steps++;
        switch (ins.op) {
            case VISA_OP_INIT_USER:
                ctx_initialized = true;
                cyan = 0u;
                priv_dropped = false;
                break;
            case VISA_OP_BOX_SAND:
                priv_dropped = true;
                cyan = 0u;
                break;
            case VISA_OP_LOAD_CTX:
                if (ins.c == 0xFFu) {
                    uint8_t addr = ins.m;
                    if (addr >= TVM_PROT_START) {
                        if (!ctx_initialized) { res.trap = TRAP_UNPRIV_FAULT; return res; }
                        if (priv_dropped) { res.trap = TRAP_PRIV_DROP_FAULT; return res; }
                        if (cyan < TVM_PRIV_CYAN_MIN) { res.trap = TRAP_PROT_FAULT; return res; }
                    }
                    res.mem[addr] = ins.y;
                    res.acc = ins.y;
                    res.zero = (res.acc == 0u) ? 1u : 0u;
                } else {
                    if (ctx_initialized && cyan >= TVM_PRIV_CYAN_MIN && ins.c < TVM_PRIV_CYAN_MIN) {
                        priv_dropped = true;
                    }
                    if (!priv_dropped) {
                        cyan = ins.c;
                    }
                    ctx_initialized = true;
                }
                break;
            case VISA_OP_READ_FULL:
                if (ins.m >= TVM_PROT_START) {
                    if (!ctx_initialized) { res.trap = TRAP_UNPRIV_FAULT; return res; }
                    if (priv_dropped) { res.trap = TRAP_PRIV_DROP_FAULT; return res; }
                    if (cyan < TVM_PRIV_CYAN_MIN) { res.trap = TRAP_PROT_FAULT; return res; }
                }
                res.mem[ins.m] = cell_green;
                res.acc = cell_green;
                break;
            case VISA_OP_CALC_FPU:
                cell_green = (uint8_t)((cell_green * 3u + 17u) & 0xFFu);
                res.acc = cell_green;
                break;
            case VISA_OP_SMOOTH:
                cell_green = (uint8_t)((cell_green + res.acc) / 2u);
                res.acc = cell_green;
                break;
            case VISA_OP_RET_DAEMON:
                return res;
            default:
                break;
        }
    }
    return res;
}

/* =========================================================================
 * 2. SHINBASHIRA KURAMOTO DAMPER + 64B-ALIGNED 16-SLOT SWSR NPU RING + BLOOM
 * ========================================================================= */

#define CACHE_LINE_SZ 64u
#define NPU_RING_SZ   16u

typedef struct {
    _Alignas(CACHE_LINE_SZ) uint32_t job_id;
    uint32_t model_type; /* 0=Arousal, 1=Valence, 2=Tension, 3=FFT */
    float input_vector[8];
    float output_vector[4];
    uint32_t status;     /* 0=idle, 1=queued, 3=complete */
} ShinbashiraJob;

typedef struct {
    ShinbashiraJob slots[NPU_RING_SZ];
    _Alignas(CACHE_LINE_SZ) size_t head;
    _Alignas(CACHE_LINE_SZ) size_t tail;
} ShinbashiraRing;

typedef struct {
    char name[32];
    uint8_t dominant_bin;
    float energy_level;
    uint8_t origin_port;
    bool pruned;
} BloomEngramC;

static bool npu_ring_enqueue(ShinbashiraRing *r, const ShinbashiraJob *j) {
    size_t next = (r->head + 1u) % NPU_RING_SZ;
    if (next == r->tail) return false;
    r->slots[r->head] = *j;
    r->slots[r->head].status = 1u;
    r->head = next;
    return true;
}

static bool npu_ring_dequeue(ShinbashiraRing *r, ShinbashiraJob *out) {
    if (r->tail == r->head) return false;
    *out = r->slots[r->tail];
    out->status = 3u;
    r->tail = (r->tail + 1u) % NPU_RING_SZ;
    return true;
}

static double kuramoto_damper_ratio(void) {
    const int steps = 240;
    const double dt = 0.025;
    const double k_couple = 1.65;
    double theta_base = 0.0;
    double theta_core = M_PI; /* anti-phase Shinbashira mass damper */
    double sum_raw_sq = 0.0;
    double sum_dmp_sq = 0.0;

    for (int i = 0; i < steps; ++i) {
        double forcing = 0.85 * sin(2.4 * i * dt) + 0.35 * sin(5.1 * i * dt);
        double d_raw = forcing;
        double phase_diff = theta_core - theta_base;
        double counter_torque = 0.72 * forcing * cos(phase_diff * 0.5) - 0.18 * sin(phase_diff);
        double d_dmp = forcing - 0.82 * forcing + 0.16 * (forcing + counter_torque);

        theta_base += dt * (2.4 + 0.25 * forcing);
        theta_core += dt * (2.4 + k_couple * sin(theta_base + M_PI - theta_core));

        sum_raw_sq += d_raw * d_raw;
        sum_dmp_sq += d_dmp * d_dmp;
    }
    double rms_raw = sqrt(sum_raw_sq / (double)steps);
    double rms_dmp = sqrt(sum_dmp_sq / (double)steps);
    return (rms_dmp > 1e-9) ? (rms_raw / rms_dmp) : 0.0;
}

/* =========================================================================
 * 3. TLA+ SenviaAllocator JOURNALED BLOCK ALLOCATOR
 * ========================================================================= */

#define TLA_BLOCKS  16u
#define TLA_JOURNAL 64u

typedef struct {
    uint8_t op; /* 1=alloc, 2=free */
    uint8_t block_id;
} TlaRec;

typedef struct {
    uint8_t alloc_map[TLA_BLOCKS]; /* 0=free, 1=allocated */
    TlaRec journal[TLA_JOURNAL];
    size_t journal_len;
    bool crash_flag;
} TlaAllocator;

static void tla_init(TlaAllocator *a) {
    memset(a, 0, sizeof(*a));
}

static bool tla_alloc(TlaAllocator *a, uint8_t b) {
    if (b >= TLA_BLOCKS || a->alloc_map[b] != 0u || a->journal_len >= TLA_JOURNAL) return false;
    a->journal[a->journal_len++] = (TlaRec){ 1u, b };
    a->alloc_map[b] = 1u;
    a->crash_flag = false;
    return true;
}

static bool tla_free(TlaAllocator *a, uint8_t b) {
    if (b >= TLA_BLOCKS || a->alloc_map[b] != 1u || a->journal_len >= TLA_JOURNAL) return false;
    a->journal[a->journal_len++] = (TlaRec){ 2u, b };
    a->alloc_map[b] = 0u;
    a->crash_flag = false;
    return true;
}

static void tla_recover(TlaAllocator *a) {
    memset(a->alloc_map, 0, sizeof(a->alloc_map));
    for (size_t i = 0; i < a->journal_len; ++i) {
        uint8_t id = a->journal[i].block_id;
        if (id < TLA_BLOCKS) {
            a->alloc_map[id] = (a->journal[i].op == 1u) ? 1u : 0u;
        }
    }
    a->crash_flag = false;
}

static bool tla_check_invariants(const TlaAllocator *a) {
    uint8_t replay[TLA_BLOCKS];
    memset(replay, 0, sizeof(replay));
    for (size_t i = 0; i < a->journal_len; ++i) {
        uint8_t id = a->journal[i].block_id;
        if (id >= TLA_BLOCKS) return false;
        if (a->journal[i].op == 1u) {
            if (replay[id] != 0u) return false; /* NoDoubleAlloc */
            replay[id] = 1u;
        } else if (a->journal[i].op == 2u) {
            if (replay[id] != 1u) return false; /* NoDoubleFree */
            replay[id] = 0u;
        } else {
            return false;
        }
    }
    for (size_t i = 0; i < TLA_BLOCKS; ++i) {
        if (a->alloc_map[i] > 1u) return false; /* NoContradiction */
        if (a->alloc_map[i] != replay[i]) return false; /* DurableInvariant */
    }
    return true;
}

/* =========================================================================
 * 4. SNV_SFS (0x534E56AA, seed 0xA3F1C9B7) + XORSHIFT64 LIVENESS HASH
 * ========================================================================= */

#define SNV_SFS_MAGIC 0x534E56AAu
#define SNV_SFS_SEED  0xA3F1C9B7ULL
#define SNV_SFS_BLKS  2048u

static uint64_t snv_sfs_liveness_hash(const uint8_t *data, size_t len, uint64_t seed) {
    uint64_t state = seed;
    for (size_t i = 0; i < len; ++i) {
        state ^= (uint64_t)data[i];
        state ^= state << 13;
        state ^= state >> 7;
        state ^= state << 17;
    }
    return state;
}

static uint32_t snv_sfs_alloc(uint8_t *bitmap, size_t total, size_t count, uint64_t file_seed) {
    if (count == 0u || count > total) return 0xFFFFFFFFu;
    uint32_t start = (uint32_t)(file_seed % total);
    for (size_t step = 0; step < total; ++step) {
        size_t cand = (start + step) % total;
        if (cand + count > total) continue;
        bool ok = true;
        for (size_t i = 0; i < count; ++i) {
            if (bitmap[cand + i] != 0u) { ok = false; break; }
        }
        if (ok) {
            for (size_t i = 0; i < count; ++i) bitmap[cand + i] = 1u;
            return (uint32_t)cand;
        }
    }
    return 0xFFFFFFFFu;
}

/* =========================================================================
 * 5. UNIFIED SELF-TEST & JSON REPORT
 * ========================================================================= */

typedef struct {
    bool ok;
    uint32_t blocks;
    uint32_t bytes;
    uint32_t files_written;
    double throughput_mb_s;
    uint64_t root_hash;
} RamSfsBenchResult;

static RamSfsBenchResult run_ram_sfs_mmap_bench(uint32_t blocks) {
    RamSfsBenchResult res;
    memset(&res, 0, sizeof(res));
    if (blocks < 64u) blocks = 64u;
    if (blocks > 4096u) blocks = 4096u;
    const uint32_t blk_sz = 512u;
    const size_t total_bytes = (size_t)blocks * (size_t)blk_sz;
    uint8_t *arena = NULL;
    bool used_mmap = false;

#ifdef MAP_ANONYMOUS
    void *mapped = mmap(NULL, total_bytes, PROT_READ | PROT_WRITE, MAP_PRIVATE | MAP_ANONYMOUS, -1, 0);
    if (mapped != MAP_FAILED) {
        arena = (uint8_t *)mapped;
        used_mmap = true;
    }
#endif
    if (arena == NULL) {
        arena = (uint8_t *)calloc(total_bytes, 1u);
    }
    if (arena == NULL) return res;

    uint8_t bitmap[4096];
    memset(bitmap, 0, sizeof(bitmap));
    bitmap[0] = 1u; /* reserve block 0 for SNV_SFS superblock */

    /* Write SNV_SFS superblock at block 0 */
    uint32_t sb_magic = SNV_SFS_MAGIC;
    uint32_t sb_blksz = blk_sz;
    uint32_t sb_count = blocks;
    uint64_t sb_seed  = SNV_SFS_SEED;
    memcpy(arena + 0,  &sb_magic, sizeof(sb_magic));
    memcpy(arena + 4,  &sb_blksz, sizeof(sb_blksz));
    memcpy(arena + 8,  &sb_count, sizeof(sb_count));
    memcpy(arena + 16, &sb_seed,  sizeof(sb_seed));

    static const char *const pack_names[8] = {
        "cortex_idx", "sector_0_0", "sector_3_0", "sector_4_1",
        "shader_lut", "sf2_hdr",    "stylus_ink", "tla_journal"
    };
    uint32_t start_blks[8];
    uint32_t span_blks[8];
    uint64_t hashes[8];
    uint64_t root_hash = SNV_SFS_SEED;
    size_t bytes_rw = 0u;
    bool all_ok = true;

    struct timespec ts0, ts1;
    clock_gettime(CLOCK_MONOTONIC, &ts0);

    for (uint32_t f = 0u; f < 8u; ++f) {
        const size_t nlen = strlen(pack_names[f]);
        uint64_t fseed = snv_sfs_liveness_hash((const uint8_t *)pack_names[f], nlen, SNV_SFS_SEED ^ (uint64_t)(f + 1u));
        uint32_t nblks = (f % 2u == 0u) ? 4u : 2u;
        uint32_t start = snv_sfs_alloc(bitmap, (size_t)blocks, (size_t)nblks, fseed);
        if (start == 0xFFFFFFFFu) { all_ok = false; break; }
        start_blks[f] = start;
        span_blks[f] = nblks;
        size_t span_bytes = (size_t)nblks * (size_t)blk_sz;
        uint8_t *dst = arena + ((size_t)start * (size_t)blk_sz);
        for (size_t b = 0u; b < span_bytes; ++b) {
            dst[b] = (uint8_t)((fseed >> ((b & 7u) * 8u)) ^ (uint8_t)(b * 37u + f * 13u));
        }
        hashes[f] = snv_sfs_liveness_hash(dst, span_bytes, SNV_SFS_SEED);
        bytes_rw += span_bytes;
    }

    if (all_ok) {
        for (uint32_t f = 0u; f < 8u; ++f) {
            size_t span_bytes = (size_t)span_blks[f] * (size_t)blk_sz;
            const uint8_t *src = arena + ((size_t)start_blks[f] * (size_t)blk_sz);
            uint64_t chk = snv_sfs_liveness_hash(src, span_bytes, SNV_SFS_SEED);
            if (chk != hashes[f]) { all_ok = false; break; }
            root_hash ^= chk;
            root_hash ^= root_hash << 13;
            root_hash ^= root_hash >> 7;
            root_hash ^= root_hash << 17;
            bytes_rw += span_bytes;
            res.files_written++;
        }
    }

    clock_gettime(CLOCK_MONOTONIC, &ts1);
    uint64_t t0_ns = (uint64_t)ts0.tv_sec * 1000000000ULL + (uint64_t)ts0.tv_nsec;
    uint64_t t1_ns = (uint64_t)ts1.tv_sec * 1000000000ULL + (uint64_t)ts1.tv_nsec;
    double elapsed_s = (t1_ns > t0_ns) ? ((double)(t1_ns - t0_ns) / 1e9) : 1e-6;

    if (used_mmap) {
        (void)munmap(arena, total_bytes);
    } else {
        free(arena);
    }

    res.ok = all_ok && (res.files_written == 8u);
    res.blocks = blocks;
    res.bytes = (uint32_t)total_bytes;
    res.throughput_mb_s = ((double)bytes_rw / (1024.0 * 1024.0)) / elapsed_s;
    res.root_hash = root_hash;
    return res;
}

typedef struct {
    bool ok;
    bool tvm_ok;
    bool shinbashira_ok;
    bool tla_ok;
    bool sfs_ok;
    bool ram_sfs_mmap_ok;
    double ram_sfs_mb_s;
    double jitter_ratio;
    uint32_t npu_jobs_done;
    uint32_t bloom_kept;
    uint32_t bloom_pruned;
    uint32_t sfs_blk0;
    uint32_t sfs_blk1;
    uint64_t sfs_hash;
    bool sfs_tamper_detected;
    uint32_t tvm_snva_acc;
    uint32_t tvm_loop_steps;
} CoreAuditSummary;

static CoreAuditSummary run_core_self_test(void) {
    CoreAuditSummary s;
    memset(&s, 0, sizeof(s));

    /* 1. TVM / VISA sandbox tests */
    static const TvmInstr snva_ldst[] = {
        { TVM_OP_INC, 0, 0 },
        { TVM_OP_ST,  7, 0 },
        { TVM_OP_DEC, 0, 0 },
        { TVM_OP_LD,  7, 0 },
        { TVM_OP_HLT, 0, 0 }
    };
    static const TvmInstr snva_loop[] = {
        { TVM_OP_NOP, 0, 0 },
        { TVM_OP_JNZ, 0, 0 }
    };
    TvmResult r_ldst = run_snva_program(snva_ldst, sizeof(snva_ldst) / sizeof(snva_ldst[0]), TVM_TIMEOUT_CYCLES);
    TvmResult r_loop = run_snva_program(snva_loop, sizeof(snva_loop) / sizeof(snva_loop[0]), TVM_TIMEOUT_CYCLES);

    static const VisaInstr visa_ok[] = {
        { VISA_OP_INIT_USER,  0, 255, 0 },
        { VISA_OP_LOAD_CTX, 150, 128, 50 },
        { VISA_OP_LOAD_CTX, 255,   3, 32 },
        { VISA_OP_READ_FULL,  0,   0, 50 },
        { VISA_OP_CALC_FPU,   0,   0, 0 },
        { VISA_OP_SMOOTH,     0,   0, 0 },
        { VISA_OP_RET_DAEMON, 0,   0, 0 }
    };
    static const VisaInstr visa_prot[] = {
        { VISA_OP_INIT_USER,  0, 255, 0 },
        { VISA_OP_LOAD_CTX,  10, 128, 50 },
        { VISA_OP_LOAD_CTX, 255,  99, 132 },
        { VISA_OP_RET_DAEMON, 0,   0, 0 }
    };
    static const VisaInstr visa_drop[] = {
        { VISA_OP_INIT_USER,  0, 255, 0 },
        { VISA_OP_LOAD_CTX, 150, 128, 50 },
        { VISA_OP_BOX_SAND,   0,   0, 0 },
        { VISA_OP_LOAD_CTX, 255,  77, 132 },
        { VISA_OP_RET_DAEMON, 0,   0, 0 }
    };
    static const VisaInstr visa_unpriv[] = {
        { VISA_OP_READ_FULL,  0,   0, 132 },
        { VISA_OP_RET_DAEMON, 0,   0, 0 }
    };
    TvmResult rv_ok   = run_visa_program(visa_ok, sizeof(visa_ok) / sizeof(visa_ok[0]));
    TvmResult rv_prot = run_visa_program(visa_prot, sizeof(visa_prot) / sizeof(visa_prot[0]));
    TvmResult rv_drop = run_visa_program(visa_drop, sizeof(visa_drop) / sizeof(visa_drop[0]));
    TvmResult rv_unpr = run_visa_program(visa_unpriv, sizeof(visa_unpriv) / sizeof(visa_unpriv[0]));

    s.tvm_snva_acc = r_ldst.acc;
    s.tvm_loop_steps = r_loop.steps;
    s.tvm_ok = (r_ldst.trap == TRAP_NONE && r_ldst.acc == 1u && r_ldst.mem[7] == 1u)
            && (r_loop.trap == TRAP_TIMEOUT && r_loop.steps == TVM_TIMEOUT_CYCLES)
            && (rv_ok.trap == TRAP_NONE && rv_ok.mem[32] == 3u && rv_ok.mem[50] == 192u)
            && (rv_prot.trap == TRAP_PROT_FAULT)
            && (rv_drop.trap == TRAP_PRIV_DROP_FAULT)
            && (rv_unpr.trap == TRAP_UNPRIV_FAULT);

    /* 2. Shinbashira Kuramoto + SWSR Ring + BloomEngram pruning */
    s.jitter_ratio = kuramoto_damper_ratio();
    ShinbashiraRing ring;
    memset(&ring, 0, sizeof(ring));
    for (uint32_t i = 0; i < 4u; ++i) {
        ShinbashiraJob j;
        memset(&j, 0, sizeof(j));
        j.job_id = i + 1u;
        j.model_type = i;
        j.input_vector[0] = 0.25f * (float)(i + 1u);
        if (!npu_ring_enqueue(&ring, &j)) break;
    }
    ShinbashiraJob outj;
    while (npu_ring_dequeue(&ring, &outj)) {
        if (outj.status == 3u) s.npu_jobs_done++;
    }

    BloomEngramC blooms[6] = {
        { "PING_WAKE",      50, 0.90f, 80, false },
        { "DOORBELL_CHIME", 34, 0.72f, 44, false },
        { "HUM_NOISE_A",    12, 0.19f, 10, false },
        { "HEARTH_CRACKLE", 61, 0.64f, 12, false },
        { "STATIC_BLIP",     7, 0.31f,  3, false },
        { "LOW_DRIFT",       3, 0.39f,  9, false }
    };
    for (size_t i = 0; i < 6u; ++i) {
        if (blooms[i].energy_level < 0.40f) {
            blooms[i].pruned = true;
            s.bloom_pruned++;
        } else {
            s.bloom_kept++;
        }
    }
    s.shinbashira_ok = (sizeof(ShinbashiraJob) % CACHE_LINE_SZ == 0u)
                    && (s.jitter_ratio > 2.5)
                    && (s.npu_jobs_done == 4u)
                    && (s.bloom_kept == 3u && s.bloom_pruned == 3u);

    /* 3. TLA+ SenviaAllocator crash & recovery */
    TlaAllocator tla;
    tla_init(&tla);
    bool ops_ok = tla_alloc(&tla, 1u) && tla_alloc(&tla, 2u) && tla_alloc(&tla, 7u)
               && tla_free(&tla, 2u) && tla_alloc(&tla, 5u) && tla_alloc(&tla, 12u);
    tla.crash_flag = true;
    tla.alloc_map[2] = 1u; /* simulate torn write */
    tla.alloc_map[5] = 0u; /* simulate lost write */
    bool detected_pre = !tla_check_invariants(&tla);
    tla_recover(&tla);
    bool post_ok = tla_check_invariants(&tla);
    s.tla_ok = ops_ok && detected_pre && post_ok && !tla.crash_flag;

    /* 4. SNV_SFS extent allocator & Xorshift64 hash */
    uint8_t bitmap[SNV_SFS_BLKS];
    memset(bitmap, 0, sizeof(bitmap));
    static const char payload[] = "SNV_SFS_CARRIER_FRAME_V183";
    size_t plen = strlen(payload);
    uint64_t h1 = snv_sfs_liveness_hash((const uint8_t *)payload, plen, SNV_SFS_SEED);
    uint8_t tampered[32];
    memcpy(tampered, payload, plen);
    tampered[4] ^= 0x01u;
    uint64_t h2 = snv_sfs_liveness_hash(tampered, plen, SNV_SFS_SEED);
    s.sfs_blk0 = snv_sfs_alloc(bitmap, SNV_SFS_BLKS, 4u, h1);
    s.sfs_blk1 = snv_sfs_alloc(bitmap, SNV_SFS_BLKS, 8u, h1 ^ 0x55AAULL);
    s.sfs_hash = h1;
    s.sfs_tamper_detected = (h1 != h2);
    s.sfs_ok = (s.sfs_blk0 != 0xFFFFFFFFu) && (s.sfs_blk1 != 0xFFFFFFFFu)
            && (s.sfs_blk0 != s.sfs_blk1) && s.sfs_tamper_detected;

    RamSfsBenchResult rb = run_ram_sfs_mmap_bench(512u);
    s.ram_sfs_mmap_ok = rb.ok;
    s.ram_sfs_mb_s = rb.throughput_mb_s;

    s.ok = s.tvm_ok && s.shinbashira_ok && s.tla_ok && s.sfs_ok && s.ram_sfs_mmap_ok;
    return s;
}

static int format_summary_json(const CoreAuditSummary *s, char *buf, size_t cap) {
    return snprintf(
        buf, cap,
        "{\"ok\":%s,\"engine\":\"senvia_tvm_shinbashira_c11\",\"version\":\"1.8.5\","
        "\"tvmOk\":%s,\"snvaAcc\":%u,\"timeoutSteps\":%u,"
        "\"shinbashiraOk\":%s,\"jitterRatio\":%.3f,\"npuJobsDone\":%u,"
        "\"bloomKept\":%u,\"bloomPruned\":%u,\"cacheLineBytes\":%u,"
        "\"tlaOk\":%s,\"sfsOk\":%s,\"sfsMagic\":\"0x%08X\",\"sfsSeed\":\"0x%08" PRIX64 "\","
        "\"sfsBlocks\":[%u,%u],\"sfsHash\":\"0x%016" PRIX64 "\",\"sfsTamperDetected\":%s,"
        "\"ramSfsMmapOk\":%s,\"ramSfsMbPerSec\":%.2f}",
        s->ok ? "true" : "false",
        s->tvm_ok ? "true" : "false", s->tvm_snva_acc, s->tvm_loop_steps,
        s->shinbashira_ok ? "true" : "false", s->jitter_ratio, s->npu_jobs_done,
        s->bloom_kept, s->bloom_pruned, CACHE_LINE_SZ,
        s->tla_ok ? "true" : "false",
        s->sfs_ok ? "true" : "false", SNV_SFS_MAGIC, (uint64_t)SNV_SFS_SEED,
        s->sfs_blk0, s->sfs_blk1, s->sfs_hash,
        s->sfs_tamper_detected ? "true" : "false",
        s->ram_sfs_mmap_ok ? "true" : "false", s->ram_sfs_mb_s
    );
}

static int format_ram_bench_json(const RamSfsBenchResult *b, char *buf, size_t cap) {
    return snprintf(
        buf, cap,
        "{\"ok\":%s,\"backend\":\"posix_mmap_anon\",\"blocks\":%u,\"bytes\":%u,"
        "\"files\":%u,\"mbPerSec\":%.2f,\"rootHash\":\"0x%016" PRIX64 "\"}",
        b->ok ? "true" : "false", b->blocks, b->bytes,
        b->files_written, b->throughput_mb_s, b->root_hash
    );
}

#ifdef __ANDROID__
JNIEXPORT jstring JNICALL
Java_com_senvia_workspace_core_SenviaIntegratedCorePackages_nativeRunCoreSelfTestJson(
    JNIEnv *env,
    jobject thiz
) {
    (void)thiz;
    CoreAuditSummary s = run_core_self_test();
    char buf[1024];
    format_summary_json(&s, buf, sizeof(buf));
    return (*env)->NewStringUTF(env, buf);
}

JNIEXPORT jstring JNICALL
Java_com_senvia_workspace_core_SenviaIntegratedCorePackages_nativeBenchmarkRamSfsJson(
    JNIEnv *env,
    jobject thiz,
    jint blocks
) {
    (void)thiz;
    uint32_t clamped = (blocks < 64) ? 64u : ((blocks > 4096) ? 4096u : (uint32_t)blocks);
    RamSfsBenchResult b = run_ram_sfs_mmap_bench(clamped);
    char buf[512];
    format_ram_bench_json(&b, buf, sizeof(buf));
    return (*env)->NewStringUTF(env, buf);
}
#else
int main(int argc, char **argv) {
    if (argc > 1 && strcmp(argv[1], "--ram-sfs-bench") == 0) {
        RamSfsBenchResult b = run_ram_sfs_mmap_bench(512u);
        char bbuf[512];
        format_ram_bench_json(&b, bbuf, sizeof(bbuf));
        puts(bbuf);
        return b.ok ? 0 : 1;
    }
    bool json_mode = (argc > 1 && strcmp(argv[1], "--json") == 0);
    CoreAuditSummary s = run_core_self_test();
    char buf[1024];
    format_summary_json(&s, buf, sizeof(buf));
    if (json_mode) {
        puts(buf);
    } else {
        printf("[C11 CORE] TVM/VISA=%s (acc=%u timeout=%u) Shinbashira=%s (jitter=%.2fx ring=%u bloom=%u/%u) TLA+=%s SNV_SFS=%s (0x%08X blk=%u,%u hash=0x%016" PRIX64 ") RAM_MMAP=%s (%.1f MB/s) -> %s\n",
               s.tvm_ok ? "PASS" : "FAIL", s.tvm_snva_acc, s.tvm_loop_steps,
               s.shinbashira_ok ? "PASS" : "FAIL", s.jitter_ratio, s.npu_jobs_done, s.bloom_kept, s.bloom_pruned,
               s.tla_ok ? "PASS" : "FAIL",
               s.sfs_ok ? "PASS" : "FAIL", SNV_SFS_MAGIC, s.sfs_blk0, s.sfs_blk1, s.sfs_hash,
               s.ram_sfs_mmap_ok ? "PASS" : "FAIL", s.ram_sfs_mb_s,
               s.ok ? "PASS" : "FAIL");
    }
    return s.ok ? 0 : 1;
}
#endif
