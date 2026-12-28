/**
 * @file framebuffer.h
 * @brief Dynamic Multi-Resolution Framebuffer Specifications for SenviaOS.
 * @details Supports resolution scaling from legacy Mode Q (320x240) up to 1080p.
 */

#ifndef FRAMEBUFFER_H
#define SENVIA_FRAMEBUFFER_H

#include <stddef.h>

// Framebuffer specification structure
struct FramebufferMode {
    const char* name;
    unsigned short width;
    unsigned short height;
    unsigned char bpp;       // Bits per pixel (8, 16, 24, 32)
    unsigned int pitch;      // Row size in bytes (width * bytes_per_pixel)
    unsigned long address;   // Physical memory address of linear framebuffer (LFB)
};

// Compile-time static constants for standard multi-resolution modes
static const struct FramebufferMode MODE_320X200  = { "VGA_MODE_13H", 320, 200, 8,  320,  0xA0000 };
static const struct FramebufferMode MODE_320X240  = { "MODE_Q_SQUARE", 320, 240, 8,  320,  0xA0000 };
static const struct FramebufferMode MODE_640X480  = { "VESA_640X480",  640, 480, 16, 1280, 0xFD000000 };
static const struct FramebufferMode MODE_1080P    = { "VESA_1080P",   1920, 1080, 32, 7680, 0xE0000000 };

// Macro to calculate pixel memory offset based on screen coordinates and pitch
#define GET_PIXEL_OFFSET(x, y, pitch, bpp) (((y) * (pitch)) + ((x) * ((bpp) / 8)))

#endif // FRAMEBUFFER_H
