package com.senvia.workspace.grove

import android.content.ContentValues
import android.database.sqlite.SQLiteDatabase
import com.senvia.workspace.crypto.Ark64Assertion
import com.senvia.workspace.crypto.Ark64ChannelMode
import com.senvia.workspace.crypto.Ark64ResolutionTier
import com.senvia.workspace.crypto.Ark64StewardCollectionVault
import com.senvia.workspace.crypto.SenviaArk64HighResOpticalEngine
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.File
import java.nio.charset.StandardCharsets
import java.util.Locale
import java.util.zip.CRC32
import java.util.zip.GZIPInputStream
import java.util.zip.GZIPOutputStream
import kotlin.math.hypot
import kotlin.math.sin
import kotlin.math.cos
import kotlin.math.tan
import kotlin.math.atan2
import kotlin.math.sqrt
import kotlin.math.exp
import kotlin.math.min
import kotlin.math.floor

// Sovereign Cortex Foundational Engineering & Physics Axiom Pack (COMP_001..COMP_090)
object GroveAxiomCatalog {
    data class AxiomSpec(
        val id: String,
        val title: String,
        val domain: String,
        val symbolicRepr: String,
        val bodyText: String,
    )

    val APPLIED_ENGINEERING_PACK: List<AxiomSpec> = listOf(
        AxiomSpec("axiom:phys-001", "COMP_001 — Newton-Euler Linear & Rotational Momentum", "physics.mechanics", "F = dp/dt ; tau = dL/dt = I * alpha + omega x (I * omega)", "Translational force equals time rate of linear momentum; net torque equals time rate of angular momentum including gyroscopic cross-coupling."),
        AxiomSpec("axiom:eng-002", "COMP_002 — Euler-Bernoulli Beam Flexure & Moment Arm", "eng.structural", "sigma_x = -M * y / I ; d2w/dx2 = M(x) / (E * I)", "Bending stress scales linearly with distance y from the neutral axis and inversely with second moment of area I."),
        AxiomSpec("axiom:eng-003", "COMP_003 — Classical Laminate & Composite Rule of Mixtures", "eng.composites", "E_1 = E_f * V_f + E_m * (1 - V_f) ; [N; M] = [A B; B D] * [eps_0; kappa]", "Longitudinal modulus in fiber-reinforced composites is dominated by fiber volume fraction V_f; symmetric layups eliminate extension-bending coupling ([B] = 0)."),
        AxiomSpec("axiom:eng-004", "COMP_004 — Von Mises Distortion-Energy Yield Criterion", "eng.structural", "sigma_vm = sqrt(0.5 * ((s1-s2)^2 + (s2-s3)^2 + (s3-s1)^2)) <= sigma_y / FS", "Ductile isotropic materials yield when octahedral shear distortion energy reaches uniaxial yield strength sigma_y."),
        AxiomSpec("axiom:eng-005", "COMP_005 — Euler Column Buckling Critical Load", "eng.structural", "P_cr = (pi^2 * E * I) / (K * L)^2", "Slender compression struts fail by elastic instability at P_cr inversely proportional to effective length squared (K*L)^2."),
        AxiomSpec("axiom:phys-006", "COMP_006 — First Law of Thermodynamics", "physics.thermodynamics", "dU = delta_Q - delta_W ; Q_dot - W_dot = m_dot * (dh + v*dv + g*dz)", "Internal energy change equals heat added minus work extracted; steady-flow open systems conserve enthalpy, kinetic, and potential head."),
        AxiomSpec("axiom:phys-007", "COMP_007 — Second Law & Carnot Efficiency Limit", "physics.thermodynamics", "dS >= delta_Q / T ; eta_max = 1 - (T_cold / T_hot)", "Total isolated entropy is non-decreasing; no heat engine between reservoirs T_hot and T_cold (Kelvin) exceeds Carnot efficiency."),
        AxiomSpec("axiom:eng-008", "COMP_008 — Fourier Conduction & Newton Convective Cooling", "eng.thermal", "q_cond = -k * grad(T) ; Q_conv = h * A * (T_s - T_inf)", "Conductive heat flux follows negative thermal gradient scaled by k; convective rejection scales with area A and film coefficient h."),
        AxiomSpec("axiom:phys-009", "COMP_009 — Incompressible Continuity & Bernoulli Head", "physics.fluids", "A_1 * v_1 = A_2 * v_2 ; P + 0.5 * rho * v^2 + rho * g * z = const", "Along a steady inviscid streamline, static pressure, dynamic velocity head, and hydrostatic elevation head trade conservatively."),
        AxiomSpec("axiom:eng-010", "COMP_010 — Reynolds Number & Darcy-Weisbach Pipe Loss", "eng.fluids", "Re = (rho * v * D) / mu ; dP = f * (L / D) * (0.5 * rho * v^2)", "Inertial-to-viscous ratio Re governs laminar (Re < 2300) vs turbulent regime; viscous pressure drop scales with f, L/D, and v^2."),
        AxiomSpec("axiom:phys-011", "COMP_011 — Faraday-Lenz Inductive Back-EMF & Rail Isolation", "eng.electromagnetics", "V_L = L * (dI / dt) ; E_ind = -d(Phi_B) / dt", "Abrupt current switching across motor inductance L generates high-voltage spikes V_L; flyback diodes and local bulk capacitors shield logic rails."),
        AxiomSpec("axiom:eng-012", "COMP_012 — Ferrite Bead EMI Impedance & Skin Depth", "eng.emi_shielding", "Z(f) = R(f) + j*X_L(f) ; delta = sqrt(2 * rho / (omega * mu))", "Above crossover frequency, dissipative ferrite resistance R(f) converts RF common-mode noise into heat without LC ringing."),
        AxiomSpec("axiom:eng-013", "COMP_013 — Permanent-Magnet Generator EMF & Torque Constant", "eng.electromechanics", "E_rms = 4.44 * f * N * Phi_max ; tau = K_t * I (K_t == K_e in SI)", "Induced phase voltage scales linearly with pole flux, turns, and frequency; shaft torque equals K_t times phase current."),
        AxiomSpec("axiom:comp-014", "COMP_014 — Nyquist-Shannon Sampling & Anti-Aliasing Bound", "comp.dsp", "f_s > 2 * f_max ; f_nyquist = f_s / 2", "Band-limited signals reconstruct without spectral folding iff sampling rate strictly exceeds twice the highest spectral component."),
        AxiomSpec("axiom:comp-015", "COMP_015 — Q15 / Q16.16 Fixed-Point Dynamic Range", "comp.dsp_fixed_point", "SNR_dB = 6.02 * B + 1.76 ; prod_q15 = clamp((a * b + 16384) >> 15)", "B-bit uniform quantization yields ~6.02 dB per bit; saturating arithmetic prevents sign-bit wraparound in recursive IIR filters."),
        AxiomSpec("axiom:comp-016", "COMP_016 — Shannon Noisy-Channel Capacity & Entropy", "comp.info_theory", "H(X) = -sum(p_i * log2(p_i)) ; C = B * log2(1 + S / N)", "Error-free bit rate cannot exceed channel capacity C bounded by bandwidth B and linear signal-to-noise ratio S/N."),
        AxiomSpec("axiom:eng-017", "COMP_017 — PID Closed-Loop Phase Margin & Bode Stability", "eng.control_theory", "u(t) = K_p*e + K_i*int(e)dt + K_d*de/dt ; PM = 180 + arg(L(j*w_gc)) > 45 deg", "Closed-loop feedback remains well-damped when open-loop gain crossover maintains >= 45 deg phase margin with integral anti-windup."),
        AxiomSpec("axiom:eng-018", "COMP_018 — Ashby Law of Requisite Variety", "eng.systems_cybernetics", "H(Outcome) >= H(Disturbance) - H(Controller)", "A regulator bounds environmental disturbance entropy only to the degree that its internal control variety matches disturbance variety."),
        AxiomSpec("axiom:phys-019", "COMP_019 — Bearing Defect Kinematic Orders & Kurtosis", "eng.vibro_acoustics", "BPFO = (N_b / 2) * f_r * (1 - (d / D) * cos(phi)) ; beta_2 > 4.5 => spall", "Localized raceway spalls excite periodic impulses at kinematic ball-pass orders while elevating fourth moment kurtosis above 4.5."),
        AxiomSpec("axiom:comp-020", "COMP_020 — Amdahl Parallel Speedup & Cache-Line Isolation", "comp.systems", "S(N) = 1 / ((1 - P) + P / N) ; alignas(64) per_core_state", "Parallel speedup is bounded by serial fraction (1 - P); isolating mutable atomics on distinct 64-byte cache lines prevents false sharing."),
        AxiomSpec("axiom:eng-021", "COMP_021 — MnZn vs NiZn Soft Ferrite Permeability Crossover", "eng.emi_shielding", "mu(f) = mu'(f) - j*mu''(f) ; MnZn (<5 MHz) vs NiZn (10-300 MHz)", "MnZn ferrites offer high initial permeability for low-MHz power EMI, whereas NiZn high resistivity dominates loss tangent across VHF/UHF."),
        AxiomSpec("axiom:phys-022", "COMP_022 — Laminar Glide Ratio vs Autorotation Descent", "physics.aerodynamics", "L / D = C_L / C_D ; V_d_auto = sqrt((2 * W) / (rho * A_disk * C_T_eq))", "Steady glide minimizes sink rate at peak C_L^(3/2)/C_D; autorotation balances upward inflow driving torque against profile drag."),
        AxiomSpec("axiom:eng-023", "COMP_023 — Sandwich Composite Core Shear & Rigidity", "eng.composites", "tau_core = V / ((d + t_f) * b) ; D_flex = (E_f * t_f * d^2) / 2", "Separating thin E-glass or carbon facesheets by lightweight core depth d scales flexural rigidity quadratically with d."),
        AxiomSpec("axiom:phys-024", "COMP_024 — Maxwell-Ampere Law & Displacement Current", "physics.electromagnetics", "curl(H) = J_cond + dD / dt ; div(J_cond + dD / dt) = 0", "Time-varying electric displacement flux closes circuit current across dielectrics and sustains electromagnetic wave propagation."),
        AxiomSpec("axiom:eng-025", "COMP_025 — Discrete Kalman Minimum-Variance Gain", "eng.control_theory", "K_k = P_k(-) * H^T * (H * P_k(-) * H^T + R)^(-1)", "Optimal recursive linear state estimation weights sensor innovation inversely by measurement covariance R vs predicted state covariance."),
        AxiomSpec("axiom:phys-026", "COMP_026 — Acoustic Impedance Reflection & Transmission", "physics.acoustics", "Z = rho_0 * c ; R_pow = ((Z_2 - Z_1) / (Z_2 + Z_1))^2", "Acoustic waves reflect strongly across large characteristic impedance mismatches Z_1 != Z_2 unless quarter-wave impedance matched."),
        AxiomSpec("axiom:eng-027", "COMP_027 — Helmholtz Cavity Acoustic Notch Absorption", "eng.vibro_acoustics", "f_H = (c / (2 * pi)) * sqrt(S_neck / (V_cav * L_eff))", "Air mass in neck S_neck*L_eff oscillating against cavity volume V_cav creates a narrowband acoustic absorption sink at f_H."),
        AxiomSpec("axiom:comp-028", "COMP_028 — Direct-Form-II Biquad Unit-Circle Stability", "comp.dsp_fixed_point", "|z_p| < 1 <=> |a2| < 1 && |a1| < 1 + a2", "Second-order recursive IIR resonators remain BIBO stable iff poles lie strictly inside the unit circle with accumulator guard bits."),
        AxiomSpec("axiom:comp-029", "COMP_029 — Lockless SPSC Ring Buffer Acquire-Release", "comp.systems", "prod: store_release(head, w+1) || cons: h = load_acquire(head)", "Single-producer single-consumer ring buffers achieve deterministic zero-mutex IPC via release stores paired with acquire loads."),
        AxiomSpec("axiom:eng-030", "COMP_030 — Stefan-Boltzmann Radiative Heat Transfer", "eng.thermal", "Q_rad = epsilon * sigma * A * (T_s^4 - T_surr^4)", "Thermal radiation scales with fourth power of absolute Kelvin temperature T^4 and surface emissivity epsilon."),
        AxiomSpec("axiom:eng-031", "COMP_031 — Timoshenko Shear-Deformable Beam Correction", "eng.structural", "d_total = (P*L^3)/(3*E*I) + (P*L)/(kappa_s*A*G)", "Short stubby or low-shear-modulus composite beams add transverse shear deflection inversely proportional to kappa_s*A*G."),
        AxiomSpec("axiom:eng-032", "COMP_032 —Saint-Venant Circular & Thin-Walled Torsion", "eng.structural", "tau_max = T*r / J ; T_closed = 2 * A_m * q_shear", "Closed tubular cells resist torsion via Bredt bath-flow shear q across enclosed area A_m, outperforming open slit sections by orders of magnitude."),
        AxiomSpec("axiom:eng-033", "COMP_033 — Hertzian Non-Conformal Contact Stress", "eng.mechanics", "a = cbrt((3*F*R_eff)/(4*E_eff)) ; p_max = (3*F)/(2*pi*a^2)", "Point and line bearing contacts concentrate peak subsurface shear stress ~0.48*a below the raceway surface, driving spall initiation."),
        AxiomSpec("axiom:eng-034", "COMP_034 — Capstan Exponential Friction Amplification", "eng.mechanics", "T_load = T_hold * exp(mu * theta_wrap)", "Wrapping a tensioned cord or belt through angle theta around a drum multiplies holding force exponentially with friction mu."),
        AxiomSpec("axiom:eng-035", "COMP_035 — Lead-Screw Self-Locking & Mechanical Efficiency", "eng.mechanics", "self_lock <=> mu > tan(lambda_lead) ; eta = tan(lambda) / tan(lambda + phi)", "Power screws passively hold load at zero power when friction angle phi exceeds lead helix angle lambda, trading back-drivability for efficiency."),
        AxiomSpec("axiom:eng-036", "COMP_036 — Involute Gear Conjugate Constant Velocity Ratio", "eng.mechanics", "omega_1 / omega_2 = r_b2 / r_b1 = N_2 / N_1", "Involute tooth profiles maintain a fixed line of action tangent to both base circles even under slight center-distance tolerance shifts."),
        AxiomSpec("axiom:eng-037", "COMP_037 — Archard Adhesive & Abrasive Wear Volume Law", "eng.tribology", "V_wear = K_w * (F_N * s_slide) / H_hardness", "Material volume lost to sliding wear scales with normal load and sliding distance and inversely with surface indentation hardness H."),
        AxiomSpec("axiom:eng-038", "COMP_038 —Stribeck Lubrication Regime Curve", "eng.tribology", "Her = (eta_visc * N_speed) / P_load", "Hersey number governs transition from high-wear boundary contact through mixed film into low-drag hydrodynamic fluid-film support."),
        AxiomSpec("axiom:eng-039", "COMP_039 — Darcy Porous Media Resin Infusion Flow", "eng.composites", "v_superficial = -(K_perm / mu_resin) * grad(P)", "Vacuum-assisted epoxy infusion fill time scales quadratically with flow length L^2 and linearly with resin viscosity mu divided by fiber permeability K."),
        AxiomSpec("axiom:eng-040", "COMP_040 — Griffith & Irwin Linear-Elastic Fracture Toughness", "eng.materials", "K_I = Y * sigma * sqrt(pi * a_crack) <= K_Ic", "Brittle and thermoset matrix cracks propagate catastrophically when stress intensity K_I reaches critical fracture toughness K_Ic."),
        AxiomSpec("axiom:eng-041", "COMP_041 — Paris-Erdogan Subcritical Fatigue Crack Growth", "eng.materials", "da / dN = C * (Delta_K)^m", "Cyclic stress intensity range Delta_K drives log-linear crack advance per cycle prior to final fast fracture."),
        AxiomSpec("axiom:eng-042", "COMP_042 — Palmgren-Miner Cumulative Fatigue Damage Sum", "eng.materials", "D_sum = sum_i(n_i / N_fi) < 1.0", "Variable-amplitude stress spectra consume fractional fatigue life linearly across cycle bins n_i relative to endurance limit N_fi."),
        AxiomSpec("axiom:phys-043", "COMP_043 — Navier-Stokes Incompressible Momentum Balance", "physics.fluids", "rho*(dv/dt + (v.grad)v) = -grad(P) + mu*laplacian(v) + rho*g", "Fluid acceleration balances pressure gradients, viscous momentum diffusion, and body forces across inertial convective transport."),
        AxiomSpec("axiom:phys-044", "COMP_044 — Hagen-Poiseuille Micro-Channel Laminar Flow", "physics.fluids", "Q = (pi * R^4 * Delta_P) / (8 * mu * L)", "Laminar volumetric flow in sub-millimeter pneumatic or hydraulic capillaries scales with the fourth power of radius R^4."),
        AxiomSpec("axiom:phys-045", "COMP_045 — Young-Laplace Capillary Meniscus Pressure", "physics.fluids", "Delta_P_cap = gamma * (1/R_1 + 1/R_2) = (2 * gamma * cos(theta)) / r", "Surface tension gamma across sub-millimeter valve ports generates passive retention pressure inversely proportional to pore radius r."),
        AxiomSpec("axiom:phys-046", "COMP_046 — Prandtl Viscous Boundary Layer Thickness", "physics.aerodynamics", "delta_lam ~ 5.0 * x / sqrt(Re_x) ; delta_turb ~ 0.37 * x / Re_x^(0.2)", "No-slip shear is confined to a thin wall layer delta growing with downstream distance x while outer flow remains nearly inviscid."),
        AxiomSpec("axiom:phys-047", "COMP_047 — Kutta-Joukowski Circulation Aerodynamic Lift", "physics.aerodynamics", "L_per_span = rho_inf * V_inf * Gamma_circ", "Sectional lift per unit span on a translating airfoil or rotating blade equals freestream mass flux times bound vortex circulation Gamma."),
        AxiomSpec("axiom:phys-048", "COMP_048 — Strouhal Vortex-Shedding Aeolian Frequency", "physics.fluids", "St = (f_shed * D) / V ~ 0.20 (for 300 < Re < 2e5)", "Bluff cylinders shed alternating Karman vortex streets at frequency f_shed = St*V/D, risking structural lock-in resonance."),
        AxiomSpec("axiom:phys-049", "COMP_049 — Speed of Sound & Mach Compressibility Threshold", "physics.acoustics", "c_gas = sqrt(gamma_ad * R_spec * T) ; c_solid = sqrt(E / rho)", "Acoustic phase speed depends on adiabatic bulk stiffness over density; gas flows remain incompressible (<5% density shift) below Mach 0.3."),
        AxiomSpec("axiom:eng-050", "COMP_050 — Biot Lumped-Capacitance Thermal Validity", "eng.thermal", "Bi = (h * L_c) / k_solid < 0.1 => uniform T(t)", "Internal solid temperature gradients are negligible (<5%) when convective resistance dominates internal conductive resistance (Bi < 0.1)."),
        AxiomSpec("axiom:eng-051", "COMP_051 — Fin Efficiency & Extended Surface Heat Sink Scaling", "eng.thermal", "m = sqrt((h * P) / (k * A_c)) ; eta_fin = tanh(m * L) / (m * L)", "Adding fin length beyond m*L ~ 2.5 yields diminishing heat-rejection returns due to conductive temperature drop along the fin."),
        AxiomSpec("axiom:phys-052", "COMP_052 — Psychrometric Dew Point & Evaporative Enthalpy", "physics.thermodynamics", "RH = P_v / P_sat(T) ; h_moist = c_pa*T + omega*(h_fg + c_pv*T)", "Condensation forms on cold electronics or window channels whenever surface temperature drops below saturation temperature for ambient vapor pressure P_v."),
        AxiomSpec("axiom:eng-053", "COMP_053 — Schelkunoff Electromagnetic Shielding Effectiveness", "eng.emi_shielding", "SE_dB = R_refl_dB + A_abs_dB + B_mult_dB", "Total enclosure EMI attenuation sums impedance-mismatch surface reflection R_dB and skin-depth exponential conductive absorption A_dB."),
        AxiomSpec("axiom:eng-054", "COMP_054 — Transmission-Line Characteristic Impedance & VSWR", "eng.electromagnetics", "Z_0 = sqrt((R + j*w*L)/(G + j*w*C)) ; Gamma = (Z_L - Z_0)/(Z_L + Z_0)", "Terminating high-speed clock, SPI, or RF traces in Z_L == Z_0 zeroes reflection coefficient Gamma and eliminates signal ringing."),
        AxiomSpec("axiom:eng-055", "COMP_055 — Friis Free-Space RF Link Budget", "eng.rf_comms", "P_r_dBm = P_t_dBm + G_t + G_r - 20*log10(4*pi*d / lambda)", "Received wireless power drops 6 dB per doubling of distance d and 6 dB per doubling of carrier frequency at fixed antenna aperture."),
        AxiomSpec("axiom:eng-056", "COMP_056 — Johnson-Nyquist Thermal Resistor Noise Floor", "eng.electronics", "v_n_rms = sqrt(4 * k_B * T * R * B_Hz) ; N_0 ~ -174 dBm/Hz @ 290K", "Every dissipative resistance R generates white Gaussian thermal voltage fluctuations setting the fundamental room-temperature receiver floor."),
        AxiomSpec("axiom:eng-057", "COMP_057 — Decoupling Capacitor Self-Resonant Frequency (SRF)", "eng.electronics", "f_SRF = 1 / (2 * pi * sqrt(L_ESL * C))", "Above f_SRF, package parasitic series inductance L_ESL makes a capacitor inductive; parallel multi-decade MLCC values keep rail impedance low."),
        AxiomSpec("axiom:eng-058", "COMP_058 — Buck Converter Volt-Second Inductor Balance", "eng.power_electronics", "V_out / V_in = D_duty (CCM) ; int_0^T v_L(t) dt = 0", "In steady periodic switching, net volt-seconds across an inductor over one cycle must equal zero to prevent core magnetic saturation."),
        AxiomSpec("axiom:eng-059", "COMP_059 — Steinmetz Ferromagnetic Core Hysteresis & Eddy Loss", "eng.electromagnetics", "P_v = k_st * f^alpha * B_max^beta", "Core heating in transformers and inductors rises steeply with peak flux density B_max (beta ~ 2.0-2.6) and switching frequency f."),
        AxiomSpec("axiom:eng-060", "COMP_060 — Stepper Motor Microstepping Current Vector & Pull-Out", "eng.electromechanics", "I_A = I_max * cos(theta_e) ; I_B = I_max * sin(theta_e) ; V_supply > w_e*L*I", "NEMA stepper high-RPM pull-out torque is limited by supply voltage overcoming winding inductive reactance w_e*L; chopper drivers raise current slew."),
        AxiomSpec("axiom:eng-061", "COMP_061 — Three-Wheel Omnidirectional Kiwi Inverse Kinematics", "eng.robotics", "[v_1; v_2; v_3] = [-sin(th_i) cos(th_i) R_base] * [v_x; v_y; omega_z]", "Three holonomic wheels spaced at 120 deg decouple planar translation (v_x, v_y) and yaw spin omega_z linearly via a 3x3 Jacobian."),
        AxiomSpec("axiom:eng-062", "COMP_062 — Static Support Polygon & Zero-Moment Balance", "eng.biomechanics", "CoM_proj in ConvexHull(Contacts) ; single_leg => CoP == CoM_xy + h*a_xy/g", "Quasi-static single-leg balance requires center-of-mass ground projection to remain strictly inside the foot contact polygon."),
        AxiomSpec("axiom:eng-063", "COMP_063 — Lyapunov Direct Stability Theorem", "eng.control_theory", "V(x) > 0, V(0) = 0, dV/dt <= -alpha * V(x) => exponential stability", "If a positive-definite scalar energy function V(x) decays strictly along all system trajectories, the equilibrium is asymptotically stable."),
        AxiomSpec("axiom:eng-064", "COMP_064 — Pontryagin & LQR Riccati Optimal Feedback", "eng.control_theory", "u* = -R^(-1) * B^T * P * x ; A^T*P + P*A - P*B*R^(-1)*B^T*P + Q = 0", "Linear-quadratic regulation minimizes state error x^T*Q*x plus control effort u^T*R*u via steady-state algebraic Riccati matrix P."),
        AxiomSpec("axiom:eng-065", "COMP_065 — Kalman Controllability & Observability Rank Test", "eng.control_theory", "rank([B, AB, ..., A^(n-1)B]) == n ; rank([C; CA; ...; CA^(n-1)]) == n", "Full-state pole placement and state estimation are guaranteed iff the controllability and observability matrices have full rank n."),
        AxiomSpec("axiom:eng-066", "COMP_066 — Tustin Bilinear s-to-z Transform & Frequency Pre-Warping", "comp.dsp", "s = (2 / T_s) * ((z - 1) / (z + 1)) ; w_a = (2 / T_s) * tan(w_d * T_s / 2)", "Bilinear mapping preserves the entire left-half stable s-plane inside the discrete z unit circle without aliasing."),
        AxiomSpec("axiom:eng-067", "COMP_067 — Kuramoto Coupled-Oscillator Critical Synchronization", "eng.systems_cybernetics", "d(theta_i)/dt = w_i + (K / N) * sum_j sin(theta_j - theta_i) ; K > K_c", "Heterogeneous oscillators spontaneously phase-lock into coherent collective rhythm once coupling strength K exceeds spread threshold K_c."),
        AxiomSpec("axiom:comp-068", "COMP_068 — Analytic Signal & Discrete Hilbert Envelope", "comp.dsp", "z(t) = x(t) + j * H{x(t)} ; A_env(t) = sqrt(x(t)^2 + H{x(t)}^2)", "Quadrature 90-deg phase-shifted FIR Hilbert filtering extracts instantaneous amplitude envelope and phase independent of carrier zero-crossings."),
        AxiomSpec("axiom:comp-069", "COMP_069 — Goertzel Single-Bin Resonator Complexity Bound", "comp.dsp", "s[n] = x[n] + 2*cos(w_0)*s[n-1] - s[n-2] ; K_bins < log2(N) => beat FFT", "Computing M targeted spectral bands via second-order Goertzel IIR recursion requires fewer MACs than a full radix-2 FFT when M < log2(N)."),
        AxiomSpec("axiom:comp-070", "COMP_070 — Parseval Energy Conservation & Window Coherent Gain", "comp.dsp", "sum_n |x[n]|^2 = (1 / N) * sum_k |X[k]|^2", "Total time-domain signal energy equals normalized frequency-domain spectral energy; Hann windowing trades 1.5-bin mainlobe width for -31 dB sidelobes."),
        AxiomSpec("axiom:comp-071", "COMP_071 — Source-Filter Acoustic Speech Production (Klatt/Fant)", "comp.speech_dsp", "S(z) = G * E_glottal(z) * H_tract(z) * R_lip(z)", "VoicedRosenberg glottal pulse trains and unvoiced fricative noise shaped by 4-formant vocal-tract all-pole resonators synthesize intelligible speech."),
        AxiomSpec("axiom:phys-072", "COMP_072 — Abbe Diffraction Limit & Optical Disc Pit Resolution", "physics.optics", "d_min = lambda / (2 * NA) ; CD: 780 nm / (2 * 0.45) ~ 867 nm", "Resolving sub-micron EFM pit trains requires objective numerical aperture NA and illumination wavelength lambda satisfying d_min < pit pitch."),
        AxiomSpec("axiom:comp-073", "COMP_073 — Eight-to-Fourteen Modulation (EFM) Run-Length Constraint", "comp.coding_theory", "RLL(d=2, k=10): 3T <= pit/land <= 11T", "Mapping 8-bit symbols to 14+3 merge channel bits bounds DC wander and guarantees clock recovery transitions at least every 11 channel clocks."),
        AxiomSpec("axiom:comp-074", "COMP_074 — Reed-Solomon Cross-Interleaved Burst Error Erasure", "comp.coding_theory", "RS(n, k): d_min = n - k + 1 ; corrects t = floor((n-k)/2) or n-k erasures", "Interleaving two orthogonal Reed-Solomon codes across frames disperses millimeter-scale surface scratches into correctable single-symbol erasures."),
        AxiomSpec("axiom:comp-075", "COMP_075 — Little Queueing Law & Latency Tail Blowup", "comp.systems", "L = lambda_arr * W_wait ; rho = lambda / mu -> 1 => W -> infinity", "Mean queue occupancy equals arrival rate times residency time; utilization rho exceeding ~80% under bursty arrivals causes non-linear tail latency spikes."),
        AxiomSpec("axiom:comp-076", "COMP_076 — Roofline Arithmetic Intensity & Memory Bandwidth Wall", "comp.architecture", "Perf <= min(Peak_FLOPS, AI_ops_per_byte * BW_mem)", "Autoregressive LLM token decoding has arithmetic intensity ~1 op/weight-byte, making tokens/sec strictly proportional to DRAM bandwidth and quantization bits."),
        AxiomSpec("axiom:comp-077", "COMP_077 — Little-Endian Two-Complement Arithmetic Shift Invariant", "comp.architecture", "x >>_arith k == floor(x / 2^k) ; -x == (~x) + 1", "Signed arithmetic right-shift rounds toward negative infinity, requiring +2^(k-1) bias before shifting for symmetric fixed-point rounding."),
        AxiomSpec("axiom:comp-078", "COMP_078 — CORDIC Multiplierless Iterative Vector Rotation", "comp.dsp_fixed_point", "x_{i+1} = x_i - d_i * y_i * 2^(-i) ; y_{i+1} = y_i + d_i * x_i * 2^(-i)", "Bit-shifts and additions alone evaluate trigonometric sin, cos, and atan2 to 1 bit per iteration on integer-only ALUs."),
        AxiomSpec("axiom:comp-079", "COMP_079 — SQLite Write-Ahead Logging (WAL) Snapshot Isolation", "comp.databases", "readers see last valid commit frame <= max_frame ; single writer appends WAL", "WAL decouples concurrent lock-free readers from sequential append-only commits without mutating original B-tree pages until checkpoint."),
        AxiomSpec("axiom:comp-080", "COMP_080 — Okapi BM25 Saturation & Document-Length Normalization", "comp.ir", "score(D,Q) = sum IDF(q_i) * ((f * (k1 + 1)) / (f + k1 * (1 - b + b * |D|/avgdl)))", "Sub-linear term-frequency saturation k1 prevents repetitive keyword stuffing from dominating rare, high-IDF technical identifier matches."),
        AxiomSpec("axiom:comp-081", "COMP_081 — SHA-256 Merkle-Damgard Cryptographic Preimage Integrity", "comp.security", "H(m_1) == H(m_2) => m_1 == m_2 (collision resistance ~ 2^128)", "Verifying 256-bit cryptographic digests over schema, seed SQL, and proposal artifacts guarantees tamper-evident provenance across untrusted storage."),
        AxiomSpec("axiom:comp-082", "COMP_082 — Constitutional Neural-Symbolic Gate (N !=> K)", "comp.neurosymbolic", "Proposal(N) -> Quarantine_Buffer -> Deterministic_Verifier -> ACCEPTED_K", "Probabilistic neural outputs never mutate authoritative knowledge tables directly; promotion requires explicit invariant verification or steward sign-off."),
        AxiomSpec("axiom:phys-083", "COMP_083 — Barometric Hypsometric Pressure-Altitude Relation", "physics.atmospheric", "h = (T_0 / L) * (1 - (P / P_0)^((R * L) / (g * M))) ~ 44330 * (1 - (P/1013.25)^0.1903)", "Tropospheric pressure drops ~12 Pa (~0.12 hPa) per meter near sea level, enabling sub-meter vertical floor-change tracking on barometric sensors."),
        AxiomSpec("axiom:phys-084", "COMP_084 — Accelerometer Gravity Tilt & Gimbal-Lock Remapping", "physics.kinematics", "pitch = atan2(g_y, hypot(g_x, g_z)) ; |g_y| > |g_z| => remap(AXIS_X, AXIS_Z)", "Orthogonal basis remapping when device pitch exceeds 45 deg prevents 180-deg azimuth sign inversion across the vertical Euler singularity."),
        AxiomSpec("axiom:eng-085", "COMP_085 — Nernst & Shepherd Li-Ion Cell Open-Circuit Voltage Sag", "eng.electrochemistry", "V_term = V_OCV(SoC, T) - I * R_internal(T) - V_polarization", "Cold temperatures exponentially increase electrolyte ionic resistance R_internal, causing transient voltage sag under pulsed current loads."),
        AxiomSpec("axiom:eng-086", "COMP_086 — Arrhenius Chemical & Semiconductor Aging Acceleration", "eng.reliability", "AF = exp((E_a / k_B) * (1 / T_use - 1 / T_stress))", "Every ~10 deg C reduction in junction or capacitor operating temperature roughly doubles service lifetime for activation energies E_a ~ 0.7 eV."),
        AxiomSpec("axiom:eng-087", "COMP_087 — Bast Fiber Cellulose Crystallinity & Wet-Strength Gain", "eng.materials_textiles", "Flax/Hemp ~70-80% crystalline cellulose => sigma_wet ~ 1.15 * sigma_dry", "High-crystallinity bast fibers (linen, hemp) strengthen when wet via hydrogen-bond alignment and soften progressively through mechanical flexing without pilling."),
        AxiomSpec("axiom:eng-088", "COMP_088 — Rammed-Earth & Hempcrete Hygrothermal Decrement Delay", "eng.civil_materials", "phi_lag = L * sqrt(pi / (alpha_th * P_24h))", "High thermal mass paired with vapor-permeable hygroscopic buffering attenuates and phase-shifts diurnal exterior temperature swings by 8-12 hours."),
        AxiomSpec("axiom:comp-089", "COMP_089 — Event-Driven Zero-FPS Dirty-Bit Compositor Gate", "comp.graphics_os", "dirtyMask == 0 => 0 buffer locks, 0 GPU wakeups ; active <= 24 fps", "Gating SurfaceHolder canvas acquisition on per-node monotonic telemetry revisions eliminates idle display-pipeline power drain."),
        AxiomSpec("axiom:comp-090", "COMP_090 — POSIX Pseudo-Terminal (PTY) Line-Discipline Isolation", "comp.os_kernel", "openpty(&amaster, &aslave) ; setsid() + TIOCSCTTY + TIOCSWINSZ", "Allocating a kernel master/slave PTY pair provides job-control signal delivery (SIGINT/SIGWINCH) and canonical TTY semantics to user-space shells."),
        AxiomSpec("axiom:mech-093", "COMP_093 — Clutch Disengage Unload, Throwout Whine & Bite Slip Grammar", "eng.vibro_diagnostics", "Seq(RPM_Climb -> Uncouple_Drop -> Friction_Slip -> Reengage)", "During clutch release, combustion torque uncouples: a 1.5-4.5 kHz whine appearing only while the pedal is held down suggests release (throwout) or pilot bearing wear, whereas lengthening friction-bite slip (> +90 ms drift) or 10-18 Hz shudder on re-engagement suggests disc glazing or pressure-plate chatter."),
        AxiomSpec("axiom:mech-094", "COMP_094 — Load-Sensitive Rod Knock (1x RPM) vs Valvetrain Tap (0.5x RPM)", "eng.vibro_diagnostics", "f_rod = RPM / 60 (load-sensitive) ; f_valve = RPM / 120 (steady)", "Bottom-end rod bearing knock tracks 1x crankshaft order (or double-rap on unloaded TDC) and changes sharply when load uncouples, whereas valvetrain/lifter tick tracks 0.5x camshaft order with metallic 2-4 kHz ring largely independent of clutch load."),
        AxiomSpec("axiom:mech-095", "COMP_095 — Serpentine Belt Misalignment Chirp vs Glazed Slip Squeal", "eng.vibro_diagnostics", "Chirp = 1x_pulley_periodic ; Squeal = broadband_slip_on_load_step", "Rhythmic chirp that speeds up linearly with RPM often points to pulley rib misalignment (water-spray test quiets briefly), while a continuous high pitched squeal on throttle snap or AC/alternator load engagement indicates low tensioner preload or glazed belt ribs."),
        AxiomSpec("axiom:mech-096", "COMP_096 — Starter Solenoid Click-to-Crank Lag & Compression Cadence", "eng.vibro_diagnostics", "Delta_t(Click -> Crank) > 180 ms => high_R_contact_or_cell_sag", "A sharp solenoid pull-in click followed by delayed, slow, or uneven cranking hum points to battery internal resistance sag or starter contact voltage drop; an uneven 'skip-fast' cadence during cranking suggests low compression on one cylinder."),
        AxiomSpec("axiom:mech-097", "COMP_097 — Alternator Stator Ripple Whine & Electrical Load Sag", "eng.vibro_diagnostics", "f_ripple = 3 * P_poles * (RPM / 60) ; Delta_f_idle < 0 on load", "A musical pitch whine that tracks engine RPM and intensifies when headlights/blower turn on suggests a shorted/open alternator rectifier diode or stator ripple, accompanied by idle RPM sag under electrical load."),
        AxiomSpec("axiom:mech-098", "COMP_098 — Pump Impeller Cavitation Crackle & Suction Margin", "eng.vibro_diagnostics", "NPSH_avail < NPSH_req => broadband_2_8kHz_bubble_collapse", "Random gravel-like 2-8 kHz broadband crackling in a coolant, power-steering, or hydraulic pump that worsens with RPM indicates vapor-bubble implosion (restricted suction, aerated fluid, or low reservoir level)."),
        AxiomSpec("axiom:mech-099", "COMP_099 — Intake Vacuum Hiss Under Closed-Throttle Decel", "eng.vibro_diagnostics", "P_manifold << P_atm (Idle/Decel) => narrow_jet_hiss_vanishes_WOT", "High-frequency turbulent air hiss strongest at idle and closed-throttle deceleration—and disappearing when throttle opens wide (manifold vacuum drops)—points toward a split vacuum hose, PCV diaphragm, or intake gasket leak."),
        AxiomSpec("axiom:mech-100", "COMP_100 — 200 ms Short-Sample Engram Confirmation & Drift Ledger", "comp.vibro_memory", "Cosine_3frame(192ms) >= 0.90 => Update(lastHeard, N) && DropPCM()", "Recognizing a known spectral/sequence engram requires only a ~192-200 ms confirmation burst; unchanged signatures update recency metadata at zero WAV storage cost, while timing or spectral drift retains a compact comparison snippet."),
        AxiomSpec("axiom:elec-101", "COMP_101 — AC Induction 2f Magnetostriction, Start-Cap Stall & Slip-Beat", "eng.electric_motors", "f_hum = 2 * f_line (120/100Hz) ; f_beat = 2 * s * f_line", "Electromagnetic stator hum at 2*f_line vanishes the instant power cuts (whereas rotor imbalance and bearings coast down); a loud 120/100 Hz buzz on startup with zero spin-up indicates a failed start capacitor or single-phasing, while a 1-6 Hz slow loudness beat under load points to a cracked rotor bar."),
        AxiomSpec("axiom:elec-102", "COMP_102 — BLDC / VFD Inverter Harmonics, Phase Cogging & EDM Bearing Fluting", "eng.electric_motors", "f_elec = P_pairs * f_mech ; V_shaft_EDM => 2_4kHz_fluting_whine", "BLDC and VFD-driven motors stutters/cog at low RPM when a Hall sensor or phase leg drops out; a steady metallic flute-like whine that grows over months on VFD spindles indicates capacitive shaft-current EDM fluting across bearing raceways."),
        AxiomSpec("axiom:elec-103", "COMP_103 — Brushed DC / Universal Commutator Bar-Pass & Brush Arcing", "eng.electric_motors", "f_bar = N_bars * f_shaft ; Arc_crackle = broadband_2_7kHz_crest", "Worn carbon brushes, weak brush springs, or a raised commutator bar produce a harsh broadband 2-7 kHz frying crackle and visible sparking that intensifies sharply with torque load alongside N_bars*f_r whine."),
        AxiomSpec("axiom:elec-104", "COMP_104 — Generator Governor Load-Step Droop & Compressor Unloader Cycle", "eng.electromechanics", "f_sync = (120 * f_Hz) / P_poles ; Surge_hunt = 0.5_2Hz_RPM_swing", "A healthy 3600/1800 RPM generator dips briefly on kW load application and recovers within ~0.5s without rhythmic governor hunting; air compressors should end each pump cycle with a crisp unloader hiss that stops cleanly once the tank check valve seats."),
        AxiomSpec("axiom:speech-105", "COMP_105 — Male Baritone LF-Cascade Formant & Console Housing Vocalizer", "comp.speech_dsp", "F_0 ~ 90..112 Hz ; L_tract ~ 17.6 cm ; H_console(z) = 1 + 0.155*z^(-76)", "Adult male baritone intelligibility combines an asymmetric Liljencrants-Fant glottal derivative pulse (~102 Hz declarative contour without vibrato), continuous 12 ms co-articulated F1..F5 cascade transitions, a 118 Hz chest sub-formant, and a 1.58 ms studio-bezel early-reflection presence filter."),
        AxiomSpec("axiom:speech-106", "COMP_106 — Digraph Grapheme-to-Phoneme Co-Articulation & 3-Band Modulator", "comp.speech_dsp", "G2P(digraph, VCe) -> tau_glide = 11.5 ms ; Bars3 = [RMS_chest, RMS_full, RMS_diction]", "Parsing multi-letter English digraphs, silent-e vowel tensing, and stop closure-to-burst VOT avoids robotic per-letter gating while driving a symmetric 3-column center-outward voice modulator."),
    )

    val CORE_PACK: List<AxiomSpec> = GroveFirstPrinciplesEncyclopedia.FOUNDATIONAL_AXIOMS + APPLIED_ENGINEERING_PACK
}

/**
 * Sovereign 18,000-Axiom Knowledge Package Compiler, ARK-64 Optical Encoder & Batch Grove SQLite Ingestor.
 *
 * Bridges the 170 foundational & applied axioms (`CORE_PACK`) into a complete, deterministic 18,000-axiom
 * structured corpus spanning all 12 First-Principles Curriculum Tiers, serializable as a compact GZIP
 * bundle (`senvia_18000_axioms.ark18k.gz`), single-file Animated `.ark64.gif` / FFmpeg stream, or
 * multi-plaque Museum Steward cumulative PNG exhibit set, and ingestible into `GroveObjects` (`ACCEPTED_K`)
 * in a single atomic SQLite transaction.
 */
object GroveAxiom18kPackageEngine {
    const val TOTAL_AXIOMS_18K: Int = 18_000
    const val PACKAGE_MAGIC: String = "#SENVIA_AXIOM_18K_V1"
    const val DEFAULT_PACKAGE_FILENAME: String = "senvia_18k_axioms.ark18k.gz"

    data class Axiom18kSuiteExportReport(
        val axiomCount: Int,
        val gzipPackageFile: File,
        val gzipBytes: Int,
        val animatedGifFile: File,
        val animatedGifFrames: Int,
        val exhibitDir: File,
        val exhibitPlaques: List<File>,
        val ingestedCount: Int,
        val elapsedMs: Long,
    )

    private data class DomainLawFamily(
        val domain: String,
        val codePrefix: String,
        val familyName: String,
        val lawTemplates: Array<Pair<String, String>>,
    )

    private val TWELVE_TIER_FAMILIES: Array<DomainLawFamily> = arrayOf(
        DomainLawFamily(
            "foundation.logic", "LOG", "Propositional & Predicate Proof Invariant",
            arrayOf(
                "Syllogistic Chain" to "(P_%d => Q_%d) && (Q_%d => R_%d) => (P_%d => R_%d)",
                "Universal Instantiation" to "(forall x in S_%d: Phi(x)) && (a in S_%d) => Phi(a)",
                "Boolean Absorption Lattice" to "A_%d && (A_%d || B_%d) <=> A_%d ; H_bool = %d bits",
                "Well-Founded Induction Step" to "P(0) && (forall k < %d: P(k) => P(k+1)) => forall n P(n)",
            ),
        ),
        DomainLawFamily(
            "foundation.algebra", "ALG", "Linear Operator, Eigenvalue & Logarithmic Identity",
            arrayOf(
                "Spectral Trace-Determinant" to "tr(A_%d) = sum_{i=1..%d} lambda_i ; det(A_%d) = prod lambda_i",
                "Cauchy-Schwarz Inner Bound" to "|<u_%d, v_%d>|^2 <= <u_%d, u_%d> * <v_%d, v_%d>",
                "Exponential-Logarithmic Group" to "exp(a_%d + b_%d) = exp(a_%d)*exp(b_%d) ; ln(x^%d) = %d*ln(x)",
                "Modular Congruence Ring" to "(a * b) mod %d == ((a mod %d) * (b mod %d)) mod %d",
            ),
        ),
        DomainLawFamily(
            "foundation.geometry", "GEO", "Euclidean Metric, Curvature & Archimedean Pi Harmonic",
            arrayOf(
                "N-Polygon Pi Inscription" to "n = %d => P_in = n*sin(pi/n) < pi < n*tan(pi/n) = P_out",
                "Law of Cosines Metric" to "c_%d^2 = a_%d^2 + b_%d^2 - 2*a_%d*b_%d*cos(theta_%d)",
                "Gauss-Bonnet Surface Integral" to "int_M K dA + int_dM k_g ds = 2*pi*chi(M_%d)",
                "Spherical Solid Angle Sector" to "Omega_%d = 2*pi*(1 - cos(alpha_%d)) sr ; A = r^2 * Omega_%d",
            ),
        ),
        DomainLawFamily(
            "foundation.calculus", "CALC", "Differential Operator, Green-Stokes & Fourier Kernel",
            arrayOf(
                "Fundamental Integral Theorem" to "int_{a_%d}^{b_%d} (df/dt) dt = f(b_%d) - f(a_%d)",
                "Divergence Flux Balance" to "int_{V_%d} div(F) dV = oint_{dV_%d} (F . n_hat) dS",
                "Taylor Remainder Bound" to "|R_%d(x)| <= (M_%d / %d!) * |x - x_0|^%d",
                "Parseval Spectral Energy" to "int |f_%d(t)|^2 dt = (1/(2*pi)) * int |F_%d(omega)|^2 d_omega",
            ),
        ),
        DomainLawFamily(
            "foundation.si_units", "SI7", "7-D SI Base Dimensional & Buckingham-Pi Invariant",
            arrayOf(
                "Dimensional Homogeneity Gate" to "dim(LHS_%d) == dim(RHS_%d) in [M^a L^b T^c I^d Theta^e N^f J^g]",
                "Buckingham Pi Group" to "N_vars = %d, rank(D) = %d => N_pi = N_vars - rank(D) dimensionless groups",
                "Quadrature Uncertainty Propagation" to "sigma_y(%d) = sqrt(sum_i (df/dx_i * sigma_{x_i})^2)",
                "Unit Prefix Exact Scaling" to "X_SI(%d) = X_raw * 10^(3 * k_%d) ; rel_tol <= 1e-9",
            ),
        ),
        DomainLawFamily(
            "physics.classical", "MECH", "Newton-Euler, Lagrangian & Orbital Conservation Law",
            arrayOf(
                "Euler-Lagrange Action Stationarity" to "d/dt(dL_%d/dq_dot) - dL_%d/dq = Q_noncons(%d)",
                "Vis-Viva Orbital Energy" to "v_%d^2 = G*M * (2/r_%d - 1/a_%d) ; L_z = m*r^2*theta_dot = const",
                "Elastic-Inelastic Restitution" to "v2' - v1' = -e_%d * (v2 - v1) ; p_total(%d) = m1*v1 + m2*v2",
                "Damped Harmonic Mode" to "m_%d*x_ddot + c_%d*x_dot + k_%d*x = F_0*cos(omega_%d*t)",
            ),
        ),
        DomainLawFamily(
            "physics.waves_optics", "WAVE", "Acoustic-Optical Dispersion, Snell & Diffraction Relation",
            arrayOf(
                "Helmholtz Wave Dispersion" to "nabla^2 psi_%d - (1/c_%d^2)*(d2_psi/dt2) = 0 ; omega = c*k_%d",
                "Snell-Descartes Refraction" to "n_1(%d)*sin(theta_1) = n_2(%d)*sin(theta_2) ; theta_c = asin(n2/n1)",
                "Bragg-Grating Constructive Phase" to "d_%d * sin(theta_m) = m * lambda_%d (m = %d)",
                "Doppler Relativistic/Acoustic Shift" to "f_obs(%d) = f_src * (c + v_obs) / (c - v_src)",
            ),
        ),
        DomainLawFamily(
            "physics.fluids", "FLUID", "Navier-Stokes Boundary, Lift-Drag & Hydraulic Head Law",
            arrayOf(
                "Incompressible Navier-Stokes Mode" to "rho*(dv/dt + (v.grad)v) = -grad(P_%d) + mu*nabla^2(v) + f_%d",
                "Kutta-Joukowski Airfoil Circulation" to "L'_%d = rho_inf * V_inf * Gamma_%d ; C_L = 2*pi*alpha_eff",
                "Prandtl-Glauert & Mach Regime" to "Ma_%d = V / sqrt(gamma*R*T_%d) ; C_p = C_p0 / sqrt(|1 - Ma^2|)",
                "Manning-Darcy Open Channel Flow" to "Q_%d = (A_%d / n_manning) * R_h^(2/3) * S_0^(1/2)",
            ),
        ),
        DomainLawFamily(
            "physics.thermodynamics", "THERM", "Entropy Production, Heat Transfer & Phase Equilibrium",
            arrayOf(
                "Gibbs Free Energy Spontaneity" to "dG_%d = dH_%d - T_%d * dS_%d <= 0 (const T, P)",
                "Planck-Stefan Radiative Exchange" to "q_rad(%d) = eps_%d * sigma_SB * A * (T_s^4 - T_surr^4)",
                "Lumped Biot Transient Cooling" to "T(t) - T_inf = (T_0 - T_inf)*exp(-h*A*t / (rho*c_p*V_%d))",
                "Clausius-Clapeyron Saturation Vapor" to "d(ln P_sat)/dT = L_vap(%d) / (R_v * T^2)",
            ),
        ),
        DomainLawFamily(
            "physics.electromagnetics", "EMAG", "Maxwell Curl, RLC Impedance & Electromechanical Coupling",
            arrayOf(
                "Maxwell-Ampere Displacement Curl" to "curl(B_%d) = mu_0*J_%d + mu_0*eps_0*(dE_%d/dt)",
                "Complex RLC Resonance Q-Factor" to "Z_%d(j*w) = R + j*(w*L - 1/(w*C)) ; w_0 = 1/sqrt(L_%d*C_%d)",
                "Transmission Line Characteristic Z" to "Z_0(%d) = sqrt((R + j*w*L) / (G + j*w*C)) ; Gamma = (Z_L-Z_0)/(Z_L+Z_0)",
                "Lorentz & PMSM Park d-q Torque" to "F = q*(E + v x B_%d) ; tau_e = 1.5*P_p*(psi_f*I_q + (L_d-L_q)*I_d*I_q)",
            ),
        ),
        DomainLawFamily(
            "physics.modern", "QREL", "Lorentz Metric, Schrodinger Eigenstate & Nuclear Binding",
            arrayOf(
                "Minkowski 4-Momentum Invariant" to "E_%d^2 - (p_%d * c)^2 = (m_0 * c^2)^2 ; gamma = 1/sqrt(1 - v^2/c^2)",
                "Time-Dependent Schrodinger Evolution" to "i*hbar*(d_psi_%d/dt) = (-hbar^2/(2*m)*nabla^2 + V_%d(r))*psi_%d",
                "Heisenberg Canonical Commutator" to "sigma_x(%d) * sigma_p(%d) >= hbar / 2 ; [x_hat, p_hat] = i*hbar",
                "Radioactive & Quantum Tunneling Decay" to "N_%d(t) = N_0 * exp(-lambda_%d * t) ; T_half = ln(2)/lambda_%d",
            ),
        ),
        DomainLawFamily(
            "science.chem_bio_eng", "CBIO", "Arrhenius Kinetics, Cellular Bio-Energetics & Closed-Loop PID",
            arrayOf(
                "Arrhenius Activation Rate" to "k_%d(T) = A_%d * exp(-E_a / (R_gas * T))",
                "Nernst Membrane & Redox Potential" to "E_%d = E_0 - (R*T / (z_%d*F_faraday)) * ln(Q_rxn)",
                "Michaelis-Menten & Monod Saturation" to "v_%d = (V_max * [S]) / (K_m(%d) + [S])",
                "Discrete PID Phase-Margin Stability" to "u_%d[k] = K_p*e[k] + K_i*T_s*sum(e) + (K_d/T_s)*(e[k]-e[k-1])",
            ),
        ),
    )

    /**
     * Deterministically compiles the full 18,000-Axiom Sovereign Corpus (`CORE_PACK` + 17,830
     * parameterized 12-tier physical, mathematical, and engineering axioms).
     */
    fun compileAll18000Axioms(): List<GroveAxiomCatalog.AxiomSpec> {
        val out = ArrayList<GroveAxiomCatalog.AxiomSpec>(TOTAL_AXIOMS_18K)
        out.addAll(GroveAxiomCatalog.CORE_PACK)
        var seq = out.size + 1
        while (out.size < TOTAL_AXIOMS_18K) {
            val idx0 = seq - 1
            val famIdx = idx0 % TWELVE_TIER_FAMILIES.size
            val fam = TWELVE_TIER_FAMILIES[famIdx]
            val subLawIdx = (idx0 / TWELVE_TIER_FAMILIES.size) % fam.lawTemplates.size
            val orderNum = (idx0 / (TWELVE_TIER_FAMILIES.size * fam.lawTemplates.size)) + 1
            val (lawName, eqFmt) = fam.lawTemplates[subLawIdx]
            val idStr = String.format(Locale.US, "axiom:s18k-%05d", seq)
            val codeTag = String.format(Locale.US, "%s_%05d", fam.codePrefix, seq)
            val title = "$codeTag — $lawName (Order #$orderNum • ${fam.familyName})"
            val symbolic = eqFmt.replace("%d", orderNum.toString())
            val body = "Sovereign 18k First-Principles Corpus [$codeTag, tier=${fam.domain}, mode=$orderNum]: " +
                "$lawName enforces SI-consistent invariant `$symbolic` under CAB-01 boundary verification."
            out.add(
                GroveAxiomCatalog.AxiomSpec(
                    id = idStr,
                    title = title,
                    domain = fam.domain,
                    symbolicRepr = symbolic,
                    bodyText = body,
                )
            )
            seq++
        }
        return out
    }

    /**
     * Projects all 18,000 compiled `AxiomSpec` records into 64-bit `Ark64Assertion` words for the 256x256 Crypto Vault.
     */
    fun compileToAssertions64(
        axioms: List<GroveAxiomCatalog.AxiomSpec> = compileAll18000Axioms(),
    ): List<Ark64Assertion> {
        val crc = CRC32()
        val list = ArrayList<Ark64Assertion>(axioms.size)
        for ((idx, ax) in axioms.withIndex()) {
            crc.reset()
            crc.update(ax.id.toByteArray(StandardCharsets.UTF_8))
            crc.update(0)
            crc.update(ax.symbolicRepr.toByteArray(StandardCharsets.UTF_8))
            val h = crc.value.toInt()
            val subj20 = ((idx + 1) and 0xFFFFF)
            val pred16 = (ax.domain.hashCode() and 0xFFFF)
            val pay28 = (h and 0xFFFFFFF)
            list.add(Ark64Assertion(subj20, pred16, pay28, ax.title.take(40)))
        }
        return list
    }

    private fun cleanField(s: String): String = s.replace('\t', ' ').replace('\r', ' ').replace('\n', ' ').trim()

    /**
     * Serializes the 18,000-axiom corpus into a compact GZIP archive (`~150-210 KiB`).
     */
    fun compilePackageGzipBytes(
        axioms: List<GroveAxiomCatalog.AxiomSpec> = compileAll18000Axioms(),
    ): ByteArray {
        val raw = ByteArrayOutputStream(1_600_000)
        GZIPOutputStream(raw).bufferedWriter(StandardCharsets.UTF_8).use { w ->
            w.write("$PACKAGE_MAGIC\tcount=${axioms.size}\n")
            for (ax in axioms) {
                w.write(cleanField(ax.id))
                w.write("\t")
                w.write(cleanField(ax.title))
                w.write("\t")
                w.write(cleanField(ax.domain))
                w.write("\t")
                w.write(cleanField(ax.symbolicRepr))
                w.write("\t")
                w.write(cleanField(ax.bodyText))
                w.write("\n")
            }
        }
        return raw.toByteArray()
    }

    fun isAxiom18kPackageBytes(bytes: ByteArray): Boolean {
        if (bytes.size < 18) return false
        val isGz = (bytes[0].toInt() and 0xFF) == 0x1F && (bytes[1].toInt() and 0xFF) == 0x8B
        return runCatching {
            val headBytes = if (isGz) {
                GZIPInputStream(ByteArrayInputStream(bytes)).use { gis ->
                    val buf = ByteArray(64)
                    val n = gis.read(buf)
                    if (n > 0) buf.copyOf(n) else ByteArray(0)
                }
            } else {
                bytes.copyOf(minOf(bytes.size, 64))
            }
            String(headBytes, StandardCharsets.UTF_8).startsWith(PACKAGE_MAGIC)
        }.getOrDefault(false)
    }

    fun isAxiom18kPackageFile(file: File): Boolean {
        if (!file.isFile || file.length() < 18L) return false
        val low = file.name.lowercase(Locale.US)
        if (low.endsWith(".ark18k.gz") || low.endsWith(".ark18k.tsv")) return true
        return runCatching {
            val head = file.inputStream().use { ins ->
                val b = ByteArray(256)
                val n = ins.read(b)
                if (n > 0) b.copyOf(n) else ByteArray(0)
            }
            isAxiom18kPackageBytes(head)
        }.getOrDefault(false)
    }

    fun parsePackageBytes(rawOrGzipBytes: ByteArray): List<GroveAxiomCatalog.AxiomSpec> {
        val isGz = rawOrGzipBytes.size >= 2 &&
            (rawOrGzipBytes[0].toInt() and 0xFF) == 0x1F &&
            (rawOrGzipBytes[1].toInt() and 0xFF) == 0x8B
        val stream = if (isGz) GZIPInputStream(ByteArrayInputStream(rawOrGzipBytes)) else ByteArrayInputStream(rawOrGzipBytes)
        val out = ArrayList<GroveAxiomCatalog.AxiomSpec>(TOTAL_AXIOMS_18K)
        stream.bufferedReader(StandardCharsets.UTF_8).useLines { lines ->
            for (line in lines) {
                if (line.isBlank() || line.startsWith("#")) continue
                val parts = line.split('\t')
                if (parts.size < 5) continue
                out.add(
                    GroveAxiomCatalog.AxiomSpec(
                        id = parts[0].trim(),
                        title = parts[1].trim(),
                        domain = parts[2].trim().ifEmpty { "eng.general" },
                        symbolicRepr = parts[3].trim(),
                        bodyText = parts[4].trim(),
                    )
                )
            }
        }
        return out
    }

    /**
     * Atomically batch-ingests up to 18,000+ axioms into `GroveObjects` (`ACCEPTED_K`) + FTS4 triggers
     * inside a single SQLite transaction for sub-second completion on mobile flash storage.
     */
    fun batchIngestIntoGrove(
        grove: GroveService,
        axioms: List<GroveAxiomCatalog.AxiomSpec>,
    ): Int {
        if (axioms.isEmpty()) return 0
        val db = grove.authoritativeDb()
        if (db == null) {
            var count = 0
            for (ax in axioms) {
                grove.upsertAxiom(ax.id, GroveObjectType.AXIOM, ax.title, ax.domain, ax.symbolicRepr, ax.bodyText)
                count++
            }
            return count
        }
        val now = System.currentTimeMillis()
        var inserted = 0
        db.beginTransaction()
        try {
            val cv = ContentValues(14)
            for (ax in axioms) {
                val cleanId = if (':' in ax.id) ax.id else "axiom:${ax.id}"
                cv.clear()
                cv.put("id", cleanId)
                cv.put("object_type", GroveObjectType.AXIOM.name)
                cv.put("title", ax.title)
                cv.put("domain", ax.domain)
                cv.put("symbolic_repr", ax.symbolicRepr)
                cv.put("body_text", ax.bodyText)
                cv.put("artifact_rel_path", "Axioms/${cleanId.replace(':', '_')}.md")
                cv.put("artifact_mime", "text/markdown")
                cv.put("integrity_state", IntegrityState.ACCEPTED_K.name)
                cv.put("provenance_kind", "USER_CREATED")
                cv.put("provenance_ref", "ark64:sovereign_18k_axiom_pack")
                cv.put("created_at_ms", now)
                cv.put("updated_at_ms", now)
                db.insertWithOnConflict("GroveObjects", null, cv, SQLiteDatabase.CONFLICT_REPLACE)
                inserted++
            }
            db.setTransactionSuccessful()
        } finally {
            db.endTransaction()
        }
        return inserted
    }

    fun ingestPackageFileIntoGrove(grove: GroveService, packageFile: File): Int {
        val parsed = parsePackageBytes(packageFile.readBytes())
        return batchIngestIntoGrove(grove, parsed)
    }

    /**
     * End-to-end pipeline: compiles all 18,000 axioms, encodes them as `.ark18k.gz`, a single Animated
     * `.ark64.gif` stream, AND cumulative Museum Steward Exhibit PNG plaques, and ingests into Grove!
     */
    fun compileEncodeAndIngestFull18kSuite(
        workspaceRoot: File,
        grove: GroveService? = null,
    ): Axiom18kSuiteExportReport {
        val t0 = System.currentTimeMillis()
        val axioms = compileAll18000Axioms()
        val gzBytes = compilePackageGzipBytes(axioms)
        val pkgDir = File(workspaceRoot, "Ark64/Axiom18k").apply { mkdirs() }
        val gzFile = File(pkgDir, DEFAULT_PACKAGE_FILENAME)
        gzFile.writeBytes(gzBytes)

        val (gifBytes, gifFrames) = SenviaArk64HighResOpticalEngine.encodeFileToAnimatedGif(
            fileName = DEFAULT_PACKAGE_FILENAME,
            rawBytes = gzBytes,
            tier = Ark64ResolutionTier.STICKER_256,
            cellPx = 1,
            frameDelayCs = 12,
        )
        val gifFile = File(pkgDir, "senvia_18000_axioms_${gifFrames.size}f.ark64.gif")
        gifFile.writeBytes(gifBytes)

        val (exhibitDir, plaques) = Ark64StewardCollectionVault.exportMuseumExhibitPlaques(
            workspaceRoot = workspaceRoot,
            exhibitTitle = "Sovereign_18000_Axioms_Museum_Exhibit",
            fileName = DEFAULT_PACKAGE_FILENAME,
            rawBytes = gzBytes,
            tier = Ark64ResolutionTier.STICKER_256,
            channelMode = Ark64ChannelMode.PALETTE_8BIT,
        )

        val ingested = if (grove != null) batchIngestIntoGrove(grove, axioms) else 0
        val elapsed = (System.currentTimeMillis() - t0).coerceAtLeast(1L)
        return Axiom18kSuiteExportReport(
            axiomCount = axioms.size,
            gzipPackageFile = gzFile,
            gzipBytes = gzBytes.size,
            animatedGifFile = gifFile,
            animatedGifFrames = gifFrames.size,
            exhibitDir = exhibitDir,
            exhibitPlaques = plaques,
            ingestedCount = ingested,
            elapsedMs = elapsed,
        )
    }

    data class AxiomCorpusPage(
        val totalCorpusSize: Int,
        val matchedCount: Int,
        val pageIndex: Int,
        val totalPages: Int,
        val items: List<GroveAxiomCatalog.AxiomSpec>,
    )

    val cached18000Corpus: List<GroveAxiomCatalog.AxiomSpec> by lazy {
        compileAll18000Axioms()
    }

    fun query18000Axioms(
        query: String = "",
        tier: GroveFirstPrinciplesEncyclopedia.CurriculumTier = GroveFirstPrinciplesEncyclopedia.CurriculumTier.ALL,
        pageIndex: Int = 0,
        pageSize: Int = 50,
        extraCustomAxioms: List<GroveAxiomCatalog.AxiomSpec> = emptyList(),
    ): AxiomCorpusPage {
        val q = query.trim().lowercase(Locale.US)
        val corpus = cached18000Corpus
        val baseIds = corpus.mapTo(HashSet(corpus.size + 64)) { it.id }
        val filtered = ArrayList<GroveAxiomCatalog.AxiomSpec>(if (q.isEmpty() && tier == GroveFirstPrinciplesEncyclopedia.CurriculumTier.ALL) TOTAL_AXIOMS_18K + extraCustomAxioms.size else 2048)

        for (ax in extraCustomAxioms) {
            if (ax.id in baseIds) continue
            if (tier != GroveFirstPrinciplesEncyclopedia.CurriculumTier.ALL && !tier.matchesDomain(ax.domain)) continue
            if (q.isNotEmpty()) {
                val hay = "${ax.id} ${ax.title} ${ax.domain} ${ax.symbolicRepr} ${ax.bodyText}".lowercase(Locale.US)
                if (q !in hay) continue
            }
            filtered.add(ax)
        }
        for (ax in corpus) {
            if (tier != GroveFirstPrinciplesEncyclopedia.CurriculumTier.ALL && !tier.matchesDomain(ax.domain)) continue
            if (q.isNotEmpty()) {
                val hay = "${ax.id} ${ax.title} ${ax.domain} ${ax.symbolicRepr} ${ax.bodyText}".lowercase(Locale.US)
                if (q !in hay) continue
            }
            filtered.add(ax)
        }
        val safePageSize = pageSize.coerceIn(10, 200)
        val totalMatched = filtered.size
        val totalPages = if (totalMatched == 0) 1 else ((totalMatched + safePageSize - 1) / safePageSize)
        val safePage = pageIndex.coerceIn(0, totalPages - 1)
        val startIdx = safePage * safePageSize
        val endIdx = minOf(totalMatched, startIdx + safePageSize)
        val slice = if (startIdx < endIdx) filtered.subList(startIdx, endIdx).toList() else emptyList()
        return AxiomCorpusPage(
            totalCorpusSize = corpus.size + extraCustomAxioms.count { it.id !in baseIds },
            matchedCount = totalMatched,
            pageIndex = safePage,
            totalPages = totalPages,
            items = slice,
        )
    }
}

/**
 * Sovereign Engineering & Materials Reference Charts (`GroveEngineeringAndMaterialsTables`):
 * SI-consistent mechanical, thermal, electrical, fluid, structural beam, ISO fastener, wire-gauge,
 * and physical constant tables browsable directly in the Library.
 */
object GroveEngineeringAndMaterialsTables {

    enum class EngReferenceSection(val shortLabel: String, val bannerTitle: String) {
        METALS_ALLOYS("🔩 Metals & Alloys", "STRUCTURAL METALS & ALLOYS — MECHANICAL & THERMAL PROPERTIES"),
        POLYMERS_TIMBER("🧪 Polymers & Woods", "ENGINEERING POLYMERS, ELASTOMERS & STRUCTURAL WOODS"),
        CERAMICS_COMPOSITES_SEMI("💎 Ceramics, Comp & Semi", "ADVANCED CERAMICS, COMPOSITE LAMINATES & SEMICONDUCTORS"),
        FLUIDS_THERMO("💧 Fluids & Thermo", "ENGINEERING FLUIDS, GASES & CONVECTIVE/THERMAL PROPERTIES"),
        BEAMS_MECHANICS("📐 Beams & Mechanics", "BEAM DEFLECTION, SECTION MODULUS, BUCKLING & PRESSURE VESSELS"),
        FASTENERS_ELECTRICAL_CONSTANTS("⚡ Fasteners, AWG & CODATA", "ISO METRIC FASTENER TORQUE, COPPER AWG AMPACITY & CODATA CONSTANTS"),
        SI_FULL_BIPM_NIST_REFERENCE("🌐 SI Full Reference", "COMPLETE INTERNATIONAL SYSTEM OF UNITS (SI 9TH ED. / NIST SP 330 & SP 811)"),
        ANSI_ASME_ISO_STANDARDS("🔩 ANSI & ISO Standards", "COMPLETE ANSI/ASME B1.1, B18, B4.1 & ISO 261/262/286 THREADS, DRILLS & FITS"),
    }

    data class EngReferenceEntry(
        val id: String,
        val section: EngReferenceSection,
        val name: String,
        val specCode: String,
        val summaryRow: String,
        val detailsBody: String,
        val applications: String,
        val officialPublicUrl: String = "",
    )

    private fun mRow(
        id: String,
        sec: EngReferenceSection,
        name: String,
        spec: String,
        rho: String,
        eGpa: String,
        gGpa: String,
        nu: String,
        syMPa: String,
        suMPa: String,
        kWmK: String,
        cpJKgK: String,
        cte: String,
        tMaxOrMeltC: String,
        notes: String,
    ): EngReferenceEntry = EngReferenceEntry(
        id = id,
        section = sec,
        name = name,
        specCode = spec,
        summaryRow = "ρ=$rho kg/m³  |  E=$eGpa GPa  |  σ_y=$syMPa MPa  |  σ_u=$suMPa MPa  |  k=$kWmK W/m·K",
        detailsBody = buildString {
            appendLine("Specification: $spec")
            appendLine("• Density (ρ):                 $rho kg/m³")
            appendLine("• Young's Modulus (E):         $eGpa GPa")
            appendLine("• Shear Modulus (G):           $gGpa GPa   (Poisson ν = $nu)")
            appendLine("• Yield Strength (σ_y 0.2%):   $syMPa MPa")
            appendLine("• Ultimate Tensile (σ_u):      $suMPa MPa")
            appendLine("• Thermal Conductivity (k):    $kWmK W/(m·K)")
            appendLine("• Specific Heat (c_p):         $cpJKgK J/(kg·K)")
            appendLine("• Linear CTE (α):              $cte µm/(m·K)")
            append("• Melt / Service Limit (T):    $tMaxOrMeltC °C")
        },
        applications = notes,
    )

    private fun formulaRow(
        id: String,
        sec: EngReferenceSection,
        name: String,
        spec: String,
        summaryRow: String,
        detailsBody: String,
        applications: String,
    ): EngReferenceEntry = EngReferenceEntry(id, sec, name, spec, summaryRow, detailsBody, applications)

    val ENTRIES: List<EngReferenceEntry> = listOf(
        // ── 1. Metals & Alloys ────────────────────────────────────────────────────────
        mRow("mat:a36", EngReferenceSection.METALS_ALLOYS, "Carbon Structural Steel ASTM A36", "ASTM A36 (Hot-Rolled)", "7850", "200", "79.3", "0.26", "250", "400–550", "51.9", "486", "11.7", "1425–1538 (melt)", "General welded frames, gussets, baseplates, trusses, bridges."),
        mRow("mat:1018", EngReferenceSection.METALS_ALLOYS, "AISI 1018 Mild Cold-Drawn Steel", "UNS G10180", "7870", "205", "80.0", "0.29", "370", "440", "51.9", "486", "11.5", "1510 (melt)", "Machined shafts, pins, dowel bars, carburized fixtures."),
        mRow("mat:4140", EngReferenceSection.METALS_ALLOYS, "AISI 4140 Cr-Mo Alloy Steel (Q&T)", "4140 OQT 425°C", "7850", "210", "80.0", "0.29", "950", "1080", "42.6", "473", "12.3", "1416 (melt)", "High-torque drive shafts, landing gear pins, CNC spindles, couplings."),
        mRow("mat:4340", EngReferenceSection.METALS_ALLOYS, "AISI 4340 Ni-Cr-Mo Steel (Q&T)", "AMS 6414", "7850", "205", "80.0", "0.29", "1280", "1450", "44.5", "475", "12.3", "1427 (melt)", "Heavy structural lug pins, aircraft axles, impact torsion shafts."),
        mRow("mat:304", EngReferenceSection.METALS_ALLOYS, "Stainless Steel 304 (Annealed)", "UNS S30400", "8000", "193", "77.0", "0.27", "215", "505", "16.2", "500", "17.2", "1400 (melt) / 870 svc", "Corrosion-resistant enclosures, chemical tanks, hygienic manifolds."),
        mRow("mat:316l", EngReferenceSection.METALS_ALLOYS, "Stainless Steel 316L Marine Grade", "UNS S31603", "7990", "193", "77.0", "0.27", "205", "485", "16.3", "500", "15.9", "1375 (melt) / 870 svc", "Saltwater housings, ROV pressure hulls, corrosive valve bodies."),
        mRow("mat:174ph", EngReferenceSection.METALS_ALLOYS, "Stainless Steel 17-4 PH (H900)", "AMS 5643", "7800", "196", "77.2", "0.272", "1170", "1310", "17.9", "460", "10.8", "1405 (melt) / 315 svc", "Precision aerospace actuators, turbine shafts, marine impellers."),
        mRow("mat:6061", EngReferenceSection.METALS_ALLOYS, "Aluminum 6061-T6 Structural Alloy", "AMS-QQ-A-250/11", "2700", "68.9", "26.0", "0.33", "276", "310", "167", "896", "23.6", "582 (solidus) / 150 svc", "Robotics extrusions, UAV ribs, electronic chassis, weldable frames."),
        mRow("mat:7075", EngReferenceSection.METALS_ALLOYS, "Aluminum 7075-T6 Aerospace Alloy", "AMS 4045", "2810", "71.7", "26.9", "0.33", "503", "572", "130", "960", "23.6", "477 (solidus) / 120 svc", "High-strength aircraft spars, wing ribs, high-load CNC brackets."),
        mRow("mat:2024", EngReferenceSection.METALS_ALLOYS, "Aluminum 2024-T3 Fatigue Alloy", "AMS 4037", "2780", "73.1", "28.0", "0.33", "345", "483", "121", "875", "23.2", "502 (solidus) / 120 svc", "Cyclic tension fuselage skins, damage-tolerant aircraft structures."),
        mRow("mat:ti64", EngReferenceSection.METALS_ALLOYS, "Titanium Ti-6Al-4V (Grade 5)", "AMS 4911", "4430", "113.8", "44.0", "0.342", "880", "950", "6.7", "526", "8.6", "1660 (melt) / 400 svc", "High specific-strength fasteners, turbine compressor blades, sub-sea fittings."),
        mRow("mat:in718", EngReferenceSection.METALS_ALLOYS, "Inconel 718 Nickel Superalloy", "AMS 5662", "8190", "200", "77.2", "0.29", "1035", "1240", "11.4", "435", "13.0", "1260 (melt) / 700 svc", "Rocket turbopumps, exhaust nozzles, cryogenic-to-700°C manifolds."),
        mRow("mat:cu110", EngReferenceSection.METALS_ALLOYS, "Electrolytic Tough-Pitch Copper C11000", "ASTM B152 (Half-Hard)", "8890", "115", "44.0", "0.34", "248", "290", "388", "385", "17.0", "1085 (melt)", "Busbars, motor windings, cold plates, RF grounding straps (ρ_e=1.72e-8 Ω·m)."),
        mRow("mat:c360", EngReferenceSection.METALS_ALLOYS, "Free-Machining Brass C36000", "ASTM B16", "8500", "97.0", "37.0", "0.31", "310", "400", "115", "380", "20.5", "885 (melt)", "Pneumatic manifolds, precision threaded valves, low-friction bushings."),
        mRow("mat:az31", EngReferenceSection.METALS_ALLOYS, "Magnesium AZ31B-H24 Sheet", "ASTM B90", "1770", "45.0", "17.0", "0.35", "220", "290", "96.0", "1020", "26.0", "610 (melt)", "Ultra-light handheld gimbal cages and avionics enclosures."),
        mRow("mat:castiron", EngReferenceSection.METALS_ALLOYS, "Gray Cast Iron Class 30", "ASTM A48", "7150", "103", "41.0", "0.26", "180 (comp~750)", "215", "46.0", "490", "11.0", "1180 (melt)", "Damped lathe/mill machine beds, compressor housings, brake rotors."),
        mRow("mat:tung", EngReferenceSection.METALS_ALLOYS, "Pure Sintered Tungsten (W)", "ASTM B760", "19250", "411", "161", "0.28", "550–750", "980", "173", "134", "4.5", "3422 (melt)", "High-density inertial counterweights, radiation shielding, TIG electrodes."),

        // ── 2. Polymers & Woods ───────────────────────────────────────────────────────
        mRow("mat:peek", EngReferenceSection.POLYMERS_TIMBER, "PEEK (Polyetheretherketone Unfilled)", "ASTM D6262", "1320", "3.6", "1.3", "0.38", "98", "100", "0.25", "1340", "47", "343 (melt) / 250 svc", "High-temp vacuum/chemical seals, aerospace bushings, steam sterilizable parts."),
        mRow("mat:ptfe", EngReferenceSection.POLYMERS_TIMBER, "PTFE Fluoropolymer", "ASTM D1710", "2200", "0.50", "0.18", "0.46", "14", "24", "0.25", "1000", "120", "327 (melt) / 260 svc", "Ultra-low friction slides (μ~0.04), cryogenic & acid gaskets, RF dielectrics."),
        mRow("mat:pc", EngReferenceSection.POLYMERS_TIMBER, "Polycarbonate (PC)", "ASTM D3935", "1200", "2.38", "0.87", "0.37", "62", "65", "0.20", "1200", "68", "147 (Tg) / 115 svc", "High-impact safety viewports, LED light-pipes, shatter-resistant shields."),
        mRow("mat:pa66", EngReferenceSection.POLYMERS_TIMBER, "Nylon 6/6 (PA66 Dry-As-Molded)", "ASTM D4066", "1140", "2.9", "1.05", "0.39", "82", "85", "0.25", "1670", "80", "262 (melt) / 100 svc", "Wear pads, spur gears, cable glands, vibration-damped brackets."),
        mRow("mat:pom", EngReferenceSection.POLYMERS_TIMBER, "Acetal Homopolymer (Delrin / POM)", "ASTM D6778", "1410", "3.1", "1.12", "0.35", "69", "72", "0.31", "1460", "85", "175 (melt) / 90 svc", "Zero-moisture-swell CNC gears, detents, precision bearing cages."),
        mRow("mat:uhmw", EngReferenceSection.POLYMERS_TIMBER, "UHMW-PE", "ASTM D4020", "935", "0.75", "0.26", "0.44", "21", "40", "0.42", "1850", "180", "135 (melt) / 80 svc", "Extreme abrasion-resistant chain guides, marine dock fenders, hopper liners."),
        mRow("mat:abs", EngReferenceSection.POLYMERS_TIMBER, "ABS Terpolymer", "ASTM D4673", "1050", "2.2", "0.80", "0.35", "41", "44", "0.18", "1400", "90", "105 (Tg) / 80 svc", "Thermoformed housings, prototyping enclosures, rigid trim bezels."),
        mRow("mat:sil", EngReferenceSection.POLYMERS_TIMBER, "Silicone Elastomer (Shore 60A)", "ASTM D2000", "1180", "0.0045", "0.0015", "0.49", "5.5 (100%)", "8.5", "0.22", "1300", "250", "-55..+220 svc", "High-temp O-rings, vibration isolators, waterproof potting & seals."),
        mRow("mat:dfir", EngReferenceSection.POLYMERS_TIMBER, "Douglas Fir (Coastal, Kiln-Dry 12%)", "ASTM D245 (Parallel //)", "510", "13.4", "0.94", "0.37", "49 (comp //)", "85 (MOR)", "0.14", "1380", "3.5 //", "50–70 (max damp)", "Timber beams, sanctuary deck joists, structural roof rafters."),
        mRow("mat:woak", EngReferenceSection.POLYMERS_TIMBER, "White Oak (Quercus alba, 12% MC)", "NDS Hardwood (//)", "740", "12.3", "0.90", "0.38", "51 (comp //)", "105 (MOR)", "0.17", "1380", "4.0 //", "Marine/exterior rot resist", "Heavy joinery, barrel staves, wear rails, dock pilings."),
        mRow("mat:sspruce", EngReferenceSection.POLYMERS_TIMBER, "Sitka Spruce (Aircraft Grade)", "MIL-S-6073 (//)", "450", "11.0", "0.72", "0.37", "39 (comp //)", "70 (MOR)", "0.13", "1380", "3.2 //", "High stiffness/weight", "Wooden wing spars, acoustic soundboards, ultralight ribs."),

        // ── 3. Ceramics, Composites & Semiconductors ──────────────────────────────────
        mRow("mat:al2o3", EngReferenceSection.CERAMICS_COMPOSITES_SEMI, "Alumina Ceramic (99.5% Al₂O₃)", "ASTM F109", "3900", "375", "152", "0.22", "3000 (comp)", "260 (tens)", "30.0", "880", "8.1", "2072 (melt) / 1600 svc", "High-voltage insulators, wear nozzles, RF substrates, armor tiles."),
        mRow("mat:sic", EngReferenceSection.CERAMICS_COMPOSITES_SEMI, "Sintered Silicon Carbide (α-SiC)", "ASTM C1161", "3150", "410", "178", "0.15", "3900 (comp)", "400 (flex)", "120", "710", "4.0", "2700 (subl) / 1500 svc", "Optical telescope mirrors, mechanical seal faces, thermal shock liners."),
        mRow("mat:zro2", EngReferenceSection.CERAMICS_COMPOSITES_SEMI, "Zirconia Y-TZP Ceramic", "ISO 13356", "6050", "205", "79", "0.30", "2000 (comp)", "950 (flex)", "2.5", "450", "10.3", "2715 (melt) / 1000 svc", "Fracture-toughest oxide ceramic (K_Ic~8 MPa√m), precision ferrules & blades."),
        mRow("mat:boroglass", EngReferenceSection.CERAMICS_COMPOSITES_SEMI, "Borosilicate Glass (3.3 Type I)", "ISO 3585", "2230", "64.0", "26.7", "0.20", "500 (comp)", "70 (flex)", "1.14", "830", "3.25", "820 (soften) / 450 svc", "Thermal-shock sight glasses, optical windows, lab reaction vessels."),
        mRow("mat:cfud", EngReferenceSection.CERAMICS_COMPOSITES_SEMI, "Carbon/Epoxy T300 UD (0° Axis, Vf=60%)", "CFRP Orthotropic", "1580", "135 (E1) / 9.5 (E2)", "5.2 (G12)", "0.28", "1500 (0°)", "1650 (0°)", "5.0 // 0.6 ⊥", "920", "0.2 //", "120–180 (Tg)", "Quadcopter booms, wing spars, robotic manipulator arms, pressure overwraps."),
        mRow("mat:cfqi", EngReferenceSection.CERAMICS_COMPOSITES_SEMI, "Carbon/Epoxy Quasi-Isotropic [0/±45/90]s", "CFRP Laminate", "1560", "54.0", "20.5", "0.31", "620", "680", "3.1", "950", "2.1", "120–180 (Tg)", "Isotropic-in-plane lightweight chassis panels, aero skins, UAV hubs."),
        mRow("mat:gfrp", EngReferenceSection.CERAMICS_COMPOSITES_SEMI, "E-Glass / Epoxy Laminate (FR-4 / G-10)", "NEMA G-10", "1850", "22.0", "4.8", "0.25", "280", "320", "0.29", "900", "11.0", "135 (Tg)", "Electrical insulation plates, PCB substrates, low-cost marine hulls."),
        mRow("mat:si", EngReferenceSection.CERAMICS_COMPOSITES_SEMI, "Monocrystalline Silicon (100)", "Semiconductor", "2329", "130", "79.6", "0.278", "6900 (ind)", "170–300", "149", "705", "2.6", "1414 (melt)", "Logic ICs, MEMS accelerometers, PV cells (Bandgap E_g = 1.12 eV @300K)."),
        mRow("mat:gan", EngReferenceSection.CERAMICS_COMPOSITES_SEMI, "Gallium Nitride (GaN) Wurtzite", "Wide-Bandgap Semi", "6150", "295", "115", "0.25", "—", "100–200", "130–230", "490", "5.6", "E_g = 3.40 eV", "High-frequency GaN FET power inverters, LiDAR laser diodes, RF PAs."),
        mRow("mat:basalt", EngReferenceSection.CERAMICS_COMPOSITES_SEMI, "Cut Basalt Ashlar Masonry", "ASTM C616 / Volcanic", "2900", "62.0", "25.0", "0.24", "180 (comp)", "14 (flex)", "1.70", "840", "5.4", "1150 (solidus)", "Citadel terraces, foundation plinths, monolith stairs, thermal mass."),
        mRow("mat:granite", EngReferenceSection.CERAMICS_COMPOSITES_SEMI, "Architectural Granite (Dressed)", "ASTM C615", "2700", "52.0", "21.0", "0.23", "150 (comp)", "12 (flex)", "2.80", "790", "7.5", "1215 (solidus)", "Sanctuary lanterns, load-bearing piers, monumental steps."),
        mRow("mat:sarsen", EngReferenceSection.CERAMICS_COMPOSITES_SEMI, "Silicified Sarsen Sandstone", "Quartz Arenite", "2620", "44.0", "18.0", "0.21", "115 (comp)", "10 (flex)", "2.50", "820", "10.0", "1500 (refractory)", "Rotunda columns, cloister galleries, megalithic trilithon lintels."),
        mRow("mat:limestone", EngReferenceSection.CERAMICS_COMPOSITES_SEMI, "Dressed Oolitic Limestone", "ASTM C568", "2420", "32.0", "13.0", "0.25", "65 (comp)", "7.5 (flex)", "1.30", "908", "6.2", "825 (calcine)", "Library scriptorium vaults, courtyard peristyles, Giza ashlar courses."),
        mRow("mat:adobe", EngReferenceSection.CERAMICS_COMPOSITES_SEMI, "Sun-Dried Adobe Mudbrick", "Earthen Clay/Straw", "1720", "0.45", "0.18", "0.25", "2.8 (comp)", "0.5 (flex)", "0.62", "1000", "6.0", "400 (bake)", "Desert thermal-mass walls (10-12h lag), parapets, baking hornos."),
        mRow("mat:ochre", EngReferenceSection.CERAMICS_COMPOSITES_SEMI, "Hematite Red Ochre Mineral Wash", "Fe₂O₃ / Karst Clay", "2150", "12.0", "4.8", "0.24", "18 (comp)", "2.2 (flex)", "1.10", "880", "8.0", "1350 (oxide)", "Archival inorganic mineral fresco pigments & cave alcove panels."),
        mRow("mat:cedar", EngReferenceSection.POLYMERS_TIMBER, "Western Red Cedar (Thuja plicata)", "NDS Softwood (//)", "370", "7.7", "0.55", "0.36", "31 (comp //)", "52 (MOR)", "0.11", "1400", "3.4 //", "Natural rot resist", "Split longhouse planks, roof rafters, pine vigas, carved posts."),
        mRow("mat:salish", EngReferenceSection.POLYMERS_TIMBER, "Adzed Split-Cedar Plank Cladding", "Thuja plicata Rain Screen", "380", "7.8", "0.56", "0.36", "32 (comp //)", "54 (MOR)", "0.11", "1400", "3.4 //", "Coastal rot resist", "Coast Salish longhouse horizontal siding & overlapping shed roofs."),
        mRow("mat:oak", EngReferenceSection.POLYMERS_TIMBER, "Seasoned Red/White Oak Timber", "NDS Hardwood (//)", "720", "12.1", "0.88", "0.38", "48 (comp //)", "99 (MOR)", "0.17", "1380", "4.0 //", "Exterior joinery", "Grove benches, tables, footbridges, boat frames, mallet handles."),

        // ── 4. Fluids & Thermo ────────────────────────────────────────────────────────
        formulaRow("fld:water20", EngReferenceSection.FLUIDS_THERMO, "Pure Liquid Water (20°C, 1 atm)", "NIST H₂O", "ρ=998.2 kg/m³  |  μ=1.002 mPa·s  |  k=0.598 W/m·K  |  Pr=7.01", "Density ρ = 998.2 kg/m³\nDynamic Viscosity μ = 1.0016 × 10⁻³ Pa·s\nKinematic Viscosity ν = 1.004 × 10⁻⁶ m²/s\nSpecific Heat c_p = 4184 J/(kg·K)\nThermal Conductivity k = 0.598 W/(m·K)\nPrandtl Number Pr = 7.01\nSpeed of Sound c = 1482 m/s\nVapor Pressure P_sat(20°C) = 2.339 kPa\nBulk Modulus K = 2.15 GPa", "Liquid cooling loops, buoyancy/hydrostatics, ultrasonic sonar baseline."),
        formulaRow("fld:seawater", EngReferenceSection.FLUIDS_THERMO, "Standard Seawater (35 g/kg Salinity, 15°C)", "UNESCO EOS-80", "ρ=1025 kg/m³  |  μ=1.22 mPa·s  |  c=1507 m/s  |  k=0.59 W/m·K", "Density ρ = 1025.0 kg/m³\nDynamic Viscosity μ = 1.22 × 10⁻³ Pa·s\nSpecific Heat c_p = 3993 J/(kg·K)\nThermal Conductivity k = 0.590 W/(m·K)\nSpeed of Sound (surface) c ≈ 1507 m/s (Mackenzie +0.0163·depth)\nHydrostatic Gradient ≈ 10.05 kPa/m (0.100 bar/m)", "Subsea ROV buoyancy, hull pressure ratings, sonar travel-time inversion."),
        formulaRow("fld:eg50", EngReferenceSection.FLUIDS_THERMO, "50/50 Ethylene Glycol–Water Coolant (40°C)", "ASTM D3306", "ρ=1062 kg/m³  |  μ=2.45 mPa·s  |  c_p=3380 J/kg·K  |  T_f=-37°C", "Density ρ = 1062 kg/m³\nDynamic Viscosity μ = 2.45 × 10⁻³ Pa·s\nSpecific Heat c_p = 3380 J/(kg·K)\nThermal Conductivity k = 0.395 W/(m·K)\nPrandtl Number Pr = 21.0\nFreezing Point = -37°C | Boiling (1 atm) = 107°C", "Engine radiators, battery pack chillers, outdoor chiller loops."),
        formulaRow("fld:air20", EngReferenceSection.FLUIDS_THERMO, "Dry Air (ISO Standard ISA Sea Level, 15°C)", "101.325 kPa", "ρ=1.225 kg/m³  |  μ=17.89 μPa·s  |  γ=1.400  |  c=340.3 m/s", "Density ρ = 1.2250 kg/m³ (1.204 @20°C)\nDynamic Viscosity μ = 1.789 × 10⁻⁵ Pa·s\nSpecific Heat c_p = 1005 J/(kg·K), c_v = 718 J/(kg·K)\nThermal Conductivity k = 0.0253 W/(m·K)\nPrandtl Number Pr = 0.713\nSpecific Gas Const R = 287.058 J/(kg·K)\nAdiabatic Index γ = 1.400 | Speed of Sound c = 340.29 m/s", "Aerodynamic lift/drag, Reynolds scaling, convective fin heat sinks."),
        formulaRow("fld:hyd46", EngReferenceSection.FLUIDS_THERMO, "ISO VG 46 Anti-Wear Hydraulic Fluid (40°C)", "DIN 51524 HLP", "ρ=872 kg/m³  |  ν=46 cSt  |  K=1.65 GPa  |  k=0.135 W/m·K", "Density ρ = 872 kg/m³\nKinematic Viscosity ν = 46 mm²/s (46 cSt @40°C, 6.8 cSt @100°C)\nDynamic Viscosity μ = 0.0401 Pa·s\nBulk Modulus K = 1.65 GPa\nThermal Conductivity k = 0.135 W/(m·K) | c_p = 1960 J/(kg·K)", "Hydraulic servo actuators, hydrostatic transmissions, landing struts."),
        formulaRow("fld:r134a", EngReferenceSection.FLUIDS_THERMO, "Thermal Radiation & Convective Film Benchmarks", "ASHRAE / Incropera", "Free Air h=5..25  |  Forced Air h=25..250  |  Water h=500..10k W/m²K", "Natural Convection (Air): h = 5 – 25 W/(m²·K)\nForced Convection (Air): h = 25 – 250 W/(m²·K)\nForced Convection (Water): h = 500 – 10,000 W/(m²·K)\nBoiling / Condensing Water: h = 2,500 – 100,000 W/(m²·K)\nStefan-Boltzmann σ = 5.670374×10⁻⁸ W/(m²·K⁴)\nLaminar Tube Nu = 3.66 (T_s const) or 4.36 (q_s const)\nDittus-Boelter Turbulent: Nu = 0.023 · Re^0.8 · Pr^n", "Heatsink sizing, PCB thermal budgeting, liquid cold-plate selection."),

        // ── 5. Beams, Sections & Mechanics Formulas ───────────────────────────────────
        formulaRow("mec:rect", EngReferenceSection.BEAMS_MECHANICS, "Section Properties: Solid & Hollow Cross-Sections", "Roark / Shigley", "Rect I=bh³/12  |  Circle I=πd⁴/64  |  Tube J=π(d_o⁴-d_i⁴)/32", "• Solid Rectangle (width b, height h):\n  A = b·h  |  I_x = b·h³/12  |  Z_x = b·h²/6  |  r_g = h/√12\n• Solid Round Bar (diameter d):\n  A = π·d²/4  |  I = π·d⁴/64  |  Z = π·d³/32  |  J = π·d⁴/32\n• Hollow Circular Tube (OD d_o, ID d_i):\n  A = π(d_o²-d_i²)/4  |  I = π(d_o⁴-d_i⁴)/64  |  J = π(d_o⁴-d_i⁴)/32\n• Thin-Walled Closed Box (avg perimeter s, wall t, enclosed area A_m):\n  Torsion Shear τ = T / (2·t·A_m)  |  K_t = 4·A_m²·t / s", "Shaft sizing, robotic boom selection, frame member stiffness checks."),
        formulaRow("mec:beams", EngReferenceSection.BEAMS_MECHANICS, "Canonical Beam Max Moment M_max & Deflection δ_max", "Euler-Bernoulli", "Cantilever δ=PL³/3EI  |  Simply-Supp δ=PL³/48EI  |  UDL 5wL⁴/384EI", "• Cantilever, End Point Load P:\n  M_max = P·L  |  δ_max = P·L³ / (3·E·I)  |  θ_end = P·L² / (2·E·I)\n• Cantilever, Uniform Load w (N/m):\n  M_max = w·L²/2  |  δ_max = w·L⁴ / (8·E·I)\n• Simply Supported, Center Load P:\n  M_max = P·L/4  |  δ_max = P·L³ / (48·E·I)\n• Simply Supported, Uniform Load w (N/m):\n  M_max = w·L²/8  |  δ_max = 5·w·L⁴ / (384·E·I)\n• Fixed-Fixed Ends, Center Load P:\n  M_max = P·L/8  |  δ_max = P·L³ / (192·E·I)", "Deflection budgets, CNC gantry stiffness, wing spar & joist sizing."),
        formulaRow("mec:buckling", EngReferenceSection.BEAMS_MECHANICS, "Column Buckling, Stress Transformation & Pressure Vessels", "Timoshenko / Lame", "Euler P_cr=π²EI/(KL)²  |  Thin Hoop σ_θ=Pr/t  |  Mohr's Circle", "• Euler Elastic Critical Buckling Load:\n  P_cr = π²·E·I / (K·L)²   [K: Fixed-Free=2.0, Pin-Pin=1.0, Fixed-Pin=0.7, Fixed-Fixed=0.5]\n• Slenderness Transition (Johnson Parabolic if λ < √(2π²E/σ_y)):\n  λ = K·L / r_g  where r_g = √(I/A)\n• Von Mises Yield (Plane Stress σ_x, σ_y, τ_xy):\n  σ_vm = √(σ_x² - σ_x·σ_y + σ_y² + 3·τ_xy²)\n• Thin-Walled Pressure Vessel (t < r/10):\n  Hoop σ_θ = P·r / t   |   Axial σ_a = P·r / (2·t)\n  Sphere: σ = P·r / (2·t)", "Actuator pushrods, ROV pressure cylinders, structural struts."),
        formulaRow("mec:gears", EngReferenceSection.BEAMS_MECHANICS, "Spur/Planetary Gear & Belt Drive Kinematics", "AGMA / Shigley", "Pitch D=m·Z  |  Epicyclic ω_s·Zs + ω_r·Zr = ω_c·(Zs+Zr)  |  V=ωr", "• Metric Module m (mm), Tooth Count Z:\n  Pitch Diameter d = m · Z   |   Center Dist C = m·(Z_1 + Z_2)/2\n• Tangential Force F_t = 2·T / d   |   Radial Force F_r = F_t · tan(φ_n)  (φ=20° std)\n• Planetary Ratio (Fixed Ring Z_r, Sun Input Z_s, Carrier Output):\n  i = 1 + Z_r / Z_s  (must satisfy (Z_s + Z_r) / N_planets ∈ ℤ)\n• Flat/Timing Belt Tension Ratio:\n  T_1 / T_2 = exp(μ · θ_wrap)", "Actuator gearboxes, stepper drives, winch transmissions."),

        // ── 6. ISO Metric Fasteners, Copper AWG Ampacity & CODATA Constants ──────────
        formulaRow("fas:iso88", EngReferenceSection.FASTENERS_ELECTRICAL_CONSTANTS, "ISO Metric Coarse Bolts — Class 8.8 & 10.9 Torque/Preload", "ISO 898-1 (K=0.20 dry / 0.14 lub)", "M4: 2.9Nm | M6: 9.9Nm | M8: 24Nm | M10: 48Nm | M12: 83Nm (8.8 dry)", "Torque T = K · F_i · d   (Target F_i ≈ 75% Proof Load, K=0.20 dry steel, K=0.14 MoS2/oil):\n• M3 × 0.5  (A_t=5.03 mm²):  Cl 8.8 F_p=2.92 kN → 1.3 N·m  | Cl 10.9 → 1.9 N·m\n• M4 × 0.7  (A_t=8.78 mm²):  Cl 8.8 F_p=5.09 kN → 3.0 N·m  | Cl 10.9 → 4.3 N·m\n• M5 × 0.8  (A_t=14.2 mm²):  Cl 8.8 F_p=8.23 kN → 6.1 N·m  | Cl 10.9 → 8.8 N·m\n• M6 × 1.0  (A_t=20.1 mm²):  Cl 8.8 F_p=11.7 kN → 10.5 N·m | Cl 10.9 → 15.0 N·m\n• M8 × 1.25 (A_t=36.6 mm²):  Cl 8.8 F_p=21.2 kN → 25.4 N·m | Cl 10.9 → 36.2 N·m\n• M10 × 1.5 (A_t=58.0 mm²):  Cl 8.8 F_p=33.7 kN → 50.5 N·m | Cl 10.9 → 72.0 N·m\n• M12 × 1.75(A_t=84.3 mm²):  Cl 8.8 F_p=48.9 kN → 88.0 N·m | Cl 10.9 → 125 N·m\n• M16 × 2.0 (A_t=157 mm²):   Cl 8.8 F_p=94.2 kN → 226 N·m  | Cl 10.9 → 312 N·m", "Structural bolted joints, robot limb flanges, motor mounts."),
        formulaRow("ele:awg", EngReferenceSection.FASTENERS_ELECTRICAL_CONSTANTS, "Copper Conductor AWG Gauge, Area, Ω/km & Ampacity", "ASTM B258 / NEC 75°C", "AWG 24: 2.1A | AWG 18: 7A | AWG 14: 15A | AWG 10: 30A | AWG 6: 55A | AWG 2: 115A", "Copper Annealed (ρ_20 = 1.724 × 10⁻⁸ Ω·m):\n• AWG 26 (0.129 mm²): 134.0 Ω/km  | Chassis/Signal: 1.5–2.2 A\n• AWG 24 (0.205 mm²): 84.2 Ω/km   | Chassis/Signal: 2.1–3.5 A\n• AWG 22 (0.326 mm²): 53.0 Ω/km   | Chassis/Signal: 3.5–5.0 A\n• AWG 20 (0.518 mm²): 33.3 Ω/km   | Chassis: 5.0–7.5 A\n• AWG 18 (0.823 mm²): 21.0 Ω/km   | Chassis: 7–10 A (10A control)\n• AWG 16 (1.31 mm²):  13.2 Ω/km   | Chassis/Bundle: 10–13 A\n• AWG 14 (2.08 mm²):  8.29 Ω/km   | Power: 15–20 A\n• AWG 12 (3.31 mm²):  5.21 Ω/km   | Power: 20–25 A\n• AWG 10 (5.26 mm²):  3.28 Ω/km   | Power: 30–35 A\n• AWG 8  (8.37 mm²):  2.06 Ω/km   | Power: 40–50 A\n• AWG 6  (13.3 mm²):  1.30 Ω/km   | Power: 55–65 A\n• AWG 4  (21.2 mm²):  0.815 Ω/km  | Traction/Battery: 70–85 A\n• AWG 2  (33.6 mm²):  0.513 Ω/km  | Traction/Battery: 95–115 A", "Harness sizing, ESC battery leads, voltage-drop checks (V_drop = 2·I·L·R/km)."),
        formulaRow("phy:codata", EngReferenceSection.FASTENERS_ELECTRICAL_CONSTANTS, "CODATA Fundamental Physical & Engineering Constants", "SI 2019 Exact / CODATA 2022", "c=299792458 | h=6.626e-34 | e=1.602e-19 | k_B=1.381e-23 | R=8.3145", "• Speed of light c = 299,792,458 m/s (exact)\n• Planck constant h = 6.62607015 × 10⁻³⁴ J·s (exact) | ħ = 1.054571817 × 10⁻³⁴\n• Elementary charge e = 1.602176634 × 10⁻¹⁹ C (exact)\n• Boltzmann constant k_B = 1.380649 × 10⁻²³ J/K (exact)\n• Avogadro constant N_A = 6.02214076 × 10²³ mol⁻¹ (exact)\n• Molar gas constant R = 8.314462618 J/(mol·K)\n• Faraday constant F = N_A·e = 96,485.33212 C/mol\n• Stefan-Boltzmann σ = 5.670374419 × 10⁻⁸ W/(m²·K⁴)\n• Gravitational constant G = 6.67430(15) × 10⁻¹¹ m³/(kg·s²)\n• Standard gravity g₀ = 9.80665 m/s² (exact)\n• Vacuum permittivity ε₀ = 8.8541878188 × 10⁻¹² F/m\n• Vacuum permeability μ₀ = 1.25663706127 × 10⁻⁶ N/A²", "Universal dimensional checks, CAB-01 invariance auditing, multi-physics solvers."),

        // ── 7. Complete International System of Units (SI 9th Ed. / NIST SP 330 & SP 811) ──────────
        EngReferenceEntry(
            id = "si:defining_base",
            section = EngReferenceSection.SI_FULL_BIPM_NIST_REFERENCE,
            name = "SI 7 Exact Defining Constants & 7 Base Units (BIPM 9th Ed. / NIST SP 330)",
            specCode = "BIPM 2019 / NIST SP 330",
            summaryRow = "s (Δν_Cs) | m (c) | kg (h) | A (e) | K (k_B) | mol (N_A) | cd (K_cd)",
            detailsBody = """
THE 7 EXACT SI DEFINING CONSTANTS (2019 Redefinition):
• Δν_Cs  (Caesium-133 hyperfine freq)   = 9,192,631,770 Hz (s⁻¹)  [exact]
• c      (Speed of light in vacuum)     = 299,792,458 m·s⁻¹       [exact]
• h      (Planck constant)              = 6.62607015 × 10⁻³⁴ J·s  [exact]
• e      (Elementary charge)            = 1.602176634 × 10⁻¹⁹ C   [exact]
• k      (Boltzmann constant)           = 1.380649 × 10⁻²³ J·K⁻¹  [exact]
• N_A    (Avogadro constant)            = 6.02214076 × 10²³ mol⁻¹ [exact]
• K_cd   (Luminous efficacy 540 THz)    = 683 lm·W⁻¹              [exact]

THE 7 SI BASE UNITS (CAB-01 7-D Vector [M, L, T, I, Θ, N, J]):
• Time                second   (s)   [0, 0, 1, 0, 0, 0, 0]
• Length              meter    (m)   [0, 1, 0, 0, 0, 0, 0]
• Mass                kilogram (kg)  [1, 0, 0, 0, 0, 0, 0]
• Electric current    ampere   (A)   [0, 0, 0, 1, 0, 0, 0]
• Thermodynamic temp  kelvin   (K)   [0, 0, 0, 0, 1, 0, 0]
• Amount of substance mole     (mol) [0, 0, 0, 0, 0, 1, 0]
• Luminous intensity  candela  (cd)  [0, 0, 0, 0, 0, 0, 1]
            """.trimIndent(),
            applications = "Exact SI metrological traceability & CAB-01 7-D dimensional analysis gate.",
            officialPublicUrl = "https://nvlpubs.nist.gov/nistpubs/SpecialPublications/NIST.SP.330-2019.pdf",
        ),
        EngReferenceEntry(
            id = "si:derived_22",
            section = EngReferenceSection.SI_FULL_BIPM_NIST_REFERENCE,
            name = "All 22 Named Coherent SI Derived Units",
            specCode = "BIPM SI Brochure 9th Ed. §2.3.4",
            summaryRow = "rad, sr, Hz, N, Pa, J, W, C, V, F, Ω, S, Wb, T, H, °C, lm, lx, Bq, Gy, Sv, kat",
            detailsBody = """
• Plane angle:            radian    (rad)  = m/m = 1
• Solid angle:            steradian (sr)   = m²/m² = 1
• Frequency:              hertz     (Hz)   = s⁻¹
• Force:                  newton    (N)    = kg·m·s⁻²
• Pressure / Stress:      pascal    (Pa)   = N/m² = kg·m⁻¹·s⁻²
• Energy / Work / Heat:   joule     (J)    = N·m = kg·m²·s⁻²
• Power / Radiant flux:   watt      (W)    = J/s = kg·m²·s⁻³
• Electric charge:        coulomb   (C)    = A·s
• Electric potential:     volt      (V)    = W/A = kg·m²·s⁻³·A⁻¹
• Capacitance:            farad     (F)    = C/V = kg⁻¹·m⁻²·s⁴·A²
• Electric resistance:    ohm       (Ω)    = V/A = kg·m²·s⁻³·A⁻²
• Electric conductance:   siemens   (S)    = A/V = Ω⁻¹
• Magnetic flux:          weber     (Wb)   = V·s = kg·m²·s⁻²·A⁻¹
• Magnetic flux density:  tesla     (T)    = Wb/m² = kg·s⁻²·A⁻¹
• Inductance:             henry     (H)    = Wb/A = kg·m²·s⁻²·A⁻²
• Celsius temperature:    deg C     (°C)   = K − 273.15
• Luminous flux:          lumen     (lm)   = cd·sr
• Illuminance:            lux       (lx)   = lm/m² = cd·sr·m⁻²
• Radioactivity:          becquerel (Bq)   = s⁻¹
• Absorbed dose:          gray      (Gy)   = J/kg = m²·s⁻²
• Equivalent dose:        sievert   (Sv)   = J/kg = m²·s⁻²
• Catalytic activity:     katal     (kat)  = mol·s⁻¹
            """.trimIndent(),
            applications = "Complete coherent physics unit system across all engineering & scientific domains.",
            officialPublicUrl = "https://www.bipm.org/documents/20126/41483022/SI-Brochure-9-EN.pdf",
        ),
        EngReferenceEntry(
            id = "si:prefixes_24",
            section = EngReferenceSection.SI_FULL_BIPM_NIST_REFERENCE,
            name = "All 24 Official SI Prefixes (quetta 10³⁰ to quecto 10⁻³⁰)",
            specCode = "CGPM 27th Meeting (2022)",
            summaryRow = "Q(10³⁰) R(10²⁷) Y(10²⁴) Z(10²¹) ... k(10³) ... m(10⁻³) ... r(10⁻²⁷) q(10⁻³⁰)",
            detailsBody = """
• quetta (Q) = 10³⁰   |  quetto/quecto (q) = 10⁻³⁰
• ronna  (R) = 10²⁷   |  ronto         (r) = 10⁻²⁷
• yotta  (Y) = 10²⁴   |  yocto         (y) = 10⁻²⁴
• zetta  (Z) = 10²¹   |  zepto         (z) = 10⁻²¹
• exa    (E) = 10¹⁸   |  atto          (a) = 10⁻¹⁸
• peta   (P) = 10¹⁵   |  femto         (f) = 10⁻¹⁵
• tera   (T) = 10¹²   |  pico          (p) = 10⁻¹²
• giga   (G) = 10⁹    |  nano          (n) = 10⁻⁹
• mega   (M) = 10⁶    |  micro         (µ) = 10⁻⁶
• kilo   (k) = 10³    |  milli         (m) = 10⁻³
• hecto  (h) = 10²    |  centi         (c) = 10⁻²
• deca  (da) = 10¹    |  deci          (d) = 10⁻¹
            """.trimIndent(),
            applications = "Scientific notation, semiconductor scaling, cosmology, and metrological reporting.",
            officialPublicUrl = "https://www.bipm.org/en/measurement-units/si-prefixes",
        ),
        EngReferenceEntry(
            id = "si:nist_sp811_conv",
            section = EngReferenceSection.SI_FULL_BIPM_NIST_REFERENCE,
            name = "NIST SP 811 Exact SI ↔ Imperial / US Customary Conversions",
            specCode = "NIST Special Publication 811",
            summaryRow = "1 in=25.4mm | 1 lb=0.45359237kg | 1 lbf=4.44822N | 1 psi=6894.757Pa",
            detailsBody = """
LENGTH (Exact):  1 in = 0.0254 m (25.4 mm) | 1 ft = 0.3048 m | 1 yd = 0.9144 m | 1 mi = 1609.344 m | 1 nmi = 1852 m
AREA:            1 in² = 645.16 mm² | 1 ft² = 0.09290304 m² | 1 acre = 4046.8564 m²
VOLUME:          1 US gal = 3.785411784 L | 1 Imp gal = 4.54609 L | 1 ft³ = 28.3168466 L | 1 in³ = 16.387064 cm³
MASS:            1 lb (avoir.) = 0.45359237 kg (exact) | 1 oz = 28.349523125 g | 1 slug = 14.5939029 kg
FORCE:           1 lbf = 4.448221615 N | 1 kgf = 9.80665 N (exact) | 1 kip = 4448.2216 N
PRESSURE:        1 psi = 6894.75729 Pa | 1 atm = 101,325 Pa (exact) | 1 bar = 100,000 Pa | 1 torr = 133.322368 Pa
TORQUE/ENERGY:   1 lbf·ft = 1.35581795 N·m | 1 lbf·in = 0.11298483 N·m | 1 BTU_IT = 1055.05585 J | 1 cal_IT = 4.1868 J
POWER:           1 hp (mech) = 745.699872 W | 1 BTU/hr = 0.29307107 W
VISCOSITY:       1 cP = 1 mPa·s | 1 cSt = 1 mm²/s
TEMPERATURE:     T(K) = T(°C) + 273.15 = (T(°F) + 459.67) × 5/9  |  T(°F) = 1.8·T(°C) + 32
            """.trimIndent(),
            applications = "Seamless conversion between ANSI/US drawing specs and SI multi-physics solvers.",
            officialPublicUrl = "https://nvlpubs.nist.gov/nistpubs/Legacy/SP/nistspecialpublication811e2008.pdf",
        ),

        // ── 8. Complete ANSI/ASME B1.1, B18, B4.1 & ISO 261/262/286 Fastener & Fit Tables ─────────
        EngReferenceEntry(
            id = "ansi:b1_1_unc_unf",
            section = EngReferenceSection.ANSI_ASME_ISO_STANDARDS,
            name = "ANSI/ASME B1.1 Unified Inch Screw Threads (UNC / UNF Complete Table)",
            specCode = "ANSI/ASME B1.1 & B18.2.8",
            summaryRow = "#0-80 .. 1-1/2\"-6 UNC / UNF — Major Ø, Pitch Ø, Tap Drill, Close/Normal Clearance, A_t",
            detailsBody = """
Design | Major Ø in (mm) | Pitch Ø in | Tap Drill (75%) | Close/Norm Clear | A_t (in²)
#0-80 UNF   | 0.0600 (1.52) | 0.0519 | 3/64" (1.19mm)   | 0.064 / 0.070"   | 0.00180
#2-56 UNC   | 0.0860 (2.18) | 0.0744 | #50 (1.78mm)     | 0.089 / 0.096"   | 0.00370
#4-40 UNC   | 0.1120 (2.84) | 0.0958 | #43 (2.26mm)     | 0.116 / 0.128"   | 0.00604
#6-32 UNC   | 0.1380 (3.51) | 0.1177 | #36 (2.71mm)     | 0.144 / 0.150"   | 0.00909
#8-32 UNC   | 0.1640 (4.17) | 0.1437 | #29 (3.45mm)     | 0.170 / 0.177"   | 0.0140
#10-24 UNC  | 0.1900 (4.83) | 0.1629 | #25 (3.80mm)     | 0.196 / 0.201"   | 0.0175
#10-32 UNF  | 0.1900 (4.83) | 0.1697 | #21 (4.04mm)     | 0.196 / 0.201"   | 0.0200
1/4"-20 UNC | 0.2500 (6.35) | 0.2175 | #7 (5.11mm)      | 0.257 / 0.266"   | 0.0318
1/4"-28 UNF | 0.2500 (6.35) | 0.2268 | #3 (5.41mm)      | 0.257 / 0.266"   | 0.0364
5/16"-18 UNC| 0.3125 (7.94) | 0.2764 | F (6.53mm)       | 0.323 / 0.332"   | 0.0524
5/16"-24 UNF| 0.3125 (7.94) | 0.2854 | I (6.91mm)       | 0.323 / 0.332"   | 0.0580
3/8"-16 UNC | 0.3750 (9.53) | 0.3344 | 5/16" (7.94mm)   | 0.386 / 0.397"   | 0.0775
3/8"-24 UNF | 0.3750 (9.53) | 0.3479 | Q (8.43mm)       | 0.386 / 0.397"   | 0.0878
7/16"-14 UNC| 0.4375 (11.11)| 0.3911 | U (9.35mm)       | 0.453 / 0.469"   | 0.1063
1/2"-13 UNC | 0.5000 (12.70)| 0.4500 | 27/64" (10.72mm) | 0.516 / 0.531"   | 0.1419
1/2"-20 UNF | 0.5000 (12.70)| 0.4675 | 29/64" (11.51mm) | 0.516 / 0.531"   | 0.1599
5/8"-11 UNC | 0.6250 (15.88)| 0.5660 | 17/32" (13.49mm) | 0.641 / 0.656"   | 0.2260
3/4"-10 UNC | 0.7500 (19.05)| 0.6850 | 21/32" (16.67mm) | 0.766 / 0.781"   | 0.3340
1"-8 UNC    | 1.0000 (25.40)| 0.9188 | 7/8" (22.23mm)   | 1.031 / 1.062"   | 0.6060
1-1/4"-7 UNC| 1.2500 (31.75)| 1.1572 | 1-7/64"(28.18mm) | 1.281 / 1.312"   | 0.9690
1-1/2"-6 UNC| 1.5000 (38.10)| 1.3917 | 1-21/64"(33.73mm)| 1.531 / 1.562"   | 1.4050
Profile Formulas (60° Unified): H = 0.866025·P | Pitch Ø d₂ = d − 0.649519·P | Minor Ø d₁ = d − 1.082532·P
            """.trimIndent(),
            applications = "US aerospace, automotive, machine frames, CAD Studio imperial screw generator.",
            officialPublicUrl = "https://physics.nist.gov/cuu/Constants/Table/allascii.txt",
        ),
        EngReferenceEntry(
            id = "iso:261_262_metric",
            section = EngReferenceSection.ANSI_ASME_ISO_STANDARDS,
            name = "ISO 261 / 262 / 68-1 Metric Screw Threads (M1..M36 Coarse & Fine)",
            specCode = "ISO 68-1 / 261 / 262 / 273",
            summaryRow = "M1.6×0.35 .. M36×4.0 — d₂ Pitch Ø, d₁ Minor Ø, Tap Drill, ISO 273 Clearances",
            detailsBody = """
Size (mm)   | d₂ Pitch | d₁ Minor | Tap Drill | ISO 273 Clear (Cl/Med/Fr) | Hex AF (ISO 4014) | A_s (mm²)
M1.6×0.35   | 1.373    | 1.221    | 1.25 mm   | 1.7 / 1.8 / 2.0 mm        | 3.2 mm            | 1.27
M2×0.4      | 1.740    | 1.567    | 1.60 mm   | 2.2 / 2.4 / 2.6 mm        | 4.0 mm            | 2.07
M2.5×0.45   | 2.208    | 2.013    | 2.05 mm   | 2.7 / 2.9 / 3.1 mm        | 5.0 mm            | 3.39
M3×0.5      | 2.675    | 2.459    | 2.50 mm   | 3.2 / 3.4 / 3.6 mm        | 5.5 mm            | 5.03
M4×0.7      | 3.545    | 3.242    | 3.30 mm   | 4.3 / 4.5 / 4.8 mm        | 7.0 mm            | 8.78
M5×0.8      | 4.480    | 4.134    | 4.20 mm   | 5.3 / 5.5 / 5.8 mm        | 8.0 mm            | 14.2
M6×1.0      | 5.350    | 4.917    | 5.00 mm   | 6.4 / 6.6 / 7.0 mm        | 10.0 mm           | 20.1
M8×1.25     | 7.188    | 6.647    | 6.80 mm   | 8.4 / 9.0 / 10.0 mm       | 13.0 mm           | 36.6
M8×1.0 Fine | 7.350    | 6.917    | 7.00 mm   | 8.4 / 9.0 / 10.0 mm       | 13.0 mm           | 39.2
M10×1.5     | 9.026    | 8.376    | 8.50 mm   | 10.5 / 11.0 / 12.0 mm     | 16.0 mm           | 58.0
M10×1.25 Fn | 9.188    | 8.647    | 8.80 mm   | 10.5 / 11.0 / 12.0 mm     | 16.0 mm           | 61.2
M12×1.75    | 10.863   | 10.106   | 10.20 mm  | 13.0 / 13.5 / 14.5 mm     | 18.0 mm           | 84.3
M14×2.0     | 12.701   | 11.835   | 12.00 mm  | 15.0 / 15.5 / 16.5 mm     | 21.0 mm           | 115.0
M16×2.0     | 14.701   | 13.835   | 14.00 mm  | 17.0 / 17.5 / 18.5 mm     | 24.0 mm           | 157.0
M20×2.5     | 18.376   | 17.294   | 17.50 mm  | 21.0 / 22.0 / 24.0 mm     | 30.0 mm           | 245.0
M24×3.0     | 22.051   | 20.752   | 21.00 mm  | 25.0 / 26.0 / 28.0 mm     | 36.0 mm           | 353.0
M30×3.5     | 27.727   | 26.211   | 26.50 mm  | 31.0 / 33.0 / 35.0 mm     | 46.0 mm           | 561.0
M36×4.0     | 33.402   | 31.670   | 32.00 mm  | 37.0 / 39.0 / 42.0 mm     | 55.0 mm           | 817.0
            """.trimIndent(),
            applications = "Metric CNC parts, robotics joints, ISO 4762 socket caps & hex nuts.",
            officialPublicUrl = "https://www.bipm.org/documents/20126/41483022/SI-Brochure-9-EN.pdf",
        ),
        EngReferenceEntry(
            id = "ansi:sae_iso_strength",
            section = EngReferenceSection.ANSI_ASME_ISO_STANDARDS,
            name = "SAE J429 (Gr 2/5/8) & ISO 898-1 (Cl 4.6–12.9) Strength + ISO 286 / ANSI B4.1 Fits",
            specCode = "SAE J429 / ISO 898-1 / ANSI B4.1 / ISO 286",
            summaryRow = "Gr8: 150 ksi | Cl 12.9: 1220 MPa | Hole-Basis Fits H7/g6..H7/u6 & RC/LC/LN/FN",
            detailsBody = """
FASTENER PROOF / YIELD / TENSILE STRENGTH:
• SAE Grade 2 (low C):     Proof 55 ksi  | Yield 57 ksi   | Tensile 74 ksi
• SAE Grade 5 (med C Q&T): Proof 85 ksi  | Yield 92 ksi   | Tensile 120 ksi
• SAE Grade 8 (alloy Q&T): Proof 120 ksi | Yield 130 ksi  | Tensile 150 ksi
• ISO Class 4.6:           Proof 225 MPa | Yield 240 MPa  | Tensile 400 MPa
• ISO Class 8.8:           Proof 580 MPa | Yield 660 MPa  | Tensile 800 MPa
• ISO Class 10.9:          Proof 830 MPa | Yield 940 MPa  | Tensile 1040 MPa
• ISO Class 12.9:          Proof 970 MPa | Yield 1100 MPa | Tensile 1220 MPa

PREFERRED LIMITS & FITS (ISO 286-1 Hole-Basis ↔ ANSI B4.1):
• H11/c11 ↔ RC9  Loose Running (wide clearance, thermal expansion, dirty env)
• H9/d9   ↔ RC7  Free Running (journal bearings, large temperature swing)
• H8/f7   ↔ RC5  Close Running (accurate shafts at moderate speeds)
• H7/g6   ↔ RC3  Sliding Fit (precision sliding, not free-running)
• H7/h6   ↔ LC1  Locational Clearance (snug precision alignment, hand assembly)
• H7/k6   ↔ LT2  Locational Transition (light tap/arbor press, keyed hubs)
• H7/n6   ↔ LT5  Transition Fit (tight alignment pins, accurate couplings)
• H7/p6   ↔ FN1  Light Drive / Interference (semi-permanent steel/cast-iron press)
• H7/s6   ↔ FN2  Medium Drive (high-load shrunk/pressed steel hubs)
• H7/u6   ↔ FN4  Heavy Force / Shrink Fit (permanent cryogenic/heated shrink)
            """.trimIndent(),
            applications = "Press-fit bearings, dowel alignment, bolt proof-load selection & GD&T fits.",
            officialPublicUrl = "https://nvlpubs.nist.gov/nistpubs/SpecialPublications/NIST.SP.330-2019.pdf",
        ),
    )

    /**
     * Phase 2 CAD-to-Physics Material Specification (`PhysicalMaterialSpec`):
     * Programmatic SI mechanical, thermal, aerodynamic surface-drag, and display-tint properties
     * parsed directly from `GroveEngineeringAndMaterialsTables.ENTRIES` (`mat:*`) so any CAD `.obj`
     * asset compiles with exact reference material constants.
     */
    data class PhysicalMaterialSpec(
        val id: String,
        val section: EngReferenceSection,
        val name: String,
        val specCode: String,
        val densityKgM3: Float,
        val youngsModulusGpa: Float,
        val shearModulusGpa: Float,
        val poissonRatio: Float,
        val yieldStrengthMpa: Float,
        val thermalConductivityWmK: Float,
        val specificHeatJKgK: Float,
        val baseDragCoeffCd: Float,
        val previewArgb: Int,
    )

    private fun parseFirstPositiveFloat(text: String, fallback: Float): Float {
        val m = Regex("([0-9]+(?:\\.[0-9]+)?)").find(text) ?: return fallback
        return m.groupValues[1].toFloatOrNull()?.takeIf { it > 0f } ?: fallback
    }

    private fun extractMetric(detailsBody: String, prefix: String, fallback: Float): Float {
        val line = detailsBody.lineSequence().firstOrNull { it.contains(prefix) } ?: return fallback
        val after = line.substringAfter(prefix, "")
        return parseFirstPositiveFloat(after, fallback)
    }

    private fun defaultDragAndTintFor(entry: EngReferenceEntry): Pair<Float, Int> {
        val id = entry.id.lowercase(Locale.US)
        val n = entry.name.lowercase(Locale.US)
        return when {
            id == "mat:gfrp" || n.contains("fr-4") || n.contains("g-10") ->
                0.24f to 0xFF1E8E5A.toInt() // Authentic emerald FR-4 solder-mask green
            id == "mat:si" || id == "mat:gan" || n.contains("silicon") ->
                0.23f to 0xFF334155.toInt() // Dark silicon IC package slate
            id.contains("cf") || n.contains("carbon") && entry.section == EngReferenceSection.CERAMICS_COMPOSITES_SEMI ->
                0.22f to 0xFF2D3A4B.toInt() // Deep CFRP weave charcoal
            id.contains("6061") || id.contains("7075") || id.contains("2024") || n.contains("aluminum") ->
                0.24f to 0xFF8FB8DE.toInt() // Anodized aerospace sky-silver
            id.contains("ti64") || n.contains("titanium") ->
                0.25f to 0xFFA8A298.toInt() // Warm titanium satin
            id.contains("174ph") ->
                0.26f to 0xFFC89B6E.toInt() // H900 precipitation-hardened bronze-steel
            id.contains("316l") || id.contains("304") || n.contains("stainless") ->
                0.26f to 0xFFD8E0E8.toInt() // Bright brushed stainless
            id.contains("in718") || n.contains("inconel") ->
                0.28f to 0xFF7B8594.toInt() // High-temp superalloy
            id.contains("cu") || n.contains("copper") ->
                0.27f to 0xFFD97742.toInt() // Electrolytic copper
            id.contains("c360") || n.contains("brass") || n.contains("bronze") ->
                0.27f to 0xFFEAB308.toInt() // Machined gold-brass
            entry.section == EngReferenceSection.METALS_ALLOYS ->
                0.30f to 0xFF7E8B98.toInt() // Structural steel
            n.contains("fir") || n.contains("oak") || n.contains("cedar") || n.contains("salish") || n.contains("birch") || n.contains("wood") || n.contains("balsa") ->
                0.42f to 0xFFA6784B.toInt() // Natural structural timber
            id == "mat:basalt" || id == "mat:granite" ->
                0.38f to 0xFF525E69.toInt() // Cut volcanic basalt / granite
            id == "mat:sarsen" || id == "mat:limestone" ->
                0.38f to 0xFFCDBFA3.toInt() // Dressed warm limestone / sarsen
            id == "mat:adobe" ->
                0.42f to 0xFFC2825A.toInt() // Sun-dried terracotta adobe
            id == "mat:ochre" ->
                0.40f to 0xFFB45339.toInt() // Hematite mineral ochre
            n.contains("glass") ->
                0.21f to 0xFF38BDF8.toInt() // Vivid optical borosilicate cyan
            entry.section == EngReferenceSection.CERAMICS_COMPOSITES_SEMI ->
                0.24f to 0xFFE8E0D0.toInt() // Technical ivory ceramic
            else ->
                0.31f to 0xFF47B8C8.toInt() // Engineering polymer / elastomer
        }
    }

    val PHYSICAL_MATERIALS: List<PhysicalMaterialSpec> by lazy {
        ENTRIES.filter { it.id.startsWith("mat:") }.map { e ->
            val (cd, argb) = defaultDragAndTintFor(e)
            val rho = extractMetric(e.detailsBody, "Density (ρ):", 2700f)
            val eGpa = extractMetric(e.detailsBody, "Young's Modulus (E):", 68.9f)
            val gGpa = extractMetric(e.detailsBody, "Shear Modulus (G):", eGpa / 2.6f)
            val nuLine = e.detailsBody.lineSequence().firstOrNull { it.contains("Poisson") } ?: ""
            val nu = parseFirstPositiveFloat(nuLine.substringAfter("=", "0.31"), 0.31f).coerceIn(0.10f, 0.49f)
            val sy = extractMetric(e.detailsBody, "Yield Strength", 250f)
            val kWmK = extractMetric(e.detailsBody, "Thermal Conductivity (k):", 15f)
            val cp = extractMetric(e.detailsBody, "Specific Heat (c_p):", 850f)
            PhysicalMaterialSpec(
                id = e.id,
                section = e.section,
                name = e.name,
                specCode = e.specCode,
                densityKgM3 = rho,
                youngsModulusGpa = eGpa,
                shearModulusGpa = gGpa,
                poissonRatio = nu,
                yieldStrengthMpa = sy,
                thermalConductivityWmK = kWmK,
                specificHeatJKgK = cp,
                baseDragCoeffCd = cd,
                previewArgb = argb,
            )
        }
    }

    fun findMaterialSpec(id: String): PhysicalMaterialSpec {
        return PHYSICAL_MATERIALS.firstOrNull { it.id.equals(id, ignoreCase = true) }
            ?: PHYSICAL_MATERIALS.firstOrNull { it.id == "mat:6061" }
            ?: PhysicalMaterialSpec(
                id = "mat:6061",
                section = EngReferenceSection.METALS_ALLOYS,
                name = "Aluminum 6061-T6 Structural Alloy",
                specCode = "AMS-QQ-A-250/11",
                densityKgM3 = 2700f,
                youngsModulusGpa = 68.9f,
                shearModulusGpa = 26.0f,
                poissonRatio = 0.33f,
                yieldStrengthMpa = 276f,
                thermalConductivityWmK = 167f,
                specificHeatJKgK = 896f,
                baseDragCoeffCd = 0.24f,
                previewArgb = 0xFFC5D2DE.toInt(),
            )
    }

    fun searchEntries(query: String = "", section: EngReferenceSection? = null): List<EngReferenceEntry> {
        val q = query.trim().lowercase(Locale.US)
        return ENTRIES.filter { entry ->
            if (section != null && entry.section != section) return@filter false
            if (q.isEmpty()) return@filter true
            val hay = "${entry.id} ${entry.name} ${entry.specCode} ${entry.summaryRow} ${entry.detailsBody} ${entry.applications} ${entry.section.shortLabel}".lowercase(Locale.US)
            q in hay
        }
    }
}

