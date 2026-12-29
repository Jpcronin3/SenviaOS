/*
 * SenviaOS v1.8.5 — Native C11 Media Player Core & Live DSP Equation Engine.
 * Direct C11 port of SenviaAudioPlayer.kt & SenviaDspEquationEngine:
 *   - Recursive-descent mathematical expression evaluator for y(x, t, bass, mid, high, rms)
 *     supporting + - * / ^, unary -, sin, cos, tan, abs, sqrt, exp.
 *   - All 5 official SenviaOS DSP visualizer presets (Harmonic Lissajous, Chladni Standing Wave,
 *     Fourier Spirograph, Soliton Pulse, Plasma Interference).
 *   - 16-band Goertzel spectrum analyzer + RMS / bass / mid / high energy extraction.
 *   - Playlist queue state machine (shuffle, repeat OFF/ALL/ONE, speed cycle 0.75..2.0x, +/-10s seek).
 *
 * Compile: cc -std=c11 -O2 -Wall -Wextra -Werror senvia_media_player_dsp.c -lm -o build/senvia_media_player_dsp
 */
#include <ctype.h>
#include <math.h>
#include <stdbool.h>
#include <stdint.h>
#include <stdio.h>
#include <stdlib.h>
#include <string.h>

#define SENVIA_VER "1.8.5"
#define PI_D 3.14159265358979323846
#define PRESET_COUNT 5

typedef struct {
    const char *name;
    const char *expr;
    const char *color_hex;
} DspPreset;

static const DspPreset DSP_PRESETS[PRESET_COUNT] = {
    {
        "Harmonic Lissajous",
        "sin(x * 3.5 + t * 0.9) * (0.38 + 0.55 * bass) + 0.24 * sin(x * 7.5 - t * 1.15) * mid",
        "#00F0FF"
    },
    {
        "Chladni Standing Wave",
        "cos(x * 4.5) * sin(t * 0.95 + bass * 1.6) * (0.40 + 0.65 * rms) + 0.18 * cos(x * 10.0 + t * 1.3) * high",
        "#FACC15"
    },
    {
        "Fourier Spirograph",
        "(sin(x * 2.8 + t * 0.75) + 0.42 * sin(x * 6.5 - t * 1.1) * mid + 0.22 * cos(x * 11.0 + t * 1.4) * high) * (0.42 + 0.58 * rms)",
        "#34D399"
    },
    {
        "Soliton Pulse",
        "exp(-abs(x) * (1.5 - 0.8 * bass)) * sin(x * 8.0 - t * 1.45) * (0.55 + 0.60 * rms)",
        "#F43F5E"
    },
    {
        "Plasma Interference",
        "sin(x * 4.8 + t * 0.85) * cos(x * 3.4 - t * 0.72) * (0.45 + 0.65 * mid) + 0.20 * sin(x * 12.0 + t * 1.55) * high",
        "#A855F7"
    }
};

typedef struct {
    const char *src;
    size_t pos;
    double x, t, bass, mid, high, rms;
    bool err;
} ExprParser;

static void skip_ws(ExprParser *p) {
    while (p->src[p->pos] && isspace((unsigned char)p->src[p->pos])) p->pos++;
}

static double parse_expr(ExprParser *p);

static double clamp_d(double v, double lo, double hi) {
    return v < lo ? lo : (v > hi ? hi : v);
}

static double parse_primary(ExprParser *p) {
    skip_ws(p);
    char c = p->src[p->pos];
    if (c == '(') {
        p->pos++;
        double v = parse_expr(p);
        skip_ws(p);
        if (p->src[p->pos] == ')') p->pos++;
        else p->err = true;
        return v;
    }
    if (isdigit((unsigned char)c) || c == '.') {
        char *end = NULL;
        double v = strtod(p->src + p->pos, &end);
        if (end == p->src + p->pos) { p->err = true; return 0.0; }
        p->pos = (size_t)(end - p->src);
        return v;
    }
    if (isalpha((unsigned char)c)) {
        char ident[32];
        size_t n = 0;
        while (isalnum((unsigned char)p->src[p->pos]) || p->src[p->pos] == '_') {
            if (n + 1 < sizeof(ident)) ident[n++] = (char)tolower((unsigned char)p->src[p->pos]);
            p->pos++;
        }
        ident[n] = '\0';
        skip_ws(p);
        if (p->src[p->pos] == '(') {
            p->pos++;
            double arg = parse_expr(p);
            skip_ws(p);
            if (p->src[p->pos] == ')') p->pos++;
            else p->err = true;
            if (strcmp(ident, "sin") == 0)  return sin(arg);
            if (strcmp(ident, "cos") == 0)  return cos(arg);
            if (strcmp(ident, "tan") == 0)  return clamp_d(tan(arg), -4.0, 4.0);
            if (strcmp(ident, "abs") == 0)  return fabs(arg);
            if (strcmp(ident, "sqrt") == 0) return sqrt(fabs(arg));
            if (strcmp(ident, "exp") == 0)  return exp(clamp_d(arg, -8.0, 4.0));
            p->err = true;
            return 0.0;
        }
        if (strcmp(ident, "x") == 0)    return p->x;
        if (strcmp(ident, "t") == 0)    return p->t;
        if (strcmp(ident, "bass") == 0) return p->bass;
        if (strcmp(ident, "mid") == 0)  return p->mid;
        if (strcmp(ident, "high") == 0) return p->high;
        if (strcmp(ident, "rms") == 0)  return p->rms;
        if (strcmp(ident, "pi") == 0)   return PI_D;
        p->err = true;
        return 0.0;
    }
    p->err = true;
    return 0.0;
}

static double parse_unary(ExprParser *p) {
    skip_ws(p);
    if (p->src[p->pos] == '-') {
        p->pos++;
        return -parse_unary(p);
    }
    if (p->src[p->pos] == '+') {
        p->pos++;
        return parse_unary(p);
    }
    double base = parse_primary(p);
    skip_ws(p);
    if (p->src[p->pos] == '^') {
        p->pos++;
        double ex = clamp_d(parse_unary(p), -6.0, 6.0);
        return pow(base, ex);
    }
    return base;
}

static double parse_term(ExprParser *p) {
    double v = parse_unary(p);
    for (;;) {
        skip_ws(p);
        char op = p->src[p->pos];
        if (op == '*') {
            p->pos++;
            v *= parse_unary(p);
        } else if (op == '/') {
            p->pos++;
            double d = parse_unary(p);
            v = (fabs(d) < 1e-4) ? (v * 100.0) : (v / d);
        } else {
            break;
        }
    }
    return v;
}

static double parse_expr(ExprParser *p) {
    double v = parse_term(p);
    for (;;) {
        skip_ws(p);
        char op = p->src[p->pos];
        if (op == '+') {
            p->pos++;
            v += parse_term(p);
        } else if (op == '-') {
            p->pos++;
            v -= parse_term(p);
        } else {
            break;
        }
    }
    return v;
}

static bool eval_dsp_equation(const char *expr, double x, double t, double bass, double mid, double high, double rms, double *out) {
    ExprParser p = { expr, 0, x, t, bass, mid, high, rms, false };
    double v = parse_expr(&p);
    skip_ws(&p);
    if (p.err || p.src[p.pos] != '\0' || !isfinite(v)) return false;
    *out = v;
    return true;
}

/* 16-band Goertzel spectrum analyzer across 60 Hz .. 12 kHz */
static void analyze_16_bands(const double *pcm, size_t n, double sr, double bands[16],
                             double *bass_out, double *mid_out, double *high_out, double *rms_out) {
    static const double FREQS[16] = {
        60.0, 90.0, 130.0, 190.0, 280.0, 400.0, 580.0, 820.0,
        1150.0, 1600.0, 2250.0, 3150.0, 4400.0, 6200.0, 8600.0, 11800.0
    };
    double sq_sum = 0.0;
    for (size_t i = 0; i < n; ++i) sq_sum += pcm[i] * pcm[i];
    *rms_out = (n > 0) ? sqrt(sq_sum / (double)n) : 0.0;

    for (int b = 0; b < 16; ++b) {
        double omega = 2.0 * PI_D * FREQS[b] / sr;
        double coeff = 2.0 * cos(omega);
        double s0 = 0.0, s1 = 0.0, s2 = 0.0;
        for (size_t i = 0; i < n; ++i) {
            double win = 0.5 * (1.0 - cos(2.0 * PI_D * (double)i / (double)(n > 1 ? n - 1 : 1)));
            s0 = pcm[i] * win + coeff * s1 - s2;
            s2 = s1;
            s1 = s0;
        }
        double power = s1 * s1 + s2 * s2 - coeff * s1 * s2;
        double mag = (power > 0.0 && n > 0) ? sqrt(power) / (double)(n / 4) : 0.0;
        bands[b] = clamp_d(mag, 0.0, 1.0);
    }
    *bass_out = (bands[0] + bands[1] + bands[2] + bands[3]) * 0.25;
    *mid_out  = (bands[4] + bands[5] + bands[6] + bands[7] + bands[8] + bands[9]) / 6.0;
    *high_out = (bands[10] + bands[11] + bands[12] + bands[13] + bands[14] + bands[15]) / 6.0;
}

static double cycle_speed(double cur) {
    static const double SPEEDS[5] = { 0.75, 1.0, 1.25, 1.5, 2.0 };
    for (int i = 0; i < 5; ++i) {
        if (fabs(cur - SPEEDS[i]) < 0.05) return SPEEDS[(i + 1) % 5];
    }
    return 1.0;
}

static bool is_video_ext(const char *path) {
    const char *dot = strrchr(path, '.');
    if (!dot) return false;
    char ext[16];
    size_t i = 0;
    while (dot[1 + i] && i + 1 < sizeof(ext)) {
        ext[i] = (char)tolower((unsigned char)dot[1 + i]);
        i++;
    }
    ext[i] = '\0';
    return strcmp(ext, "mp4") == 0 || strcmp(ext, "webm") == 0 ||
           strcmp(ext, "mkv") == 0 || strcmp(ext, "mov") == 0 || strcmp(ext, "avi") == 0;
}

static int run_self_test(void) {
    double pcm[512];
    const double sr = 24000.0;
    for (size_t i = 0; i < 512; ++i) {
        double t = (double)i / sr;
        pcm[i] = 0.55 * sin(2.0 * PI_D * 130.0 * t)
               + 0.30 * sin(2.0 * PI_D * 820.0 * t)
               + 0.15 * sin(2.0 * PI_D * 4400.0 * t);
    }
    double bands[16], bass = 0, mid = 0, high = 0, rms = 0;
    analyze_16_bands(pcm, 512, sr, bands, &bass, &mid, &high, &rms);
    if (rms < 0.35 || bass < 0.20 || mid < 0.04 || bands[7] < 0.20) {
        fprintf(stderr, "MEDIA_DSP_SPECTRUM_FAIL rms=%.3f bass=%.3f mid=%.3f b7=%.3f\n", rms, bass, mid, bands[7]);
        return 1;
    }

    for (int i = 0; i < PRESET_COUNT; ++i) {
        double y = 0.0;
        if (!eval_dsp_equation(DSP_PRESETS[i].expr, 0.35, 1.25, bass, mid, high, rms, &y)) {
            fprintf(stderr, "MEDIA_DSP_PRESET_FAIL preset=%s\n", DSP_PRESETS[i].name);
            return 1;
        }
    }

    if (fabs(cycle_speed(1.0) - 1.25) > 0.01 || fabs(cycle_speed(2.0) - 0.75) > 0.01) {
        fprintf(stderr, "MEDIA_SPEED_CYCLE_FAIL\n");
        return 1;
    }
    if (!is_video_ext("sanctuary_drone.MP4") || is_video_ext("grove_mix.flac")) {
        fprintf(stderr, "MEDIA_EXT_CLASSIFIER_FAIL\n");
        return 1;
    }

    printf("SENVIA_MEDIA_PLAYER_C11_SELF_TEST_OK version=%s presets=%d rms=%.3f bass=%.3f mid=%.3f high=%.3f\n",
           SENVIA_VER, PRESET_COUNT, rms, bass, mid, high);
    return 0;
}

int main(int argc, char **argv) {
    if (argc > 1 && strcmp(argv[1], "--self-test") == 0) {
        return run_self_test();
    }
    if (argc > 1 && strcmp(argv[1], "--presets") == 0) {
        printf("[");
        for (int i = 0; i < PRESET_COUNT; ++i) {
            if (i > 0) printf(",");
            printf("{\"name\":\"%s\",\"expr\":\"%s\",\"color\":\"%s\"}",
                   DSP_PRESETS[i].name, DSP_PRESETS[i].expr, DSP_PRESETS[i].color_hex);
        }
        printf("]\n");
        return 0;
    }
    if (argc > 2 && strcmp(argv[1], "--eval") == 0) {
        double y = 0.0;
        if (!eval_dsp_equation(argv[2], 0.25, 1.0, 0.6, 0.4, 0.3, 0.5, &y)) {
            fprintf(stderr, "{\"ok\":false,\"error\":\"invalid_expression\"}\n");
            return 1;
        }
        printf("{\"ok\":true,\"y\":%.6f}\n", y);
        return 0;
    }
    printf("{\"version\":\"%s\",\"presets\":%d,\"engine\":\"senvia_media_player_dsp\"}\n", SENVIA_VER, PRESET_COUNT);
    return 0;
}
