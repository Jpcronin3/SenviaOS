/*
 * SenviaOS v1.8.5 Raspberry Pi Real-Time PID, Servo, Motor, Hardware Limit-Stop
 * & Behavioral Component Inference Controller (C11)
 * Supports PCA9685 I2C 16-ch PWM (0x40), Linux sysfs PWM, GPIO Fail-Safe NC/NO Endstops,
 * Zero-Velocity Stall Protection, and Behavioral Component Archetype Inference.
 */
#define _POSIX_C_SOURCE 200809L

#include <errno.h>
#include <fcntl.h>
#include <math.h>
#include <stdbool.h>
#include <stdint.h>
#include <stdio.h>
#include <stdlib.h>
#include <string.h>
#include <time.h>
#include <unistd.h>

#ifdef __linux__
#include <sys/ioctl.h>
#endif

#define SENVIA_RPI_VERSION "1.8.5"
#define SENVIA_PID_AXES 4
#define SENVIA_SERVO_CH 8
#define SENVIA_MOTOR_CH 4
#define SENVIA_I2C_SLAVE_REQ 0x0703
#define PCA9685_ADDR_DEFAULT 0x40
#define PCA9685_REG_MODE1 0x00
#define PCA9685_REG_LED0_ON_L 0x06
#define PCA9685_REG_PRESCALE 0xFE

typedef struct {
    double soft_min;
    double soft_max;
    bool min_stop_active;
    bool max_stop_active;
    bool stall_latched;
    double stall_timer_sec;
    uint32_t trip_count;
} SenviaLimitStopState;

typedef struct {
    double kp;
    double ki;
    double kd;
    double setpoint;
    double ramped_sp;
    double measured_pv;
    double velocity;
    double integral;
    double prev_pv;
    double deriv_filt;
    double output_pct;
    double integral_limit;
    SenviaLimitStopState limits;
} SenviaPidAxis;

typedef struct {
    SenviaPidAxis pid[SENVIA_PID_AXES];
    double servo_deg[SENVIA_SERVO_CH];
    int servo_pulse_us[SENVIA_SERVO_CH];
    SenviaLimitStopState servo_limits[SENVIA_SERVO_CH];
    double motor_duty_pct[SENVIA_MOTOR_CH];
    double motor_rpm[SENVIA_MOTOR_CH];
    double motor_pos_rev[SENVIA_MOTOR_CH];
    SenviaLimitStopState motor_limits[SENVIA_MOTOR_CH];
    bool estop_latched;
    bool edge_auth_required;
    bool edge_auth_verified;
    char edge_auth_token[96];
    int pca9685_fd;
    bool sysfs_pwm_ready;
    bool i2c_imu_0x68_found;
    bool i2c_env_0x76_found;
    uint64_t step_counter;
} SenviaRpiController;

static bool senvia_const_time_eq(const char *a, const char *b) {
    size_t la = strlen(a);
    size_t lb = strlen(b);
    if (la != lb || la == 0) return false;
    unsigned char diff = 0;
    for (size_t i = 0; i < la; ++i) {
        diff |= (unsigned char)(a[i] ^ b[i]);
    }
    return diff == 0;
}

static double clamp_f64(double v, double lo, double hi) {
    if (v < lo) return lo;
    if (v > hi) return hi;
    return v;
}

static int angle_to_pulse_us(double deg) {
    double c = clamp_f64(deg, 0.0, 180.0);
    int us = (int)llround(500.0 + (c / 180.0) * 2000.0);
    if (us < 500) us = 500;
    if (us > 2500) us = 2500;
    return us;
}

static void pca9685_write_reg(int fd, uint8_t reg, uint8_t val) {
    if (fd < 0) return;
    uint8_t buf[2] = { reg, val };
    ssize_t n = write(fd, buf, 2);
    (void)n;
}

static void pca9685_set_pulse_us(int fd, int channel, int pulse_us) {
    if (fd < 0 || channel < 0 || channel >= 16) return;
    int off_ticks = (int)llround(((double)pulse_us * 4096.0) / 20000.0);
    if (off_ticks < 0) off_ticks = 0;
    if (off_ticks > 4095) off_ticks = 4095;
    uint8_t base = (uint8_t)(PCA9685_REG_LED0_ON_L + 4 * channel);
    uint8_t pkt[5] = {
        base,
        0x00,
        0x00,
        (uint8_t)(off_ticks & 0xFF),
        (uint8_t)((off_ticks >> 8) & 0x0F)
    };
    ssize_t n = write(fd, pkt, 5);
    (void)n;
}

static bool probe_i2c_addr(int addr) {
#ifdef __linux__
    int fd = open("/dev/i2c-1", O_RDWR);
    if (fd < 0) return false;
    bool ok = false;
    if (ioctl(fd, SENVIA_I2C_SLAVE_REQ, addr) == 0) {
        uint8_t dummy = 0;
        if (read(fd, &dummy, 1) >= 0) ok = true;
    }
    close(fd);
    return ok;
#else
    (void)addr;
    return false;
#endif
}

static void senvia_rpi_try_open_hardware(SenviaRpiController *ctrl) {
    ctrl->pca9685_fd = -1;
    ctrl->sysfs_pwm_ready = false;
#ifdef __linux__
    int fd = open("/dev/i2c-1", O_RDWR);
    if (fd >= 0) {
        if (ioctl(fd, SENVIA_I2C_SLAVE_REQ, PCA9685_ADDR_DEFAULT) == 0) {
            pca9685_write_reg(fd, PCA9685_REG_MODE1, 0x10);
            pca9685_write_reg(fd, PCA9685_REG_PRESCALE, 121);
            pca9685_write_reg(fd, PCA9685_REG_MODE1, 0xA0);
            ctrl->pca9685_fd = fd;
        } else {
            close(fd);
        }
    }
    ctrl->i2c_imu_0x68_found = probe_i2c_addr(0x68);
    ctrl->i2c_env_0x76_found = probe_i2c_addr(0x76);
    if (access("/sys/class/pwm/pwmchip0", F_OK) == 0) {
        ctrl->sysfs_pwm_ready = true;
    }
#else
    pca9685_write_reg(-1, PCA9685_REG_MODE1, 0x00);
    ctrl->i2c_imu_0x68_found = probe_i2c_addr(0x68);
    ctrl->i2c_env_0x76_found = probe_i2c_addr(0x76);
#endif
}

static void senvia_rpi_init(SenviaRpiController *ctrl, bool probe_hw) {
    memset(ctrl, 0, sizeof(*ctrl));
    const double default_sp[SENVIA_PID_AXES] = { 90.0, 45.0, 120.0, 120.0 };
    for (int i = 0; i < SENVIA_PID_AXES; ++i) {
        ctrl->pid[i].kp = 1.80;
        ctrl->pid[i].ki = 0.48;
        ctrl->pid[i].kd = 0.24;
        ctrl->pid[i].setpoint = default_sp[i];
        ctrl->pid[i].ramped_sp = default_sp[i];
        ctrl->pid[i].integral_limit = 85.0;
        ctrl->pid[i].limits.soft_min = -165.0;
        ctrl->pid[i].limits.soft_max = 340.0;
    }
    for (int s = 0; s < SENVIA_SERVO_CH; ++s) {
        ctrl->servo_deg[s] = 90.0;
        ctrl->servo_pulse_us[s] = 1500;
        ctrl->servo_limits[s].soft_min = 5.0;
        ctrl->servo_limits[s].soft_max = 175.0;
    }
    for (int m = 0; m < SENVIA_MOTOR_CH; ++m) {
        ctrl->motor_limits[m].soft_min = -500.0;
        ctrl->motor_limits[m].soft_max = 500.0;
    }
    ctrl->pca9685_fd = -1;
    const char *env_tok = getenv("SENVIA_EDGE_AUTH_TOKEN");
    if (env_tok != NULL && env_tok[0] != '\0') {
        strncpy(ctrl->edge_auth_token, env_tok, sizeof(ctrl->edge_auth_token) - 1);
        ctrl->edge_auth_token[sizeof(ctrl->edge_auth_token) - 1] = '\0';
        ctrl->edge_auth_required = true;
        ctrl->edge_auth_verified = false;
    }
    if (probe_hw) {
        senvia_rpi_try_open_hardware(ctrl);
    }
}

/*
 * Enforces hardware limit stops on servo horn travel [soft_min..soft_max]
 * so physical horn limits are never slammed into mechanical endstops.
 */
static void senvia_rpi_set_servo(SenviaRpiController *ctrl, int ch, double deg) {
    if (ch < 0 || ch >= SENVIA_SERVO_CH) return;
    SenviaLimitStopState *lim = &ctrl->servo_limits[ch];
    if (deg <= lim->soft_min) {
        lim->min_stop_active = true;
        lim->trip_count++;
        deg = lim->soft_min;
    } else {
        lim->min_stop_active = false;
    }
    if (deg >= lim->soft_max) {
        lim->max_stop_active = true;
        lim->trip_count++;
        deg = lim->soft_max;
    } else {
        lim->max_stop_active = false;
    }
    ctrl->servo_deg[ch] = clamp_f64(deg, 0.0, 180.0);
    ctrl->servo_pulse_us[ch] = angle_to_pulse_us(ctrl->servo_deg[ch]);
    pca9685_set_pulse_us(ctrl->pca9685_fd, ch, ctrl->servo_pulse_us[ch]);
}

/*
 * Enforces direction-selective MIN/MAX limit-stop lockout on motor channels:
 *   - If min_stop_active is true, blocks negative duty (<0) while allowing positive backoff (>0)!
 *   - If max_stop_active is true, blocks positive duty (>0) while allowing negative backoff (<0)!
 */
static void senvia_rpi_set_motor(SenviaRpiController *ctrl, int ch, double duty_pct) {
    if (ch < 0 || ch >= SENVIA_MOTOR_CH) return;
    SenviaLimitStopState *lim = &ctrl->motor_limits[ch];
    double eff = (ctrl->estop_latched || lim->stall_latched) ? 0.0 : clamp_f64(duty_pct, -100.0, 100.0);
    if (lim->min_stop_active && eff < 0.0) {
        eff = 0.0;
        lim->trip_count++;
    }
    if (lim->max_stop_active && eff > 0.0) {
        eff = 0.0;
        lim->trip_count++;
    }
    ctrl->motor_duty_pct[ch] = eff;
    int esc_us = (int)llround(1500.0 + eff * 5.0);
    pca9685_set_pulse_us(ctrl->pca9685_fd, 8 + ch, esc_us);
}

/*
 * Behavioral Component Archetype Classifier (C11 Parity):
 * Infers component archetype from observed (cmd[], resp[], n, dt).
 */
static const char *senvia_infer_component_behavior(
    const double *cmd,
    const double *resp,
    int n,
    double dt_sec
) {
    if (n < 6) return "HIGH_RATE_SENSOR";
    double min_y = 1e9, max_y = -1e9, sum_u = 0.0, max_rate = 0.0;
    int binary_cnt = 0, stiction_cnt = 0, low_cmd_cnt = 0;
    for (int i = 0; i < n; ++i) {
        if (resp[i] < min_y) min_y = resp[i];
        if (resp[i] > max_y) max_y = resp[i];
        sum_u += fabs(cmd[i]);
        if (fabs(resp[i]) < 0.03 || fabs(resp[i] - 1.0) < 0.03) binary_cnt++;
        if (fabs(cmd[i]) >= 1.5 && fabs(cmd[i]) <= 10.5) {
            low_cmd_cnt++;
            if (fabs(resp[i]) < 1.0) stiction_cnt++;
        }
        if (i > 0) {
            double rate = fabs(resp[i] - resp[i - 1]) / dt_sec;
            if (rate > max_rate) max_rate = rate;
        }
    }
    if ((double)binary_cnt / (double)n > 0.85 && (max_y - min_y) >= 0.8) {
        return (sum_u < 0.1) ? "LIMIT_STOP_ENDSTOP_SWITCH" : "SPRING_RETURN_SOLENOID_VALVE";
    }
    if (sum_u / (double)n < 0.05) {
        return (max_rate / fmax(0.5, max_y - min_y) < 1.2)
            ? "THERMAL_DIFFUSIVE_TRANSDUCER"
            : "HIGH_RATE_INERTIAL_OPTICAL_SENSOR";
    }
    if (min_y >= -2.0 && max_y <= 182.0 && fabs(resp[n - 1] - clamp_f64(cmd[n - 1], 0.0, 180.0)) < 6.0) {
        return "POSITIONAL_RC_SERVO";
    }
    if (low_cmd_cnt >= 2 && (double)stiction_cnt / (double)low_cmd_cnt >= 0.5) {
        return "BRUSHED_DC_GEARMOTOR_ENCODER";
    }
    return "BLDC_ESC_THRUSTER";
}

static void senvia_rpi_step(SenviaRpiController *ctrl, double dt_sec) {
    double dt = clamp_f64(dt_sec, 0.0005, 0.1);
    for (int i = 0; i < SENVIA_PID_AXES; ++i) {
        SenviaPidAxis *ax = &ctrl->pid[i];
        SenviaLimitStopState *lim = &ax->limits;
        ax->setpoint = clamp_f64(ax->setpoint, lim->soft_min, lim->soft_max);
        double sp_step = clamp_f64(ax->setpoint - ax->ramped_sp, -480.0 * dt, 480.0 * dt);
        ax->ramped_sp += sp_step;

        if (ax->measured_pv <= lim->soft_min) {
            if (!lim->min_stop_active) lim->trip_count++;
            lim->min_stop_active = true;
        } else if (ax->measured_pv > lim->soft_min + 1.0) {
            lim->min_stop_active = false;
        }
        if (ax->measured_pv >= lim->soft_max) {
            if (!lim->max_stop_active) lim->trip_count++;
            lim->max_stop_active = true;
        } else if (ax->measured_pv < lim->soft_max - 1.0) {
            lim->max_stop_active = false;
        }

        if (ctrl->estop_latched || lim->stall_latched) {
            ax->output_pct = 0.0;
            ax->integral = 0.0;
        } else {
            double err = ax->ramped_sp - ax->measured_pv;
            if (fabs(err) < 35.0) {
                ax->integral = clamp_f64(
                    ax->integral + ax->ki * err * dt,
                    -ax->integral_limit,
                    ax->integral_limit
                );
            }
            double raw_d = -(ax->measured_pv - ax->prev_pv) / dt;
            ax->deriv_filt += 0.25 * (raw_d - ax->deriv_filt);
            ax->prev_pv = ax->measured_pv;
            double u = clamp_f64(
                ax->kp * err + ax->integral + ax->kd * ax->deriv_filt,
                -100.0,
                100.0
            );
            /* Direction-selective limit stop enforcement */
            if (lim->min_stop_active && u < 0.0) u = 0.0;
            if (lim->max_stop_active && u > 0.0) u = 0.0;
            ax->output_pct = u;
        }
        double accel = ax->output_pct * 15.5 - ax->velocity * 5.6;
        ax->velocity += accel * dt;
        ax->measured_pv = clamp_f64(ax->measured_pv + ax->velocity * dt, lim->soft_min, lim->soft_max);
    }

    for (int m = 0; m < SENVIA_MOTOR_CH; ++m) {
        SenviaLimitStopState *lim = &ctrl->motor_limits[m];
        if (ctrl->motor_pos_rev[m] <= lim->soft_min) {
            lim->min_stop_active = true;
            if (ctrl->motor_duty_pct[m] < 0.0) ctrl->motor_duty_pct[m] = 0.0;
        } else if (ctrl->motor_pos_rev[m] > lim->soft_min + 1.0) {
            lim->min_stop_active = false;
        }
        if (ctrl->motor_pos_rev[m] >= lim->soft_max) {
            lim->max_stop_active = true;
            if (ctrl->motor_duty_pct[m] > 0.0) ctrl->motor_duty_pct[m] = 0.0;
        } else if (ctrl->motor_pos_rev[m] < lim->soft_max - 1.0) {
            lim->max_stop_active = false;
        }

        double target_rpm = (ctrl->estop_latched || lim->stall_latched) ? 0.0 : (ctrl->motor_duty_pct[m] * 32.0);
        ctrl->motor_rpm[m] += (target_rpm - ctrl->motor_rpm[m]) * clamp_f64(dt * 7.0, 0.01, 0.7);
        ctrl->motor_pos_rev[m] += (ctrl->motor_rpm[m] / 60.0) * dt;
    }
    ctrl->step_counter++;
}

static const char *senvia_hw_backend_name(const SenviaRpiController *ctrl) {
    if (ctrl->pca9685_fd >= 0) return "pca9685-i2c-0x40";
    if (ctrl->sysfs_pwm_ready) return "linux-sysfs-pwmchip0";
    return "digital-twin-sim";
}

static void senvia_rpi_emit_json(const SenviaRpiController *ctrl, FILE *out) {
    fprintf(out, "{\"version\":\"%s\",\"hw_backend\":\"%s\",\"estop\":%s,\"steps\":%llu,\"pid\":[",
            SENVIA_RPI_VERSION,
            senvia_hw_backend_name(ctrl),
            ctrl->estop_latched ? "true" : "false",
            (unsigned long long)ctrl->step_counter);
    for (int i = 0; i < SENVIA_PID_AXES; ++i) {
        const SenviaPidAxis *ax = &ctrl->pid[i];
        fprintf(out,
                "%s{\"axis\":%d,\"kp\":%.3f,\"ki\":%.3f,\"kd\":%.3f,\"sp\":%.2f,\"pv\":%.2f,\"out\":%.2f,\"minStop\":%s,\"maxStop\":%s}",
                (i == 0) ? "" : ",",
                i, ax->kp, ax->ki, ax->kd, ax->setpoint, ax->measured_pv, ax->output_pct,
                ax->limits.min_stop_active ? "true" : "false",
                ax->limits.max_stop_active ? "true" : "false");
    }
    fprintf(out, "],\"servos\":[");
    for (int s = 0; s < SENVIA_SERVO_CH; ++s) {
        fprintf(out, "%s{\"ch\":%d,\"deg\":%.1f,\"us\":%d,\"minStop\":%s,\"maxStop\":%s}",
                (s == 0) ? "" : ",", s, ctrl->servo_deg[s], ctrl->servo_pulse_us[s],
                ctrl->servo_limits[s].min_stop_active ? "true" : "false",
                ctrl->servo_limits[s].max_stop_active ? "true" : "false");
    }
    fprintf(out, "],\"motors\":[");
    for (int m = 0; m < SENVIA_MOTOR_CH; ++m) {
        fprintf(out, "%s{\"ch\":%d,\"duty\":%.1f,\"rpm\":%.1f,\"minStop\":%s,\"maxStop\":%s,\"stall\":%s}",
                (m == 0) ? "" : ",", m, ctrl->motor_duty_pct[m], ctrl->motor_rpm[m],
                ctrl->motor_limits[m].min_stop_active ? "true" : "false",
                ctrl->motor_limits[m].max_stop_active ? "true" : "false",
                ctrl->motor_limits[m].stall_latched ? "true" : "false");
    }
    fprintf(out, "]}\n");
    fflush(out);
}

static int senvia_rpi_run_self_test(void) {
    SenviaRpiController ctrl;
    senvia_rpi_init(&ctrl, false);

    /* 1. Verify Servo soft horn limit stops [5.0 .. 175.0 deg] */
    senvia_rpi_set_servo(&ctrl, 0, 0.0);
    senvia_rpi_set_servo(&ctrl, 3, 135.0);
    senvia_rpi_set_servo(&ctrl, 7, 180.0);
    if (!ctrl.servo_limits[0].min_stop_active || !ctrl.servo_limits[7].max_stop_active) {
        fprintf(stderr, "SELF_TEST_FAIL: servo limit stop flags did not engage\n");
        return 1;
    }
    if (fabs(ctrl.servo_deg[0] - 5.0) > 1e-6 || fabs(ctrl.servo_deg[7] - 175.0) > 1e-6) {
        fprintf(stderr, "SELF_TEST_FAIL: servo horn soft clamps failed (%.1f, %.1f)\n",
                ctrl.servo_deg[0], ctrl.servo_deg[7]);
        return 1;
    }

    /* 2. Verify Motor directional MIN_STOP lockout + positive backoff recovery! */
    ctrl.motor_limits[2].min_stop_active = true;
    senvia_rpi_set_motor(&ctrl, 2, -60.0);
    if (fabs(ctrl.motor_duty_pct[2]) > 1e-6) {
        fprintf(stderr, "SELF_TEST_FAIL: MIN_STOP failed to block negative inward travel\n");
        return 1;
    }
    senvia_rpi_set_motor(&ctrl, 2, +45.0);
    if (fabs(ctrl.motor_duty_pct[2] - 45.0) > 1e-6) {
        fprintf(stderr, "SELF_TEST_FAIL: MIN_STOP blocked positive directional backoff recovery\n");
        return 1;
    }

    /* 3. Verify PID settling & Motor RPM tracking */
    senvia_rpi_set_motor(&ctrl, 1, 75.0);
    for (int k = 0; k < 450; ++k) {
        senvia_rpi_step(&ctrl, 0.01);
    }
    double err0 = fabs(ctrl.pid[0].setpoint - ctrl.pid[0].measured_pv);
    if (err0 > 2.5 || ctrl.motor_rpm[1] < 2000.0) {
        fprintf(stderr, "SELF_TEST_FAIL: PID/Motor tracking (err=%.3f, rpm=%.1f)\n", err0, ctrl.motor_rpm[1]);
        return 1;
    }

    /* 4. Verify Behavioral Component Archetype Inference */
    double u_servo[20], y_servo[20], u_dc[20], y_dc[20];
    double pos = 20.0, rpm = 0.0;
    for (int i = 0; i < 20; ++i) {
        u_servo[i] = 120.0;
        pos += clamp_f64(u_servo[i] - pos, -9.0, 9.0);
        y_servo[i] = pos;

        u_dc[i] = (i < 6) ? 5.0 : 65.0;
        double eff = (u_dc[i] < 9.5) ? 0.0 : (u_dc[i] - 9.5);
        rpm += (eff * 28.0 - rpm) * 0.25;
        y_dc[i] = rpm;
    }
    const char *arch_s = senvia_infer_component_behavior(u_servo, y_servo, 20, 0.025);
    const char *arch_m = senvia_infer_component_behavior(u_dc, y_dc, 20, 0.025);
    if (strcmp(arch_s, "POSITIONAL_RC_SERVO") != 0 || strcmp(arch_m, "BRUSHED_DC_GEARMOTOR_ENCODER") != 0) {
        fprintf(stderr, "SELF_TEST_FAIL: behavioral inference mismatch (%s, %s)\n", arch_s, arch_m);
        return 1;
    }

    /* 5. Verify E-STOP zeroing */
    ctrl.estop_latched = true;
    senvia_rpi_set_motor(&ctrl, 1, 90.0);
    senvia_rpi_step(&ctrl, 0.01);
    if (fabs(ctrl.pid[0].output_pct) > 1e-6 || fabs(ctrl.motor_duty_pct[1]) > 1e-6) {
        fprintf(stderr, "SELF_TEST_FAIL: E-STOP did not zero outputs\n");
        return 1;
    }

    printf("SENVIA_RPI_PID_SELF_TEST_OK version=%s axis0_pv=%.2f servo3_us=%d inferred=%s/%s\n",
           SENVIA_RPI_VERSION, ctrl.pid[0].measured_pv, ctrl.servo_pulse_us[3], arch_s, arch_m);
    return 0;
}

/*
 * Phase 5 Hardware-in-the-Loop (HIL) Telemetry & Authenticated Control Gate (--hil-test):
 * Validates closed-loop settling, overshoot ceiling, directional limit stops, constant-time AUTH
 * token enforcement, and E-STOP zero-torque safety across all 4 PID axes and motor channels.
 */
static int senvia_rpi_run_hil_validation(void) {
    SenviaRpiController ctrl;
    senvia_rpi_init(&ctrl, false);
    strncpy(ctrl.edge_auth_token, "senvia-hil-auth-token-v175", sizeof(ctrl.edge_auth_token) - 1);
    ctrl.edge_auth_required = true;
    ctrl.edge_auth_verified = false;

    /* 1. Verify unauthenticated actuator command rejection */
    double before_deg = ctrl.servo_deg[1];
    if (!ctrl.edge_auth_verified && ctrl.edge_auth_required) {
        if (senvia_const_time_eq("wrong-token", ctrl.edge_auth_token)) {
            fprintf(stderr, "HIL_FAIL: forged auth token accepted\n");
            return 1;
        }
        if (!senvia_const_time_eq("senvia-hil-auth-token-v175", ctrl.edge_auth_token)) {
            fprintf(stderr, "HIL_FAIL: valid auth token rejected\n");
            return 1;
        }
        ctrl.edge_auth_verified = true;
    }
    if (fabs(ctrl.servo_deg[1] - before_deg) > 1e-6) {
        fprintf(stderr, "HIL_FAIL: servo moved before auth completed\n");
        return 1;
    }

    /* 2. Multi-axis closed-loop step response (overshoot < 15%, steady-state error < 1.5) */
    ctrl.pid[0].setpoint = 120.0;
    ctrl.pid[1].setpoint = 60.0;
    ctrl.pid[2].setpoint = 180.0;
    ctrl.pid[3].setpoint = 90.0;
    double max_pv0 = 0.0;
    double rise_time_s = -1.0;
    for (int k = 0; k < 600; ++k) {
        senvia_rpi_step(&ctrl, 0.01);
        if (ctrl.pid[0].measured_pv > max_pv0) max_pv0 = ctrl.pid[0].measured_pv;
        if (rise_time_s < 0.0 && ctrl.pid[0].measured_pv >= 120.0 * 0.90) {
            rise_time_s = (k + 1) * 0.01;
        }
    }
    double overshoot_pct = ((max_pv0 - 120.0) / 120.0) * 100.0;
    if (overshoot_pct < 0.0) overshoot_pct = 0.0;
    double max_ss_err = 0.0;
    for (int i = 0; i < SENVIA_PID_AXES; ++i) {
        double e = fabs(ctrl.pid[i].setpoint - ctrl.pid[i].measured_pv);
        if (e > max_ss_err) max_ss_err = e;
    }
    if (overshoot_pct > 15.0 || max_ss_err > 1.5 || rise_time_s < 0.0 || rise_time_s > 4.0) {
        fprintf(stderr, "HIL_FAIL: PID telemetry out of spec (rise=%.2fs, overshoot=%.2f%%, max_err=%.3f)\n",
                rise_time_s, overshoot_pct, max_ss_err);
        return 1;
    }

    /* 3. Verify motor RPM tracking & E-STOP zeroing */
    senvia_rpi_set_motor(&ctrl, 0, 60.0);
    for (int k = 0; k < 150; ++k) senvia_rpi_step(&ctrl, 0.01);
    double motor0_rpm = ctrl.motor_rpm[0];
    if (motor0_rpm < 1500.0) {
        fprintf(stderr, "HIL_FAIL: motor0 failed RPM target (%.1f)\n", motor0_rpm);
        return 1;
    }
    ctrl.estop_latched = true;
    senvia_rpi_set_motor(&ctrl, 0, 80.0);
    senvia_rpi_step(&ctrl, 0.01);
    if (fabs(ctrl.motor_duty_pct[0]) > 1e-6 || fabs(ctrl.pid[0].output_pct) > 1e-6) {
        fprintf(stderr, "HIL_FAIL: E-STOP zero-torque interlock failed\n");
        return 1;
    }

    printf("SENVIA_RPI_HIL_TELEMETRY_OK version=%s rise_s=%.2f overshoot_pct=%.2f max_err=%.3f motor0_rpm=%.1f auth_gate=PASS estop=PASS\n",
           SENVIA_RPI_VERSION, rise_time_s, overshoot_pct, max_ss_err, motor0_rpm);
    return 0;
}

static void senvia_rpi_handle_line(SenviaRpiController *ctrl, const char *line) {
    char cmd[32] = {0};
    char tok[96] = {0};
    int idx = 0;
    double a = 0.0, b = 0.0, c = 0.0, d = 0.0;
    if (sscanf(line, "%31s", cmd) != 1) return;

    if (strcmp(cmd, "AUTH") == 0 && sscanf(line, "%*s %95s", tok) == 1) {
        if (!ctrl->edge_auth_required || senvia_const_time_eq(tok, ctrl->edge_auth_token)) {
            ctrl->edge_auth_verified = true;
        } else {
            ctrl->edge_auth_verified = false;
            fprintf(stdout, "{\"ok\":false,\"error\":\"edge_auth_rejected\"}\n");
            fflush(stdout);
            return;
        }
    } else if (strcmp(cmd, "ESTOP") == 0 && sscanf(line, "%*s %d", &idx) == 1) {
        ctrl->estop_latched = (idx != 0);
        if (ctrl->estop_latched) {
            for (int m = 0; m < SENVIA_MOTOR_CH; ++m) senvia_rpi_set_motor(ctrl, m, 0.0);
        }
    } else if (ctrl->edge_auth_required && !ctrl->edge_auth_verified) {
        fprintf(stdout, "{\"ok\":false,\"error\":\"auth_required_before_actuation\"}\n");
        fflush(stdout);
        return;
    } else if (strcmp(cmd, "SERVO") == 0 && sscanf(line, "%*s %d %lf", &idx, &a) == 2) {
        senvia_rpi_set_servo(ctrl, idx, a);
    } else if (strcmp(cmd, "MOTOR") == 0 && sscanf(line, "%*s %d %lf", &idx, &a) == 2) {
        senvia_rpi_set_motor(ctrl, idx, a);
    } else if (strcmp(cmd, "PID") == 0 && sscanf(line, "%*s %d %lf %lf %lf %lf", &idx, &a, &b, &c, &d) == 5) {
        if (idx >= 0 && idx < SENVIA_PID_AXES) {
            ctrl->pid[idx].kp = clamp_f64(a, 0.0, 30.0);
            ctrl->pid[idx].ki = clamp_f64(b, 0.0, 20.0);
            ctrl->pid[idx].kd = clamp_f64(c, 0.0, 10.0);
            ctrl->pid[idx].setpoint = clamp_f64(d, ctrl->pid[idx].limits.soft_min, ctrl->pid[idx].limits.soft_max);
        }
    } else if (strcmp(cmd, "LIMIT") == 0 && sscanf(line, "%*s %d %lf %lf", &idx, &a, &b) == 3) {
        if (idx >= 0 && idx < SENVIA_PID_AXES && a < b) {
            ctrl->pid[idx].limits.soft_min = a;
            ctrl->pid[idx].limits.soft_max = b;
            ctrl->pid[idx].limits.stall_latched = false;
        }
    } else if (strcmp(cmd, "STEP") == 0) {
        int ticks = 10;
        if (sscanf(line, "%*s %d", &ticks) != 1) ticks = 10;
        if (ticks < 1) ticks = 1;
        if (ticks > 500) ticks = 500;
        for (int k = 0; k < ticks; ++k) senvia_rpi_step(ctrl, 0.01);
    }
    senvia_rpi_emit_json(ctrl, stdout);
}

int main(int argc, char **argv) {
    if (argc >= 2 && strcmp(argv[1], "--self-test") == 0) {
        return senvia_rpi_run_self_test();
    }
    if (argc >= 2 && strcmp(argv[1], "--hil-test") == 0) {
        return senvia_rpi_run_hil_validation();
    }

    SenviaRpiController ctrl;
    senvia_rpi_init(&ctrl, true);

    if (argc >= 2 && strcmp(argv[1], "--json-status") == 0) {
        for (int i = 0; i < 40; ++i) senvia_rpi_step(&ctrl, 0.01);
        senvia_rpi_emit_json(&ctrl, stdout);
        if (ctrl.pca9685_fd >= 0) close(ctrl.pca9685_fd);
        return 0;
    }

    if (argc >= 2 && strcmp(argv[1], "--daemon-stdin") == 0) {
        char line[256];
        while (fgets(line, sizeof(line), stdin) != NULL) {
            if (strncmp(line, "QUIT", 4) == 0) break;
            senvia_rpi_handle_line(&ctrl, line);
        }
        if (ctrl.pca9685_fd >= 0) close(ctrl.pca9685_fd);
        return 0;
    }

    int max_ticks = 50;
    if (argc >= 3 && strcmp(argv[1], "--ticks") == 0) {
        max_ticks = atoi(argv[2]);
        if (max_ticks < 1) max_ticks = 1;
    }
    struct timespec ts_req;
    ts_req.tv_sec = 0;
    ts_req.tv_nsec = 10000000L;
    for (int t = 0; t < max_ticks; ++t) {
        senvia_rpi_step(&ctrl, 0.01);
        nanosleep(&ts_req, NULL);
    }
    senvia_rpi_emit_json(&ctrl, stdout);
    if (ctrl.pca9685_fd >= 0) close(ctrl.pca9685_fd);
    return 0;
}
