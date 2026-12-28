/*
 * SenviaOS v1.7.8 — Native C11 SI Rigid-Body Physics, Statics/Dynamics,
 * Vehicle Rig, Orbital Gravity, MechWarrior Economy & Thermal Tea Schema Engine.
 * Port of SenviaRigidBodyPhysicsEngine.kt, SenviaPhysicalObjectSchema.kt & SenviaMechWarriorCombatSim.kt.
 * Compiles strictly with: cc -std=c11 -O2 -Wall -Wextra -Werror senvia_rigid_body_physics.c -lm
 */
#define _POSIX_C_SOURCE 200809L

#include <math.h>
#include <stdbool.h>
#include <stdio.h>
#include <stdlib.h>
#include <string.h>

#define SENVIA_VER "1.7.8"
#define GRAVITY_EARTH 9.80665

typedef struct {
    const char *name;
    double density_kg_m3;
    double mu_s;
    double mu_k;
    double restitution;
} MaterialSi;

static const MaterialSi MATERIALS[] = {
    {"CEDAR_WOOD",   420.0,  0.55, 0.38, 0.35},
    {"BASALT_STONE", 2900.0, 0.72, 0.56, 0.18},
    {"CARBON_FIBER", 1600.0, 0.44, 0.32, 0.55},
    {"STEEL_ALLOY",  7850.0, 0.61, 0.42, 0.48}
};

typedef struct {
    double x, vx;
    double mass_kg;
    double half_ext;
    double restitution;
} RigidBody1D;

static bool resolve_collision_1d(RigidBody1D *a, RigidBody1D *b) {
    double dist = fabs(b->x - a->x);
    double min_dist = a->half_ext + b->half_ext;
    if (dist >= min_dist) return false;
    double rel_v = b->vx - a->vx;
    if (rel_v > 0.0) return false;
    double e = (a->restitution < b->restitution) ? a->restitution : b->restitution;
    double j = -(1.0 + e) * rel_v / (1.0 / a->mass_kg + 1.0 / b->mass_kg);
    a->vx -= j / a->mass_kg;
    b->vx += j / b->mass_kg;
    return true;
}

static double earth_orbital_gravity(double altitude_m) {
    const double mu = 3.986004418e14;
    const double r_earth = 6371000.0;
    double r = r_earth + (altitude_m > 0.0 ? altitude_m : 0.0);
    return mu / (r * r);
}

static double newton_cooling_temp_c(double t0_c, double ambient_c, double dt_min, double k_per_min) {
    return ambient_c + (t0_c - ambient_c) * exp(-k_per_min * (dt_min > 0.0 ? dt_min : 0.0));
}

typedef struct {
    int salvage_tons;
    int credits;
    int chassis_tons;
    int armor_tier;
    int energy_tier;
} MechEconomy;

static bool mech_unlock_chassis(MechEconomy *m, int target_tons) {
    int req = (target_tons == 100) ? 80 : ((target_tons == 75) ? 45 : ((target_tons == 55) ? 20 : 0));
    if (m->salvage_tons < req) return false;
    m->salvage_tons -= req;
    m->chassis_tons = target_tons;
    return true;
}

static bool mech_upgrade_armor_salvage(MechEconomy *m) {
    int cost_t = 10 + (m->armor_tier - 1) * 6;
    if (m->salvage_tons < cost_t) return false;
    m->salvage_tons -= cost_t;
    m->armor_tier++;
    return true;
}

static bool mech_upgrade_weapon_credits(MechEconomy *m) {
    int cost_cr = 350 + (m->energy_tier - 1) * 180;
    if (m->credits < cost_cr) return false;
    m->credits -= cost_cr;
    m->energy_tier++;
    return true;
}

int main(int argc, char **argv) {
    bool self_test = (argc > 1 && strcmp(argv[1], "--self-test") == 0);

    const MaterialSi cedar = MATERIALS[0];
    double vol = 0.8 * 0.6 * 0.8;
    double mass = vol * cedar.density_kg_m3;
    bool holds_15deg = cedar.mu_s >= tan(15.0 * 3.14159265358979323846 / 180.0);
    bool floats = cedar.density_kg_m3 < 1000.0;
    double drop_v = sqrt(2.0 * GRAVITY_EARTH * 1.5);
    double g_iss = earth_orbital_gravity(408000.0);
    double tea_10m = newton_cooling_temp_c(84.0, 19.0, 10.0, 0.045);

    RigidBody1D a = {0.0, 4.0, 10.0, 0.5, 0.5};
    RigidBody1D b = {0.6, 0.0, 10.0, 0.5, 0.5};
    double p_before = a.mass_kg * a.vx + b.mass_kg * b.vx;
    bool collided = resolve_collision_1d(&a, &b);
    double p_after = a.mass_kg * a.vx + b.mass_kg * b.vx;

    MechEconomy me = {35, 5000, 35, 1, 1};
    bool ok_ch = mech_unlock_chassis(&me, 55);
    bool ok_arm = mech_upgrade_armor_salvage(&me);
    bool ok_wpn = mech_upgrade_weapon_credits(&me);

    if (self_test) {
        if (!holds_15deg || !floats || !collided || fabs(p_before - p_after) > 1e-6 ||
            g_iss < 8.5 || g_iss > 8.8 || !ok_ch || !ok_arm || !ok_wpn ||
            me.salvage_tons != 5 || me.credits != 4650 || tea_10m < 55.0) {
            fprintf(stderr, "RIGID_BODY_PHYSICS_C11_SELF_TEST_FAIL\n");
            return 1;
        }
        printf("SENVIA_PHYSICS_C11_SELF_TEST_OK version=%s cedar_kg=%.2f drop_mps=%.2f iss_g=%.3f tea_10m=%.1fC mech_t=%d mech_cr=%d\n",
               SENVIA_VER, mass, drop_v, g_iss, tea_10m, me.salvage_tons, me.credits);
        return 0;
    }

    printf("{\"version\":\"%s\",\"cedar_mass_kg\":%.2f,\"holds_15deg\":%s,\"floats\":%s,\"drop_1_5m_mps\":%.2f,\"iss_408km_g\":%.3f,\"tea_10min_c\":%.1f,\"mech_salvage_t\":%d,\"mech_credits\":%d}\n",
           SENVIA_VER, mass, holds_15deg ? "true" : "false", floats ? "true" : "false",
           drop_v, g_iss, tea_10m, me.salvage_tons, me.credits);
    return 0;
}
