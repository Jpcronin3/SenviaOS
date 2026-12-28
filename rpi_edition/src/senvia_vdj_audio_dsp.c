/*
 * SenviaOS v1.7.8 — Native C11 VDJ Quantized 16-Bar Sample Loop, Beat-Chop Sequencer,
 * Unified Crossfader/EQ/CUT Mixer & Independent-Rate Polyphonic WAV DSP Engine.
 * Port of EngineEarVdjStudio.kt & EngineEarMidiEngine.
 * Compiles strictly with: cc -std=c11 -O2 -Wall -Wextra -Werror senvia_vdj_audio_dsp.c -lm
 */
#define _POSIX_C_SOURCE 200809L

#include <math.h>
#include <stdbool.h>
#include <stdint.h>
#include <stdio.h>
#include <stdlib.h>
#include <string.h>

#define SENVIA_VER "1.7.8"
#define PI_D 3.14159265358979323846

typedef struct {
    int loop_bars;           /* 1, 2, 4, or 16 */
    int64_t loop_start_ms_a;
    int64_t loop_start_ms_b;
    int64_t clock_epoch_ms;
    bool cut_a;
    bool cut_b;
    double crossfader_01;    /* 0.0 = Deck A, 1.0 = Deck B */
    double master_gain_01;
    double synth_rate_hz;    /* Independent of song BPM! */
} VdjDspState;

static int64_t step_duration_ms(double bpm, int loop_bars) {
    if (bpm < 50.0) bpm = 50.0;
    if (bpm > 220.0) bpm = 220.0;
    if (loop_bars < 1) loop_bars = 1;
    if (loop_bars > 16) loop_bars = 16;
    double beat_ms = 60000.0 / bpm;
    int64_t ms = (int64_t)llround((beat_ms * 4.0 * (double)loop_bars) / 16.0);
    return ms < 45 ? 45 : ms;
}

static int64_t slice_offset_ms(int step_idx, double bpm, int loop_bars) {
    if (step_idx < 0) step_idx = 0;
    if (step_idx > 15) step_idx = 15;
    return (int64_t)step_idx * step_duration_ms(bpm, loop_bars);
}

static int64_t schedule_qsnap_wait_ms(int64_t now_ms, int64_t epoch_ms, double bpm) {
    if (bpm < 50.0) bpm = 50.0;
    if (bpm > 220.0) bpm = 220.0;
    int64_t beat_ms = (int64_t)llround(60000.0 / bpm);
    int64_t elapsed = (now_ms > epoch_ms) ? (now_ms - epoch_ms) : 0;
    int64_t rem = beat_ms - (elapsed % beat_ms);
    return (rem < 35) ? (rem + beat_ms) : rem;
}

static void compute_unified_deck_gains(const VdjDspState *st, double *out_a, double *out_b) {
    double xf = st->crossfader_01;
    if (xf < 0.0) xf = 0.0;
    if (xf > 1.0) xf = 1.0;
    double ga = st->cut_a ? 0.0 : (cos(xf * PI_D * 0.5) * st->master_gain_01);
    double gb = st->cut_b ? 0.0 : (sin(xf * PI_D * 0.5) * st->master_gain_01);
    *out_a = ga;
    *out_b = gb;
}

static void write_u16_le(FILE *f, uint16_t v) {
    uint8_t b[2] = {(uint8_t)(v & 0xFFU), (uint8_t)((v >> 8) & 0xFFU)};
    fwrite(b, 1, 2, f);
}

static void write_u32_le(FILE *f, uint32_t v) {
    uint8_t b[4] = {
        (uint8_t)(v & 0xFFU),
        (uint8_t)((v >> 8) & 0xFFU),
        (uint8_t)((v >> 16) & 0xFFU),
        (uint8_t)((v >> 24) & 0xFFU)
    };
    fwrite(b, 1, 4, f);
}

static size_t render_wav_loop(const char *path, double bpm, double synth_rate_hz, int bars, int sr) {
    double beat_sec = 60.0 / bpm;
    double dur_sec = beat_sec * 4.0 * (double)bars;
    uint32_t frames = (uint32_t)(dur_sec * (double)sr);
    uint32_t data_bytes = frames * 4U;

    FILE *f = fopen(path, "wb");
    if (!f) return 0;

    fwrite("RIFF", 1, 4, f);
    write_u32_le(f, 36U + data_bytes);
    fwrite("WAVEfmt ", 1, 8, f);
    write_u32_le(f, 16U);
    write_u16_le(f, 1U); /* PCM */
    write_u16_le(f, 2U); /* Stereo */
    write_u32_le(f, (uint32_t)sr);
    write_u32_le(f, (uint32_t)sr * 4U);
    write_u16_le(f, 4U);
    write_u16_le(f, 16U);
    fwrite("data", 1, 4, f);
    write_u32_le(f, data_bytes);

    static const double ARP_HZ[4] = {220.0, 261.63, 329.63, 392.00};
    for (uint32_t i = 0; i < frames; ++i) {
        double t = (double)i / (double)sr;
        double beat_pos = fmod(t / beat_sec, 1.0);
        double kick_env = exp(-beat_pos * 18.0);
        double kick_hz = 48.0 + 95.0 * exp(-beat_pos * 28.0);
        double kick = sin(2.0 * PI_D * kick_hz * t) * kick_env * 0.50;

        /* Generative synth rate runs independently of song BPM! */
        int arp_idx = ((int)floor(t * synth_rate_hz)) & 3;
        double synth_env = exp(-fmod(t * synth_rate_hz, 1.0) * 5.0);
        double synth = sin(2.0 * PI_D * ARP_HZ[arp_idx] * t) * synth_env * 0.28;

        double l = kick + synth;
        double r = kick + synth * 0.92;
        if (l > 0.95) l = 0.95;
        if (l < -0.95) l = -0.95;
        if (r > 0.95) r = 0.95;
        if (r < -0.95) r = -0.95;
        write_u16_le(f, (uint16_t)(int16_t)(l * 32767.0));
        write_u16_le(f, (uint16_t)(int16_t)(r * 32767.0));
    }
    fclose(f);
    return (size_t)(44U + data_bytes);
}

int main(int argc, char **argv) {
    bool self_test = false;
    const char *wav_out = NULL;
    for (int i = 1; i < argc; ++i) {
        if (strcmp(argv[i], "--self-test") == 0) self_test = true;
        else if (strcmp(argv[i], "--render-wav") == 0 && i + 1 < argc) wav_out = argv[++i];
    }

    VdjDspState st = {16, 4000, 0, 1000, true, false, 0.5, 0.9, 5.5};
    double ga = 0.0, gb = 0.0;
    compute_unified_deck_gains(&st, &ga, &gb);
    int64_t bar4_ms = slice_offset_ms(4, 120.0, 16);
    int64_t step4_1bar = slice_offset_ms(4, 120.0, 1);
    int64_t qwait = schedule_qsnap_wait_ms(1120, 1000, 120.0);

    if (self_test) {
        size_t wav_sz = render_wav_loop("/tmp/senvia_vdj_c11_test.wav", 120.0, 5.5, 1, 22050);
        remove("/tmp/senvia_vdj_c11_test.wav");
        if (bar4_ms != 8000 || step4_1bar != 500 || qwait != 380 || ga != 0.0 || gb < 0.5 || wav_sz < 100000) {
            fprintf(stderr, "VDJ_DSP_C11_SELF_TEST_FAIL\n");
            return 1;
        }
        printf("SENVIA_VDJ_DSP_C11_SELF_TEST_OK version=%s bar4_ms=%lld qwait_ms=%lld wav_bytes=%zu\n",
               SENVIA_VER, (long long)bar4_ms, (long long)qwait, wav_sz);
        return 0;
    }

    if (wav_out) {
        size_t sz = render_wav_loop(wav_out, 124.0, 4.5, 2, 22050);
        printf("{\"wav_path\":\"%s\",\"bytes\":%zu}\n", wav_out, sz);
        return sz > 44 ? 0 : 1;
    }

    printf("{\"version\":\"%s\",\"bar4_120bpm_ms\":%lld,\"step4_1bar_ms\":%lld,\"qsnap_wait_ms\":%lld,\"gain_a\":%.3f,\"gain_b\":%.3f}\n",
           SENVIA_VER, (long long)bar4_ms, (long long)step4_1bar, (long long)qwait, ga, gb);
    return 0;
}
