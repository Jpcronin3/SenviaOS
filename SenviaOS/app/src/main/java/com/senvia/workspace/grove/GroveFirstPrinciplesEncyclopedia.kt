package com.senvia.workspace.grove
import kotlin.math.sin
import kotlin.math.cos
import kotlin.math.tan
import kotlin.math.sqrt
import kotlin.math.exp
import kotlin.math.ln
import kotlin.math.PI

import android.content.ContentValues
import android.database.sqlite.SQLiteDatabase

/**
 * First-Principles Foundations-to-Frontiers Grove Encyclopedia & Physics Axiom Curriculum:
 * Starts at absolute logical, mathematical, geometric, calculus, and SI-dimensional basics
 * and builds systematically step-by-step through classical mechanics, waves/optics, fluid dynamics,
 * thermodynamics, electromagnetism, relativity, quantum mechanics, chemistry, and living ecosystems.
 */
object GroveFirstPrinciplesEncyclopedia {

    private const val META_ENCYCLOPEDIA_REV_KEY = "first_principles_encyclopedia_rev"
    private const val META_ENCYCLOPEDIA_REV_VAL = "fp_enc_10vols_80loci_72axioms_r4"

    enum class CurriculumTier(val code: String, val chipLabel: String, val bannerTitle: String) {
        ALL("ALL", "All Tiers (184)", "COMPLETE FOUNDATIONS-TO-FRONTIERS AXIOM & PHYSICS HIERARCHY"),
        TIER_01_LOGIC("foundation.logic", "I. Logic & Sets", "TIER I • PROPOSITIONAL LOGIC, SET THEORY & PROOF"),
        TIER_02_ALGEBRA("foundation.algebra", "II. Numbers & ln/e", "TIER II • NUMBER SYSTEMS, ALGEBRA, EXPONENTS & LOGARITHMS"),
        TIER_03_GEOMETRY("foundation.geometry", "III. Geometry & π", "TIER III • EUCLIDEAN GEOMETRY, TRIGONOMETRY & ARCHIMEDEAN PI"),
        TIER_04_CALCULUS("foundation.calculus", "IV. Calculus", "TIER IV • LIMITS, DERIVATIVES, INTEGRALS & VECTOR CALCULUS"),
        TIER_05_SI_UNITS("foundation.si_units", "V. SI & Dimensions", "TIER V • 7 SI BASE UNITS, DIMENSIONAL ANALYSIS & UNCERTAINTY"),
        TIER_06_MECHANICS("physics.classical", "VI. Mechanics", "TIER VI • KINEMATICS, NEWTON'S 3 LAWS, ENERGY, MOMENTUM & GRAVITY"),
        TIER_07_WAVES_OPTICS("physics.waves_optics", "VII. Waves & Optics", "TIER VII • HARMONIC OSCILLATORS, ACOUSTICS, INTERFERENCE & OPTICS"),
        TIER_08_FLUIDS("physics.fluids", "VIII. Fluids & Aero", "TIER VIII • HYDROSTATICS, BUOYANCY, CONTINUITY & FLUID DYNAMICS"),
        TIER_09_THERMO("physics.thermodynamics", "IX. Thermodynamics", "TIER IX • ZEROTH-TO-THIRD LAWS, IDEAL GAS, ENTROPY & HEAT TRANSFER"),
        TIER_10_EM("physics.electromagnetics", "X. Electromagnetism", "TIER X • COULOMB, CIRCUITS, LORENTZ FORCE & MAXWELL'S 4 EQUATIONS"),
        TIER_11_MODERN("physics.modern", "XI. Relativity & QM", "TIER XI • SPECIAL/GENERAL RELATIVITY, QUANTUM & NUCLEAR PHYSICS"),
        TIER_12_CHEM_LIFE_ENG("science.chem_bio_eng", "XII. Chem, Life & Eng", "TIER XII • ATOMIC CHEMISTRY, CELLULAR BIOLOGY & APPLIED ENGINEERING");

        fun matchesDomain(domain: String): Boolean {
            return when (this) {
                ALL -> true
                TIER_01_LOGIC -> domain.startsWith("foundation.logic")
                TIER_02_ALGEBRA -> domain.startsWith("foundation.algebra")
                TIER_03_GEOMETRY -> domain.startsWith("foundation.geometry")
                TIER_04_CALCULUS -> domain.startsWith("foundation.calculus")
                TIER_05_SI_UNITS -> domain.startsWith("foundation.si_units")
                TIER_06_MECHANICS -> domain.startsWith("physics.classical") || domain == "physics.mechanics" || domain == "physics.kinematics"
                TIER_07_WAVES_OPTICS -> domain.startsWith("physics.waves") || domain == "physics.optics" || domain == "physics.acoustics"
                TIER_08_FLUIDS -> domain == "physics.fluids" || domain == "eng.fluids" || domain == "physics.aerodynamics" || domain == "physics.atmospheric"
                TIER_09_THERMO -> domain == "physics.thermodynamics" || domain == "eng.thermal"
                TIER_10_EM -> domain == "physics.electromagnetics" || domain == "eng.electromagnetics" || domain == "eng.electronics" || domain == "eng.power_electronics" || domain == "eng.rf_comms" || domain == "eng.emi_shielding"
                TIER_11_MODERN -> domain.startsWith("physics.modern")
                TIER_12_CHEM_LIFE_ENG -> domain.startsWith("science.") || domain.startsWith("eng.") || domain.startsWith("comp.")
            }
        }
    }

    /**
     * 64 Foundational First-Principles Axioms (`FOUND_001` .. `FOUND_064`) ordered strictly
     * from logical & mathematical primitives up to modern relativistic, quantum, chemical, and biological laws.
     */
    val FOUNDATIONAL_AXIOMS: List<GroveAxiomCatalog.AxiomSpec> = listOf(
        // TIER I: Propositional Logic, Set Theory & Proof Foundations
        GroveAxiomCatalog.AxiomSpec(
            "axiom:found-001",
            "FOUND_001 — Three Classical Laws of Thought (Identity, Non-Contradiction, Excluded Middle)",
            "foundation.logic",
            "(A <=> A) ; !(A && !A) ; (A || !A) == true",
            "Every rigorous physical or mathematical deduction rests on three logical primitives: every proposition or entity is identical to itself (A <=> A), no proposition can be simultaneously true and false in the same sense (!(A && !A)), and every well-formed decidable proposition is either true or false (A || !A).",
        ),
        GroveAxiomCatalog.AxiomSpec(
            "axiom:found-002",
            "FOUND_002 — Modus Ponens, Modus Tollens & Contrapositive Inference",
            "foundation.logic",
            "((P => Q) && P) => Q ; ((P => Q) && !Q) => !P",
            "Deductive implication transfers truth forward via Modus Ponens and falsifies hypotheses backward via Modus Tollens: if physical theory P implies observable prediction Q, and experiment observes !Q, then hypothesis P (or an auxiliary assumption) is strictly falsified.",
        ),
        GroveAxiomCatalog.AxiomSpec(
            "axiom:found-003",
            "FOUND_003 — De Morgan Dualities & Quantifier Negation",
            "foundation.logic",
            "!(A && B) <=> (!A || !B) ; !(forall x P(x)) <=> exists x (!P(x))",
            "Negating a conjunction yields the disjunction of negations, and refuting a universal law ('all x obey P') requires exhibiting only a single counterexample ('there exists an x obeying !P').",
        ),
        GroveAxiomCatalog.AxiomSpec(
            "axiom:found-004",
            "FOUND_004 — Set Extensionality, Union-Intersection Inclusion-Exclusion & Cartesian Product",
            "foundation.logic",
            "|A union B| = |A| + |B| - |A intersect B| ; A x B = {(a, b)}",
            "Two sets are equal iff they contain the exact same elements; finite cardinalities obey inclusion-exclusion, and ordered pairs (a, b) in A x B construct coordinate spaces R^2, R^3, and 4D spacetime R^(1,3).",
        ),
        GroveAxiomCatalog.AxiomSpec(
            "axiom:found-005",
            "FOUND_005 — Principle of Mathematical Induction & Well-Ordering",
            "foundation.logic",
            "(P(0) && forall k (P(k) => P(k + 1))) => forall n in N, P(n)",
            "Because every non-empty subset of natural numbers N has a least element, proving a base case P(0) together with the inductive step P(k) => P(k+1) establishes P(n) across all infinitely many natural numbers.",
        ),

        // TIER II: Arithmetic, Algebra, Exponents, Logarithms & Complex Numbers
        GroveAxiomCatalog.AxiomSpec(
            "axiom:found-006",
            "FOUND_006 — Ordered Complete Real Field Axioms (N subset Z subset Q subset R)",
            "foundation.algebra",
            "a + b = b + a ; a * (b + c) = a*b + a*c ; least_upper_bound(S) in R",
            "Real numbers R form a complete archimedean ordered field under addition (identity 0, inverse -a) and multiplication (identity 1, inverse 1/a for a != 0), where completeness guarantees limits and continuous physical trajectories without gaps.",
        ),
        GroveAxiomCatalog.AxiomSpec(
            "axiom:found-007",
            "FOUND_007 — Integer & Fractional Exponent Laws",
            "foundation.algebra",
            "b^x * b^y = b^(x + y) ; (b^x)^y = b^(x * y) ; b^(-x) = 1 / b^x",
            "Exponentiation maps addition in the exponent domain into multiplication in the scale domain, unifying powers, n-th roots b^(1/n), and reciprocal scaling laws across physics.",
        ),
        GroveAxiomCatalog.AxiomSpec(
            "axiom:found-008",
            "FOUND_008 — Natural Base e, Natural Logarithm ln(x) & Logarithmic Dispersion",
            "foundation.algebra",
            "e = lim_{n->inf} (1 + 1/n)^n ; ln(x * y) = ln(x) + ln(y) ; y = ln(x) <=> x = e^y",
            "Euler's constant e (~2.718281828) is the unique base whose exponential rate of change equals itself; its inverse ln(x) compresses multiplicative orders of magnitude (decibels, pH, entropy S = k_B*ln(W), and natural botanical spacing r(k) = r_0 + c*ln(1 + k/k_0)) into linear intervals.",
        ),
        GroveAxiomCatalog.AxiomSpec(
            "axiom:found-009",
            "FOUND_009 — Quadratic Roots, Discriminant & Fundamental Theorem of Algebra",
            "foundation.algebra",
            "a*x^2 + b*x + c = 0 => x = (-b +- sqrt(b^2 - 4*a*c)) / (2*a)",
            "For any second-degree polynomial (a != 0), discriminant Delta = b^2 - 4ac classifies real distinct (Delta > 0), critically damped repeated (Delta == 0), and oscillatory conjugate complex roots (Delta < 0); over C, every degree-n polynomial has n roots.",
        ),
        GroveAxiomCatalog.AxiomSpec(
            "axiom:found-010",
            "FOUND_010 — Complex Plane, Polar Phasors & Euler's Identity",
            "foundation.algebra",
            "e^(i * theta) = cos(theta) + i * sin(theta) ; e^(i * pi) + 1 = 0",
            "Extending R by i^2 = -1 unifies exponential growth/decay with circular rotation on the complex plane, turning differential wave, AC impedance, and quantum phase equations into algebraic phasors.",
        ),

        // TIER III: Euclidean & Analytic Geometry, Trigonometry & Pi
        GroveAxiomCatalog.AxiomSpec(
            "axiom:found-011",
            "FOUND_011 — Euclidean Triangle Angle-Sum Invariant & Parallel Postulate",
            "foundation.geometry",
            "alpha + beta + gamma = pi rad (180 deg) ; kappa_gaussian == 0",
            "In flat Euclidean space (zero Gaussian curvature), interior angles of every planar triangle sum to pi radians, enabling planar triangulation meshes across arbitrary polygons (n-gon angle sum = (n - 2)*pi).",
        ),
        GroveAxiomCatalog.AxiomSpec(
            "axiom:found-012",
            "FOUND_012 — Pythagorean Theorem & Euclidean Metric Distance",
            "foundation.geometry",
            "a^2 + b^2 = c^2 ; ds^2 = dx^2 + dy^2 + dz^2",
            "Orthogonal Cartesian displacements combine quadratically into rotation-invariant Euclidean length r = sqrt(dx^2 + dy^2 + dz^2), forming the flat-space spatial metric.",
        ),
        GroveAxiomCatalog.AxiomSpec(
            "axiom:found-013",
            "FOUND_013 — Archimedean Constant pi, Circle Measure, Sphere Surface & Volume",
            "foundation.geometry",
            "C = 2 * pi * r ; A_circle = pi * r^2 ; A_sphere = 4 * pi * r^2 ; V_sphere = (4/3) * pi * r^3",
            "Pi (~3.1415926535) is the invariant ratio of circle circumference to diameter in flat space; isotropic 3D point sources spread flux over spherical area 4*pi*r^2, producing the universal 1/r^2 inverse-square law of gravity, electrostatics, light, and sound.",
        ),
        GroveAxiomCatalog.AxiomSpec(
            "axiom:found-014",
            "FOUND_014 — Unit-Circle Trigonometry, Law of Cosines & Law of Sines",
            "foundation.geometry",
            "cos^2(theta) + sin^2(theta) = 1 ; c^2 = a^2 + b^2 - 2*a*b*cos(gamma)",
            "Circular projections (cos(theta), sin(theta)) parameterize periodic motion and generalize Pythagoras to arbitrary oblique triangles via the Law of Cosines and sin(alpha)/a = sin(beta)/b = sin(gamma)/c.",
        ),
        GroveAxiomCatalog.AxiomSpec(
            "axiom:found-015",
            "FOUND_015 — Vector Dot Product, Cross Product & Right-Hand Orthonormal Basis",
            "foundation.geometry",
            "u . v = |u|*|v|*cos(theta) ; |u x v| = |u|*|v|*sin(theta) ; det([R, U, F]) = +1",
            "Scalar dot products measure parallel projection and mechanical work (W = F . dr), while antisymmetric 3D cross products construct perpendicular torque (tau = r x F), angular momentum, magnetic Lorentz force, and SO(3) camera/aircraft frames.",
        ),

        // TIER IV: Limits, Differential, Integral & Vector Calculus
        GroveAxiomCatalog.AxiomSpec(
            "axiom:found-016",
            "FOUND_016 — Limit Definition of the Derivative & Instantaneous Rate of Change",
            "foundation.calculus",
            "df/dt = lim_{dt->0} (f(t + dt) - f(t)) / dt",
            "Differentiation extracts the local tangent slope and instantaneous physical rate of change — transforming position x(t) into velocity v = dx/dt and acceleration a = dv/dt = d^2x/dt^2.",
        ),
        GroveAxiomCatalog.AxiomSpec(
            "axiom:found-017",
            "FOUND_017 — Linearity, Product Rule & Chain Rule of Differentiation",
            "foundation.calculus",
            "d(u * v)/dt = u*(dv/dt) + v*(du/dt) ; df(g(t))/dt = f'(g(t)) * g'(t)",
            "Composite and coupled physical variables differentiate systematically via the Leibniz product rule and chain rule, governing convective material derivatives D/Dt = d/dt + (v . grad) and coordinate transformations.",
        ),
        GroveAxiomCatalog.AxiomSpec(
            "axiom:found-018",
            "FOUND_018 — Fundamental Theorem of Calculus (Newton-Leibniz Duality)",
            "foundation.calculus",
            "d/dx [int_a^x f(t) dt] = f(x) ; int_a^b f'(x) dx = f(b) - f(a)",
            "Accumulating infinitesimal Riemann slices (integration) and measuring local slope (differentiation) are exact inverse operations, linking impulse int F dt to net momentum change and work int F dx to energy change.",
        ),
        GroveAxiomCatalog.AxiomSpec(
            "axiom:found-019",
            "FOUND_019 — Taylor-Maclaurin Power Series & Local Linear/Quadratic Approximation",
            "foundation.calculus",
            "f(x_0 + h) = f(x_0) + f'(x_0)*h + 0.5*f''(x_0)*h^2 + O(h^3)",
            "Smooth functions expand locally into power series around equilibrium x_0: first-order terms yield linearized Jacobian stability, second-order terms explain universal harmonic oscillation near potential minima, and truncation bounds drive adaptive RK/Richardson solvers.",
        ),
        GroveAxiomCatalog.AxiomSpec(
            "axiom:found-020",
            "FOUND_020 — Gauss Divergence Theorem & Kelvin-Stokes Curl Theorem",
            "foundation.calculus",
            "int_V div(F) dV = oint_{dV} (F . n) dA ; int_S (curl(F) . n) dA = oint_{dS} (F . dr)",
            "Integrating local divergence over a 3D volume equals net outward flux across its closed boundary surface, while integrating local curl over an open surface equals boundary circulation — converting integral conservation laws into partial differential field equations.",
        ),

        // TIER V: 7 SI Base Units, Dimensional Homogeneity & Experimental Uncertainty
        GroveAxiomCatalog.AxiomSpec(
            "axiom:found-021",
            "FOUND_021 — The Seven SI Base Units & Defining Fundamental Constants (2019 SI)",
            "foundation.si_units",
            "[L]=m, [M]=kg, [T]=s, [I]=A, [Theta]=K, [N]=mol, [J]=cd",
            "All physical quantities derive from seven orthogonal SI base dimensions anchored to exact invariant constants of nature: hyperfine Cs-133 frequency Delta_nu_Cs, speed of light c = 299792458 m/s, Planck h, elementary charge e, Boltzmann k_B, Avogadro N_A, and luminous efficacy K_cd.",
        ),
        GroveAxiomCatalog.AxiomSpec(
            "axiom:found-022",
            "FOUND_022 — Fourier Principle of Dimensional Homogeneity & Buckingham Pi Theorem",
            "foundation.si_units",
            "dim(LHS) == dim(RHS) ; exp(X), sin(X), ln(X) => dim(X) == 1 ; k_pi = n_vars - r_rank",
            "Every valid physical equation must share identical 7-D SI exponent vectors across all added or equated terms (enforced by Grove's CAB-01 gate), and transcendental arguments must be dimensionless; n variables spanning r dimensions collapse into n - r dimensionless Pi groups (such as Reynolds, Mach, and Prandtl numbers).",
        ),
        GroveAxiomCatalog.AxiomSpec(
            "axiom:found-023",
            "FOUND_023 — First-Order Gaussian Uncertainty Propagation & Standard Error of Mean",
            "foundation.si_units",
            "sigma_f = sqrt(sum_i ((df/dx_i) * sigma_i)^2) ; SE_mean = sigma / sqrt(N)",
            "Independent random measurement uncertainties add in quadrature weighted by partial sensitivities df/dx_i, and averaging N independent trials shrinks random standard error as 1/sqrt(N) without removing systematic bias.",
        ),

        // TIER VI: Classical Kinematics, Newton's 3 Laws, Conservation Laws & Gravitation
        GroveAxiomCatalog.AxiomSpec(
            "axiom:found-024",
            "FOUND_024 — Constant-Acceleration Kinematics & Parabolic Ballistic Trajectory",
            "physics.classical",
            "x(t) = x_0 + v_0*t + 0.5*a*t^2 ; v^2 - v_0^2 = 2 * a * (x - x_0)",
            "Integrating constant acceleration dv/dt = a twice yields linear velocity drift and quadratic displacement; under uniform gravity g = 9.80665 m/s^2 without drag, horizontal motion stays uniform while vertical motion traces a parabola.",
        ),
        GroveAxiomCatalog.AxiomSpec(
            "axiom:found-025",
            "FOUND_025 — Uniform Circular Centripetal Acceleration & Coriolis Rotating-Frame Terms",
            "physics.classical",
            "a_c = v^2 / r = omega^2 * r ; a_rot = a_inert - 2*(omega x v_rel) - omega x (omega x r)",
            "Changing velocity direction at constant speed v around radius r requires inward radial acceleration v^2/r; in a rotating reference frame (omega), moving bodies experience apparent Coriolis (-2*omega x v) and centrifugal accelerations.",
        ),
        GroveAxiomCatalog.AxiomSpec(
            "axiom:found-026",
            "FOUND_026 — Newton's First Law (Inertial Reference Frames & Galilean Relativity)",
            "physics.classical",
            "sum(F) == 0 <=> v = const (dp/dt == 0) in every inertial frame",
            "Inertial frames exist in which an isolated body free of net external force persists at rest or at constant velocity in a straight line; mechanical laws are invariant under Galilean boosts x' = x - u*t at speeds v << c.",
        ),
        GroveAxiomCatalog.AxiomSpec(
            "axiom:found-027",
            "FOUND_027 — Newton's Second Law & Impulse-Momentum Theorem",
            "physics.classical",
            "F_net = dp / dt = m * a (const m) ; J_impulse = int_{t1}^{t2} F_net dt = p_2 - p_1",
            "Net external vector force equals the instantaneous time rate of change of linear momentum p = m*v; integrating force over collision duration Delta_t shows why extending stopping time lowers peak impact force.",
        ),
        GroveAxiomCatalog.AxiomSpec(
            "axiom:found-028",
            "FOUND_028 — Newton's Third Law (Action-Reaction Reciprocity & Linear Momentum Conservation)",
            "physics.classical",
            "F_{A_on_B} = -F_{B_on_A} => d/dt (sum_i p_i) = F_ext_total == 0 => P_total = const",
            "Pairwise internal forces between interacting bodies are equal in magnitude, opposite in direction, and collinear (by spatial translation symmetry / Noether's theorem), guaranteeing exact conservation of total vector momentum in any closed system.",
        ),
        GroveAxiomCatalog.AxiomSpec(
            "axiom:found-029",
            "FOUND_029 — Work-Kinetic Energy Theorem, Conservative Potentials & Mechanical Energy Conservation",
            "physics.classical",
            "W = int F . dr = Delta_K ; K = 0.5*m*v^2 ; F = -grad(U) => E_mech = K + U = const",
            "Line-integrated net force equals change in kinetic energy K = (1/2)mv^2; when forces derive from a time-independent scalar potential U(r) (time-translation symmetry), total mechanical energy K + U is conserved, while non-conservative friction dissipates Delta_E_mech into thermal internal energy.",
        ),
        GroveAxiomCatalog.AxiomSpec(
            "axiom:found-030",
            "FOUND_030 — Coulomb Dry Static/Kinetic Friction & Drag Dissipation",
            "physics.classical",
            "|F_static| <= mu_s * F_N ; F_kinetic = -mu_k * F_N * v_hat ; F_drag = -0.5 * rho * C_d * A * |v| * v",
            "Macroscopic dry contact resists slip up to mu_s*F_N and opposes sliding at mu_k*F_N (usually mu_k < mu_s), while high-Reynolds fluid movement opposes velocity quadratically via dynamic pressure 0.5*rho*v^2.",
        ),
        GroveAxiomCatalog.AxiomSpec(
            "axiom:found-031",
            "FOUND_031 — Rigid-Body Torque, Moment of Inertia & Angular Momentum Conservation",
            "physics.classical",
            "L = r x p = I * omega ; tau_ext = dL / dt == 0 => L = const ; I = I_cm + M * d^2",
            "Rotational inertia I = sum m_i*r_i^2 resists angular acceleration (parallel-axis shifted by M*d^2); under rotational isotropy (zero external torque), angular momentum L is strictly conserved — spinning up an ice skater or collapsing protostar as radius shrinks.",
        ),
        GroveAxiomCatalog.AxiomSpec(
            "axiom:found-032",
            "FOUND_032 — Newton's Law of Universal Gravitation, Escape Speed & Kepler's Three Laws",
            "physics.classical",
            "F_g = -(G * M * m / r^2) * r_hat ; U_g = -G*M*m/r ; T^2 = (4*pi^2 / (G*M)) * a^3 ; v_esc = sqrt(2*G*M/r)",
            "Every mass attracts every other mass along their joining line with G = 6.67430e-11 N*m^2/kg^2; central 1/r^2 gravity produces conic-section orbits (ellipses, parabolas, hyperbolas), equal area swept per unit time (conserved L), and harmonic period scaling T^2 proportional to semi-major axis cubed a^3.",
        ),
        GroveAxiomCatalog.AxiomSpec(
            "axiom:found-033",
            "FOUND_033 — Noether's Continuous Symmetry-Conservation Theorem & Lagrangian Stationary Action",
            "physics.classical",
            "delta S = delta int (T - V) dt = 0 ; d/dt(dL/dq_dot) - dL/dq = 0",
            "Physical trajectories render action S = int L dt stationary; every continuous symmetry of the Lagrangian L = T - V yields an exact conserved current: time shift -> Energy, space shift -> Linear Momentum, rotation -> Angular Momentum, U(1) phase -> Electric Charge.",
        ),

        // TIER VII: Oscillations, Waves, Acoustics & Geometric/Physical Optics
        GroveAxiomCatalog.AxiomSpec(
            "axiom:found-034",
            "FOUND_034 — Hooke's Linear Elasticity & Simple Harmonic Oscillator (SHO)",
            "physics.waves_optics",
            "F = -k * x ; U_el = 0.5 * k * x^2 ; x'' + (k/m)*x = 0 => omega_0 = sqrt(k / m), T = 2*pi/omega_0",
            "Restoring force proportional to displacement produces sinusoidal oscillation whose natural angular frequency omega_0 = sqrt(k/m) (or sqrt(g/L) for a small-angle pendulum) is amplitude-independent (isochronous) and trades potential 0.5*k*x^2 smoothly with kinetic 0.5*m*v^2.",
        ),
        GroveAxiomCatalog.AxiomSpec(
            "axiom:found-035",
            "FOUND_035 — Damped & Driven Harmonic Resonance and Quality Factor Q",
            "physics.waves_optics",
            "x'' + 2*zeta*omega_0*x' + omega_0^2*x = (F_0/m)*cos(omega*t) ; Q = 1 / (2*zeta) = omega_0 / Delta_omega",
            "Viscous damping classifies underdamped oscillatory (zeta < 1), critically damped fastest non-overshoot return (zeta == 1), and overdamped creep (zeta > 1); periodic driving near omega_0 amplifies steady-state amplitude by quality factor Q.",
        ),
        GroveAxiomCatalog.AxiomSpec(
            "axiom:found-036",
            "FOUND_036 — Linear Wave Equation, Superposition, Standing Modes & Beats",
            "physics.waves_optics",
            "d^2u/dt^2 = c^2 * laplacian(u) ; c = f * lambda ; f_n = n * c / (2*L) ; f_beat = |f_1 - f_2|",
            "Linearity permits arbitrary travelling waves f(x - ct) + g(x + ct) to superpose without mutual distortion, forming quantized standing-wave harmonics on bounded strings/cavities and amplitude modulation at beat frequency |f_1 - f_2|.",
        ),
        GroveAxiomCatalog.AxiomSpec(
            "axiom:found-037",
            "FOUND_037 — Acoustic & Relativistic Doppler Frequency Shift",
            "physics.waves_optics",
            "f_obs = f_src * ((c + v_obs) / (c - v_src)) ; f_rel = f_src * sqrt((1 - beta)/(1 + beta))",
            "Relative approaching motion compresses wavefront spacing lambda and raises observed pitch/frequency, whereas recession stretches wavelength into lower acoustic pitch or cosmological optical redshift.",
        ),
        GroveAxiomCatalog.AxiomSpec(
            "axiom:found-038",
            "FOUND_038 — Fermat Least Time, Law of Reflection, Snell's Refraction & Total Internal Reflection",
            "physics.waves_optics",
            "theta_i = theta_r ; n_1 * sin(theta_1) = n_2 * sin(theta_2) ; sin(theta_crit) = n_2 / n_1",
            "Light traverses paths of stationary optical path length int n ds (n = c/v_phase), yielding specular angle equality, Snell's refractive bending across media (water air caustics n ~ 1.333), and lossless total internal reflection above theta_crit when n_1 > n_2.",
        ),
        GroveAxiomCatalog.AxiomSpec(
            "axiom:found-039",
            "FOUND_039 — Gaussian Thin-Lens / Mirror Imaging & Magnification Equation",
            "physics.waves_optics",
            "(1 / d_o) + (1 / d_i) = 1 / f ; M_lat = -d_i / d_o",
            "Paraxial spherical mirrors and thin lenses focus parallel rays to focal length f, mapping object distance d_o to real (d_i > 0, inverted) or virtual (d_i < 0, upright) image distance d_i.",
        ),
        GroveAxiomCatalog.AxiomSpec(
            "axiom:found-040",
            "FOUND_040 — Huygens-Fresnel Wavefronts, Young Double-Slit Interference & Rayleigh Resolution",
            "physics.waves_optics",
            "d * sin(theta_m) = m * lambda ; theta_min = 1.22 * lambda / D_aperture",
            "Coherent wavefronts interfere constructively where path difference equals integer wavelengths m*lambda and destructively at half-integer shifts; finite circular apertures diffract point sources into Airy disks limiting angular resolution to 1.22*lambda/D.",
        ),

        // TIER VIII: Fluid Statics, Buoyancy & Continuum Fluid Mechanics
        GroveAxiomCatalog.AxiomSpec(
            "axiom:found-041",
            "FOUND_041 — Pascal's Isotropic Hydrostatic Pressure & Depth Gradient",
            "physics.fluids",
            "dP / dz = -rho * g ; P(h) = P_0 + rho * g * h ; F_2 / F_1 = A_2 / A_1",
            "In a static fluid at rest, pressure acts isotropically perpendicular to any surface, increases linearly with depth h under gravity, and transmits applied boundary pressure undiminished throughout an enclosed incompressible hydraulic circuit.",
        ),
        GroveAxiomCatalog.AxiomSpec(
            "axiom:found-042",
            "FOUND_042 — Archimedes' Buoyancy Principle & Floating Stability",
            "physics.fluids",
            "F_buoy = rho_fluid * V_displaced * g ; floats <=> rho_body < rho_fluid",
            "Integrating hydrostatic pressure over a submerged or partially immersed hull yields an upward buoyant force exactly equal to the weight of displaced fluid, acting through the center of buoyancy.",
        ),
        GroveAxiomCatalog.AxiomSpec(
            "axiom:found-043",
            "FOUND_043 — Stokes Low-Reynolds Viscous Drag & Terminal Settling Speed",
            "physics.fluids",
            "F_stokes = -6 * pi * mu * r * v (Re << 1) ; v_term = (2 * r^2 * (rho_p - rho_f) * g) / (9 * mu)",
            "At microscopic Reynolds numbers (cloud droplets, mist particles, silt grains), viscous drag scales linearly with radius r and speed v, making cloud micro-droplets settle slowly as r^2 until coalescence triggers raindrop fallout.",
        ),

        // TIER IX: Thermodynamics, Kinetic Theory & Statistical Mechanics
        GroveAxiomCatalog.AxiomSpec(
            "axiom:found-044",
            "FOUND_044 — Zeroth Law of Thermodynamics & Absolute Kelvin Temperature Scale",
            "physics.thermodynamics",
            "(T_A == T_C && T_B == T_C) => T_A == T_B ; T_K = T_C + 273.15 (T_K >= 0)",
            "Thermal equilibrium is an equivalence relation across diathermal walls, defining empirical temperature; absolute thermodynamic temperature T [K] vanishes at the quantum ground-state floor 0 K = -273.15 deg C.",
        ),
        GroveAxiomCatalog.AxiomSpec(
            "axiom:found-045",
            "FOUND_045 — Ideal Gas Equation of State & Dalton's Law of Partial Pressures",
            "physics.thermodynamics",
            "P * V = n * R * T = N * k_B * T ; P_total = sum_i P_i",
            "At low density where intermolecular volume and attraction are small, gas pressure times volume scales directly with molar count n (R = 8.3144626 J/(mol*K)) or molecule count N (k_B = 1.380649e-23 J/K), and non-reacting gas mixtures sum their partial pressures.",
        ),
        GroveAxiomCatalog.AxiomSpec(
            "axiom:found-046",
            "FOUND_046 — Kinetic Theory of Gases, Equipartition of Energy & Maxwell-Boltzmann Speed",
            "physics.thermodynamics",
            "0.5 * m * <v^2> = (3/2) * k_B * T ; E_dof = 0.5 * k_B * T ; v_rms = sqrt(3 * R * T / M_mol)",
            "Macroscopic temperature is the direct measure of microscopic random translational kinetic energy: every quadratic degree of freedom carries (1/2)k_B*T in classical thermal equilibrium (giving C_V = (3/2)R for monatomic and (5/2)R for diatomic gases).",
        ),
        GroveAxiomCatalog.AxiomSpec(
            "axiom:found-047",
            "FOUND_047 — Boltzmann Microscopic Entropy, Third Law & Free-Energy Spontaneity",
            "physics.thermodynamics",
            "S = k_B * ln(Omega) ; lim_{T->0+} S = S_0 (0 for perfect crystal) ; dG = dH - T*dS <= 0",
            "Entropy S counts accessible microscopic quantum states Omega logarithmically, approaches a universal constant as T -> 0 K (Nernst Third Law), and drives spontaneous constant-(T,P) chemical/phase processes toward minimum Gibbs free energy G = H - T*S.",
        ),
        GroveAxiomCatalog.AxiomSpec(
            "axiom:found-048",
            "FOUND_048 — Specific Heat Capacity, Latent Heat of Phase Change & Clausius-Clapeyron",
            "physics.thermodynamics",
            "Q_sens = m * c_p * Delta_T ; Q_lat = m * L_phase ; dP_sat / dT = L_phase / (T * Delta_v)",
            "Sensible heating raises temperature via specific heat c_p, whereas first-order melting and vaporization absorb/release latent heat L_f or L_v isothermally while saturation vapor pressure rises exponentially with T along the Clausius-Clapeyron curve.",
        ),

        // TIER X: Electricity, Magnetism, Circuits & Maxwell's Four Equations
        GroveAxiomCatalog.AxiomSpec(
            "axiom:found-049",
            "FOUND_049 — Charge Quantization, Charge Conservation & Coulomb's Electrostatic Law",
            "physics.electromagnetics",
            "q = n * e ; div(J) + drho_q/dt = 0 ; F_e = (1 / (4*pi*eps_0)) * (q_1 * q_2 / r^2) * r_hat",
            "Electric charge comes in integer multiples of elementary charge e = 1.602176634e-19 C (quarks e/3 confined), is locally conserved everywhere, and exerts central inverse-square attraction/repulsion via electric field E = F/q.",
        ),
        GroveAxiomCatalog.AxiomSpec(
            "axiom:found-050",
            "FOUND_050 — Gauss's Electric & Magnetic Flux Laws (Maxwell Equations I & II)",
            "physics.electromagnetics",
            "div(E) = rho_q / eps_0 ; oint E . dA = Q_enc / eps_0 ; div(B) = 0",
            "Electric field lines originate on positive charges and terminate on negative charges proportionally to enclosed charge Q_enc/eps_0, whereas magnetic field lines always form closed loops with zero magnetic monopoles (div(B) == 0).",
        ),
        GroveAxiomCatalog.AxiomSpec(
            "axiom:found-051",
            "FOUND_051 — Electric Potential Voltage, Capacitance & Electrostatic Field Energy",
            "physics.electromagnetics",
            "E = -grad(V) ; Q = C * V ; U_cap = 0.5 * C * V^2 ; u_EM = 0.5 * (eps_0*E^2 + B^2/mu_0)",
            "Electrostatic potential V [Volts = J/C] measures potential energy per unit charge; separating charge +/-Q across capacitance C stores field energy (1/2)CV^2 distributed throughout space with energy density u_EM.",
        ),
        GroveAxiomCatalog.AxiomSpec(
            "axiom:found-052",
            "FOUND_052 — Ohm's Law, Joule Power Dissipation & Kirchhoff's Loop/Node Circuit Laws",
            "physics.electromagnetics",
            "V = I * R ; P = V * I = I^2 * R ; sum_node I_k = 0 (KCL) ; sum_loop V_k = 0 (KVL)",
            "Charge conservation at any node forces entering currents to equal leaving currents (KCL), and single-valued electrostatic potential forces voltage drops around any dc loop to sum to zero (KVL), while resistive collisions dissipate P = I^2*R as heat.",
        ),
        GroveAxiomCatalog.AxiomSpec(
            "axiom:found-053",
            "FOUND_053 — Lorentz Force, Biot-Savart Magnetic Field & Cyclotron Gyroradius",
            "physics.electromagnetics",
            "F = q * (E + v x B) ; dB = (mu_0 / (4*pi)) * (I * dl x r_hat) / r^2 ; r_g = (m * v_perp) / (|q| * B)",
            "Moving charges generate magnetic fields B (Biot-Savart) and experience velocity-perpendicular magnetic deflection q*(v x B) that does zero mechanical work (|v| constant) while curving charged particles into helical orbits of radius r_g.",
        ),
        GroveAxiomCatalog.AxiomSpec(
            "axiom:found-054",
            "FOUND_054 — Maxwell Electromagnetic Wave Unification, Speed of Light & Poynting Flux",
            "physics.electromagnetics",
            "curl(E) = -dB/dt ; curl(B) = mu_0*J + mu_0*eps_0*(dE/dt) => c = 1 / sqrt(mu_0 * eps_0) ; S = (E x B) / mu_0",
            "Coupling Faraday induction (changing B creates curling E) with Ampere-Maxwell displacement current (changing E creates curling B) predicts transverse vacuum electromagnetic waves (radio, IR, visible light, UV, X-ray, gamma) travelling at c = 1/sqrt(mu_0*eps_0) and carrying momentum S/c^2.",
        ),

        // TIER XI: Special & General Relativity, Quantum Mechanics & Nuclear Physics
        GroveAxiomCatalog.AxiomSpec(
            "axiom:found-055",
            "FOUND_055 — Einstein Special Relativity Postulates, Lorentz Factor, Time Dilation & Length Contraction",
            "physics.modern",
            "ds^2 = -(c*dt)^2 + dx^2 + dy^2 + dz^2 = inv ; gamma = 1 / sqrt(1 - v^2/c^2) ; dt = gamma*dt_0 ; L = L_0/gamma",
            "Physical laws and vacuum light speed c are identical in all inertial frames; preserving spacetime interval ds^2 mixes space and time via Lorentz transformations, dilating moving clocks by gamma and contracting moving lengths along v.",
        ),
        GroveAxiomCatalog.AxiomSpec(
            "axiom:found-056",
            "FOUND_056 — Relativistic Energy-Momentum Invariant & Rest-Mass Equivalence",
            "physics.modern",
            "E_0 = m * c^2 ; p = gamma * m * v ; E^2 = (p * c)^2 + (m * c^2)^2",
            "Rest mass m is concentrated internal energy E_0 = m*c^2; total energy E and relativistic 3-momentum p form a Lorentz 4-vector (E/c, p) that reduces to K ~ (1/2)mv^2 when v << c and E = p*c for massless photons (m == 0).",
        ),
        GroveAxiomCatalog.AxiomSpec(
            "axiom:found-057",
            "FOUND_057 — Equivalence Principle & Einstein General Relativistic Spacetime Curvature",
            "physics.modern",
            "m_grav == m_inertial ; G_{mu_nu} + Lambda * g_{mu_nu} = (8 * pi * G / c^4) * T_{mu_nu}",
            "Local uniform gravitational fields are indistinguishable from accelerated frames: energy-momentum T_{mu_nu} curves 4D spacetime geometry G_{mu_nu}, and freely falling matter and light follow extremal geodesics (requiring +38 us/day relativistic clock correction on GPS satellites).",
        ),
        GroveAxiomCatalog.AxiomSpec(
            "axiom:found-058",
            "FOUND_058 — Planck-Einstein Photon Quantization, Photoelectric Threshold & De Broglie Matter Waves",
            "physics.modern",
            "E_photon = h * f = hbar * omega ; K_max = h*f - Phi_work ; lambda_dB = h / p",
            "Electromagnetic radiation exchanges energy in discrete quanta h*f (h = 6.62607015e-34 J*s), explaining blackbody spectra and photoelectric electron ejection; conversely, every particle of momentum p exhibits wave interference at de Broglie wavelength h/p.",
        ),
        GroveAxiomCatalog.AxiomSpec(
            "axiom:found-059",
            "FOUND_059 — Heisenberg Canonical Uncertainty, Born Probability & Schrödinger Wave Mechanics",
            "physics.modern",
            "Delta_x * Delta_p >= hbar / 2 ; i * hbar * d(psi)/dt = H_op * psi ; P(x) = |psi(x, t)|^2",
            "Non-commuting observables ([x, p] = i*hbar) obey fundamental Fourier wave-packet uncertainty Delta_x*Delta_p >= hbar/2; quantum states evolve unitarily under the Hamiltonian H_op while |psi|^2 gives measurement probability density.",
        ),
        GroveAxiomCatalog.AxiomSpec(
            "axiom:found-060",
            "FOUND_060 — Pauli Exclusion Principle, Atomic Quantum Numbers & Exponential Nuclear Decay",
            "physics.modern",
            "psi(1, 2) = -psi(2, 1) (fermions) ; (n, l, m_l, m_s) unique ; N(t) = N_0 * exp(-lambda * t), t_half = ln(2)/lambda",
            "Antisymmetric half-integer-spin fermions (electrons, protons, neutrons) cannot share identical quantum states (n, l, m_l, m_s), building the entire Periodic Table shell structure; unstable nuclei decay memorylessly with half-life ln(2)/lambda via strong, weak, and EM interactions.",
        ),

        // TIER XII: Atomic Chemistry, Earth Systems & Cellular/Ecological Biology
        GroveAxiomCatalog.AxiomSpec(
            "axiom:found-061",
            "FOUND_061 — Lavoisier Atomic Stoichiometry, Chemical Equilibrium & Acid-Base pH",
            "science.chemistry",
            "K_eq = prod([P]^nu_p) / prod([R]^nu_r) = exp(-Delta_G0 / (R*T)) ; pH = -log10([H+])",
            "Chemical reactions rearrange valence electrons without creating or destroying atomic nuclei; dynamic equilibrium balances forward and reverse rates at K_eq set by standard Gibbs energy Delta_G0, while logarithmic pH tracks aqueous proton activity across 14 orders of magnitude.",
        ),
        GroveAxiomCatalog.AxiomSpec(
            "axiom:found-062",
            "FOUND_062 — Photosynthesis, Aerobic Respiration & Global Carbon-Oxygen Coupling",
            "science.biology",
            "6 CO2 + 6 H2O + h*nu_PAR <-> C6H12O6 + 6 O2 (Delta_G0 = +-2870 kJ/mol)",
            "Chloroplast photosystems capture 400-700 nm solar photons to split water, release O2, and fix atmospheric CO2 into carbohydrate chemical energy, which mitochondrial cellular respiration oxidizes back into ATP, H2O, and CO2 across food webs.",
        ),
        GroveAxiomCatalog.AxiomSpec(
            "axiom:found-063",
            "FOUND_063 — Molecular Central Dogma (DNA -> RNA -> Protein), Mendelian Inheritance & Natural Selection",
            "science.biology",
            "DNA --(pol)--> mRNA --(ribosome_3nt_codon)--> Polypeptide ; d(p_allele)/dt = f(heritability, selection_s)",
            "Complementary double-helical DNA base-pairing (A-T, G-C) replicates genetic information with high fidelity, transcribes into RNA, and translates via 64 triplet codons into 20 amino acids; heritable variation coupled with differential survival drives adaptive evolution.",
        ),
        GroveAxiomCatalog.AxiomSpec(
            "axiom:found-064",
            "FOUND_064 — Ecological Trophic Mass-Energy Pyramid, Logistic Carrying Capacity & Homeostasis",
            "science.ecology",
            "dN/dt = r * N * (1 - N / K_cap) ; eta_trophic ~ 10% (2nd Law heat loss) ; dm_cycle / dt == 0",
            "Populations grow exponentially at low density and saturate smoothly toward carrying capacity K_cap; while ~90% of free energy dissipates as metabolic heat at each trophic step (plants -> herbivores -> predators -> decomposers), elemental C, H, O, N, P mass recycles strictly.",
        ),
        GroveAxiomCatalog.AxiomSpec(
            "axiom:found-065",
            "FOUND_065 — Julian Date, Greenwich Mean Sidereal Time & Local Hour Angle",
            "physics.astronomy",
            "JD = epochMs/86400000 + 2440587.5 ; theta_LST = mod(theta_GMST(T) + lambda_E, 360 deg) ; H = theta_LST - alpha",
            "Continuous Julian Date eliminates calendar discontinuities for ephemeris math; rotating the Earth eastward by Local Mean Sidereal Time aligns the celestial equatorial frame with the observer's local meridian.",
        ),
        GroveAxiomCatalog.AxiomSpec(
            "axiom:found-066",
            "FOUND_066 — Kepler's Equation & Elliptical Orbital Position",
            "physics.astronomy",
            "M = E - e * sin(E) ; r = a * (1 - e * cos(E)) ; tan(nu / 2) = sqrt((1 + e)/(1 - e)) * tan(E / 2)",
            "Newton-Raphson iteration solves Kepler's transcendental equation relating uniform mean anomaly M to eccentric anomaly E, yielding true heliocentric or geocentric range r and true anomaly nu along any bound ellipse.",
        ),
        GroveAxiomCatalog.AxiomSpec(
            "axiom:found-067",
            "FOUND_067 — IAU Axial Precession, Topocentric Parallax & Atmospheric Refraction",
            "physics.astronomy",
            "r_date = P_IAU76(T) * r_J2000 ; delta_p ~ asin((R_E/r)*cos(h)) ; R_bennett = cot(h + 7.31/(h + 4.4)) arcmin",
            "Combining J2000 equatorial precession with lunar topocentric parallax (~1 deg max) and Bennett's horizon refraction curve aligns star catalogs, planets, Sun, and Moon precisely with an observer's true horizon.",
        ),
        GroveAxiomCatalog.AxiomSpec(
            "axiom:found-068",
            "FOUND_068 — Pogson Magnitude Scale & Ballesteros B-V Stellar Blackbody Color",
            "physics.optics",
            "m1 - m2 = -2.5 * log10(F1 / F2) ; T_eff = 4600 * (1/(0.92*BV + 1.7) + 1/(0.92*BV + 0.62)) K",
            "Every 5 visual magnitudes correspond to a 100x flux ratio on the logarithmic Pogson scale, while a star's B-V color index maps physically to its Planck effective photospheric temperature and chromaticity.",
        ),
        GroveAxiomCatalog.AxiomSpec(
            "axiom:found-069",
            "FOUND_069 — Atmospheric Entry Declination Corridor (Skip-Off vs Burn-Up)",
            "physics.aerodynamics",
            "gamma_safe in [-8.0 deg, -3.0 deg] ; L/D balances buoyancy vs ballistic plunge",
            "Too shallow an entry flight-path angle lets aerodynamic lift bounce a spacecraft back into orbit (skip-off), whereas too steep a plunge spikes deceleration and stagnation heat flux beyond thermal protection limits.",
        ),
        GroveAxiomCatalog.AxiomSpec(
            "axiom:found-070",
            "FOUND_070 — Chapman / Sutton-Graves Hypersonic Stagnation Heating",
            "physics.thermodynamics",
            "q_dot = k * sqrt(rho / R_nose) * V^3 ; T_TPS ~ (q_dot / (epsilon * sigma_SB))^(1/4)",
            "Stagnation-point convective heat flux scales linearly with the square root of atmospheric density rho and cubically with entry velocity V, peaking strongly in the 75–55 km mesospheric plasma envelope before tapering below 24 km.",
        ),
        GroveAxiomCatalog.AxiomSpec(
            "axiom:found-071",
            "FOUND_071 — Pinhole Perspective Projection & View-Cone Frustum Culling",
            "comp.graphics",
            "sx = cx + (X_cam / Z_cam) * f ; sy = cy - (Y_cam / Z_cam) * f ; |X_cam| <= Z_cam * tan(fovX/2) + r",
            "Sharing one exact orthonormal camera basis across terrain, fauna, and sky guarantees world-locked parallax; conservative sphere-vs-cone frustum testing skips occluded or behind-camera work with zero heap allocations.",
        ),
        GroveAxiomCatalog.AxiomSpec(
            "axiom:found-072",
            "FOUND_072 — Painter's Depth Order, Hardware Z-Buffer & Bilinear Equirectangular Sampling",
            "comp.graphics",
            "C_bil = lerp(lerp(p00,p10,tx), lerp(p01,p11,tx), ty) ; z_clip = (A*z + B) / (-z)",
            "Both software painter's depth-sorting and hardware Z-buffering resolve visibility cleanly from camera depth; bilinear interpolation across equirectangular celestial maps eliminates aliasing across the RA=0/360 seam.",
        ),
    )

    internal data class EncyclopediaLocusSpec(
        val nodeId: Long,
        val locusPath: String,
        val shortRef: String,
        val nodeKind: String,
        val seqOrder: Int,
        val alphaPrefix: String,
        val bodyText: String,
        val dependsOnNodeId: Long? = null,
        val figureCaption: String? = null,
        val figureSvg: String? = null,
    )

    internal data class EncyclopediaWorkSpec(
        val workId: String,
        val domainCode: String,
        val formCode: String,
        val canonicalTitle: String,
        val author: String,
        val eraYear: Int,
        val loci: List<EncyclopediaLocusSpec>,
    )

    internal val ENCYCLOPEDIA_VOLUMES: List<EncyclopediaWorkSpec> = listOf(
        // VOLUME 1: Foundations of Logic, Proof, Sets & Number Systems
        EncyclopediaWorkSpec(
            workId = "grove.encyc.01.logic_math",
            domainCode = "LOGIC",
            formCode = "AXIOMATIC",
            canonicalTitle = "Grove Encyclopedia Vol. I — Foundations of Logic, Sets, Algebra & Transcendentals",
            author = "Senvia Grove Sovereign Academy",
            eraYear = 2026,
            loci = listOf(
                EncyclopediaLocusSpec(
                    90101L, "grove.encyc.01.logic.1", "Vol.I §1 Logic & Deduction", "AXIOM", 1, "LO",
                    "§1. Propositional Logic & Scientific Falsifiability — Before measuring space, time, or force, inquiry begins with truth-functional propositions. The Law of Identity (A <=> A), Non-Contradiction (!(A && !A)), and Excluded Middle (A || !A) anchor unambiguous deduction. Modus Ponens ((P => Q) && P => Q) derives predictions from hypotheses, while Modus Tollens ((P => Q) && !Q => !P) underpins the experimental scientific method: one reproducible counter-observation !Q falsifies an unrestricted universal claim P.",
                ),
                EncyclopediaLocusSpec(
                    90102L, "grove.encyc.01.logic.2", "Vol.I §2 Sets & Induction", "AXIOM", 2, "SE",
                    "§2. Set Theory, Functions & Mathematical Induction — Sets collect distinct elements under extensionality; Cartesian products A x B construct ordered coordinate tuples (x, y, z, t), and functions f: A -> B assign each input a unique output. Over the natural numbers N = {0, 1, 2, ...}, Mathematical Induction proves infinite families of theorems from two finite steps: (1) Base case P(0), and (2) Inductive implication forall k, P(k) => P(k + 1).",
                    dependsOnNodeId = 90101L,
                ),
                EncyclopediaLocusSpec(
                    90103L, "grove.encyc.01.logic.3", "Vol.I §3 Real & Complex Fields", "ARTICLE", 3, "RE",
                    "§3. Number Hierarchy (N -> Z -> Q -> R -> C) — Closing natural numbers under subtraction yields integers Z; closing under division by non-zero integers yields rationals Q; completing Cauchy limits/least-upper-bounds fills irrational gaps (sqrt(2), pi, e) to form the continuous real line R. Adjoining the imaginary unit i^2 = -1 yields the algebraically closed complex plane C, where Euler's formula e^(i*theta) = cos(theta) + i*sin(theta) unifies rotation, oscillation, and exponential growth.",
                    dependsOnNodeId = 90102L,
                ),
                EncyclopediaLocusSpec(
                    90104L, "grove.encyc.01.logic.4", "Vol.I §4 Exponents & Logarithms", "ARTICLE", 4, "LN",
                    "§4. Exponential Scaling & Natural Logarithms — Whereas linear processes add a fixed step per unit input, self-proportional processes (df/dx = k*f) scale multiplicatively as f(x) = f_0 * e^(k*x), where e = lim_{n->inf}(1 + 1/n)^n ~ 2.718281828. The natural logarithm ln(x) inverts e^x and maps multiplication into addition: ln(a*b) = ln(a) + ln(b) and ln(a^p) = p*ln(a). Nature uses logarithmic spacing across decibel loudness, Richter magnitudes, Boltzmann entropy S = k_B*ln(Omega), and logarithmic canopy dispersion.",
                    dependsOnNodeId = 90103L,
                ),
                EncyclopediaLocusSpec(
                    90105L, "grove.encyc.01.logic.5", "Vol.I §5 Linear Algebra & Matrices", "ARTICLE", 5, "MA",
                    "§5. Vector Spaces, Matrices & Eigenvalues — Physical states with multiple degrees of freedom live in linear vector spaces closed under addition and scalar scaling. Linear operators A*x = lambda*x possess eigenvectors x and eigenvalues lambda that reveal principal inertia axes of rotating bodies, normal vibration modes of molecules and bridges, Markov steady states, and observable quantum spectra.",
                    dependsOnNodeId = 90103L,
                ),
                EncyclopediaLocusSpec(
                    90106L, "grove.encyc.01.logic.6", "Vol.I §6 Probability & Bayes' Rule", "ARTICLE", 6, "PR",
                    "§6. Kolmogorov Probability, Expectation & Bayesian Updating — Non-negative event probabilities over sample space Omega satisfy P(Omega) = 1 and countable additivity over disjoint events. Conditional inference obeys Bayes' Theorem P(H | E) = P(E | H) * P(H) / P(E), updating prior belief P(H) proportionally to likelihood P(E | H) as sensor or experimental evidence E arrives.",
                    dependsOnNodeId = 90102L,
                ),
                EncyclopediaLocusSpec(
                    90107L, "grove.encyc.01.logic.7", "Vol.I §7 Geometry, Trig & Pi", "PROPOSITION", 7, "PI",
                    "§7. Euclidean Metric, Triangulation & Archimedean Pi — Flat 3D space obeys the Pythagorean metric ds^2 = dx^2 + dy^2 + dz^2 and interior triangle angle sum alpha + beta + gamma = pi. Circle circumference 2*pi*r, disk area pi*r^2, spherical surface 4*pi*r^2, and spherical volume (4/3)*pi*r^3 govern geometric flux spreading and isotropic inverse-square fields.",
                    dependsOnNodeId = 90103L,
                    figureCaption = "Unit Circle (cos theta, sin theta), Pythagorean Right Triangle & Radian Arc s = r * theta",
                    figureSvg = "<svg viewBox='0 0 240 160' xmlns='http://www.w3.org/2000/svg'><circle cx='90' cy='80' r='58' fill='none' stroke='#38F8FF' stroke-width='2'/><line x1='20' y1='80' x2='210' y2='80' stroke='#64748B' stroke-width='1'/><line x1='90' y1='14' x2='90' y2='146' stroke='#64748B' stroke-width='1'/><polygon points='90,80 136,80 136,45' fill='#174952' fill-opacity='0.55' stroke='#FACC15' stroke-width='2'/><text x='104' y='94' fill='#E2F8FA' font-size='10'>cos θ</text><text x='141' y='66' fill='#FACC15' font-size='10'>sin θ</text><text x='100' y='58' fill='#38F8FF' font-size='10'>r = 1</text></svg>",
                ),
                EncyclopediaLocusSpec(
                    90108L, "grove.encyc.01.logic.8", "Vol.I §8 Differential & Integral Calculus", "THEOREM", 8, "CA",
                    "§8. Calculus of Change & Accumulation — The derivative f'(x) = lim_{h->0}[f(x+h)-f(x)]/h captures local instantaneous rate of change, while the definite Riemann integral int_a^b f(x) dx accumulates continuous density or force across space and time. The Fundamental Theorem of Calculus int_a^b f'(x) dx = f(b) - f(a) and its 3D generalizations (Gradient, Gauss Divergence, Kelvin-Stokes Curl) form the native language of continuum physics.",
                    dependsOnNodeId = 90107L,
                ),
            ),
        ),

        // VOLUME 2: Measurement, SI Units & Classical Mechanics
        EncyclopediaWorkSpec(
            workId = "grove.encyc.02.classical_mechanics",
            domainCode = "MECH",
            formCode = "TREATISE",
            canonicalTitle = "Grove Encyclopedia Vol. II — SI Units, Kinematics, Newtonian Mechanics & Gravitation",
            author = "Senvia Grove Sovereign Academy",
            eraYear = 2026,
            loci = listOf(
                EncyclopediaLocusSpec(
                    90201L, "grove.encyc.02.mech.1", "Vol.II §1 SI Base Units & Dimensions", "AXIOM", 1, "SI",
                    "§1. The Seven SI Base Dimensions & Dimensional Homogeneity — Every physical observable decomposes into [L]^a [M]^b [T]^c [I]^d [Theta]^e [N]^f [J]^g (meter, kilogram, second, ampere, kelvin, mole, candela). By Fourier's homogeneity axiom, only quantities with identical 7-D dimensional vectors may be equated or summed: force is [M^1 L^1 T^-2] (Newton), energy is [M^1 L^2 T^-2] (Joule), power is [M^1 L^2 T^-3] (Watt), and pressure is [M^1 L^-1 T^-2] (Pascal).",
                    dependsOnNodeId = 90108L,
                ),
                EncyclopediaLocusSpec(
                    90202L, "grove.encyc.02.mech.2", "Vol.II §2 Vectors & 3D Kinematics", "ARTICLE", 2, "KI",
                    "§2. Position, Velocity, Acceleration & Ballistics — Given trajectory r(t) = (x(t), y(t), z(t)), velocity v = dr/dt is tangent to the path and acceleration a = dv/dt decomposes into tangential speed change dv/dt * t_hat plus normal centripetal turning (v^2 / R_curv) * n_hat. Under constant acceleration a, r(t) = r_0 + v_0*t + 0.5*a*t^2 and v^2 - v_0^2 = 2*a.(r - r_0).",
                    dependsOnNodeId = 90201L,
                ),
                EncyclopediaLocusSpec(
                    90203L, "grove.encyc.02.mech.3", "Vol.II §3 Newton's Three Laws", "AXIOM", 3, "NE",
                    "§3. Newton's Laws of Motion & Free-Body Analysis — (I) Inertia: In an inertial frame, a body with zero net external force keeps constant velocity. (II) Dynamics: F_net = dp/dt = m*a (for constant mass m). (III) Reciprocity: When body A exerts force F_AB on body B, body B simultaneously exerts F_BA = -F_AB on body A along their interaction line.",
                    dependsOnNodeId = 90202L,
                    figureCaption = "Inclined-Plane Free-Body Vector Resolution: Gravity m*g, Normal Support N, and Friction f",
                    figureSvg = "<svg viewBox='0 0 240 150' xmlns='http://www.w3.org/2000/svg'><polygon points='25,130 210,130 210,55' fill='#0F2930' stroke='#38F8FF' stroke-width='2'/><rect x='105' y='72' width='36' height='24' transform='rotate(-22 123 84)' fill='#1E4E58' stroke='#FACC15' stroke-width='2'/><line x1='123' y1='84' x2='123' y2='136' stroke='#EF4444' stroke-width='2'/><line x1='123' y1='84' x2='103' y2='36' stroke='#4ADE80' stroke-width='2'/><text x='128' y='125' fill='#FCA5A5' font-size='10'>mg</text><text x='86' y='34' fill='#86EFAC' font-size='10'>N</text></svg>",
                ),
                EncyclopediaLocusSpec(
                    90204L, "grove.encyc.02.mech.4", "Vol.II §4 Work, Energy & Power", "THEOREM", 4, "EN",
                    "§4. Work, Kinetic Energy & Conservative Potential Landscapes — Mechanical work W = int F . dr transfers energy into translational kinetic energy K = (1/2)mv^2. When force derives from a path-independent potential F = -grad(U) (such as near-Earth gravity U = m*g*z or elastic spring U = (1/2)k*x^2), total mechanical energy E = K + U remains strictly invariant, while power P = dW/dt = F . v measures instantaneous energy transfer rate.",
                    dependsOnNodeId = 90203L,
                ),
                EncyclopediaLocusSpec(
                    90205L, "grove.encyc.02.mech.5", "Vol.II §5 Momentum & Collisions", "THEOREM", 5, "MO",
                    "§5. Impulse, Center of Mass & Elastic vs. Inelastic Collisions — Because internal action-reaction pairs cancel pairwise, an isolated N-body system conserves total vector momentum P = sum m_i*v_i = M_tot*v_cm regardless of collision complexity. Elastic collisions conserve both P and total kinetic energy K; perfectly inelastic collisions conserve P while locking bodies together at v_cm and converting maximum relative kinetic energy into heat/deformation.",
                    dependsOnNodeId = 90203L,
                ),
                EncyclopediaLocusSpec(
                    90206L, "grove.encyc.02.mech.6", "Vol.II §6 Rotation, Torque & Gyroscopes", "THEOREM", 6, "RO",
                    "§6. Rigid-Body Rotation, Moment of Inertia & Gyroscopic Precession — Angular velocity omega, moment of inertia I = int r_perp^2 dm, rotational kinetic energy K_rot = (1/2)I*omega^2, and torque tau = r x F = dL/dt mirror linear dynamics. Because L is a 3D pseudovector, applying torque perpendicular to a spinning rotor precesses its spin axis at Omega_prec = tau / L — stabilizing gyroscopic compass gimbals, bicycles, and planetary obliquity.",
                    dependsOnNodeId = 90205L,
                ),
                EncyclopediaLocusSpec(
                    90207L, "grove.encyc.02.mech.7", "Vol.II §7 Gravitation & Orbital Mechanics", "THEOREM", 7, "GR",
                    "§7. Universal Gravitation, Kepler's Laws & Vis-Viva Orbital Energy — Newton's inverse-square law F = -G*M*m/r^2 r_hat explains both terrestrial free fall g = G*M_earth/R_earth^2 and celestial mechanics. Bound elliptical orbits obey the vis-viva equation v^2 = G*M*(2/r - 1/a), sweep equal areas in equal times (L/(2m) = const), and satisfy T^2 = (4*pi^2/(G*M))*a^3.",
                    dependsOnNodeId = 90206L,
                ),
                EncyclopediaLocusSpec(
                    90208L, "grove.encyc.02.mech.8", "Vol.II §8 Lagrangian, Hamiltonian & Noether", "THEOREM", 8, "LA",
                    "§8. Analytical Mechanics: Hamilton's Principle & Noether Symmetries — Expressing mechanics via generalized coordinates q_k and Lagrangian L(q, q_dot, t) = T - V eliminates constraint forces automatically via d/dt(dL/dq_dot_k) - dL/dq_k = 0. Legendre transformation to phase space (q_k, p_k) with Hamiltonian H = sum p_k*q_dot_k - L reveals symplectic Liouville phase-volume conservation and bridges directly to quantum commutators.",
                    dependsOnNodeId = 90204L,
                ),
            ),
        ),

        // VOLUME 3: Continuum Mechanics, Fluid Dynamics, Waves & Optics
        EncyclopediaWorkSpec(
            workId = "grove.encyc.03.fluids_waves_optics",
            domainCode = "NAT_PHIL",
            formCode = "TREATISE",
            canonicalTitle = "Grove Encyclopedia Vol. III — Elasticity, Fluid Dynamics, Acoustics & Physical Optics",
            author = "Senvia Grove Sovereign Academy",
            eraYear = 2026,
            loci = listOf(
                EncyclopediaLocusSpec(
                    90301L, "grove.encyc.03.fwo.1", "Vol.III §1 Stress, Strain & Elasticity", "ARTICLE", 1, "EL",
                    "§1. Continuum Stress, Strain & Young/Shear/Bulk Moduli — Deformable solids respond to tensile stress sigma = F/A with fractional strain eps = Delta_L/L governed in the elastic regime by Young's modulus E = sigma/eps, Poisson lateral contraction nu, shear modulus G = E/(2*(1+nu)), and bulk modulus K = -V*(dP/dV), setting longitudinal and shear elastic wave speeds.",
                    dependsOnNodeId = 90204L,
                ),
                EncyclopediaLocusSpec(
                    90302L, "grove.encyc.03.fwo.2", "Vol.III §2 Hydrostatics, Buoyancy & Capillarity", "ARTICLE", 2, "HY",
                    "§2. Hydrostatics, Archimedes Buoyancy & Surface Tension — Static fluids support zero shear stress, so pressure rises with depth as P = P_0 + rho*g*h (Pascal) and buoys immersed bodies by displaced fluid weight rho_f*V*g (Archimedes). At air-water interfaces, cohesive hydrogen bonding creates surface tension gamma (~0.0728 N/m at 20 C), curving menisci and spherical dew drops via Young-Laplace Delta_P = 2*gamma/R.",
                    dependsOnNodeId = 90203L,
                ),
                EncyclopediaLocusSpec(
                    90303L, "grove.encyc.03.fwo.3", "Vol.III §3 Continuity, Bernoulli & Navier-Stokes", "THEOREM", 3, "NS",
                    "§3. Fluid Conservation, Bernoulli Streamlines & Navier-Stokes — Mass conservation drho/dt + div(rho*v) = 0 forces incompressible flow to accelerate through narrow nozzles (A_1*v_1 = A_2*v_2), dropping static pressure per Bernoulli P + 0.5*rho*v^2 + rho*g*z = const. Adding Newtonian viscous stress yields the Navier-Stokes equation rho*(dv/dt + (v.grad)v) = -grad(P) + mu*laplacian(v) + f_body, characterized by Reynolds number Re = rho*V*L/mu.",
                    dependsOnNodeId = 90302L,
                ),
                EncyclopediaLocusSpec(
                    90304L, "grove.encyc.03.fwo.4", "Vol.III §4 Aerodynamic Lift, Drag & Mach Regimes", "ARTICLE", 4, "AE",
                    "§4. Airfoil Circulation, Induced Vortex Drag & Compressible Flight — Cambered or pitched wings at angle of attack alpha establish Kutta trailing-edge circulation Gamma, generating lift L = 0.5*rho*V^2*S*C_L alongside skin-friction profile drag and finite-span wingtip-vortex induced drag C_Di = C_L^2/(pi*e*AR). As Mach number M = V/c approaches 1, shock-wave compressibility drag rises sharply.",
                    dependsOnNodeId = 90303L,
                ),
                EncyclopediaLocusSpec(
                    90305L, "grove.encyc.03.fwo.5", "Vol.III §5 Harmonic Oscillators & Coupled Modes", "ARTICLE", 5, "SH",
                    "§5. Simple, Damped & Driven Harmonic Oscillators — Near any stable potential minimum V'(x_0) = 0, Taylor expansion V(x) ~ V_0 + 0.5*k*(x-x_0)^2 reduces small motions to x'' + 2*zeta*omega_0*x' + omega_0^2*x = F(t)/m. Coupled oscillator lattices diagonalize into collective normal modes — the foundation of crystal phonons, polyphonic musical instruments, and field quantization.",
                    dependsOnNodeId = 90204L,
                ),
                EncyclopediaLocusSpec(
                    90306L, "grove.encyc.03.fwo.6", "Vol.III §6 Acoustic Waves, Decibels & Harmonics", "ARTICLE", 6, "AC",
                    "§6. Longitudinal Sound Waves, Decibel Scale & Musical Intervals — Adiabatic pressure perturbations propagate through air at c = sqrt(gamma*R_spec*T) (~343 m/s at 20 C), carrying intensity I = p_rms^2 / (rho*c) measured logarithmically as L_dB = 10*log10(I / 1e-12 W/m^2). Consonant harmonic overtones f_n = n*f_0 (octave 2:1, perfect fifth 3:2, fourth 4:3) structure both speech formants and musical acoustics.",
                    dependsOnNodeId = 90305L,
                ),
                EncyclopediaLocusSpec(
                    90307L, "grove.encyc.03.fwo.7", "Vol.III §7 Geometric Optics: Reflection, Refraction & Lenses", "ARTICLE", 7, "OP",
                    "§7. Fermat's Principle, Snell Refraction, Dispersion & Imaging — In the short-wavelength ray limit, light obeys theta_i = theta_r at mirrors and n_1*sin(theta_1) = n_2*sin(theta_2) across dielectric boundaries. Wavelength-dependent refractive index n(lambda) disperses white sunlight into prismatic and 42-deg raindrop rainbow spectra, while curved lenses focus wavefronts via 1/d_o + 1/d_i = 1/f.",
                    dependsOnNodeId = 90305L,
                ),
                EncyclopediaLocusSpec(
                    90308L, "grove.encyc.03.fwo.8", "Vol.III §8 Wave Optics: Interference, Diffraction & Polarization", "ARTICLE", 8, "WO",
                    "§8. Interference, Diffraction, Rayleigh/Mie Scattering & Polarization — Transverse electromagnetic waves exhibit linear/circular polarization (Brewster reflection angle tan(theta_B) = n_2/n_1), thin-film & double-slit phase interference, and aperture diffraction. Sub-wavelength atmospheric molecules scatter short blue light as lambda^(-4) (Rayleigh blue sky & crimson sunset), whereas micron-scale cloud droplets scatter all visible wavelengths nearly equally (Mie white/silver cloud tops).",
                    dependsOnNodeId = 90307L,
                ),
            ),
        ),

        // VOLUME 4: Thermodynamics & Statistical Mechanics
        EncyclopediaWorkSpec(
            workId = "grove.encyc.04.thermodynamics",
            domainCode = "NAT_PHIL",
            formCode = "TREATISE",
            canonicalTitle = "Grove Encyclopedia Vol. IV — Thermodynamics, Kinetic Theory & Statistical Mechanics",
            author = "Senvia Grove Sovereign Academy",
            eraYear = 2026,
            loci = listOf(
                EncyclopediaLocusSpec(
                    90401L, "grove.encyc.04.thermo.1", "Vol.IV §1 Temperature & Zeroth Law", "AXIOM", 1, "ZE",
                    "§1. Thermal Equilibrium, Zeroth Law & Thermometry — When systems exchange energy across a diathermal boundary without macroscopic work until all observables cease drifting, they reach thermal equilibrium. Transitivity of equilibrium (Zeroth Law) defines temperature T, calibrated on the absolute Kelvin scale where triple-point water sits near 273.16 K and absolute zero 0 K bounds thermal motion.",
                    dependsOnNodeId = 90201L,
                ),
                EncyclopediaLocusSpec(
                    90402L, "grove.encyc.04.thermo.2", "Vol.IV §2 Ideal/Real Gases & Equipartition", "ARTICLE", 2, "IG",
                    "§2. Ideal Gas Law, Kinetic Theory & Van der Waals Corrections — Elastic wall collisions of N molecules in volume V exert pressure P = (N/(3V))*m*<v^2>, identifying P*V = N*k_B*T = n*R*T with (1/2)m<v^2> = (3/2)k_B*T. At high pressure or near condensation, finite molecular core volume b and attractive cohesion a modify the equation of state to (P + a*(n/V)^2)*(V - n*b) = n*R*T.",
                    dependsOnNodeId = 90401L,
                ),
                EncyclopediaLocusSpec(
                    90403L, "grove.encyc.04.thermo.3", "Vol.IV §3 First Law: Internal Energy & Enthalpy", "AXIOM", 3, "FL",
                    "§3. The First Law: Conservation of Thermal & Mechanical Energy — Internal energy U is an exact state function summing microscopic kinetic and potential energies, while heat delta_Q and boundary/shaft work delta_W (P*dV) are path-dependent transfers satisfying dU = delta_Q - delta_W. At constant pressure or in open flowing control volumes, enthalpy H = U + P*V tracks total thermal + flow work head.",
                    dependsOnNodeId = 90402L,
                ),
                EncyclopediaLocusSpec(
                    90404L, "grove.encyc.04.thermo.4", "Vol.IV §4 Second Law, Carnot Cycles & Entropy", "AXIOM", 4, "SL",
                    "§4. The Second Law, Heat Engines & Clausius/Boltzmann Entropy — Heat never flows spontaneously from a colder body to a hotter body without external work (Clausius), nor can a cyclic engine convert heat from a single reservoir completely into work (Kelvin-Planck). Reversible Carnot cycles set the universal efficiency ceiling eta_Carnot = 1 - T_C/T_H, and entropy dS >= delta_Q/T (S = k_B*ln(Omega)) defines the thermodynamic arrow of time.",
                    dependsOnNodeId = 90403L,
                ),
                EncyclopediaLocusSpec(
                    90405L, "grove.encyc.04.thermo.5", "Vol.IV §5 Third Law & Thermodynamic Potentials", "AXIOM", 5, "TL",
                    "§5. Third Law & Helmholtz/Gibbs Free Energy Potentials — As T -> 0 K, entropy changes of isothermal reactions vanish and perfect crystals approach S = 0 (unattainability of 0 K in finite steps). Legendre transforms yield Helmholtz free energy F = U - T*S (maximum work at constant T, V) and Gibbs free energy G = H - T*S (chemical and phase equilibrium criterion dG = 0 at constant T, P).",
                    dependsOnNodeId = 90404L,
                ),
                EncyclopediaLocusSpec(
                    90406L, "grove.encyc.04.thermo.6", "Vol.IV §6 Phase Transitions, Dew & Psychrometrics", "ARTICLE", 6, "PH",
                    "§6. Phase Diagrams, Triple/Critical Points & Moist-Air Psychrometrics — Coexisting solid, liquid, and vapor phases equalize chemical potential mu(T, P) along Clausius-Clapeyron coexistence curves meeting at a unique triple point and terminating (liquid-gas) at a critical point. In Earth's atmosphere, moist-air enthalpy c_p*T + L_v*q stays conserved during dew condensation, cloud formation, and wet-bulb evaporation.",
                    dependsOnNodeId = 90405L,
                ),
                EncyclopediaLocusSpec(
                    90407L, "grove.encyc.04.thermo.7", "Vol.IV §7 Conduction, Convection & Blackbody Radiation", "ARTICLE", 7, "HT",
                    "§7. Three Modes of Heat Transfer — Thermal energy migrates by (1) Fourier phonon/electron conduction q = -k*grad(T), (2) advective boundary-layer convection Q = h*A*(T_s - T_inf) driven by buoyancy (Rayleigh/Grashof) or forced flow, and (3) Planck/Stefan-Boltzmann electromagnetic radiation Q = eps*sigma*A*(T_s^4 - T_amb^4) peaking at Wien wavelength lambda_max = 2898 um*K / T.",
                    dependsOnNodeId = 90403L,
                ),
                EncyclopediaLocusSpec(
                    90408L, "grove.encyc.04.thermo.8", "Vol.IV §8 Canonical Ensemble & Partition Function Z", "THEOREM", 8, "PF",
                    "§8. Statistical Ensembles: Partition Function Z & Quantum Distributions — A system coupled to a thermal bath at beta = 1/(k_B*T) occupies microstate E_i with Boltzmann probability p_i = exp(-beta*E_i)/Z, where Z = sum_i exp(-beta*E_i) generates all macroscopic thermodynamics (F = -k_B*T*ln(Z), <E> = -d(ln Z)/dbeta). Quantum indistinguishability splits statistics into Fermi-Dirac (electrons in metals/stars) and Bose-Einstein (photons, phonons, superfluids).",
                    dependsOnNodeId = 90405L,
                ),
            ),
        ),

        // VOLUME 5: Electricity, Magnetism, Circuits & Electrodynamics
        EncyclopediaWorkSpec(
            workId = "grove.encyc.05.electromagnetism",
            domainCode = "NAT_PHIL",
            formCode = "TREATISE",
            canonicalTitle = "Grove Encyclopedia Vol. V — Electrostatics, Circuits, Magnetism & Maxwell Electrodynamics",
            author = "Senvia Grove Sovereign Academy",
            eraYear = 2026,
            loci = listOf(
                EncyclopediaLocusSpec(
                    90501L, "grove.encyc.05.em.1", "Vol.V §1 Electric Charge, Coulomb & Gauss's Law", "AXIOM", 1, "CO",
                    "§1. Charge Conservation, Coulomb's Law & Gauss's Flux Theorem — Electric charge is conserved and Lorentz-invariant. Static charges create conservative electric fields E obeying Coulomb superposition and Gauss's Law div(E) = rho/eps_0 (oint E.dA = Q_enc/eps_0), proving immediately why static excess charge resides entirely on the outer surface of a conductor (Faraday cage).",
                    dependsOnNodeId = 90201L,
                ),
                EncyclopediaLocusSpec(
                    90502L, "grove.encyc.05.em.2", "Vol.V §2 Potential, Dielectrics & Capacitors", "ARTICLE", 2, "CA",
                    "§2. Electrostatic Potential, Poisson/Laplace Equation & Dielectrics — Since curl(E) = 0 in electrostatics, E = -grad(V) yields Poisson's equation laplacian(V) = -rho/eps_0. Polarizable dielectric media align molecular dipoles to reduce internal E by relative permittivity eps_r, boosting parallel-plate capacitance C = eps_r*eps_0*A/d and storing field energy U = 0.5*C*V^2.",
                    dependsOnNodeId = 90501L,
                ),
                EncyclopediaLocusSpec(
                    90503L, "grove.encyc.05.em.3", "Vol.V §3 DC/AC Circuits, Kirchhoff & Impedance", "ARTICLE", 3, "CI",
                    "§3. Current Density, Ohm's Law, Kirchhoff Networks & Complex AC Impedance — Drift of charge carriers J = sigma_cond * E produces macroscopic V = I*R. Kirchhoff's node (sum I = 0) and loop (sum V = 0) laws solve arbitrary networks; under sinusoidal excitation e^(j*omega*t), resistors (R), inductors (j*omega*L), and capacitors (1/(j*omega*C)) unify into complex phasor impedance Z = V / I with RLC resonance at omega_0 = 1/sqrt(L*C).",
                    dependsOnNodeId = 90502L,
                ),
                EncyclopediaLocusSpec(
                    90504L, "grove.encyc.05.em.4", "Vol.V §4 Magnetostatics, Lorentz Force & Biot-Savart", "AXIOM", 4, "MG",
                    "§4. Magnetic Fields, Lorentz Force & Ampere's Circuital Law — Steady currents I create solenoidal magnetic fields (div(B) = 0, oint B.dl = mu_0*I_enc) that exert torque tau = m x B on magnetic dipoles and force F = I*(L x B) on conductors — driving every loudspeaker voice coil, electric motor, galvanometer, and charged-particle accelerator.",
                    dependsOnNodeId = 90503L,
                ),
                EncyclopediaLocusSpec(
                    90505L, "grove.encyc.05.em.5", "Vol.V §5 Faraday Induction, Lenz's Law & Inductance", "AXIOM", 5, "FA",
                    "§5. Electromagnetic Induction, Lenz Energy Polarity & Generators/Transformers — Faraday discovered that a time-varying magnetic flux Phi_B = int B.dA induces an electromotive force EMF = -dPhi_B/dt around any closed path (curl(E) = -dB/dt), whose negative Lenz sign opposes the flux change as required by energy conservation — enabling AC power generators, transformers, and inductive wireless charging.",
                    dependsOnNodeId = 90504L,
                ),
                EncyclopediaLocusSpec(
                    90506L, "grove.encyc.05.em.6", "Vol.V §6 Maxwell's Four Equations & EM Waves", "THEOREM", 6, "MX",
                    "§6. Maxwell's Displacement Current, Wave Equation & Poynting Theorem — Maxwell noticed that curl(B) = mu_0*J violated charge continuity during capacitor charging until adding displacement current mu_0*eps_0*(dE/dt). In vacuum, taking the curl of curl(E) yields d^2E/dt^2 = c^2*laplacian(E) with c = 1/sqrt(mu_0*eps_0) = 299,792,458 m/s — unifying electricity, magnetism, and light into a single field theory.",
                    dependsOnNodeId = 90505L,
                    figureCaption = "Transverse Electromagnetic Wave: Orthogonal E_y, B_z, and Poynting Propagation Vector S_x = (E x B)/mu_0",
                    figureSvg = "<svg viewBox='0 0 240 130' xmlns='http://www.w3.org/2000/svg'><line x1='16' y1='65' x2='224' y2='65' stroke='#94A3B8' stroke-width='1.5'/><path d='M 20 65 Q 45 18, 70 65 T 120 65 T 170 65 T 220 65' fill='none' stroke='#38F8FF' stroke-width='2'/><path d='M 20 65 Q 45 92, 70 65 T 120 65 T 170 65 T 220 65' fill='none' stroke='#FACC15' stroke-dasharray='4,2' stroke-width='2'/><text x='36' y='24' fill='#38F8FF' font-size='10'>E (Electric)</text><text x='36' y='108' fill='#FACC15' font-size='10'>B (Magnetic)</text><text x='198' y='56' fill='#E2F8FA' font-size='10'>c →</text></svg>",
                ),
                EncyclopediaLocusSpec(
                    90507L, "grove.encyc.05.em.7", "Vol.V §7 Electromagnetic Spectrum & Antennas", "ARTICLE", 7, "SP",
                    "§7. Full Electromagnetic Spectrum & Dipole Radiation — Accelerating charges radiate far-field power proportional to q^2*a^2/(6*pi*eps_0*c^3) (Larmor). Across frequency f = c/lambda, one physical phenomenon spans ELF/RF radio, microwaves, terahertz/infrared thermal radiation, visible light (380-750 nm), ultraviolet, X-rays, and nuclear gamma rays.",
                    dependsOnNodeId = 90506L,
                ),
                EncyclopediaLocusSpec(
                    90508L, "grove.encyc.05.em.8", "Vol.V §8 Semiconductors, Diodes & CMOS Transistors", "ARTICLE", 8, "SC",
                    "§8. Band Theory, p-n Junctions & MOSFET Digital Logic — Periodic crystal lattices split atomic orbitals into valence and conduction energy bands separated by band gap E_g (~1.12 eV in Silicon). Doping n-type and p-type junctions creates rectifying diodes, solar photovoltaic cells, LEDs, and field-effect MOSFET switches whose complementary CMOS gates execute Boolean logic (Vol. I §1) at picojoule energies.",
                    dependsOnNodeId = 90503L,
                ),
            ),
        ),

        // VOLUME 6: Modern Physics — Relativity, Quantum Mechanics, Nuclear & Particle Physics
        EncyclopediaWorkSpec(
            workId = "grove.encyc.06.modern_physics",
            domainCode = "NAT_PHIL",
            formCode = "TREATISE",
            canonicalTitle = "Grove Encyclopedia Vol. VI — Special & General Relativity, Quantum Mechanics & Subatomic Physics",
            author = "Senvia Grove Sovereign Academy",
            eraYear = 2026,
            loci = listOf(
                EncyclopediaLocusSpec(
                    90601L, "grove.encyc.06.mod.1", "Vol.VI §1 Special Relativity & Minkowski Spacetime", "AXIOM", 1, "SR",
                    "§1. Special Relativity, Simultaneity & Minkowski Light Cones — Because Maxwell's speed c = 1/sqrt(mu_0*eps_0) is frame-independent, absolute Newtonian time gives way to 4D Minkowski spacetime where ds^2 = -c^2*dt^2 + dx^2 + dy^2 + dz^2 is invariant. Events separated by timelike intervals (ds^2 < 0) preserve causal order across all observers, while moving clocks tick slower by dt = gamma*dt_0.",
                    dependsOnNodeId = 90506L,
                ),
                EncyclopediaLocusSpec(
                    90602L, "grove.encyc.06.mod.2", "Vol.VI §2 Relativistic Dynamics & E = mc^2", "THEOREM", 2, "EM",
                    "§2. Four-Momentum, Mass-Energy Equivalence & Relativistic Collisions — Requiring momentum conservation across all Lorentz frames replaces m*v with p = gamma*m*v and identifies total energy E = gamma*m*c^2, yielding E^2 - (p*c)^2 = (m*c^2)^2. Nuclear binding mass defects Delta_m release Delta_E = Delta_m * c^2 in stellar fusion and fission.",
                    dependsOnNodeId = 90601L,
                ),
                EncyclopediaLocusSpec(
                    90603L, "grove.encyc.06.mod.3", "Vol.VI §3 General Relativity, Black Holes & GravWaves", "THEOREM", 3, "GR",
                    "§3. General Relativity: Equivalence, Geodesics, Black Holes & Gravitational Waves — Equating gravitational and inertial mass led Einstein to model gravity as dynamic Riemannian metric curvature g_{mu_nu} sourced by stress-energy T_{mu_nu}. Verified predictions include Mercury's perihelion precession, gravitational starlight lensing, gravitational time dilation, Schwarzschild/Kerr black-hole horizons (R_s = 2*G*M/c^2), and LIGO quadrupolar gravitational waves.",
                    dependsOnNodeId = 90602L,
                ),
                EncyclopediaLocusSpec(
                    90604L, "grove.encyc.06.mod.4", "Vol.VI §4 Quantum Origins: Planck, Photons & Bohr", "AXIOM", 4, "QO",
                    "§4. Ultraviolet Catastrophe Resolution, Photoelectric Quanta & Atomic Spectra — Planck cured blackbody divergence by quantizing oscillator energy E = n*h*f; Einstein proved light itself consists of photons (E = h*f, p = h/lambda); and de Broglie standing electron waves 2*pi*r = n*lambda explained discrete Balmer/Rydberg atomic emission lines 1/lambda = R_inf*(1/n_1^2 - 1/n_2^2).",
                    dependsOnNodeId = 90506L,
                ),
                EncyclopediaLocusSpec(
                    90605L, "grove.encyc.06.mod.5", "Vol.VI §5 Schrödinger Equation, Tunneling & Hilbert Space", "AXIOM", 5, "QM",
                    "§5. Wavefunctions, Operators, Heisenberg Uncertainty & Quantum Tunneling — Complex state amplitudes psi(x,t) in Hilbert space evolve via i*hbar*d(psi)/dt = [-(hbar^2/(2m))*laplacian + V(x)]*psi. Bounded potentials quantize discrete energy eigenstates (zero-point energy (1/2)hbar*omega > 0), and evanescent exponential tails penetrate classical potential barriers (quantum tunneling in alpha decay, flash memory, and solar proton fusion).",
                    dependsOnNodeId = 90604L,
                ),
                EncyclopediaLocusSpec(
                    90606L, "grove.encyc.06.mod.6", "Vol.VI §6 Spin, Pauli Exclusion, Entanglement & Bell", "THEOREM", 6, "SP",
                    "§6. Intrinsic Spin, Pauli Exclusion & Non-Classical Entanglement — Relativistic Dirac theory predicts intrinsic half-integer electron spin s = 1/2, antimatter (positrons), and spin-statistics: fermions obey Pauli exclusion while bosons condense coherently (lasers, superconductors). Multi-particle entangled states violate Bell's local-hidden-variable inequalities while forbidding superluminal signaling.",
                    dependsOnNodeId = 90605L,
                ),
                EncyclopediaLocusSpec(
                    90607L, "grove.encyc.06.mod.7", "Vol.VI §7 Nuclear Binding, Fission, Fusion & Radioactivity", "ARTICLE", 7, "NU",
                    "§7. Nuclear Strong Binding Curve, Stellar Nucleosynthesis & Decay Modes — Short-range residual strong attraction binds nucleons against proton Coulomb repulsion, peaking in binding energy per nucleon (~8.8 MeV) near Fe-56 / Ni-62: fusing lighter nuclei (H -> He -> C/O in stars) and fissioning heavier actinides (U-235) both move up the binding curve and release net energy, while alpha, beta (weak W/Z), and gamma decays transmute unstable isotopes.",
                    dependsOnNodeId = 90602L,
                ),
                EncyclopediaLocusSpec(
                    90608L, "grove.encyc.06.mod.8", "Vol.VI §8 Standard Model Gauge Symmetries & Cosmology", "ARTICLE", 8, "SM",
                    "§8. Standard Model (SU(3)_C x SU(2)_L x U(1)_Y), Higgs Field & Cosmology — Known matter comprises three generations of quarks and leptons interacting via gauge bosons: photons (EM), gluons (strong QCD), W+/W-/Z0 (weak), plus Higgs Yukawa mass coupling, embedded in an expanding FLRW universe (Hubble expansion, 2.725 K Cosmic Microwave Background, and primordial nucleosynthesis).",
                    dependsOnNodeId = 90607L,
                ),
            ),
        ),

        // VOLUME 7: Atomic Chemistry, Molecular Bonding & Materials Science
        EncyclopediaWorkSpec(
            workId = "grove.encyc.07.chemistry_matter",
            domainCode = "FORMAL",
            formCode = "TREATISE",
            canonicalTitle = "Grove Encyclopedia Vol. VII — Atomic Structure, Periodic Table, Chemical Bonding & Kinetics",
            author = "Senvia Grove Sovereign Academy",
            eraYear = 2026,
            loci = listOf(
                EncyclopediaLocusSpec(
                    90701L, "grove.encyc.07.chem.1", "Vol.VII §1 Atomic Orbitals & Periodic Trends", "ARTICLE", 1, "PT",
                    "§1. Quantum Shells (s, p, d, f) & Periodic Table Trends — Filling hydrogenic orbitals by Madelung energy order, Pauli exclusion (2 electrons/orbital), and Hund's multiplicity rule generates periodic recurrence of valence configurations every noble-gas shell closure (2, 10, 18, 36, 54, 86), governing atomic radius, ionization energy, and Pauling electronegativity.",
                    dependsOnNodeId = 90606L,
                ),
                EncyclopediaLocusSpec(
                    90702L, "grove.encyc.07.chem.2", "Vol.VII §2 Ionic, Covalent, Metallic & Hydrogen Bonds", "ARTICLE", 2, "BD",
                    "§2. Chemical Bonding & VSEPR Molecular Geometry — Atoms lower electrostatic and kinetic energy by transferring valence electrons (ionic crystal lattices), sharing sigma/pi molecular orbitals (covalent molecules shaped by VSEPR electron-pair repulsion), or delocalizing an electron sea (conductive metals). Dipolar van der Waals dispersion and O-H...O / N-H...O hydrogen bonds give liquid water its high boiling point, heat capacity, and ice buoyancy.",
                    dependsOnNodeId = 90701L,
                ),
                EncyclopediaLocusSpec(
                    90703L, "grove.encyc.07.chem.3", "Vol.VII §3 Stoichiometry, Moles & Conservation of Atoms", "AXIOM", 3, "ST",
                    "§3. Avogadro's Constant, Balanced Equations & Limiting Reagents — One mole contains exactly N_A = 6.02214076e23 elementary entities, bridging atomic mass units (Daltons) to laboratory grams. Balancing reaction coefficients enforces strict element-by-element nuclear conservation and identifies limiting reagents and theoretical yield.",
                    dependsOnNodeId = 90702L,
                ),
                EncyclopediaLocusSpec(
                    90704L, "grove.encyc.07.chem.4", "Vol.VII §4 Thermochemistry, Hess's Law & Equilibrium", "THEOREM", 4, "EQ",
                    "§4. Reaction Enthalpy, Hess's Path Independence & Le Chatelier Equilibrium — Because enthalpy H and Gibbs energy G are state functions, multi-step reaction enthalpies add algebraically (Hess's Law). At dynamic equilibrium Delta_G = Delta_G0 + R*T*ln(Q) = 0 (Delta_G0 = -R*T*ln(K_eq)), and perturbing concentration, pressure, or temperature shifts the reaction quotient Q to oppose the disturbance (Le Chatelier).",
                    dependsOnNodeId = 90405L,
                ),
                EncyclopediaLocusSpec(
                    90705L, "grove.encyc.07.chem.5", "Vol.VII §5 Reaction Kinetics, Activation Energy & Catalysis", "ARTICLE", 5, "KN",
                    "§5. Rate Laws, Arrhenius Activation Barrier & Enzyme/Surface Catalysts — Thermodynamic spontaneity (Delta_G < 0) does not guarantee fast kinetics: reactant collisions must surmount transition-state activation barrier E_a with rate constant k = A*exp(-E_a/(R*T)). Catalysts and biological enzymes stabilize the transition state to lower E_a by orders of magnitude without shifting equilibrium K_eq.",
                    dependsOnNodeId = 90704L,
                ),
                EncyclopediaLocusSpec(
                    90706L, "grove.encyc.07.chem.6", "Vol.VII §6 Acids, Bases, Buffers & Redox Electrochemistry", "ARTICLE", 6, "AB",
                    "§6. Bronsted-Lowry Acid-Base Buffers & Galvanic/Electrolytic Redox Cells — Weak acid/conjugate-base buffers stabilize physiological and soil pH via Henderson-Hasselbalch pH = pK_a + log10([A-]/[HA]). Electron-transfer redox half-reactions separated across an ion-conducting electrolyte generate Nernst cell voltage E = E0 - (R*T/(n*F))*ln(Q), powering batteries, fuel cells, and neuronal/mitochondrial ion gradients.",
                    dependsOnNodeId = 90704L,
                ),
                EncyclopediaLocusSpec(
                    90707L, "grove.encyc.07.chem.7", "Vol.VII §7 Carbon Organic Chemistry & Functional Groups", "ARTICLE", 7, "OR",
                    "§7. Tetravalent sp3/sp2/sp Carbon & Biomolecular Building Blocks — Carbon's ability to form stable catenated single, double, triple, and aromatic rings with H, O, N, P, and S generates hydroxyl, carbonyl, carboxyl, amine, phosphate, and thiol functional groups — assembling sugars, fatty-acid membranes, amino-acid proteins, and nucleotide polymers.",
                    dependsOnNodeId = 90702L,
                ),
                EncyclopediaLocusSpec(
                    90708L, "grove.encyc.07.chem.8", "Vol.VII §8 Crystalline Solids, Polymers, Ceramics & Alloys", "ARTICLE", 8, "MS",
                    "§8. Microstructure-Property Engineering: Metals, Ceramics, Glasses & Composites — Bravais crystal lattices, grain boundaries, and dislocation slip govern ductility vs. work-hardening in steel/aluminum alloys; covalent-ionic ceramics provide refractory hardness; cross-linked polymers tune viscoelasticity; and composite fibers combine high tensile strength with crack-arresting toughness.",
                    dependsOnNodeId = 90301L,
                ),
            ),
        ),

        // VOLUME 8: Life Sciences, Botany, Biomechanics & Earth/Ecological Systems
        EncyclopediaWorkSpec(
            workId = "grove.encyc.08.life_earth_ecology",
            domainCode = "LIFE",
            formCode = "TREATISE",
            canonicalTitle = "Grove Encyclopedia Vol. VIII — Cellular Biology, Botanical Architecture, Biomechanics & Earth Ecology",
            author = "Senvia Grove Sovereign Academy",
            eraYear = 2026,
            loci = listOf(
                EncyclopediaLocusSpec(
                    90801L, "grove.encyc.08.life.1", "Vol.VIII §1 Cell Theory, Membranes & Bioenergetics", "ARTICLE", 1, "CE",
                    "§1. Lipid Bilayer Compartmentalization, ATP & Chemiosmotic Coupling — Living cells maintain far-from-equilibrium low internal entropy by exporting heat to their surroundings (obeying the Second Law globally). Amphiphilic phospholipid membranes maintain electrochemical proton/ion gradients that drive rotary ATP synthase turbines across bacteria, mitochondria, and chloroplasts.",
                    dependsOnNodeId = 90707L,
                ),
                EncyclopediaLocusSpec(
                    90802L, "grove.encyc.08.life.2", "Vol.VIII §2 Genetics, DNA Replication & Protein Folding", "ARTICLE", 2, "DN",
                    "§2. DNA Information Storage, Transcription, Translation & Epigenetic Regulation — Antiparallel DNA strands template semiconservative replication; RNA polymerase transcribes genes into mRNA; tRNAs and rRNA ribosomes decode triplet codons into polypeptides that fold along free-energy funnels into 3D structural fibers, ion channels, and catalytic enzymes.",
                    dependsOnNodeId = 90801L,
                ),
                EncyclopediaLocusSpec(
                    90803L, "grove.encyc.08.life.3", "Vol.VIII §3 Vascular Botany, Xylem Cohesion & Phyllotaxis", "ARTICLE", 3, "BO",
                    "§3. Botanical Growth Habits, Transpiration Pull & Logarithmic/Golden Phyllotaxis — Plants diverge into distinct architectural strategies: monopodial excurrent conifers (high-crown pines, spire firs), sympodial decurrent broadleaves (wide-branching maples), multi-stem shrubs, basal-rosette ferns, vertical riparian reeds, and creeping stoloniferous clovers. Transpiration draws soil water up xylem vessels under negative cohesion-tension while Murray's Law (r_0^3 = r_1^3 + r_2^3) minimizes vascular hydraulic work.",
                    dependsOnNodeId = 90302L,
                ),
                EncyclopediaLocusSpec(
                    90804L, "grove.encyc.08.life.4", "Vol.VIII §4 Comparative Animal Anatomy & Hill Muscle Mechanics", "ARTICLE", 4, "AN",
                    "§4. Vertebrate Musculoskeletal Leverage, Hill Force-Velocity & Locomotor Gaits — Striated actin-myosin sarcomeres generate active tension peaking at optimal overlap length l_opt and decreasing hyperbolically with shortening speed (Hill law), transmitted via elastic collagen tendons across hinged synovial joints to power quadruped walking/trotting, lagomorph saltatorial hopping, avian wing-flapping lift, testudine shell retraction, and boid/anaconda lateral undulation.",
                    dependsOnNodeId = 90206L,
                ),
                EncyclopediaLocusSpec(
                    90805L, "grove.encyc.08.life.5", "Vol.VIII §5 Neurobiology, Action Potentials & Sensory Transduction", "ARTICLE", 5, "NB",
                    "§5. Hodgkin-Huxley Action Potentials, Synapses & Multi-Modal Sensory Physics — Voltage-gated Na+ and K+ channels propagate all-or-none electrochemical spikes along myelinated axons to chemical/electrical synapses, integrating retinal photon isomerization (vision), basilar-membrane frequency tonotopy (hearing), olfactory receptor binding, mechanoreception, and pit-organ infrared thermoreception (boas & anacondas).",
                    dependsOnNodeId = 90706L,
                ),
                EncyclopediaLocusSpec(
                    90806L, "grove.encyc.08.life.6", "Vol.VIII §6 Atmospheric Physics, Clouds & Hydrologic Cycle", "ARTICLE", 6, "AT",
                    "§6. Adiabatic Lapse Rates, Cloud Genera & Planetary Hydrologic Cycle — Solar shortwave heating evaporates surface water; rising air parcels expand and cool at the dry adiabatic lapse rate (~9.8 K/km) until reaching lifting condensation level (LCL), releasing latent heat L_v to form flat-based cumulus towers, stratocumulus decks, and high ice-crystal cirrus filaments before returning precipitation to rivers, aquifers, and oceans.",
                    dependsOnNodeId = 90406L,
                ),
                EncyclopediaLocusSpec(
                    90807L, "grove.encyc.08.life.7", "Vol.VIII §7 Geology, Plate Tectonics, Soil Pedogenesis & Minerals", "ARTICLE", 7, "GE",
                    "§7. Mantle Convection, Rock Cycle & Particulate Soil Horizons — Radiogenic and primordial core/mantle heat drives lithospheric plate tectonics, volcanism (columnar basalt), uplift, and weathering. Physical freeze-thaw fracture plus lichen, root, fungal mycelium, and invertebrate humification transform bedrock into stratified particulate mineral-organic soil horizons supporting terrestrial life.",
                    dependsOnNodeId = 90407L,
                ),
                EncyclopediaLocusSpec(
                    90808L, "grove.encyc.08.life.8", "Vol.VIII §8 Ecosystem Dynamics, Biogeochemical Cycles & Stewardship", "ARTICLE", 8, "EC",
                    "§8. Closed-Loop Trophic Webs, Mycorrhizal Networks & Sanctuary Stewardship — Primary producers, herbivores, apex predators, detritivores, and saprotrophic fungi form coupled feedback networks governed by strict elemental mass balance and open solar-to-infrared free-energy throughput — demonstrating how physical conservation laws and biological diversity sustain resilient living sanctuaries.",
                    dependsOnNodeId = 90803L,
                ),
            ),
        ),

        // =========================================================================
        // VOLUME IX: SOVEREIGN SYSTEMS, OPTICAL CRYPTOGRAPHY, CAM & PLANETARY SIMS
        // =========================================================================
        EncyclopediaWorkSpec(
            workId = "grove.encyc.09.sovereign",
            domainCode = "FRONTIER",
            formCode = "TREATISE",
            canonicalTitle = "Grove Encyclopedia Vol. IX — Optical Cryptography, CNC Kinematics, Bio-Acoustics & Planetary Simulation",
            author = "Senvia Grove Sovereign Academy",
            eraYear = 2026,
            loci = listOf(
                EncyclopediaLocusSpec(
                    90901L, "grove.encyc.09.sovereign.1", "Vol.IX §1 ARK-64 Reversible Color-State Encoding, AES-256-GCM & Reed-Solomon GF(256)", "ARTICLE", 1, "AK",
                    "§1. Reversible Color-Based Data Encoding & Projective Homography — ARK64 is a reversible color-based data encoding in which binary information is transformed into a defined set of color states (binary data -> bit grouping -> color values -> color sequence -> color-to-value decoding -> original binary data). In Canonical ARK64, 64 = 2^6 = 4x4x4 triadic RGB color states encode 6 bits per color state, scaling across the triadic radix ladder from Base-2 (2^3 = 8 color states) to the Full 24-bit Color Spectrum (256^3 = 16,777,216 color states) after AES-256-GCM authenticated encryption and GF(2^8) Reed-Solomon RS(20,16) parity interleaving.",
                    dependsOnNodeId = 90505L,
                ),
                EncyclopediaLocusSpec(
                    90902L, "grove.encyc.09.sovereign.2", "Vol.IX §2 Computational Geometry, Wavefront Meshes & RS-274 G-Code/M-Code CAM", "ARTICLE", 2, "CN",
                    "§2. Triangle-Plane Slicing, Contour Chaining & Machine Post-Processing — Closed 3D manifold meshes slice across horizontal Z-planes to yield directed intersection segments chained into closed polygonal contours. Offset toolpaths drive 3-axis CNC mills, FFF extruders, and laser heads via RS-274 modal motion words (G00/G01/G02/G03) paired with deterministic spindle, coolant, thermal, and safety machine macros (M00..M190) serialized into CRC-16-CCITT binary packets.",
                    dependsOnNodeId = 90105L,
                ),
                EncyclopediaLocusSpec(
                    90903L, "grove.encyc.09.sovereign.3", "Vol.IX §3 Spectral Cortex Music/Genre Classification & All-Pass Phaser DSP", "ARTICLE", 3, "SP",
                    "§3. Chromagram Tonality, Onset Tempo & Cascaded First-Order All-Pass Filters — Short-time Fourier magnitudes project onto 12 pitch-class chroma vectors, spectral flatness, crest factor, and sub-bass/mid/air energy ratios to discriminate harmonic music from speech/noise, track BPM onset periodicity, and infer musical genre. Cascaded 4-stage first-order all-pass stages H(z) = (a + z^-1)/(1 + a*z^-1) swept by an LFO create moving phase-cancellation notches without altering flat magnitude gain.",
                    dependsOnNodeId = 90304L,
                ),
                EncyclopediaLocusSpec(
                    90904L, "grove.encyc.09.sovereign.4", "Vol.IX §4 Botanical 6-Order Allometry, Da Vinci Area Rule & Golden Phyllotaxis", "ARTICLE", 4, "BT",
                    "§4. Vascular Pipe-Model Scaling & 137.508 deg Phyllotactic Dispersion — Sapwood cross-sectional area is conserved across asymmetric leader/slip bifurcations (r_0^2 = r_1^2 + r_2^2), while successive lateral shoots diverge by the golden angle 2*pi/phi^2 (~2.39996 rad) to minimize self-shading. Order-cascaded flexural compliance lets thin 5th- and 6th-order terminal twigs whip and shed autorotating helical leaves in turbulent storm gusts.",
                    dependsOnNodeId = 90803L,
                ),
                EncyclopediaLocusSpec(
                    90905L, "grove.encyc.09.sovereign.5", "Vol.IX §5 Serpentine Arc-Length Kinematics & Amphibian Ballistic Biomechanics", "ARTICLE", 5, "BM",
                    "§5. Inextensible Curve Tracking & Anuran Vocal/Saltatory Mechanics — Limbless boids and colubrids propagate lateral muscular travelling waves along a historical arc-length spine curve r(s - v*t) via anisotropic ventral scale friction so every vertebra follows curved turns without rigid tail slip. Amphibians (Pseudacris regilla) store elastic strain energy in plantaris tendons for Z-hinged parabolic leaps while driving two-syllable FM glottal pulse bursts into a resonant subgular vocal sac.",
                    dependsOnNodeId = 90804L,
                ),
                EncyclopediaLocusSpec(
                    90906L, "grove.encyc.09.sovereign.6", "Vol.IX §6 Seven-Continent Spherical Geodesy, Axial Obliquity & Orbital Mechanics", "ARTICLE", 6, "OR",
                    "§6. Planetary Rotation, Clohessy-Wiltshire Rendezvous & Relativistic Impulse — Earth rotates eastward at omega = 7.2921e-5 rad/s about an axis tilted 23.44 deg to the ecliptic normal, sweeping all seven continental landmasses across the solar terminator. Low-Earth spacecraft at ~408 km (~7.66 km/s) dock via linearized Hill/Clohessy-Wiltshire relative motion equations, while high-velocity asteroid-field traversal combines thrust vectoring with ballistic lead-angle photon interception.",
                    dependsOnNodeId = 90208L,
                ),
                EncyclopediaLocusSpec(
                    90907L, "grove.encyc.09.sovereign.7", "Vol.IX §7 Transonic Cloud-Wake Vortices, Airfoil Streamlines & Beer-Lambert Reefs", "ARTICLE", 7, "FD",
                    "§7. Kutta-Joukowski Circulation, Prandtl-Glauert Vapor & Subsea Light Attenuation — Circulation Gamma around a cambered airfoil accelerates upper-surface streamlines (L' = rho_inf * V_inf * Gamma), dropping static pressure below saturation dewpoint to condense transonic vapor cones while wingtip vortices carve clear momentum wakes through cumulus liquid water fields. Underwater, downwelling irradiance attenuates wavelength-selectively via I(z, lambda) = I_0 * exp(-K(lambda) * z).",
                    dependsOnNodeId = 90403L,
                ),
                EncyclopediaLocusSpec(
                    90908L, "grove.encyc.09.sovereign.8", "Vol.IX §8 Closed-Loop PID Servo Control & Zero-Trust Network Perimeter Invariants", "ARTICLE", 8, "ZT",
                    "§8. Anti-Windup Mechatronics & Sovereign Loopback/SSRF Isolation — Discrete PID controllers u(t) = K_p*e + K_i*int(e)dt + K_d*(de/dt) bounded by directional hardware limit-stop interlocks govern physical servos and H-bridge gearmotors cleanly. On the network perimeter, zero-trust egress firewalls enforce RFC-1918/loopback/link-local SSRF blocking and default-deny application socket policies audited continuously by real-time packet telemetry.",
                    dependsOnNodeId = 90101L,
                ),
            ),
        ),

        // =========================================================================
        // VOLUME X: CELESTIAL EPHEMERIS, RE-ENTRY THERMODYNAMICS & REAL-TIME GRAPHICS
        // =========================================================================
        EncyclopediaWorkSpec(
            workId = "grove.encyc.10.astronomy_reentry_graphics",
            domainCode = "FRONTIER",
            formCode = "TREATISE",
            canonicalTitle = "Grove Encyclopedia Vol. X — Celestial Ephemeris, Atmospheric Re-Entry & Unified 3D Graphics",
            author = "Senvia Grove Sovereign Academy",
            eraYear = 2026,
            loci = listOf(
                EncyclopediaLocusSpec(
                    91001L, "grove.encyc.10.astronomy_reentry_graphics.1", "Vol.X §1 Julian Date, Sidereal Rotation & Local Horizon Frame", "ARTICLE", 1, "JD",
                    "§1. Earth Rotation, Equatorial-to-World Mapping & Antiglobular S³ Glome — Julian Date JD counts continuous mean solar days from 4713 BCE. Advancing from J2000.0 by Greenwich Mean Sidereal Time plus east longitude (LST) rotates J2000 star vectors into the observer's concave interior horizon frame (+X East, +Y Up, +Z South). Lifting each biome's SO(3) orientation into a unit quaternion q ∈ S³ (the 3-sphere / glome double cover) enables shortest-arc geodesic slerp transitions across global biomes and the antimeridian.",
                    dependsOnNodeId = 90906L,
                    figureCaption = "Fig. X.1 — Observer celestial horizon, zenith, and sidereal meridian",
                    figureSvg = "<svg viewBox=\"0 0 320 150\" xmlns=\"http://www.w3.org/2000/svg\"><rect width=\"320\" height=\"150\" fill=\"#071422\"/><ellipse cx=\"160\" cy=\"104\" rx=\"118\" ry=\"24\" fill=\"none\" stroke=\"#38bdf8\" stroke-width=\"1.5\"/><path d=\"M42 104 A118 82 0 0 1 278 104\" fill=\"none\" stroke=\"#7dd3fc\" stroke-width=\"1.2\" stroke-dasharray=\"4 3\"/><line x1=\"160\" y1=\"104\" x2=\"160\" y2=\"20\" stroke=\"#facc15\" stroke-width=\"1.4\"/><circle cx=\"218\" cy=\"48\" r=\"5\" fill=\"#fef08a\"/><text x=\"166\" y=\"26\" fill=\"#facc15\" font-size=\"10\">Zenith (+Y)</text><text x=\"228\" y=\"52\" fill=\"#fef08a\" font-size=\"10\">Star (LST, h)</text><text x=\"148\" y=\"140\" fill=\"#38bdf8\" font-size=\"10\">Horizon Plane</text></svg>",
                ),
                EncyclopediaLocusSpec(
                    91002L, "grove.encyc.10.astronomy_reentry_graphics.2", "Vol.X §2 Kepler's Equation & Planetary Ephemeris", "ARTICLE", 2, "KP",
                    "§2. Elliptical Motion & Perturbed Lunar Elements — Mean anomaly M advances linearly with time; solving M = E - e*sin(E) gives eccentric anomaly E and heliocentric vector (r, nu). Applying topocentric parallax and Bennett atmospheric refraction yields sub-arc-minute sky accuracy without network lookups.",
                    dependsOnNodeId = 91001L,
                    figureCaption = "Fig. X.2 — Keplerian ellipse with eccentric anomaly E and true anomaly ν",
                    figureSvg = "<svg viewBox=\"0 0 320 150\" xmlns=\"http://www.w3.org/2000/svg\"><rect width=\"320\" height=\"150\" fill=\"#071422\"/><ellipse cx=\"160\" cy=\"78\" rx=\"112\" ry=\"50\" fill=\"none\" stroke=\"#38bdf8\" stroke-width=\"1.5\"/><circle cx=\"206\" cy=\"78\" r=\"8\" fill=\"#f59e0b\"/><circle cx=\"104\" cy=\"36\" r=\"5\" fill=\"#7dd3fc\"/><line x1=\"206\" y1=\"78\" x2=\"104\" y2=\"36\" stroke=\"#facc15\" stroke-width=\"1.3\"/><line x1=\"160\" y1=\"78\" x2=\"104\" y2=\"36\" stroke=\"#94a3b8\" stroke-width=\"1\" stroke-dasharray=\"3 3\"/><text x=\"196\" y=\"99\" fill=\"#f59e0b\" font-size=\"10\">Focus (Sun)</text><text x=\"74\" y=\"28\" fill=\"#7dd3fc\" font-size=\"10\">Body (r, ν)</text></svg>",
                ),
                EncyclopediaLocusSpec(
                    91003L, "grove.encyc.10.astronomy_reentry_graphics.3", "Vol.X §3 Twilight Curves, Moonlight & Milky Way Visibility", "ARTICLE", 3, "TW",
                    "§3. Human Scotopic Limiting Magnitude — Civil (-6 deg), nautical (-12 deg), and astronomical (-18 deg) twilight govern sky luminance continuously. A real-time sky only reveals the diffuse Milky Way band when the Sun drops sufficiently below the horizon, moon glare stays low, and precipitation clouds clear.",
                    dependsOnNodeId = 91001L,
                    figureCaption = "Fig. X.3 — Solar altitude twilight transition and limiting visual magnitude",
                    figureSvg = "<svg viewBox=\"0 0 320 150\" xmlns=\"http://www.w3.org/2000/svg\"><rect width=\"320\" height=\"150\" fill=\"#071422\"/><path d=\"M24 120 Q120 112 190 54 T296 28\" fill=\"none\" stroke=\"#34d399\" stroke-width=\"2\"/><line x1=\"24\" y1=\"122\" x2=\"298\" y2=\"122\" stroke=\"#475569\"/><line x1=\"120\" y1=\"24\" x2=\"120\" y2=\"122\" stroke=\"#f59e0b\" stroke-dasharray=\"3 3\"/><text x=\"124\" y=\"34\" fill=\"#f59e0b\" font-size=\"9\">-6° Civil</text><text x=\"210\" y=\"24\" fill=\"#34d399\" font-size=\"10\">Milky Way m_lim → 6.0</text><text x=\"26\" y=\"138\" fill=\"#94a3b8\" font-size=\"9\">Sun Alt: 0° → -6° → -12° → -18°</text></svg>",
                ),
                EncyclopediaLocusSpec(
                    91004L, "grove.encyc.10.astronomy_reentry_graphics.4", "Vol.X §4 Pogson Brightness & Ballesteros Blackbody Star Colors", "ARTICLE", 4, "BV",
                    "§4. Photometric Scale & Spectral Class — Star diameters and halos follow Pogson's logarithmic flux law while B-V indices map through Ballesteros' formula from hot blue O/B giants (~20,000 K) through solar yellow G dwarfs (~5,800 K) to cool amber K/M stars (~3,200 K).",
                    dependsOnNodeId = 90306L,
                    figureCaption = "Fig. X.4 — B-V color index temperature ramp (blue-white to amber)",
                    figureSvg = "<svg viewBox=\"0 0 320 150\" xmlns=\"http://www.w3.org/2000/svg\"><rect width=\"320\" height=\"150\" fill=\"#071422\"/><circle cx=\"56\" cy=\"72\" r=\"10\" fill=\"#93c5fd\"/><circle cx=\"124\" cy=\"72\" r=\"9\" fill=\"#f8fafc\"/><circle cx=\"196\" cy=\"72\" r=\"8\" fill=\"#fef08a\"/><circle cx=\"264\" cy=\"72\" r=\"7\" fill=\"#fdba74\"/><text x=\"42\" y=\"104\" fill=\"#93c5fd\" font-size=\"9\">O/B (-0.3)</text><text x=\"112\" y=\"104\" fill=\"#f8fafc\" font-size=\"9\">A/F (0.2)</text><text x=\"184\" y=\"104\" fill=\"#fef08a\" font-size=\"9\">G (0.65)</text><text x=\"250\" y=\"104\" fill=\"#fdba74\" font-size=\"9\">K/M (1.6)</text></svg>",
                ),
                EncyclopediaLocusSpec(
                    91005L, "grove.encyc.10.astronomy_reentry_graphics.5", "Vol.X §5 Atmospheric Entry Corridor & Skip-Off Dynamics", "ARTICLE", 5, "EC",
                    "§5. Deorbit Interface & Flight-Path Angle γ — Entering Earth's upper atmosphere at ~126 km requires holding flight-path declination γ inside a narrow safe corridor (-8.0°..-3.0°): shallower angles skip back to space; steeper dives exceed nose-cap and belly TPS thermal budgets.",
                    dependsOnNodeId = 90906L,
                    figureCaption = "Fig. X.5 — Safe atmospheric entry corridor between skip-off and burn-up",
                    figureSvg = "<svg viewBox=\"0 0 320 150\" xmlns=\"http://www.w3.org/2000/svg\"><rect width=\"320\" height=\"150\" fill=\"#071422\"/><path d=\"M20 42 Q160 44 298 12\" fill=\"none\" stroke=\"#facc15\" stroke-width=\"1.4\" stroke-dasharray=\"4 3\"/><path d=\"M20 50 Q150 64 296 106\" fill=\"none\" stroke=\"#34d399\" stroke-width=\"2.2\"/><path d=\"M20 58 Q105 90 156 140\" fill=\"none\" stroke=\"#f87171\" stroke-width=\"1.6\"/><text x=\"195\" y=\"25\" fill=\"#facc15\" font-size=\"9\">Skip-Off (&gt;-2.8°)</text><text x=\"165\" y=\"88\" fill=\"#34d399\" font-size=\"10\">Safe Corridor</text><text x=\"46\" y=\"128\" fill=\"#f87171\" font-size=\"9\">Burn-Up (&lt;-8.6°)</text></svg>",
                ),
                EncyclopediaLocusSpec(
                    91006L, "grove.encyc.10.astronomy_reentry_graphics.6", "Vol.X §6 Hypersonic Plasma Envelope & Stagnation Heating", "ARTICLE", 6, "PL",
                    "§6. Velocity-Cubed Heat Flux & Plasma Wake — As air density rises steeply below 116 km, detached bow shocks ionize N2 and O2 into luminous amber-violet plasma peaking between 75 and 55 km before cooling and dissipating smoothly below 24 km ahead of runway final approach.",
                    dependsOnNodeId = 91005L,
                    figureCaption = "Fig. X.6 — Altitude-coupled plasma heating curve (126 km → 12 km)",
                    figureSvg = "<svg viewBox=\"0 0 320 150\" xmlns=\"http://www.w3.org/2000/svg\"><rect width=\"320\" height=\"150\" fill=\"#071422\"/><path d=\"M28 124 L76 116 Q160 20 246 112 L292 124\" fill=\"none\" stroke=\"#fb923c\" stroke-width=\"2.2\"/><line x1=\"28\" y1=\"124\" x2=\"294\" y2=\"124\" stroke=\"#475569\"/><text x=\"126\" y=\"38\" fill=\"#fdba74\" font-size=\"10\">Peak Plasma 75–55 km</text><text x=\"28\" y=\"140\" fill=\"#94a3b8\" font-size=\"9\">126 km</text><text x=\"264\" y=\"140\" fill=\"#94a3b8\" font-size=\"9\">12 km</text></svg>",
                ),
                EncyclopediaLocusSpec(
                    91007L, "grove.encyc.10.astronomy_reentry_graphics.7", "Vol.X §7 Unified Pinhole Camera & Zero-Allocation Frustum Culling", "ARTICLE", 7, "FC",
                    "§7. Shared Camera Math Across Software & GPU Backends — Passing identical eye, forward, right, up, and focal-length values into both Canvas Software 3D+ and OpenGL ES shaders keeps celestial domes, terrain, fauna, and vehicles perfectly locked while rejecting off-screen spheres with zero GC churn.",
                    dependsOnNodeId = 90105L,
                    figureCaption = "Fig. X.7 — Conservative view-cone frustum culling around camera basis",
                    figureSvg = "<svg viewBox=\"0 0 320 150\" xmlns=\"http://www.w3.org/2000/svg\"><rect width=\"320\" height=\"150\" fill=\"#071422\"/><polygon points=\"46,75 278,24 278,126\" fill=\"#0ea5e922\" stroke=\"#38bdf8\" stroke-width=\"1.5\"/><circle cx=\"46\" cy=\"75\" r=\"5\" fill=\"#facc15\"/><circle cx=\"206\" cy=\"68\" r=\"10\" fill=\"#34d399\"/><circle cx=\"154\" cy=\"22\" r=\"9\" fill=\"#ef444466\" stroke=\"#f87171\"/><text x=\"22\" y=\"96\" fill=\"#facc15\" font-size=\"9\">Eye</text><text x=\"186\" y=\"92\" fill=\"#34d399\" font-size=\"9\">Visible</text><text x=\"134\" y=\"13\" fill=\"#f87171\" font-size=\"9\">Culled</text></svg>",
                ),
                EncyclopediaLocusSpec(
                    91008L, "grove.encyc.10.astronomy_reentry_graphics.8", "Vol.X §8 Hardware-Accelerated Canvas & Crease-Angle Smooth Normals", "ARTICLE", 8, "SN",
                    "§8. Direct Ganesh Rasterization & CAD Shading — Rendering directly onto Android's hardware-accelerated Canvas eliminates full-frame CPU bitmap blits while crease-angle vertex normal averaging (<= 42 deg threshold) preserves sharp mechanical edges alongside silky curved hulls.",
                    dependsOnNodeId = 90902L,
                    figureCaption = "Fig. X.8 — Crease-angle normal split (sharp corner vs smooth curve)",
                    figureSvg = "<svg viewBox=\"0 0 320 150\" xmlns=\"http://www.w3.org/2000/svg\"><rect width=\"320\" height=\"150\" fill=\"#071422\"/><path d=\"M42 110 L96 58 L148 110\" fill=\"none\" stroke=\"#f59e0b\" stroke-width=\"2\"/><line x1=\"96\" y1=\"58\" x2=\"76\" y2=\"34\" stroke=\"#facc15\" stroke-width=\"1.5\"/><line x1=\"96\" y1=\"58\" x2=\"116\" y2=\"34\" stroke=\"#facc15\" stroke-width=\"1.5\"/><path d=\"M192 106 Q240 44 288 106\" fill=\"none\" stroke=\"#38bdf8\" stroke-width=\"2\"/><line x1=\"240\" y1=\"75\" x2=\"240\" y2=\"34\" stroke=\"#7dd3fc\" stroke-width=\"1.5\"/><text x=\"46\" y=\"134\" fill=\"#f59e0b\" font-size=\"9\">Split (&gt;42°)</text><text x=\"198\" y=\"134\" fill=\"#38bdf8\" font-size=\"9\">Averaged (≤42°)</text></svg>",
                ),
            ),
        ),
    )

    @Synchronized
    fun ensureExpandedEncyclopediaSeeded(db: SQLiteDatabase) {
        runCatching {
            db.execSQL("CREATE TABLE IF NOT EXISTS grove_meta (key TEXT PRIMARY KEY, value TEXT NOT NULL);")
            var curRev: String? = null
            db.rawQuery("SELECT value FROM grove_meta WHERE key = ? LIMIT 1", arrayOf(META_ENCYCLOPEDIA_REV_KEY)).use { c ->
                if (c.moveToFirst()) curRev = c.getString(0)
            }
            val existingEncCount = db.rawQuery(
                "SELECT COUNT(*) FROM grove_works WHERE work_id LIKE 'grove.encyc.%'",
                null,
            ).use { c -> if (c.moveToFirst()) c.getLong(0) else 0L }

            if (curRev == META_ENCYCLOPEDIA_REV_VAL && existingEncCount >= ENCYCLOPEDIA_VOLUMES.size.toLong()) {
                return
            }

            val nowSec = 1775000000L
            db.beginTransaction()
            try {
                for (vol in ENCYCLOPEDIA_VOLUMES) {
                    val wVals = ContentValues()
                    wVals.put("work_id", vol.workId)
                    wVals.put("domain_code", vol.domainCode)
                    wVals.put("form_code", vol.formCode)
                    wVals.put("canonical_title", vol.canonicalTitle)
                    wVals.put("author", vol.author)
                    wVals.put("orig_lang", "eng")
                    wVals.put("era_year", vol.eraYear)
                    wVals.put("license_tag", "CC-BY-SA-4.0")
                    wVals.put("license_notes", "SenviaOS First-Principles Foundations-to-Frontiers Sovereign Encyclopedia")
                    db.insertWithOnConflict("grove_works", null, wVals, SQLiteDatabase.CONFLICT_REPLACE)

                    for (loc in vol.loci) {
                        val nVals = ContentValues()
                        nVals.put("node_id", loc.nodeId)
                        nVals.put("work_id", vol.workId)
                        nVals.putNull("parent_id")
                        nVals.put("locus_path", loc.locusPath)
                        nVals.put("short_ref", loc.shortRef)
                        nVals.put("node_kind", loc.nodeKind)
                        nVals.put("seq_order", loc.seqOrder)
                        nVals.put("alpha_prefix", loc.alphaPrefix)
                        db.insertWithOnConflict("locus_nodes", null, nVals, SQLiteDatabase.CONFLICT_REPLACE)

                        val vVals = ContentValues()

                        vVals.put("variant_id", loc.nodeId)

                        vVals.put("node_id", loc.nodeId)

                        vVals.put("lang_code", "eng")

                        vVals.put("nllb_code", "eng_Latn")

                        vVals.put("edition_code", "senvia_first_principles_r1")

                        vVals.put("provenance", "PRIMARY")

                        vVals.put("body_text", loc.bodyText)

                        vVals.put("body_bare", "")

                        vVals.put("created_utc", nowSec)
                        db.insertWithOnConflict("locus_variants", null, vVals, SQLiteDatabase.CONFLICT_REPLACE)

                        if (loc.dependsOnNodeId != null) {
                            val eVals = ContentValues()
                            eVals.put("src_node_id", loc.nodeId)
                            eVals.put("dst_node_id", loc.dependsOnNodeId)
                            eVals.put("edge_type", "DEPENDS_ON")
                            db.insertWithOnConflict("locus_edges", null, eVals, SQLiteDatabase.CONFLICT_IGNORE)
                        }
                        if (loc.figureCaption != null && loc.figureSvg != null) {
                            val fVals = ContentValues()
                            fVals.put("figure_id", loc.nodeId)
                            fVals.put("node_id", loc.nodeId)
                            fVals.put("caption", loc.figureCaption)
                            fVals.put("svg_payload", loc.figureSvg)
                            db.insertWithOnConflict("locus_figures", null, fVals, SQLiteDatabase.CONFLICT_REPLACE)
                        }
                    }
                }
                val mVals = ContentValues()
                mVals.put("key", META_ENCYCLOPEDIA_REV_KEY)
                mVals.put("value", META_ENCYCLOPEDIA_REV_VAL)
                db.insertWithOnConflict("grove_meta", null, mVals, SQLiteDatabase.CONFLICT_REPLACE)
                db.setTransactionSuccessful()
            } finally {
                db.endTransaction()
            }
        }
    }
}
