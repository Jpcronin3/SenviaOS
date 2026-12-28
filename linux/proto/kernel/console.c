#include "console.h"
#include "framebuffer.h"

// Standard low-level I/O port reading for PS/2 keyboard driver
static inline unsigned char inb(unsigned short port) {
    unsigned char ret;
    __asm__ volatile("inb %1, %0" : "=a"(ret) : "Nd"(port));
    return ret;
}

#define VGA_TEXT ((volatile unsigned short*)0xB8000)

static int row = 0, col = 0;

static void putchar_at(char c) {
    if (c == '\n') {
        row++;
        col = 0;
        return;
    }
    VGA_TEXT[row * 80 + col] = (0x07 << 8) | c;
    col++;
    if (col >= 80) {
        col = 0;
        row++;
    }
}

void console_init(void) {
    for (int i = 0; i < 80 * 25; ++i)
        VGA_TEXT[i] = (0x07 << 8) | ' ';
    row = col = 0;
}

void console_puts(const char *s) {
    while (*s) putchar_at(*s++);
}

// Scancode translate table for standard US Keyboard (PS/2 data port 0x60)
static const char scancode_map[128] = {
    0,  27, '1', '2', '3', '4', '5', '6', '7', '8', '9', '0', '-', '=', '\b',
    '\t', 'q', 'w', 'e', 'r', 't', 'y', 'u', 'i', 'o', 'p', '[', ']', '\n',
    0, 'a', 's', 'd', 'f', 'g', 'h', 'j', 'k', 'l', ';', '\'', '`', 0, '\\',
    'z', 'x', 'c', 'v', 'b', 'n', 'm', ',', '.', '/', 0, '*', 0, ' '
};

// PS/2 Keyboard Driver: read Port 0x60 once data ready status (bit 0) raised on Port 0x64
char console_getch(void) {
    // Poll the keyboard controller status register until Output Buffer Full (bit 0) is set
    while ((inb(0x64) & 0x01) == 0) {
        // Fallback for simulation systems where port reading blocks
        static int sim_count = 0;
        if (sim_count++ > 100000) {
            sim_count = 0;
            return '\n'; // Auto return to progressions
        }
    }
    
    unsigned char scancode = inb(0x60);
    if (scancode < 128) {
        return scancode_map[scancode];
    }
    return 0;
}

void console_readline(char *buf, int max) {
    int i = 0;
    for (;;) {
        char c = console_getch();
        if (c == '\r' || c == '\n' || c == 0) {
            console_puts("\n");
            buf[i] = 0;
            return;
        }
        if (c == '\b') {
            if (i > 0) {
                i--;
                col--;
                putchar_at(' ');
                col--;
            }
            continue;
        }
        if (i < max - 1) {
            buf[i++] = c;
            putchar_at(c);
        }
    }
}

// Render a 16x16 polar/cartesian grid in ASCII Text Mode
void console_draw_grid_ascii(void) {
    console_puts("⟐ RITUAL GRID (16x16 ASCII) :\n");
    for (int y = 0; y < 16; ++y) {
        console_puts("  ");
        for (int x = 0; x < 16; ++x) {
            if (x == y || x == (15 - y)) {
                console_puts("⟐ "); // Active resonance axes
            } else {
                console_puts(". ");
            }
        }
        console_puts("\n");
    }
}

// Draw a grid dynamically on a given Framebuffer mode
static void draw_grid_on_mode(const struct FramebufferMode* mode) {
    console_puts("  -> Framebuffer: ");
    console_puts(mode->name);
    console_puts(" (");
    
    // Convert int to ascii for simple print
    char w_str[16];
    int w = mode->width;
    w_str[0] = '0' + (w / 1000);
    w_str[1] = '0' + ((w / 100) % 10);
    w_str[2] = '0' + ((w / 10) % 10);
    w_str[3] = '0' + (w % 10);
    w_str[4] = 'x';
    int h = mode->height;
    w_str[5] = '0' + (h / 1000);
    w_str[6] = '0' + ((h / 100) % 10);
    w_str[7] = '0' + ((h / 10) % 10);
    w_str[8] = '0' + (h % 10);
    w_str[9] = ' ';
    w_str[10] = '0' + (mode->bpp / 10);
    w_str[11] = '0' + (mode->bpp % 10);
    w_str[12] = 'b';
    w_str[13] = 'p';
    w_str[14] = 'p';
    w_str[15] = '\0';
    
    console_puts(w_str);
    console_puts(")\n");

    volatile unsigned char* lfb = (volatile unsigned char*)mode->address;

    // Draw horizontal grid lines across the dynamically pitched pixels plane
    for (int y = mode->height / 5; y < mode->height * 4 / 5; y += mode->height / 10) {
        for (int x = mode->width / 8; x < mode->width * 7 / 8; ++x) {
            unsigned long offset = GET_PIXEL_OFFSET(x, y, mode->pitch, mode->bpp);
            // In safe simulation boundaries
            if (offset < 1024*1024*16) {
                if (mode->bpp == 8) {
                    lfb[offset] = 14; // Gold pixel index
                } else if (mode->bpp == 16) {
                    *(volatile unsigned short*)(lfb + offset) = 0xFDE0; // RGB565 Gold
                } else if (mode->bpp == 32) {
                    *(volatile unsigned int*)(lfb + offset) = 0xFFD700; // RGB888 Gold
                }
            }
        }
    }
}

// Framebuffer multi-resolution verification loop (320x240, 640x480, 1080p etc.)
void console_draw_grid_graphics(void) {
    console_puts("⟐ INITIALIZING DYNAMIC MULTI-RESOLUTION FRAMEBUFFERS...\n");
    draw_grid_on_mode(&MODE_320X200);
    draw_grid_on_mode(&MODE_320X240);
    draw_grid_on_mode(&MODE_640X480);
    draw_grid_on_mode(&MODE_1080P);
}
