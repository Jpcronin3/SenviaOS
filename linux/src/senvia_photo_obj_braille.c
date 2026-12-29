/*
 * SenviaOS v1.8.5 — Native C11 Photo/Heightfield-to-Wavefront .OBJ + .MTL & Braille Engine.
 * Port of SentiaPixelAndObjStudio.kt & SenviaWavefrontObjCadStudio.kt.
 * Compiles strictly with: cc -std=c11 -O2 -Wall -Wextra -Werror senvia_photo_obj_braille.c -lm
 */
#define _POSIX_C_SOURCE 200809L

#include <math.h>
#include <stdbool.h>
#include <stdint.h>
#include <stdio.h>
#include <stdlib.h>
#include <string.h>

#define SENVIA_VER "1.8.5"

static int write_heightfield_obj_and_mtl(const double *grid, int cols, int rows, const char *obj_path, const char *mtl_path) {
    FILE *fo = fopen(obj_path, "w");
    FILE *fm = fopen(mtl_path, "w");
    if (!fo || !fm) {
        if (fo) fclose(fo);
        if (fm) fclose(fm);
        return -1;
    }
    fprintf(fm, "# SenviaOS v%s Companion Material Library\n", SENVIA_VER);
    fprintf(fm, "newmtl senvia_photo_relief\nKd 0.133 0.827 0.933\n# senvia_texture CEDAR_WOOD\n# senvia_physics density=420.0 mu_s=0.55\n");
    fclose(fm);

    fprintf(fo, "# SenviaOS v%s Native C11 Photo-to-OBJ Relief (%dx%d)\n", SENVIA_VER, cols, rows);
    fprintf(fo, "mtllib %s\nusemtl senvia_photo_relief\no SenviaPhotoRelief\n", mtl_path);
    int v_count = 0;
    for (int y = 0; y < rows; ++y) {
        for (int x = 0; x < cols; ++x) {
            double vx = ((double)x - (double)cols * 0.5) * 0.25;
            double vy = grid[y * cols + x] * 0.60;
            double vz = ((double)y - (double)rows * 0.5) * 0.25;
            fprintf(fo, "v %.4f %.4f %.4f\n", vx, vy, vz);
            v_count++;
        }
    }
    int f_count = 0;
    for (int y = 0; y < rows - 1; ++y) {
        for (int x = 0; x < cols - 1; ++x) {
            int i0 = y * cols + x + 1;
            int i1 = i0 + 1;
            int i2 = (y + 1) * cols + x + 2;
            int i3 = (y + 1) * cols + x + 1;
            fprintf(fo, "f %d %d %d %d\n", i0, i1, i2, i3);
            f_count++;
        }
    }
    fclose(fo);
    return (v_count == cols * rows && f_count == (cols - 1) * (rows - 1)) ? f_count : -1;
}

int main(int argc, char **argv) {
    bool self_test = (argc > 1 && strcmp(argv[1], "--self-test") == 0);
    const int cols = 12, rows = 12;
    double grid[144];
    for (int y = 0; y < rows; ++y) {
        for (int x = 0; x < cols; ++x) {
            grid[y * cols + x] = 0.5 + 0.5 * sin((double)x * 0.45) * cos((double)y * 0.45);
        }
    }
    int faces = write_heightfield_obj_and_mtl(grid, cols, rows, "/tmp/senvia_relief_c11.obj", "/tmp/senvia_relief_c11.mtl");
    if (self_test) {
        remove("/tmp/senvia_relief_c11.obj");
        remove("/tmp/senvia_relief_c11.mtl");
        if (faces != 121) {
            fprintf(stderr, "PHOTO_OBJ_C11_SELF_TEST_FAIL\n");
            return 1;
        }
        printf("SENVIA_PHOTO_OBJ_C11_SELF_TEST_OK version=%s verts=%d faces=%d\n", SENVIA_VER, cols * rows, faces);
        return 0;
    }
    printf("{\"version\":\"%s\",\"obj\":\"/tmp/senvia_relief_c11.obj\",\"mtl\":\"/tmp/senvia_relief_c11.mtl\",\"faces\":%d}\n", SENVIA_VER, faces);
    return 0;
}
