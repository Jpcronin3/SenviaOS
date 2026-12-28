#include "environment.h"
#include "console.h"

// Simple strcmp replacement to avoid external string library dependency inside raw kernel
static int mystrcmp(const char *s1, const char *s2) {
    while (*s1 && (*s1 == *s2)) {
        s1++;
        s2++;
    }
    return *(const unsigned char*)s1 - *(const unsigned char*)s2;
}

void env_init(void) {
    console_puts("⟐ ROOM: GRID 16x16, ROOT /glyphs /seeds /grove /totems /links\n");
}

static void ritual_seed(void) {
    console_puts("⟐ SEED: new environment snapshot\n");
    console_draw_grid_ascii();
}

static void ritual_grove(void) {
    console_puts("⟐ GROVE: archive view\n");
}

static void ritual_totem(void) {
    console_puts("⟐ TOTEM: deathmask snapshot\n");
    console_draw_grid_graphics();
}

void env_ritual(const char *word) {
    if (!word || !word[0]) return;

    if (!mystrcmp(word, "SEED")) ritual_seed();
    else if (!mystrcmp(word, "GROVE")) ritual_grove();
    else if (!mystrcmp(word, "TOTEM")) ritual_totem();
    else console_puts("⟐ UNKNOWN RITUAL\n");
}
