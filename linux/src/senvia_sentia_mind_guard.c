/*
 * SenviaOS v1.8.4 — Native C11 Sentia Situational Mind, Healthy Braille Heart,
 * Grove Artifact Pinning/Domain Filter, SenviaGuard Fail-Closed Policy & OBD-II PID Decoder.
 * Port of SentiaSituationalMindAndUserState.kt, SenviaGuardPolicyV3 & SenviaObdEngine.kt.
 * Compiles strictly with: cc -std=c11 -O2 -Wall -Wextra -Werror senvia_sentia_mind_guard.c -lm
 */
#define _POSIX_C_SOURCE 200809L

#include <math.h>
#include <stdbool.h>
#include <stdint.h>
#include <stdio.h>
#include <stdlib.h>
#include <string.h>

#define SENVIA_VER "1.8.4"

typedef struct {
    const char *id;
    const char *domain;
    const char *title;
    bool pinned;
} GroveArtifact;

static bool guard_evaluate_policy(const char *host, int port, bool saved_allow, const char **reason_out) {
    if (port <= 0 || port > 65535) {
        *reason_out = "INVALID_CANONICAL_PORT";
        return false;
    }
    if (!host || host[0] == '\0' || strcmp(host, "0.0.0.0") == 0 || strcmp(host, "169.254.169.254") == 0) {
        *reason_out = "DESTINATION_CONTAINMENT_BLOCK";
        return false;
    }
    if (strcmp(host, "127.0.0.1") == 0 && port >= 8095 && port <= 8105) {
        *reason_out = "SENVIA_LOCAL_LOOPBACK_ALLOW";
        return true;
    }
    if (saved_allow) {
        *reason_out = "USER_RULE_PASSED_CONTAINMENT";
        return true;
    }
    *reason_out = "DEFAULT_FAIL_CLOSED";
    return false;
}

static double decode_obd_rpm(uint8_t a, uint8_t b) {
    return (double)(((unsigned int)a * 256U) + (unsigned int)b) / 4.0;
}

static int decode_obd_coolant_c(uint8_t a) {
    return (int)a - 40;
}

static void print_braille_heart(int cols, int rows, FILE *out) {
    static const int DOTS[8][3] = {
        {0, 0, 1}, {0, 1, 2}, {0, 2, 4}, {0, 3, 64},
        {1, 0, 8}, {1, 1, 16}, {1, 2, 32}, {1, 3, 128}
    };
    int w = cols * 2;
    int h = rows * 4;
    for (int cy = 0; cy < h; cy += 4) {
        for (int cx = 0; cx < w; cx += 2) {
            int mask = 0;
            for (int k = 0; k < 8; ++k) {
                int px = cx + DOTS[k][0];
                int py = cy + DOTS[k][1];
                double x = (2.0 * ((double)px + 0.5) / (double)w - 1.0) * 1.35;
                double y = (1.0 - 2.0 * ((double)py + 0.5) / (double)h) * 1.35;
                double u = x * x + y * y - 1.0;
                double v = u * u * u - x * x * y * y * y;
                if (v <= 0.0) mask |= DOTS[k][2];
            }
            unsigned int cp = 0x2800U + (unsigned int)mask;
            fputc((int)(0xE0U | ((cp >> 12) & 0x0FU)), out);
            fputc((int)(0x80U | ((cp >> 6) & 0x3FU)), out);
            fputc((int)(0x80U | (cp & 0x3FU)), out);
        }
        fputc('\n', out);
    }
}

int main(int argc, char **argv) {
    bool self_test = false;
    bool show_heart = false;
    for (int i = 1; i < argc; ++i) {
        if (strcmp(argv[i], "--self-test") == 0) self_test = true;
        else if (strcmp(argv[i], "--heart") == 0) show_heart = true;
    }

    if (show_heart) {
        print_braille_heart(16, 8, stdout);
        return 0;
    }

    GroveArtifact catalog[4] = {
        {"quadrivium:12lvl", "MATH", "12-Level Quadrivium Kernel", true},
        {"euclid:I.Post.1", "MATH", "Euclid Postulate 1", false},
        {"sanctuary:tea", "PHYSICS", "Sanctuary Matcha Thermal Schema", true},
        {"security:guard-v3", "SECURITY", "SenviaGuard Fail-Closed Policy", false}
    };
    int math_matches = 0;
    for (int i = 0; i < 4; ++i) {
        if (catalog[i].pinned || strcmp(catalog[i].domain, "MATH") == 0) math_matches++;
    }

    const char *r1 = NULL, *r2 = NULL, *r3 = NULL;
    bool d1 = guard_evaluate_policy("127.0.0.1", 0, true, &r1);
    bool d2 = guard_evaluate_policy("169.254.169.254", 80, true, &r2);
    bool d3 = guard_evaluate_policy("127.0.0.1", 8096, false, &r3);
    double rpm = decode_obd_rpm(0x0FU, 0xA0U);
    int cool_c = decode_obd_coolant_c(130U);

    if (self_test) {
        if (d1 || d2 || !d3 || math_matches != 3 || fabs(rpm - 1000.0) > 1e-6 || cool_c != 90) {
            fprintf(stderr, "SENTIA_MIND_GUARD_C11_SELF_TEST_FAIL\n");
            return 1;
        }
        printf("SENVIA_MIND_GUARD_C11_SELF_TEST_OK version=%s guard=FAIL_CLOSED obd_rpm=%.1f coolant_c=%d recall=%d\n",
               SENVIA_VER, rpm, cool_c, math_matches);
        return 0;
    }

    printf("{\"version\":\"%s\",\"ascii_state\":\"READY [*]\",\"guard_mode\":\"FAIL_CLOSED\",\"obd_sample_rpm\":%.1f,\"obd_coolant_c\":%d,\"pinned_plus_math\":%d}\n",
           SENVIA_VER, rpm, cool_c, math_matches);
    return 0;
}
