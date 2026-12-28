/**
 * @file senvia_audio_dsp.c
 * @brief SenviaOS C11 Engine Ear Acoustic DSP, 16-Band EQ Spectrum Analyzer,
 *        D0-D3 Determinism & Hazard Gate, 32-Slot Entity Recurrence Tracker,
 *        LF/MF/HF Spectral Worthiness Ratios (NDK 27 -Werror clean),
 *        Ontological Sound-to-Prompt Formatter, and Sentia 48 kHz Formant TTS.
 */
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

#define HILBERT_TAPS 31
#define HILBERT_DELAY 15
#define MAX_ACOUSTIC_ENTITIES 32

static const int16_t k_hilbert_q15[HILBERT_TAPS] = {
    -111, 0, -192, 0, -440, 0, -922, 0, -1752, 0, -3212, 0, -6343, 0, -20650,
    0,
    20650, 0, 6343, 0, 3212, 0, 1752, 0, 922, 0, 440, 0, 192, 0, 111
};

static int16_t g_delay_line[HILBERT_TAPS];
static size_t g_write_pos = 0;

static const double k_eq_spectrum_freqs_hz[16] = {
    60.0,  110.0, 170.0, 260.0, 380.0, 560.0, 820.0, 1180.0,
    1650.0, 2250.0, 3000.0, 3900.0, 4900.0, 5800.0, 6700.0, 7500.0
};

void senvia_engine_ear_bands16_sr_raw(const int16_t* pcm, size_t n, int32_t sample_rate_hz, int32_t out_bands[16]) {
    if (!pcm || n == 0 || !out_bands) {
        if (out_bands) memset(out_bands, 0, 16 * sizeof(int32_t));
        return;
    }
    const double sr = (sample_rate_hz >= 8000 && sample_rate_hz <= 192000) ? (double)sample_rate_hz : 16000.0;
    size_t max_win = (sr >= 40000.0) ? 1024 : 512;
    size_t win = (n > max_win) ? max_win : n;
    if (win < 2) {
        memset(out_bands, 0, 16 * sizeof(int32_t));
        return;
    }
    for (int b = 0; b < 16; ++b) {
        if (k_eq_spectrum_freqs_hz[b] >= sr * 0.485) {
            out_bands[b] = 0;
            continue;
        }
        double omega = 2.0 * M_PI * k_eq_spectrum_freqs_hz[b] / sr;
        double coeff = 2.0 * cos(omega);
        double s1 = 0.0;
        double s2 = 0.0;
        for (size_t i = 0; i < win; ++i) {
            double w = 0.5 * (1.0 - cos(2.0 * M_PI * (double)i / (double)(win - 1)));
            double x = ((double)pcm[i] / 32768.0) * w;
            double s0 = x + coeff * s1 - s2;
            s2 = s1;
            s1 = s0;
        }
        double power = s1 * s1 + s2 * s2 - coeff * s1 * s2;
        if (power < 1e-12) power = 1e-12;
        double mag = sqrt(power) / (double)(win / 4 > 0 ? win / 4 : 1);
        double db = 20.0 * log10(mag + 1e-7) + 62.0;
        int32_t perm = (int32_t)(db * (1000.0 / 62.0));
        if (perm < 0) perm = 0;
        if (perm > 1000) perm = 1000;
        out_bands[b] = perm;
    }
}

void senvia_engine_ear_bands16_raw(const int16_t* pcm, size_t n, int32_t out_bands[16]) {
    senvia_engine_ear_bands16_sr_raw(pcm, n, 16000, out_bands);
}

void senvia_engine_ear_eval_raw(const int16_t* pcm, size_t n, int32_t out_metrics[6]) {
    if (!pcm || n == 0 || !out_metrics) {
        if (out_metrics) memset(out_metrics, 0, 6 * sizeof(int32_t));
        return;
    }

    int64_t sum = 0;
    int64_t sum_sq = 0;
    int32_t peak = 0;
    int32_t zc = 0;
    int64_t env_accum = 0;

    for (size_t i = 0; i < n; ++i) {
        int32_t v = pcm[i];
        sum += v;
        sum_sq += (int64_t)v * (int64_t)v;
        int32_t av = (v < 0) ? -v : v;
        if (av > peak) peak = av;
        if (i > 0 && ((pcm[i] >= 0 && pcm[i - 1] < 0) || (pcm[i] < 0 && pcm[i - 1] >= 0))) {
            zc++;
        }

        g_delay_line[g_write_pos] = pcm[i];
        size_t d_idx = (g_write_pos + HILBERT_TAPS - HILBERT_DELAY) % HILBERT_TAPS;
        int32_t in_phase = g_delay_line[d_idx];
        int32_t acc = 0;
        for (size_t k = 0; k < HILBERT_TAPS; k += 2) {
            size_t t_idx = (g_write_pos + HILBERT_TAPS - k) % HILBERT_TAPS;
            acc += (int32_t)k_hilbert_q15[k] * (int32_t)g_delay_line[t_idx];
        }
        int32_t quad = (acc + 16384) >> 15;
        g_write_pos = (g_write_pos + 1) % HILBERT_TAPS;

        int32_t ai = (in_phase < 0) ? -in_phase : in_phase;
        int32_t aq = (quad < 0) ? -quad : quad;
        int32_t mx = (ai > aq) ? ai : aq;
        int32_t mn = (ai < aq) ? ai : aq;
        int32_t env = (int32_t)((31049L * mx + 12861L * mn + 16384L) >> 15);
        env_accum += env;
    }

    double mean = (double)sum / (double)n;
    double var = ((double)sum_sq / (double)n) - (mean * mean);
    if (var < 1.0) var = 1.0;
    double std_dev = sqrt(var);
    double rms = sqrt((double)sum_sq / (double)n);

    double sum_fourth = 0.0;
    for (size_t i = 0; i < n; ++i) {
        double d = (double)pcm[i] - mean;
        double d2 = d * d;
        sum_fourth += d2 * d2;
    }
    double kurtosis = (sum_fourth / (double)n) / (var * var);
    double crest = (std_dev > 0.0) ? ((double)peak / std_dev) : 0.0;

    int32_t rms_perm = 0;
    if (rms > 8.0) {
        double db = 20.0 * log10(rms / 32768.0) + 78.0;
        rms_perm = (int32_t)(db * (1000.0 / 78.0));
        if (rms_perm < 0) rms_perm = 0;
        if (rms_perm > 1000) rms_perm = 1000;
    }

    int32_t env_perm = (int32_t)(((env_accum / (int64_t)n) * 1000L) / 12000L);
    if (env_perm < 0) env_perm = 0;
    if (env_perm > 1000) env_perm = 1000;

    int32_t zcr_perm = (int32_t)(((int64_t)zc * 1000L) / (int64_t)n);
    int32_t kurt_x100 = (int32_t)(kurtosis * 100.0);
    int32_t crest_x100 = (int32_t)(crest * 100.0);

    int32_t cls = 0;
    if (rms_perm < 65) {
        cls = 0;
    } else if (kurt_x100 > 460 && crest_x100 > 480) {
        cls = 3;
    } else if (zcr_perm >= 45 && zcr_perm <= 240 && kurt_x100 >= 240) {
        cls = 1;
    } else {
        cls = 2;
    }

    out_metrics[0] = rms_perm;
    out_metrics[1] = kurt_x100;
    out_metrics[2] = crest_x100;
    out_metrics[3] = env_perm;
    out_metrics[4] = zcr_perm;
    out_metrics[5] = cls;
}

/* 10-element LF/MF/HF Spectral Worthiness Evaluator (uses mf_energy cleanly under NDK 27 -Werror) */
static double g_noise_floor_rms = 18.0;

void senvia_engine_ear_eval_v105_raw(const int16_t* pcm, size_t n, int32_t out_ext[10]) {
    if (!out_ext) return;
    memset(out_ext, 0, 10 * sizeof(int32_t));
    if (!pcm || n == 0) return;

    int32_t base_m[6] = {0};
    senvia_engine_ear_eval_raw(pcm, n, base_m);
    for (int i = 0; i < 6; ++i) out_ext[i] = base_m[i];

    int32_t bands[16] = {0};
    senvia_engine_ear_bands16_raw(pcm, n, bands);

    double lf_energy = 0.0; /* 60..380 Hz (bands 0..4) */
    double mf_energy = 0.0; /* 560..2250 Hz (bands 5..9: vocal & motor harmonics) */
    double hf_energy = 0.0; /* 3000..7500 Hz (bands 10..15: sibilance & bearing spall) */

    for (int b = 0; b <= 4; ++b) lf_energy += (double)(bands[b] * bands[b]);
    for (int b = 5; b <= 9; ++b) mf_energy += (double)(bands[b] * bands[b]);
    for (int b = 10; b <= 15; ++b) hf_energy += (double)(bands[b] * bands[b]);

    double total_energy = lf_energy + mf_energy + hf_energy;
    if (total_energy > 1.0) {
        out_ext[6] = (int32_t)((lf_energy * 1000.0) / total_energy);
        out_ext[7] = (int32_t)((mf_energy * 1000.0) / total_energy);
        out_ext[8] = (int32_t)((hf_energy * 1000.0) / total_energy);
    } else {
        out_ext[6] = 334;
        out_ext[7] = 333;
        out_ext[8] = 333;
    }

    if (out_ext[5] == 0 && mf_energy > (lf_energy + hf_energy) * 1.35 && out_ext[0] >= 55) {
        out_ext[5] = 1;
    }

    double sum_sq = 0.0;
    for (size_t i = 0; i < n; ++i) {
        double v = (double)pcm[i];
        sum_sq += v * v;
    }
    double cur_rms = sqrt(sum_sq / (double)n);
    if (cur_rms < g_noise_floor_rms) {
        g_noise_floor_rms = g_noise_floor_rms * 0.85 + (cur_rms > 4.0 ? cur_rms : 4.0) * 0.15;
    } else {
        g_noise_floor_rms = g_noise_floor_rms * 0.992 + cur_rms * 0.008;
    }
    if (g_noise_floor_rms < 4.0) g_noise_floor_rms = 4.0;
    double snr_db = 20.0 * log10((cur_rms + 1.0) / g_noise_floor_rms);
    if (snr_db < -10.0) snr_db = -10.0;
    if (snr_db > 60.0) snr_db = 60.0;
    out_ext[9] = (int32_t)(snr_db * 10.0);
}

typedef struct {
    int used;
    uint32_t id;
    int kind;
    int16_t sig_q15[16];
    double baseline_fc_hz;
    double last_dba;
    double vr_mps;
    int r_min_m;
    int r_max_m;
    uint32_t recurrence_n;
    uint64_t last_frame_seq;
} AcousticEntitySlot;

static AcousticEntitySlot g_entities[MAX_ACOUSTIC_ENTITIES];
static uint64_t g_frame_seq = 0;
static int g_amb_initialized = 0;
static double g_amb_dba = 38.0;
static double g_prev_inst_dba = 38.0;
static int g_loom_streak = 0;
static int g_siren_streak = 0;
static int32_t g_latched_hazard = 0;
static int32_t g_last_det[12] = {0, 380, 0, 100, 300, 35, 180, 0, 0, 0, 0, 60};
static int g_last_kind = 0;

void senvia_engine_ear_reset_engrams_raw(void);

void senvia_engine_ear_reset_temporal_raw(void);
void senvia_engine_ear_reset_mechanic_raw(void);
void senvia_engine_ear_reset_state_raw(void) {
    senvia_engine_ear_reset_mechanic_raw();
    senvia_engine_ear_reset_temporal_raw();
    memset(g_entities, 0, sizeof(g_entities));
    g_frame_seq = 0;
    g_amb_initialized = 0;
    g_amb_dba = 38.0;
    g_prev_inst_dba = 38.0;
    g_loom_streak = 0;
    g_siren_streak = 0;
    g_latched_hazard = 0;
    g_last_kind = 0;
    senvia_engine_ear_reset_engrams_raw();
}

void senvia_engine_ear_ack_hazard_raw(void) {
    g_latched_hazard = 0;
    g_loom_streak = 0;
    g_siren_streak = 0;
}

static double cosine_sig_q15(const int16_t a[16], const int16_t b[16]) {
    int64_t dot = 0, na = 0, nb = 0;
    for (int i = 0; i < 16; ++i) {
        dot += (int64_t)a[i] * (int64_t)b[i];
        na += (int64_t)a[i] * (int64_t)a[i];
        nb += (int64_t)b[i] * (int64_t)b[i];
    }
    if (na <= 0 || nb <= 0) return 0.0;
    return (double)dot / (sqrt((double)na) * sqrt((double)nb));
}

void senvia_engine_ear_determinism_raw(
    const int16_t* pcm,
    size_t n,
    const int32_t bands16[16],
    int32_t out_det[12]
) {
    if (!out_det) return;
    int32_t base_m[6] = {0};
    senvia_engine_ear_eval_raw(pcm, n, base_m);

    int32_t local_bands[16] = {0};
    if (bands16) {
        memcpy(local_bands, bands16, sizeof(local_bands));
    } else {
        senvia_engine_ear_bands16_raw(pcm, n, local_bands);
    }

    g_frame_seq++;
    double inst_dba = 28.0 + ((double)base_m[0] * 0.068);
    if (inst_dba < 28.0) inst_dba = 28.0;
    if (inst_dba > 104.0) inst_dba = 104.0;

    double arith_sum = 0.0;
    double log_sum = 0.0;
    double weighted_f = 0.0;
    double low_sum = 1.0;
    double high_sum = 1.0;
    int peak_idx = 0;
    int32_t max_b = 0;

    for (int b = 0; b < 16; ++b) {
        double v = (double)(local_bands[b] > 1 ? local_bands[b] : 1);
        arith_sum += v;
        log_sum += log(v);
        weighted_f += v * k_eq_spectrum_freqs_hz[b];
        if (b <= 5) low_sum += v;
        if (b >= 9) high_sum += v;
        if (local_bands[b] > max_b) {
            max_b = local_bands[b];
            peak_idx = b;
        }
    }

    double arith_mean = arith_sum / 16.0;
    double geom_mean = exp(log_sum / 16.0);
    double flatness = (arith_mean > 1.0) ? (geom_mean / arith_mean) : 1.0;
    if (flatness > 1.0) flatness = 1.0;

    double other_mean = (arith_sum - (double)max_b) / 15.0;
    if (other_mean < 1.0) other_mean = 1.0;
    double prominence_db = ((double)max_b - other_mean) * (62.0 / 1000.0);
    if (prominence_db < 0.0) prominence_db = 0.0;

    double fc_hz = (arith_sum > 16.0) ? (weighted_f / arith_sum) : 500.0;
    double hf_ratio = (high_sum / 7.0) / (low_sum / 6.0);
    double kurt = (double)base_m[1] / 100.0;
    double crest = (double)base_m[2] / 100.0;

    if (!g_amb_initialized) {
        g_amb_dba = (inst_dba < 48.0) ? inst_dba : 44.0;
        g_prev_inst_dba = inst_dba;
        g_amb_initialized = 1;
    } else if (inst_dba < g_amb_dba) {
        g_amb_dba += 0.15 * (inst_dba - g_amb_dba);
    } else if (flatness >= 0.38 && kurt < 3.68 && prominence_db < 18.0) {
        g_amb_dba += 0.04 * (inst_dba - g_amb_dba);
    } else {
        g_amb_dba += 0.003 * (inst_dba - g_amb_dba);
    }

    double snr_db = inst_dba - g_amb_dba;

    double bio_exp = (53.0 - g_amb_dba - 6.0) / 20.0;
    double r_bio_m = pow(10.0, bio_exp);
    if (r_bio_m < 0.3) r_bio_m = 0.3;
    if (r_bio_m > 45.0) r_bio_m = 45.0;

    double mech_exp = (91.0 - g_amb_dba - 6.0) / 22.0;
    double r_mech_m = pow(10.0, mech_exp);
    if (r_mech_m < 5.0) r_mech_m = 5.0;
    if (r_mech_m > 650.0) r_mech_m = 650.0;

    int det_level = 0;
    if (inst_dba < 32.0 || (snr_db < 2.2 && prominence_db < 5.5 && kurt < 3.7)) {
        det_level = 0;
    } else if (flatness >= 0.38 && prominence_db < 18.0 && kurt < 3.68 && hf_ratio < 1.18) {
        det_level = 1;
    } else {
        det_level = 2;
    }

    int16_t cur_sig[16] = {0};
    double norm_sq = 0.0;
    for (int b = 0; b < 16; ++b) {
        norm_sq += (double)local_bands[b] * (double)local_bands[b];
    }
    double inv_norm = (norm_sq > 1.0) ? (16384.0 / sqrt(norm_sq)) : 0.0;
    for (int b = 0; b < 16; ++b) {
        int32_t sv = (int32_t)((double)local_bands[b] * inv_norm);
        if (sv > 32767) sv = 32767;
        cur_sig[b] = (int16_t)sv;
    }

    uint32_t ent_id = 0;
    uint32_t rec_n = 0;
    double vr_mps = 0.0;
    int r_min_m = 0;
    int r_max_m = 0;
    int cur_kind = 0;

    if (det_level == 0) {
        r_min_m = (int)(r_bio_m + 0.5);
        r_max_m = (int)r_mech_m;
    } else if (det_level == 1) {
        cur_kind = 0;
        double line_r = pow(10.0, (78.0 - inst_dba) / 12.0) * (hf_ratio < 0.35 ? 1.6 : 0.9);
        if (line_r < 25.0) line_r = 25.0;
        if (line_r > 800.0) line_r = 800.0;
        r_min_m = (int)(line_r * 0.65);
        r_max_m = (int)(line_r * 1.65);
    } else {
        if (kurt >= 4.50 && crest >= 4.60) {
            cur_kind = 4;
        } else if (peak_idx >= 8 && prominence_db >= 6.5) {
            cur_kind = 2;
        } else if (flatness >= 0.44 && hf_ratio >= 1.18) {
            cur_kind = 1;
        } else {
            cur_kind = 3;
        }

        double ref_lw = (cur_kind == 3) ? 94.0 : ((cur_kind == 4) ? 84.0 : ((cur_kind == 2) ? 74.0 : 62.0));
        double est_r = pow(10.0, (ref_lw - inst_dba - 11.0) / 20.0);
        if (hf_ratio < 0.28) est_r *= 1.35;
        if (est_r < 1.0) est_r = 1.0;
        if (est_r > 400.0) est_r = 400.0;
        r_min_m = (int)(est_r * 0.75);
        if (r_min_m < 1) r_min_m = 1;
        r_max_m = (int)(est_r * 1.35) + 1;

        int best_slot = -1;
        double best_sim = 0.0;
        int lru_slot = 0;
        uint64_t oldest_seq = UINT64_MAX;

        for (int s = 0; s < MAX_ACOUSTIC_ENTITIES; ++s) {
            if (!g_entities[s].used) {
                if (oldest_seq != 0) {
                    oldest_seq = 0;
                    lru_slot = s;
                }
                continue;
            }
            if (g_entities[s].last_frame_seq < oldest_seq) {
                oldest_seq = g_entities[s].last_frame_seq;
                lru_slot = s;
            }
            double sim = cosine_sig_q15(cur_sig, g_entities[s].sig_q15);
            if (sim > best_sim) {
                best_sim = sim;
                best_slot = s;
            }
        }

        if (best_slot >= 0 && best_sim >= 0.80) {
            AcousticEntitySlot* e = &g_entities[best_slot];
            e->recurrence_n++;
            double d_dba = inst_dba - e->last_dba;
            if (prominence_db >= 7.5 && e->baseline_fc_hz > 80.0 && fc_hz > 80.0) {
                vr_mps = 340.0 * (1.0 - (e->baseline_fc_hz / fc_hz));
            } else {
                vr_mps = d_dba * 0.65;
            }
            if (vr_mps > 35.0) vr_mps = 35.0;
            if (vr_mps < -35.0) vr_mps = -35.0;

            for (int b = 0; b < 16; ++b) {
                e->sig_q15[b] = (int16_t)(((int32_t)e->sig_q15[b] * 3 + (int32_t)cur_sig[b]) / 4);
            }
            e->last_dba = inst_dba;
            e->vr_mps = vr_mps;
            e->r_min_m = r_min_m;
            e->r_max_m = r_max_m;
            e->kind = cur_kind;
            e->last_frame_seq = g_frame_seq;
            ent_id = e->id;
            rec_n = e->recurrence_n;
            if (rec_n >= 3 && (fabs(vr_mps) >= 0.45 || fabs(d_dba) >= 1.5)) {
                det_level = 3;
            }
        } else {
            AcousticEntitySlot* e = &g_entities[lru_slot];
            e->used = 1;
            e->id = (uint32_t)(lru_slot + 1);
            e->kind = cur_kind;
            memcpy(e->sig_q15, cur_sig, sizeof(cur_sig));
            e->baseline_fc_hz = fc_hz;
            e->last_dba = inst_dba;
            e->vr_mps = 0.0;
            e->r_min_m = r_min_m;
            e->r_max_m = r_max_m;
            e->recurrence_n = 1;
            e->last_frame_seq = g_frame_seq;
            ent_id = e->id;
            rec_n = 1;
        }
    }

    double frame_d_dba = inst_dba - g_prev_inst_dba;
    g_prev_inst_dba = inst_dba;

    if (det_level >= 2 && frame_d_dba >= 2.6 && snr_db >= 9.5) {
        g_loom_streak++;
    } else if (frame_d_dba <= 0.2) {
        g_loom_streak = 0;
    }

    if (peak_idx >= 6 && peak_idx <= 11 && prominence_db >= 10.5 && snr_db >= 14.0 && inst_dba >= 62.0) {
        g_siren_streak++;
    } else {
        g_siren_streak = 0;
    }

    int32_t instant_hazard = 0;
    if (kurt >= 5.05 && crest >= 5.10 && (snr_db >= 14.5 || inst_dba >= 74.0)) {
        instant_hazard = 3;
        g_latched_hazard = 3;
    } else if (g_loom_streak >= 3) {
        instant_hazard = 2;
        g_latched_hazard = 2;
    } else if (g_siren_streak >= 5) {
        instant_hazard = 4;
        g_latched_hazard = 4;
    } else if (g_loom_streak == 2 || g_siren_streak >= 3 || (kurt >= 4.60 && snr_db >= 11.0)) {
        instant_hazard = 1;
    }

    int32_t reported_hazard = (g_latched_hazard >= 2) ? g_latched_hazard : instant_hazard;

    out_det[0]  = det_level;
    out_det[1]  = (int32_t)(g_amb_dba * 10.0);
    out_det[2]  = (int32_t)(snr_db * 10.0);
    out_det[3]  = r_min_m;
    out_det[4]  = r_max_m;
    out_det[5]  = (int32_t)(r_bio_m * 10.0);
    out_det[6]  = (int32_t)r_mech_m;
    out_det[7]  = (int32_t)ent_id;
    out_det[8]  = (int32_t)rec_n;
    out_det[9]  = (int32_t)(vr_mps * 100.0);
    out_det[10] = reported_hazard;
    out_det[11] = (int32_t)(flatness * 100.0);

    memcpy(g_last_det, out_det, sizeof(g_last_det));
    g_last_kind = cur_kind;
}


/* ============================================================================
 * v1.2.9: Acoustic Learning & Quantitative Importance Valuation Engine (v2.0)
 *   I = clamp(0.35*U + 0.25*S + 0.20*N + 0.20*P - H(t), 0.0, 1.0)
 *   H(t) = 0.65 * (1.0 - exp(-t / tau_hab))
 *   Online Bayesian Engram Consolidation (N >= 3): mu_{N+1} = (N*mu_N + f)/(N+1)
 *   Dreaming Retention Decay: E <- 0.85 * E, pruning weak engrams E < 0.35
 * ============================================================================ */
#define MAX_ACOUSTIC_ENGRAMS 24
#define ENGRAM_CONSOLIDATION_THRESHOLD 3u
#define ENGRAM_HABITUATION_TAU_SEC 6.0

typedef struct {
    int used;
    uint32_t engram_id;
    uint32_t source_entity_id;
    int source_category; /* 0=Ambient, 1=Speech/Bio, 2=Machinery, 3=Impact, 4=Alarm */
    double mu_bands[16];
    double mu_fc_hz;
    double mu_kurtosis;
    uint32_t encounter_count;
    double retention_energy;
    double continuous_exposure_sec;
    uint64_t last_seen_frame;
} CAcousticEngram;

static CAcousticEngram g_engrams[MAX_ACOUSTIC_ENGRAMS];
static double g_entity_exposure_sec[MAX_ACOUSTIC_ENTITIES];
static double g_ambient_exposure_sec = 0.0;
static int32_t g_last_importance[10] = {120, 0, 0, 1000, 80, 0, 200, 0, 0, 0};

void senvia_engine_ear_reset_engrams_raw(void) {
    memset(g_engrams, 0, sizeof(g_engrams));
    memset(g_entity_exposure_sec, 0, sizeof(g_entity_exposure_sec));
    g_ambient_exposure_sec = 0.0;
    g_last_importance[0] = 120;
    g_last_importance[1] = 0;
    g_last_importance[2] = 0;
    g_last_importance[3] = 1000;
    g_last_importance[4] = 80;
    g_last_importance[5] = 0;
    g_last_importance[6] = 200;
    g_last_importance[7] = 0;
    g_last_importance[8] = 0;
    g_last_importance[9] = 0;
}

static double clamp_d01(double v) {
    if (v < 0.0) return 0.0;
    if (v > 1.0) return 1.0;
    return v;
}

static double cosine_double16(const double a[16], const double b[16]) {
    double dot = 0.0;
    double na = 0.0;
    double nb = 0.0;
    for (int i = 0; i < 16; ++i) {
        dot += a[i] * b[i];
        na += a[i] * a[i];
        nb += b[i] * b[i];
    }
    if (na <= 1e-12 || nb <= 1e-12) return 0.0;
    return dot / (sqrt(na) * sqrt(nb));
}

int32_t senvia_engine_ear_engram_count_raw(void) {
    int32_t cnt = 0;
    for (int i = 0; i < MAX_ACOUSTIC_ENGRAMS; ++i) {
        if (g_engrams[i].used) cnt++;
    }
    return cnt;
}

int32_t senvia_sound_engine_consolidate_engrams_raw(void) {
    for (int s = 0; s < MAX_ACOUSTIC_ENTITIES; ++s) {
        if (!g_entities[s].used || g_entities[s].recurrence_n < ENGRAM_CONSOLIDATION_THRESHOLD) {
            continue;
        }
        const AcousticEntitySlot* ent = &g_entities[s];
        double f_vec[16];
        double f_norm_sq = 0.0;
        for (int b = 0; b < 16; ++b) {
            double v = (double)(ent->sig_q15[b] > 0 ? ent->sig_q15[b] : 0);
            f_vec[b] = v;
            f_norm_sq += v * v;
        }
        double inv = (f_norm_sq > 1.0) ? (1.0 / sqrt(f_norm_sq)) : 0.0;
        for (int b = 0; b < 16; ++b) f_vec[b] *= inv;

        int cat = 2; /* Machinery default */
        if (ent->kind == 4) cat = 3;      /* Impact */
        else if (ent->kind == 2) cat = 1; /* Bio / Speech */
        else if (ent->kind == 1) cat = 0; /* Ambient rustle */

        int match_idx = -1;
        double best_sim = 0.0;
        int free_idx = -1;
        int weakest_idx = 0;
        double weakest_energy = 2.0;

        for (int k = 0; k < MAX_ACOUSTIC_ENGRAMS; ++k) {
            if (!g_engrams[k].used) {
                if (free_idx < 0) free_idx = k;
                continue;
            }
            if (g_engrams[k].retention_energy < weakest_energy) {
                weakest_energy = g_engrams[k].retention_energy;
                weakest_idx = k;
            }
            if (g_engrams[k].source_entity_id == ent->id) {
                match_idx = k;
                best_sim = 1.0;
                break;
            }
            double sim = cosine_double16(f_vec, g_engrams[k].mu_bands);
            if (sim > best_sim) {
                best_sim = sim;
                match_idx = k;
            }
        }

        if (match_idx >= 0 && best_sim >= 0.84) {
            CAcousticEngram* eg = &g_engrams[match_idx];
            if (ent->last_frame_seq > eg->last_seen_frame) {
                uint32_t N_prev = eg->encounter_count;
                for (int b = 0; b < 16; ++b) {
                    eg->mu_bands[b] = ((double)N_prev * eg->mu_bands[b] + f_vec[b]) / (double)(N_prev + 1u);
                }
                eg->mu_fc_hz = ((double)N_prev * eg->mu_fc_hz + ent->baseline_fc_hz) / (double)(N_prev + 1u);
                eg->encounter_count = (ent->recurrence_n > N_prev + 1u) ? ent->recurrence_n : (N_prev + 1u);
                eg->retention_energy = clamp_d01(eg->retention_energy + 0.08);
                eg->continuous_exposure_sec = g_entity_exposure_sec[s];
                eg->last_seen_frame = ent->last_frame_seq;
                eg->source_category = cat;
            }
        } else {
            int dst = (free_idx >= 0) ? free_idx : weakest_idx;
            CAcousticEngram* eg = &g_engrams[dst];
            eg->used = 1;
            eg->engram_id = 0xEA01u + (uint32_t)dst;
            eg->source_entity_id = ent->id;
            eg->source_category = cat;
            for (int b = 0; b < 16; ++b) eg->mu_bands[b] = f_vec[b];
            eg->mu_fc_hz = ent->baseline_fc_hz;
            eg->mu_kurtosis = 3.0;
            eg->encounter_count = ent->recurrence_n;
            eg->retention_energy = 0.78;
            eg->continuous_exposure_sec = g_entity_exposure_sec[s];
            eg->last_seen_frame = ent->last_frame_seq;
        }
    }
    return senvia_engine_ear_engram_count_raw();
}

int32_t senvia_sound_engine_prune_weak_engrams_raw(void) {
    int32_t pruned = 0;
    for (int k = 0; k < MAX_ACOUSTIC_ENGRAMS; ++k) {
        if (!g_engrams[k].used) continue;
        g_engrams[k].retention_energy *= 0.85;
        if (g_engrams[k].retention_energy < 0.35) {
            memset(&g_engrams[k], 0, sizeof(CAcousticEngram));
            pruned++;
        }
    }
    g_last_importance[7] = senvia_engine_ear_engram_count_raw();
    return pruned;
}

void senvia_engine_ear_evaluate_importance_raw(
    const int16_t* pcm,
    size_t n,
    const int32_t bands16[16],
    const int32_t det12[12],
    int32_t out_imp[10]
) {
    if (!out_imp) return;
    memset(out_imp, 0, 10 * sizeof(int32_t));
    if (!pcm || n == 0) {
        memcpy(out_imp, g_last_importance, 10 * sizeof(int32_t));
        return;
    }

    int32_t base_m[6] = {0};
    senvia_engine_ear_eval_raw(pcm, n, base_m);

    int32_t local_bands[16] = {0};
    if (bands16) {
        memcpy(local_bands, bands16, sizeof(local_bands));
    } else {
        senvia_engine_ear_bands16_raw(pcm, n, local_bands);
    }

    int32_t local_det[12] = {0};
    if (det12) {
        memcpy(local_det, det12, sizeof(local_det));
    } else {
        senvia_engine_ear_determinism_raw(pcm, n, local_bands, local_det);
    }

    double dt_sec = (double)n / 16000.0;
    if (dt_sec < 0.01) dt_sec = 0.064;
    if (dt_sec > 1.0) dt_sec = 1.0;

    /* Normalized 16-band feature vector for Novelty & Engram matching */
    double f_vec[16];
    double f_sq = 0.0;
    for (int b = 0; b < 16; ++b) {
        double v = (double)(local_bands[b] > 0 ? local_bands[b] : 0);
        f_vec[b] = v;
        f_sq += v * v;
    }
    double f_inv = (f_sq > 1.0) ? (1.0 / sqrt(f_sq)) : 0.0;
    for (int b = 0; b < 16; ++b) f_vec[b] *= f_inv;

    /* Attack transient sharpness T_sharp from sample-to-sample derivative & crest */
    int32_t max_diff = 0;
    for (size_t i = 1; i < n; ++i) {
        int32_t diff = (int32_t)pcm[i] - (int32_t)pcm[i - 1];
        if (diff < 0) diff = -diff;
        if (diff > max_diff) max_diff = diff;
    }
    double slope_norm = clamp_d01((double)max_diff / 22000.0);
    double crest_norm = clamp_d01(((double)base_m[2] / 100.0 - 1.8) / 4.5);
    double t_sharp = clamp_d01(0.65 * slope_norm + 0.35 * crest_norm);

    double db_spl = 28.0 + ((double)base_m[0] * 0.068);
    int det_level = local_det[0];
    int ent_id = local_det[7];
    int hazard = local_det[10];
    int cls = base_m[5];

    /* Determine source category, Intrinsic Urgency U, and Canopy Reticule Glyph */
    int category = 0; /* 0=Ambient, 1=Speech, 2=Machinery, 3=Impact, 4=Alarm */
    double urgency_u = 0.08;
    int reticule_glyph = 0; /* 0=CURVATURE_CONTACT, 1=TRIANGLE, 2=DIAMOND, 3=RECTANGLE */

    if (hazard == 4) {
        category = 4;
        urgency_u = 0.98;
        reticule_glyph = 3;
    } else if (cls == 3 || g_last_kind == 4 || hazard == 3) {
        category = 3;
        urgency_u = 0.70;
        reticule_glyph = 2;
    } else if (g_last_kind == 2 || (cls == 1 && abs(local_det[9]) >= 35)) {
        category = 1;
        urgency_u = 0.65;
        reticule_glyph = 1;
    } else if (det_level >= 2 || cls == 2 || cls == 1) {
        category = 2;
        urgency_u = (hazard == 2) ? 0.82 : 0.15;
        reticule_glyph = 3;
    } else {
        category = 0;
        urgency_u = 0.08;
        reticule_glyph = 0;
    }

    /* Evaluate Novelty BEFORE consolidating the current encounter into memory
     * (and compute matching against already-consolidated engrams). */
    double max_conf = 0.0;
    uint32_t matched_engram_id = 0;
    for (int k = 0; k < MAX_ACOUSTIC_ENGRAMS; ++k) {
        if (!g_engrams[k].used) continue;
        double sim = cosine_double16(f_vec, g_engrams[k].mu_bands);
        double conf = clamp_d01(sim * (0.35 + 0.65 * g_engrams[k].retention_energy));
        if (conf > max_conf) {
            max_conf = conf;
            if (sim >= 0.82) matched_engram_id = g_engrams[k].engram_id;
        }
    }

    /* Update continuous exposure timers for non-transient background/machinery */
    double active_exposure_sec = 0.0;
    for (int s = 0; s < MAX_ACOUSTIC_ENTITIES; ++s) {
        if (ent_id > 0 && g_entities[s].used && (int)g_entities[s].id == ent_id) {
            if (category == 2 || category == 0) {
                g_entity_exposure_sec[s] += dt_sec;
            } else if (category == 1) {
                g_entity_exposure_sec[s] *= 0.85;
            } else {
                g_entity_exposure_sec[s] = 0.0;
            }
            active_exposure_sec = g_entity_exposure_sec[s];
        } else {
            g_entity_exposure_sec[s] *= 0.94;
        }
    }

    if (det_level <= 1 && category == 0) {
        g_ambient_exposure_sec += dt_sec;
        if (active_exposure_sec < g_ambient_exposure_sec) {
            active_exposure_sec = g_ambient_exposure_sec;
        }
    } else {
        g_ambient_exposure_sec *= 0.80;
    }

    /* Online Bayesian consolidation for recurring entities (N >= 3) */
    int32_t engram_count = senvia_sound_engine_consolidate_engrams_raw();

    /* Refresh matched engram ID after consolidation if this frame crystallized it */
    if (matched_engram_id == 0) {
        for (int k = 0; k < MAX_ACOUSTIC_ENGRAMS; ++k) {
            if (!g_engrams[k].used) continue;
            double sim = cosine_double16(f_vec, g_engrams[k].mu_bands);
            if (sim >= 0.84) {
                matched_engram_id = g_engrams[k].engram_id;
                double conf = clamp_d01(sim * (0.35 + 0.65 * g_engrams[k].retention_energy));
                if (g_engrams[k].encounter_count > ENGRAM_CONSOLIDATION_THRESHOLD && conf > max_conf) {
                    max_conf = conf;
                }
                break;
            }
        }
    }

    double novelty_n = clamp_d01(1.0 - max_conf);

    /* Saliency S = clamp(0.6 * (dB_SPL - 35)/50 + 0.4 * T_sharp, 0, 1) */
    double snr_above_floor = (db_spl - 35.0) / 50.0;
    if (snr_above_floor < 0.0) snr_above_floor = 0.0;
    double saliency_s = clamp_d01(0.60 * snr_above_floor + 0.40 * t_sharp);

    /* Proximity P = min(1.0, 1.0 / max(0.5, d)) */
    double est_d = 0.5 * ((double)local_det[3] + (double)local_det[4]);
    if (category == 1 && local_det[2] >= 110) {
        est_d = 1.15; /* Near-field speech bias */
    } else if (category == 4 || category == 3) {
        if (est_d > 1.25 && db_spl >= 72.0) est_d = 1.0;
    }
    if (est_d < 0.5) est_d = 0.5;
    double proximity_p = clamp_d01(1.0 / est_d);

    /* Exponential Habituation H(t) = 0.65 * (1 - exp(-t / tau_hab))
     * Suppressed for critical Alarms, Looming Approach, and Impact transients. */
    double hab_h = 0.0;
    if (category != 4 && category != 3 && hazard < 2 && t_sharp < 0.62) {
        hab_h = 0.65 * (1.0 - exp(-active_exposure_sec / ENGRAM_HABITUATION_TAU_SEC));
    }

    /* Quantitative Importance Valuation I */
    double imp_i = clamp_d01(
        0.35 * urgency_u +
        0.25 * saliency_s +
        0.20 * novelty_n +
        0.20 * proximity_p -
        hab_h
    );

    int32_t tier = 0;
    if (imp_i >= 0.85) tier = 3;      /* CRITICAL */
    else if (imp_i >= 0.65) tier = 2; /* HIGH */
    else if (imp_i >= 0.40) tier = 1; /* MODERATE */
    else tier = 0;                    /* LOW / AMBIENT */

    out_imp[0] = (int32_t)(imp_i * 1000.0 + 0.5);
    out_imp[1] = tier;
    out_imp[2] = (int32_t)(hab_h * 1000.0 + 0.5);
    out_imp[3] = (int32_t)(novelty_n * 1000.0 + 0.5);
    out_imp[4] = (int32_t)(urgency_u * 1000.0 + 0.5);
    out_imp[5] = (int32_t)(saliency_s * 1000.0 + 0.5);
    out_imp[6] = (int32_t)(proximity_p * 1000.0 + 0.5);
    out_imp[7] = engram_count;
    out_imp[8] = (int32_t)matched_engram_id;
    out_imp[9] = reticule_glyph;

    memcpy(g_last_importance, out_imp, 10 * sizeof(int32_t));
}

size_t senvia_engine_ear_format_engrams_raw(char* out_buf, size_t cap) {
    if (!out_buf || cap < 32) return 0;
    int32_t total = senvia_engine_ear_engram_count_raw();
    int off = snprintf(
        out_buf, cap,
        "Consolidated Engrams: %d / %d (Threshold N >= 3 | Dream Decay 0.85x, Prune E < 0.35)\n",
        (int)total, MAX_ACOUSTIC_ENGRAMS
    );
    if (off < 0) {
        out_buf[0] = '\0';
        return 0;
    }
    if (total == 0) {
        int w2 = snprintf(
            out_buf + off,
            (size_t)off < cap ? (cap - (size_t)off) : 0,
            "No long-term CAcousticEngram crystallized yet. Run Live Mic or Play Audio (>=3 recurring frames)."
        );
        if (w2 > 0) off += w2;
        return ((size_t)off >= cap) ? (cap - 1) : (size_t)off;
    }
    for (int k = 0; k < MAX_ACOUSTIC_ENGRAMS; ++k) {
        if (!g_engrams[k].used) continue;
        if ((size_t)off + 96 >= cap) break;
        const CAcousticEngram* eg = &g_engrams[k];
        const char* cat_lbl = "AMBIENT";
        if (eg->source_category == 1) cat_lbl = "SPEECH/BIO";
        else if (eg->source_category == 2) cat_lbl = "MACHINERY";
        else if (eg->source_category == 3) cat_lbl = "IMPACT";
        else if (eg->source_category == 4) cat_lbl = "ALARM";

        int w = snprintf(
            out_buf + off,
            cap - (size_t)off,
            "• 0x%04X [%-10s] N=%-4u fc=%4.0fHz  E=%.2f  t_exp=%.1fs\n",
            eg->engram_id, cat_lbl, eg->encounter_count, eg->mu_fc_hz,
            eg->retention_energy, eg->continuous_exposure_sec
        );
        if (w <= 0) break;
        off += w;
    }
    return ((size_t)off >= cap) ? (cap - 1) : (size_t)off;
}

size_t senvia_engine_ear_format_prompt_raw(char* out_buf, size_t cap) {
    if (!out_buf || cap < 32) return 0;
    const char* gate_str = "CALM";
    if (g_last_det[10] == 1) gate_str = "CAUTION";
    else if (g_last_det[10] == 2) gate_str = "DANGER_LOOMING";
    else if (g_last_det[10] == 3) gate_str = "DANGER_SHOCK";
    else if (g_last_det[10] == 4) gate_str = "DANGER_ALARM";

    int det = g_last_det[0];
    double amb = (double)g_last_det[1] / 10.0;
    double snr = (double)g_last_det[2] / 10.0;
    double h_bio = (double)g_last_det[5] / 10.0;
    int h_mech = g_last_det[6];

    int written = 0;
    if (det <= 0) {
        written = snprintf(
            out_buf, cap,
            "[ENV_HORIZON: D1_floor=%.1fdBA | horizon(bio)=%.1fm, horizon(mech)=%dm | gate=%s]\n"
            "(ambient_quiet >> [Ambience_of{D0_masked(field_of(env#00: snr=%+.1fdB, flat=0.%02d))}])",
            amb, h_bio, h_mech, gate_str, snr, g_last_det[11]
        );
    } else if (det == 1) {
        written = snprintf(
            out_buf, cap,
            "[ENV_HORIZON: D1_floor=%.1fdBA | horizon(bio)=%.1fm, horizon(mech)=%dm | gate=%s]\n"
            "(traffic_wash >> [Ambience_of{D1_continuum(field_of(amb#01: snr=%+.1fdB, flat=0.%02d, r_bound=[%d..%dm]))}])",
            amb, h_bio, h_mech, gate_str, snr, g_last_det[11], g_last_det[3], g_last_det[4]
        );
    } else {
        const char* cap_lbl = "rotary_comb";
        const char* dom_cls = "D2_harmonic_comb";
        const char* obj_pfx = "obj_mech";
        if (g_last_kind == 1) { cap_lbl = "rustling"; dom_cls = "D2_broadband_friction"; obj_pfx = "obj_env"; }
        else if (g_last_kind == 2) { cap_lbl = "bird_chirp"; dom_cls = "D2_avian_fm"; obj_pfx = "obj_bio"; }
        else if (g_last_kind == 4) { cap_lbl = "impulsive_shock"; dom_cls = "D2_transient_spall"; obj_pfx = "obj_mech"; }
        if (det == 3) { dom_cls = "D3_vector_lock"; }

        written = snprintf(
            out_buf, cap,
            "[ENV_HORIZON: D1_floor=%.1fdBA | horizon(bio)=%.1fm, horizon(mech)=%dm | gate=%s]\n"
            "(%s >> [Element_of{%s(state_of(%s#%02d: n=%d, snr=%+.1fdB, r_bound=[%d..%dm], vr=%+.2fm/s))}])",
            amb, h_bio, h_mech, gate_str,
            cap_lbl, dom_cls, obj_pfx, g_last_det[7], g_last_det[8],
            snr, g_last_det[3], g_last_det[4], (double)g_last_det[9] / 100.0
        );
    }
    if (written < 0) {
        out_buf[0] = '\0';
        return 0;
    }
    if ((size_t)written + 80 < cap) {
        const char* tier_lbl = "LOW";
        if (g_last_importance[1] == 3) tier_lbl = "CRITICAL";
        else if (g_last_importance[1] == 2) tier_lbl = "HIGH";
        else if (g_last_importance[1] == 1) tier_lbl = "MODERATE";
        const char* ret_lbl = "WAVEFRONT";
        if (g_last_importance[9] == 1) ret_lbl = "TRIANGLE";
        else if (g_last_importance[9] == 2) ret_lbl = "DIAMOND";
        else if (g_last_importance[9] == 3) ret_lbl = "RECTANGLE";
        int extra = snprintf(
            out_buf + written,
            cap - (size_t)written,
            "\n[IMPORTANCE: I=%.2f (%s) | H(t)=%.2f | N=%.2f | engrams=%d | reticule=%s]",
            (double)g_last_importance[0] / 1000.0,
            tier_lbl,
            (double)g_last_importance[2] / 1000.0,
            (double)g_last_importance[3] / 1000.0,
            (int)g_last_importance[7],
            ret_lbl
        );
        if (extra > 0) written += extra;
    }
    return ((size_t)written >= cap) ? (cap - 1) : (size_t)written;
}

/* ============================================================================
 * COMP_105 / COMP_106: SenviaOS v1.2.9 Male Baritone Console Formant Vocalizer
 *
 * Architecture:
 *   1. Rule-Based English Grapheme-to-Phoneme (G2P) Digraph Parser (~42 tokens)
 *      with magic silent-e vowel tensing, soft c/g, digit/unit expansion, and
 *      clause-boundary prosodic lookahead.
 *   2. Liljencrants-Fant (LF) Asymmetric Adult Male Baritone Glottal Source
 *      (default F0 = 102 Hz, zero warbly vibrato, composed declarative cadence
 *      with polite onset lift and crisp period fall to ~88 Hz).
 *   3. Co-Articulated 17.6 cm Male Vocal-Tract Cascade + Parallel Fricative/Burst
 *      Resonators (continuous 12 ms exponential formant glides across voiced
 *      segments, 118 Hz chest sub-formant, 3050 Hz actor's diction formant,
 *      locus-shaped plosive VOT bursts, and 1.58 ms studio-console bezel
 *      early-reflection modulator).
 *   4. 3-Band Console Voice-Modulator Envelope Extractor (`out_bars3[3]`)
 *      splitting 48 kHz PCM frames into Low-Chest, Center-Vocal, and High-Diction
 *      permille levels (0..1000) for real-time 3-column LED visualization.
 * ========================================================================== */
typedef struct {
    double freq;
    double bw;
    double y1;
    double y2;
} FormantFilter;

static double formant_step(FormantFilter* f, double x, double sr) {
    double fc = f->freq;
    if (fc < 65.0) fc = 65.0;
    if (fc > 0.44 * sr) fc = 0.44 * sr;
    double bw = (f->bw < 35.0) ? 35.0 : f->bw;
    double r = exp(-M_PI * bw / sr);
    double theta = 2.0 * M_PI * fc / sr;
    double a1 = -2.0 * r * cos(theta);
    double a2 = r * r;
    /* Unity peak-gain normalization at resonance so cascaded poles stay bounded */
    double gain = (1.0 - r) * sqrt(1.0 - 2.0 * r * cos(2.0 * theta) + r * r);
    double y = gain * x - a1 * f->y1 - a2 * f->y2;
    f->y2 = f->y1;
    f->y1 = y;
    return y;
}

typedef enum {
    PH_SIL = 0,
    /* Adult Male Monophthongs */
    PH_IY, PH_IH, PH_EH, PH_AE, PH_AA, PH_AO, PH_UH, PH_UW, PH_AH, PH_AX, PH_ER,
    /* Adult Male Diphthongs (start -> end glide) */
    PH_EY, PH_AY, PH_OY, PH_AW, PH_OW,
    /* Voiced Liquids, Glides & Nasals */
    PH_L, PH_R, PH_W, PH_Y, PH_M, PH_N, PH_NG,
    /* Voiced Fricatives */
    PH_V, PH_DH, PH_Z, PH_ZH,
    /* Unvoiced Fricatives & Aspiration */
    PH_F, PH_TH, PH_S, PH_SH, PH_HH,
    /* Voiced Plosives & Affricate */
    PH_B, PH_D, PH_G, PH_JH,
    /* Unvoiced Plosives & Affricate */
    PH_P, PH_T, PH_K, PH_CH,
    PH_COUNT
} BaritonePhonemeId;

typedef struct {
    double f1, f2, f3, f4;
    double end_f1, end_f2, end_f3; /* Non-zero for diphthongs/affricates */
    double bw1, bw2, bw3;
    int dur_ms;
    int voiced;          /* 1 = continuous glottal voicing */
    int is_plosive;      /* 1 = stop closure + locus release burst */
    int is_nasal;        /* 1 = 250 Hz nasal murmur pole */
    double voice_amp;    /* 0.0 .. 1.0 */
    double asp_amp;      /* Glottal aspiration whisper */
    double fric_amp;     /* Parallel fricative/burst amplitude */
    double fric_fc;      /* Center frequency of parallel fricative resonator */
    double fric_bw;      /* Bandwidth of parallel fricative resonator */
} BaritonePhonemeSpec;

/* Adult Male Baritone (~17.6 cm vocal tract) Formant Table (Hz)
 * Derived from Peterson & Barney / Klatt adult-male locus values with a poised
 * mid-forward ~3020 Hz diction ring (F4) for clear console intelligibility. */
static BaritonePhonemeSpec get_baritone_spec(BaritonePhonemeId id) {
    switch (id) {
        case PH_IY: return (BaritonePhonemeSpec){265, 2120, 2860, 3180, 0,0,0,  60,  95, 135, 92,  1, 0, 0, 1.00, 0.015, 0.00, 2500, 600};
        case PH_IH: return (BaritonePhonemeSpec){375, 1840, 2480, 3120, 0,0,0,  65, 100, 140, 72,  1, 0, 0, 0.96, 0.015, 0.00, 2400, 600};
        case PH_EH: return (BaritonePhonemeSpec){505, 1690, 2420, 3100, 0,0,0,  70, 105, 145, 80,  1, 0, 0, 0.98, 0.018, 0.00, 2300, 600};
        case PH_AE: return (BaritonePhonemeSpec){635, 1580, 2360, 3080, 0,0,0,  75, 110, 150, 92,  1, 0, 0, 1.00, 0.018, 0.00, 2200, 600};
        case PH_AA: return (BaritonePhonemeSpec){690, 1060, 2380, 3040, 0,0,0,  80, 105, 150, 96,  1, 0, 0, 1.00, 0.018, 0.00, 2000, 600};
        case PH_AO: return (BaritonePhonemeSpec){545,  830, 2360, 3020, 0,0,0,  72,  95, 145, 94,  1, 0, 0, 0.98, 0.015, 0.00, 1800, 600};
        case PH_UH: return (BaritonePhonemeSpec){425, 1010, 2220, 3020, 0,0,0,  68,  95, 140, 72,  1, 0, 0, 0.94, 0.015, 0.00, 1800, 600};
        case PH_UW: return (BaritonePhonemeSpec){295,  860, 2190, 3020, 0,0,0,  62,  90, 135, 92,  1, 0, 0, 0.95, 0.015, 0.00, 1700, 600};
        case PH_AH: return (BaritonePhonemeSpec){590, 1160, 2340, 3050, 0,0,0,  74, 100, 145, 80,  1, 0, 0, 0.97, 0.016, 0.00, 2000, 600};
        case PH_AX: return (BaritonePhonemeSpec){470, 1360, 2360, 3050, 0,0,0,  72, 105, 145, 56,  1, 0, 0, 0.86, 0.016, 0.00, 2000, 600};
        case PH_ER: return (BaritonePhonemeSpec){455, 1290, 1640, 3020, 0,0,0,  70, 100, 120, 90,  1, 0, 0, 0.95, 0.016, 0.00, 1700, 500};

        /* Diphthongs glide continuously from nucleus -> offglide */
        case PH_EY: return (BaritonePhonemeSpec){480, 1780, 2460, 3140, 300, 2080, 2760, 68, 100, 140, 108, 1, 0, 0, 1.00, 0.016, 0.00, 2400, 600};
        case PH_AY: return (BaritonePhonemeSpec){675, 1140, 2380, 3080, 310, 2020, 2720, 75, 100, 145, 114, 1, 0, 0, 1.00, 0.018, 0.00, 2300, 600};
        case PH_OY: return (BaritonePhonemeSpec){535,  850, 2360, 3060, 310, 2000, 2700, 72,  98, 142, 114, 1, 0, 0, 0.99, 0.016, 0.00, 2200, 600};
        case PH_AW: return (BaritonePhonemeSpec){670, 1180, 2360, 3040, 340,  900, 2220, 76, 100, 145, 112, 1, 0, 0, 1.00, 0.018, 0.00, 1900, 600};
        case PH_OW: return (BaritonePhonemeSpec){500,  920, 2340, 3030, 320,  820, 2200, 70,  95, 140, 106, 1, 0, 0, 0.98, 0.016, 0.00, 1800, 600};

        /* Voiced Liquids, Glides & Nasals */
        case PH_L:  return (BaritonePhonemeSpec){360, 1020, 2580, 3060, 0,0,0,  68, 105, 150, 62,  1, 0, 0, 0.84, 0.015, 0.00, 2200, 600};
        case PH_R:  return (BaritonePhonemeSpec){390, 1240, 1580, 3020, 0,0,0,  70, 105, 125, 62,  1, 0, 0, 0.86, 0.015, 0.00, 1650, 500};
        case PH_W:  return (BaritonePhonemeSpec){290,  640, 2180, 3000, 0,0,0,  65,  90, 140, 58,  1, 0, 0, 0.82, 0.015, 0.00, 1400, 500};
        case PH_Y:  return (BaritonePhonemeSpec){270, 2080, 2820, 3160, 0,0,0,  62,  98, 140, 56,  1, 0, 0, 0.84, 0.015, 0.00, 2500, 600};
        case PH_M:  return (BaritonePhonemeSpec){260,  920, 2160, 3000, 0,0,0,  85, 130, 170, 66,  1, 0, 1, 0.76, 0.010, 0.00, 1200, 500};
        case PH_N:  return (BaritonePhonemeSpec){275, 1440, 2460, 3040, 0,0,0,  85, 130, 170, 62,  1, 0, 1, 0.76, 0.010, 0.00, 1500, 500};
        case PH_NG: return (BaritonePhonemeSpec){280, 1860, 2560, 3040, 0,0,0,  90, 140, 175, 68,  1, 0, 1, 0.76, 0.010, 0.00, 1800, 500};

        /* Voiced Fricatives */
        case PH_V:  return (BaritonePhonemeSpec){270, 1080, 2280, 3040, 0,0,0,  80, 120, 160, 62,  1, 0, 0, 0.58, 0.030, 0.16, 2900, 1400};
        case PH_DH: return (BaritonePhonemeSpec){290, 1360, 2420, 3060, 0,0,0,  80, 120, 160, 54,  1, 0, 0, 0.62, 0.030, 0.14, 3200, 1500};
        case PH_Z:  return (BaritonePhonemeSpec){280, 1620, 2560, 3140, 0,0,0,  80, 120, 160, 68,  1, 0, 0, 0.54, 0.030, 0.34, 4350,  950};
        case PH_ZH: return (BaritonePhonemeSpec){290, 1780, 2460, 3100, 0,0,0,  80, 120, 160, 72,  1, 0, 0, 0.54, 0.030, 0.34, 2650,  820};

        /* Unvoiced Fricatives & Aspiration */
        case PH_F:  return (BaritonePhonemeSpec){340, 1140, 2320, 3040, 0,0,0, 110, 150, 190, 68,  0, 0, 0, 0.00, 0.060, 0.24, 3100, 1600};
        case PH_TH: return (BaritonePhonemeSpec){350, 1420, 2460, 3060, 0,0,0, 110, 150, 190, 66,  0, 0, 0, 0.00, 0.060, 0.20, 3600, 1700};
        case PH_S:  return (BaritonePhonemeSpec){340, 1680, 2620, 3180, 0,0,0, 110, 150, 190, 78,  0, 0, 0, 0.00, 0.040, 0.44, 4550,  920};
        case PH_SH: return (BaritonePhonemeSpec){340, 1840, 2480, 3120, 0,0,0, 110, 150, 190, 82,  0, 0, 0, 0.00, 0.050, 0.42, 2650,  780};
        case PH_HH: return (BaritonePhonemeSpec){480, 1450, 2420, 3060, 0,0,0, 130, 160, 200, 56,  0, 0, 0, 0.00, 0.280, 0.10, 1900, 1200};

        /* Voiced Plosives & Affricate (brief voice-bar murmur + crisp locus burst) */
        case PH_B:  return (BaritonePhonemeSpec){220,  880, 2180, 3000, 0,0,0,  75, 115, 155, 52,  1, 1, 0, 0.34, 0.020, 0.22,  950,  700};
        case PH_D:  return (BaritonePhonemeSpec){230, 1640, 2560, 3080, 0,0,0,  75, 115, 155, 50,  1, 1, 0, 0.34, 0.020, 0.26, 3300, 1100};
        case PH_G:  return (BaritonePhonemeSpec){230, 1860, 2320, 3040, 0,0,0,  75, 115, 155, 54,  1, 1, 0, 0.34, 0.020, 0.26, 1950,  850};
        case PH_JH: return (BaritonePhonemeSpec){260, 1820, 2520, 3100, 0,0,0,  80, 120, 160, 68,  1, 1, 0, 0.42, 0.030, 0.36, 2750,  850};

        /* Unvoiced Plosives & Affricate (silent stop closure + VOT burst + brief aspiration) */
        case PH_P:  return (BaritonePhonemeSpec){320,  900, 2200, 3000, 0,0,0, 100, 140, 180, 56,  0, 1, 0, 0.00, 0.110, 0.30, 1050,  800};
        case PH_T:  return (BaritonePhonemeSpec){330, 1720, 2640, 3140, 0,0,0, 100, 140, 180, 54,  0, 1, 0, 0.00, 0.120, 0.38, 3650, 1150};
        case PH_K:  return (BaritonePhonemeSpec){330, 1880, 2360, 3060, 0,0,0, 100, 140, 180, 58,  0, 1, 0, 0.00, 0.120, 0.36, 2050,  900};
        case PH_CH: return (BaritonePhonemeSpec){330, 1840, 2520, 3120, 0,0,0, 105, 145, 185, 76,  0, 1, 0, 0.00, 0.100, 0.44, 2750,  820};

        case PH_SIL:
        default:    return (BaritonePhonemeSpec){0, 0, 0, 0, 0,0,0, 80, 110, 150, 54, 0, 0, 0, 0.00, 0.000, 0.00, 1500, 600};
    }
}

typedef struct {
    uint8_t id;
    uint8_t stressed;
    uint8_t word_boundary;
    uint8_t clause_type; /* 0=none, 1=comma, 2=period/decl, 3=question, 4=exclaim */
    int16_t pause_ms;
} PhonemeToken;

static int is_ascii_alpha(char c) {
    return (c >= 'a' && c <= 'z') || (c >= 'A' && c <= 'Z');
}

static char to_lower_ascii(char c) {
    return (c >= 'A' && c <= 'Z') ? (char)(c + 32) : c;
}

static int is_vowel_letter(char c) {
    return (c == 'a' || c == 'e' || c == 'i' || c == 'o' || c == 'u' || c == 'y');
}

/* Pre-expand digits and common technical cockpit abbreviations into clean words */
static size_t normalize_tts_text(const char* src, char* dst, size_t cap) {
    if (!src || !dst || cap < 8) return 0;
    static const char* digit_words[10] = {
        " zero ", " one ", " two ", " three ", " four ",
        " five ", " six ", " seven ", " eight ", " nine "
    };
    size_t w = 0;
    size_t n = strlen(src);
    if (n > 560) n = 560;
    for (size_t i = 0; i < n && w + 12 < cap; ++i) {
        unsigned char uc = (unsigned char)src[i];
        if (uc >= '0' && uc <= '9') {
            const char* dw = digit_words[uc - '0'];
            for (size_t k = 0; dw[k] && w + 2 < cap; ++k) dst[w++] = dw[k];
        } else if (uc == '%') {
            const char* pw = " percent ";
            for (size_t k = 0; pw[k] && w + 2 < cap; ++k) dst[w++] = pw[k];
        } else if (uc == '/' || uc == '_' || uc == '-' || uc == '+') {
            dst[w++] = ' ';
        } else if (uc < 128) {
            /* Expand standalone "Hz" / "dB" / "RPM" / "TTS" / "OS" */
            char c0 = to_lower_ascii((char)uc);
            char c1 = (i + 1 < n) ? to_lower_ascii(src[i + 1]) : 0;
            char c2 = (i + 2 < n) ? to_lower_ascii(src[i + 2]) : 0;
            char prev = (i > 0) ? to_lower_ascii(src[i - 1]) : ' ';
            char next2 = (i + 2 < n) ? to_lower_ascii(src[i + 2]) : ' ';
            char next3 = (i + 3 < n) ? to_lower_ascii(src[i + 3]) : ' ';
            if (!is_ascii_alpha(prev) && c0 == 'h' && c1 == 'z' && !is_ascii_alpha(next2)) {
                const char* hw = " hertz ";
                for (size_t k = 0; hw[k] && w + 2 < cap; ++k) dst[w++] = hw[k];
                i += 1;
            } else if (!is_ascii_alpha(prev) && c0 == 'r' && c1 == 'p' && c2 == 'm' && !is_ascii_alpha(next3)) {
                const char* rw = " are pee em ";
                for (size_t k = 0; rw[k] && w + 2 < cap; ++k) dst[w++] = rw[k];
                i += 2;
            } else if (!is_ascii_alpha(prev) && c0 == 't' && c1 == 't' && c2 == 's' && !is_ascii_alpha(next3)) {
                const char* tw = " tee tee ess ";
                for (size_t k = 0; tw[k] && w + 2 < cap; ++k) dst[w++] = tw[k];
                i += 2;
            } else {
                dst[w++] = (char)uc;
            }
        }
    }
    dst[w] = '\0';
    return w;
}

static int word_starts_voiced_th(const char* w, size_t wlen) {
    if (wlen == 3 && memcmp(w, "the", 3) == 0) return 1;
    if (wlen == 4 && (memcmp(w, "this", 4) == 0 || memcmp(w, "that", 4) == 0 ||
                      memcmp(w, "them", 4) == 0 || memcmp(w, "then", 4) == 0 ||
                      memcmp(w, "they", 4) == 0 || memcmp(w, "than", 4) == 0 ||
                      memcmp(w, "thus", 4) == 0)) return 1;
    if (wlen == 5 && (memcmp(w, "there", 5) == 0 || memcmp(w, "these", 5) == 0 ||
                      memcmp(w, "those", 5) == 0 || memcmp(w, "their", 5) == 0)) return 1;
    return 0;
}

static size_t tokenize_english_baritone(const char* norm, PhonemeToken* out, size_t max_tok) {
    size_t count = 0;
    size_t i = 0;
    size_t n = strlen(norm);

    while (i < n && count + 6 < max_tok) {
        char c = norm[i];
        if (c == ' ' || c == '\t' || c == '\n' || c == '\r') {
            if (count > 0 && out[count - 1].id != PH_SIL) {
                out[count++] = (PhonemeToken){PH_SIL, 0, 1, 0, 34};
            }
            ++i;
            continue;
        }
        if (c == ',' || c == ';' || c == ':') {
            out[count++] = (PhonemeToken){PH_SIL, 0, 1, 1, (c == ',') ? 135 : 165};
            ++i;
            continue;
        }
        if (c == '.' || c == '?' || c == '!') {
            uint8_t ctype = (c == '?') ? 3 : ((c == '!') ? 4 : 2);
            out[count++] = (PhonemeToken){PH_SIL, 0, 1, ctype, 230};
            ++i;
            continue;
        }
        if (!is_ascii_alpha(c)) {
            ++i;
            continue;
        }

        /* Extract lowercase word [0..wlen) */
        char word[48];
        size_t wlen = 0;
        while (i < n && is_ascii_alpha(norm[i])) {
            if (wlen + 1 < sizeof(word)) {
                word[wlen++] = to_lower_ascii(norm[i]);
            }
            ++i;
        }
        word[wlen] = '\0';
        if (wlen == 0) continue;

        /* Exact irregular high-frequency cockpit/console words */
        if (strcmp(word, "senvia") == 0) {
            out[count++] = (PhonemeToken){PH_S,  0, 0, 0, 0};
            out[count++] = (PhonemeToken){PH_EH, 1, 0, 0, 0};
            out[count++] = (PhonemeToken){PH_N,  0, 0, 0, 0};
            out[count++] = (PhonemeToken){PH_V,  0, 0, 0, 0};
            out[count++] = (PhonemeToken){PH_IY, 0, 0, 0, 0};
            out[count++] = (PhonemeToken){PH_AX, 0, 0, 0, 0};
            continue;
        }
        if (strcmp(word, "sentia") == 0) {
            out[count++] = (PhonemeToken){PH_S,  0, 0, 0, 0};
            out[count++] = (PhonemeToken){PH_EH, 1, 0, 0, 0};
            out[count++] = (PhonemeToken){PH_N,  0, 0, 0, 0};
            out[count++] = (PhonemeToken){PH_T,  0, 0, 0, 0};
            out[count++] = (PhonemeToken){PH_IY, 0, 0, 0, 0};
            out[count++] = (PhonemeToken){PH_AX, 0, 0, 0, 0};
            continue;
        }
        if (strcmp(word, "ready") == 0) {
            out[count++] = (PhonemeToken){PH_R,  0, 0, 0, 0};
            out[count++] = (PhonemeToken){PH_EH, 1, 0, 0, 0};
            out[count++] = (PhonemeToken){PH_D,  0, 0, 0, 0};
            out[count++] = (PhonemeToken){PH_IY, 0, 0, 0, 0};
            continue;
        }
        if (strcmp(word, "all") == 0) {
            out[count++] = (PhonemeToken){PH_AO, 1, 0, 0, 0};
            out[count++] = (PhonemeToken){PH_L,  0, 0, 0, 0};
            continue;
        }
        if (strcmp(word, "are") == 0) {
            out[count++] = (PhonemeToken){PH_AA, 0, 0, 0, 0};
            out[count++] = (PhonemeToken){PH_R,  0, 0, 0, 0};
            continue;
        }
        if (strcmp(word, "one") == 0) {
            out[count++] = (PhonemeToken){PH_W,  0, 0, 0, 0};
            out[count++] = (PhonemeToken){PH_AH, 1, 0, 0, 0};
            out[count++] = (PhonemeToken){PH_N,  0, 0, 0, 0};
            continue;
        }
        if (strcmp(word, "two") == 0 || strcmp(word, "to") == 0) {
            out[count++] = (PhonemeToken){PH_T,  0, 0, 0, 0};
            out[count++] = (PhonemeToken){PH_UW, (uint8_t)(wlen == 3), 0, 0, 0};
            continue;
        }
        if (strcmp(word, "of") == 0) {
            out[count++] = (PhonemeToken){PH_AH, 0, 0, 0, 0};
            out[count++] = (PhonemeToken){PH_V,  0, 0, 0, 0};
            continue;
        }
        if (strcmp(word, "you") == 0) {
            out[count++] = (PhonemeToken){PH_Y,  0, 0, 0, 0};
            out[count++] = (PhonemeToken){PH_UW, 0, 0, 0, 0};
            continue;
        }

        /* Detect magic silent trailing 'e' (VCe pattern, e.g., console, mode, online, gate, tone) */
        int magic_silent_e = 0;
        if (wlen >= 4 && word[wlen - 1] == 'e' && !is_vowel_letter(word[wlen - 2]) &&
            is_vowel_letter(word[wlen - 3]) && !(word[wlen - 2] == 'l' && !is_vowel_letter(word[wlen - 3]))) {
            if (strcmp(word, "the") != 0 && strcmp(word, "have") != 0 && strcmp(word, "give") != 0 &&
                strcmp(word, "done") != 0 && strcmp(word, "some") != 0 && strcmp(word, "come") != 0) {
                magic_silent_e = 1;
            }
        }
        size_t eff_len = (magic_silent_e && wlen > 2) ? (wlen - 1) : wlen;
        int stressed_assigned = (wlen <= 2) ? 1 : 0; /* Short function words stay unstressed */

        for (size_t k = 0; k < eff_len && count + 4 < max_tok; ) {
            char c0 = word[k];
            char c1 = (k + 1 < wlen) ? word[k + 1] : 0;
            char c2 = (k + 2 < wlen) ? word[k + 2] : 0;
            char c3 = (k + 3 < wlen) ? word[k + 3] : 0;

            /* 4-letter suffixes: -tion / -sion */
            if ((c0 == 't' || c0 == 's') && c1 == 'i' && c2 == 'o' && c3 == 'n') {
                out[count++] = (PhonemeToken){(c0 == 's' && k > 0 && is_vowel_letter(word[k - 1])) ? PH_ZH : PH_SH, 0, 0, 0, 0};
                out[count++] = (PhonemeToken){PH_AX, 0, 0, 0, 0};
                out[count++] = (PhonemeToken){PH_N,  0, 0, 0, 0};
                k += 4;
                continue;
            }
            /* 3-letter trigraphs: -igh, -tch, -dge */
            if (c0 == 'i' && c1 == 'g' && c2 == 'h') {
                uint8_t st = (uint8_t)(!stressed_assigned); stressed_assigned = 1;
                out[count++] = (PhonemeToken){PH_AY, st, 0, 0, 0};
                k += 3;
                continue;
            }
            if (c0 == 't' && c1 == 'c' && c2 == 'h') {
                out[count++] = (PhonemeToken){PH_CH, 0, 0, 0, 0};
                k += 3;
                continue;
            }
            if (c0 == 'd' && c1 == 'g' && c2 == 'e') {
                out[count++] = (PhonemeToken){PH_JH, 0, 0, 0, 0};
                k += 3;
                continue;
            }

            /* 2-letter consonant digraphs */
            if (c0 == 't' && c1 == 'h') {
                int voiced_th = (k == 0 && word_starts_voiced_th(word, wlen)) ||
                                (k > 0 && k + 2 < wlen && is_vowel_letter(c2)) ||
                                (strcmp(word, "with") == 0);
                out[count++] = (PhonemeToken){voiced_th ? PH_DH : PH_TH, 0, 0, 0, 0};
                k += 2;
                continue;
            }
            if (c0 == 's' && c1 == 'h') { out[count++] = (PhonemeToken){PH_SH, 0, 0, 0, 0}; k += 2; continue; }
            if (c0 == 'c' && c1 == 'h') { out[count++] = (PhonemeToken){PH_CH, 0, 0, 0, 0}; k += 2; continue; }
            if (c0 == 'p' && c1 == 'h') { out[count++] = (PhonemeToken){PH_F,  0, 0, 0, 0}; k += 2; continue; }
            if (c0 == 'w' && c1 == 'h') { out[count++] = (PhonemeToken){PH_W,  0, 0, 0, 0}; k += 2; continue; }
            if (c0 == 'c' && c1 == 'k') { out[count++] = (PhonemeToken){PH_K,  0, 0, 0, 0}; k += 2; continue; }
            if (c0 == 'n' && c1 == 'g') { out[count++] = (PhonemeToken){PH_NG, 0, 0, 0, 0}; k += 2; continue; }
            if (c0 == 'n' && c1 == 'k') {
                out[count++] = (PhonemeToken){PH_NG, 0, 0, 0, 0};
                out[count++] = (PhonemeToken){PH_K,  0, 0, 0, 0};
                k += 2;
                continue;
            }
            if (c0 == 'q' && c1 == 'u') {
                out[count++] = (PhonemeToken){PH_K, 0, 0, 0, 0};
                out[count++] = (PhonemeToken){PH_W, 0, 0, 0, 0};
                k += 2;
                continue;
            }

            /* 2-letter vowel & r-colored digraphs */
            if (c0 == 'e' && (c1 == 'e' || c1 == 'a')) {
                uint8_t st = (uint8_t)(!stressed_assigned); stressed_assigned = 1;
                out[count++] = (PhonemeToken){PH_IY, st, 0, 0, 0};
                k += 2;
                continue;
            }
            if (c0 == 'o' && c1 == 'o') {
                uint8_t st = (uint8_t)(!stressed_assigned); stressed_assigned = 1;
                int short_oo = (strcmp(word, "good") == 0 || strcmp(word, "book") == 0 || strcmp(word, "look") == 0);
                out[count++] = (PhonemeToken){short_oo ? PH_UH : PH_UW, st, 0, 0, 0};
                k += 2;
                continue;
            }
            if (c0 == 'a' && (c1 == 'i' || c1 == 'y')) {
                uint8_t st = (uint8_t)(!stressed_assigned); stressed_assigned = 1;
                out[count++] = (PhonemeToken){PH_EY, st, 0, 0, 0};
                k += 2;
                continue;
            }
            if (c0 == 'o' && (c1 == 'a' || c1 == 'w')) {
                uint8_t st = (uint8_t)(!stressed_assigned); stressed_assigned = 1;
                int is_aw = (c1 == 'w' && (strcmp(word, "now") == 0 || strcmp(word, "how") == 0 ||
                                           strcmp(word, "down") == 0 || strcmp(word, "power") == 0));
                out[count++] = (PhonemeToken){is_aw ? PH_AW : PH_OW, st, 0, 0, 0};
                k += 2;
                continue;
            }
            if (c0 == 'o' && c1 == 'u') {
                uint8_t st = (uint8_t)(!stressed_assigned); stressed_assigned = 1;
                out[count++] = (PhonemeToken){PH_AW, st, 0, 0, 0};
                k += 2;
                continue;
            }
            if (c0 == 'o' && (c1 == 'i' || c1 == 'y')) {
                uint8_t st = (uint8_t)(!stressed_assigned); stressed_assigned = 1;
                out[count++] = (PhonemeToken){PH_OY, st, 0, 0, 0};
                k += 2;
                continue;
            }
            if (c0 == 'a' && (c1 == 'u' || c1 == 'w')) {
                uint8_t st = (uint8_t)(!stressed_assigned); stressed_assigned = 1;
                out[count++] = (PhonemeToken){PH_AO, st, 0, 0, 0};
                k += 2;
                continue;
            }
            if (c0 == 'a' && c1 == 'r' && !is_vowel_letter(c2)) {
                uint8_t st = (uint8_t)(!stressed_assigned); stressed_assigned = 1;
                out[count++] = (PhonemeToken){PH_AA, st, 0, 0, 0};
                out[count++] = (PhonemeToken){PH_R,  0,  0, 0, 0};
                k += 2;
                continue;
            }
            if (c0 == 'o' && c1 == 'r' && !is_vowel_letter(c2)) {
                uint8_t st = (uint8_t)(!stressed_assigned); stressed_assigned = 1;
                out[count++] = (PhonemeToken){PH_AO, st, 0, 0, 0};
                out[count++] = (PhonemeToken){PH_R,  0,  0, 0, 0};
                k += 2;
                continue;
            }
            if ((c0 == 'e' || c0 == 'i' || c0 == 'u') && c1 == 'r' && !is_vowel_letter(c2)) {
                uint8_t st = (uint8_t)(!stressed_assigned); stressed_assigned = 1;
                out[count++] = (PhonemeToken){PH_ER, st, 0, 0, 0};
                k += 2;
                continue;
            }

            /* Geminate double consonants (ll, ss, tt, nn, mm, pp, rr, dd, ff) -> single phoneme */
            if (!is_vowel_letter(c0) && c0 == c1 && c0 != 'c' && c0 != 'g') {
                k += 1;
                c1 = (k + 1 < wlen) ? word[k + 1] : 0;
            }

            /* Single-letter context-sensitive rules */
            int in_magic_slot = (magic_silent_e && k + 2 == wlen - 1);
            if (is_vowel_letter(c0)) {
                uint8_t st = (uint8_t)(!stressed_assigned);
                if (c0 != 'y' || k > 0) stressed_assigned = 1;
                BaritonePhonemeId vid = PH_AX;
                if (c0 == 'a') {
                    vid = in_magic_slot ? PH_EY : ((k + 1 == wlen && wlen > 2) ? PH_AX : PH_AE);
                } else if (c0 == 'e') {
                    if (k == wlen - 1 && wlen <= 3) vid = (strcmp(word, "the") == 0) ? PH_AX : PH_IY;
                    else vid = in_magic_slot ? PH_IY : PH_EH;
                } else if (c0 == 'i') {
                    vid = in_magic_slot ? PH_AY : PH_IH;
                } else if (c0 == 'o') {
                    vid = (in_magic_slot || k == wlen - 1) ? PH_OW : PH_AA;
                } else if (c0 == 'u') {
                    vid = in_magic_slot ? PH_UW : PH_AH;
                } else if (c0 == 'y') {
                    vid = (k == 0) ? PH_Y : ((wlen <= 3) ? PH_AY : PH_IY);
                }
                out[count++] = (PhonemeToken){(uint8_t)vid, st, 0, 0, 0};
            } else {
                switch (c0) {
                    case 'b': out[count++] = (PhonemeToken){PH_B, 0, 0, 0, 0}; break;
                    case 'c': out[count++] = (PhonemeToken){(c1 == 'e' || c1 == 'i' || c1 == 'y') ? PH_S : PH_K, 0, 0, 0, 0}; break;
                    case 'd': out[count++] = (PhonemeToken){PH_D, 0, 0, 0, 0}; break;
                    case 'f': out[count++] = (PhonemeToken){PH_F, 0, 0, 0, 0}; break;
                    case 'g': out[count++] = (PhonemeToken){(c1 == 'e' || c1 == 'i' || c1 == 'y') ? PH_JH : PH_G, 0, 0, 0, 0}; break;
                    case 'h': out[count++] = (PhonemeToken){PH_HH, 0, 0, 0, 0}; break;
                    case 'j': out[count++] = (PhonemeToken){PH_JH, 0, 0, 0, 0}; break;
                    case 'k':
                        if (!(k == 0 && c1 == 'n')) out[count++] = (PhonemeToken){PH_K, 0, 0, 0, 0};
                        break;
                    case 'l': out[count++] = (PhonemeToken){PH_L, 0, 0, 0, 0}; break;
                    case 'm': out[count++] = (PhonemeToken){PH_M, 0, 0, 0, 0}; break;
                    case 'n': out[count++] = (PhonemeToken){PH_N, 0, 0, 0, 0}; break;
                    case 'p': out[count++] = (PhonemeToken){PH_P, 0, 0, 0, 0}; break;
                    case 'q': out[count++] = (PhonemeToken){PH_K, 0, 0, 0, 0}; break;
                    case 'r': out[count++] = (PhonemeToken){PH_R, 0, 0, 0, 0}; break;
                    case 's':
                        /* Intervocalic or word-final voiced 's' after voiced consonant/vowel */
                        if (k == wlen - 1 && k > 1 && (word[k - 1] == 'e' || word[k - 1] == 'n' ||
                            word[k - 1] == 'm' || word[k - 1] == 'l' || word[k - 1] == 'r' || word[k - 1] == 'd')) {
                            out[count++] = (PhonemeToken){PH_Z, 0, 0, 0, 0};
                        } else {
                            out[count++] = (PhonemeToken){PH_S, 0, 0, 0, 0};
                        }
                        break;
                    case 't': out[count++] = (PhonemeToken){PH_T, 0, 0, 0, 0}; break;
                    case 'v': out[count++] = (PhonemeToken){PH_V, 0, 0, 0, 0}; break;
                    case 'w': out[count++] = (PhonemeToken){PH_W, 0, 0, 0, 0}; break;
                    case 'x':
                        out[count++] = (PhonemeToken){PH_K, 0, 0, 0, 0};
                        out[count++] = (PhonemeToken){PH_S, 0, 0, 0, 0};
                        break;
                    case 'z': out[count++] = (PhonemeToken){PH_Z, 0, 0, 0, 0}; break;
                    default: break;
                }
            }
            k += 1;
        }
    }
    return count;
}

/* Liljencrants-Fant (LF) Asymmetric Male Glottal Flow Derivative Pulse
 * Open quotient Oq ~ 0.53, peak skew ~ 0.37, crisp return phase in [0.53, 0.62]
 * yielding warm chest fundamental + crisp 2.8-3.4 kHz diction harmonics without buzz. */
static double baritone_lf_glottal_pulse(double phase) {
    if (phase < 0.37) {
        double u = phase / 0.37;
        return sin(0.5 * M_PI * u) * (0.65 + 0.35 * u);
    } else if (phase < 0.53) {
        double u = (phase - 0.37) / 0.16;
        return cos(0.5 * M_PI * u) - 1.38 * u * u;
    } else if (phase < 0.63) {
        double u = (phase - 0.53) / 0.10;
        return -0.38 * exp(-3.4 * u);
    }
    return 0.0;
}

size_t senvia_tts_synth_raw(
    const char* text,
    float pitch_hz,
    float speed,
    float cyan_clinical,
    float gold_warmth,
    float rust_urgency,
    int16_t* out_pcm,
    size_t max_samples
) {
    if (!text || !out_pcm || max_samples == 0) return 0;
    const double sr = 48000.0;

    /* Default Male Console Baritone fundamental = 102.0 Hz when pitch_hz <= 55.0f */
    double base_pitch = (pitch_hz > 55.0f) ? (double)pitch_hz : 102.0;
    if (base_pitch > 220.0) base_pitch = 220.0;
    double spd = (speed > 0.25f) ? (double)speed : 1.0;
    if (spd > 2.2) spd = 2.2;

    if (rust_urgency > 0.45f) {
        base_pitch *= (1.0 + 0.10 * (double)rust_urgency);
        spd *= (1.0 + 0.14 * (double)rust_urgency);
    } else if (cyan_clinical > 0.55f) {
        base_pitch *= 0.96;
    }

    /* Longer male vocal tract scale: gold_warmth deepens chest slightly, cyan_clinical crisps diction */
    double tract_scale = 0.985 - 0.045 * (double)gold_warmth + 0.025 * (double)cyan_clinical;
    if (tract_scale < 0.88) tract_scale = 0.88;
    if (tract_scale > 1.06) tract_scale = 1.06;

    double q_scale = 1.05 + 0.25 * (double)cyan_clinical;

    char norm_buf[1024];
    normalize_tts_text(text, norm_buf, sizeof(norm_buf));

    PhonemeToken tokens[512];
    size_t n_tok = tokenize_english_baritone(norm_buf, tokens, 512);
    if (n_tok == 0) return 0;

    /* Pre-scan clause boundaries so each phrase gets a natural baritone declarative/question cadence */
    uint8_t clause_end_type[512];
    float clause_pos_frac[512];
    size_t c_start = 0;
    for (size_t i = 0; i < n_tok; ++i) {
        int is_end = (tokens[i].id == PH_SIL && tokens[i].clause_type > 0) || (i + 1 == n_tok);
        if (is_end) {
            uint8_t ctype = (tokens[i].id == PH_SIL && tokens[i].clause_type > 0) ? tokens[i].clause_type : 2;
            size_t span = (i >= c_start) ? (i - c_start + 1) : 1;
            for (size_t j = c_start; j <= i; ++j) {
                clause_end_type[j] = ctype;
                clause_pos_frac[j] = (span > 1) ? ((float)(j - c_start) / (float)(span - 1)) : 0.5f;
            }
            c_start = i + 1;
        }
    }

    /* Cascade Vocal Tract Resonators (F1 -> F2 -> F3 -> F4 -> F5) + Chest + Nasal + Parallel Fricative */
    FormantFilter r1 = {480.0,  72.0 / q_scale, 0.0, 0.0};
    FormantFilter r2 = {1380.0, 102.0 / q_scale, 0.0, 0.0};
    FormantFilter r3 = {2380.0, 142.0 / q_scale, 0.0, 0.0};
    FormantFilter r4 = {3060.0, 175.0 / q_scale, 0.0, 0.0};
    FormantFilter r5 = {3860.0, 240.0, 0.0, 0.0};
    FormantFilter r_chest = {118.0, 78.0, 0.0, 0.0};
    FormantFilter r_nasal = {255.0, 88.0, 0.0, 0.0};
    FormantFilter r_fric  = {3200.0, 950.0, 0.0, 0.0};
    FormantFilter r_pres  = {2050.0, 850.0, 0.0, 0.0}; /* Console mid-forward presence */

    /* 1.58 ms (76 samples @ 48 kHz) studio-console bezel early-reflection delay line */
    double comb_ring[96];
    memset(comb_ring, 0, sizeof(comb_ring));
    size_t comb_idx = 0;
    const size_t comb_delay = 76;

    /* Smooth co-articulated state variables */
    double cur_f1 = 480.0, cur_f2 = 1380.0, cur_f3 = 2380.0, cur_f4 = 3060.0;
    double cur_pitch = base_pitch;
    double cur_vamp = 0.0;
    double cur_asp = 0.0;
    double cur_nasal_mix = 0.0;
    double phase = 0.0;
    double jitter_lp = 0.0;
    double hpf_x1 = 0.0, hpf_y1 = 0.0;
    double lpf_y1 = 0.0;
    uint32_t prng = 0x9E3779B9u;

    /* 11.5 ms formant co-articulation glide & 4.5 ms voicing envelope smoothing */
    const double glide_alpha = 1.0 - exp(-1.0 / (0.0115 * sr));
    const double env_alpha   = 1.0 - exp(-1.0 / (0.0045 * sr));
    const double pitch_alpha = 1.0 - exp(-1.0 / (0.0220 * sr));
    /* 130 Hz 1st-order high-pass filter coefficient @ 48 kHz */
    const double hpf_r = exp(-2.0 * M_PI * 130.0 / sr);
    /* 4.9 kHz smooth studio console low-pass coefficient @ 48 kHz */
    const double lpf_a = 1.0 - exp(-2.0 * M_PI * 4900.0 / sr);

    size_t written = 0;

    for (size_t ti = 0; ti < n_tok && written < max_samples; ++ti) {
        PhonemeToken tok = tokens[ti];
        if (tok.id == PH_SIL) {
            int p_ms = (tok.pause_ms > 0) ? (int)tok.pause_ms : 45;
            size_t sil_samples = (size_t)(((double)p_ms / 1000.0 / spd) * sr);
            if (sil_samples < 96) sil_samples = 96;
            for (size_t s = 0; s < sil_samples && written < max_samples; ++s) {
                cur_vamp += (0.0 - cur_vamp) * env_alpha;
                cur_asp  += (0.0 - cur_asp) * env_alpha;
                /* Let vocal tract & console reflection decay smoothly into the pause instead of hard-clicking */
                double exc = baritone_lf_glottal_pulse(phase) * cur_vamp;
                phase += cur_pitch / sr;
                if (phase >= 1.0) phase -= 1.0;

                double v = formant_step(&r1, exc, sr);
                v = formant_step(&r2, v, sr);
                v = formant_step(&r3, v, sr);
                v = formant_step(&r4, v, sr);
                v = formant_step(&r5, v, sr);

                double delayed = comb_ring[comb_idx];
                comb_ring[comb_idx] = v;
                comb_idx = (comb_idx + 1) % comb_delay;
                double cab = v + 0.15 * delayed;

                double hp = hpf_r * (hpf_y1 + cab - hpf_x1);
                hpf_x1 = cab;
                hpf_y1 = hp;
                lpf_y1 += lpf_a * (hp - lpf_y1);

                double out_f = lpf_y1 * 14500.0;
                if (out_f > 32600.0) out_f = 32600.0;
                if (out_f < -32600.0) out_f = -32600.0;
                out_pcm[written++] = (int16_t)out_f;
            }
            continue;
        }

        BaritonePhonemeSpec sp = get_baritone_spec((BaritonePhonemeId)tok.id);
        double dur_scale = tok.stressed ? 1.16 : 0.96;
        /* Pre-pausal lengthening before comma/period just like composed human speech */
        if (ti + 1 < n_tok && tokens[ti + 1].id == PH_SIL && tokens[ti + 1].clause_type >= 1) {
            dur_scale *= 1.22;
        }
        size_t ph_samples = (size_t)(((double)sp.dur_ms * dur_scale / 1000.0 / spd) * sr);
        if (ph_samples < 120) ph_samples = 120;

        /* Prosody target for this phoneme: calm, poised baritone declination + crisp final cadence */
        double cpos = (double)clause_pos_frac[ti];
        uint8_t ctype = clause_end_type[ti];
        double contour = 1.0;
        if (cpos < 0.16) {
            contour += 0.035 * (cpos / 0.16); /* Polite initial console onset */
        } else {
            contour += 0.035 - 0.085 * ((cpos - 0.16) / 0.84); /* Composed declination */
        }
        if (tok.stressed) {
            contour += 0.052; /* Crisp stressed-syllable prominence */
        }
        if (cpos > 0.74) {
            double tail = (cpos - 0.74) / 0.26;
            if (ctype == 3) {
                contour += 0.135 * tail; /* Question lift */
            } else if (ctype == 1) {
                contour -= 0.025 * tail; /* Comma continuation */
            } else {
                contour -= 0.095 * tail; /* Authoritative baritone declarative fall */
            }
        }
        double target_pitch = base_pitch * contour;

        r1.bw = sp.bw1 / q_scale;
        r2.bw = sp.bw2 / q_scale;
        r3.bw = sp.bw3 / q_scale;
        r_fric.freq = sp.fric_fc;
        r_fric.bw   = sp.fric_bw;

        int next_voiced = (ti + 1 < n_tok && tokens[ti + 1].id != PH_SIL)
            ? get_baritone_spec((BaritonePhonemeId)tokens[ti + 1].id).voiced : 0;

        for (size_t s = 0; s < ph_samples && written < max_samples; ++s) {
            double frac = (double)s / (double)ph_samples;

            /* Diphthong trajectory interpolation across [0.20 .. 0.88] of phoneme duration */
            double tf1 = sp.f1;
            double tf2 = sp.f2;
            double tf3 = sp.f3;
            if (sp.end_f1 > 1.0) {
                double g = (frac < 0.20) ? 0.0 : ((frac > 0.88) ? 1.0 : ((frac - 0.20) / 0.68));
                tf1 = sp.f1 + (sp.end_f1 - sp.f1) * g;
                tf2 = sp.f2 + (sp.end_f2 - sp.f2) * g;
                tf3 = sp.f3 + (sp.end_f3 - sp.f3) * g;
            }
            tf1 *= tract_scale;
            tf2 *= tract_scale;
            tf3 *= tract_scale;
            double tf4 = sp.f4 * tract_scale;

            cur_f1 += (tf1 - cur_f1) * glide_alpha;
            cur_f2 += (tf2 - cur_f2) * glide_alpha;
            cur_f3 += (tf3 - cur_f3) * glide_alpha;
            cur_f4 += (tf4 - cur_f4) * glide_alpha;
            r1.freq = cur_f1;
            r2.freq = cur_f2;
            r3.freq = cur_f3;
            r4.freq = cur_f4;

            /* Plosive stop closure vs burst release envelope */
            double target_vamp = sp.voiced ? sp.voice_amp : 0.0;
            double target_asp  = sp.asp_amp;
            double fric_env    = sp.fric_amp;

            if (sp.is_plosive) {
                if (frac < 0.52) {
                    /* Stop closure: silent for P/T/K, low voice-bar murmur for B/D/G */
                    target_vamp = sp.voiced ? 0.20 : 0.0;
                    target_asp  = 0.0;
                    fric_env    = 0.0;
                } else if (frac < 0.78) {
                    /* Crisp 12-16 ms locus burst release */
                    double b_u = (frac - 0.52) / 0.26;
                    fric_env = sp.fric_amp * (1.35 - 0.75 * b_u);
                    target_asp = sp.asp_amp;
                } else {
                    /* Brief VOT aspiration transition into following vowel */
                    fric_env = (tok.id == PH_CH || tok.id == PH_JH) ? (sp.fric_amp * 0.85) : (sp.fric_amp * 0.18);
                }
            } else {
                /* Smooth onset/offset for fricatives, while voiced sonorants stay continuous! */
                if (!sp.voiced) {
                    if (frac < 0.14) fric_env *= (frac / 0.14);
                    else if (frac > 0.86) fric_env *= ((1.0 - frac) / 0.14);
                } else if (!next_voiced && frac > 0.90) {
                    target_vamp *= (0.35 + 0.65 * ((1.0 - frac) / 0.10));
                }
            }

            cur_vamp += (target_vamp - cur_vamp) * env_alpha;
            cur_asp  += (target_asp - cur_asp) * env_alpha;
            cur_nasal_mix += ((sp.is_nasal ? 0.34 : 0.0) - cur_nasal_mix) * env_alpha;
            cur_pitch += (target_pitch - cur_pitch) * pitch_alpha;

            /* Natural organic micro-jitter (+/- 0.22%) via LCG — zero warbly vibrato */
            prng = prng * 1664525u + 1013904223u;
            double white = ((double)(prng & 0xFFFFu) / 32768.0) - 1.0;
            jitter_lp += 0.004 * (white - jitter_lp);
            double inst_pitch = cur_pitch * (1.0 + 0.0022 * jitter_lp);

            phase += inst_pitch / sr;
            if (phase >= 1.0) phase -= 1.0;

            double glot = baritone_lf_glottal_pulse(phase) * cur_vamp;
            /* Modulate aspiration slightly by glottal open phase for natural breath coupling */
            double open_mod = (phase < 0.55) ? 1.15 : 0.65;
            double tract_in = glot + white * cur_asp * open_mod;

            /* Cascade Male Vocal Tract: F1 -> F2 -> F3 -> F4 -> F5 */
            double casc = formant_step(&r1, tract_in, sr);
            casc = formant_step(&r2, casc, sr);
            casc = formant_step(&r3, casc, sr);
            casc = formant_step(&r4, casc, sr);
            casc = formant_step(&r5, casc, sr);

            /* Sub-glottal male chest body + nasal murmur branch + parallel consonant fricative */
            double chest = formant_step(&r_chest, glot, sr) * (0.24 + 0.10 * (double)gold_warmth);
            double nasal = formant_step(&r_nasal, glot, sr) * cur_nasal_mix;
            double fric  = formant_step(&r_fric, white * fric_env, sr);

            double raw_voice = (1.0 - 0.40 * cur_nasal_mix) * casc + chest + nasal + 0.88 * fric;

            /* Console Studio Modulator Housing: mid-forward 2 kHz presence + 1.58 ms bezel comb */
            double pres = formant_step(&r_pres, raw_voice, sr) * (0.20 + 0.12 * (double)cyan_clinical);
            double pre_cab = raw_voice + pres;
            double delayed = comb_ring[comb_idx];
            comb_ring[comb_idx] = pre_cab;
            comb_idx = (comb_idx + 1) % comb_delay;
            double cab = pre_cab + 0.155 * delayed;

            /* 130 Hz tight chest HPF + 4.9 kHz smooth studio LPF + gentle console soft-clipper */
            double hp = hpf_r * (hpf_y1 + cab - hpf_x1);
            hpf_x1 = cab;
            hpf_y1 = hp;
            lpf_y1 += lpf_a * (hp - lpf_y1);

            double drive = lpf_y1 * 1.42;
            double sat = drive / (1.0 + 0.26 * fabs(drive));
            double scaled = sat * 21500.0;
            if (scaled > 32600.0) scaled = 32600.0;
            if (scaled < -32600.0) scaled = -32600.0;
            out_pcm[written++] = (int16_t)scaled;
        }
    }

    /* 10 ms clean tail fade-out to prevent any AudioTrack stop click */
    size_t tail_fade = (size_t)(0.010 * sr);
    if (written > tail_fade) {
        size_t start_f = written - tail_fade;
        for (size_t k = 0; k < tail_fade; ++k) {
            double g = (double)(tail_fade - k) / (double)tail_fade;
            out_pcm[start_f + k] = (int16_t)((double)out_pcm[start_f + k] * g);
        }
    }
    return written;
}

/* Extracts 3-column Console Voice-Modulator permille envelopes [0..1000]:
 *   out_bars3[0] = Left Column:   Low-Mid Chest Resonance (90..480 Hz)
 *   out_bars3[1] = Center Column: Primary Vocal Envelope (full speech energy, tallest bar)
 *   out_bars3[2] = Right Column:  High-Mid Diction & Sibilance (1.2..4.8 kHz) */
void senvia_tts_compute_modulator_bars_raw(
    const int16_t* pcm,
    size_t total_len,
    size_t offset,
    size_t window_len,
    int32_t out_bars3[3]
) {
    if (!out_bars3) return;
    out_bars3[0] = 0;
    out_bars3[1] = 0;
    out_bars3[2] = 0;
    if (!pcm || offset >= total_len || window_len == 0) return;

    size_t end = offset + window_len;
    if (end > total_len) end = total_len;
    size_t n = end - offset;
    if (n == 0) return;

    double lp = 0.0;
    double sum_low_sq = 0.0;
    double sum_full_sq = 0.0;
    double sum_hi_sq = 0.0;
    double prev = (double)pcm[offset] / 32768.0;
    /* 480 Hz 1-pole split @ 48 kHz: alpha = 1 - exp(-2*pi*480/48000) ~ 0.0609 */
    const double alpha_low = 0.0609;

    for (size_t i = offset; i < end; ++i) {
        double x = (double)pcm[i] / 32768.0;
        lp += alpha_low * (x - lp);
        double dx = x - prev;
        prev = x;
        sum_low_sq  += lp * lp;
        sum_full_sq += x * x;
        sum_hi_sq   += (dx * 3.4) * (dx * 3.4);
    }

    double rms_low  = sqrt(sum_low_sq / (double)n);
    double rms_full = sqrt(sum_full_sq / (double)n);
    double rms_hi   = sqrt(sum_hi_sq / (double)n);

    int32_t b0 = (int32_t)(pow(rms_low * 4.2, 0.78) * 1000.0);
    int32_t b1 = (int32_t)(pow(rms_full * 3.9, 0.74) * 1000.0);
    int32_t b2 = (int32_t)(pow(rms_hi * 4.4, 0.78) * 1000.0);
    if (b0 > 1000) b0 = 1000;
    if (b1 > 1000) b1 = 1000;
    if (b2 > 1000) b2 = 1000;
    if (b0 < 0) b0 = 0;
    if (b1 < 0) b1 = 0;
    if (b2 < 0) b2 = 0;

    out_bars3[0] = b0;
    out_bars3[1] = b1;
    out_bars3[2] = b2;
}

/* ============================================================================
 * COMP_092: Q15.16 Lucas-Kanade Optical Flow Spoof Confirmation (v1.1.6)
 * Solves 2x2 spatial-temporal structure tensor in deterministic 64-bit Q15.16
 * fixed-point arithmetic across consecutive 8x8 patches to arbitrate live
 * physical kinematic motion vs static/replay acoustic spoofing.
 * out_q16[0] = flow magnitude in Q15.16
 * out_q16[1] = min-eigen / trace conditioning permille (0..1000)
 * out_q16[2] = spatio-temporal coherence permille (0..1000)
 * out_q16[3] = verdict (0=STANDBY, 1=CONFIRMED_LIVE, 2=SPOOF_SUSPECT)
 * ============================================================================ */
void senvia_engine_ear_optical_spoof_q16_raw(
    const int32_t prev_patch64[64],
    const int32_t curr_patch64[64],
    int32_t aural_rms_permille,
    int32_t out_q16[4]
) {
    if (!out_q16) return;
    out_q16[0] = 0;
    out_q16[1] = 0;
    out_q16[2] = 1000;
    out_q16[3] = 0;
    if (!prev_patch64 || !curr_patch64 || aural_rms_permille < 60) {
        return;
    }

    int64_t sum_ix2 = 0;
    int64_t sum_iy2 = 0;
    int64_t sum_ixiy = 0;
    int64_t sum_ixit = 0;
    int64_t sum_iyit = 0;
    int64_t abs_it_sum = 0;

    for (int r = 1; r < 7; ++r) {
        for (int c = 1; c < 7; ++c) {
            int idx = r * 8 + c;
            int32_t ix = ((curr_patch64[idx + 1] - curr_patch64[idx - 1]) +
                          (prev_patch64[idx + 1] - prev_patch64[idx - 1])) >> 2;
            int32_t iy = ((curr_patch64[idx + 8] - curr_patch64[idx - 8]) +
                          (prev_patch64[idx + 8] - prev_patch64[idx - 8])) >> 2;
            int32_t it = curr_patch64[idx] - prev_patch64[idx];

            sum_ix2 += (int64_t)ix * (int64_t)ix;
            sum_iy2 += (int64_t)iy * (int64_t)iy;
            sum_ixiy += (int64_t)ix * (int64_t)iy;
            sum_ixit += (int64_t)ix * (int64_t)it;
            sum_iyit += (int64_t)iy * (int64_t)it;
            abs_it_sum += (it < 0) ? -it : it;
        }
    }

    int64_t reg = 16;
    int64_t a11 = sum_ix2 + reg;
    int64_t a22 = sum_iy2 + reg;
    int64_t det = a11 * a22 - (sum_ixiy * sum_ixiy);
    int64_t trace = a11 + a22;

    if (det <= 0 || trace <= 0) {
        out_q16[3] = 2;
        return;
    }

    int64_t num_u = (-a22 * sum_ixit + sum_ixiy * sum_iyit) << 16;
    int64_t num_v = (sum_ixiy * sum_ixit - a11 * sum_iyit) << 16;
    int64_t u_q16 = num_u / det;
    int64_t v_q16 = num_v / det;

    int64_t au = (u_q16 < 0) ? -u_q16 : u_q16;
    int64_t av = (v_q16 < 0) ? -v_q16 : v_q16;
    int64_t mx = (au > av) ? au : av;
    int64_t mn = (au < av) ? av : au;
    if (mn > mx) { int64_t t = mx; mx = mn; mn = t; }
    int64_t mag_q16 = mx + ((mn * 3) >> 3);
    if (mag_q16 > 0x7FFFFFFFL) mag_q16 = 0x7FFFFFFFL;

    int64_t cond_perm = (det * 4000L) / (trace * trace);
    if (cond_perm < 0) cond_perm = 0;
    if (cond_perm > 1000) cond_perm = 1000;

    int64_t coh_perm = (abs_it_sum > 0) ? ((cond_perm * 7 + 3000) / 10) : 120;
    if (coh_perm > 1000) coh_perm = 1000;

    int32_t verdict = (mag_q16 >= 2048 && abs_it_sum >= 12) ? 1 : 2;
    out_q16[0] = (int32_t)mag_q16;
    out_q16[1] = (int32_t)cond_perm;
    out_q16[2] = (int32_t)coh_perm;
    out_q16[3] = verdict;
}


/* ============================================================================
 * SenviaOS v1.2.9 — Temporal Sound Relationship & Passive Ring-Buffer Detector
 *   Tracks rolling baseline spectral centroid, 16-band distribution, RMS, and
 *   inter-spike intervals (ISI) to isolate temporal sound differences:
 *     0 = STEADY_RELEASE (normal baseline -> circular RAM ring buffer releases)
 *     1 = VOLTAGE_SAG_FREQ_DROP (downward pitch/centroid sag on steady carrier)
 *     2 = ENGINE_KNOCK_IMPULSE (emergent rhythmic/transient knock impulses)
 *     3 = HARMONIC_FLUX_SHIFT (abrupt spectral-flux timbre transition)
 *     4 = AMPLITUDE_DROP_CUTOUT (abrupt carrier dropout/brownout)
 * ========================================================================== */
typedef struct {
    int32_t initialized;
    int32_t warmup_frames;
    double  ema_centroid_hz;
    double  ema_rms_permille;
    double  ema_bands[16];
    int64_t total_samples_seen;
    int64_t last_spike_sample;
    int32_t isi_samples_ring[6];
    int32_t isi_count;
} CTemporalSoundTracker;

static CTemporalSoundTracker g_temp_tracker = {0};

void senvia_engine_ear_reset_temporal_raw(void) {
    memset(&g_temp_tracker, 0, sizeof(g_temp_tracker));
}

void senvia_engine_ear_temporal_delta_raw(
    const int16_t* pcm,
    size_t n,
    const int32_t bands16_in[16],
    int32_t sample_rate_hz,
    int32_t out_temp[10]
) {
    for (int i = 0; i < 10; ++i) out_temp[i] = 0;
    if (!pcm || n < 32) return;
    int32_t sr = (sample_rate_hz >= 8000 && sample_rate_hz <= 96000) ? sample_rate_hz : 16000;

    int32_t local_bands[16] = {0};
    if (bands16_in != NULL) {
        for (int k = 0; k < 16; ++k) local_bands[k] = bands16_in[k];
    } else {
        senvia_engine_ear_bands16_raw(pcm, n, local_bands);
    }

    /* Compute RMS, peak, zero-crossing fundamental estimate & band centroid */
    double sum_sq = 0.0;
    int32_t peak_abs = 1;
    int32_t zc = 0;
    int16_t prev = pcm[0];
    for (size_t i = 0; i < n; ++i) {
        int32_t v = (int32_t)pcm[i];
        int32_t av = (v < 0) ? -v : v;
        if (av > peak_abs) peak_abs = av;
        sum_sq += (double)v * (double)v;
        if (i > 0 && ((v >= 0 && prev < 0) || (v < 0 && prev >= 0))) {
            zc++;
        }
        prev = (int16_t)v;
    }
    double rms = sqrt(sum_sq / (double)n);
    double rms_permille = (rms / 32768.0) * 1000.0;
    double crest = (rms > 1.0) ? ((double)peak_abs / rms) : 1.0;

    /* Combine ZCR fundamental Hz and 16-band weighted spectral centroid */
    static const double kBandCenterHz[16] = {
        55.0, 95.0, 145.0, 215.0, 310.0, 440.0, 620.0, 880.0,
        1250.0, 1750.0, 2450.0, 3400.0, 4600.0, 6000.0, 7200.0, 7900.0
    };
    double band_sum = 0.0;
    double weighted_hz = 0.0;
    for (int k = 0; k < 16; ++k) {
        double w = (double)(local_bands[k] > 0 ? local_bands[k] : 0);
        band_sum += w;
        weighted_hz += w * kBandCenterHz[k];
    }
    double zcr_hz = ((double)zc * (double)sr) / (2.0 * (double)n);
    double band_centroid_hz = (band_sum > 1.0) ? (weighted_hz / band_sum) : zcr_hz;
    double cur_centroid_hz = 0.62 * zcr_hz + 0.38 * band_centroid_hz;

    /* Detect transient knock spike in this window */
    int spike_idx = -1;
    double spike_thresh = (rms * 3.1 > 3200.0) ? (rms * 3.1) : 3200.0;
    if (crest >= 3.35 && peak_abs >= 3400) {
        for (size_t i = 0; i < n; ++i) {
            int32_t av = (pcm[i] < 0) ? -(int32_t)pcm[i] : (int32_t)pcm[i];
            if ((double)av >= spike_thresh) {
                spike_idx = (int)i;
                break;
            }
        }
    }

    int32_t knock_period_ms = 0;
    int32_t knock_reg_perm = 0;
    if (spike_idx >= 0) {
        int64_t abs_pos = g_temp_tracker.total_samples_seen + (int64_t)spike_idx;
        if (g_temp_tracker.last_spike_sample > 0) {
            int64_t diff_samp = abs_pos - g_temp_tracker.last_spike_sample;
            /* Valid mechanical knock cadence: 18 ms .. 1500 ms */
            int32_t min_s = (sr * 18) / 1000;
            int32_t max_s = (sr * 1500) / 1000;
            if (diff_samp >= min_s && diff_samp <= max_s) {
                for (int j = 5; j > 0; --j) {
                    g_temp_tracker.isi_samples_ring[j] = g_temp_tracker.isi_samples_ring[j - 1];
                }
                g_temp_tracker.isi_samples_ring[0] = (int32_t)diff_samp;
                if (g_temp_tracker.isi_count < 6) g_temp_tracker.isi_count++;
            }
        }
        g_temp_tracker.last_spike_sample = abs_pos;
    }

    if (g_temp_tracker.isi_count >= 2) {
        double mean_isi = 0.0;
        for (int j = 0; j < g_temp_tracker.isi_count; ++j) {
            mean_isi += (double)g_temp_tracker.isi_samples_ring[j];
        }
        mean_isi /= (double)g_temp_tracker.isi_count;
        double mad = 0.0;
        for (int j = 0; j < g_temp_tracker.isi_count; ++j) {
            double d = fabs((double)g_temp_tracker.isi_samples_ring[j] - mean_isi);
            mad += d;
        }
        mad /= (double)g_temp_tracker.isi_count;
        knock_period_ms = (int32_t)((mean_isi * 1000.0) / (double)sr + 0.5);
        double reg = (mean_isi > 1.0) ? (1.0 - (mad / (mean_isi * 0.45))) : 0.0;
        if (reg < 0.0) reg = 0.0;
        if (reg > 1.0) reg = 1.0;
        knock_reg_perm = (int32_t)(reg * 1000.0 + 0.5);
    }

    g_temp_tracker.total_samples_seen += (int64_t)n;

    if (!g_temp_tracker.initialized || rms_permille < 8.0) {
        if (!g_temp_tracker.initialized && rms_permille >= 8.0) {
            g_temp_tracker.initialized = 1;
            g_temp_tracker.warmup_frames = 1;
            g_temp_tracker.ema_centroid_hz = cur_centroid_hz;
            g_temp_tracker.ema_rms_permille = rms_permille;
            for (int k = 0; k < 16; ++k) {
                g_temp_tracker.ema_bands[k] = (band_sum > 1.0) ? ((double)local_bands[k] / band_sum) : (1.0 / 16.0);
            }
        }
        out_temp[0] = 0;
        out_temp[1] = (int32_t)(cur_centroid_hz + 0.5);
        out_temp[2] = (int32_t)(g_temp_tracker.ema_centroid_hz + 0.5);
        out_temp[9] = g_temp_tracker.warmup_frames;
        return;
    }

    double base_fc = g_temp_tracker.ema_centroid_hz;
    double delta_fc = cur_centroid_hz - base_fc;
    double rms_delta = rms_permille - g_temp_tracker.ema_rms_permille;

    double flux_l1 = 0.0;
    for (int k = 0; k < 16; ++k) {
        double p_cur = (band_sum > 1.0) ? ((double)local_bands[k] / band_sum) : (1.0 / 16.0);
        flux_l1 += fabs(p_cur - g_temp_tracker.ema_bands[k]);
    }
    int32_t flux_perm = (int32_t)((flux_l1 * 500.0) + 0.5);
    if (flux_perm > 1000) flux_perm = 1000;

    int32_t event_code = 0;
    int32_t retain = 0;
    if (g_temp_tracker.warmup_frames >= 6) {
        if (spike_idx >= 0 && (crest >= 3.8 || knock_reg_perm >= 520)) {
            event_code = 2; /* ENGINE_KNOCK_IMPULSE */
            retain = 1;
        } else if (base_fc >= 65.0 && delta_fc <= -16.0 && (delta_fc / base_fc) <= -0.075 && rms_permille >= 20.0) {
            event_code = 1; /* VOLTAGE_SAG_FREQ_DROP */
            retain = 1;
        } else if (g_temp_tracker.ema_rms_permille >= 65.0 && rms_delta <= -(0.55 * g_temp_tracker.ema_rms_permille)) {
            event_code = 4; /* AMPLITUDE_DROP_CUTOUT */
            retain = 1;
        } else if (flux_perm >= 290 && rms_permille >= 25.0) {
            event_code = 3; /* HARMONIC_FLUX_SHIFT */
            retain = 1;
        }
    }

    /* Update rolling baseline slowly when anomaly fires so post-sag comparison stays crisp */
    double alpha = (event_code == 0) ? 0.14 : 0.02;
    g_temp_tracker.ema_centroid_hz = (1.0 - alpha) * g_temp_tracker.ema_centroid_hz + alpha * cur_centroid_hz;
    g_temp_tracker.ema_rms_permille = (1.0 - alpha) * g_temp_tracker.ema_rms_permille + alpha * rms_permille;
    for (int k = 0; k < 16; ++k) {
        double p_cur = (band_sum > 1.0) ? ((double)local_bands[k] / band_sum) : (1.0 / 16.0);
        g_temp_tracker.ema_bands[k] = (1.0 - alpha) * g_temp_tracker.ema_bands[k] + alpha * p_cur;
    }
    if (g_temp_tracker.warmup_frames < 100000) g_temp_tracker.warmup_frames++;

    out_temp[0] = event_code;
    out_temp[1] = (int32_t)(cur_centroid_hz + 0.5);
    out_temp[2] = (int32_t)(base_fc + 0.5);
    out_temp[3] = (int32_t)(delta_fc >= 0.0 ? (delta_fc + 0.5) : (delta_fc - 0.5));
    out_temp[4] = flux_perm;
    out_temp[5] = knock_period_ms;
    out_temp[6] = knock_reg_perm;
    out_temp[7] = (int32_t)(rms_delta >= 0.0 ? (rms_delta + 0.5) : (rms_delta - 0.5));
    out_temp[8] = retain;
    out_temp[9] = g_temp_tracker.warmup_frames;
}


/* ============================================================================
 * SenviaOS v1.2.9 — Multi-Machine Mechanic's & Electrician's Trained Ear:
 *   8 Isolated Machine Profile Banks + IC Engine, Electric Motor & Generator
 *   Sequence Grammar + 3-Frame (~192 ms) Short-Sample Confirmation & Drift
 *
 * Domain Codes:
 *   0 = DOMAIN_IC_ENGINE          (4-stroke / 2-stroke engine, clutch, gearbox)
 *   1 = DOMAIN_AC_INDUCTION_MOTOR (60/50 Hz single/3-phase induction motor, fan, grinder)
 *   2 = DOMAIN_BLDC_VFD_BRUSHED   (BLDC, VFD inverter spindle, brushed universal, stepper)
 *   3 = DOMAIN_GEN_COMPRESSOR     (Engine/electric generator, air compressor, pump)
 *
 * Sequence Motifs:
 *   0  = SEQ_NONE
 *   1  = SEQ_CLUTCH_SHIFT_CYCLE        (RPM_CLIMB/IDLE -> UNCOUPLE_DROP -> SLIP/REENGAGE)
 *   2  = SEQ_UNLOAD_KNOCK_VANISH       (RHYTHMIC_KNOCK -> UNCOUPLE_DROP with knock gone)
 *   3  = SEQ_PEDAL_THROWOUT_WHINE      (UNCOUPLE_DROP accompanied by HIGH_BEARING_WHINE)
 *   4  = SEQ_STARTER_SOLENOID_LAG      (SILENCE -> KNOCK_CLICK -> STEADY_IDLE/CLIMB)
 *   5  = SEQ_LOAD_SAG_RECOVERY         (STEADY_IDLE -> UNCOUPLE_DROP -> STEADY_IDLE)
 *   6  = SEQ_ACCEL_BELT_CHIRP          (STEADY_IDLE -> HIGH_BEARING_WHINE + RPM_CLIMB)
 *   7  = SEQ_MOTOR_CAP_STALL_BUZZ      (SILENCE -> 100/120 Hz locked-rotor buzz, zero spin-up)
 *   8  = SEQ_MOTOR_ELEC_VS_MECH_CUTOFF (Power-off instant 2*f_line cut vs rotor coast-down)
 *   9  = SEQ_ROTOR_SLIP_POLE_BEAT      (AC motor 2*s*f_line amplitude-modulated slip beat)
 *   10 = SEQ_COMMUTATOR_BRUSH_ARC_COG  (Brushed commutator arcing / BLDC phase-loss cogging)
 * ========================================================================== */
#define MECH_MAX_PROFILES 24
#define MECH_MAX_SEGMENTS 8
#define MECH_MAX_ARCHETYPES 16

typedef struct {
    int32_t token;
    int32_t frames;
    int32_t duration_ms;
    int32_t mean_fc_hz;
    int32_t mean_rms_perm;
    int32_t max_hf_whine_perm;
    int32_t max_crest_x100;
} CAcousticPhraseSegment;

typedef struct {
    int32_t active;
    int32_t archetype_id;
    int32_t motif_code;
    double  norm_bands[16];
    int32_t base_fc_hz;
    int32_t base_drop_hz;
    int32_t base_slip_ms;
    int32_t base_hf_whine_perm;
    int32_t encounter_count;
    int64_t first_seen_frame;
    int64_t last_seen_frame;
} CMotifArchetype;

typedef struct {
    int32_t domain_code;
    CAcousticPhraseSegment segs[MECH_MAX_SEGMENTS];
    int32_t seg_count;
    CMotifArchetype archetypes[MECH_MAX_ARCHETYPES];
    double  short_win_bands[3][16];
    int32_t short_win_fc[3];
    int32_t short_win_hf[3];
    int32_t short_win_fill;
    int32_t prev_frame_fc_hz;
    int32_t had_recent_drop;
    int32_t rms_ring[8];
    int32_t rms_ring_fill;
    int32_t rms_ring_pos;
    int64_t frame_clock;
    int64_t last_confirm_emit_frame;
} CMotifProfileBank;

static CMotifProfileBank g_profile_banks[MECH_MAX_PROFILES];
static int32_t g_active_profile_slot = 0;

void senvia_engine_ear_reset_mechanic_raw(void) {
    memset(g_profile_banks, 0, sizeof(g_profile_banks));
    g_active_profile_slot = 0;
}

void senvia_engine_ear_select_profile_slot_raw(int32_t slot_idx, int32_t domain_code) {
    int32_t clamped = slot_idx;
    if (clamped < 0) clamped = 0;
    if (clamped >= MECH_MAX_PROFILES) clamped = clamped % MECH_MAX_PROFILES;
    g_active_profile_slot = clamped;
    if (domain_code >= 0 && domain_code <= 3) {
        g_profile_banks[clamped].domain_code = domain_code;
    }
}

void senvia_engine_ear_clear_profile_slot_raw(int32_t slot_idx) {
    if (slot_idx < 0 || slot_idx >= MECH_MAX_PROFILES) return;
    int32_t dom = g_profile_banks[slot_idx].domain_code;
    memset(&g_profile_banks[slot_idx], 0, sizeof(CMotifProfileBank));
    g_profile_banks[slot_idx].domain_code = dom;
}

static void push_bank_token(
    CMotifProfileBank* bank,
    int32_t token,
    int32_t frame_ms,
    int32_t fc_hz,
    int32_t rms_perm,
    int32_t hf_whine_perm,
    int32_t crest_x100
) {
    if (bank->seg_count > 0) {
        CAcousticPhraseSegment* cur = &bank->segs[bank->seg_count - 1];
        if (cur->token == token) {
            cur->mean_fc_hz = (cur->mean_fc_hz * cur->frames + fc_hz) / (cur->frames + 1);
            cur->mean_rms_perm = (cur->mean_rms_perm * cur->frames + rms_perm) / (cur->frames + 1);
            if (hf_whine_perm > cur->max_hf_whine_perm) cur->max_hf_whine_perm = hf_whine_perm;
            if (crest_x100 > cur->max_crest_x100) cur->max_crest_x100 = crest_x100;
            cur->frames += 1;
            cur->duration_ms += frame_ms;
            return;
        }
    }
    if (bank->seg_count >= MECH_MAX_SEGMENTS) {
        for (int i = 0; i < MECH_MAX_SEGMENTS - 1; ++i) {
            bank->segs[i] = bank->segs[i + 1];
        }
        bank->seg_count = MECH_MAX_SEGMENTS - 1;
    }
    CAcousticPhraseSegment* seg = &bank->segs[bank->seg_count++];
    seg->token = token;
    seg->frames = 1;
    seg->duration_ms = frame_ms;
    seg->mean_fc_hz = fc_hz;
    seg->mean_rms_perm = rms_perm;
    seg->max_hf_whine_perm = hf_whine_perm;
    seg->max_crest_x100 = crest_x100;
}

static int32_t compute_rms_beat_depth_permille(const CMotifProfileBank* bank) {
    if (bank->rms_ring_fill < 6) return 0;
    int32_t min_r = 100000, max_r = 0, sum_r = 0;
    int sign_flips = 0;
    int prev_slope = 0;
    for (int i = 0; i < bank->rms_ring_fill; ++i) {
        int idx = (bank->rms_ring_pos - bank->rms_ring_fill + i + 8) % 8;
        int32_t r = bank->rms_ring[idx];
        if (r < min_r) min_r = r;
        if (r > max_r) max_r = r;
        sum_r += r;
        if (i > 0) {
            int prev_idx = (bank->rms_ring_pos - bank->rms_ring_fill + i - 1 + 8) % 8;
            int d = r - bank->rms_ring[prev_idx];
            int slope = (d > 6) ? 1 : ((d < -6) ? -1 : 0);
            if (slope != 0 && prev_slope != 0 && slope != prev_slope) {
                sign_flips++;
            }
            if (slope != 0) prev_slope = slope;
        }
    }
    int32_t mean_r = sum_r / bank->rms_ring_fill;
    if (mean_r < 25 || sign_flips < 2) return 0;
    int32_t mod_perm = ((max_r - min_r) * 1000) / (max_r + min_r + 1);
    return mod_perm;
}

static int32_t detect_bank_motif(
    const CMotifProfileBank* bank,
    int32_t cur_fc_hz,
    int32_t cur_rms_perm,
    int32_t cur_hf_perm,
    int32_t cur_crest_x100,
    int32_t* out_drop_hz,
    int32_t* out_slip_ms,
    int32_t* out_whine_perm
) {
    *out_drop_hz = 0;
    *out_slip_ms = 0;
    *out_whine_perm = cur_hf_perm;
    int n = bank->seg_count;
    if (n < 1) return 0;

    int32_t dom = bank->domain_code;
    const CAcousticPhraseSegment* tail = &bank->segs[n - 1];

    /* Electric-Motor Specific Motifs (active in AC_INDUCTION / BLDC_VFD / GEN_COMPRESSOR, or strong universal cues) */
    if (dom == 1 || dom == 3) {
        /* 1. Start-Capacitor / Single-Phase Locked-Rotor Stall Buzz:
         *    SILENCE -> loud 90..155 Hz (100/120 Hz 2*f_line) steady hum >= 240 ms with zero RPM_CLIMB */
        if (n >= 2 && bank->segs[n - 2].token == 0 && tail->token == 1 &&
            tail->duration_ms >= 240 && tail->mean_fc_hz >= 88 && tail->mean_fc_hz <= 162 &&
            tail->mean_rms_perm >= 85) {
            *out_slip_ms = tail->duration_ms;
            return 7; /* SEQ_MOTOR_CAP_STALL_BUZZ */
        }

        /* 2. Broken Rotor Bar / Pole-Pass Slip Beat (2 * s * f_line amplitude modulation on steady AC hum) */
        int32_t beat_perm = compute_rms_beat_depth_permille(bank);
        if (tail->token == 1 && tail->duration_ms >= 360 &&
            cur_fc_hz >= 52 && cur_fc_hz <= 260 && beat_perm >= 185) {
            *out_slip_ms = beat_perm; /* Store modulation depth permille in transition metric */
            return 9; /* SEQ_ROTOR_SLIP_POLE_BEAT */
        }

        /* 3. Power-Off Instant 120 Hz Magnetostriction Cut vs Rotor Coast-Down */
        if (n >= 2 && tail->token == 0 && bank->segs[n - 2].token == 1 &&
            bank->segs[n - 2].mean_fc_hz >= 88 && bank->segs[n - 2].mean_fc_hz <= 165) {
            *out_drop_hz = bank->segs[n - 2].mean_fc_hz;
            return 8; /* SEQ_MOTOR_ELEC_VS_MECH_CUTOFF (instant electromagnetic drop) */
        }
        if (n >= 2 && tail->token == 3 && bank->segs[n - 2].token == 1 && dom == 1) {
            *out_drop_hz = bank->segs[n - 2].mean_fc_hz - tail->mean_fc_hz;
            *out_slip_ms = tail->duration_ms;
            return 8; /* SEQ_MOTOR_ELEC_VS_MECH_CUTOFF (gradual mechanical coast-down) */
        }
    }

    /* 4. Brushed Universal Commutator Arcing or BLDC Phase-Loss Cogging */
    if (dom == 2 && cur_rms_perm >= 40 &&
        ((cur_hf_perm >= 360 && cur_crest_x100 >= 310) ||
         (tail->token == 6 && n >= 2 && (bank->segs[n - 2].token == 7 || bank->segs[n - 2].token == 2)))) {
        *out_whine_perm = cur_hf_perm;
        *out_slip_ms = tail->duration_ms;
        return 10; /* SEQ_COMMUTATOR_BRUSH_ARC_COG */
    }

    if (n < 2) return 0;

    /* Anchor on latest RPM_CLIMB / IDLE_HUM preceding an UNCOUPLE_DROP */
    int idx_climb_or_idle = -1;
    int idx_drop = -1;
    int idx_slip = -1;
    int idx_reengage = -1;
    int idx_knock_before = -1;
    int idx_whine_in_drop = -1;

    for (int i = n - 1; i >= 0; --i) {
        if (bank->segs[i].token == 3) {
            for (int j = i - 1; j >= 0; --j) {
                if (bank->segs[j].token == 2 || bank->segs[j].token == 1) {
                    idx_climb_or_idle = j;
                    break;
                }
            }
            if (idx_climb_or_idle >= 0) break;
        }
    }

    if (tail->token == 2) {
        if (n >= 2 && bank->segs[n - 2].token == 1 && tail->max_hf_whine_perm >= 380) {
            *out_whine_perm = tail->max_hf_whine_perm;
            return 6; /* SEQ_ACCEL_BELT_CHIRP */
        }
        return 0;
    }

    int scan_from = (idx_climb_or_idle >= 0) ? idx_climb_or_idle : 0;
    for (int i = scan_from; i < n; ++i) {
        int32_t t = bank->segs[i].token;
        if (t == 6 && idx_drop < 0) {
            idx_knock_before = i;
        } else if (t == 3) {
            if (idx_drop < 0) idx_drop = i;
            if (bank->segs[i].max_hf_whine_perm >= 340) idx_whine_in_drop = i;
        } else if (t == 7 && idx_drop >= 0) {
            idx_whine_in_drop = i;
        } else if (t == 4 && idx_drop >= 0) {
            idx_slip = i;
        } else if (t == 5 && idx_drop >= 0) {
            idx_reengage = i;
        } else if ((t == 1 || t == 2) && idx_drop >= 0 && i > idx_drop &&
                   bank->segs[i].mean_fc_hz >= bank->segs[idx_drop].mean_fc_hz + 14) {
            idx_reengage = i;
        }
    }

    if (idx_knock_before >= 0 && idx_drop > idx_knock_before) {
        int knock_after = 0;
        for (int k = idx_drop; k < n; ++k) {
            if (bank->segs[k].token == 6) knock_after = 1;
        }
        if (!knock_after) {
            *out_drop_hz = bank->segs[idx_knock_before].mean_fc_hz - bank->segs[idx_drop].mean_fc_hz;
            return 2; /* SEQ_UNLOAD_KNOCK_VANISH */
        }
    }

    if (idx_climb_or_idle >= 0 && idx_drop > idx_climb_or_idle && (idx_slip > idx_drop || idx_reengage > idx_drop)) {
        *out_drop_hz = bank->segs[idx_climb_or_idle].mean_fc_hz - bank->segs[idx_drop].mean_fc_hz;
        *out_slip_ms = (idx_slip >= 0) ? bank->segs[idx_slip].duration_ms : bank->segs[idx_drop].duration_ms;
        int max_w = bank->segs[idx_drop].max_hf_whine_perm;
        if (idx_slip >= 0 && bank->segs[idx_slip].max_hf_whine_perm > max_w) {
            max_w = bank->segs[idx_slip].max_hf_whine_perm;
        }
        if (idx_whine_in_drop >= 0 && bank->segs[idx_whine_in_drop].max_hf_whine_perm > max_w) {
            max_w = bank->segs[idx_whine_in_drop].max_hf_whine_perm;
        }
        *out_whine_perm = max_w;
        return (dom == 3 && idx_slip < 0) ? 5 : 1; /* Generator load-sag recovery (5) vs Clutch Shift (1) */
    }

    if (idx_drop >= 0 && idx_whine_in_drop >= 0) {
        *out_whine_perm = bank->segs[idx_whine_in_drop].max_hf_whine_perm;
        return 3; /* SEQ_PEDAL_THROWOUT_WHINE */
    }

    for (int i = 0; i + 2 < n; ++i) {
        if (bank->segs[i].token == 0 && bank->segs[i + 1].token == 6 &&
            (bank->segs[i + 2].token == 1 || bank->segs[i + 2].token == 2)) {
            *out_slip_ms = bank->segs[i + 1].duration_ms;
            return 4; /* SEQ_STARTER_SOLENOID_LAG */
        }
    }

    if (idx_climb_or_idle >= 0 && idx_drop > idx_climb_or_idle && n - 1 > idx_drop && bank->segs[n - 1].token == 1) {
        *out_drop_hz = bank->segs[idx_climb_or_idle].mean_fc_hz - bank->segs[idx_drop].mean_fc_hz;
        return 5; /* SEQ_LOAD_SAG_RECOVERY */
    }

    return 0;
}

void senvia_engine_ear_eval_mechanic_sequence_raw(
    const int16_t* pcm,
    size_t n,
    const int32_t bands16_in[16],
    int32_t sample_rate_hz,
    int32_t out_mech[14]
) {
    for (int i = 0; i < 14; ++i) out_mech[i] = 0;
    if (!pcm || n < 32) return;
    CMotifProfileBank* bank = &g_profile_banks[g_active_profile_slot];
    int32_t sr = (sample_rate_hz >= 8000 && sample_rate_hz <= 96000) ? sample_rate_hz : 16000;
    int32_t frame_ms = (int32_t)(((int64_t)n * 1000L) / sr);
    if (frame_ms < 10) frame_ms = 10;

    int32_t b16[16] = {0};
    if (bands16_in != NULL) {
        for (int k = 0; k < 16; ++k) b16[k] = bands16_in[k];
    } else {
        senvia_engine_ear_bands16_raw(pcm, n, b16);
    }

    double sum_sq = 0.0;
    int32_t peak_abs = 1;
    int32_t zc = 0;
    int16_t prev = pcm[0];
    for (size_t i = 0; i < n; ++i) {
        int32_t v = (int32_t)pcm[i];
        int32_t av = (v < 0) ? -v : v;
        if (av > peak_abs) peak_abs = av;
        sum_sq += (double)v * (double)v;
        if (i > 0 && ((v >= 0 && prev < 0) || (v < 0 && prev >= 0))) zc++;
        prev = (int16_t)v;
    }
    double rms = sqrt(sum_sq / (double)n);
    int32_t rms_perm = (int32_t)((rms / 32768.0) * 1000.0 + 0.5);
    double crest = (rms > 1.0) ? ((double)peak_abs / rms) : 1.0;
    int32_t crest_x100 = (int32_t)(crest * 100.0 + 0.5);

    /* Update rolling 8-frame RMS envelope ring for AC motor slip-beat detection */
    if (rms_perm >= 15) {
        bank->rms_ring[bank->rms_ring_pos] = rms_perm;
        bank->rms_ring_pos = (bank->rms_ring_pos + 1) % 8;
        if (bank->rms_ring_fill < 8) bank->rms_ring_fill++;
    } else {
        bank->rms_ring_fill = 0;
        bank->rms_ring_pos = 0;
    }

    static const double kCenters[16] = {
        55.0, 95.0, 145.0, 215.0, 310.0, 440.0, 620.0, 880.0,
        1250.0, 1750.0, 2450.0, 3400.0, 4600.0, 6000.0, 7200.0, 7900.0
    };
    double total_b = 0.0, mid_slip_b = 0.0, hf_whine_b = 0.0, weighted_hz = 0.0;
    int active_bins = 0;
    for (int k = 0; k < 16; ++k) {
        double v = (double)(b16[k] > 0 ? b16[k] : 0);
        total_b += v;
        weighted_hz += v * kCenters[k];
        if (k >= 5 && k <= 11) mid_slip_b += v;
        if (k >= 9 && k <= 13) hf_whine_b += v;
        if (v > 25.0) active_bins++;
    }
    double zcr_hz = ((double)zc * (double)sr) / (2.0 * (double)n);
    double band_fc = (total_b > 1.0) ? (weighted_hz / total_b) : zcr_hz;
    int32_t fc_hz = (int32_t)(0.68 * zcr_hz + 0.32 * band_fc + 0.5);
    int32_t hf_whine_perm = (total_b > 1.0) ? (int32_t)((hf_whine_b * 1000.0) / total_b + 0.5) : 0;
    int32_t mid_broad_perm = (total_b > 1.0) ? (int32_t)((mid_slip_b * 1000.0) / total_b + 0.5) : 0;

    bank->frame_clock++;

    int32_t token = 0;
    int32_t dfc = (bank->prev_frame_fc_hz > 0) ? (fc_hz - bank->prev_frame_fc_hz) : 0;
    if (rms_perm < 10) {
        token = 0; /* TOK_SILENCE */
        bank->had_recent_drop = 0;
        bank->prev_frame_fc_hz = 0;
    } else if (crest >= 3.65 && peak_abs >= 4200) {
        token = 6; /* TOK_RHYTHMIC_KNOCK */
    } else if (bank->prev_frame_fc_hz >= 90 && dfc <= -12) {
        token = 3; /* TOK_UNCOUPLE_DROP */
        bank->had_recent_drop = 8;
    } else if (bank->had_recent_drop > 0 && active_bins >= 3 && mid_broad_perm >= 360 && crest < 3.4) {
        token = 4; /* TOK_FRICTION_SLIP */
        bank->had_recent_drop = 6;
    } else if (hf_whine_perm >= 460 && fc_hz >= 900) {
        token = 7; /* TOK_HIGH_BEARING_WHINE */
    } else if (bank->had_recent_drop > 0 &&
               (dfc >= 10 || (bank->seg_count > 0 && bank->segs[bank->seg_count - 1].token == 4 && mid_broad_perm < 320))) {
        token = 5; /* TOK_TORQUE_REENGAGE */
        bank->had_recent_drop = 0;
    } else if (bank->prev_frame_fc_hz > 0 && dfc >= 9) {
        token = 2; /* TOK_RPM_CLIMB */
    } else {
        token = 1; /* TOK_STEADY_IDLE */
        if (bank->had_recent_drop > 0) bank->had_recent_drop--;
    }
    if (rms_perm >= 10) {
        bank->prev_frame_fc_hz = fc_hz;
    }

    push_bank_token(bank, token, frame_ms, fc_hz, rms_perm, hf_whine_perm, crest_x100);

    int32_t drop_hz = 0, slip_ms = 0, motif_whine = hf_whine_perm;
    int32_t motif = detect_bank_motif(bank, fc_hz, rms_perm, hf_whine_perm, crest_x100, &drop_hz, &slip_ms, &motif_whine);

    if (rms_perm >= 12 && total_b > 1.0) {
        int slot = bank->short_win_fill < 3 ? bank->short_win_fill : 2;
        if (bank->short_win_fill >= 3) {
            for (int r = 0; r < 2; ++r) {
                for (int k = 0; k < 16; ++k) bank->short_win_bands[r][k] = bank->short_win_bands[r + 1][k];
                bank->short_win_fc[r] = bank->short_win_fc[r + 1];
                bank->short_win_hf[r] = bank->short_win_hf[r + 1];
            }
        } else {
            bank->short_win_fill++;
        }
        double norm_sq = 0.0;
        for (int k = 0; k < 16; ++k) {
            double v = (double)(b16[k] > 0 ? b16[k] : 0);
            norm_sq += v * v;
        }
        double inv_norm = (norm_sq > 1e-6) ? (1.0 / sqrt(norm_sq)) : 0.0;
        for (int k = 0; k < 16; ++k) {
            bank->short_win_bands[slot][k] = (double)(b16[k] > 0 ? b16[k] : 0) * inv_norm;
        }
        bank->short_win_fc[slot] = fc_hz;
        bank->short_win_hf[slot] = (motif_whine > hf_whine_perm) ? motif_whine : hf_whine_perm;
    }

    int32_t confirm_status = 0;
    int32_t retain_action = 0;
    int32_t matched_id = 0;
    int32_t best_sim_perm = 0;
    int32_t enc_count = 0;
    int32_t frames_since_last = 0;
    int32_t d_slip_ms = 0, d_hf_perm = 0, d_fc_hz = 0;

    if (bank->short_win_fill >= 3 && (rms_perm >= 12 || motif == 8)) {
        double avg_vec[16] = {0.0};
        double v_sq = 0.0;
        for (int k = 0; k < 16; ++k) {
            avg_vec[k] = (bank->short_win_bands[0][k] + bank->short_win_bands[1][k] + bank->short_win_bands[2][k]) / 3.0;
            v_sq += avg_vec[k] * avg_vec[k];
        }
        double v_inv = (v_sq > 1e-9) ? (1.0 / sqrt(v_sq)) : 0.0;
        for (int k = 0; k < 16; ++k) avg_vec[k] *= v_inv;

        int32_t mean_fc3 = (bank->short_win_fc[0] + bank->short_win_fc[1] + bank->short_win_fc[2]) / 3;
        int32_t max_hf3 = bank->short_win_hf[0];
        if (bank->short_win_hf[1] > max_hf3) max_hf3 = bank->short_win_hf[1];
        if (bank->short_win_hf[2] > max_hf3) max_hf3 = bank->short_win_hf[2];
        if (motif_whine > max_hf3) max_hf3 = motif_whine;

        int best_idx = -1;
        double best_cos = -1.0;
        for (int a = 0; a < MECH_MAX_ARCHETYPES; ++a) {
            if (!bank->archetypes[a].active) continue;
            if (bank->archetypes[a].motif_code != motif) continue;
            double dot = 0.0;
            for (int k = 0; k < 16; ++k) dot += avg_vec[k] * bank->archetypes[a].norm_bands[k];
            if (dot > best_cos) {
                best_cos = dot;
                best_idx = a;
            }
        }
        best_sim_perm = (best_cos > 0.0) ? (int32_t)(best_cos * 1000.0 + 0.5) : 0;
        if (best_sim_perm > 1000) best_sim_perm = 1000;

        if (best_idx >= 0 && (motif > 0 || best_sim_perm >= 620)) {
            CMotifArchetype* arch = &bank->archetypes[best_idx];
            matched_id = arch->archetype_id;
            int64_t since_first = bank->frame_clock - arch->first_seen_frame;
            int64_t gap_since_seen = bank->frame_clock - arch->last_seen_frame;

            if (arch->encounter_count == 1 && since_first <= 5) {
                for (int k = 0; k < 16; ++k) {
                    arch->norm_bands[k] = 0.70 * arch->norm_bands[k] + 0.30 * avg_vec[k];
                }
                double nsq = 0.0;
                for (int k = 0; k < 16; ++k) nsq += arch->norm_bands[k] * arch->norm_bands[k];
                if (nsq > 1e-9) {
                    double ninv = 1.0 / sqrt(nsq);
                    for (int k = 0; k < 16; ++k) arch->norm_bands[k] *= ninv;
                }
                arch->base_fc_hz = (arch->base_fc_hz + mean_fc3) / 2;
                if (slip_ms > 0) arch->base_slip_ms = slip_ms;
                if (max_hf3 > arch->base_hf_whine_perm) arch->base_hf_whine_perm = max_hf3;
                arch->last_seen_frame = bank->frame_clock;
                enc_count = 1;
                frames_since_last = 0;
                confirm_status = 3;
                retain_action = 2;
            } else {
                if (gap_since_seen >= 4) {
                    arch->encounter_count += 1;
                    bank->last_confirm_emit_frame = arch->last_seen_frame;
                }
                frames_since_last = (bank->last_confirm_emit_frame > 0)
                    ? (int32_t)(bank->frame_clock - bank->last_confirm_emit_frame)
                    : (int32_t)gap_since_seen;
                if (frames_since_last < 1) frames_since_last = 1;

                d_slip_ms = slip_ms - arch->base_slip_ms;
                d_hf_perm = max_hf3 - arch->base_hf_whine_perm;
                d_fc_hz = mean_fc3 - arch->base_fc_hz;

                int sim_floor = (motif > 0) ? 835 : 885;
                int has_drift = (best_sim_perm < sim_floor) ||
                                (motif > 0 && abs(d_slip_ms) >= 90) ||
                                (abs(d_hf_perm) >= 85) ||
                                (abs(d_fc_hz) >= (motif > 0 ? 90 : 38));

                enc_count = arch->encounter_count;
                arch->last_seen_frame = bank->frame_clock;

                if (has_drift) {
                    confirm_status = 2; /* CONFIRM_KNOWN_DRIFTED */
                    retain_action = 1;
                } else {
                    confirm_status = 1; /* CONFIRM_FAMILIAR_UNCHANGED */
                    retain_action = 0;
                    for (int k = 0; k < 16; ++k) {
                        arch->norm_bands[k] = 0.92 * arch->norm_bands[k] + 0.08 * avg_vec[k];
                    }
                }
            }
        } else {
            int free_slot = -1;
            for (int a = 0; a < MECH_MAX_ARCHETYPES; ++a) {
                if (!bank->archetypes[a].active) { free_slot = a; break; }
            }
            if (free_slot < 0) {
                int64_t oldest = bank->frame_clock + 1;
                free_slot = 0;
                for (int a = 0; a < MECH_MAX_ARCHETYPES; ++a) {
                    if (bank->archetypes[a].last_seen_frame < oldest) {
                        oldest = bank->archetypes[a].last_seen_frame;
                        free_slot = a;
                    }
                }
            }
            CMotifArchetype* na = &bank->archetypes[free_slot];
            na->active = 1;
            na->archetype_id = 0x4D01 + (g_active_profile_slot << 5) + free_slot;
            na->motif_code = motif;
            for (int k = 0; k < 16; ++k) na->norm_bands[k] = avg_vec[k];
            na->base_fc_hz = mean_fc3;
            na->base_drop_hz = drop_hz;
            na->base_slip_ms = slip_ms;
            na->base_hf_whine_perm = max_hf3;
            na->encounter_count = 1;
            na->first_seen_frame = bank->frame_clock;
            na->last_seen_frame = bank->frame_clock;

            matched_id = na->archetype_id;
            enc_count = 1;
            confirm_status = 3;
            retain_action = 2;
        }
    }

    out_mech[0] = token;
    out_mech[1] = motif;
    out_mech[2] = confirm_status;
    out_mech[3] = retain_action;
    out_mech[4] = matched_id;
    out_mech[5] = best_sim_perm;
    out_mech[6] = enc_count;
    out_mech[7] = frames_since_last;
    out_mech[8] = drop_hz;
    out_mech[9] = slip_ms;
    out_mech[10] = motif_whine;
    out_mech[11] = d_slip_ms;
    out_mech[12] = d_hf_perm;
    out_mech[13] = d_fc_hz;
}

size_t senvia_engine_ear_format_phrase_ribbon_raw(char* out_buf, size_t cap) {
    if (!out_buf || cap < 16) return 0;
    const CMotifProfileBank* bank = &g_profile_banks[g_active_profile_slot];
    static const char* kTokNames[8] = {
        "SILENCE", "CARRIER_HUM", "RPM_CLIMB", "UNCOUPLE_DROP",
        "FRICTION_SLIP", "REENGAGE", "IMPULSE_PULSE", "HF_WHINE"
    };
    size_t pos = 0;
    out_buf[0] = '\0';
    int start = (bank->seg_count > 5) ? (bank->seg_count - 5) : 0;
    for (int i = start; i < bank->seg_count; ++i) {
        const CAcousticPhraseSegment* s = &bank->segs[i];
        int t = (s->token >= 0 && s->token < 8) ? s->token : 0;
        int w = snprintf(
            out_buf + pos,
            cap - pos,
            "%s[%s %dms %dHz]",
            (pos > 0) ? " -> " : "",
            kTokNames[t],
            (int)s->duration_ms,
            (int)s->mean_fc_hz
        );
        if (w <= 0 || (size_t)w >= cap - pos) break;
        pos += (size_t)w;
    }
    return pos;
}


/* ==========================================================================
 * BIO-ACOUSTIC & ENVIRONMENTAL SPECTRAL REASONING CORTEX (v1.7.4)
 *
 * Evaluates pitch fundamental F0 (autocorrelation + parabolic lag refine),
 * FM chirp slope dF0/dt (Hz/s), harmonicity ratio H (0..1000 permille),
 * spectral centroid (Hz), 18..36 Hz purr/growl AM envelope depth (0..1000),
 * and multi-hypothesis acoustic sound determination:
 *   0  = AMBIENT_QUIET
 *   1  = DOG_BARK
 *   2  = DOG_GROWL
 *   3  = DOG_WHINE_HOWL
 *   4  = CAT_MEOW
 *   5  = CAT_PURR
 *   6  = CAT_HISS
 *   7  = BIRD_CHIRP_SONG
 *   8  = BIRD_TRILL_WARBLE
 *   9  = BIRD_CORVID_CAW
 *   10 = HUMAN_SPEECH_FORMANT
 *   11 = WIND_TURBULENCE
 *   12 = RAIN_WATER_PATTER
 *   13 = MECHANICAL_ROTATING
 * ========================================================================== */
typedef struct {
    int32_t initialized;
    int32_t settle_frames_left;
    int32_t prev_f0_hz;
    int32_t prev_slope_sign;
    int32_t fm_reversal_accum;
    int32_t active_syllable_frames;
    double  env_ring[32];
    int32_t env_head;
    int32_t env_filled;
    int32_t smoothed_code;
    int32_t smoothed_conf;
} CBioSpectralCortexState;

static CBioSpectralCortexState g_bio_cortex = {0, 10, 0, 0, 0, 0, {0.0}, 0, 0, 0, 0};

void senvia_engine_ear_reset_biospectral_raw(int32_t settle_frames) {
    memset(&g_bio_cortex, 0, sizeof(g_bio_cortex));
    g_bio_cortex.initialized = 1;
    g_bio_cortex.settle_frames_left = (settle_frames < 0) ? 0 : ((settle_frames > 40) ? 40 : settle_frames);
}

void senvia_engine_ear_eval_biospectral_raw(
    const int16_t* pcm,
    size_t length,
    const int32_t* bands16,
    int32_t sample_rate_hz,
    int32_t* out_bio10
) {
    int i;
    for (i = 0; i < 10; ++i) out_bio10[i] = 0;
    if (!pcm || length < 128) return;
    if (!g_bio_cortex.initialized) {
        senvia_engine_ear_reset_biospectral_raw(8);
    }
    int32_t sr = (sample_rate_hz < 8000) ? 8000 : ((sample_rate_hz > 96000) ? 96000 : sample_rate_hz);

    if (g_bio_cortex.settle_frames_left > 0) {
        g_bio_cortex.settle_frames_left--;
        out_bio10[9] = 1; /* settleGated = 1 */
        return;
    }

    /* 1. Remove DC mean, compute RMS, peak crest, ZCR, and 4ms sub-envelope AM modulation (purr/growl) */
    size_t n = (length > 2048) ? 2048 : length;
    double mean = 0.0;
    for (size_t k = 0; k < n; ++k) mean += (double)pcm[k];
    mean /= (double)n;

    double sum_sq = 0.0;
    double peak_abs = 1.0;
    int32_t zc = 0;
    double prev_x = (double)pcm[0] - mean;

    /* Sub-window envelope for 20-36 Hz AM modulation within & across frames */
    size_t sub_w = (size_t)(sr / 160); /* ~6.25 ms sub-windows -> 160 Hz envelope rate */
    if (sub_w < 32) sub_w = 32;
    double sub_acc = 0.0;
    size_t sub_cnt = 0;

    for (size_t k = 0; k < n; ++k) {
        double x = (double)pcm[k] - mean;
        double ax = fabs(x);
        sum_sq += x * x;
        if (ax > peak_abs) peak_abs = ax;
        if ((x >= 0.0 && prev_x < 0.0) || (x < 0.0 && prev_x >= 0.0)) zc++;
        prev_x = x;

        sub_acc += ax;
        sub_cnt++;
        if (sub_cnt >= sub_w) {
            g_bio_cortex.env_ring[g_bio_cortex.env_head] = sub_acc / (double)sub_cnt;
            g_bio_cortex.env_head = (g_bio_cortex.env_head + 1) & 31;
            if (g_bio_cortex.env_filled < 32) g_bio_cortex.env_filled++;
            sub_acc = 0.0;
            sub_cnt = 0;
        }
    }

    double rms = sqrt(sum_sq / (double)n);
    int32_t rms_perm = (int32_t)((rms / 32768.0) * 1000.0 + 0.5);
    if (rms_perm > 1000) rms_perm = 1000;
    double crest = (rms > 1.0) ? (peak_abs / rms) : 1.0;
    int32_t zcr_perm = (int32_t)(((double)zc / (double)n) * 1000.0 + 0.5);

    /* Evaluate 20..35 Hz envelope modulation depth across last 32 sub-windows (~200 ms) */
    int32_t am_purr_perm = 0;
    if (g_bio_cortex.env_filled >= 16) {
        double env_mean = 0.0;
        double env_min = 1e12;
        double env_max = 0.0;
        int32_t env_peaks = 0;
        double e_seq[32];
        for (int j = 0; j < g_bio_cortex.env_filled; ++j) {
            int idx = (g_bio_cortex.env_head - g_bio_cortex.env_filled + j) & 31;
            double v = g_bio_cortex.env_ring[idx];
            e_seq[j] = v;
            env_mean += v;
            if (v < env_min) env_min = v;
            if (v > env_max) env_max = v;
        }
        env_mean /= (double)g_bio_cortex.env_filled;
        for (int j = 1; j < g_bio_cortex.env_filled - 1; ++j) {
            if (e_seq[j] > e_seq[j - 1] * 1.08 && e_seq[j] >= e_seq[j + 1] * 1.08 && e_seq[j] > env_mean * 1.05) {
                env_peaks++;
            }
        }
        if (env_mean > 18.0 && env_max > env_min) {
            double mod_idx = (env_max - env_min) / (env_max + env_min + 1.0);
            /* 3..9 envelope peaks across ~200 ms corresponds to ~15..45 Hz purr/growl cadence */
            double rate_weight = (env_peaks >= 3 && env_peaks <= 10) ? 1.0 : ((env_peaks >= 2) ? 0.55 : 0.25);
            am_purr_perm = (int32_t)(mod_idx * rate_weight * 1000.0);
            if (am_purr_perm > 1000) am_purr_perm = 1000;
        }
    }

    /* 2. Sample-rate-calibrated Band distribution & Spectral Centroid from 16-band Goertzel filterbank */
    double sr_scale = (double)sr / 16000.0;
    double b_sum = 0.0;
    double b_weighted = 0.0;
    double b_lf = 0.0, b_mf = 0.0, b_bird = 0.0, b_hf = 0.0;
    double b_max = 1.0;
    for (int b = 0; b < 16; ++b) {
        double bv = (bands16 != NULL) ? (double)(bands16[b] < 0 ? 0 : bands16[b]) : 10.0;
        double f_hz = k_eq_spectrum_freqs_hz[b] * sr_scale;
        b_sum += bv;
        b_weighted += bv * f_hz;
        if (bv > b_max) b_max = bv;
        if (f_hz <= 320.0) b_lf += bv;
        else if (f_hz <= 1250.0) b_mf += bv;
        else if (f_hz <= 4800.0) b_bird += bv;
        else b_hf += bv;
    }
    int32_t centroid_hz = (b_sum > 1.0) ? (int32_t)(b_weighted / b_sum + 0.5) : 0;
    double lf_share = (b_sum > 1.0) ? (b_lf / b_sum) : 0.25;
    double mf_share = (b_sum > 1.0) ? (b_mf / b_sum) : 0.25;
    double bird_share = (b_sum > 1.0) ? (b_bird / b_sum) : 0.25;
    double hf_share = (b_sum > 1.0) ? (b_hf / b_sum) : 0.25;
    double peakiness = (b_sum > 1.0) ? ((b_max * 16.0) / b_sum) : 1.0; /* 1 = flat white noise, 16 = pure tone */

    /* Quiet gate */
    if (rms < 42.0) {
        g_bio_cortex.active_syllable_frames = 0;
        g_bio_cortex.prev_f0_hz = 0;
        g_bio_cortex.fm_reversal_accum = (g_bio_cortex.fm_reversal_accum * 3) / 4;
        out_bio10[0] = 0; /* AMBIENT_QUIET */
        out_bio10[1] = 880;
        out_bio10[5] = centroid_hz;
        out_bio10[6] = am_purr_perm;
        return;
    }

    g_bio_cortex.active_syllable_frames++;
    double frame_dur_sec = (double)n / (double)sr;
    int32_t syllable_ms = (int32_t)((double)g_bio_cortex.active_syllable_frames * frame_dur_sec * 1000.0 + 0.5);

    /* 3. Normalized Autocorrelation Pitch Detector F0 (60 Hz .. 4200 Hz) */
    int min_lag = sr / 4200;
    if (min_lag < 4) min_lag = 4;
    int max_lag = sr / 60;
    if (max_lag > (int)(n / 2)) max_lag = (int)(n / 2);

    size_t ac_win = (n > 768) ? 768 : n;
    if ((size_t)max_lag + 64 > ac_win && ac_win < n) {
        ac_win = ((size_t)max_lag + 128 < n) ? ((size_t)max_lag + 128) : n;
    }

    /* McLeod / YIN-style first-fundamental peak autocorrelation (eliminates k*T0 subharmonic octave aliasing!) */
    double r_curve[1025];
    if (max_lag > 1024) max_lag = 1024;
    for (int i_r = 0; i_r <= max_lag; ++i_r) r_curve[i_r] = -1.0;

    double global_max_r = 0.0;
    int passed_first_dip = 0;
    for (int lag = min_lag; lag <= max_lag; ++lag) {
        /* 1-sample precision below lag 96 (>500 Hz for birds/cats), 2-sample stride above lag 96 */
        if (lag > 96 && ((lag - 96) & 1) == 1) continue;
        size_t lim = ac_win - (size_t)lag;
        double num = 0.0, e0 = 0.0, e1 = 0.0;
        for (size_t k = 0; k < lim; k += 2) {
            double a = (double)pcm[k] - mean;
            double b = (double)pcm[k + (size_t)lag] - mean;
            num += a * b;
            e0 += a * a;
            e1 += b * b;
        }
        double denom = sqrt(e0 * e1);
        double r = (denom > 1.0) ? (num / denom) : 0.0;
        r_curve[lag] = r;
        if (r < 0.35) passed_first_dip = 1;
        if (passed_first_dip && r > global_max_r) {
            global_max_r = r;
        }
    }
    /* Fill odd lags > 96 by linear neighbor average so peak detection is seamless */
    for (int lag = 97; lag < max_lag; lag += 2) {
        if (r_curve[lag] < -0.5) {
            r_curve[lag] = 0.5 * (r_curve[lag - 1] + r_curve[lag + 1]);
        }
    }

    double best_r = 0.0;
    int best_lag = 0;
    if (global_max_r >= 0.20) {
        double thresh = global_max_r * 0.85;
        int seen_dip = 0;
        for (int lag = min_lag; lag < max_lag; ++lag) {
            double rc = r_curve[lag];
            if (rc < 0.35) seen_dip = 1;
            if (seen_dip && rc >= thresh && rc >= r_curve[lag - 1] && rc >= r_curve[lag + 1]) {
                best_r = rc;
                best_lag = lag;
                break;
            }
        }
        if (best_lag == 0) {
            for (int lag = min_lag; lag <= max_lag; ++lag) {
                if (r_curve[lag] > best_r) {
                    best_r = r_curve[lag];
                    best_lag = lag;
                }
            }
        }
    }

    int32_t harm_perm = (int32_t)(best_r * 1000.0 + 0.5);
    if (harm_perm < 0) harm_perm = 0;
    if (harm_perm > 1000) harm_perm = 1000;

    int32_t f0_hz = (best_lag > 0 && harm_perm >= 210) ? (sr / best_lag) : 0;
    int32_t fm_slope_hz_s = 0;
    if (f0_hz > 0 && g_bio_cortex.prev_f0_hz > 0 && frame_dur_sec > 0.002) {
        fm_slope_hz_s = (int32_t)(((double)(f0_hz - g_bio_cortex.prev_f0_hz)) / frame_dur_sec);
        int32_t sign = (fm_slope_hz_s > 350) ? 1 : ((fm_slope_hz_s < -350) ? -1 : 0);
        if (sign != 0 && g_bio_cortex.prev_slope_sign != 0 && sign != g_bio_cortex.prev_slope_sign) {
            g_bio_cortex.fm_reversal_accum += 2;
        } else if (g_bio_cortex.fm_reversal_accum > 0) {
            g_bio_cortex.fm_reversal_accum--;
        }
        if (sign != 0) g_bio_cortex.prev_slope_sign = sign;
    }
    if (f0_hz > 0) g_bio_cortex.prev_f0_hz = f0_hz;

    /* 4. Multi-Hypothesis Bio-Acoustic & Environmental Sound Determination */
    int32_t sound_code = 0;
    int32_t family_code = 0;
    int32_t conf_perm = 340;
    int32_t abs_fm = (fm_slope_hz_s < 0) ? -fm_slope_hz_s : fm_slope_hz_s;

    if (f0_hz >= 1200 && harm_perm >= 360 && (bird_share + hf_share) > 0.34) {
        /* Avian Syringeal Vocalization: Bird Chirp/Song vs Rapid Trill */
        family_code = 3;
        if (g_bio_cortex.fm_reversal_accum >= 3) {
            sound_code = 8; /* BIRD_TRILL_WARBLE */
            conf_perm = 620 + (harm_perm / 4);
        } else {
            sound_code = 7; /* BIRD_CHIRP_SONG */
            conf_perm = 580 + (harm_perm / 4) + ((abs_fm > 1200) ? 110 : 0);
        }
    } else if (harm_perm < 270 && centroid_hz >= 2500 && (hf_share + bird_share) > 0.52 && zcr_perm > 160) {
        if (crest > 4.2 && peakiness < 2.6) {
            /* Stochastic broadband micro-impulses -> Rain / Water Patter */
            sound_code = 12; /* RAIN_WATER_PATTER */
            family_code = 5;
            conf_perm = 610 + (int32_t)((hf_share + bird_share) * 240.0);
        } else {
            /* Sustained broadband HF fricative turbulence -> Feline Hiss */
            sound_code = 6; /* CAT_HISS */
            family_code = 2;
            conf_perm = 640 + (int32_t)(hf_share * 260.0);
        }
    } else if (am_purr_perm >= 220 && centroid_hz <= 520 && lf_share >= 0.48 && f0_hz <= 190) {
        if (centroid_hz <= 290 && crest < 3.5) {
            /* Rhythmic 22-32 Hz laryngeal AM rumble -> Cat Purr */
            sound_code = 5; /* CAT_PURR */
            family_code = 2;
            conf_perm = 620 + (am_purr_perm / 3);
        } else {
            /* Sub-harmonic low laryngeal growl -> Dog Growl */
            sound_code = 2; /* DOG_GROWL */
            family_code = 1;
            conf_perm = 600 + (am_purr_perm / 3);
        }
    } else if (f0_hz >= 330 && f0_hz <= 1050 && harm_perm >= 450 && mf_share >= 0.34) {
        if (f0_hz >= 420 && abs_fm >= 260 && crest < 4.1) {
            /* Arched harmonic formant contour -> Cat Meow */
            sound_code = 4; /* CAT_MEOW */
            family_code = 2;
            conf_perm = 610 + (harm_perm / 4);
        } else if (harm_perm >= 650 && abs_fm < 350 && syllable_ms >= 120) {
            /* High-harmonicity sustained whine/howl -> Dog Whine / Howl */
            sound_code = 3; /* DOG_WHINE_HOWL */
            family_code = 1;
            conf_perm = 590 + (harm_perm / 4);
        } else {
            /* Raspy nasal MF harmonic stack -> Corvid Caw */
            sound_code = 9; /* BIRD_CORVID_CAW */
            family_code = 3;
            conf_perm = 540 + (harm_perm / 5);
        }
    } else if (((f0_hz >= 115 && f0_hz <= 460) || centroid_hz >= 340) && crest >= 3.35 && syllable_ms <= 340 && (mf_share + lf_share) >= 0.58) {
        /* Sharp plosive vocal burst with 140..450 Hz bark formants -> Dog Bark */
        sound_code = 1; /* DOG_BARK */
        family_code = 1;
        conf_perm = 620 + (int32_t)((crest - 3.0) * 65.0);
    } else if (f0_hz >= 82 && f0_hz <= 325 && harm_perm >= 360 && mf_share >= 0.34 && (abs_fm >= 60 || peakiness < 6.8)) {
        /* Syllabic fundamental 85..310 Hz + F1/F2 vocal tract formants -> Human Speech */
        sound_code = 10; /* HUMAN_SPEECH_FORMANT */
        family_code = 4;
        conf_perm = 600 + (harm_perm / 4);
    } else if (harm_perm < 290 && lf_share >= 0.56 && centroid_hz < 460) {
        /* Pink/brown LF airflow continuum -> Wind Shear / Breeze */
        sound_code = 11; /* WIND_TURBULENCE */
        family_code = 5;
        conf_perm = 590 + (int32_t)(lf_share * 260.0);
    } else if (harm_perm >= 480 && abs_fm < 90 && peakiness >= 5.0) {
        /* Phase-locked stationary carrier -> Mechanical Rotating Machine */
        sound_code = 13; /* MECHANICAL_ROTATING */
        family_code = 6;
        conf_perm = 630 + (harm_perm / 4);
    } else if (lf_share >= 0.50 && f0_hz >= 65 && f0_hz <= 175) {
        sound_code = 2; /* DOG_GROWL */
        family_code = 1;
        conf_perm = 520;
    } else {
        sound_code = (mf_share > lf_share) ? 10 : 11;
        family_code = (sound_code == 10) ? 4 : 5;
        conf_perm = 430;
    }

    if (conf_perm > 985) conf_perm = 985;
    if (conf_perm < 250) conf_perm = 250;

    g_bio_cortex.smoothed_code = sound_code;
    g_bio_cortex.smoothed_conf = conf_perm;

    out_bio10[0] = sound_code;
    out_bio10[1] = conf_perm;
    out_bio10[2] = f0_hz;
    out_bio10[3] = fm_slope_hz_s;
    out_bio10[4] = harm_perm;
    out_bio10[5] = centroid_hz;
    out_bio10[6] = am_purr_perm;
    out_bio10[7] = family_code;
    out_bio10[8] = syllable_ms;
    out_bio10[9] = 0;
}

#ifndef SENVIA_HOST_TEST
JNIEXPORT jintArray JNICALL
Java_com_senvia_workspace_audio_EngineEarBridge_nativeComputeBands16AtRate(
    JNIEnv* env,
    jclass clazz,
    jshortArray pcmArray,
    jint length,
    jint sampleRateHz
) {
    (void)clazz;
    jintArray result = (*env)->NewIntArray(env, 16);
    if (!result) return NULL;
    int32_t bands[16] = {0};
    if (pcmArray != NULL && length > 0) {
        jshort* elems = (*env)->GetShortArrayElements(env, pcmArray, NULL);
        if (elems) {
            senvia_engine_ear_bands16_sr_raw((const int16_t*)elems, (size_t)length, (int32_t)sampleRateHz, bands);
            (*env)->ReleaseShortArrayElements(env, pcmArray, elems, JNI_ABORT);
        }
    }
    (*env)->SetIntArrayRegion(env, result, 0, 16, bands);
    return result;
}

JNIEXPORT jintArray JNICALL
Java_com_senvia_workspace_audio_EngineEarBridge_nativeComputeBands16(
    JNIEnv* env,
    jclass clazz,
    jshortArray pcmArray,
    jint length
) {
    (void)clazz;
    jintArray result = (*env)->NewIntArray(env, 16);
    if (!result) return NULL;
    int32_t bands[16] = {0};
    if (pcmArray != NULL && length > 0) {
        jshort* elems = (*env)->GetShortArrayElements(env, pcmArray, NULL);
        if (elems) {
            senvia_engine_ear_bands16_raw((const int16_t*)elems, (size_t)length, bands);
            (*env)->ReleaseShortArrayElements(env, pcmArray, elems, JNI_ABORT);
        }
    }
    (*env)->SetIntArrayRegion(env, result, 0, 16, bands);
    return result;
}

JNIEXPORT jintArray JNICALL
Java_com_senvia_workspace_audio_EngineEarBridge_nativeAnalyzePcm(
    JNIEnv* env,
    jclass clazz,
    jshortArray pcmArray,
    jint length
) {
    (void)clazz;
    jintArray result = (*env)->NewIntArray(env, 6);
    if (!result) return NULL;
    int32_t metrics[6] = {0, 300, 250, 0, 0, 0};
    if (pcmArray != NULL && length > 0) {
        jshort* elems = (*env)->GetShortArrayElements(env, pcmArray, NULL);
        if (elems) {
            senvia_engine_ear_eval_raw((const int16_t*)elems, (size_t)length, metrics);
            (*env)->ReleaseShortArrayElements(env, pcmArray, elems, JNI_ABORT);
        }
    }
    (*env)->SetIntArrayRegion(env, result, 0, 6, metrics);
    return result;
}

JNIEXPORT jintArray JNICALL
Java_com_senvia_workspace_audio_EngineEarBridge_nativeAnalyzePcmV105(
    JNIEnv* env,
    jclass clazz,
    jshortArray pcmArray,
    jint length
) {
    (void)clazz;
    jintArray result = (*env)->NewIntArray(env, 10);
    if (!result) return NULL;
    int32_t metrics[10] = {0, 300, 250, 0, 0, 0, 334, 333, 333, 0};
    if (pcmArray != NULL && length > 0) {
        jshort* elems = (*env)->GetShortArrayElements(env, pcmArray, NULL);
        if (elems) {
            senvia_engine_ear_eval_v105_raw((const int16_t*)elems, (size_t)length, metrics);
            (*env)->ReleaseShortArrayElements(env, pcmArray, elems, JNI_ABORT);
        }
    }
    (*env)->SetIntArrayRegion(env, result, 0, 10, metrics);
    return result;
}

JNIEXPORT jintArray JNICALL
Java_com_senvia_workspace_audio_EngineEarBridge_nativeEvaluateDeterminism(
    JNIEnv* env,
    jclass clazz,
    jshortArray pcmArray,
    jint length,
    jintArray bands16Array
) {
    (void)clazz;
    jintArray result = (*env)->NewIntArray(env, 12);
    if (!result) return NULL;
    int32_t out_det[12] = {0};
    int32_t bands[16] = {0};
    int has_bands = 0;
    if (bands16Array != NULL && (*env)->GetArrayLength(env, bands16Array) >= 16) {
        (*env)->GetIntArrayRegion(env, bands16Array, 0, 16, bands);
        has_bands = 1;
    }
    if (pcmArray != NULL && length > 0) {
        jshort* elems = (*env)->GetShortArrayElements(env, pcmArray, NULL);
        if (elems) {
            senvia_engine_ear_determinism_raw(
                (const int16_t*)elems,
                (size_t)length,
                has_bands ? bands : NULL,
                out_det
            );
            (*env)->ReleaseShortArrayElements(env, pcmArray, elems, JNI_ABORT);
        }
    }
    (*env)->SetIntArrayRegion(env, result, 0, 12, out_det);
    return result;
}

JNIEXPORT jstring JNICALL
Java_com_senvia_workspace_audio_EngineEarBridge_nativePollOntologicalPrompt(
    JNIEnv* env,
    jclass clazz
) {
    (void)clazz;
    char buf[512];
    senvia_engine_ear_format_prompt_raw(buf, sizeof(buf));
    return (*env)->NewStringUTF(env, buf);
}

JNIEXPORT void JNICALL
Java_com_senvia_workspace_audio_EngineEarBridge_nativeAcknowledgeHazard(
    JNIEnv* env,
    jclass clazz
) {
    (void)env;
    (void)clazz;
    senvia_engine_ear_ack_hazard_raw();
}

JNIEXPORT jshortArray JNICALL
Java_com_senvia_workspace_audio_EngineEarBridge_nativeSynthesizeFormantTts(
    JNIEnv* env,
    jclass clazz,
    jstring textStr,
    jfloat pitchHz,
    jfloat speed,
    jfloat cyanClinical,
    jfloat goldWarmth,
    jfloat rustUrgency
) {
    (void)clazz;
    if (!textStr) return (*env)->NewShortArray(env, 0);
    const char* utf = (*env)->GetStringUTFChars(env, textStr, NULL);
    if (!utf) return (*env)->NewShortArray(env, 0);

    const size_t max_samples = 48000 * 24;
    int16_t* buf = (int16_t*)malloc(max_samples * sizeof(int16_t));
    if (!buf) {
        (*env)->ReleaseStringUTFChars(env, textStr, utf);
        return (*env)->NewShortArray(env, 0);
    }

    size_t count = senvia_tts_synth_raw(utf, pitchHz, speed, cyanClinical, goldWarmth, rustUrgency, buf, max_samples);
    (*env)->ReleaseStringUTFChars(env, textStr, utf);

    jshortArray out = (*env)->NewShortArray(env, (jsize)count);
    if (out && count > 0) {
        (*env)->SetShortArrayRegion(env, out, 0, (jsize)count, (const jshort*)buf);
    }
    free(buf);
    return out;
}

JNIEXPORT jintArray JNICALL
Java_com_senvia_workspace_audio_EngineEarBridge_nativeComputeModulatorBars(
    JNIEnv* env,
    jclass clazz,
    jshortArray pcmArr,
    jint offset,
    jint windowLen
) {
    (void)clazz;
    jint bars[3] = {0, 0, 0};
    if (pcmArr && offset >= 0 && windowLen > 0) {
        jsize total = (*env)->GetArrayLength(env, pcmArr);
        if (offset < total) {
            jsize win = windowLen;
            if (offset + win > total) win = total - offset;
            int16_t stack_buf[4096];
            if (win > 4096) win = 4096;
            (*env)->GetShortArrayRegion(env, pcmArr, offset, win, stack_buf);
            int32_t raw3[3] = {0, 0, 0};
            senvia_tts_compute_modulator_bars_raw(stack_buf, (size_t)win, 0, (size_t)win, raw3);
            bars[0] = raw3[0];
            bars[1] = raw3[1];
            bars[2] = raw3[2];
        }
    }
    jintArray out = (*env)->NewIntArray(env, 3);
    if (out) {
        (*env)->SetIntArrayRegion(env, out, 0, 3, bars);
    }
    return out;
}

JNIEXPORT jintArray JNICALL
Java_com_senvia_workspace_audio_EngineEarBridge_nativeEvaluateOpticalSpoofQ16(
    JNIEnv* env,
    jclass clazz,
    jintArray prevPatchArray,
    jintArray currPatchArray,
    jint auralRmsPermille
) {
    (void)clazz;
    jintArray result = (*env)->NewIntArray(env, 4);
    if (!result) return NULL;
    int32_t out_q16[4] = {0, 0, 1000, 0};
    if (prevPatchArray != NULL && currPatchArray != NULL &&
        (*env)->GetArrayLength(env, prevPatchArray) >= 64 &&
        (*env)->GetArrayLength(env, currPatchArray) >= 64) {
        int32_t prev64[64] = {0};
        int32_t curr64[64] = {0};
        (*env)->GetIntArrayRegion(env, prevPatchArray, 0, 64, prev64);
        (*env)->GetIntArrayRegion(env, currPatchArray, 0, 64, curr64);
        senvia_engine_ear_optical_spoof_q16_raw(prev64, curr64, (int32_t)auralRmsPermille, out_q16);
    }
    (*env)->SetIntArrayRegion(env, result, 0, 4, out_q16);
    return result;
}


JNIEXPORT jintArray JNICALL
Java_com_senvia_workspace_audio_EngineEarBridge_nativeEvaluateImportance(
    JNIEnv* env,
    jclass clazz,
    jshortArray pcmArray,
    jint length,
    jintArray bands16Array,
    jintArray det12Array
) {
    (void)clazz;
    jintArray result = (*env)->NewIntArray(env, 10);
    if (!result) return NULL;
    int32_t out_imp[10] = {0};
    int32_t bands[16] = {0};
    int32_t det[12] = {0};
    int has_bands = 0;
    int has_det = 0;
    if (bands16Array != NULL && (*env)->GetArrayLength(env, bands16Array) >= 16) {
        (*env)->GetIntArrayRegion(env, bands16Array, 0, 16, bands);
        has_bands = 1;
    }
    if (det12Array != NULL && (*env)->GetArrayLength(env, det12Array) >= 12) {
        (*env)->GetIntArrayRegion(env, det12Array, 0, 12, det);
        has_det = 1;
    }
    if (pcmArray != NULL && length > 0) {
        jshort* elems = (*env)->GetShortArrayElements(env, pcmArray, NULL);
        if (elems) {
            senvia_engine_ear_evaluate_importance_raw(
                (const int16_t*)elems,
                (size_t)length,
                has_bands ? bands : NULL,
                has_det ? det : NULL,
                out_imp
            );
            (*env)->ReleaseShortArrayElements(env, pcmArray, elems, JNI_ABORT);
        }
    }
    (*env)->SetIntArrayRegion(env, result, 0, 10, out_imp);
    return result;
}

JNIEXPORT jint JNICALL
Java_com_senvia_workspace_audio_EngineEarBridge_nativeConsolidateEngrams(
    JNIEnv* env,
    jclass clazz
) {
    (void)env;
    (void)clazz;
    return (jint)senvia_sound_engine_consolidate_engrams_raw();
}

JNIEXPORT jint JNICALL
Java_com_senvia_workspace_audio_EngineEarBridge_nativePruneWeakEngrams(
    JNIEnv* env,
    jclass clazz
) {
    (void)env;
    (void)clazz;
    return (jint)senvia_sound_engine_prune_weak_engrams_raw();
}

JNIEXPORT void JNICALL
Java_com_senvia_workspace_audio_EngineEarBridge_nativeResetEngrams(
    JNIEnv* env,
    jclass clazz
) {
    (void)env;
    (void)clazz;
    senvia_engine_ear_reset_engrams_raw();
}

JNIEXPORT jstring JNICALL
Java_com_senvia_workspace_audio_EngineEarBridge_nativeFormatEngramRegistry(
    JNIEnv* env,
    jclass clazz
) {
    (void)clazz;
    char buf[2048];
    senvia_engine_ear_format_engrams_raw(buf, sizeof(buf));
    return (*env)->NewStringUTF(env, buf);
}


JNIEXPORT jintArray JNICALL
Java_com_senvia_workspace_audio_EngineEarBridge_nativeEvaluateTemporalDelta(
    JNIEnv* env,
    jclass clazz,
    jshortArray pcmArray,
    jint length,
    jintArray bands16Array,
    jint sampleRateHz
) {
    (void)clazz;
    jintArray result = (*env)->NewIntArray(env, 10);
    if (!result) return NULL;
    int32_t out_temp[10] = {0};
    int32_t bands[16] = {0};
    int has_bands = 0;
    if (bands16Array != NULL && (*env)->GetArrayLength(env, bands16Array) >= 16) {
        (*env)->GetIntArrayRegion(env, bands16Array, 0, 16, bands);
        has_bands = 1;
    }
    if (pcmArray != NULL && length > 0) {
        jshort* elems = (*env)->GetShortArrayElements(env, pcmArray, NULL);
        if (elems) {
            senvia_engine_ear_temporal_delta_raw(
                (const int16_t*)elems,
                (size_t)length,
                has_bands ? bands : NULL,
                (int32_t)sampleRateHz,
                out_temp
            );
            (*env)->ReleaseShortArrayElements(env, pcmArray, elems, JNI_ABORT);
        }
    }
    (*env)->SetIntArrayRegion(env, result, 0, 10, out_temp);
    return result;
}

JNIEXPORT void JNICALL
Java_com_senvia_workspace_audio_EngineEarBridge_nativeResetTemporalState(
    JNIEnv* env,
    jclass clazz
) {
    (void)env;
    (void)clazz;
    senvia_engine_ear_reset_temporal_raw();
}


JNIEXPORT jintArray JNICALL
Java_com_senvia_workspace_audio_EngineEarBridge_nativeEvaluateMechanicSequence(
    JNIEnv* env,
    jclass clazz,
    jshortArray pcmArray,
    jint length,
    jintArray bands16Array,
    jint sampleRateHz
) {
    (void)clazz;
    jintArray result = (*env)->NewIntArray(env, 14);
    if (!result) return NULL;
    int32_t out_mech[14] = {0};
    int32_t bands[16] = {0};
    int has_bands = 0;
    if (bands16Array != NULL && (*env)->GetArrayLength(env, bands16Array) >= 16) {
        (*env)->GetIntArrayRegion(env, bands16Array, 0, 16, bands);
        has_bands = 1;
    }
    if (pcmArray != NULL && length > 0) {
        jshort* elems = (*env)->GetShortArrayElements(env, pcmArray, NULL);
        if (elems) {
            senvia_engine_ear_eval_mechanic_sequence_raw(
                (const int16_t*)elems,
                (size_t)length,
                has_bands ? bands : NULL,
                (int32_t)sampleRateHz,
                out_mech
            );
            (*env)->ReleaseShortArrayElements(env, pcmArray, elems, JNI_ABORT);
        }
    }
    (*env)->SetIntArrayRegion(env, result, 0, 14, out_mech);
    return result;
}

JNIEXPORT jstring JNICALL
Java_com_senvia_workspace_audio_EngineEarBridge_nativeFormatPhraseRibbon(
    JNIEnv* env,
    jclass clazz
) {
    (void)clazz;
    char buf[512];
    senvia_engine_ear_format_phrase_ribbon_raw(buf, sizeof(buf));
    return (*env)->NewStringUTF(env, buf);
}

JNIEXPORT void JNICALL
Java_com_senvia_workspace_audio_EngineEarBridge_nativeResetMechanicState(
    JNIEnv* env,
    jclass clazz
) {
    (void)env;
    (void)clazz;
    senvia_engine_ear_reset_mechanic_raw();
}


JNIEXPORT void JNICALL
Java_com_senvia_workspace_audio_EngineEarBridge_nativeSelectMechanicProfileSlot(
    JNIEnv* env,
    jclass clazz,
    jint slotIdx,
    jint domainCode
) {
    (void)env;
    (void)clazz;
    senvia_engine_ear_select_profile_slot_raw((int32_t)slotIdx, (int32_t)domainCode);
}

JNIEXPORT void JNICALL
Java_com_senvia_workspace_audio_EngineEarBridge_nativeClearMechanicProfileSlot(
    JNIEnv* env,
    jclass clazz,
    jint slotIdx
) {
    (void)env;
    (void)clazz;
    senvia_engine_ear_clear_profile_slot_raw((int32_t)slotIdx);
}


JNIEXPORT jintArray JNICALL
Java_com_senvia_workspace_audio_EngineEarBridge_nativeEvaluateBioSpectralCortex(
    JNIEnv* env,
    jclass clazz,
    jshortArray pcmArray,
    jint length,
    jintArray bands16Array,
    jint sampleRateHz
) {
    (void)clazz;
    jintArray result = (*env)->NewIntArray(env, 10);
    if (!result) return NULL;
    int32_t out_bio[10] = {0};
    int32_t bands[16] = {0};
    int has_bands = 0;
    if (bands16Array != NULL && (*env)->GetArrayLength(env, bands16Array) >= 16) {
        (*env)->GetIntArrayRegion(env, bands16Array, 0, 16, bands);
        has_bands = 1;
    }
    if (pcmArray != NULL && length > 0) {
        jshort* elems = (*env)->GetShortArrayElements(env, pcmArray, NULL);
        if (elems) {
            senvia_engine_ear_eval_biospectral_raw(
                (const int16_t*)elems,
                (size_t)length,
                has_bands ? bands : NULL,
                (int32_t)sampleRateHz,
                out_bio
            );
            (*env)->ReleaseShortArrayElements(env, pcmArray, elems, JNI_ABORT);
        }
    }
    (*env)->SetIntArrayRegion(env, result, 0, 10, out_bio);
    return result;
}

JNIEXPORT void JNICALL
Java_com_senvia_workspace_audio_EngineEarBridge_nativeResetBioSpectralState(
    JNIEnv* env,
    jclass clazz,
    jint settleFrames
) {
    (void)env;
    (void)clazz;
    senvia_engine_ear_reset_biospectral_raw((int32_t)settleFrames);
}

#endif

/* 4-Stage Cascaded First-Order All-Pass LFO Phaser (v1.7.4) */
void senvia_dsp_phaser4_process_block(
    int16_t* pcm,
    size_t frames,
    double sample_rate_hz,
    double phaser_mix01,
    double rate_hz,
    double feedback
) {
    if (!pcm || frames == 0 || phaser_mix01 <= 0.01) return;
    static double s_lfo_phase = 0.0;
    static double s_x[4] = {0.0, 0.0, 0.0, 0.0};
    static double s_y[4] = {0.0, 0.0, 0.0, 0.0};
    static double s_fb = 0.0;
    double sr = (sample_rate_hz > 8000.0) ? sample_rate_hz : 44100.0;
    double mix = (phaser_mix01 > 1.0) ? 1.0 : phaser_mix01;
    double fb = (feedback > 0.85) ? 0.85 : (feedback < 0.0 ? 0.0 : feedback);
    double inc = (rate_hz > 0.05 ? rate_hz : 0.55) / sr;
    for (size_t i = 0; i < frames; ++i) {
        s_lfo_phase += inc;
        if (s_lfo_phase >= 1.0) s_lfo_phase -= 1.0;
        double sw = 0.5 + 0.5 * sin(2.0 * M_PI * s_lfo_phase);
        double f_notch = 260.0 + sw * sw * 3140.0;
        double t = tan(M_PI * f_notch / sr);
        double a1 = (1.0 - t) / (1.0 + t);
        double dry = (double)pcm[i] / 32768.0;
        double stg = dry + s_fb * fb;
        if (stg > 1.6) stg = 1.6;
        if (stg < -1.6) stg = -1.6;
        for (int k = 0; k < 4; ++k) {
            double yn = a1 * stg + s_x[k] - a1 * s_y[k];
            s_x[k] = stg;
            s_y[k] = yn;
            stg = yn;
        }
        s_fb = stg;
        double out = dry * (1.0 - mix * 0.42) + stg * (mix * 0.68);
        if (out > 0.98) out = 0.98;
        if (out < -0.98) out = -0.98;
        pcm[i] = (int16_t)(out * 32760.0);
    }
}
