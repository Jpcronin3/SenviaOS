/*
 * SenviaOS v1.8.3 — Native C11 Sovereign Cluster Scheduler, CIDR Guard & Edge Auth Engine.
 * Zero external dependencies (strict C11 + FIPS 180-4 SHA-256 + Hamilton apportionment).
 * Compiles strictly with: cc -std=c11 -O2 -Wall -Wextra -Werror senvia_cluster_scheduler.c -lm
 */
#ifndef __APPLE__
#define _POSIX_C_SOURCE 200809L
#endif

#include <math.h>
#include <stdint.h>
#include <stdio.h>
#include <stdlib.h>
#include <string.h>
#include <time.h>
#include <unistd.h>

#define SENVIA_VER "1.8.3"
#define MAX_CLUSTER_NODES 32
#define MAX_CLUSTER_SHARDS 256

typedef struct {
    uint32_t state[8];
    uint64_t bitlen;
    uint8_t data[64];
    size_t datalen;
} Sha256Ctx;

typedef struct {
    char id[48];
    char target[32];
    int cores;
    int free_ram_mb;
    int load_permille;
    double latency_ms;
    int has_llm;
    int has_gpio_pid;
    double arch_factor;
} ClusterNode;

static const uint32_t K256[64] = {
    0x428a2f98U, 0x71374491U, 0xb5c0fbcfU, 0xe9b5dba5U, 0x3956c25bU, 0x59f111f1U, 0x923f82a4U, 0xab1c5ed5U,
    0xd807aa98U, 0x12835b01U, 0x243185beU, 0x550c7dc3U, 0x72be5d74U, 0x80deb1feU, 0x9bdc06a7U, 0xc19bf174U,
    0xe49b69c1U, 0xefbe4786U, 0x0fc19dc6U, 0x240ca1ccU, 0x2de92c6fU, 0x4a7484aaU, 0x5cb0a9dcU, 0x76f988daU,
    0x983e5152U, 0xa831c66dU, 0xb00327c8U, 0xbf597fc7U, 0xc6e00bf3U, 0xd5a79147U, 0x06ca6351U, 0x14292967U,
    0x27b70a85U, 0x2e1b2138U, 0x4d2c6dfcU, 0x53380d13U, 0x650a7354U, 0x766a0abbU, 0x81c2c92eU, 0x92722c85U,
    0xa2bfe8a1U, 0xa81a664bU, 0xc24b8b70U, 0xc76c51a3U, 0xd192e819U, 0xd6990624U, 0xf40e3585U, 0x106aa070U,
    0x19a4c116U, 0x1e376c08U, 0x2748774cU, 0x34b0bcb5U, 0x391c0cb3U, 0x4ed8aa4aU, 0x5b9cca4fU, 0x682e6ff3U,
    0x748f82eeU, 0x78a5636fU, 0x84c87814U, 0x8cc70208U, 0x90befffaU, 0xa4506cebU, 0xbef9a3f7U, 0xc67178f2U
};

static uint32_t rotr32(uint32_t x, uint32_t n) { return (x >> n) | (x << (32U - n)); }

static void sha256_transform(Sha256Ctx *ctx, const uint8_t block[64]) {
    uint32_t m[64];
    for (int i = 0; i < 16; ++i) {
        m[i] = ((uint32_t)block[i * 4] << 24) | ((uint32_t)block[i * 4 + 1] << 16) |
               ((uint32_t)block[i * 4 + 2] << 8) | (uint32_t)block[i * 4 + 3];
    }
    for (int i = 16; i < 64; ++i) {
        uint32_t s0 = rotr32(m[i - 15], 7U) ^ rotr32(m[i - 15], 18U) ^ (m[i - 15] >> 3);
        uint32_t s1 = rotr32(m[i - 2], 17U) ^ rotr32(m[i - 2], 19U) ^ (m[i - 2] >> 10);
        m[i] = m[i - 16] + s0 + m[i - 7] + s1;
    }
    uint32_t a = ctx->state[0], b = ctx->state[1], c = ctx->state[2], d = ctx->state[3];
    uint32_t e = ctx->state[4], f = ctx->state[5], g = ctx->state[6], h = ctx->state[7];
    for (int i = 0; i < 64; ++i) {
        uint32_t S1 = rotr32(e, 6U) ^ rotr32(e, 11U) ^ rotr32(e, 25U);
        uint32_t ch = (e & f) ^ ((~e) & g);
        uint32_t t1 = h + S1 + ch + K256[i] + m[i];
        uint32_t S0 = rotr32(a, 2U) ^ rotr32(a, 13U) ^ rotr32(a, 22U);
        uint32_t maj = (a & b) ^ (a & c) ^ (b & c);
        uint32_t t2 = S0 + maj;
        h = g; g = f; f = e; e = d + t1;
        d = c; c = b; b = a; a = t1 + t2;
    }
    ctx->state[0] += a; ctx->state[1] += b; ctx->state[2] += c; ctx->state[3] += d;
    ctx->state[4] += e; ctx->state[5] += f; ctx->state[6] += g; ctx->state[7] += h;
}

static void sha256_hex(const uint8_t *msg, size_t len, char out_hex[65]) {
    Sha256Ctx ctx;
    ctx.datalen = 0;
    ctx.bitlen = 0;
    ctx.state[0] = 0x6a09e667U; ctx.state[1] = 0xbb67ae85U; ctx.state[2] = 0x3c6ef372U; ctx.state[3] = 0xa54ff53aU;
    ctx.state[4] = 0x510e527fU; ctx.state[5] = 0x9b05688cU; ctx.state[6] = 0x1f83d9abU; ctx.state[7] = 0x5be0cd19U;

    for (size_t i = 0; i < len; ++i) {
        ctx.data[ctx.datalen++] = msg[i];
        if (ctx.datalen == 64) {
            sha256_transform(&ctx, ctx.data);
            ctx.bitlen += 512ULL;
            ctx.datalen = 0;
        }
    }
    size_t i = ctx.datalen;
    ctx.bitlen += (uint64_t)ctx.datalen * 8ULL;
    ctx.data[i++] = 0x80U;
    if (i > 56) {
        while (i < 64) ctx.data[i++] = 0;
        sha256_transform(&ctx, ctx.data);
        i = 0;
    }
    while (i < 56) ctx.data[i++] = 0;
    for (int k = 0; k < 8; ++k) {
        ctx.data[56 + k] = (uint8_t)((ctx.bitlen >> (56 - k * 8)) & 0xFFU);
    }
    sha256_transform(&ctx, ctx.data);
    for (int k = 0; k < 8; ++k) {
        snprintf(out_hex + k * 8, 9, "%08x", ctx.state[k]);
    }
    out_hex[64] = '\0';
}

static void compute_edge_v1_sig(const char *secret, const char *payload, char out_hex[65]) {
    char buf[1024];
    const char *sec = (secret && secret[0] != '\0') ? secret : "senvia-edge-lan-v175";
    int n = snprintf(buf, sizeof(buf), "SENVIA_EDGE_V1|%s|%s", sec, payload ? payload : "");
    if (n < 0) n = 0;
    if ((size_t)n >= sizeof(buf)) n = (int)(sizeof(buf) - 1);
    sha256_hex((const uint8_t *)buf, (size_t)n, out_hex);
}

static int ct_sig_equal(const char *a, const char *b) {
    if (!a || !b) return 0;
    unsigned char diff = 0;
    for (int i = 0; i < 64; ++i) {
        unsigned char ca = (unsigned char)a[i];
        unsigned char cb = (unsigned char)b[i];
        if (ca == 0 || cb == 0) return 0;
        if (ca >= 'A' && ca <= 'F') ca = (unsigned char)(ca - 'A' + 'a');
        if (cb >= 'A' && cb <= 'F') cb = (unsigned char)(cb - 'A' + 'a');
        diff |= (unsigned char)(ca ^ cb);
    }
    return (a[64] == '\0' && b[64] == '\0' && diff == 0);
}

static int parse_ipv4_octet(const char **p, int *out_val) {
    if (!**p || **p < '0' || **p > '9') return 0;
    int v = 0, digits = 0;
    while (**p >= '0' && **p <= '9') {
        v = v * 10 + (**p - '0');
        (*p)++;
        digits++;
        if (digits > 3 || v > 255) return 0;
    }
    *out_val = v;
    return 1;
}

static int cluster_is_rfc1918_or_loopback(const char *host_port) {
    if (!host_port || !host_port[0]) return 0;
    const char *s = host_port;
    if (strncmp(s, "http://", 7) == 0) s += 7;
    else if (strncmp(s, "https://", 8) == 0) s += 8;

    char host[128];
    size_t hi = 0;
    while (s[hi] && s[hi] != ':' && s[hi] != '/' && hi < sizeof(host) - 1) {
        char ch = s[hi];
        if (ch >= 'A' && ch <= 'Z') ch = (char)(ch - 'A' + 'a');
        host[hi++] = ch;
    }
    host[hi] = '\0';

    if (strcmp(host, "localhost") == 0 || strcmp(host, "127.0.0.1") == 0 || strcmp(host, "::1") == 0) {
        return 1;
    }
    const char *p = host;
    int o[4];
    for (int i = 0; i < 4; ++i) {
        if (!parse_ipv4_octet(&p, &o[i])) return 0;
        if (i < 3) {
            if (*p != '.') return 0;
            p++;
        } else if (*p != '\0') {
            return 0;
        }
    }
    return (o[0] == 127) || (o[0] == 10) || (o[0] == 172 && o[1] >= 16 && o[1] <= 31) ||
           (o[0] == 192 && o[1] == 168);
}

static double node_compute_score(const ClusterNode *n) {
    double load = (double)n->load_permille / 1000.0;
    if (load < 0.0) load = 0.0;
    if (load > 0.95) load = 0.95;
    double cores = (n->cores > 0) ? (double)n->cores : 1.0;
    double arch = (n->arch_factor > 0.1) ? n->arch_factor : 1.0;
    double lat = (n->latency_ms >= 0.0) ? n->latency_ms : 0.0;
    double score = cores * arch * (1.0 - 0.65 * load) / (1.0 + lat / 80.0);
    return (score < 0.15) ? 0.15 : score;
}

static int cluster_plan_shards(const ClusterNode *nodes, int count, int total_shards, int *out_shards) {
    if (!nodes || !out_shards || count <= 0 || count > MAX_CLUSTER_NODES || total_shards <= 0 || total_shards > MAX_CLUSTER_SHARDS) {
        return 0;
    }
    double scores[MAX_CLUSTER_NODES];
    double rem[MAX_CLUSTER_NODES];
    int used[MAX_CLUSTER_NODES];
    double sum_score = 0.0;
    for (int i = 0; i < count; ++i) {
        scores[i] = node_compute_score(&nodes[i]);
        sum_score += scores[i];
        used[i] = 0;
    }
    int assigned = 0;
    for (int i = 0; i < count; ++i) {
        double exact = ((double)total_shards) * (scores[i] / sum_score);
        int base = (int)floor(exact);
        out_shards[i] = base;
        rem[i] = exact - (double)base;
        assigned += base;
    }
    int left = total_shards - assigned;
    while (left > 0) {
        int best_idx = -1;
        double best_rem = -1.0;
        for (int i = 0; i < count; ++i) {
            if (used[i]) continue;
            if (rem[i] > best_rem + 1e-12 || (fabs(rem[i] - best_rem) <= 1e-12 && best_idx >= 0 && scores[i] > scores[best_idx])) {
                best_rem = rem[i];
                best_idx = i;
            }
        }
        if (best_idx < 0) {
            for (int i = 0; i < count; ++i) used[i] = 0;
            continue;
        }
        out_shards[best_idx]++;
        used[best_idx] = 1;
        left--;
    }
    return 1;
}

static int cluster_pick_best_llm_node(const ClusterNode *nodes, int count) {
    int best = -1;
    double best_score = -1.0;
    for (int i = 0; i < count; ++i) {
        if (!nodes[i].has_llm) continue;
        double s = node_compute_score(&nodes[i]) + ((double)nodes[i].free_ram_mb / 1024.0) * 1.5;
        if (s > best_score) {
            best_score = s;
            best = i;
        }
    }
    return best;
}

static int cluster_pick_gpio_pid_node(const ClusterNode *nodes, int count) {
    for (int i = 0; i < count; ++i) {
        if (nodes[i].has_gpio_pid) return i;
    }
    return -1;
}

int main(int argc, char **argv) {
#ifdef _SC_NPROCESSORS_ONLN
    long cores = sysconf(_SC_NPROCESSORS_ONLN);
#else
    long cores = 1;
#endif
    if (cores < 1) cores = 1;

    if (argc > 1 && strcmp(argv[1], "--self-test") == 0) {
        char abc_hex[65];
        sha256_hex((const uint8_t *)"abc", 3, abc_hex);
        if (strcmp(abc_hex, "ba7816bf8f01cfea414140de5dae2223b00361a396177a9cb410ff61f20015ad") != 0) {
            fprintf(stderr, "CLUSTER_SHA256_FAIL\n");
            return 1;
        }
        char sig[65];
        compute_edge_v1_sig("senvia-edge-lan-v175", "GET:/api/cluster/node", sig);
        char sig_bad[65];
        memcpy(sig_bad, sig, 65);
        sig_bad[63] = (sig_bad[63] == '0') ? '1' : '0';
        if (strlen(sig) != 64 || !ct_sig_equal(sig, sig) || ct_sig_equal(sig, sig_bad)) {
            fprintf(stderr, "CLUSTER_SIG_FAIL\n");
            return 1;
        }
        int overflow_shards[4] = {0, 0, 0, 0};
        ClusterNode single_node[1] = {{"s", "rpi-arm64", 4, 2048, 100, 1.0, 0, 0, 1.0}};
        if (cluster_plan_shards(single_node, 1, MAX_CLUSTER_SHARDS + 1, overflow_shards)) {
            fprintf(stderr, "CLUSTER_SHARD_CAP_FAIL\n");
            return 1;
        }
        if (!cluster_is_rfc1918_or_loopback("127.0.0.1:8105") ||
            !cluster_is_rfc1918_or_loopback("http://192.168.1.42:8105") ||
            !cluster_is_rfc1918_or_loopback("10.0.0.8:8105") ||
            !cluster_is_rfc1918_or_loopback("172.16.4.9:8105") ||
            cluster_is_rfc1918_or_loopback("8.8.8.8:8105") ||
            cluster_is_rfc1918_or_loopback("172.32.0.1:8105") ||
            cluster_is_rfc1918_or_loopback("example.com:8105")) {
            fprintf(stderr, "CLUSTER_CIDR_GUARD_FAIL\n");
            return 1;
        }
        ClusterNode mix[4] = {
            {"macmini-lts", "macmini-lts-x64", 4, 6144, 150, 2.0, 1, 0, 1.4},
            {"rpi5-arm64", "rpi-arm64", 4, 3072, 200, 4.0, 0, 1, 1.0},
            {"l64-desktop", "x86_64-l64-601", 8, 8192, 120, 3.0, 1, 0, 1.2},
            {"legacy-i686", "x86-lhpup-503", 2, 1024, 350, 8.0, 0, 0, 0.7},
        };
        int shards[4] = {0, 0, 0, 0};
        if (!cluster_plan_shards(mix, 4, 9, shards)) {
            fprintf(stderr, "CLUSTER_PLAN_FAIL\n");
            return 1;
        }
        int sum = shards[0] + shards[1] + shards[2] + shards[3];
        int llm_idx = cluster_pick_best_llm_node(mix, 4);
        int gpio_idx = cluster_pick_gpio_pid_node(mix, 4);
        if (sum != 9 || shards[2] <= shards[3] || llm_idx != 2 || gpio_idx != 1) {
            fprintf(stderr, "CLUSTER_ASSERT_FAIL sum=%d llm=%d gpio=%d shards=%d,%d,%d,%d\n",
                    sum, llm_idx, gpio_idx, shards[0], shards[1], shards[2], shards[3]);
            return 1;
        }
        printf("SENVIA_CLUSTER_C11_SELF_TEST_OK version=%s biomes=%d shards=%d,%d,%d,%d llm=%s gpio=%s sig=%.12s\n",
               SENVIA_VER, sum, shards[0], shards[1], shards[2], shards[3],
               mix[llm_idx].id, mix[gpio_idx].id, sig);
        return 0;
    }

#if defined(__aarch64__) || defined(__arm64__)
    const char *arch = "aarch64";
#elif defined(__x86_64__) || defined(_M_X64)
    const char *arch = "x86_64";
#elif defined(__i386__)
    const char *arch = "i686";
#else
    const char *arch = "unknown";
#endif
    printf("{\"version\":\"%s\",\"online_cores\":%ld,\"arch\":\"%s\",\"timestamp_utc\":%lld}\n",
           SENVIA_VER, cores, arch, (long long)time(NULL));
    return 0;
}
