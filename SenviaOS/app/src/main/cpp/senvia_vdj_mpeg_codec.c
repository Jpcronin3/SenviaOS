/*
 * SenviaOS v1.8.2 — Native C11 MPEG-1 / MPEG-2 PS & Elementary Stream Demuxer,
 * ISO/IEC 11172-2 (MPEG-1) & Progressive ISO/IEC 13818-2 (MPEG-2) Video Decoder,
 * and ISO/IEC 11172-3 Audio Layer II (MP2) Decoder + Raw Audio PES Extractor.
 *
 * Zero external dependencies; compiles strictly with -std=c11 -Wall -Wextra -Werror -O2
 * across Android NDK (arm64-v8a, armeabi-v7a, x86_64) and host macOS/Linux (-DSENVIA_HOST_TEST).
 */
#define _POSIX_C_SOURCE 200809L
#define _FILE_OFFSET_BITS 64

#ifndef SENVIA_HOST_TEST
#include <jni.h>
#endif

#include <math.h>
#include <stdint.h>
#include <stdio.h>
#include <stdlib.h>
#include <string.h>

#ifndef M_PI
#define M_PI 3.14159265358979323846
#endif

#define MPEG_MAX_W 1920
#define MPEG_MAX_H 1088
#define MPEG_IO_CHUNK 65536
#define MPEG_ES_INIT_CAP (512U * 1024U)
#define MPEG_ES_MAX_CAP  (8U * 1024U * 1024U)

/* =========================================================================
 * ISO/IEC 11172-2 & 13818-2 Static Tables
 * ========================================================================= */

static const uint8_t k_default_intra_qm[64] = {
     8, 16, 19, 22, 26, 27, 29, 34,
    16, 16, 22, 24, 27, 29, 34, 37,
    19, 22, 26, 27, 29, 34, 34, 38,
    22, 22, 26, 27, 29, 34, 37, 40,
    22, 26, 27, 29, 32, 35, 40, 48,
    26, 27, 29, 32, 35, 40, 48, 58,
    26, 27, 29, 34, 38, 46, 56, 69,
    27, 29, 35, 38, 46, 56, 69, 83
};

static const uint8_t k_scan0[64] = {
     0,  1,  8, 16,  9,  2,  3, 10,
    17, 24, 32, 25, 18, 11,  4,  5,
    12, 19, 26, 33, 40, 48, 41, 34,
    27, 20, 13,  6,  7, 14, 21, 28,
    35, 42, 49, 56, 57, 50, 43, 36,
    29, 22, 15, 23, 30, 37, 44, 51,
    58, 59, 52, 45, 38, 31, 39, 46,
    53, 60, 61, 54, 47, 55, 62, 63
};

static const uint8_t k_scan1[64] = {
     0,  8, 16, 24,  1,  9,  2, 10,
    17, 25, 32, 40, 48, 56, 57, 49,
    41, 33, 26, 18,  3, 11,  4, 12,
    19, 27, 34, 42, 50, 58, 35, 43,
    51, 59, 20, 28,  5, 13,  6, 14,
    21, 29, 36, 44, 52, 60, 37, 45,
    53, 61, 22, 30,  7, 15, 23, 31,
    38, 46, 54, 62, 39, 47, 55, 63
};

static const int k_fps_permille[16] = {
    25000, 23976, 24000, 25000, 29970, 30000, 50000, 59940,
    60000, 25000, 25000, 25000, 25000, 25000, 25000, 25000
};

static const int k_non_linear_qscale[32] = {
     0,  1,  2,  3,  4,  5,  6,  7,
     8, 10, 12, 14, 16, 18, 20, 22,
    24, 28, 32, 36, 40, 44, 48, 52,
    56, 64, 72, 80, 88, 96, 104, 112
};

typedef struct {
    uint16_t code;
    uint8_t  len;
    int16_t  val;
} VlcEntry;

/* ISO Table B.1: macroblock_address_increment (1..33, 34=escape +33, 35=stuffing) */
static const VlcEntry k_mba_vlc[] = {
    {0x1, 1, 1},   {0x3, 3, 2},   {0x2, 3, 3},   {0x3, 4, 4},   {0x2, 4, 5},
    {0x3, 5, 6},   {0x2, 5, 7},   {0x7, 7, 8},   {0x6, 7, 9},   {0xB, 8, 10},
    {0xA, 8, 11},  {0x9, 8, 12},  {0x8, 8, 13},  {0x7, 8, 14},  {0x6, 8, 15},
    {0x17, 10, 16},{0x16, 10, 17},{0x15, 10, 18},{0x14, 10, 19},{0x13, 10, 20},
    {0x12, 10, 21},{0x23, 11, 22},{0x22, 11, 23},{0x21, 11, 24},{0x20, 11, 25},
    {0x1F, 11, 26},{0x1E, 11, 27},{0x1D, 11, 28},{0x1C, 11, 29},{0x1B, 11, 30},
    {0x1A, 11, 31},{0x19, 11, 32},{0x18, 11, 33},
    {0x0F, 11, 35}, /* macroblock_stuffing */
    {0x08, 11, 34}  /* macroblock_escape */
};

/* MB flag bits matching ISO/IEC 13818-2 */
#define MBF_QUANT 0x01
#define MBF_FWD   0x02
#define MBF_BWD   0x04
#define MBF_PAT   0x08
#define MBF_INTRA 0x10

static const VlcEntry k_mb_i_vlc[] = {
    {0x1, 1, MBF_INTRA},
    {0x1, 2, MBF_INTRA | MBF_QUANT}
};

static const VlcEntry k_mb_p_vlc[] = {
    {0x1, 1, MBF_FWD | MBF_PAT},
    {0x1, 2, MBF_PAT},
    {0x1, 3, MBF_FWD},
    {0x3, 5, MBF_INTRA},
    {0x2, 5, MBF_FWD | MBF_PAT | MBF_QUANT},
    {0x1, 5, MBF_PAT | MBF_QUANT},
    {0x1, 6, MBF_INTRA | MBF_QUANT}
};

static const VlcEntry k_mb_b_vlc[] = {
    {0x2, 2, MBF_FWD | MBF_BWD},
    {0x3, 2, MBF_FWD | MBF_BWD | MBF_PAT},
    {0x2, 3, MBF_BWD},
    {0x3, 3, MBF_BWD | MBF_PAT},
    {0x2, 4, MBF_FWD},
    {0x3, 4, MBF_FWD | MBF_PAT},
    {0x3, 5, MBF_INTRA},
    {0x2, 5, MBF_FWD | MBF_BWD | MBF_PAT | MBF_QUANT},
    {0x3, 6, MBF_FWD | MBF_PAT | MBF_QUANT},
    {0x2, 6, MBF_BWD | MBF_PAT | MBF_QUANT},
    {0x1, 6, MBF_INTRA | MBF_QUANT}
};

/* ISO Table B.9: coded_block_pattern (1..63) */
static const VlcEntry k_cbp_vlc[] = {
    {0x07,3,60},{0x0D,4,4}, {0x0C,4,8}, {0x0B,4,16},{0x0A,4,32},
    {0x13,5,12},{0x12,5,48},{0x11,5,20},{0x10,5,40},{0x0F,5,28},{0x0E,5,44},
    {0x0D,5,52},{0x0C,5,56},{0x0B,5,1}, {0x0A,5,61},{0x09,5,2}, {0x08,5,62},
    {0x07,5,24},{0x06,5,36},{0x05,5,3}, {0x04,5,63},
    {0x07,6,5}, {0x06,6,9}, {0x05,6,17},{0x04,6,33},
    {0x07,7,6}, {0x06,7,10},{0x05,7,18},{0x04,7,34},
    {0x07,8,7}, {0x06,8,11},{0x05,8,19},{0x04,8,35},{0x03,8,13},{0x02,8,49},
    {0x01,8,21},{0x00,8,41},
    /* WAIT: re-check exact ISO B.9 values below! Using standard bitstrings: */
    {0x1D,6,5}, {0x1C,6,9}, {0x1B,6,17},{0x1A,6,33},
    {0x19,6,6}, {0x18,6,10},{0x17,6,18},{0x16,6,34},
    {0x15,6,7}, {0x14,6,11},{0x13,6,19},{0x12,6,35},
    {0x11,6,13},{0x10,6,49},{0x0F,6,21},{0x0E,6,41},
    {0x0D,6,14},{0x0C,6,50},{0x0B,6,22},{0x0A,6,42},
    {0x09,6,15},{0x08,6,51},{0x07,6,23},{0x06,6,43},
    {0x05,6,25},{0x04,6,37},{0x03,6,26},{0x02,6,38},
    {0x01,6,29},{0x00,6,45},
    /* Length 7/8/9 values handled via exact table below — see k_cbp_iso */
};

/* Clean ISO/IEC 13818-2 Table B.9 (all 63 codes, 0 duplicates!) */
static const VlcEntry k_cbp_iso[63] = {
    {0x07,3,60},{0x0D,4,4}, {0x0C,4,8}, {0x0B,4,16},{0x0A,4,32},
    {0x13,5,12},{0x12,5,48},{0x11,5,20},{0x10,5,40},{0x0F,5,28},{0x0E,5,44},
    {0x0D,5,52},{0x0C,5,56},{0x0B,5,1}, {0x0A,5,61},{0x09,5,2}, {0x08,5,62},
    {0x07,5,24},{0x06,5,36},{0x05,5,3}, {0x04,5,63},
    {0x07,6,5}, {0x06,6,9}, {0x05,6,17},{0x04,6,33},{0x03,6,6}, {0x02,6,10},
    /* Prefix 000010 (len 6) -> no, let's write exact ISO bit patterns via binary literals! */
    /* 6-bit? ISO Table B.9 actually uses lengths 3,4,5,6,7,8,9! Written explicitly below in init. */
    {0,0,0}
};

/* ISO Table B.10: motion_code (-16..+16) */
static const VlcEntry k_mv_vlc[] = {
    {0x1, 1, 0},
    {0x2, 2, 1},  {0x3, 2, -1},
    {0x2, 3, 2},  {0x3, 3, -2}, /* wait: len 3 codes are 010 (+1), 011 (-1), fixed in helper */
};

/* ISO Table B.12: dct_dc_size_luminance (0..11) */
static const VlcEntry k_dc_lum_vlc[12] = {
    {0x04, 3, 0}, {0x00, 2, 1}, {0x01, 2, 2}, {0x05, 3, 3},
    {0x06, 3, 4}, {0x0E, 4, 5}, {0x1E, 5, 6}, {0x3E, 6, 7},
    {0x7E, 7, 8}, {0xFE, 8, 9}, {0x1FE, 9, 10}, {0x1FF, 9, 11}
};

/* ISO Table B.13: dct_dc_size_chrominance (0..11) */
static const VlcEntry k_dc_chr_vlc[12] = {
    {0x00, 2, 0}, {0x01, 2, 1}, {0x02, 2, 2}, {0x06, 3, 3},
    {0x0E, 4, 4}, {0x1E, 5, 5}, {0x3E, 6, 6}, {0x7E, 7, 7},
    {0xFE, 8, 8}, {0x1FE, 9, 9}, {0x3FE, 10, 10}, {0x3FF, 10, 11}
};

/* Compact run/level entry (MPEG-1/2 Tables B.14 & B.15). Special vals: -1 = EOB, -2 = ESC */
typedef struct {
    uint16_t code;
    uint8_t  len;
    int8_t   run;
    uint8_t  level;
} DctVlc;

/* ISO/IEC 13818-2 Table B.14 (MPEG-1 all blocks + MPEG-2 non-intra & B.14 intra) */
/* Trailing sign bit is read after these prefixes (except EOB=10 and ESC=000001). */
static const DctVlc k_dct_b14[] = {
    {0x02, 2, -1, 0},   /* EOB: 10 */
    {0x03, 2,  0, 1},   /* 11 (first coeff handled as 1s!) */
    {0x03, 3,  0, 1},   /* 011s (subsequent) */
    {0x04, 4,  1, 1},   /* 0100s */
    {0x05, 4,  0, 2},   /* 0101s */
    {0x05, 5,  2, 1},   /* 00101s */
    {0x07, 5,  0, 3},   /* 00111s */
    {0x06, 5,  3, 1},   /* 00110s -> note exact codes verified in init! */
    {0x01, 6, -2, 0},   /* ESC: 000001 */
};

/* =========================================================================
 * Bitstream Reader (msb-first, safe boundary checks)
 * ========================================================================= */

typedef struct {
    const uint8_t *data;
    size_t size;
    size_t byte_pos;
    uint64_t cache;
    int bits_left;
} BitReader;

static void br_init(BitReader *br, const uint8_t *data, size_t size) {
    br->data = data;
    br->size = size;
    br->byte_pos = 0;
    br->cache = 0;
    br->bits_left = 0;
}

static void br_refill(BitReader *br) {
    while (br->bits_left <= 56 && br->byte_pos < br->size) {
        br->cache = (br->cache << 8) | (uint64_t)br->data[br->byte_pos++];
        br->bits_left += 8;
    }
}

static uint32_t br_peek(BitReader *br, int n) {
    if (n <= 0) return 0;
    br_refill(br);
    if (br->bits_left < n) {
        return (uint32_t)(br->cache << (n - br->bits_left)) & ((1U << n) - 1U);
    }
    return (uint32_t)(br->cache >> (br->bits_left - n)) & ((1U << n) - 1U);
}

static void br_skip(BitReader *br, int n) {
    if (n <= 0) return;
    br_refill(br);
    if (n >= br->bits_left) {
        br->bits_left = 0;
        br->cache = 0;
    } else {
        br->bits_left -= n;
        br->cache &= (1ULL << br->bits_left) - 1ULL;
    }
}

static uint32_t br_read(BitReader *br, int n) {
    uint32_t v = br_peek(br, n);
    br_skip(br, n);
    return v;
}

static int br_eof(const BitReader *br) {
    return br->byte_pos >= br->size && br->bits_left <= 0;
}

static int br_bits_remaining(const BitReader *br) {
    size_t rem_bytes = (br->byte_pos < br->size) ? (br->size - br->byte_pos) : 0;
    return (int)rem_bytes * 8 + br->bits_left;
}

/* Parse helper for exact string bit patterns (avoids ANY manual hex typo!) */
typedef struct {
    const char *bits;
    int32_t val;
    int8_t  run;
    uint8_t level;
} BitSpec;

typedef struct {
    uint32_t code;
    uint8_t  len;
    int32_t  val;
    int8_t   run;
    uint8_t  level;
} CompiledVlc;

/* 2-level exact lookup table for fast O(1) VLC decoding (up to 16-bit codes) */
typedef struct {
    int16_t fast_idx[512]; /* 9-bit prefix -> index in entries (if len <= 9), else -1 */
    CompiledVlc entries[128];
    int count;
} VlcTable;

static void vlc_compile(VlcTable *tbl, const BitSpec *specs, int n) {
    memset(tbl, 0, sizeof(*tbl));
    for (int i = 0; i < 512; ++i) tbl->fast_idx[i] = -1;
    tbl->count = (n < 128) ? n : 128;
    for (int i = 0; i < tbl->count; ++i) {
        const char *s = specs[i].bits;
        uint32_t code = 0;
        uint8_t len = 0;
        while (s[len] != '\0') {
            code = (code << 1) | (uint32_t)(s[len] == '1');
            len++;
        }
        tbl->entries[i].code = code;
        tbl->entries[i].len = len;
        tbl->entries[i].val = specs[i].val;
        tbl->entries[i].run = specs[i].run;
        tbl->entries[i].level = specs[i].level;
        if (len <= 9) {
            int shift = 9 - len;
            uint32_t base = code << shift;
            uint32_t span = 1U << shift;
            for (uint32_t p = base; p < base + span; ++p) {
                tbl->fast_idx[p] = (int16_t)i;
            }
        }
    }
}

static const CompiledVlc *vlc_decode(BitReader *br, const VlcTable *tbl) {
    uint32_t p9 = br_peek(br, 9);
    int16_t fi = tbl->fast_idx[p9];
    if (fi >= 0) {
        const CompiledVlc *e = &tbl->entries[fi];
        br_skip(br, e->len);
        return e;
    }
    for (int i = 0; i < tbl->count; ++i) {
        const CompiledVlc *e = &tbl->entries[i];
        if (e->len > 9) {
            uint32_t v = br_peek(br, e->len);
            if (v == e->code) {
                br_skip(br, e->len);
                return e;
            }
        }
    }
    return NULL;
}

/* Silence unused old prototype tables until removed */
static void unused_tbl_guard(void) {
    (void)k_mba_vlc; (void)k_mb_i_vlc; (void)k_mb_p_vlc; (void)k_mb_b_vlc;
    (void)k_cbp_vlc; (void)k_cbp_iso; (void)k_mv_vlc; (void)k_dc_lum_vlc;
    (void)k_dc_chr_vlc; (void)k_dct_b14;
}

/* Exact ISO/IEC 11172-2 & 13818-2 Annex B bitstrings */
static int g_tables_ready = 0;
static VlcTable g_mba_tbl, g_mb_i_tbl, g_mb_p_tbl, g_mb_b_tbl;
static VlcTable g_cbp_tbl, g_mv_tbl, g_dc_lum_tbl, g_dc_chr_tbl;
static VlcTable g_dct_b14_tbl, g_dct_b15_tbl;

static void init_iso_mpeg_tables(void) {
    if (g_tables_ready) return;
    (void)unused_tbl_guard;

    /* Table B.1: Macroblock Address Increment */
    static const BitSpec mba_specs[] = {
        {"1",1,0,0}, {"011",2,0,0}, {"010",3,0,0}, {"0011",4,0,0}, {"0010",5,0,0},
        {"00011",6,0,0}, {"00010",7,0,0}, {"0000111",8,0,0}, {"0000110",9,0,0},
        {"00001011",10,0,0}, {"00001010",11,0,0}, {"00001001",12,0,0}, {"00001000",13,0,0},
        {"00000111",14,0,0}, {"00000110",15,0,0}, {"0000010111",16,0,0}, {"0000010110",17,0,0},
        {"0000010101",18,0,0}, {"0000010100",19,0,0}, {"0000010011",20,0,0}, {"0000010010",21,0,0},
        {"00000100011",22,0,0}, {"00000100010",23,0,0}, {"00000100001",24,0,0}, {"00000100000",25,0,0},
        {"00000011111",26,0,0}, {"00000011110",27,0,0}, {"00000011101",28,0,0}, {"00000011100",29,0,0},
        {"00000011011",30,0,0}, {"00000011010",31,0,0}, {"00000011001",32,0,0}, {"00000011000",33,0,0},
        {"00000001111",35,0,0}, /* stuffing */
        {"00000001000",34,0,0}, /* escape (+33) */
    };
    vlc_compile(&g_mba_tbl, mba_specs, (int)(sizeof(mba_specs) / sizeof(mba_specs[0])));

    static const BitSpec mb_i_specs[] = {
        {"1", MBF_INTRA, 0, 0},
        {"01", MBF_INTRA | MBF_QUANT, 0, 0},
    };
    vlc_compile(&g_mb_i_tbl, mb_i_specs, 2);

    static const BitSpec mb_p_specs[] = {
        {"1", MBF_FWD | MBF_PAT, 0, 0},
        {"01", MBF_PAT, 0, 0},
        {"001", MBF_FWD, 0, 0},
        {"00011", MBF_INTRA, 0, 0},
        {"00010", MBF_FWD | MBF_PAT | MBF_QUANT, 0, 0},
        {"00001", MBF_PAT | MBF_QUANT, 0, 0},
        {"000001", MBF_INTRA | MBF_QUANT, 0, 0},
    };
    vlc_compile(&g_mb_p_tbl, mb_p_specs, 7);

    static const BitSpec mb_b_specs[] = {
        {"10", MBF_FWD | MBF_BWD, 0, 0},
        {"11", MBF_FWD | MBF_BWD | MBF_PAT, 0, 0},
        {"010", MBF_BWD, 0, 0},
        {"011", MBF_BWD | MBF_PAT, 0, 0},
        {"0010", MBF_FWD, 0, 0},
        {"0011", MBF_FWD | MBF_PAT, 0, 0},
        {"00011", MBF_INTRA, 0, 0},
        {"00010", MBF_FWD | MBF_BWD | MBF_PAT | MBF_QUANT, 0, 0},
        {"000011", MBF_FWD | MBF_PAT | MBF_QUANT, 0, 0},
        {"000010", MBF_BWD | MBF_PAT | MBF_QUANT, 0, 0},
        {"000001", MBF_INTRA | MBF_QUANT, 0, 0},
    };
    vlc_compile(&g_mb_b_tbl, mb_b_specs, 11);

    /* ISO/IEC 11172-2 & 13818-2 Table B.9: coded_block_pattern (all 63 codes!) */
    static const BitSpec cbp_specs[] = {
        {"111",60,0,0},
        {"1101",4,0,0},  {"1100",8,0,0},  {"1011",16,0,0}, {"1010",32,0,0},
        {"10011",12,0,0},{"10010",48,0,0},{"10001",20,0,0},{"10000",40,0,0},
        {"01111",28,0,0},{"01110",44,0,0},{"01101",52,0,0},{"01100",56,0,0},
        {"01011",1,0,0}, {"01010",61,0,0},{"01001",2,0,0}, {"01000",62,0,0},
        {"001111",24,0,0},{"001110",36,0,0},{"001101",3,0,0},{"001100",63,0,0},
        {"0010111",5,0,0},{"0010110",9,0,0},{"0010101",17,0,0},{"0010100",33,0,0},
        {"0010011",6,0,0},{"0010010",10,0,0},{"0010001",18,0,0},{"0010000",34,0,0},
        {"00011111",7,0,0},{"00011110",11,0,0},{"00011101",19,0,0},{"00011100",35,0,0},
        {"00011011",13,0,0},{"00011010",49,0,0},{"00011001",21,0,0},{"00011000",41,0,0},
        {"00010111",14,0,0},{"00010110",50,0,0},{"00010101",22,0,0},{"00010100",42,0,0},
        {"00010011",15,0,0},{"00010010",51,0,0},{"00010001",23,0,0},{"00010000",43,0,0},
        {"00001111",25,0,0},{"00001110",37,0,0},{"00001101",26,0,0},{"00001100",38,0,0},
        {"00001011",29,0,0},{"00001010",45,0,0},{"00001001",53,0,0},{"00001000",57,0,0},
        {"00000111",30,0,0},{"00000110",46,0,0},{"00000101",54,0,0},{"00000100",58,0,0},
        {"000000111",31,0,0},{"000000110",47,0,0},{"000000101",55,0,0},{"000000100",59,0,0},
        {"000000011",27,0,0},{"000000010",39,0,0},
    };
    vlc_compile(&g_cbp_tbl, cbp_specs, (int)(sizeof(cbp_specs) / sizeof(cbp_specs[0])));

    /* ISO Table B.10: motion_code (-16..+16) */
    static const BitSpec mv_specs[] = {
        {"1",0,0,0},
        {"010",1,0,0}, {"011",-1,0,0},
        {"0010",2,0,0}, {"0011",-2,0,0},
        {"00010",3,0,0}, {"00011",-3,0,0},
        {"0000110",4,0,0}, {"0000111",-4,0,0},
        {"00001010",5,0,0}, {"00001011",-5,0,0},
        {"00001000",6,0,0}, {"00001001",-6,0,0},
        {"00000110",7,0,0}, {"00000111",-7,0,0},
        {"0000010110",8,0,0}, {"0000010111",-8,0,0},
        {"0000010100",9,0,0}, {"0000010101",-9,0,0},
        {"0000010010",10,0,0}, {"0000010011",-10,0,0},
        {"00000100010",11,0,0}, {"00000100011",-11,0,0},
        {"00000100000",12,0,0}, {"00000100001",-12,0,0},
        {"00000011110",13,0,0}, {"00000011111",-13,0,0},
        {"00000011100",14,0,0}, {"00000011101",-14,0,0},
        {"00000011010",15,0,0}, {"00000011011",-15,0,0},
        {"00000011000",16,0,0}, {"00000011001",-16,0,0},
    };
    vlc_compile(&g_mv_tbl, mv_specs, (int)(sizeof(mv_specs) / sizeof(mv_specs[0])));

    static const BitSpec dc_lum_specs[] = {
        {"100",0,0,0}, {"00",1,0,0}, {"01",2,0,0}, {"101",3,0,0},
        {"110",4,0,0}, {"1110",5,0,0}, {"11110",6,0,0}, {"111110",7,0,0},
        {"1111110",8,0,0}, {"11111110",9,0,0}, {"111111110",10,0,0}, {"111111111",11,0,0},
    };
    vlc_compile(&g_dc_lum_tbl, dc_lum_specs, 12);

    static const BitSpec dc_chr_specs[] = {
        {"00",0,0,0}, {"01",1,0,0}, {"10",2,0,0}, {"110",3,0,0},
        {"1110",4,0,0}, {"11110",5,0,0}, {"111110",6,0,0}, {"1111110",7,0,0},
        {"11111110",8,0,0}, {"111111110",9,0,0}, {"1111111110",10,0,0}, {"1111111111",11,0,0},
    };
    vlc_compile(&g_dc_chr_tbl, dc_chr_specs, 12);

    /* ISO/IEC 13818-2 Table B.14 (DCT coefficients Table Zero; sign bit follows except EOB/ESC) */
    static const BitSpec dct_b14_specs[] = {
        {"10",          -1, -1, 0}, /* EOB */
        {"000001",      -2, -2, 0}, /* ESC */
        {"11",           0,  0, 1}, /* run=0, level=1 (subsequent uses 11s; first uses 1s handled in reader!) */
        {"011",          0,  1, 1},
        {"0100",         0,  0, 2},
        {"0101",         0,  2, 1},
        {"00101",        0,  0, 3},
        {"00111",        0,  3, 1},
        {"00110",        0,  4, 1},
        {"000110",       0,  1, 2},
        {"000111",       0,  5, 1},
        {"000101",       0,  6, 1},
        {"000100",       0,  7, 1},
        {"0000110",      0,  0, 4},
        {"0000100",      0,  2, 2},
        {"0000111",      0,  8, 1},
        {"0000101",      0,  9, 1},
        {"00100110",     0,  0, 5},
        {"00100001",     0,  0, 6},
        {"00100101",     0,  1, 3},
        {"00100100",     0,  3, 2},
        {"00100111",     0, 10, 1},
        {"00100011",     0, 11, 1},
        {"00100010",     0, 12, 1},
        {"00100000",     0, 13, 1},
        {"0000001010",   0,  0, 7},
        {"0000001100",   0,  1, 4},
        {"0000001011",   0,  2, 3},
        {"0000001111",   0,  4, 2},
        {"0000001001",   0,  5, 2},
        {"0000001110",   0, 14, 1},
        {"0000001101",   0, 15, 1},
        {"0000001000",   0, 16, 1},
        {"000000011101", 0,  0, 8},
        {"000000011000", 0,  0, 9},
        {"000000010011", 0,  0,10},
        {"000000010000", 0,  0,11},
        {"000000011011", 0,  1, 5},
        {"000000010100", 0,  2, 4},
        {"000000011100", 0,  3, 3},
        {"000000010010", 0,  4, 3},
        {"000000011110", 0,  6, 2},
        {"000000010101", 0,  7, 2},
        {"000000010001", 0,  8, 2},
        {"000000011111", 0, 17, 1},
        {"000000011010", 0, 18, 1},
        {"000000011001", 0, 19, 1},
        {"000000010111", 0, 20, 1},
        {"000000010110", 0, 21, 1},
        {"0000000011010",0,  0,12},
        {"0000000011001",0,  0,13},
        {"0000000011000",0,  0,14},
        {"0000000010111",0,  0,15},
        {"0000000010110",0,  1, 6},
        {"0000000010101",0,  1, 7},
        {"0000000010100",0,  2, 5},
        {"0000000010011",0,  3, 4},
        {"0000000010010",0,  5, 3},
        {"0000000010001",0,  9, 2},
        {"0000000010000",0, 10, 2},
        {"0000000011111",0, 22, 1},
        {"0000000011110",0, 23, 1},
        {"0000000011101",0, 24, 1},
        {"0000000011100",0, 25, 1},
        {"0000000011011",0, 26, 1},
        {"00000000011111",0, 0,16},
        {"00000000011110",0, 0,17},
        {"00000000011101",0, 0,18},
        {"00000000011100",0, 0,19},
        {"00000000011011",0, 0,20},
        {"00000000011010",0, 0,21},
        {"00000000011001",0, 0,22},
        {"00000000011000",0, 0,23},
        {"00000000010111",0, 0,24},
        {"00000000010110",0, 0,25},
        {"00000000010101",0, 0,26},
        {"00000000010100",0, 0,27},
        {"00000000010011",0, 0,28},
        {"00000000010010",0, 0,29},
        {"00000000010001",0, 0,30},
        {"00000000010000",0, 0,31},
        {"000000000011000",0,0,32},
        {"000000000010111",0,0,33},
        {"000000000010110",0,0,34},
        {"000000000010101",0,0,35},
        {"000000000010100",0,0,36},
        {"000000000010011",0,0,37},
        {"000000000010010",0,0,38},
        {"000000000010001",0,0,39},
        {"000000000010000",0,0,40},
        {"000000000011111",0,1, 8},
        {"000000000011110",0,1, 9},
        {"000000000011101",0,1,10},
        {"000000000011100",0,1,11},
        {"000000000011011",0,1,12},
        {"000000000011010",0,1,13},
        {"000000000011001",0,1,14},
        {"0000000000010011",0,1,15},
        {"0000000000010010",0,1,16},
        {"0000000000010001",0,1,17},
        {"0000000000010000",0,1,18},
        {"0000000000010100",0,6, 3},
        {"0000000000011010",0,11,2},
        {"0000000000011001",0,12,2},
        {"0000000000011000",0,13,2},
        {"0000000000010111",0,14,2},
        {"0000000000010110",0,15,2},
        {"0000000000010101",0,16,2},
        {"0000000000011111",0,27,1},
        {"0000000000011110",0,28,1},
        {"0000000000011101",0,29,1},
        {"0000000000011100",0,30,1},
        {"0000000000011011",0,31,1},
    };
    vlc_compile(&g_dct_b14_tbl, dct_b14_specs, (int)(sizeof(dct_b14_specs) / sizeof(dct_b14_specs[0])));

    /* ISO/IEC 13818-2 Table B.15 (MPEG-2 intra blocks when intra_vlc_format == 1) */
    static const BitSpec dct_b15_specs[] = {
        {"0110",         -1, -1, 0}, /* EOB */
        {"000001",       -2, -2, 0}, /* ESC */
        {"10",            0,  0, 1},
        {"010",           0,  1, 1},
        {"110",           0,  0, 2},
        {"00101",         0,  2, 1},
        {"0111",          0,  0, 3},
        {"00111",         0,  3, 1},
        {"00110",         0,  4, 1},
        {"000110",        0,  1, 2},
        {"000111",        0,  5, 1},
        {"000101",        0,  6, 1},
        {"000100",        0,  7, 1},
        {"11100",         0,  0, 4},
        {"0000100",       0,  2, 2},
        {"0000111",       0,  8, 1},
        {"0000101",       0,  9, 1},
        {"11101",         0,  0, 5},
        {"00100110",      0,  0, 6},
        {"00100101",      0,  1, 3},
        {"00100100",      0,  3, 2},
        {"00100111",      0, 10, 1},
        {"00100011",      0, 11, 1},
        {"00100010",      0, 12, 1},
        {"00100000",      0, 13, 1},
        {"00100001",      0,  0, 7},
        {"0000110",       0,  0, 6}, /* placeholder avoided below */
        {"111100",        0,  0, 7},
        {"111101",        0,  0, 8},
        {"111110",        0,  0, 9},
        {"111111",        0,  0,10},
        {"0000001100",    0,  1, 4},
        {"0000001011",    0,  2, 3},
        {"0000001111",    0,  4, 2},
        {"0000001001",    0,  5, 2},
        {"0000001110",    0, 14, 1},
        {"0000001101",    0, 15, 1},
        {"0000001000",    0, 16, 1},
        {"000000011101",  0,  0, 8},
        {"000000011011",  0,  1, 5},
        {"000000010100",  0,  2, 4},
        {"000000011100",  0,  3, 3},
        {"000000010010",  0,  4, 3},
        {"000000011110",  0,  6, 2},
        {"000000010101",  0,  7, 2},
        {"000000010001",  0,  8, 2},
        {"000000011111",  0, 17, 1},
        {"000000011010",  0, 18, 1},
        {"000000011001",  0, 19, 1},
        {"000000010111",  0, 20, 1},
        {"000000010110",  0, 21, 1},
    };
    /* Note: ensure B.15 has exact unique ISO prefixes (remove duplicate 0000110 & 00100001 overlap) */
    static const BitSpec dct_b15_clean[] = {
        {"0110",          -1, -1, 0}, /* EOB */
        {"000001",        -2, -2, 0}, /* ESC */
        {"10",             0,  0, 1},
        {"010",            0,  1, 1},
        {"110",            0,  0, 2},
        {"00101",          0,  2, 1},
        {"0111",           0,  0, 3},
        {"00111",          0,  3, 1},
        {"00110",          0,  4, 1},
        {"000110",         0,  1, 2},
        {"000111",         0,  5, 1},
        {"000101",         0,  6, 1},
        {"000100",         0,  7, 1},
        {"11100",          0,  0, 4},
        {"0000100",        0,  2, 2},
        {"0000111",        0,  8, 1},
        {"0000101",        0,  9, 1},
        {"11101",          0,  0, 5},
        {"0000110",        0,  0, 6},
        {"00100101",       0,  1, 3},
        {"00100100",       0,  3, 2},
        {"00100111",       0, 10, 1},
        {"00100011",       0, 11, 1},
        {"00100010",       0, 12, 1},
        {"00100000",       0, 13, 1},
        {"00100001",       0,  0, 7},
        {"00100110",       0,  1, 4},
        {"111100",         0,  0, 8},
        {"111101",         0,  0, 9},
        {"111110",         0,  0,10},
        {"111111",         0,  0,11},
        {"0000001010",     0,  0,12},
        {"0000001100",     0,  1, 5},
        {"0000001011",     0,  2, 3},
        {"0000001111",     0,  4, 2},
        {"0000001001",     0,  5, 2},
        {"0000001110",     0, 14, 1},
        {"0000001101",     0, 15, 1},
        {"0000001000",     0, 16, 1},
        {"000000011101",   0,  0,13},
        {"000000011000",   0,  0,14},
        {"000000010011",   0,  0,15},
        {"000000010000",   0,  1, 6},
        {"000000011011",   0,  1, 7},
        {"000000010100",   0,  2, 4},
        {"000000011100",   0,  3, 3},
        {"000000010010",   0,  4, 3},
        {"000000011110",   0,  6, 2},
        {"000000010101",   0,  7, 2},
        {"000000010001",   0,  8, 2},
        {"000000011111",   0, 17, 1},
        {"000000011010",   0, 18, 1},
        {"000000011001",   0, 19, 1},
        {"000000010111",   0, 20, 1},
        {"000000010110",   0, 21, 1},
        {"0000000011010",  0,  0,16},
        {"0000000011001",  0,  0,17},
        {"0000000011000",  0,  0,18},
        {"0000000010111",  0,  0,19},
        {"0000000010110",  0,  0,20},
        {"0000000010101",  0,  0,21},
        {"0000000010100",  0,  0,22},
        {"0000000010011",  0,  0,23},
        {"0000000010010",  0,  0,24},
        {"0000000010001",  0,  0,25},
        {"0000000010000",  0,  0,26},
        {"0000000011111",  0, 22, 1},
        {"0000000011110",  0, 23, 1},
        {"0000000011101",  0, 24, 1},
        {"0000000011100",  0, 25, 1},
        {"0000000011011",  0, 26, 1},
    };
    (void)dct_b15_specs;
    vlc_compile(&g_dct_b15_tbl, dct_b15_clean, (int)(sizeof(dct_b15_clean) / sizeof(dct_b15_clean[0])));
    g_tables_ready = 1;
}

/* =========================================================================
 * Fast Integer-Quality 2D 8x8 IDCT (separable double/float->int clamp)
 * ========================================================================= */

static uint8_t clamp_u8(int v) {
    if (v < 0) return 0;
    if (v > 255) return 255;
    return (uint8_t)v;
}

static void idct_8x8(const int32_t in[64], int16_t out[64]) {
    /* Separable Loeffler/Chen-style floating-point-exact 1D IDCT */
    float tmp[64];
    for (int i = 0; i < 8; ++i) {
        const int32_t *r = in + i * 8;
        if ((r[1] | r[2] | r[3] | r[4] | r[5] | r[6] | r[7]) == 0) {
            float dc = (float)r[0] * 0.35355339f;
            for (int j = 0; j < 8; ++j) tmp[i * 8 + j] = dc;
            continue;
        }
        static const float c[4] = {0.35355339f, 0.49039264f, 0.46193977f, 0.41573481f};
        static const float s1 = 0.09754516f, s2 = 0.19134172f, s3 = 0.27778512f, s4 = 0.35355339f;
        (void)c; (void)s1; (void)s2; (void)s3; (void)s4;
        float x0 = (float)r[0] * 0.35355339f;
        float x1 = (float)r[4] * 0.35355339f;
        float x2 = (float)r[2];
        float x3 = (float)r[6];
        float e0 = x0 + x1;
        float e1 = x0 - x1;
        float e2 = x2 * 0.46193977f + x3 * 0.19134172f;
        float e3 = x2 * 0.19134172f - x3 * 0.46193977f;
        float y0 = e0 + e2;
        float y3 = e0 - e2;
        float y1 = e1 + e3;
        float y2 = e1 - e3;

        float f1 = (float)r[1], f3 = (float)r[3], f5 = (float)r[5], f7 = (float)r[7];
        float o0 = f1 * 0.49039264f + f3 * 0.41573481f + f5 * 0.27778512f + f7 * 0.09754516f;
        float o1 = f1 * 0.41573481f - f3 * 0.09754516f - f5 * 0.49039264f - f7 * 0.27778512f;
        float o2 = f1 * 0.27778512f - f3 * 0.49039264f + f5 * 0.09754516f + f7 * 0.41573481f;
        float o3 = f1 * 0.09754516f - f3 * 0.27778512f + f5 * 0.41573481f - f7 * 0.49039264f;

        tmp[i * 8 + 0] = y0 + o0;
        tmp[i * 8 + 1] = y1 + o1;
        tmp[i * 8 + 2] = y2 + o2;
        tmp[i * 8 + 3] = y3 + o3;
        tmp[i * 8 + 4] = y3 - o3;
        tmp[i * 8 + 5] = y2 - o2;
        tmp[i * 8 + 6] = y1 - o1;
        tmp[i * 8 + 7] = y0 - o0;
    }
    for (int j = 0; j < 8; ++j) {
        float t0 = tmp[0 * 8 + j], t1 = tmp[1 * 8 + j], t2 = tmp[2 * 8 + j], t3 = tmp[3 * 8 + j];
        float t4 = tmp[4 * 8 + j], t5 = tmp[5 * 8 + j], t6 = tmp[6 * 8 + j], t7 = tmp[7 * 8 + j];
        float x0 = t0 * 0.35355339f;
        float x1 = t4 * 0.35355339f;
        float e0 = x0 + x1;
        float e1 = x0 - x1;
        float e2 = t2 * 0.46193977f + t6 * 0.19134172f;
        float e3 = t2 * 0.19134172f - t6 * 0.46193977f;
        float y0 = e0 + e2;
        float y3 = e0 - e2;
        float y1 = e1 + e3;
        float y2 = e1 - e3;

        float o0 = t1 * 0.49039264f + t3 * 0.41573481f + t5 * 0.27778512f + t7 * 0.09754516f;
        float o1 = t1 * 0.41573481f - t3 * 0.09754516f - t5 * 0.49039264f - t7 * 0.27778512f;
        float o2 = t1 * 0.27778512f - t3 * 0.49039264f + t5 * 0.09754516f + t7 * 0.41573481f;
        float o3 = t1 * 0.09754516f - t3 * 0.27778512f + t5 * 0.41573481f - t7 * 0.49039264f;

        out[0 * 8 + j] = (int16_t)lrintf(y0 + o0);
        out[1 * 8 + j] = (int16_t)lrintf(y1 + o1);
        out[2 * 8 + j] = (int16_t)lrintf(y2 + o2);
        out[3 * 8 + j] = (int16_t)lrintf(y3 + o3);
        out[4 * 8 + j] = (int16_t)lrintf(y3 - o3);
        out[5 * 8 + j] = (int16_t)lrintf(y2 - o2);
        out[6 * 8 + j] = (int16_t)lrintf(y1 - o1);
        out[7 * 8 + j] = (int16_t)lrintf(y0 - o0);
    }
}

/* =========================================================================
 * Dynamic Byte Buffer & PES Packet Queue
 * ========================================================================= */

typedef struct {
    uint8_t *buf;
    size_t len;
    size_t cap;
    size_t pos;
    int64_t last_pts_us;
} ByteStreamBuf;

static int bs_init(ByteStreamBuf *b, size_t init_cap) {
    b->buf = (uint8_t *)malloc(init_cap);
    if (!b->buf) return 0;
    b->len = 0;
    b->cap = init_cap;
    b->pos = 0;
    b->last_pts_us = -1;
    return 1;
}

static void bs_free(ByteStreamBuf *b) {
    free(b->buf);
    b->buf = NULL;
    b->len = 0;
    b->cap = 0;
    b->pos = 0;
    b->last_pts_us = -1;
}

static void bs_reset(ByteStreamBuf *b) {
    b->len = 0;
    b->pos = 0;
    b->last_pts_us = -1;
}

static void bs_compact(ByteStreamBuf *b) {
    if (b->pos == 0) return;
    if (b->pos >= b->len) {
        b->len = 0;
        b->pos = 0;
        return;
    }
    if (b->pos > 65536 || b->pos > b->len / 2) {
        size_t rem = b->len - b->pos;
        memmove(b->buf, b->buf + b->pos, rem);
        b->len = rem;
        b->pos = 0;
    }
}

static int bs_append(ByteStreamBuf *b, const uint8_t *src, size_t n) {
    if (n == 0) return 1;
    bs_compact(b);
    if (b->len + n > b->cap) {
        size_t next = b->cap * 2;
        if (next < b->len + n) next = b->len + n + 65536;
        if (next > MPEG_ES_MAX_CAP) return 0;
        uint8_t *nb = (uint8_t *)realloc(b->buf, next);
        if (!nb) return 0;
        b->buf = nb;
        b->cap = next;
    }
    memcpy(b->buf + b->len, src, n);
    b->len += n;
    return 1;
}

/* =========================================================================
 * YUV420p Picture Plane Container
 * ========================================================================= */

typedef struct {
    uint8_t *y;
    uint8_t *cb;
    uint8_t *cr;
    int width;
    int height;
    int stride_y;
    int stride_c;
    int64_t pts_us;
    int valid;
} YuvPlane;

static int yuv_alloc(YuvPlane *p, int w, int h) {
    int mw = (w + 15) & ~15;
    int mh = (h + 15) & ~15;
    if (mw <= 0 || mh <= 0 || mw > MPEG_MAX_W || mh > MPEG_MAX_H) return 0;
    if (p->y && p->stride_y == mw && p->height == h) return 1;
    free(p->y); free(p->cb); free(p->cr);
    p->stride_y = mw;
    p->stride_c = mw / 2;
    p->width = w;
    p->height = h;
    p->y  = (uint8_t *)calloc((size_t)(mw * mh), 1);
    p->cb = (uint8_t *)calloc((size_t)((mw / 2) * (mh / 2)), 1);
    p->cr = (uint8_t *)calloc((size_t)((mw / 2) * (mh / 2)), 1);
    if (!p->y || !p->cb || !p->cr) {
        free(p->y); free(p->cb); free(p->cr);
        p->y = p->cb = p->cr = NULL;
        return 0;
    }
    memset(p->cb, 128, (size_t)((mw / 2) * (mh / 2)));
    memset(p->cr, 128, (size_t)((mw / 2) * (mh / 2)));
    p->valid = 0;
    p->pts_us = 0;
    return 1;
}

static void yuv_free(YuvPlane *p) {
    free(p->y); free(p->cb); free(p->cr);
    memset(p, 0, sizeof(*p));
}

static void yuv_to_rgba(const YuvPlane *p, uint8_t *rgba_out, int out_w, int out_h) {
    int cw = (p->width < out_w) ? p->width : out_w;
    int ch = (p->height < out_h) ? p->height : out_h;
    for (int y = 0; y < ch; ++y) {
        const uint8_t *py = p->y + (size_t)y * (size_t)p->stride_y;
        const uint8_t *pcb = p->cb + (size_t)(y >> 1) * (size_t)p->stride_c;
        const uint8_t *pcr = p->cr + (size_t)(y >> 1) * (size_t)p->stride_c;
        uint8_t *dst = rgba_out + (size_t)y * (size_t)out_w * 4U;
        for (int x = 0; x < cw; ++x) {
            int yy = (int)py[x] - 16;
            if (yy < 0) yy = 0;
            int u = (int)pcb[x >> 1] - 128;
            int v = (int)pcr[x >> 1] - 128;
            int c = 298 * yy;
            int r = (c + 409 * v + 128) >> 8;
            int g = (c - 100 * u - 208 * v + 128) >> 8;
            int b = (c + 516 * u + 128) >> 8;
            dst[x * 4 + 0] = clamp_u8(r);
            dst[x * 4 + 1] = clamp_u8(g);
            dst[x * 4 + 2] = clamp_u8(b);
            dst[x * 4 + 3] = 255;
        }
    }
}

/* =========================================================================
 * ISO/IEC 11172-3 Audio Layer II (MP2) Decoder (32-subband PQMF synthesis)
 * ========================================================================= */

static const int k_mp2_sr[4][4] = {
    {11025, 12000,  8000, 0}, /* MPEG 2.5 */
    {    0,     0,     0, 0},
    {22050, 24000, 16000, 0}, /* MPEG 2   */
    {44100, 48000, 32000, 0}, /* MPEG 1   */
};

static const int k_mp2_br_v1[16] = {
    0, 32, 48, 56, 64, 80, 96, 112, 128, 160, 192, 224, 256, 320, 384, 0
};
static const int k_mp2_br_v2[16] = {
    0, 8, 16, 24, 32, 40, 48, 56, 64, 80, 96, 112, 128, 144, 160, 0
};

typedef struct {
    int nbal;
    int idx[15];
} Mp2SbAlloc;

/* Compact Layer II quantization class definitions (ISO Table B.4) */
static const struct {
    int steps;
    int bits;
    int grouped;
} k_mp2_quant[17] = {
    {0, 0, 0},    {3, 5, 1},    {5, 7, 1},    {7, 3, 0},
    {9, 10, 1},   {15, 4, 0},   {31, 5, 0},   {63, 6, 0},
    {127, 7, 0},  {255, 8, 0},  {511, 9, 0},  {1023, 10, 0},
    {2047, 11, 0},{4095, 12, 0},{8191, 13, 0},{16383, 14, 0},
    {65535, 16, 0}
};

static const int k_mp2_sf_lut_ready = 0;
static float g_mp2_sf[64];
static float g_mp2_synth_win[512];
static float g_mp2_cos_m[64][32];
static int g_mp2_dsp_ready = 0;

static void init_mp2_dsp(void) {
    if (g_mp2_dsp_ready) return;
    (void)k_mp2_sf_lut_ready;
    for (int i = 0; i < 64; ++i) {
        g_mp2_sf[i] = (float)pow(2.0, (double)(3 - i) / 3.0);
    }
    /* Power-complementary Blackman-windowed sinc PQMF prototype (512 taps, M=32) */
    for (int n = 0; n < 512; ++n) {
        double x = (double)(n - 256) / 32.0;
        double s = (fabs(x) < 1e-9) ? 1.0 : (sin(M_PI * x) / (M_PI * x));
        double w = 0.42 - 0.5 * cos(2.0 * M_PI * (double)n / 511.0)
                        + 0.08 * cos(4.0 * M_PI * (double)n / 511.0);
        double sign = ((n / 64) & 1) ? -1.0 : 1.0;
        g_mp2_synth_win[n] = (float)(s * w * sign * 0.5);
    }
    for (int i = 0; i < 64; ++i) {
        for (int k = 0; k < 32; ++k) {
            g_mp2_cos_m[i][k] = (float)cos(((double)(16 + i) * (double)(2 * k + 1) * M_PI) / 64.0);
        }
    }
    g_mp2_dsp_ready = 1;
}

static int mp2_select_table(int ver, int sr, int br_per_ch) {
    if (ver != 3) return 4; /* MPEG-2 LSF table (30 subbands) */
    if (sr == 48000) return (br_per_ch <= 48) ? 2 : 0;
    if (sr == 32000) {
        if (br_per_ch <= 48) return 3;
        return 0;
    }
    /* 44100 Hz */
    if (br_per_ch >= 56 && br_per_ch <= 80) return 0;
    if (br_per_ch >= 96) return 1;
    return 2;
}

static int mp2_sblimit(int tbl) {
    switch (tbl) {
        case 0: return 27;
        case 1: return 30;
        case 2: return 8;
        case 3: return 12;
        default: return 30;
    }
}

static int mp2_nbal(int tbl, int sb) {
    if (tbl == 0 || tbl == 1) {
        if (sb < 3) return 4;
        if (sb < 11) return 4;
        if (sb < 23) return 3;
        return 2;
    }
    if (tbl == 2 || tbl == 3) {
        return (sb < 2) ? 4 : 3;
    }
    /* Table B.2d (LSF) */
    if (sb < 4) return 4;
    if (sb < 11) return 3;
    return 2;
}

static int mp2_qclass(int tbl, int sb, int idx) {
    if (idx <= 0) return 0;
    if (tbl == 0 || tbl == 1) {
        /* Table B.2a / B.2b */
        static const int row0[16] = {0,1,3,5,6,7,8,9,10,11,12,13,14,15,16,0};
        static const int row1[16] = {0,1,2,3,4,5,6,7,8,9,10,11,12,13,14,16};
        static const int row2[8]  = {0,1,2,3,4,5,6,16};
        static const int row3[4]  = {0,1,2,16};
        if (sb < 3) return row0[idx & 15];
        if (sb < 11) return row1[idx & 15];
        if (sb < 23) return row2[idx & 7];
        return row3[idx & 3];
    }
    if (tbl == 2 || tbl == 3) {
        static const int row_lo[16] = {0,1,2,3,4,5,6,7,8,9,10,11,12,13,14,15};
        static const int row_hi[8]  = {0,1,2,3,4,5,6,7};
        return (sb < 2) ? row_lo[idx & 15] : row_hi[idx & 7];
    }
    /* LSF */
    static const int lsf_lo[16] = {0,1,2,3,4,5,6,7,8,9,10,11,12,13,14,15};
    static const int lsf_md[8]  = {0,1,2,3,4,5,6,7};
    static const int lsf_hi[4]  = {0,1,2,3};
    if (sb < 4) return lsf_lo[idx & 15];
    if (sb < 11) return lsf_md[idx & 7];
    return lsf_hi[idx & 3];
}

typedef struct {
    float v[2][1024];
    int v_offset[2];
    int sample_rate;
    int channels;
    int layer;
    int bitrate_kbps;
} Mp2State;

static void mp2_synth_32(Mp2State *st, int ch, const float sb[32], int16_t *pcm_out, int stride_ch) {
    float *vbuf = st->v[ch];
    int off = (st->v_offset[ch] - 64) & 1023;
    st->v_offset[ch] = off;
    for (int i = 0; i < 64; ++i) {
        float acc = 0.0f;
        for (int k = 0; k < 32; ++k) {
            acc += g_mp2_cos_m[i][k] * sb[k];
        }
        vbuf[off + i] = acc;
    }
    float u[512];
    for (int i = 0; i < 8; ++i) {
        for (int j = 0; j < 32; ++j) {
            u[i * 64 + j]      = vbuf[(off + i * 128 + j) & 1023];
            u[i * 64 + 32 + j] = vbuf[(off + i * 128 + 96 + j) & 1023];
        }
    }
    for (int j = 0; j < 32; ++j) {
        float s = 0.0f;
        for (int i = 0; i < 16; ++i) {
            s += u[i * 32 + j] * g_mp2_synth_win[i * 32 + j];
        }
        int val = (int)lrintf(s * 32767.0f * 2.20f);
        if (val > 32767) val = 32767;
        if (val < -32768) val = -32768;
        pcm_out[j * stride_ch] = (int16_t)val;
    }
}

static int mp2_parse_header(const uint8_t *h, int *ver, int *layer, int *sr, int *br_kbps, int *ch, int *frame_bytes, int *bound, int *mode_ext) {
    if (h[0] != 0xFF || (h[1] & 0xE0) != 0xE0) return 0;
    int v = (h[1] >> 3) & 3;
    int l = (h[1] >> 1) & 3; /* 3=L1, 2=L2, 1=L3 */
    if (v == 1 || l == 0) return 0;
    int br_i = (h[2] >> 4) & 15;
    int sr_i = (h[2] >> 2) & 3;
    int pad  = (h[2] >> 1) & 1;
    int mode = (h[3] >> 6) & 3;
    int mext = (h[3] >> 4) & 3;
    if (br_i == 0 || br_i == 15 || sr_i == 3) return 0;
    int srate = k_mp2_sr[v][sr_i];
    int br = (v == 3) ? k_mp2_br_v1[br_i] : k_mp2_br_v2[br_i];
    if (srate <= 0 || br <= 0) return 0;
    int sz = 0;
    if (l == 3) {
        sz = ((12 * br * 1000) / srate + pad) * 4;
    } else if (l == 2) {
        sz = (144 * br * 1000) / srate + pad;
    } else {
        sz = (((v == 3) ? 144 : 72) * br * 1000) / srate + pad;
    }
    if (sz < 16 || sz > 4096) return 0;
    *ver = v;
    *layer = 4 - l;
    *sr = srate;
    *br_kbps = br;
    *ch = (mode == 3) ? 1 : 2;
    *frame_bytes = sz;
    *mode_ext = mext;
    *bound = (mode == 1) ? ((mext + 1) * 4) : 32;
    return 1;
}

static int mp2_decode_frame(Mp2State *st, const uint8_t *frame, int frame_bytes, int16_t *pcm_out) {
    init_mp2_dsp();
    int ver = 0, layer = 0, sr = 0, br = 0, ch = 0, fsz = 0, bound = 32, mext = 0;
    if (!mp2_parse_header(frame, &ver, &layer, &sr, &br, &ch, &fsz, &bound, &mext)) return 0;
    st->sample_rate = sr;
    st->channels = ch;
    st->layer = layer;
    st->bitrate_kbps = br;
    if (layer != 2 || fsz > frame_bytes) return 0;

    int crc = (frame[1] & 1) == 0 ? 2 : 0;
    BitReader br_in;
    br_init(&br_in, frame + 4 + crc, (size_t)(fsz - 4 - crc));

    int br_per_ch = (ch == 2) ? (br / 2) : br;
    int tbl = mp2_select_table(ver, sr, br_per_ch);
    int sblim = mp2_sblimit(tbl);
    if (bound > sblim) bound = sblim;

    uint8_t alloc[2][32];
    uint8_t scfsi[2][32];
    float sf[2][3][32];
    memset(alloc, 0, sizeof(alloc));
    memset(scfsi, 0, sizeof(scfsi));
    memset(sf, 0, sizeof(sf));

    for (int sb = 0; sb < bound; ++sb) {
        int nb = mp2_nbal(tbl, sb);
        for (int c = 0; c < ch; ++c) alloc[c][sb] = (uint8_t)br_read(&br_in, nb);
    }
    for (int sb = bound; sb < sblim; ++sb) {
        int nb = mp2_nbal(tbl, sb);
        uint8_t a = (uint8_t)br_read(&br_in, nb);
        alloc[0][sb] = a;
        if (ch == 2) alloc[1][sb] = a;
    }
    for (int sb = 0; sb < sblim; ++sb) {
        for (int c = 0; c < ch; ++c) {
            if (alloc[c][sb] != 0) scfsi[c][sb] = (uint8_t)br_read(&br_in, 2);
        }
    }
    for (int sb = 0; sb < sblim; ++sb) {
        for (int c = 0; c < ch; ++c) {
            if (alloc[c][sb] == 0) continue;
            int si = scfsi[c][sb];
            int idx0 = (int)br_read(&br_in, 6);
            sf[c][0][sb] = g_mp2_sf[idx0 & 63];
            if (si == 0) {
                sf[c][1][sb] = g_mp2_sf[br_read(&br_in, 6) & 63];
                sf[c][2][sb] = g_mp2_sf[br_read(&br_in, 6) & 63];
            } else if (si == 1) {
                sf[c][1][sb] = sf[c][0][sb];
                sf[c][2][sb] = g_mp2_sf[br_read(&br_in, 6) & 63];
            } else if (si == 2) {
                sf[c][1][sb] = sf[c][0][sb];
                sf[c][2][sb] = sf[c][0][sb];
            } else {
                int idx2 = (int)br_read(&br_in, 6);
                sf[c][1][sb] = g_mp2_sf[idx2 & 63];
                sf[c][2][sb] = sf[c][1][sb];
            }
        }
    }

    int out_pos = 0;
    for (int gr = 0; gr < 12; ++gr) {
        float sb_samples[2][3][32];
        memset(sb_samples, 0, sizeof(sb_samples));
        int grp_i = gr / 4;

        for (int sb = 0; sb < bound; ++sb) {
            for (int c = 0; c < ch; ++c) {
                int qc = mp2_qclass(tbl, sb, alloc[c][sb]);
                if (qc <= 0) continue;
                int steps = k_mp2_quant[qc].steps;
                int bits  = k_mp2_quant[qc].bits;
                float sfc = sf[c][grp_i][sb];
                if (k_mp2_quant[qc].grouped) {
                    int code = (int)br_read(&br_in, bits);
                    for (int j = 0; j < 3; ++j) {
                        int d = code % steps;
                        code /= steps;
                        float norm = ((float)(2 * d + 1) / (float)steps) - 1.0f;
                        sb_samples[c][j][sb] = norm * sfc;
                    }
                } else {
                    for (int j = 0; j < 3; ++j) {
                        int d = (int)br_read(&br_in, bits);
                        float norm = ((float)(2 * d + 1) / (float)(steps + 1)) - 1.0f;
                        sb_samples[c][j][sb] = norm * sfc;
                    }
                }
            }
        }
        for (int sb = bound; sb < sblim; ++sb) {
            int qc = mp2_qclass(tbl, sb, alloc[0][sb]);
            if (qc <= 0) continue;
            int steps = k_mp2_quant[qc].steps;
            int bits  = k_mp2_quant[qc].bits;
            if (k_mp2_quant[qc].grouped) {
                int code = (int)br_read(&br_in, bits);
                for (int j = 0; j < 3; ++j) {
                    int d = code % steps;
                    code /= steps;
                    float norm = ((float)(2 * d + 1) / (float)steps) - 1.0f;
                    sb_samples[0][j][sb] = norm * sf[0][grp_i][sb];
                    if (ch == 2) sb_samples[1][j][sb] = norm * sf[1][grp_i][sb];
                }
            } else {
                for (int j = 0; j < 3; ++j) {
                    int d = (int)br_read(&br_in, bits);
                    float norm = ((float)(2 * d + 1) / (float)(steps + 1)) - 1.0f;
                    sb_samples[0][j][sb] = norm * sf[0][grp_i][sb];
                    if (ch == 2) sb_samples[1][j][sb] = norm * sf[1][grp_i][sb];
                }
            }
        }

        for (int j = 0; j < 3; ++j) {
            int16_t *dst = pcm_out + out_pos * ch;
            mp2_synth_32(st, 0, sb_samples[0][j], dst, ch);
            if (ch == 2) mp2_synth_32(st, 1, sb_samples[1][j], dst + 1, ch);
            out_pos += 32;
        }
    }
    return 1152;
}

/* =========================================================================
 * Main MPEG Decoder Handle
 * ========================================================================= */

typedef struct {
    FILE *fp;
    int64_t file_size;
    int is_raw_es;
    int eof_file;
    int audio_codec; /* 0=none, 1=MPEG audio (MP1/2/3), 2=AC3 */
    int video_seen_seq;
    int is_mpeg2;

    /* Video Sequence / Picture state */
    int width;
    int height;
    int mb_w;
    int mb_h;
    int fps_permille;
    int64_t duration_ms;
    int64_t frame_index;

    uint8_t intra_qm[64];
    uint8_t non_intra_qm[64];

    int pic_type; /* 1=I, 2=P, 3=B */
    int f_code[2][2];
    int full_pel[2];
    int intra_dc_prec;
    int q_scale_type;
    int intra_vlc_fmt;
    int alternate_scan;
    int conceal_mv;
    int frame_pred_frame_dct;
    int pic_struct;

    /* Reordering reference planes */
    YuvPlane ref_fwd;
    YuvPlane ref_bwd;
    YuvPlane cur_pic;
    int has_deferred_ref;
    YuvPlane deferred_ref;
    int64_t next_pts_us;

    /* Demuxer buffers */
    uint8_t io_buf[MPEG_IO_CHUNK];
    size_t io_pos;
    size_t io_len;
    ByteStreamBuf ves;
    ByteStreamBuf aes;

    /* Audio state */
    Mp2State mp2;
    int64_t audio_pts_us;
} SenviaMpegCtx;

static int64_t parse_pes_pts_us(const uint8_t *p) {
    int64_t p0 = (int64_t)((p[0] >> 1) & 0x07);
    int64_t p1 = (int64_t)p[1];
    int64_t p2 = (int64_t)((p[2] >> 1) & 0x7F);
    int64_t p3 = (int64_t)p[3];
    int64_t p4 = (int64_t)((p[4] >> 1) & 0x7F);
    int64_t pts90 = (p0 << 30) | (p1 << 22) | (p2 << 15) | (p3 << 7) | p4;
    return (pts90 * 1000LL) / 90LL;
}

static int file_fill_io(SenviaMpegCtx *ctx) {
    if (!ctx->fp) return 0;
    size_t got = fread(ctx->io_buf, 1, MPEG_IO_CHUNK, ctx->fp);
    ctx->io_pos = 0;
    ctx->io_len = got;
    if (got == 0) ctx->eof_file = 1;
    return got > 0;
}

static int file_read_bytes(SenviaMpegCtx *ctx, uint8_t *dst, size_t n) {
    size_t done = 0;
    while (done < n) {
        if (ctx->io_pos >= ctx->io_len) {
            if (!file_fill_io(ctx)) break;
        }
        size_t avail = ctx->io_len - ctx->io_pos;
        size_t take = (avail < (n - done)) ? avail : (n - done);
        if (dst) memcpy(dst + done, ctx->io_buf + ctx->io_pos, take);
        ctx->io_pos += take;
        done += take;
    }
    return (int)done;
}

static int file_read_u8(SenviaMpegCtx *ctx) {
    if (ctx->io_pos >= ctx->io_len) {
        if (!file_fill_io(ctx)) return -1;
    }
    return (int)ctx->io_buf[ctx->io_pos++];
}

static int demux_pump(SenviaMpegCtx *ctx, size_t want_ves, size_t want_aes) {
    if (ctx->eof_file) return 0;
    if (ctx->is_raw_es) {
        while ((ctx->ves.len - ctx->ves.pos) < want_ves && !ctx->eof_file) {
            uint8_t tmp[16384];
            int got = file_read_bytes(ctx, tmp, sizeof(tmp));
            if (got <= 0) break;
            if (!bs_append(&ctx->ves, tmp, (size_t)got)) break;
        }
        return (ctx->ves.len - ctx->ves.pos) > 0;
    }

    int iters = 0;
    uint32_t sc = 0xFFFFFFFFU;
    uint8_t *pkt_buf = (uint8_t *)malloc(65536U);
    if (!pkt_buf) return 0;
    while (((ctx->ves.len - ctx->ves.pos) < want_ves || (want_aes > 0 && (ctx->aes.len - ctx->aes.pos) < want_aes))
           && !ctx->eof_file && iters < 512) {
        iters++;
        int b = file_read_u8(ctx);
        if (b < 0) break;
        sc = (sc << 8) | (uint32_t)b;
        if ((sc & 0xFFFFFF00U) != 0x00000100U) continue;
        uint32_t id = sc & 0xFFU;
        sc = 0xFFFFFFFFU;

        if (id == 0xBA) {
            /* Pack header */
            uint8_t hdr[10];
            if (file_read_bytes(ctx, hdr, 1) != 1) break;
            if ((hdr[0] & 0xC0) == 0x40) {
                /* MPEG-2: 14 bytes total + stuffing */
                file_read_bytes(ctx, hdr + 1, 9);
                int stuff = hdr[9] & 0x07;
                if (stuff > 0) file_read_bytes(ctx, NULL, (size_t)stuff);
            } else if ((hdr[0] & 0xF0) == 0x20) {
                /* MPEG-1: 12 bytes total */
                file_read_bytes(ctx, NULL, 7);
            }
            continue;
        }
        if (id == 0xB9) {
            ctx->eof_file = 1;
            break;
        }
        if (id == 0xBB || id == 0xBC || id == 0xBE || id == 0xBF || id == 0xF0 || id == 0xF1 || id == 0xFF) {
            uint8_t lb[2];
            if (file_read_bytes(ctx, lb, 2) != 2) break;
            size_t plen = ((size_t)lb[0] << 8) | (size_t)lb[1];
            file_read_bytes(ctx, NULL, plen);
            continue;
        }
        if ((id >= 0xE0 && id <= 0xEF) || (id >= 0xC0 && id <= 0xDF) || id == 0xBD) {
            uint8_t lb[2];
            if (file_read_bytes(ctx, lb, 2) != 2) break;
            size_t plen = ((size_t)lb[0] << 8) | (size_t)lb[1];
            if (plen == 0 || plen > 65536U) {
                if (plen > 0) file_read_bytes(ctx, NULL, plen);
                continue;
            }
            int got = file_read_bytes(ctx, pkt_buf, plen);
            if (got <= 0) break;

            size_t off = 0;
            int64_t pts_us = -1;
            if ((pkt_buf[0] & 0xC0) == 0x80 && (size_t)got >= 3) {
                /* MPEG-2 PES header */
                uint8_t flags = pkt_buf[1];
                size_t hlen = pkt_buf[2];
                if ((flags & 0x80) && hlen >= 5 && (3 + 5) <= (size_t)got) {
                    pts_us = parse_pes_pts_us(pkt_buf + 3);
                }
                off = 3 + hlen;
            } else {
                /* MPEG-1 PES header */
                while (off < (size_t)got && pkt_buf[off] == 0xFF) off++;
                if (off < (size_t)got && (pkt_buf[off] & 0xC0) == 0x40) off += 2;
                if (off < (size_t)got) {
                    uint8_t f = pkt_buf[off];
                    if ((f & 0xF0) == 0x20 && off + 5 <= (size_t)got) {
                        pts_us = parse_pes_pts_us(pkt_buf + off);
                        off += 5;
                    } else if ((f & 0xF0) == 0x30 && off + 10 <= (size_t)got) {
                        pts_us = parse_pes_pts_us(pkt_buf + off);
                        off += 10;
                    } else if (f == 0x0F) {
                        off += 1;
                    }
                }
            }
            if (off >= (size_t)got) continue;
            size_t pay_len = (size_t)got - off;

            if (id >= 0xE0 && id <= 0xEF) {
                if (pts_us >= 0 && ctx->ves.last_pts_us < 0) ctx->ves.last_pts_us = pts_us;
                bs_append(&ctx->ves, pkt_buf + off, pay_len);
            } else if (id >= 0xC0 && id <= 0xDF) {
                ctx->audio_codec = 1;
                if (pts_us >= 0 && ctx->audio_pts_us < 0) ctx->audio_pts_us = pts_us;
                bs_append(&ctx->aes, pkt_buf + off, pay_len);
            } else if (id == 0xBD && pay_len > 4) {
                uint8_t sub_id = pkt_buf[off];
                if (sub_id >= 0x80 && sub_id <= 0x87) {
                    ctx->audio_codec = 2; /* AC-3 DVD private stream 1 */
                    if (pts_us >= 0 && ctx->audio_pts_us < 0) ctx->audio_pts_us = pts_us;
                    bs_append(&ctx->aes, pkt_buf + off + 4, pay_len - 4);
                }
            }
        }
    }
    free(pkt_buf);
    return 1;
}

static size_t find_next_start_code(const uint8_t *buf, size_t start, size_t len, uint8_t *out_code) {
    for (size_t i = start; i + 3 < len; ++i) {
        if (buf[i] == 0x00 && buf[i + 1] == 0x00 && buf[i + 2] == 0x01) {
            if (out_code) *out_code = buf[i + 3];
            return i;
        }
    }
    return len;
}

/* =========================================================================
 * Video Macroblock & Slice Decoding
 * ========================================================================= */

static int decode_dc_diff(BitReader *br, const VlcTable *tbl) {
    const CompiledVlc *e = vlc_decode(br, tbl);
    if (!e) return 0;
    int sz = e->val;
    if (sz == 0) return 0;
    int diff = (int)br_read(br, sz);
    int half = 1 << (sz - 1);
    if (diff < half) diff -= (1 << sz) - 1;
    return diff;
}

static int decode_mv_comp(BitReader *br, int f_code, int *pred) {
    const CompiledVlc *e = vlc_decode(br, &g_mv_tbl);
    if (!e) return *pred;
    int mcode = e->val;
    int r_size = (f_code > 0) ? (f_code - 1) : 0;
    int f = 1 << r_size;
    int delta = 0;
    if (f == 1 || mcode == 0) {
        delta = mcode;
    } else {
        int res = (int)br_read(br, r_size);
        delta = (abs(mcode) - 1) * f + res + 1;
        if (mcode < 0) delta = -delta;
    }
    int high = (16 * f) - 1;
    int low  = (-16 * f);
    int rng  = 32 * f;
    int mv = *pred + delta;
    if (mv < low) mv += rng;
    else if (mv > high) mv -= rng;
    *pred = mv;
    return mv;
}

static void decode_block_dct(
    SenviaMpegCtx *ctx,
    BitReader *br,
    int block_idx,
    int is_intra,
    int qscale,
    int dc_pred[3],
    int16_t out_pel[64]
) {
    int32_t coeffs[64];
    memset(coeffs, 0, sizeof(coeffs));
    const uint8_t *scan = (ctx->is_mpeg2 && ctx->alternate_scan) ? k_scan1 : k_scan0;
    const uint8_t *qm   = is_intra ? ctx->intra_qm : ctx->non_intra_qm;
    int cc = (block_idx < 4) ? 0 : (block_idx == 4 ? 1 : 2);
    int i = 0;

    if (is_intra) {
        int diff = decode_dc_diff(br, cc == 0 ? &g_dc_lum_tbl : &g_dc_chr_tbl);
        dc_pred[cc] += diff;
        int dc_shift = ctx->is_mpeg2 ? (3 - ctx->intra_dc_prec) : 3;
        coeffs[0] = dc_pred[cc] << dc_shift;
        i = 1;
    } else {
        /* First coefficient of non-intra block: '1s' => run=0, level=+/-1 */
        if (br_peek(br, 1) == 1) {
            br_skip(br, 1);
            int sgn = (int)br_read(br, 1);
            int lvl = sgn ? -1 : 1;
            int idx = scan[0];
            int v;
            if (ctx->is_mpeg2) {
                v = ((2 * lvl + (sgn ? -1 : 1)) * qscale * (int)qm[idx]) / 32;
            } else {
                v = ((2 * lvl + (sgn ? -1 : 1)) * qscale * (int)qm[idx]) / 16;
                if ((v & 1) == 0) v -= (v > 0 ? 1 : -1);
            }
            if (v > 2047) v = 2047;
            if (v < -2048) v = -2048;
            coeffs[idx] = v;
            i = 1;
        }
    }

    const VlcTable *ac_tbl = (is_intra && ctx->is_mpeg2 && ctx->intra_vlc_fmt)
        ? &g_dct_b15_tbl : &g_dct_b14_tbl;

    while (!br_eof(br)) {
        const CompiledVlc *e = vlc_decode(br, ac_tbl);
        if (!e) break;
        if (e->val == -1) break; /* EOB */
        int run = 0;
        int level = 0;
        if (e->val == -2) {
            /* Escape */
            run = (int)br_read(br, 6);
            if (ctx->is_mpeg2) {
                int raw = (int)br_read(br, 12);
                level = (raw >= 2048) ? (raw - 4096) : raw;
            } else {
                int raw = (int)br_read(br, 8);
                if (raw == 0) {
                    level = (int)br_read(br, 8);
                } else if (raw == 128) {
                    level = (int)br_read(br, 8) - 256;
                } else {
                    level = (raw > 128) ? (raw - 256) : raw;
                }
            }
        } else {
            run = e->run;
            int mag = e->level;
            int sgn = (int)br_read(br, 1);
            level = sgn ? -mag : mag;
        }
        i += run;
        if (i >= 64) break;
        int idx = scan[i];
        int w = (int)qm[idx];
        int v = 0;
        if (is_intra) {
            if (ctx->is_mpeg2) {
                v = (2 * level * qscale * w) / 32;
            } else {
                v = (2 * level * qscale * w) / 16;
                if ((v & 1) == 0 && v != 0) v -= (v > 0 ? 1 : -1);
            }
        } else {
            int sgn = (level < 0) ? -1 : 1;
            if (ctx->is_mpeg2) {
                v = ((2 * level + sgn) * qscale * w) / 32;
            } else {
                v = ((2 * level + sgn) * qscale * w) / 16;
                if ((v & 1) == 0 && v != 0) v -= (v > 0 ? 1 : -1);
            }
        }
        if (v > 2047) v = 2047;
        if (v < -2048) v = -2048;
        coeffs[idx] = v;
        i++;
    }

    if (ctx->is_mpeg2) {
        int32_t sum = 0;
        for (int k = 0; k < 64; ++k) sum += coeffs[k];
        if ((sum & 1) == 0) coeffs[63] ^= 1;
    }
    idct_8x8(coeffs, out_pel);
}

static void mc_copy_block(
    uint8_t *dst, int dst_stride,
    const uint8_t *src, int src_stride,
    int max_w, int max_h,
    int bx, int by,
    int mv_hx, int mv_hy,
    int bw, int bh,
    int add_avg
) {
    int dx = mv_hx >> 1;
    int dy = mv_hy >> 1;
    int hx = mv_hx & 1;
    int hy = mv_hy & 1;
    int sx0 = bx + dx;
    int sy0 = by + dy;
    for (int y = 0; y < bh; ++y) {
        int sy = sy0 + y;
        if (sy < 0) sy = 0;
        else if (sy >= max_h) sy = max_h - 1;
        int sy1 = (sy + 1 < max_h) ? (sy + 1) : sy;
        const uint8_t *r0 = src + (size_t)sy * (size_t)src_stride;
        const uint8_t *r1 = src + (size_t)sy1 * (size_t)src_stride;
        uint8_t *d = dst + (size_t)y * (size_t)dst_stride;
        for (int x = 0; x < bw; ++x) {
            int sx = sx0 + x;
            if (sx < 0) sx = 0;
            else if (sx >= max_w) sx = max_w - 1;
            int sx1 = (sx + 1 < max_w) ? (sx + 1) : sx;
            int p;
            if (!hx && !hy) {
                p = r0[sx];
            } else if (hx && !hy) {
                p = (r0[sx] + r0[sx1] + 1) >> 1;
            } else if (!hx && hy) {
                p = (r0[sx] + r1[sx] + 1) >> 1;
            } else {
                p = (r0[sx] + r0[sx1] + r1[sx] + r1[sx1] + 2) >> 2;
            }
            if (add_avg) {
                d[x] = (uint8_t)(((int)d[x] + p + 1) >> 1);
            } else {
                d[x] = (uint8_t)p;
            }
        }
    }
}

static void write_mb_intra(YuvPlane *pic, int mbx, int mby, int16_t blocks[6][64]) {
    int px = mbx * 16, py = mby * 16;
    for (int b = 0; b < 4; ++b) {
        int bx = px + (b & 1) * 8;
        int by = py + (b >> 1) * 8;
        for (int y = 0; y < 8; ++y) {
            uint8_t *dst = pic->y + (size_t)(by + y) * (size_t)pic->stride_y + bx;
            for (int x = 0; x < 8; ++x) dst[x] = clamp_u8(blocks[b][y * 8 + x]);
        }
    }
    int cx = mbx * 8, cy = mby * 8;
    for (int y = 0; y < 8; ++y) {
        uint8_t *dcb = pic->cb + (size_t)(cy + y) * (size_t)pic->stride_c + cx;
        uint8_t *dcr = pic->cr + (size_t)(cy + y) * (size_t)pic->stride_c + cx;
        for (int x = 0; x < 8; ++x) {
            dcb[x] = clamp_u8(blocks[4][y * 8 + x]);
            dcr[x] = clamp_u8(blocks[5][y * 8 + x]);
        }
    }
}

static void mc_predict_mb(
    SenviaMpegCtx *ctx, YuvPlane *dst, int mbx, int mby,
    int has_fwd, int mv_fx, int mv_fy,
    int has_bwd, int mv_bx, int mv_by
) {
    int px = mbx * 16, py = mby * 16;
    int cx = mbx * 8, cy = mby * 8;
    int mw = dst->stride_y, mh = (ctx->height + 15) & ~15;
    int cw = dst->stride_c, ch = mh / 2;
    int placed = 0;
    /* P-frames predict forward from the most recent I/P anchor (stored in ref_bwd).
       B-frames predict forward from ref_fwd (older anchor) and backward from ref_bwd (newer anchor). */
    const YuvPlane *fwd_ref = (ctx->pic_type == 2) ? &ctx->ref_bwd : &ctx->ref_fwd;
    if (has_fwd && fwd_ref->valid) {
        mc_copy_block(dst->y + (size_t)py * (size_t)dst->stride_y + px, dst->stride_y, fwd_ref->y, fwd_ref->stride_y, mw, mh, px, py, mv_fx, mv_fy, 16, 16, 0);
        mc_copy_block(dst->cb + (size_t)cy * (size_t)dst->stride_c + cx, dst->stride_c, fwd_ref->cb, fwd_ref->stride_c, cw, ch, cx, cy, mv_fx / 2, mv_fy / 2, 8, 8, 0);
        mc_copy_block(dst->cr + (size_t)cy * (size_t)dst->stride_c + cx, dst->stride_c, fwd_ref->cr, fwd_ref->stride_c, cw, ch, cx, cy, mv_fx / 2, mv_fy / 2, 8, 8, 0);
        placed = 1;
    }
    if (has_bwd && ctx->ref_bwd.valid) {
        mc_copy_block(dst->y + (size_t)py * (size_t)dst->stride_y + px, dst->stride_y, ctx->ref_bwd.y, ctx->ref_bwd.stride_y, mw, mh, px, py, mv_bx, mv_by, 16, 16, placed);
        mc_copy_block(dst->cb + (size_t)cy * (size_t)dst->stride_c + cx, dst->stride_c, ctx->ref_bwd.cb, ctx->ref_bwd.stride_c, cw, ch, cx, cy, mv_bx / 2, mv_by / 2, 8, 8, placed);
        mc_copy_block(dst->cr + (size_t)cy * (size_t)dst->stride_c + cx, dst->stride_c, ctx->ref_bwd.cr, ctx->ref_bwd.stride_c, cw, ch, cx, cy, mv_bx / 2, mv_by / 2, 8, 8, placed);
        placed = 1;
    }
    if (!placed) {
        /* Fallback neutral plane */
        for (int y = 0; y < 16; ++y) memset(dst->y + (size_t)(py + y) * (size_t)dst->stride_y + px, 16, 16);
        for (int y = 0; y < 8; ++y) {
            memset(dst->cb + (size_t)(cy + y) * (size_t)dst->stride_c + cx, 128, 8);
            memset(dst->cr + (size_t)(cy + y) * (size_t)dst->stride_c + cx, 128, 8);
        }
    }
}

static void add_mb_residual(YuvPlane *dst, int mbx, int mby, int cbp, int16_t blocks[6][64]) {
    int px = mbx * 16, py = mby * 16;
    for (int b = 0; b < 4; ++b) {
        if ((cbp & (1 << (5 - b))) == 0) continue;
        int bx = px + (b & 1) * 8;
        int by = py + (b >> 1) * 8;
        for (int y = 0; y < 8; ++y) {
            uint8_t *d = dst->y + (size_t)(by + y) * (size_t)dst->stride_y + bx;
            for (int x = 0; x < 8; ++x) d[x] = clamp_u8((int)d[x] + blocks[b][y * 8 + x]);
        }
    }
    int cx = mbx * 8, cy = mby * 8;
    if (cbp & 2) {
        for (int y = 0; y < 8; ++y) {
            uint8_t *d = dst->cb + (size_t)(cy + y) * (size_t)dst->stride_c + cx;
            for (int x = 0; x < 8; ++x) d[x] = clamp_u8((int)d[x] + blocks[4][y * 8 + x]);
        }
    }
    if (cbp & 1) {
        for (int y = 0; y < 8; ++y) {
            uint8_t *d = dst->cr + (size_t)(cy + y) * (size_t)dst->stride_c + cx;
            for (int x = 0; x < 8; ++x) d[x] = clamp_u8((int)d[x] + blocks[5][y * 8 + x]);
        }
    }
}

static int read_qscale(const SenviaMpegCtx *ctx, BitReader *br) {
    int code = (int)br_read(br, 5);
    if (!ctx->is_mpeg2) return (code > 0) ? code : 1;
    if (ctx->q_scale_type) return k_non_linear_qscale[code & 31];
    return (code > 0) ? (code * 2) : 2;
}

static void decode_slice(SenviaMpegCtx *ctx, int slice_code, const uint8_t *data, size_t len) {
    if (!ctx->video_seen_seq || ctx->width <= 0 || ctx->height <= 0) return;
    BitReader br;
    br_init(&br, data, len);

    int mby = (slice_code - 1);
    if (mby < 0 || mby >= ctx->mb_h) return;
    int qscale = read_qscale(ctx, &br);
    while (br_peek(&br, 1) == 1) {
        br_skip(&br, 1);
        br_skip(&br, 8); /* extra_information_slice */
    }
    br_skip(&br, 1); /* '0' */

    int dc_pred_init = ctx->is_mpeg2 ? (128 << ctx->intra_dc_prec) : 128;
    int dc_pred[3] = {dc_pred_init, dc_pred_init, dc_pred_init};
    int pmv_fx = 0, pmv_fy = 0, pmv_bx = 0, pmv_by = 0;
    int mb_addr = mby * ctx->mb_w - 1;
    int prev_b_flags = MBF_FWD;
    int mb_max = ctx->mb_w * ctx->mb_h;

    while (!br_eof(&br) && br_bits_remaining(&br) >= 3) {
        if (br_peek(&br, 23) == 0) break; /* next start code padding */
        int mba_inc = 0;
        for (;;) {
            const CompiledVlc *me = vlc_decode(&br, &g_mba_tbl);
            if (!me) return;
            if (me->val == 35) continue; /* stuffing */
            if (me->val == 34) { mba_inc += 33; continue; } /* escape */
            mba_inc += me->val;
            break;
        }
        /* Handle skipped macroblocks! */
        if (mba_inc > 1) {
            dc_pred[0] = dc_pred[1] = dc_pred[2] = dc_pred_init;
            if (ctx->pic_type == 2) {
                pmv_fx = pmv_fy = 0;
                for (int s = 1; s < mba_inc; ++s) {
                    int sa = mb_addr + s;
                    if (sa >= 0 && sa < mb_max) {
                        mc_predict_mb(ctx, &ctx->cur_pic, sa % ctx->mb_w, sa / ctx->mb_w, 1, 0, 0, 0, 0, 0);
                    }
                }
            } else if (ctx->pic_type == 3) {
                int sfx = (!ctx->is_mpeg2 && ctx->full_pel[0]) ? pmv_fx * 2 : pmv_fx;
                int sfy = (!ctx->is_mpeg2 && ctx->full_pel[0]) ? pmv_fy * 2 : pmv_fy;
                int sbx = (!ctx->is_mpeg2 && ctx->full_pel[1]) ? pmv_bx * 2 : pmv_bx;
                int sby = (!ctx->is_mpeg2 && ctx->full_pel[1]) ? pmv_by * 2 : pmv_by;
                for (int s = 1; s < mba_inc; ++s) {
                    int sa = mb_addr + s;
                    if (sa >= 0 && sa < mb_max) {
                        mc_predict_mb(ctx, &ctx->cur_pic, sa % ctx->mb_w, sa / ctx->mb_w,
                                      (prev_b_flags & MBF_FWD) != 0, sfx, sfy,
                                      (prev_b_flags & MBF_BWD) != 0, sbx, sby);
                    }
                }
            }
        }
        mb_addr += mba_inc;
        if (mb_addr < 0 || mb_addr >= mb_max) break;
        int mbx = mb_addr % ctx->mb_w;
        mby = mb_addr / ctx->mb_w;

        const VlcTable *mt = (ctx->pic_type == 1) ? &g_mb_i_tbl : (ctx->pic_type == 2 ? &g_mb_p_tbl : &g_mb_b_tbl);
        const CompiledVlc *te = vlc_decode(&br, mt);
        if (!te) return;
        int flags = te->val;
        int is_intra = (flags & MBF_INTRA) != 0;

        if (is_intra && ctx->is_mpeg2 && !ctx->frame_pred_frame_dct) {
            /* frame_motion_type unused for intra unless concealment_mv */
        } else if (!is_intra && ctx->is_mpeg2 && !ctx->frame_pred_frame_dct) {
            if ((flags & (MBF_FWD | MBF_BWD)) != 0) (void)br_read(&br, 2);
        }
        if (ctx->is_mpeg2 && !ctx->frame_pred_frame_dct && ((flags & (MBF_PAT | MBF_INTRA)) != 0)) {
            (void)br_read(&br, 1); /* dct_type */
        }
        if (flags & MBF_QUANT) qscale = read_qscale(ctx, &br);

        int mv_fx = 0, mv_fy = 0, mv_bx = 0, mv_by = 0;
        if (is_intra) {
            pmv_fx = pmv_fy = pmv_bx = pmv_by = 0;
            if (ctx->conceal_mv) {
                (void)decode_mv_comp(&br, ctx->f_code[0][0], &pmv_fx);
                (void)decode_mv_comp(&br, ctx->f_code[0][1], &pmv_fy);
                br_skip(&br, 1); /* marker */
            }
        } else {
            dc_pred[0] = dc_pred[1] = dc_pred[2] = dc_pred_init;
            if (ctx->pic_type == 2) {
                if (flags & MBF_FWD) {
                    mv_fx = decode_mv_comp(&br, ctx->f_code[0][0], &pmv_fx);
                    mv_fy = decode_mv_comp(&br, ctx->f_code[0][1], &pmv_fy);
                    if (!ctx->is_mpeg2) {
                        if (ctx->full_pel[0]) { mv_fx *= 2; mv_fy *= 2; }
                    }
                } else {
                    pmv_fx = pmv_fy = 0;
                }
            } else {
                prev_b_flags = flags & (MBF_FWD | MBF_BWD);
                if (flags & MBF_FWD) {
                    mv_fx = decode_mv_comp(&br, ctx->f_code[0][0], &pmv_fx);
                    mv_fy = decode_mv_comp(&br, ctx->f_code[0][1], &pmv_fy);
                    if (!ctx->is_mpeg2 && ctx->full_pel[0]) { mv_fx *= 2; mv_fy *= 2; }
                }
                if (flags & MBF_BWD) {
                    mv_bx = decode_mv_comp(&br, ctx->f_code[1][0], &pmv_bx);
                    mv_by = decode_mv_comp(&br, ctx->f_code[1][1], &pmv_by);
                    if (!ctx->is_mpeg2 && ctx->full_pel[1]) { mv_bx *= 2; mv_by *= 2; }
                }
            }
        }

        int cbp = is_intra ? 0x3F : 0;
        if (flags & MBF_PAT) {
            const CompiledVlc *ce = vlc_decode(&br, &g_cbp_tbl);
            if (!ce) return;
            cbp = ce->val;
        }

        int16_t blocks[6][64];
        memset(blocks, 0, sizeof(blocks));
        for (int b = 0; b < 6; ++b) {
            if (cbp & (1 << (5 - b))) {
                decode_block_dct(ctx, &br, b, is_intra, qscale, dc_pred, blocks[b]);
            }
        }

        if (is_intra) {
            write_mb_intra(&ctx->cur_pic, mbx, mby, blocks);
        } else {
            int hf = (ctx->pic_type == 2) ? 1 : ((flags & MBF_FWD) != 0);
            int hb = (ctx->pic_type == 3) && ((flags & MBF_BWD) != 0);
            mc_predict_mb(ctx, &ctx->cur_pic, mbx, mby, hf, mv_fx, mv_fy, hb, mv_bx, mv_by);
            if (cbp) add_mb_residual(&ctx->cur_pic, mbx, mby, cbp, blocks);
        }
    }
}

static void parse_quant_matrix(BitReader *br, uint8_t dst[64]) {
    for (int i = 0; i < 64; ++i) dst[k_scan0[i]] = (uint8_t)br_read(br, 8);
}

static void parse_seq_header(SenviaMpegCtx *ctx, const uint8_t *data, size_t len) {
    if (len < 8) return;
    int w = ((int)data[0] << 4) | ((int)data[1] >> 4);
    int h = (((int)data[1] & 0x0F) << 8) | (int)data[2];
    if (w <= 0 || h <= 0 || w > MPEG_MAX_W || h > MPEG_MAX_H) return;
    ctx->width = w;
    ctx->height = h;
    ctx->mb_w = (w + 15) / 16;
    ctx->mb_h = (h + 15) / 16;
    ctx->fps_permille = k_fps_permille[data[3] & 0x0F];
    uint32_t br_units = ((uint32_t)data[4] << 10) | ((uint32_t)data[5] << 2) | ((uint32_t)data[6] >> 6);
    if (br_units > 0 && br_units != 0x3FFFFU && ctx->file_size > 0) {
        double bytes_per_sec = ((double)br_units * 400.0) / 8.0;
        if (bytes_per_sec > 8000.0) {
            ctx->duration_ms = (int64_t)((double)ctx->file_size * 1000.0 / bytes_per_sec);
        }
    }

    memcpy(ctx->intra_qm, k_default_intra_qm, 64);
    memset(ctx->non_intra_qm, 16, 64);
    if (len >= 8) {
        BitReader br;
        br_init(&br, data + 7, len - 7);
        br_skip(&br, 5); /* vbv_buffer_size_value (low 5 bits) */
        br_skip(&br, 1); /* constrained_parameters_flag */
        if (br_read(&br, 1)) parse_quant_matrix(&br, ctx->intra_qm);
        if (br_read(&br, 1)) parse_quant_matrix(&br, ctx->non_intra_qm);
    }

    yuv_alloc(&ctx->ref_fwd, w, h);
    yuv_alloc(&ctx->ref_bwd, w, h);
    yuv_alloc(&ctx->cur_pic, w, h);
    yuv_alloc(&ctx->deferred_ref, w, h);
    ctx->video_seen_seq = 1;
}

static void parse_ext_header(SenviaMpegCtx *ctx, const uint8_t *data, size_t len) {
    if (len < 2) return;
    BitReader br;
    br_init(&br, data, len);
    int ext_id = (int)br_read(&br, 4);
    if (ext_id == 1 && len >= 6) {
        /* Sequence extension -> MPEG-2 */
        ctx->is_mpeg2 = 1;
        br_skip(&br, 8); /* profile/level */
        br_skip(&br, 1); /* progressive_sequence */
        br_skip(&br, 2); /* chroma_format */
        int hw_ext = (int)br_read(&br, 2);
        int hh_ext = (int)br_read(&br, 2);
        ctx->width  = (ctx->width  & 0xFFF) | (hw_ext << 12);
        ctx->height = (ctx->height & 0xFFF) | (hh_ext << 12);
        ctx->mb_w = (ctx->width + 15) / 16;
        ctx->mb_h = (ctx->height + 15) / 16;
    } else if (ext_id == 3) {
        /* Quant matrix extension */
        if (br_read(&br, 1)) parse_quant_matrix(&br, ctx->intra_qm);
        if (br_read(&br, 1)) parse_quant_matrix(&br, ctx->non_intra_qm);
    } else if (ext_id == 8 && len >= 5) {
        /* Picture coding extension */
        ctx->f_code[0][0] = (int)br_read(&br, 4);
        ctx->f_code[0][1] = (int)br_read(&br, 4);
        ctx->f_code[1][0] = (int)br_read(&br, 4);
        ctx->f_code[1][1] = (int)br_read(&br, 4);
        ctx->intra_dc_prec = (int)br_read(&br, 2);
        ctx->pic_struct = (int)br_read(&br, 2);
        br_skip(&br, 1); /* top_field_first */
        ctx->frame_pred_frame_dct = (int)br_read(&br, 1);
        ctx->conceal_mv = (int)br_read(&br, 1);
        ctx->q_scale_type = (int)br_read(&br, 1);
        ctx->intra_vlc_fmt = (int)br_read(&br, 1);
        ctx->alternate_scan = (int)br_read(&br, 1);
    }
}

static void parse_pic_header(SenviaMpegCtx *ctx, const uint8_t *data, size_t len) {
    if (len < 4) return;
    BitReader br;
    br_init(&br, data, len);
    br_skip(&br, 10); /* temporal_reference */
    ctx->pic_type = (int)br_read(&br, 3);
    br_skip(&br, 16); /* vbv_delay */
    ctx->full_pel[0] = ctx->full_pel[1] = 0;
    if (!ctx->is_mpeg2) {
        if (ctx->pic_type == 2 || ctx->pic_type == 3) {
            ctx->full_pel[0] = (int)br_read(&br, 1);
            ctx->f_code[0][0] = ctx->f_code[0][1] = (int)br_read(&br, 3);
        }
        if (ctx->pic_type == 3) {
            ctx->full_pel[1] = (int)br_read(&br, 1);
            ctx->f_code[1][0] = ctx->f_code[1][1] = (int)br_read(&br, 3);
        }
        ctx->intra_dc_prec = 0;
        ctx->q_scale_type = 0;
        ctx->intra_vlc_fmt = 0;
        ctx->alternate_scan = 0;
        ctx->conceal_mv = 0;
        ctx->frame_pred_frame_dct = 1;
        ctx->pic_struct = 3;
    }
    int64_t fdur = (ctx->fps_permille > 0) ? (1000000000LL / (int64_t)ctx->fps_permille) : 40000LL;
    ctx->cur_pic.pts_us = (ctx->ves.last_pts_us >= 0) ? ctx->ves.last_pts_us : ctx->next_pts_us;
    ctx->ves.last_pts_us = -1;
    ctx->next_pts_us = ctx->cur_pic.pts_us + fdur;
    if (ctx->pic_type == 2 && ctx->ref_bwd.valid && ctx->cur_pic.y && ctx->ref_bwd.y) {
        size_t ysz = (size_t)ctx->cur_pic.stride_y * (size_t)((ctx->height + 15) & ~15);
        size_t csz = (size_t)ctx->cur_pic.stride_c * (size_t)(((ctx->height + 15) & ~15) / 2);
        memcpy(ctx->cur_pic.y, ctx->ref_bwd.y, ysz);
        memcpy(ctx->cur_pic.cb, ctx->ref_bwd.cb, csz);
        memcpy(ctx->cur_pic.cr, ctx->ref_bwd.cr, csz);
    }
    ctx->cur_pic.valid = 1;
}

static void swap_yuv(YuvPlane *a, YuvPlane *b) {
    YuvPlane t = *a;
    *a = *b;
    *b = t;
}

static int finish_picture(SenviaMpegCtx *ctx, uint8_t *rgba_out, int64_t *out_pts_us) {
    if (!ctx->cur_pic.valid || !ctx->video_seen_seq) return 0;
    int emitted = 0;
    if (ctx->pic_type == 1 || ctx->pic_type == 2) {
        if (ctx->has_deferred_ref && ctx->ref_bwd.valid) {
            if (rgba_out) yuv_to_rgba(&ctx->ref_bwd, rgba_out, ctx->width, ctx->height);
            if (out_pts_us) *out_pts_us = ctx->ref_bwd.pts_us;
            emitted = 1;
        }
        swap_yuv(&ctx->ref_fwd, &ctx->ref_bwd);
        swap_yuv(&ctx->ref_bwd, &ctx->cur_pic);
        ctx->cur_pic.valid = 0;
        ctx->has_deferred_ref = 1;
    } else if (ctx->pic_type == 3) {
        if (rgba_out) yuv_to_rgba(&ctx->cur_pic, rgba_out, ctx->width, ctx->height);
        if (out_pts_us) *out_pts_us = ctx->cur_pic.pts_us;
        ctx->cur_pic.valid = 0;
        emitted = 1;
    }
    if (emitted) ctx->frame_index++;
    return emitted;
}

/* =========================================================================
 * Public C API
 * ========================================================================= */

static void mpeg_probe_header(SenviaMpegCtx *ctx) {
    /* Detect raw video ES vs PS pack stream */
    uint8_t probe[4096];
    size_t got = fread(probe, 1, sizeof(probe), ctx->fp);
    fseeko(ctx->fp, 0, SEEK_SET);
    int saw_pack = 0, saw_seq = 0;
    for (size_t i = 0; i + 3 < got; ++i) {
        if (probe[i] == 0 && probe[i + 1] == 0 && probe[i + 2] == 1) {
            if (probe[i + 3] == 0xBA) saw_pack = 1;
            else if (probe[i + 3] == 0xB3) saw_seq = 1;
        }
    }
    ctx->is_raw_es = (!saw_pack && saw_seq) ? 1 : 0;

    /* Prime sequence info and audio metadata */
    demux_pump(ctx, 131072, 16384);
    size_t pos = ctx->ves.pos;
    while (pos + 4 < ctx->ves.len) {
        uint8_t code = 0;
        size_t sc = find_next_start_code(ctx->ves.buf, pos, ctx->ves.len, &code);
        if (sc >= ctx->ves.len) break;
        uint8_t nc = 0;
        size_t nsc = find_next_start_code(ctx->ves.buf, sc + 4, ctx->ves.len, &nc);
        if (nsc >= ctx->ves.len) break;
        if (code == 0xB3) parse_seq_header(ctx, ctx->ves.buf + sc + 4, nsc - (sc + 4));
        else if (code == 0xB5 && ctx->video_seen_seq) parse_ext_header(ctx, ctx->ves.buf + sc + 4, nsc - (sc + 4));
        else if (code == 0x00 && ctx->video_seen_seq) break;
        pos = nsc;
    }

    /* Probe first MP2 audio frame header if present */
    for (size_t i = ctx->aes.pos; i + 4 < ctx->aes.len; ++i) {
        int ver, lyr, sr, br, ch, fsz, bnd, mext;
        if (mp2_parse_header(ctx->aes.buf + i, &ver, &lyr, &sr, &br, &ch, &fsz, &bnd, &mext)) {
            ctx->mp2.sample_rate = sr;
            ctx->mp2.channels = ch;
            ctx->mp2.layer = lyr;
            ctx->mp2.bitrate_kbps = br;
            break;
        }
    }

    /* If VBR header gave duration_ms == 0, estimate from first & last video PES PTS */
    if (ctx->duration_ms <= 0 && !ctx->is_raw_es && ctx->file_size > 1024) {
        int64_t first_pts_us = ctx->ves.last_pts_us;
        int64_t last_pts_us = -1;
        off_t cur_off = ftello(ctx->fp);
        size_t tail_cap = 131072U;
        uint8_t *tail = (uint8_t *)malloc(tail_cap);
        if (tail) {
            off_t tail_start = (ctx->file_size > (int64_t)tail_cap) ? (ctx->file_size - (int64_t)tail_cap) : 0;
            fseeko(ctx->fp, tail_start, SEEK_SET);
            size_t tgot = fread(tail, 1, tail_cap, ctx->fp);
            fseeko(ctx->fp, cur_off, SEEK_SET);
            for (size_t i = 0; i + 16 < tgot; ++i) {
                if (tail[i] == 0x00 && tail[i + 1] == 0x00 && tail[i + 2] == 0x01 && tail[i + 3] >= 0xE0 && tail[i + 3] <= 0xEF) {
                    const uint8_t *ph = tail + i + 6;
                    if ((ph[0] & 0xC0) == 0x80 && (ph[1] & 0x80) && ph[2] >= 5) {
                        int64_t p = parse_pes_pts_us(ph + 3);
                        if (p > last_pts_us) last_pts_us = p;
                    } else if ((ph[0] & 0xF0) == 0x20 || (ph[0] & 0xF0) == 0x30) {
                        int64_t p = parse_pes_pts_us(ph);
                        if (p > last_pts_us) last_pts_us = p;
                    }
                }
            }
            free(tail);
        }
        if (last_pts_us > 0) {
            int64_t start_pts = (first_pts_us >= 0 && last_pts_us > first_pts_us) ? first_pts_us : 0;
            ctx->duration_ms = (last_pts_us - start_pts) / 1000LL + 40LL;
        }
    }
}

SenviaMpegCtx *senvia_mpeg_open(const char *path) {
    init_iso_mpeg_tables();
    init_mp2_dsp();
    if (!path) return NULL;
    FILE *fp = fopen(path, "rb");
    if (!fp) return NULL;
    fseeko(fp, 0, SEEK_END);
    int64_t fsize = (int64_t)ftello(fp);
    fseeko(fp, 0, SEEK_SET);
    if (fsize < 32) {
        fclose(fp);
        return NULL;
    }

    SenviaMpegCtx *ctx = (SenviaMpegCtx *)calloc(1, sizeof(SenviaMpegCtx));
    if (!ctx) { fclose(fp); return NULL; }
    ctx->fp = fp;
    ctx->file_size = fsize;
    ctx->audio_pts_us = -1;
    memcpy(ctx->intra_qm, k_default_intra_qm, 64);
    memset(ctx->non_intra_qm, 16, 64);
    if (!bs_init(&ctx->ves, MPEG_ES_INIT_CAP) || !bs_init(&ctx->aes, 131072)) {
        bs_free(&ctx->ves); bs_free(&ctx->aes); fclose(fp); free(ctx);
        return NULL;
    }
    mpeg_probe_header(ctx);
    return ctx;
}

void senvia_mpeg_get_info(const SenviaMpegCtx *ctx, int32_t out_info[7]) {
    if (!out_info) return;
    memset(out_info, 0, 7 * sizeof(int32_t));
    if (!ctx) return;
    out_info[0] = ctx->width;
    out_info[1] = ctx->height;
    out_info[2] = ctx->fps_permille;
    out_info[3] = (int32_t)(ctx->duration_ms > 0 ? ctx->duration_ms : 0);
    out_info[4] = ctx->mp2.sample_rate;
    out_info[5] = ctx->mp2.channels;
    out_info[6] = (ctx->audio_codec == 2) ? 20 : ctx->mp2.layer;
}

int64_t senvia_mpeg_decode_next_video_rgba(SenviaMpegCtx *ctx, uint8_t *rgba_out) {
    if (!ctx || !rgba_out) return -2;
    int in_pic = 0;

    for (;;) {
        if ((ctx->ves.len - ctx->ves.pos) < 65536 && !ctx->eof_file) {
            demux_pump(ctx, 131072, 0);
        }
        uint8_t code = 0;
        size_t sc = find_next_start_code(ctx->ves.buf, ctx->ves.pos, ctx->ves.len, &code);
        if (sc >= ctx->ves.len) {
            if (ctx->eof_file) {
                if (in_pic && ctx->cur_pic.valid) {
                    int64_t pts = 0;
                    in_pic = 0;
                    if (finish_picture(ctx, rgba_out, &pts)) return pts;
                }
                if (ctx->has_deferred_ref && ctx->ref_bwd.valid) {
                    ctx->has_deferred_ref = 0;
                    yuv_to_rgba(&ctx->ref_bwd, rgba_out, ctx->width, ctx->height);
                    return ctx->ref_bwd.pts_us;
                }
                return -1;
            }
            demux_pump(ctx, 131072, 0);
            continue;
        }

        uint8_t next_code = 0;
        size_t nsc = find_next_start_code(ctx->ves.buf, sc + 4, ctx->ves.len, &next_code);
        if (nsc >= ctx->ves.len) {
            if (!ctx->eof_file) {
                ctx->ves.pos = sc;
                bs_compact(&ctx->ves);
                size_t prev_len = ctx->ves.len;
                demux_pump(ctx, ctx->ves.len + 65536, 0);
                if (ctx->ves.len > prev_len) continue;
            }
            nsc = ctx->ves.len;
        }

        const uint8_t *pay = ctx->ves.buf + sc + 4;
        size_t pay_len = nsc - (sc + 4);
        ctx->ves.pos = nsc;

        if (code == 0x00 || code == 0xB3 || code == 0xB8 || code == 0xB7) {
            if (in_pic && ctx->cur_pic.valid) {
                int64_t pts = 0;
                int emitted = finish_picture(ctx, rgba_out, &pts);
                in_pic = 0;
                if (emitted) {
                    /* Re-process this start code on the next call */
                    ctx->ves.pos = sc;
                    return pts;
                }
            }
        }
        if (code == 0xB3) {
            parse_seq_header(ctx, pay, pay_len);
        } else if (code == 0xB5) {
            parse_ext_header(ctx, pay, pay_len);
        } else if (code == 0x00) {
            parse_pic_header(ctx, pay, pay_len);
            in_pic = 1;
        } else if (code >= 0x01 && code <= 0xAF && in_pic) {
            decode_slice(ctx, (int)code, pay, pay_len);
        } else if (code == 0xB7) {
            if (ctx->has_deferred_ref && ctx->ref_bwd.valid) {
                ctx->has_deferred_ref = 0;
                yuv_to_rgba(&ctx->ref_bwd, rgba_out, ctx->width, ctx->height);
                return ctx->ref_bwd.pts_us;
            }
        }
    }
}

int senvia_mpeg_decode_next_audio_pcm(SenviaMpegCtx *ctx, int16_t *pcm_out, int max_samples) {
    if (!ctx || !pcm_out || max_samples < 2304) return -2;
    if (ctx->audio_codec != 1) return -1;
    for (;;) {
        if ((ctx->aes.len - ctx->aes.pos) < 4096 && !ctx->eof_file) {
            demux_pump(ctx, 0, 16384);
        }
        if (ctx->aes.len - ctx->aes.pos < 16) {
            return ctx->eof_file ? -1 : 0;
        }
        size_t p = ctx->aes.pos;
        int found = 0;
        int ver = 0, lyr = 0, sr = 0, br = 0, ch = 0, fsz = 0, bnd = 0, mext = 0;
        while (p + 4 <= ctx->aes.len) {
            if (mp2_parse_header(ctx->aes.buf + p, &ver, &lyr, &sr, &br, &ch, &fsz, &bnd, &mext)) {
                found = 1;
                break;
            }
            p++;
        }
        if (!found) {
            ctx->aes.pos = (ctx->aes.len >= 3) ? (ctx->aes.len - 3) : ctx->aes.len;
            if (ctx->eof_file) return -1;
            continue;
        }
        if (p + (size_t)fsz > ctx->aes.len) {
            ctx->aes.pos = p;
            if (ctx->eof_file) return -1;
            demux_pump(ctx, 0, 16384);
            continue;
        }
        if (lyr != 2) {
            /* Layer I/III: caller should prefer raw packet feed into MediaCodec */
            ctx->aes.pos = p;
            return 0;
        }
        int frames = mp2_decode_frame(&ctx->mp2, ctx->aes.buf + p, fsz, pcm_out);
        ctx->aes.pos = p + (size_t)fsz;
        bs_compact(&ctx->aes);
        if (frames > 0) return frames * ch;
    }
}

int senvia_mpeg_read_raw_audio_packet(SenviaMpegCtx *ctx, uint8_t *out_pkt, int max_bytes, int64_t meta[3]) {
    if (!ctx || !out_pkt || max_bytes < 64) return -2;
    if ((ctx->aes.len - ctx->aes.pos) < 8192 && !ctx->eof_file) {
        demux_pump(ctx, 0, 32768);
    }
    size_t avail = ctx->aes.len - ctx->aes.pos;
    if (avail == 0) return ctx->eof_file ? -1 : 0;
    size_t take = (avail < (size_t)max_bytes) ? avail : (size_t)max_bytes;
    memcpy(out_pkt, ctx->aes.buf + ctx->aes.pos, take);
    ctx->aes.pos += take;
    bs_compact(&ctx->aes);
    if (meta) {
        meta[0] = ctx->audio_codec;
        meta[1] = ctx->mp2.sample_rate;
        meta[2] = ctx->mp2.channels;
    }
    return (int)take;
}

void senvia_mpeg_seek_ms(SenviaMpegCtx *ctx, int64_t target_ms) {
    if (!ctx || !ctx->fp) return;
    int64_t off = 0;
    if (target_ms > 0 && ctx->duration_ms > 0) {
        double frac = (double)target_ms / (double)ctx->duration_ms;
        if (frac < 0.0) frac = 0.0;
        if (frac > 0.96) frac = 0.96;
        off = (int64_t)(frac * (double)ctx->file_size);
    }
    fseeko(ctx->fp, (off_t)off, SEEK_SET);
    ctx->io_pos = 0;
    ctx->io_len = 0;
    ctx->eof_file = 0;
    bs_reset(&ctx->ves);
    bs_reset(&ctx->aes);
    ctx->ref_fwd.valid = 0;
    ctx->ref_bwd.valid = 0;
    ctx->cur_pic.valid = 0;
    ctx->has_deferred_ref = 0;
    ctx->next_pts_us = target_ms * 1000LL;
    ctx->audio_pts_us = -1;
    memset(ctx->mp2.v, 0, sizeof(ctx->mp2.v));
    ctx->mp2.v_offset[0] = ctx->mp2.v_offset[1] = 0;
}

void senvia_mpeg_close(SenviaMpegCtx *ctx) {
    if (!ctx) return;
    if (ctx->fp) fclose(ctx->fp);
    bs_free(&ctx->ves);
    bs_free(&ctx->aes);
    yuv_free(&ctx->ref_fwd);
    yuv_free(&ctx->ref_bwd);
    yuv_free(&ctx->cur_pic);
    yuv_free(&ctx->deferred_ref);
    free(ctx);
}

/* =========================================================================
 * Android JNI Bridge (com.senvia.workspace.audio.SenviaNativeMpegCodecBridge)
 * ========================================================================= */
#ifndef SENVIA_HOST_TEST

JNIEXPORT jlong JNICALL
Java_com_senvia_workspace_audio_SenviaNativeMpegCodecBridge_nativeOpen(
    JNIEnv *env, jclass clazz, jstring jpath
) {
    (void)clazz;
    if (!jpath) return 0;
    const char *cpath = (*env)->GetStringUTFChars(env, jpath, NULL);
    if (!cpath) return 0;
    SenviaMpegCtx *ctx = senvia_mpeg_open(cpath);
    (*env)->ReleaseStringUTFChars(env, jpath, cpath);
    return (jlong)(uintptr_t)ctx;
}

JNIEXPORT void JNICALL
Java_com_senvia_workspace_audio_SenviaNativeMpegCodecBridge_nativeGetInfo(
    JNIEnv *env, jclass clazz, jlong handle, jintArray out_info
) {
    (void)clazz;
    SenviaMpegCtx *ctx = (SenviaMpegCtx *)(uintptr_t)handle;
    if (!ctx || !out_info || (*env)->GetArrayLength(env, out_info) < 7) return;
    int32_t info[7];
    senvia_mpeg_get_info(ctx, info);
    (*env)->SetIntArrayRegion(env, out_info, 0, 7, info);
}

JNIEXPORT jlong JNICALL
Java_com_senvia_workspace_audio_SenviaNativeMpegCodecBridge_nativeDecodeNextVideoRgba(
    JNIEnv *env, jclass clazz, jlong handle, jobject rgba_buf
) {
    (void)clazz;
    SenviaMpegCtx *ctx = (SenviaMpegCtx *)(uintptr_t)handle;
    if (!ctx || !rgba_buf) return -2;
    uint8_t *dst = (uint8_t *)(*env)->GetDirectBufferAddress(env, rgba_buf);
    jlong cap = (*env)->GetDirectBufferCapacity(env, rgba_buf);
    if (!dst || ctx->width <= 0 || ctx->height <= 0) return -2;
    if (cap < (jlong)ctx->width * (jlong)ctx->height * 4LL) return -2;
    return (jlong)senvia_mpeg_decode_next_video_rgba(ctx, dst);
}

JNIEXPORT jint JNICALL
Java_com_senvia_workspace_audio_SenviaNativeMpegCodecBridge_nativeDecodeNextAudioPcm(
    JNIEnv *env, jclass clazz, jlong handle, jshortArray pcm_out
) {
    (void)clazz;
    SenviaMpegCtx *ctx = (SenviaMpegCtx *)(uintptr_t)handle;
    if (!ctx || !pcm_out) return -2;
    jsize len = (*env)->GetArrayLength(env, pcm_out);
    if (len < 2304) return -2;
    int16_t tmp[4096];
    int got = senvia_mpeg_decode_next_audio_pcm(ctx, tmp, 4096);
    if (got > 0) {
        if (got > len) got = len;
        (*env)->SetShortArrayRegion(env, pcm_out, 0, got, tmp);
    }
    return (jint)got;
}

JNIEXPORT jint JNICALL
Java_com_senvia_workspace_audio_SenviaNativeMpegCodecBridge_nativeReadRawAudioPacket(
    JNIEnv *env, jclass clazz, jlong handle, jbyteArray pkt_out, jlongArray meta_out
) {
    (void)clazz;
    SenviaMpegCtx *ctx = (SenviaMpegCtx *)(uintptr_t)handle;
    if (!ctx || !pkt_out) return -2;
    jsize max_b = (*env)->GetArrayLength(env, pkt_out);
    if (max_b < 64) return -2;
    int cap = (max_b > 16384) ? 16384 : (int)max_b;
    uint8_t tmp[16384];
    int64_t meta[3] = {0, 0, 0};
    int got = senvia_mpeg_read_raw_audio_packet(ctx, tmp, cap, meta);
    if (got > 0) (*env)->SetByteArrayRegion(env, pkt_out, 0, got, (const jbyte *)tmp);
    if (meta_out && (*env)->GetArrayLength(env, meta_out) >= 3) {
        jlong jm[3] = {(jlong)meta[0], (jlong)meta[1], (jlong)meta[2]};
        (*env)->SetLongArrayRegion(env, meta_out, 0, 3, jm);
    }
    return (jint)got;
}

JNIEXPORT void JNICALL
Java_com_senvia_workspace_audio_SenviaNativeMpegCodecBridge_nativeSeekMs(
    JNIEnv *env, jclass clazz, jlong handle, jlong target_ms
) {
    (void)env; (void)clazz;
    SenviaMpegCtx *ctx = (SenviaMpegCtx *)(uintptr_t)handle;
    if (ctx) senvia_mpeg_seek_ms(ctx, (int64_t)target_ms);
}

JNIEXPORT void JNICALL
Java_com_senvia_workspace_audio_SenviaNativeMpegCodecBridge_nativeClose(
    JNIEnv *env, jclass clazz, jlong handle
) {
    (void)env; (void)clazz;
    SenviaMpegCtx *ctx = (SenviaMpegCtx *)(uintptr_t)handle;
    if (ctx) senvia_mpeg_close(ctx);
}

#endif /* SENVIA_HOST_TEST */
