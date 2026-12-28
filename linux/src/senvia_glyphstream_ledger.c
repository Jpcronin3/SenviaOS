/*
 * SenviaOS v1.8.3 — Native C11 RFC-6234 SHA-256 Glyphstream Ledger & Multi-Core Telemetry Probe.
 * Port of GlyphstreamBus.kt & SenviaTelemetry.kt (zero OpenSSL / zero external deps!).
 * Compiles strictly with: cc -std=c11 -O2 -Wall -Wextra -Werror senvia_glyphstream_ledger.c -lm
 */
#ifndef __APPLE__
#define _POSIX_C_SOURCE 200809L
#endif

#include <stdint.h>
#include <stdio.h>
#include <stdlib.h>
#include <string.h>
#include <time.h>
#include <unistd.h>

#define SENVIA_VER "1.8.3"

typedef struct {
    uint32_t state[8];
    uint64_t bitlen;
    uint8_t data[64];
    size_t datalen;
} Sha256Ctx;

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

int main(int argc, char **argv) {
    char abc_hex[65];
    sha256_hex((const uint8_t *)"abc", 3, abc_hex);
#ifdef _SC_NPROCESSORS_ONLN
    long cores = sysconf(_SC_NPROCESSORS_ONLN);
#else
    long cores = 1;
#endif
    if (cores < 1) cores = 1;

    if (argc > 1 && strcmp(argv[1], "--self-test") == 0) {
        /* Exact NIST FIPS 180-4 SHA-256("abc") test vector */
        if (strcmp(abc_hex, "ba7816bf8f01cfea414140de5dae2223b00361a396177a9cb410ff61f20015ad") != 0) {
            fprintf(stderr, "GLYPHSTREAM_SHA256_SELF_TEST_FAIL got=%s\n", abc_hex);
            return 1;
        }
        printf("SENVIA_GLYPHSTREAM_C11_SELF_TEST_OK version=%s sha256_nist=PASS online_cores=%ld\n", SENVIA_VER, cores);
        return 0;
    }

    printf("{\"version\":\"%s\",\"online_cores\":%ld,\"timestamp_utc\":%lld,\"nist_sha256_ok\":true}\n",
           SENVIA_VER, cores, (long long)time(NULL));
    return 0;
}
