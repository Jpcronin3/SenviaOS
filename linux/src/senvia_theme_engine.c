/*
 * SenviaOS v1.8.4 — Native C11 Systemwide Theme & Palette Engine.
 * Direct C11 port of SenviaUiChrome.kt (SenviaThemePreset — all 7 official themes).
 * Emits JSON metadata, CSS custom properties (including Retro CRT scanline flag),
 * and XFCE4 terminalrc palettes with zero external dependencies.
 *
 * Compile: cc -std=c11 -O2 -Wall -Wextra -Werror senvia_theme_engine.c -lm -o build/senvia_theme_engine
 */
#include <stdbool.h>
#include <stdint.h>
#include <stdio.h>
#include <stdlib.h>
#include <string.h>

#define SENVIA_VER "1.8.4"
#define THEME_COUNT 7

typedef struct {
    const char *id;
    const char *xfce_name;
    const char *label;
    const char *bg_hex;
    const char *deep_hex;
    const char *card_top_hex;
    const char *card_bottom_hex;
    const char *primary_hex;
    const char *specular_hex;
    const char *secondary_hex;
    const char *accent_hex;
    const char *muted_hex;
    const char *text_hex;
    bool retro_crt;
} SenviaTheme;

static const SenviaTheme THEMES[THEME_COUNT] = {
    {
        "canopy_cyan", "SenviaOS-Canopy", "Canopy Cyan (Default)",
        "#030B0E", "#071417", "#0D2227", "#061215",
        "#63D5D8", "#A7EAF2", "#1F5E66", "#D9C598", "#486C72", "#E4F9FA",
        false
    },
    {
        "hot_pink", "SenviaOS-HotPink", "Hot Pink",
        "#0D030A", "#180612", "#2B0B20", "#14050E",
        "#FF2E93", "#FF85C2", "#8A1450", "#FF9CEE", "#9E527B", "#FFF0F7",
        false
    },
    {
        "dark_red_duo", "SenviaOS-DarkRed", "Dark Red Duo (Crimson & Oxblood)",
        "#0B0204", "#170508", "#2A080E", "#150307",
        "#C41E3A", "#E35368", "#5C0A16", "#8B1A2B", "#7E3B45", "#FAE8EB",
        false
    },
    {
        "natural_greens", "SenviaOS-NaturalGreens", "Natural Greens (Forest & Sage)",
        "#040B06", "#09160D", "#102617", "#07130B",
        "#68B684", "#A8DEC0", "#265336", "#B7D39C", "#567A61", "#ECF6EE",
        false
    },
    {
        "after_dusk", "SenviaOS-AfterDusk", "After Dusk (Twilight Grey & Fireflies)",
        "#1B1F24", "#242A30", "#2E353D", "#1E2329",
        "#94B4AC", "#C5DBD5", "#434E58", "#E8CA78", "#8896A0", "#E6ECEF",
        false
    },
    {
        "retro_amber_crt", "SenviaOS-RetroAmber", "Retro Amber CRT (Orange & Black)",
        "#030200", "#0D0700", "#1A0E02", "#090400",
        "#FF8C00", "#FFD07B", "#7A3E00", "#FFB000", "#9A5B1A", "#FFE0A3",
        true
    },
    {
        "retro_green_crt", "SenviaOS-RetroGreen", "Retro Green CRT (Phosphor & Black)",
        "#010401", "#031004", "#071F0A", "#020B03",
        "#33FF33", "#99FF99", "#116618", "#66FF66", "#259632", "#CCFFCC",
        true
    }
};

static bool valid_hex7(const char *s) {
    if (!s || strlen(s) != 7 || s[0] != '#') return false;
    for (int i = 1; i < 7; ++i) {
        char c = s[i];
        bool ok = (c >= '0' && c <= '9') || (c >= 'A' && c <= 'F') || (c >= 'a' && c <= 'f');
        if (!ok) return false;
    }
    return true;
}

static const SenviaTheme *find_theme(const char *id) {
    if (!id || !id[0]) return &THEMES[0];
    for (int i = 0; i < THEME_COUNT; ++i) {
        if (strcmp(THEMES[i].id, id) == 0 || strcmp(THEMES[i].xfce_name, id) == 0) {
            return &THEMES[i];
        }
    }
    return &THEMES[0];
}

static void print_theme_json(const SenviaTheme *t) {
    printf("{\"id\":\"%s\",\"xfce_name\":\"%s\",\"label\":\"%s\","
           "\"bg\":\"%s\",\"deep\":\"%s\",\"card_top\":\"%s\",\"card_bottom\":\"%s\","
           "\"primary\":\"%s\",\"specular\":\"%s\",\"secondary\":\"%s\","
           "\"accent\":\"%s\",\"muted\":\"%s\",\"text\":\"%s\",\"retro_crt\":%s}",
           t->id, t->xfce_name, t->label,
           t->bg_hex, t->deep_hex, t->card_top_hex, t->card_bottom_hex,
           t->primary_hex, t->specular_hex, t->secondary_hex,
           t->accent_hex, t->muted_hex, t->text_hex,
           t->retro_crt ? "true" : "false");
}

static void print_css(const SenviaTheme *t) {
    printf(":root {\n"
           "  --sv-bg: %s;\n"
           "  --sv-deep: %s;\n"
           "  --sv-card-top: %s;\n"
           "  --sv-card-bottom: %s;\n"
           "  --sv-primary: %s;\n"
           "  --sv-specular: %s;\n"
           "  --sv-secondary: %s;\n"
           "  --sv-accent: %s;\n"
           "  --sv-muted: %s;\n"
           "  --sv-text: %s;\n"
           "  --sv-crt: %d;\n"
           "}\n",
           t->bg_hex, t->deep_hex, t->card_top_hex, t->card_bottom_hex,
           t->primary_hex, t->specular_hex, t->secondary_hex,
           t->accent_hex, t->muted_hex, t->text_hex,
           t->retro_crt ? 1 : 0);
}

static void print_terminalrc(const SenviaTheme *t) {
    printf("[Configuration]\n"
           "ColorForeground=%s\n"
           "ColorBackground=%s\n"
           "ColorCursor=%s\n"
           "ColorSelectionBackground=%s\n"
           "ColorPalette=%s;#EF4444;#34D399;%s;%s;#E879F9;%s;%s;%s;#F87171;#6EE7B7;%s;%s;#F0ABFC;%s;#FFFFFF\n"
           "FontName=DejaVu Sans Mono 10\n"
           "MiscMenubarDefault=FALSE\n"
           "MiscBordersDefault=TRUE\n"
           "ScrollingLines=4096\n",
           t->text_hex, t->bg_hex, t->primary_hex, t->secondary_hex,
           t->deep_hex, t->accent_hex, t->primary_hex, t->specular_hex,
           t->text_hex, t->muted_hex, t->accent_hex, t->specular_hex, t->primary_hex);
}

static int run_self_test(void) {
    int crt_count = 0;
    for (int i = 0; i < THEME_COUNT; ++i) {
        const SenviaTheme *t = &THEMES[i];
        if (!valid_hex7(t->bg_hex) || !valid_hex7(t->deep_hex) ||
            !valid_hex7(t->card_top_hex) || !valid_hex7(t->card_bottom_hex) ||
            !valid_hex7(t->primary_hex) || !valid_hex7(t->specular_hex) ||
            !valid_hex7(t->secondary_hex) || !valid_hex7(t->accent_hex) ||
            !valid_hex7(t->muted_hex) || !valid_hex7(t->text_hex)) {
            fprintf(stderr, "THEME_HEX_INVALID id=%s\n", t->id);
            return 1;
        }
        if (t->retro_crt) crt_count++;
    }
    if (crt_count != 2) {
        fprintf(stderr, "THEME_CRT_COUNT_MISMATCH got=%d\n", crt_count);
        return 1;
    }
    if (strcmp(find_theme("retro_amber_crt")->primary_hex, "#FF8C00") != 0 ||
        strcmp(find_theme("unknown_theme")->id, "canopy_cyan") != 0) {
        fprintf(stderr, "THEME_LOOKUP_FAIL\n");
        return 1;
    }
    printf("SENVIA_THEME_ENGINE_C11_SELF_TEST_OK version=%s themes=%d crt_presets=%d default=%s\n",
           SENVIA_VER, THEME_COUNT, crt_count, THEMES[0].xfce_name);
    return 0;
}

int main(int argc, char **argv) {
    if (argc > 1 && strcmp(argv[1], "--self-test") == 0) {
        return run_self_test();
    }
    if (argc > 1 && strcmp(argv[1], "--list") == 0) {
        printf("[");
        for (int i = 0; i < THEME_COUNT; ++i) {
            if (i > 0) printf(",");
            print_theme_json(&THEMES[i]);
        }
        printf("]\n");
        return 0;
    }
    if (argc > 2 && strcmp(argv[1], "--get") == 0) {
        print_theme_json(find_theme(argv[2]));
        printf("\n");
        return 0;
    }
    if (argc > 2 && strcmp(argv[1], "--css") == 0) {
        print_css(find_theme(argv[2]));
        return 0;
    }
    if (argc > 2 && strcmp(argv[1], "--terminalrc") == 0) {
        print_terminalrc(find_theme(argv[2]));
        return 0;
    }
    print_theme_json(&THEMES[0]);
    printf("\n");
    return 0;
}
