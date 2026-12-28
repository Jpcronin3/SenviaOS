/*
 * SenviaOS v1.7.8 — Native C11 Sanctuary Grove 12-Level Quadrivium 3D Engine,
 * Real-Calendar Seasonal Phenology, Wavefront .OBJ Exporter & CPU Braille Renderer.
 * Port of GroveQuadriviumGrowthEngine.kt, GroveCoupledSolvers.kt & SentiaAsciiSpatialEngine.kt.
 * Compiles strictly with: cc -std=c11 -O2 -Wall -Wextra -Werror senvia_quadrivium_grove.c -lm
 */
#define _POSIX_C_SOURCE 200809L

#include <math.h>
#include <stdbool.h>
#include <stdint.h>
#include <stdio.h>
#include <stdlib.h>
#include <string.h>
#include <time.h>

#define SENVIA_VER "1.8.1"
#define QUADRIVIUM_MAX_DEPTH 12
#define QUADRIVIUM_MAX_NODES 2048
#define QUADRIVIUM_MAX_EDGES 2048
#define GOLDEN_ANGLE_RAD 2.399963229728653
#define SENVIA_PI 3.14159265358979323846

typedef enum {
    ARCH_CEDAR = 0,
    ARCH_PINE = 1,
    ARCH_CORAL = 2,
    ARCH_ICOSAHEDRON = 3
} QuadriviumArchetype;

typedef struct {
    int id;
    double x, y, z;
    double radius;
    int depth;
    int kind; /* 0=trunk, 1=leader, 2=branch, 3=bud */
} QNode;

typedef struct {
    int a;
    int b;
    int depth;
} QEdge;

typedef struct {
    QuadriviumArchetype archetype;
    uint64_t seed;
    int max_depth;
    int node_count;
    int edge_count;
    uint64_t digest_fnv64;
    QNode nodes[QUADRIVIUM_MAX_NODES];
    QEdge edges[QUADRIVIUM_MAX_EDGES];
} QSnapshot;

static uint64_t lcg_next(uint64_t s) {
    return s * 6364136223846793005ULL + 1442695040888963407ULL;
}

static uint64_t fnv1a_u64(const void *data, size_t len, uint64_t basis) {
    const uint8_t *p = (const uint8_t *)data;
    uint64_t h = basis;
    for (size_t i = 0; i < len; ++i) {
        h ^= (uint64_t)p[i];
        h *= 1099511628211ULL;
    }
    return h;
}

static const char *season_for_doy(int doy, double *foliage_density, double *autumn_gold) {
    if (doy < 80 || doy >= 355) {
        *foliage_density = 0.22;
        *autumn_gold = 0.0;
        return "Winter Solstice / Deep Dormancy";
    }
    if (doy < 172) {
        *foliage_density = 0.68;
        *autumn_gold = 0.05;
        return "Vernal Equinox / Spring Budding";
    }
    if (doy < 266) {
        *foliage_density = 1.00;
        *autumn_gold = 0.0;
        return "Summer Canopy / Full Foliage";
    }
    *foliage_density = 0.58;
    *autumn_gold = 0.85;
    return "Autumn Equinox / Golden Senescence";
}

/* Full tree LOD remains depth 4 at all distances (never pops/grows on approach). */
static int compute_tree_lod_for_distance(double dist_m) {
    (void)dist_m;
    return 4;
}

static int add_node(QSnapshot *snap, double x, double y, double z, double r, int depth, int kind) {
    if (snap->node_count >= QUADRIVIUM_MAX_NODES) return -1;
    int id = snap->node_count++;
    QNode *n = &snap->nodes[id];
    n->id = id;
    n->x = x;
    n->y = y;
    n->z = z;
    n->radius = r;
    n->depth = depth;
    n->kind = kind;
    return id;
}

static void add_edge(QSnapshot *snap, int a, int b, int depth) {
    if (snap->edge_count >= QUADRIVIUM_MAX_EDGES || a < 0 || b < 0) return;
    QEdge *e = &snap->edges[snap->edge_count++];
    e->a = a;
    e->b = b;
    e->depth = depth;
}

static void generate_quadrivium_3d(QSnapshot *snap, QuadriviumArchetype arch, uint64_t seed, int max_depth, double angle_deg, double scale_ratio) {
    memset(snap, 0, sizeof(*snap));
    if (max_depth < 1) max_depth = 1;
    if (max_depth > QUADRIVIUM_MAX_DEPTH) max_depth = QUADRIVIUM_MAX_DEPTH;
    if (scale_ratio < 0.42) scale_ratio = 0.42;
    if (scale_ratio > 0.84) scale_ratio = 0.84;

    snap->archetype = arch;
    snap->seed = seed;
    snap->max_depth = max_depth;

    double ang_rad = angle_deg * (3.14159265358979323846 / 180.0);
    uint64_t rng = seed;

    if (arch == ARCH_ICOSAHEDRON) {
        const double p = 1.618033988749895;
        const double verts[12][3] = {
            {-1, p, 0}, {1, p, 0}, {-1, -p, 0}, {1, -p, 0},
            {0, -1, p}, {0, 1, p}, {0, -1, -p}, {0, 1, -p},
            {p, 0, -1}, {p, 0, 1}, {-p, 0, -1}, {-p, 0, 1}
        };
        const int faces[20][3] = {
            {0, 11, 5}, {0, 5, 1}, {0, 1, 7}, {0, 7, 10}, {0, 10, 11},
            {1, 5, 9}, {5, 11, 4}, {11, 10, 2}, {10, 7, 6}, {7, 1, 8},
            {3, 9, 4}, {3, 4, 2}, {3, 2, 6}, {3, 6, 8}, {3, 8, 9},
            {4, 9, 5}, {2, 4, 11}, {6, 2, 10}, {8, 6, 7}, {9, 8, 1}
        };
        for (int i = 0; i < 12; ++i) {
            add_node(snap, verts[i][0] * 0.55, verts[i][1] * 0.55 + 1.2, verts[i][2] * 0.55, 0.08, 1, 2);
        }
        for (int f = 0; f < 20; ++f) {
            add_edge(snap, faces[f][0], faces[f][1], 1);
            add_edge(snap, faces[f][1], faces[f][2], 1);
            add_edge(snap, faces[f][2], faces[f][0], 1);
        }
    } else {
        int leader = add_node(snap, 0.0, 0.0, 0.0, 0.24, 0, 0);
        double trunk_h = (arch == ARCH_CORAL) ? 0.42 : 0.72;
        typedef struct { int pid; double az; double len; int depth; } SubTask;
        SubTask queue[1024];
        int q_count = 0;

        for (int lvl = 1; lvl <= max_depth; ++lvl) {
            QNode prev = snap->nodes[leader];
            rng = lcg_next(rng);
            double sway_s = (arch == ARCH_PINE) ? 0.05 : 0.14;
            double sx = (((double)(rng & 0xFFU) / 255.0) - 0.5) * sway_s;
            double sz = (((double)((rng >> 8) & 0xFFU) / 255.0) - 0.5) * sway_s;
            double seg_len = trunk_h * pow(0.90, (double)(lvl - 1));
            double nx = prev.x + sx;
            double ny = prev.y + seg_len;
            double nz = prev.z + sz;
            double nr = prev.radius * 0.84;
            if (nr < 0.018) nr = 0.018;
            int nid = add_node(snap, nx, ny, nz, nr, lvl, 1);
            if (nid < 0) break;
            add_edge(snap, leader, nid, lvl);
            leader = nid;

            /* Golden-angle phyllotaxis radial whorl along full height of tree/coral */
            int whorl_n = (arch == ARCH_PINE) ? 3 : ((lvl < 3) ? 2 : 3);
            double crown_taper = (arch == ARCH_PINE)
                ? (1.0 - 0.62 * ((double)lvl / (double)max_depth))
                : (0.55 + 0.55 * sin(3.14159265358979323846 * (double)lvl / (double)(max_depth + 1)));
            double base_az = (double)lvl * GOLDEN_ANGLE_RAD;

            for (int w = 0; w < whorl_n; ++w) {
                double az = base_az + (double)w * (2.0 * 3.14159265358979323846 / (double)whorl_n);
                double blen = seg_len * ((arch == ARCH_CORAL) ? 1.05 : 1.28) * crown_taper * (scale_ratio / 0.68);
                double elev = ((arch == ARCH_CORAL) ? 0.35 : 0.22) + ((arch == ARCH_CEDAR) ? 0.18 : -0.05);
                double dx = cos(az) * sin(ang_rad) * blen;
                double dy = cos(ang_rad) * blen * elev + blen * 0.25;
                double dz = sin(az) * sin(ang_rad) * blen;
                double br = nr * 0.62;
                if (br < 0.012) br = 0.012;
                int bid = add_node(snap, nx + dx, ny + dy, nz + dz, br, lvl, 2);
                if (bid < 0) break;
                add_edge(snap, nid, bid, lvl);
                if (lvl < max_depth && q_count < 1024) {
                    queue[q_count++] = (SubTask){bid, az, blen * scale_ratio, lvl + 1};
                }
            }
        }

        for (int qi = 0; qi < q_count; ++qi) {
            QNode p = snap->nodes[queue[qi].pid];
            for (int side = -1; side <= 1; side += 2) {
                double s_az = queue[qi].az + (double)side * 0.62;
                double sl = queue[qi].len;
                double dx = cos(s_az) * sl * 0.78;
                double dy = sl * ((arch == ARCH_CORAL) ? 0.42 : 0.28);
                double dz = sin(s_az) * sl * 0.78;
                double tr = p.radius * 0.65;
                if (tr < 0.010) tr = 0.010;
                int d_eff = (queue[qi].depth > max_depth) ? max_depth : queue[qi].depth;
                int tid = add_node(snap, p.x + dx, p.y + dy, p.z + dz, tr, d_eff, 3);
                if (tid < 0) break;
                add_edge(snap, queue[qi].pid, tid, d_eff);
            }
        }
    }

    uint64_t h = 14695981039346656037ULL;
    h = fnv1a_u64(&snap->archetype, sizeof(snap->archetype), h);
    h = fnv1a_u64(&snap->seed, sizeof(snap->seed), h);
    h = fnv1a_u64(&snap->node_count, sizeof(snap->node_count), h);
    h = fnv1a_u64(&snap->edge_count, sizeof(snap->edge_count), h);
    for (int i = 0; i < snap->node_count; ++i) {
        int32_t qx = (int32_t)llround(snap->nodes[i].x * 1000.0);
        int32_t qy = (int32_t)llround(snap->nodes[i].y * 1000.0);
        int32_t qz = (int32_t)llround(snap->nodes[i].z * 1000.0);
        h = fnv1a_u64(&qx, sizeof(qx), h);
        h = fnv1a_u64(&qy, sizeof(qy), h);
        h = fnv1a_u64(&qz, sizeof(qz), h);
    }
    snap->digest_fnv64 = h;
}

static void export_obj(const QSnapshot *snap, FILE *out) {
    fprintf(out, "# SenviaOS v%s Native C11 Quadrivium 3D OBJ (depth=%d, digest=%016llx)\n",
            SENVIA_VER, snap->max_depth, (unsigned long long)snap->digest_fnv64);
    fprintf(out, "o SenviaQuadriviumC11\n");
    int v_idx = 1;
    for (int ei = 0; ei < snap->edge_count; ++ei) {
        const QNode *a = &snap->nodes[snap->edges[ei].a];
        const QNode *b = &snap->nodes[snap->edges[ei].b];
        for (int k = 0; k < 4; ++k) {
            double ang = (double)k * (3.14159265358979323846 * 0.5);
            double ca = cos(ang), sa = sin(ang);
            fprintf(out, "v %.4f %.4f %.4f\n", a->x + ca * a->radius, a->y, a->z + sa * a->radius);
            fprintf(out, "v %.4f %.4f %.4f\n", b->x + ca * b->radius, b->y, b->z + sa * b->radius);
        }
        for (int k = 0; k < 4; ++k) {
            int n = (k + 1) % 4;
            fprintf(out, "f %d %d %d %d\n", v_idx + k * 2, v_idx + n * 2, v_idx + n * 2 + 1, v_idx + k * 2 + 1);
        }
        v_idx += 8;
    }
}

static void render_braille_utf8(const QSnapshot *snap, int cols, int rows, FILE *out) {
    static const int DOTS[8][3] = {
        {0, 0, 1}, {0, 1, 2}, {0, 2, 4}, {0, 3, 64},
        {1, 0, 8}, {1, 1, 16}, {1, 2, 32}, {1, 3, 128}
    };
    static const int BAYER[4][4] = {
        {0, 8, 2, 10}, {12, 4, 14, 6}, {3, 11, 1, 9}, {15, 7, 13, 5}
    };
    int w = cols * 2;
    int h = rows * 4;
    double *zbuf = (double *)malloc((size_t)(w * h) * sizeof(double));
    uint8_t *lit = (uint8_t *)calloc((size_t)(w * h), 1);
    if (!zbuf || !lit) {
        free(zbuf);
        free(lit);
        return;
    }
    for (int i = 0; i < w * h; ++i) zbuf[i] = -1e9;

    double minx = 1e9, maxx = -1e9, miny = 1e9, maxy = -1e9, minz = 1e9, maxz = -1e9;
    for (int i = 0; i < snap->node_count; ++i) {
        if (snap->nodes[i].x < minx) minx = snap->nodes[i].x;
        if (snap->nodes[i].x > maxx) maxx = snap->nodes[i].x;
        if (snap->nodes[i].y < miny) miny = snap->nodes[i].y;
        if (snap->nodes[i].y > maxy) maxy = snap->nodes[i].y;
        if (snap->nodes[i].z < minz) minz = snap->nodes[i].z;
        if (snap->nodes[i].z > maxz) maxz = snap->nodes[i].z;
    }
    double cx = (minx + maxx) * 0.5, cy = (miny + maxy) * 0.5, cz = (minz + maxz) * 0.5;
    double rad = 0.01;
    for (int i = 0; i < snap->node_count; ++i) {
        double d = sqrt(pow(snap->nodes[i].x - cx, 2.0) + pow(snap->nodes[i].y - cy, 2.0) + pow(snap->nodes[i].z - cz, 2.0));
        if (d > rad) rad = d;
    }

    int px_arr[QUADRIVIUM_MAX_NODES];
    int py_arr[QUADRIVIUM_MAX_NODES];
    double pz_arr[QUADRIVIUM_MAX_NODES];
    double cyaw = cos(0.55), syaw = sin(0.55), cpit = cos(0.22), spit = sin(0.22);
    for (int i = 0; i < snap->node_count; ++i) {
        double x = (snap->nodes[i].x - cx) / rad;
        double y = (snap->nodes[i].y - cy) / rad;
        double z = (snap->nodes[i].z - cz) / rad;
        double rx = x * cyaw - z * syaw;
        double rz = x * syaw + z * cyaw;
        double ry = y * cpit - rz * spit;
        double rz2 = y * spit + rz * cpit;
        double persp = 2.8 / (3.4 - rz2);
        px_arr[i] = (int)((rx * persp * 0.42 + 0.5) * (double)(w - 1));
        py_arr[i] = (int)((0.5 - ry * persp * 0.42) * (double)(h - 1));
        pz_arr[i] = rz2;
    }

    for (int e = 0; e < snap->edge_count; ++e) {
        int x0 = px_arr[snap->edges[e].a], y0 = py_arr[snap->edges[e].a];
        int x1 = px_arr[snap->edges[e].b], y1 = py_arr[snap->edges[e].b];
        double z0 = pz_arr[snap->edges[e].a], z1 = pz_arr[snap->edges[e].b];
        int steps = abs(x1 - x0);
        if (abs(y1 - y0) > steps) steps = abs(y1 - y0);
        if (steps < 1) steps = 1;
        for (int s = 0; s <= steps; ++s) {
            double t = (double)s / (double)steps;
            int px = (int)llround((double)x0 + (double)(x1 - x0) * t);
            int py = (int)llround((double)y0 + (double)(y1 - y0) * t);
            double pz = z0 + (z1 - z0) * t;
            if (px >= 0 && px < w && py >= 0 && py < h) {
                int idx = py * w + px;
                if (pz > zbuf[idx]) {
                    zbuf[idx] = pz;
                    double lum = 0.62 + 0.35 * pz;
                    double thresh = ((double)BAYER[py & 3][px & 3] + 0.5) / 16.0;
                    lit[idx] = (lum >= thresh * 0.55) ? 1U : 0U;
                }
            }
        }
    }

    for (int cy_i = 0; cy_i < h; cy_i += 4) {
        for (int cx_i = 0; cx_i < w; cx_i += 2) {
            int mask = 0;
            for (int k = 0; k < 8; ++k) {
                int x = cx_i + DOTS[k][0], y = cy_i + DOTS[k][1];
                if (x < w && y < h && lit[y * w + x]) mask |= DOTS[k][2];
            }
            unsigned int cp = 0x2800U + (unsigned int)mask;
            fputc((int)(0xE0U | ((cp >> 12) & 0x0FU)), out);
            fputc((int)(0x80U | ((cp >> 6) & 0x3FU)), out);
            fputc((int)(0x80U | (cp & 0x3FU)), out);
        }
        fputc('\n', out);
    }
    free(zbuf);
    free(lit);
}

/* ---- v1.8.0 Connected 9-Biome 3x3 World & Antiglobular S^3 Glome Sky ---- */
typedef struct {
    const char *id;
    const char *label;
    double lat_deg;
    double lon_deg;
    int gw_north, gw_east, gw_south, gw_west;
} GroveSectorBiome;

static const GroveSectorBiome GROVE_BIOMES[9] = {
    {"PNW_FOREST",      "Whatcom Falls, Bellingham, WA",      48.7519, -122.4787, 1, 1, 1, 1},
    {"ALPINE_RIVER",    "North Cascades Gorge, WA",           48.7768, -121.8145, 1, 1, 1, 1},
    {"COASTAL_ESTUARY", "Dungeness Spit Estuary, WA",         48.1492, -123.1226, 1, 1, 0, 1},
    {"KYOTO_BAMBOO",    "Arashiyama, Kyoto, Japan",           35.0168,  135.6713, 1, 1, 1, 1},
    {"SONORAN_DESERT",  "Mojave-Sonoran Oasis, AZ/CA",        33.8734, -115.9010, 1, 1, 1, 1},
    {"RED_ROCK_MESA",   "Oak Creek Canyon, Sedona, AZ",       34.8697, -111.7610, 1, 1, 1, 1},
    {"PATAGONIA_FJORD", "Torres del Paine, Patagonia, Chile", -50.9423, -73.4068, 1, 1, 1, 1},
    {"TROPICAL_JUNGLE", "El Yunque / Peten Canopy, PR",       18.2951,  -65.7862, 1, 1, 1, 1},
    {"CYPRESS_SWAMP",   "Atchafalaya Basin Bayou, LA",        30.2241,  -91.5820, 1, 1, 1, 1}
};

static const GroveSectorBiome *deterministic_sector_biome(int sx, int sz) {
    int rx = ((sx + 1) % 3 + 3) % 3 - 1;
    int rz = ((sz + 1) % 3 + 3) % 3 - 1;
    if (rx == 0 && rz == 0) return &GROVE_BIOMES[0];
    if (rx == 0 && rz == -1) return &GROVE_BIOMES[1];
    if (rx == 0 && rz == 1) return &GROVE_BIOMES[2];
    if (rx == 1 && rz == 0) return &GROVE_BIOMES[3];
    if (rx == -1 && rz == 0) return &GROVE_BIOMES[4];
    if (rx == 1 && rz == -1) return &GROVE_BIOMES[5];
    if (rx == -1 && rz == -1) return &GROVE_BIOMES[6];
    if (rx == 1 && rz == 1) return &GROVE_BIOMES[7];
    return &GROVE_BIOMES[8];
}

static double norm_deg(double d) {
    double r = fmod(d, 360.0);
    return (r < 0.0) ? (r + 360.0) : r;
}

static double julian_date_from_unix(double unix_s) {
    return unix_s / 86400.0 + 2440587.5;
}

static double gmst_deg_from_jd(double jd) {
    double d = jd - 2451545.0;
    return norm_deg(280.46061837 + 360.98564736629 * d);
}

static void mat3_world_from_eq(double lst_deg, double lat_deg, double m[9]) {
    double t = lst_deg * (SENVIA_PI / 180.0);
    double p = lat_deg * (SENVIA_PI / 180.0);
    double ct = cos(t), st = sin(t), cp = cos(p), sp = sin(p);
    /* Row 0 = East, Row 1 = Up, Row 2 = South (matches SenviaSkyEphemeris & SenviaCelestialGlomeS3) */
    m[0] = -st;       m[1] = ct;        m[2] = 0.0;
    m[3] = cp * ct;   m[4] = cp * st;   m[5] = sp;
    m[6] = sp * ct;   m[7] = sp * st;   m[8] = -cp;
}

static void mat3_to_quat_s3(const double m[9], double q[4]) {
    double trace = m[0] + m[4] + m[8];
    double w, x, y, z;
    if (trace > 0.0) {
        double s = sqrt(trace + 1.0) * 2.0;
        w = 0.25 * s;
        x = (m[7] - m[5]) / s;
        y = (m[2] - m[6]) / s;
        z = (m[3] - m[1]) / s;
    } else if (m[0] > m[4] && m[0] > m[8]) {
        double s = sqrt(1.0 + m[0] - m[4] - m[8]) * 2.0;
        w = (m[7] - m[5]) / s;
        x = 0.25 * s;
        y = (m[1] + m[3]) / s;
        z = (m[2] + m[6]) / s;
    } else if (m[4] > m[8]) {
        double s = sqrt(1.0 + m[4] - m[0] - m[8]) * 2.0;
        w = (m[2] - m[6]) / s;
        x = (m[1] + m[3]) / s;
        y = 0.25 * s;
        z = (m[5] + m[7]) / s;
    } else {
        double s = sqrt(1.0 + m[8] - m[0] - m[4]) * 2.0;
        w = (m[3] - m[1]) / s;
        x = (m[2] + m[6]) / s;
        y = (m[5] + m[7]) / s;
        z = 0.25 * s;
    }
    double norm = sqrt(w * w + x * x + y * y + z * z);
    if (norm < 1e-12) norm = 1.0;
    q[0] = w / norm; q[1] = x / norm; q[2] = y / norm; q[3] = z / norm;
}

static void quat_to_mat3_s3(const double q[4], double m[9]) {
    double norm = sqrt(q[0] * q[0] + q[1] * q[1] + q[2] * q[2] + q[3] * q[3]);
    if (norm < 1e-12) norm = 1.0;
    double w = q[0] / norm, x = q[1] / norm, y = q[2] / norm, z = q[3] / norm;
    double xx = x * x, yy = y * y, zz = z * z;
    double xy = x * y, xz = x * z, yz = y * z;
    double wx = w * x, wy = w * y, wz = w * z;
    m[0] = 1.0 - 2.0 * (yy + zz); m[1] = 2.0 * (xy - wz);       m[2] = 2.0 * (xz + wy);
    m[3] = 2.0 * (xy + wz);       m[4] = 1.0 - 2.0 * (xx + zz); m[5] = 2.0 * (yz - wx);
    m[6] = 2.0 * (xz - wy);       m[7] = 2.0 * (yz + wx);       m[8] = 1.0 - 2.0 * (xx + yy);
}

static void slerp_s3(const double qa[4], const double qb[4], double t, double out[4]) {
    if (t < 0.0) t = 0.0;
    if (t > 1.0) t = 1.0;
    double bw = qb[0], bx = qb[1], by = qb[2], bz = qb[3];
    double dot = qa[0] * bw + qa[1] * bx + qa[2] * by + qa[3] * bz;
    if (dot < 0.0) {
        dot = -dot;
        bw = -bw; bx = -bx; by = -by; bz = -bz;
    }
    double w, x, y, z;
    if (dot > 0.9995) {
        w = qa[0] + (bw - qa[0]) * t;
        x = qa[1] + (bx - qa[1]) * t;
        y = qa[2] + (by - qa[2]) * t;
        z = qa[3] + (bz - qa[3]) * t;
    } else {
        if (dot > 1.0) dot = 1.0;
        double theta0 = acos(dot);
        double sin0 = sin(theta0);
        if (sin0 < 1e-12) sin0 = 1e-12;
        double a = sin((1.0 - t) * theta0) / sin0;
        double b = sin(t * theta0) / sin0;
        w = qa[0] * a + bw * b;
        x = qa[1] * a + bx * b;
        y = qa[2] * a + by * b;
        z = qa[3] * a + bz * b;
    }
    double norm = sqrt(w * w + x * x + y * y + z * z);
    if (norm < 1e-12) norm = 1.0;
    out[0] = w / norm; out[1] = x / norm; out[2] = y / norm; out[3] = z / norm;
}

static void observer_glome_quat_s3(double lat_deg, double lon_deg, double unix_s, double m_out[9], double q_out[4]) {
    double jd = julian_date_from_unix(unix_s);
    double lst = norm_deg(gmst_deg_from_jd(jd) + lon_deg);
    mat3_world_from_eq(lst, lat_deg, m_out);
    mat3_to_quat_s3(m_out, q_out);
}

static void eq_from_ra_dec(double ra_deg, double dec_deg, double out[3]) {
    double ra = ra_deg * (SENVIA_PI / 180.0);
    double dec = dec_deg * (SENVIA_PI / 180.0);
    out[0] = cos(dec) * cos(ra);
    out[1] = cos(dec) * sin(ra);
    out[2] = sin(dec);
}

static void render_sky_braille(const GroveSectorBiome *biome, double unix_s, int cols, int rows, FILE *out) {
    static const int DOTS[8][3] = {
        {0, 0, 1}, {0, 1, 2}, {0, 2, 4}, {0, 3, 64},
        {1, 0, 8}, {1, 1, 16}, {1, 2, 32}, {1, 3, 128}
    };
    /* 16 bright J2000 stars (RA deg, Dec deg) */
    static const double STARS[16][2] = {
        {101.29, -16.72}, {95.99, -52.70}, {213.92, 19.18}, {279.23, 38.78},
        {79.17, 46.00},   {78.63, -8.20},  {114.83, 5.22},  {88.79, 7.41},
        {297.70, 8.87},   {247.35, -26.43},{201.30, -11.16},{152.09, 11.97},
        {310.36, 45.28},  {37.95, 89.26},  {186.65, -63.10},{187.79, -57.11}
    };
    int w = cols * 2, h = rows * 4;
    uint8_t *lit = (uint8_t *)calloc((size_t)(w * h), 1);
    if (!lit) return;

    double m[9], q[4];
    observer_glome_quat_s3(biome->lat_deg, biome->lon_deg, unix_s, m, q);
    int hy = (int)(h * 0.72);
    for (int x = 0; x < w; ++x) lit[hy * w + x] = 1U;

    /* Low 2.95m cardinal overgrowth tunnel arch framing the horizon */
    int acx = w / 2, rx = w / 6, ry = h / 5;
    for (int k = 0; k <= 48; ++k) {
        double th = SENVIA_PI * ((double)k / 48.0);
        int ax = acx + (int)llround(cos(th) * rx);
        int ay = hy - (int)llround(sin(th) * ry);
        if (ax >= 0 && ax < w && ay >= 0 && ay < h) lit[ay * w + ax] = 1U;
    }

    /* Galactic plane Milky Way arc (NGP: RA=192.859, Dec=27.128) */
    double ngp[3], u_gal[3], v_gal[3];
    eq_from_ra_dec(192.859, 27.128, ngp);
    eq_from_ra_dec(266.405, -28.936, u_gal);
    v_gal[0] = ngp[1] * u_gal[2] - ngp[2] * u_gal[1];
    v_gal[1] = ngp[2] * u_gal[0] - ngp[0] * u_gal[2];
    v_gal[2] = ngp[0] * u_gal[1] - ngp[1] * u_gal[0];
    for (int k = 0; k < 120; ++k) {
        double a = (double)k * (2.0 * SENVIA_PI / 120.0);
        double eqx = u_gal[0] * cos(a) + v_gal[0] * sin(a);
        double eqy = u_gal[1] * cos(a) + v_gal[1] * sin(a);
        double eqz = u_gal[2] * cos(a) + v_gal[2] * sin(a);
        double wx = m[0] * eqx + m[1] * eqy + m[2] * eqz;
        double wy = m[3] * eqx + m[4] * eqy + m[5] * eqz;
        double wz = m[6] * eqx + m[7] * eqy + m[8] * eqz;
        if (wy > 0.02) {
            double az = atan2(wx, -wz);
            double alt = asin(wy > 1.0 ? 1.0 : wy);
            int px = (int)(((az + SENVIA_PI) / (2.0 * SENVIA_PI)) * (w - 1));
            int py = hy - (int)((alt / (SENVIA_PI * 0.5)) * (hy - 1));
            if (px >= 0 && px < w && py >= 0 && py < hy) lit[py * w + px] = 1U;
        }
    }

    /* Bright J2000 stars */
    for (int i = 0; i < 16; ++i) {
        double eq[3];
        eq_from_ra_dec(STARS[i][0], STARS[i][1], eq);
        double wx = m[0] * eq[0] + m[1] * eq[1] + m[2] * eq[2];
        double wy = m[3] * eq[0] + m[4] * eq[1] + m[5] * eq[2];
        double wz = m[6] * eq[0] + m[7] * eq[1] + m[8] * eq[2];
        if (wy > 0.03) {
            double az = atan2(wx, -wz);
            double alt = asin(wy > 1.0 ? 1.0 : wy);
            int px = (int)(((az + SENVIA_PI) / (2.0 * SENVIA_PI)) * (w - 1));
            int py = hy - (int)((alt / (SENVIA_PI * 0.5)) * (hy - 1));
            if (px >= 1 && px < w - 1 && py >= 1 && py < hy - 1) {
                lit[py * w + px] = 1U;
                lit[py * w + px - 1] = 1U;
                lit[py * w + px + 1] = 1U;
            }
        }
    }

    fprintf(out, "SenviaOS v%s S^3 Glome Sky — %s (%.2f, %.2f) q=(%.3f,%.3f,%.3f,%.3f)\n",
            SENVIA_VER, biome->id, biome->lat_deg, biome->lon_deg, q[0], q[1], q[2], q[3]);
    for (int cy_i = 0; cy_i < h; cy_i += 4) {
        for (int cx_i = 0; cx_i < w; cx_i += 2) {
            int mask = 0;
            for (int k = 0; k < 8; ++k) {
                int x = cx_i + DOTS[k][0], y = cy_i + DOTS[k][1];
                if (x < w && y < h && lit[y * w + x]) mask |= DOTS[k][2];
            }
            unsigned int cp = 0x2800U + (unsigned int)mask;
            fputc((int)(0xE0U | ((cp >> 12) & 0x0FU)), out);
            fputc((int)(0x80U | ((cp >> 6) & 0x3FU)), out);
            fputc((int)(0x80U | (cp & 0x3FU)), out);
        }
        fputc('\n', out);
    }
    free(lit);
}

int main(int argc, char **argv) {
    bool self_test = false;
    bool want_braille = false;
    bool want_sky_braille = false;
    bool want_obj = false;
    int depth = 12;
    int sx = 0, sz = 0;
    QuadriviumArchetype arch = ARCH_PINE;

    for (int i = 1; i < argc; ++i) {
        if (strcmp(argv[i], "--self-test") == 0) self_test = true;
        else if (strcmp(argv[i], "--braille") == 0) want_braille = true;
        else if (strcmp(argv[i], "--sky-braille") == 0) want_sky_braille = true;
        else if (strcmp(argv[i], "--export-obj") == 0) want_obj = true;
        else if (strcmp(argv[i], "--cedar") == 0) arch = ARCH_CEDAR;
        else if (strcmp(argv[i], "--coral") == 0) arch = ARCH_CORAL;
        else if (strcmp(argv[i], "--ico") == 0) arch = ARCH_ICOSAHEDRON;
        else if (strcmp(argv[i], "--depth") == 0 && i + 1 < argc) depth = atoi(argv[++i]);
        else if (strcmp(argv[i], "--sector") == 0 && i + 2 < argc) {
            sx = atoi(argv[++i]);
            sz = atoi(argv[++i]);
        }
    }

    QSnapshot s1;
    generate_quadrivium_3d(&s1, arch, 42ULL, depth, 34.0, 0.68);
    const GroveSectorBiome *biome = deterministic_sector_biome(sx, sz);
    double now_s = (double)time(NULL);
    double m_sky[9], q_sky[4];
    observer_glome_quat_s3(biome->lat_deg, biome->lon_deg, now_s, m_sky, q_sky);

    if (self_test) {
        QSnapshot s2;
        generate_quadrivium_3d(&s2, arch, 42ULL, 12, 34.0, 0.68);
        int max_d = 0;
        for (int i = 0; i < s2.node_count; ++i) {
            if (s2.nodes[i].depth > max_d) max_d = s2.nodes[i].depth;
        }
        double fd = 0.0, ag = 0.0;
        const char *win = season_for_doy(15, &fd, &ag);
        /* Verify all 9 unique biomes cover the 3x3 grid around (0,0) */
        int seen[9] = {0}, unique_biomes = 0;
        for (int ix = -1; ix <= 1; ++ix) {
            for (int iz = -1; iz <= 1; ++iz) {
                const GroveSectorBiome *b = deterministic_sector_biome(ix, iz);
                for (int bi = 0; bi < 9; ++bi) {
                    if (b == &GROVE_BIOMES[bi] && !seen[bi]) { seen[bi] = 1; unique_biomes++; }
                }
            }
        }
        /* Verify S^3 unit quaternion norm, orthogonality R*R^T=I, and antipodal slerp */
        double mt[9], q[4], mr[9];
        observer_glome_quat_s3(48.7519, -122.4787, 1767225600.0, mt, q);
        double qn = sqrt(q[0] * q[0] + q[1] * q[1] + q[2] * q[2] + q[3] * q[3]);
        quat_to_mat3_s3(q, mr);
        double max_err = 0.0;
        for (int k = 0; k < 9; ++k) {
            double e = fabs(mt[k] - mr[k]);
            if (e > max_err) max_err = e;
        }
        double qa[4] = {1.0, 0.0, 0.0, 0.0}, qneg[4] = {-0.999, 0.0447, 0.0, 0.0}, qmid[4];
        slerp_s3(qa, qneg, 0.5, qmid);
        double mn = sqrt(qmid[0] * qmid[0] + qmid[1] * qmid[1] + qmid[2] * qmid[2] + qmid[3] * qmid[3]);
        if (s1.digest_fnv64 != s2.digest_fnv64 || max_d != 12 || compute_tree_lod_for_distance(85.0) != 4 ||
            strstr(win, "Winter") == NULL || unique_biomes != 9 || fabs(qn - 1.0) > 1e-9 ||
            max_err > 1e-6 || fabs(mn - 1.0) > 1e-9 || fabs(qmid[0]) < 0.99) {
            fprintf(stderr, "QUADRIVIUM_C11_SELF_TEST_FAIL biomes=%d qn=%.9f err=%.9f mid_w=%.6f\n",
                    unique_biomes, qn, max_err, qmid[0]);
            return 1;
        }
        printf("SENVIA_QUADRIVIUM_C11_SELF_TEST_OK version=%s nodes=%d edges=%d max_depth=%d biomes=%d glome_err=%.2e digest=%016llx\n",
               SENVIA_VER, s2.node_count, s2.edge_count, max_d, unique_biomes, max_err, (unsigned long long)s2.digest_fnv64);
        return 0;
    }

    if (want_obj) {
        export_obj(&s1, stdout);
        return 0;
    }
    if (want_sky_braille) {
        render_sky_braille(biome, now_s, 40, 14, stdout);
        return 0;
    }
    if (want_braille) {
        render_braille_utf8(&s1, 36, 16, stdout);
        return 0;
    }

    double fd = 0.0, ag = 0.0;
    const char *season = season_for_doy(360, &fd, &ag);
    printf("{\"version\":\"%s\",\"biome\":\"%s\",\"sector\":[%d,%d],\"gateways\":{\"N\":%d,\"E\":%d,\"S\":%d,\"W\":%d},\"glome_quat\":[%.6f,%.6f,%.6f,%.6f],\"nodes\":%d,\"edges\":%d,\"max_depth\":%d,\"lod_85m\":%d,\"season\":\"%s\",\"digest\":\"%016llx\"}\n",
           SENVIA_VER, biome->id, sx, sz, biome->gw_north, biome->gw_east, biome->gw_south, biome->gw_west,
           q_sky[0], q_sky[1], q_sky[2], q_sky[3],
           s1.node_count, s1.edge_count, s1.max_depth, compute_tree_lod_for_distance(85.0),
           season, (unsigned long long)s1.digest_fnv64);
    return 0;
}
