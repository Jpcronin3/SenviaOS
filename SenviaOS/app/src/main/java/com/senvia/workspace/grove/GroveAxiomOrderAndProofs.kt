package com.senvia.workspace.grove

import java.util.Locale

/**
 * Rigorous Operational Order for the 18,000+ Axiom Corpus, Proof-Backed Physics & Mathematics
 * Compendium (36 laws/theorems with proof sketches and public references), and consistent
 * 33-language system terminology matching every code in SenviaLocaleManager.ALL_LANGUAGES.
 */
object GroveAxiomOrderAndProofs {

    enum class AxiomOperationClass(
        val orderIndex: Int,
        val code: String,
        val englishTitle: String,
        val operationsSummary: String,
    ) {
        LOGIC_AND_SETS(1, "OP_01", "01 • Logic, Proof & Sets", "Identity, implication, quantifiers, induction, set algebra"),
        ALGEBRA_AND_NUMBER_THEORY(2, "OP_02", "02 • Numbers, Rings & Linear Ops", "Field axioms, primes, exp/ln, eigenvalues, inner products"),
        GEOMETRY_AND_TOPOLOGY(3, "OP_03", "03 • Geometry, Dodecagram & Topology", "Euclidean metrics, trig, pi, {12/5}, polyhedra, curvature"),
        CALCULUS_AND_ANALYSIS(4, "OP_04", "04 • Calculus & Spectral Analysis", "Limits, derivatives, integrals, Stokes/Green, Fourier"),
        METROLOGY_AND_DIMENSIONS(5, "OP_05", "05 • SI Base Units & Uncertainty", "7-D SI homogeneity, Buckingham Pi, error propagation"),
        CLASSICAL_AND_FIELD_PHYSICS(6, "OP_06", "06 • Mechanics, Waves, Fluids & EM", "Newton, Lagrange, Navier-Stokes, Thermo, Maxwell, optics"),
        RELATIVITY_AND_QUANTUM(7, "OP_07", "07 • Relativity, Quantum & Stat-Mech", "Lorentz, Einstein field eqs, Schrödinger, uncertainty, entropy"),
        CHEMISTRY_BIOLOGY_CONTROL(8, "OP_08", "08 • Chem, Bio, Info & Control", "Gibbs/Nernst, kinetics, Shannon entropy, Lyapunov/PID"),
    }

    data class CanonicalLawProofEntry(
        val id: String,
        val opClass: AxiomOperationClass,
        val title: String,
        val formula: String,
        val proofSketch: String,
        val publicReference: String,
    )

    data class OrderedAxiomPage(
        val totalCorpus: Int,
        val matchedCount: Int,
        val pageIndex: Int,
        val totalPages: Int,
        val items: List<GroveAxiomCatalog.AxiomSpec>,
    )

    fun classifyAxiomOperation(domain: String): AxiomOperationClass {
        val d = domain.lowercase(Locale.US)
        return when {
            d.startsWith("foundation.logic") -> AxiomOperationClass.LOGIC_AND_SETS
            d.startsWith("foundation.algebra") -> AxiomOperationClass.ALGEBRA_AND_NUMBER_THEORY
            d.startsWith("foundation.geometry") -> AxiomOperationClass.GEOMETRY_AND_TOPOLOGY
            d.startsWith("foundation.calculus") -> AxiomOperationClass.CALCULUS_AND_ANALYSIS
            d.startsWith("foundation.si_units") -> AxiomOperationClass.METROLOGY_AND_DIMENSIONS
            d.startsWith("physics.modern") -> AxiomOperationClass.RELATIVITY_AND_QUANTUM
            d.startsWith("physics.") || d.startsWith("eng.thermal") || d.startsWith("eng.fluids") ||
                d.startsWith("eng.structural") || d.startsWith("eng.composites") ||
                d.startsWith("eng.electromagnetics") || d.startsWith("eng.emi") ||
                d.startsWith("eng.electric") || d.startsWith("eng.electromech") ||
                d.startsWith("eng.electronics") || d.startsWith("eng.power") ||
                d.startsWith("eng.rf") -> AxiomOperationClass.CLASSICAL_AND_FIELD_PHYSICS
            else -> AxiomOperationClass.CHEMISTRY_BIOLOGY_CONTROL
        }
    }

    fun orderedOperationalCounts(
        axioms: List<GroveAxiomCatalog.AxiomSpec> = GroveAxiom18kPackageEngine.cached18000Corpus,
    ): List<Pair<AxiomOperationClass, Int>> {
        val counts = IntArray(AxiomOperationClass.values().size)
        for (ax in axioms) {
            val op = classifyAxiomOperation(ax.domain)
            counts[op.ordinal]++
        }
        return AxiomOperationClass.values().map { it to counts[it.ordinal] }
    }

    fun queryOrderedAxioms(
        axioms: List<GroveAxiomCatalog.AxiomSpec> = GroveAxiom18kPackageEngine.cached18000Corpus,
        opClass: AxiomOperationClass? = null,
        query: String = "",
        pageIndex: Int = 0,
        pageSize: Int = 50,
    ): OrderedAxiomPage {
        val q = query.trim().lowercase(Locale.US)
        val filtered = ArrayList<Pair<Int, GroveAxiomCatalog.AxiomSpec>>(1024)
        for (ax in axioms) {
            val cls = classifyAxiomOperation(ax.domain)
            if (opClass != null && cls != opClass) continue
            if (q.isNotEmpty()) {
                val hay = "${ax.id} ${ax.title} ${ax.domain} ${ax.symbolicRepr} ${ax.bodyText}".lowercase(Locale.US)
                if (q !in hay) continue
            }
            filtered.add(cls.orderIndex to ax)
        }
        filtered.sortWith(compareBy({ it.first }, { it.second.id }))
        val safeSize = pageSize.coerceIn(10, 200)
        val totalMatched = filtered.size
        val totalPages = if (totalMatched == 0) 1 else ((totalMatched + safeSize - 1) / safeSize)
        val safePage = pageIndex.coerceIn(0, totalPages - 1)
        val sIdx = safePage * safeSize
        val eIdx = minOf(totalMatched, sIdx + safeSize)
        val slice = if (sIdx < eIdx) filtered.subList(sIdx, eIdx).map { it.second } else emptyList()
        return OrderedAxiomPage(axioms.size, totalMatched, safePage, totalPages, slice)
    }

    /**
     * 36 Canonical Mathematical Theorems & Physical Laws with Proof Sketches & Public References.
     */
    val CANONICAL_LAWS_WITH_PROOFS: List<CanonicalLawProofEntry> = listOf(
        // 01 Logic & Sets (3)
        CanonicalLawProofEntry("law:logic-induction", AxiomOperationClass.LOGIC_AND_SETS, "Contrapositive & Mathematical Induction", "P(0) ∧ ∀k(P(k)⇒P(k+1)) ⇒ ∀n∈ℕ P(n)", "Suppose S={n∈ℕ : ¬P(n)} is nonempty. By Well-Ordering, S has least element m. m≠0 since P(0) holds; thus m−1∉S so P(m−1) holds, forcing P(m) — contradiction.", "Peano (1889); NIST DLMF; Open Logic Project"),
        CanonicalLawProofEntry("law:logic-cantor", AxiomOperationClass.LOGIC_AND_SETS, "Cantor Diagonal Uncountability", "|ℝ| > |ℕ|  (no surjection f: ℕ → [0,1])", "Given any sequence (x_n), construct y∈[0,1] whose n-th decimal digit differs from the n-th digit of x_n (avoiding 0/9 ambiguity). Then y≠x_n for all n.", "Cantor (1891); Open Logic Project (CC BY 4.0)"),
        CanonicalLawProofEntry("law:logic-godel-tarski", AxiomOperationClass.LOGIC_AND_SETS, "Formal Incompleteness & Undefinability Boundary", "Consistent F ⊇ Q ⇒ ∃G: F ⊬ G ∧ F ⊬ ¬G", "Diagonal lemma builds self-referential sentence G ↔ ¬Prov_F(⌜G⌝). If F proves G, inconsistency follows; if F is ω-consistent, F cannot prove ¬G. Keep epistemic humility in formal systems.", "Gödel (1931); Tarski (1936); Stanford SEP"),
        // 02 Numbers, Rings & Linear Ops (5)
        CanonicalLawProofEntry("law:num-euclid-primes", AxiomOperationClass.ALGEBRA_AND_NUMBER_THEORY, "Infinitude of Primes (Euclid IX.20)", "∀ finite P={p_1..p_k}, ∃ prime q ∉ P", "Set N = (∏ p_i) + 1. Since N > 1 it has a prime divisor q. If q were in P, q would divide both ∏p_i and N, hence divide 1 — impossible.", "Euclid, Elements IX.20 (PD); Perseus Digital Library"),
        CanonicalLawProofEntry("law:num-fta", AxiomOperationClass.ALGEBRA_AND_NUMBER_THEORY, "Fundamental Theorem of Arithmetic", "∀n ≥ 2, n = ∏ p_i^{e_i} uniquely up to order", "Existence follows by strong induction. Uniqueness follows from Euclid's Lemma: if p | ab then p | a or p | b (via Bézout's identity ax+by=1).", "Euclid VII.30; Gauss, Disquisitiones Arithmeticae (1801, PD)"),
        CanonicalLawProofEntry("law:alg-cauchy-schwarz", AxiomOperationClass.ALGEBRA_AND_NUMBER_THEORY, "Cauchy-Schwarz Inequality", "|⟨u, v⟩|² ≤ ⟨u, u⟩⟨v, v⟩", "For any scalar t, 0 ≤ ⟨u − tv, u − tv⟩. Setting t = ⟨u,v⟩/⟨v,v⟩ (for v≠0) yields 0 ≤ ‖u‖² − |⟨u,v⟩|²/‖v‖².", "Cauchy (1821); Schwarz (1888); NIST DLMF §1.11"),
        CanonicalLawProofEntry("law:alg-spectral", AxiomOperationClass.ALGEBRA_AND_NUMBER_THEORY, "Spectral Theorem (Real Symmetric Operators)", "A = Aᵀ ⇒ A = Q Λ Qᵀ  (λ_i ∈ ℝ)", "Eigenvalues satisfy λ‖v‖² = v*Av = (Av)*v = λ̄‖v‖², so λ∈ℝ. Eigenspaces for distinct λ are orthogonal; induction on the orthogonal complement completes diagonalization.", "Axler / Strang OpenCourseWare (CC BY-NC-SA)"),
        CanonicalLawProofEntry("law:alg-euler-id", AxiomOperationClass.ALGEBRA_AND_NUMBER_THEORY, "Euler Formula & Identity", "e^{iθ} = cos θ + i sin θ ; e^{iπ} + 1 = 0", "Substitute iθ into the absolutely convergent Maclaurin series of exp(z): even terms yield ∑(−1)^k θ^{2k}/(2k)! = cos θ, odd terms yield i·∑(−1)^k θ^{2k+1}/(2k+1)! = i sin θ.", "Euler, Introductio (1748, PD); NIST DLMF §4.14"),
        // 03 Geometry & Topology (5)
        CanonicalLawProofEntry("law:geo-pythagoras", AxiomOperationClass.GEOMETRY_AND_TOPOLOGY, "Pythagorean Theorem (Euclid I.47)", "a² + b² = c²", "In an inner-product space with u ⊥ v, ‖u+v‖² = ⟨u+v, u+v⟩ = ‖u‖² + 2⟨u,v⟩ + ‖v‖² = ‖u‖² + ‖v‖². Geometrically, altitude drops yield two similar right triangles.", "Euclid I.47 (PD); Zhoubi Suanjing (PD)"),
        CanonicalLawProofEntry("law:geo-cosines", AxiomOperationClass.GEOMETRY_AND_TOPOLOGY, "Law of Cosines", "c² = a² + b² − 2ab cos γ", "Expand ‖u − v‖² = ‖u‖² + ‖v‖² − 2⟨u,v⟩ and substitute ⟨u,v⟩ = ab cos γ.", "Euclid II.12–13; al-Kashi (1427, PD)"),
        CanonicalLawProofEntry("law:geo-archimedes-pi", AxiomOperationClass.GEOMETRY_AND_TOPOLOGY, "Archimedean π Bounds", "n sin(π/n) < π < n tan(π/n)", "Inscribe and circumscribe regular n-gons on the unit circle; circumference 2π is strictly bracketed by perimeter bounds, tightening via half-angle recurrences (n=96 gives 223/71 < π < 22/7).", "Archimedes, Measurement of a Circle (PD)"),
        CanonicalLawProofEntry("law:geo-euler-poly", AxiomOperationClass.GEOMETRY_AND_TOPOLOGY, "Euler Polyhedral Formula & 3D Dodecagram", "V − E + F = 2  (Icosahedron: 12−30+20 = 2)", "Remove one face to flatten onto ℝ²; removing edges joining distinct faces preserves V−E+F, while contracting boundary trees preserves V−E, ending at a single triangle (3−3+1=1). For {12/5}, gcd(12,5)=1 gives one unbroken 12-star cycle.", "Euler (1758, PD); Coxeter Regular Polytopes"),
        CanonicalLawProofEntry("law:geo-gauss-bonnet", AxiomOperationClass.GEOMETRY_AND_TOPOLOGY, "Gauss-Bonnet Theorem", "∬_M K dA + ∫_∂M k_g ds = 2π χ(M)", "Triangulate surface M; each geodesic triangle has angle excess ∬K dA = α+β+γ−π. Summing over all F faces cancels interior angles around V vertices and edges, leaving 2π(V−E+F).", "Gauss (1827); Bonnet (1848); Open differential geometry"),
        // 04 Calculus & Analysis (5)
        CanonicalLawProofEntry("law:calc-ftc", AxiomOperationClass.CALCULUS_AND_ANALYSIS, "Fundamental Theorem of Calculus", "d/dx ∫_a^x f(t)dt = f(x) ; ∫_a^b F'(t)dt = F(b)−F(a)", "By the Mean Value Theorem on [x, x+h], ∫_x^{x+h} f(t)dt = f(c_h)·h for some c_h∈[x,x+h]. Dividing by h and sending h→0 yields f(x) by continuity.", "Newton (1669); Leibniz (1684); OpenStax Calculus (CC BY)"),
        CanonicalLawProofEntry("law:calc-mvt", AxiomOperationClass.CALCULUS_AND_ANALYSIS, "Mean Value Theorem", "∃c∈(a,b): f'(c) = (f(b)−f(a))/(b−a)", "Apply Rolle's Theorem to g(x) = f(x) − [f(a) + ((f(b)−f(a))/(b−a))(x−a)], which satisfies g(a)=g(b)=0 and attains an interior extremum with g'(c)=0.", "Lagrange (1797); OpenStax Calculus (CC BY)"),
        CanonicalLawProofEntry("law:calc-taylor", AxiomOperationClass.CALCULUS_AND_ANALYSIS, "Taylor Theorem with Lagrange Remainder", "f(x) = ∑_{k=0}^n f^{(k)}(a)(x−a)^k/k! + f^{(n+1)}(ξ)(x−a)^{n+1}/(n+1)!", "Apply Cauchy's Mean Value Theorem (or repeated integration by parts) to the residual error function R_n(x) on [a,x].", "Taylor (1715); NIST DLMF §1.4"),
        CanonicalLawProofEntry("law:calc-stokes", AxiomOperationClass.CALCULUS_AND_ANALYSIS, "Generalized Stokes & Divergence Theorem", "∫_M dω = ∫_∂M ω  ;  ∭_V ∇·F dV = ∯_∂V F·n dS", "Partition domain into infinitesimal cells; interior shared boundary fluxes point oppositely and cancel pairwise, leaving only the outer boundary integral.", "Gauss (1813); Stokes (1854); OpenStax Calc Vol.3"),
        CanonicalLawProofEntry("law:calc-parseval", AxiomOperationClass.CALCULUS_AND_ANALYSIS, "Parseval / Plancherel Energy Conservation", "∫|f(t)|² dt = (1/2π) ∫|F(ω)|² dω", "The Fourier transform is a unitary operator on L²(ℝ) preserving the inner product ⟨f,g⟩; setting g=f equates time-domain and spectral energy.", "Parseval (1799); NIST DLMF §1.14"),
        // 05 Metrology & Dimensions (2)
        CanonicalLawProofEntry("law:si-buckingham", AxiomOperationClass.METROLOGY_AND_DIMENSIONS, "7-D SI Homogeneity & Buckingham Π Theorem", "N_Π = n − rank(D)  in ℤ⁷ [M,L,T,I,Θ,N,J]", "Equating unit exponent vectors forms a homogeneous linear system D·a = 0; by the rank-nullity theorem, its nullspace has dimension n − rank(D), generating dimensionless Π groups.", "Buckingham (1914); BIPM SI Brochure (9th ed., CC BY)"),
        CanonicalLawProofEntry("law:si-uncertainty", AxiomOperationClass.METROLOGY_AND_DIMENSIONS, "Quadrature Uncertainty Propagation", "σ_y = √(∑_i (∂f/∂x_i)² σ_{x_i}²)", "Linearize f(x+δ) − f(x) ≈ ∇f·δ; taking variance for uncorrelated errors (Cov(δ_i,δ_j)=0) yields the sum of weighted variances.", "JCGM 100:2008 (GUM); NIST TN 1297 (PD)"),
        // 06 Classical & Field Physics (9)
        CanonicalLawProofEntry("law:phys-newton", AxiomOperationClass.CLASSICAL_AND_FIELD_PHYSICS, "Newton's Laws & Momentum Conservation", "F = dp/dt ; ∑ F_ext = 0 ⇒ ∑ p_i = const", "For any isolated pair, F_12 = −F_21 (Third Law), so d/dt(p_1+p_2) = F_12 + F_21 = 0.", "Newton, Principia (1687, PD)"),
        CanonicalLawProofEntry("law:phys-lagrange", AxiomOperationClass.CLASSICAL_AND_FIELD_PHYSICS, "Euler-Lagrange Stationary Action", "δ∫(T−V)dt = 0 ⇒ d/dt(∂L/∂q̇) − ∂L/∂q = 0", "Vary q(t) → q(t)+εη(t) with η(t₁)=η(t₂)=0, integrate the η̇ term by parts, and apply the Fundamental Lemma of Calculus of Variations.", "Euler (1744); Lagrange (1788, PD)"),
        CanonicalLawProofEntry("law:phys-noether", AxiomOperationClass.CLASSICAL_AND_FIELD_PHYSICS, "Noether's Theorem (Symmetry → Conservation)", "δS = 0 under ε·Δq ⇒ d/dt(∑ (∂L/∂q̇_i)Δq_i) = 0", "For an infinitesimal continuous symmetry leaving L invariant, substitute Euler-Lagrange into dL = 0 to isolate the exact conserved current (time→energy, space→momentum, rotation→L).", "Emmy Noether (1918, PD); OpenStax / Tong Notes"),
        CanonicalLawProofEntry("law:phys-kepler", AxiomOperationClass.CLASSICAL_AND_FIELD_PHYSICS, "Kepler's Third Law from Gravity", "T² = (4π² / GM) a³", "For circular orbit of radius a, mv²/a = GMm/a² with v = 2πa/T yields T² = 4π²a³/(GM); elliptical generalization uses semi-major axis a via areal velocity L/(2m).", "Kepler (1619); Newton (1687, PD)"),
        CanonicalLawProofEntry("law:phys-bernoulli-ns", AxiomOperationClass.CLASSICAL_AND_FIELD_PHYSICS, "Bernoulli & Incompressible Navier-Stokes", "ρ(∂v/∂t + v·∇v) = −∇p + μ∇²v + f ; P+½ρv²+ρgz=const", "Apply Newton's Second Law to a differential fluid parcel combining pressure surface flux, viscous stress tensor, and body force; inviscid steady streamline projection yields Bernoulli.", "Bernoulli (1738); Navier (1822); Stokes (1845, PD)"),
        CanonicalLawProofEntry("law:phys-thermo-carnot", AxiomOperationClass.CLASSICAL_AND_FIELD_PHYSICS, "Thermodynamics Laws I & II + Carnot Bound", "dU = δQ − δW ; ΔS ≥ 0 ; η ≤ 1 − T_c/T_h", "A reversible Carnot cycle satisfies Q_h/T_h = Q_c/T_c, giving η_rev = 1−T_c/T_h. Any engine beating η_rev coupled to a reversed Carnot refrigerator would transfer net heat cold→hot with zero work, violating Clausius.", "Carnot (1824); Clausius (1865, PD)"),
        CanonicalLawProofEntry("law:phys-boltzmann", AxiomOperationClass.CLASSICAL_AND_FIELD_PHYSICS, "Boltzmann Entropy Formula", "S = k_B ln W", "Additivity of entropy S(A+B) = S(A)+S(B) paired with multiplicativity of independent microstates W(A+B) = W(A)·W(B) uniquely forces S(W) = k_B ln W for continuous monotonic S.", "Boltzmann (1877, PD); OpenStax Physics"),
        CanonicalLawProofEntry("law:phys-maxwell", AxiomOperationClass.CLASSICAL_AND_FIELD_PHYSICS, "Maxwell's Equations & Light Speed", "∇·E=ρ/ε₀, ∇·B=0, ∇×E=−∂B/∂t, ∇×B=μ₀J+μ₀ε₀∂E/∂t", "In vacuum (ρ=0, J=0), taking curl of Faraday's law and applying Ampere-Maxwell yields ∇²E = μ₀ε₀ ∂²E/∂t², a wave moving at c = 1/√(μ₀ε₀) ≈ 2.9979×10⁸ m/s.", "Maxwell (1865, PD); OpenStax Univ. Physics Vol.2"),
        CanonicalLawProofEntry("law:phys-snell-fermat", AxiomOperationClass.CLASSICAL_AND_FIELD_PHYSICS, "Snell's Law from Fermat Least Time", "n₁ sin θ₁ = n₂ sin θ₂", "Minimize optical transit time T(x) = n₁√(x²+h₁²)/c + n₂√((d−x)²+h₂²)/c by setting dT/dx = 0; directly yields n₁(x/r₁) = n₂((d−x)/r₂).", "Fermat (1662); Snell (1621, PD)"),
        // 07 Relativity & Quantum (5)
        CanonicalLawProofEntry("law:mod-lorentz", AxiomOperationClass.RELATIVITY_AND_QUANTUM, "Lorentz Invariance & Energy-Momentum", "E² = (pc)² + (mc²)²  ;  γ = 1/√(1−v²/c²)", "Preserving spacetime interval s² = c²t²−x²−y²−z² under boosts gives Lorentz factor γ; taking Minkowski norm of 4-momentum P^μ=(E/c, p) gives P_μP^μ = m²c².", "Einstein (1905, PD); Minkowski (1908, PD)"),
        CanonicalLawProofEntry("law:mod-einstein-gr", AxiomOperationClass.RELATIVITY_AND_QUANTUM, "Einstein Field Equations (GR)", "G_μν + Λg_μν = (8πG / c⁴) T_μν", "Vary the Einstein-Hilbert action ∫(R−2Λ)√(−g)d⁴x with respect to g^{μν}; contracted Bianchi identity ∇^μ G_μν = 0 automatically enforces local energy-momentum conservation ∇^μ T_μν = 0.", "Einstein (1915, PD); Carroll GR Notes (arXiv)"),
        CanonicalLawProofEntry("law:mod-planck-debroglie", AxiomOperationClass.RELATIVITY_AND_QUANTUM, "Planck-Einstein & de Broglie Relations", "E = hν = ħω  ;  λ = h / p", "Combining photon energy E=hν with relativistic massless dispersion E=pc gives p = h/λ, extended by de Broglie to matter waves via Lorentz covariance of 4-wavevector k^μ.", "Planck (1900); Einstein (1905); de Broglie (1924, PD)"),
        CanonicalLawProofEntry("law:mod-schrodinger", AxiomOperationClass.RELATIVITY_AND_QUANTUM, "Schrödinger Equation & Probability Unitarity", "iħ ∂ψ/∂t = Ĥψ  (Ĥ = Ĥ†)", "Hermiticity of Ĥ implies d/dt⟨ψ|ψ⟩ = (1/iħ)(⟨ψ|Ĥψ⟩ − ⟨Ĥψ|ψ⟩) = 0, guaranteeing total probability ∫|ψ|²d³x stays strictly equal to 1.", "Schrödinger (1926); MIT OCW 8.04 (CC BY-NC-SA)"),
        CanonicalLawProofEntry("law:mod-heisenberg", AxiomOperationClass.RELATIVITY_AND_QUANTUM, "Heisenberg-Robertson Uncertainty", "σ_x · σ_p ≥ ħ / 2", "Apply Cauchy-Schwarz to shifted Hermitian operators (A−⟨A⟩) and (B−⟨B⟩): σ_A²σ_B² ≥ |½⟨[A,B]⟩|². Substituting canonical commutator [x̂,p̂] = iħ yields σ_x σ_p ≥ ħ/2.", "Heisenberg (1927); Robertson (1929, PD)"),
        // 08 Chem, Bio, Info & Control (3)
        CanonicalLawProofEntry("law:cbio-gibbs-nernst", AxiomOperationClass.CHEMISTRY_BIOLOGY_CONTROL, "Gibbs Free Energy & Nernst Equation", "ΔG = ΔH − TΔS ; E = E° − (RT/zF) ln Q", "At constant T, P, ΔG = −T·ΔS_univ ≤ 0 defines spontaneous direction. Setting ΔG = −zFE = ΔG° + RT ln Q immediately derives the Nernst membrane/cell potential.", "Gibbs (1876); Nernst (1889, PD); OpenStax Chemistry"),
        CanonicalLawProofEntry("law:cbio-shannon", AxiomOperationClass.CHEMISTRY_BIOLOGY_CONTROL, "Shannon Entropy & Channel Capacity", "H = −∑ p_i log₂ p_i  ;  C = B log₂(1 + SNR)", "Khinchin uniqueness (continuity, maximality at uniform, grouping) isolates −∑p_i log₂ p_i; sphere packing in n=2BT dimensional signal-plus-noise space yields log₂(1 + S/N) bits per sample.", "Shannon (1948, Bell Syst. Tech. J., open ref)"),
        CanonicalLawProofEntry("law:cbio-lyapunov", AxiomOperationClass.CHEMISTRY_BIOLOGY_CONTROL, "Lyapunov Asymptotic Stability Criterion", "V(x)>0 (x≠0) ∧ V̇(x)≤−αV(x) ⇒ x(t)→0", "If positive-definite energy-like scalar V decreases exponentially along trajectories, Grönwall's lemma gives 0 ≤ V(x(t)) ≤ V(x₀)e^{−αt} → 0, proving convergence without explicit trajectory solving.", "Lyapunov (1892, PD); Åström & Murray Feedback (free PDF)"),
    )

    // Complete 33-language UI terminology map covering EVERY code in SenviaLocaleManager.ALL_LANGUAGES
    private val LOCALIZED_TERMS: Map<String, Map<String, String>> = mapOf(
        "en" to mapOf("origin" to "Origin", "dodecagram" to "Dodecagram", "proof" to "Proof", "reference" to "Reference", "equation" to "Equation", "ordered_axioms" to "Ordered Axioms (18,000+)", "origin_own" to "Your own (real world)", "dest_unspecified" to "Unspecified", "no_path" to "No path has been chosen.", "lotus_greeting" to "Welcome, Steward — open like the lotus to every person."),
        "es" to mapOf("origin" to "Origen", "dodecagram" to "Dodecagrama", "proof" to "Prueba", "reference" to "Referencia", "equation" to "Ecuación", "ordered_axioms" to "Axiomas ordenados (18.000+)", "origin_own" to "La tuya (mundo real)", "dest_unspecified" to "Sin especificar", "no_path" to "No se ha elegido ningún camino.", "lotus_greeting" to "Bienvenido, Guardián — abierto como el loto a cada persona."),
        "fr" to mapOf("origin" to "Origine", "dodecagram" to "Dodécagramme", "proof" to "Preuve", "reference" to "Référence", "equation" to "Équation", "ordered_axioms" to "Axiomes ordonnés (18 000+)", "origin_own" to "La vôtre (monde réel)", "dest_unspecified" to "Non précisée", "no_path" to "Aucun chemin n’a été choisi.", "lotus_greeting" to "Bienvenue, Gardien — ouvert comme le lotus à chacun."),
        "de" to mapOf("origin" to "Ursprung", "dodecagram" to "Dodekagramm", "proof" to "Beweis", "reference" to "Referenz", "equation" to "Gleichung", "ordered_axioms" to "Geordnete Axiome (18.000+)", "origin_own" to "Ihr eigener Ort (reale Welt)", "dest_unspecified" to "Unbestimmt", "no_path" to "Kein Pfad wurde gewählt.", "lotus_greeting" to "Willkommen, Hüter — offen wie der Lotus für jeden Menschen."),
        "pt" to mapOf("origin" to "Origem", "dodecagram" to "Dodecagrama", "proof" to "Prova", "reference" to "Referência", "equation" to "Equação", "ordered_axioms" to "Axiomas ordenados (18.000+)", "origin_own" to "O seu próprio (mundo real)", "dest_unspecified" to "Não especificado", "no_path" to "Nenhum caminho foi escolhido.", "lotus_greeting" to "Bem-vindo, Guardião — aberto como o lótus a todos."),
        "it" to mapOf("origin" to "Origine", "dodecagram" to "Dodecagramma", "proof" to "Dimostrazione", "reference" to "Riferimento", "equation" to "Equazione", "ordered_axioms" to "Assiomi ordinati (18.000+)", "origin_own" to "La tua (mondo reale)", "dest_unspecified" to "Non specificata", "no_path" to "Nessun sentiero è stato scelto.", "lotus_greeting" to "Benvenuto, Custode — aperto come il loto a ogni persona."),
        "ja" to mapOf("origin" to "原点", "dodecagram" to "十二芒星", "proof" to "証明", "reference" to "出典", "equation" to "方程式", "ordered_axioms" to "体系化された公理 (18,000+)", "origin_own" to "あなた自身の場所（現実世界）", "dest_unspecified" to "未指定", "no_path" to "道はまだ選ばれていません。", "lotus_greeting" to "ようこそ、守り手 — 蓮のようにすべての人に開かれています。"),
        "ko" to mapOf("origin" to "기원", "dodecagram" to "십이각성", "proof" to "증명", "reference" to "참고문헌", "equation" to "방정식", "ordered_axioms" to "정렬된 공리 (18,000+)", "origin_own" to "당신의 실제 위치", "dest_unspecified" to "미지정", "no_path" to "아직 선택된 길이 없습니다.", "lotus_greeting" to "환영합니다, 수호자 — 연꽃처럼 모두에게 열려 있습니다."),
        "zh-CN" to mapOf("origin" to "原点", "dodecagram" to "十二芒星", "proof" to "证明", "reference" to "参考", "equation" to "方程", "ordered_axioms" to "有序公理库 (18,000+)", "origin_own" to "你所在之处（现实世界）", "dest_unspecified" to "未指定", "no_path" to "尚未选择路径。", "lotus_greeting" to "欢迎，守护者 — 如莲花般向每个人敞开。"),
        "zh-TW" to mapOf("origin" to "原點", "dodecagram" to "十二芒星", "proof" to "證明", "reference" to "參考", "equation" to "方程", "ordered_axioms" to "有序公理庫 (18,000+)", "origin_own" to "你所在之處（現實世界）", "dest_unspecified" to "未指定", "no_path" to "尚未選擇路徑。", "lotus_greeting" to "歡迎，守護者 — 如蓮花般向每個人敞開。"),
        "ar" to mapOf("origin" to "الأصل", "dodecagram" to "النجمة الاثني عشرية", "proof" to "برهان", "reference" to "مرجع", "equation" to "معادلة", "ordered_axioms" to "المسلمات المرتبة (18,000+)", "origin_own" to "موقعك الحقيقي", "dest_unspecified" to "غير محدد", "no_path" to "لم يُختر أي مسار بعد.", "lotus_greeting" to "مرحباً أيها القيّم — مفتوح كزهرة اللوتس لكل إنسان."),
        "hi" to mapOf("origin" to "मूल", "dodecagram" to "द्वादशकोण तारा", "proof" to "प्रमाण", "reference" to "संदर्भ", "equation" to "समीकरण", "ordered_axioms" to "क्रमबद्ध अभिगृहीत (18,000+)", "origin_own" to "आपका वास्तविक स्थान", "dest_unspecified" to "अनिर्दिष्ट", "no_path" to "कोई मार्ग नहीं चुना गया है।", "lotus_greeting" to "स्वागत है, संरक्षक — कमल की तरह सभी के लिए खुला।"),
        "ru" to mapOf("origin" to "Исток", "dodecagram" to "Додекаграмма", "proof" to "Доказательство", "reference" to "Источник", "equation" to "Уравнение", "ordered_axioms" to "Упорядоченные аксиомы (18 000+)", "origin_own" to "Ваше реальное место", "dest_unspecified" to "Не указано", "no_path" to "Путь ещё не выбран.", "lotus_greeting" to "Добро пожаловать, Хранитель — открыто для каждого, как лотос."),
        "he" to mapOf("origin" to "מקור", "dodecagram" to "דודקגרמה", "proof" to "הוכחה", "reference" to "מקור ביבליוגרפי", "equation" to "משוואה", "ordered_axioms" to "אקסיומות סדורות (18,000+)", "origin_own" to "המקום האמיתי שלך", "dest_unspecified" to "לא צוין", "no_path" to "טרם נבחרה דרך.", "lotus_greeting" to "ברוך הבא, שומר — פתוח כמו הלוטוס לכל אדם."),
        "yi" to mapOf("origin" to "מקור", "dodecagram" to "דאָדעקאַגראַם", "proof" to "באַווײַז", "reference" to "מקור־רעפֿערענץ", "equation" to "גלײַכונג", "ordered_axioms" to "געאָרדנטע אַקסיאָמען (18,000+)", "origin_own" to "דײַן אמתער אָרט", "dest_unspecified" to "ניט אָנגעגעבן", "no_path" to "קיין וועג איז ניט אויסגעקליבן געוואָרן.", "lotus_greeting" to "ברוך הבא, שומר — אָפֿן ווי דער לאָטוס פֿאַר יעדן."),
        "th" to mapOf("origin" to "จุดกำเนิด", "dodecagram" to "ดาวสิบสองแฉก", "proof" to "การพิสูจน์", "reference" to "อ้างอิง", "equation" to "สมการ", "ordered_axioms" to "สัจพจน์จัดลำดับ (18,000+)", "origin_own" to "ตำแหน่งจริงของคุณ", "dest_unspecified" to "ไม่ได้ระบุ", "no_path" to "ยังไม่ได้เลือกเส้นทาง", "lotus_greeting" to "ยินดีต้อนรับ ผู้ดูแล — เปิดกว้างดั่งดอกบัวสำหรับทุกคน"),
        "vi" to mapOf("origin" to "Khởi nguyên", "dodecagram" to "Thập nhị giác", "proof" to "Chứng minh", "reference" to "Tham khảo", "equation" to "Phương trình", "ordered_axioms" to "Tiên đề có thứ tự (18.000+)", "origin_own" to "Vị trí thực của bạn", "dest_unspecified" to "Chưa xác định", "no_path" to "Chưa có con đường nào được chọn.", "lotus_greeting" to "Chào mừng, Người giữ gìn — rộng mở như đóa sen với mọi người."),
        "fil" to mapOf("origin" to "Pinagmulan", "dodecagram" to "Dodecagram", "proof" to "Patunay", "reference" to "Sanggunian", "equation" to "Ekwasyon", "ordered_axioms" to "Inayos na Aksyoma (18,000+)", "origin_own" to "Tunay mong lokasyon", "dest_unspecified" to "Hindi tinukoy", "no_path" to "Walang napiling landas.", "lotus_greeting" to "Maligayang pagdating, Tagapangalaga — bukas tulad ng lotus sa lahat."),
        "sw" to mapOf("origin" to "Asili", "dodecagram" to "Dodekagramu", "proof" to "Uthibitisho", "reference" to "Rejea", "equation" to "Mlinganyo", "ordered_axioms" to "Kanuni Zilizopangwa (18,000+)", "origin_own" to "Mahali pako halisi", "dest_unspecified" to "Haijabainishwa", "no_path" to "Hakuna njia iliyochaguliwa.", "lotus_greeting" to "Karibu, Mlinzi — wazi kama yungi kwa kila mtu."),
        "am" to mapOf("origin" to "መነሻ", "dodecagram" to "ዶዴካግራም", "proof" to "ማረጋገጫ", "reference" to "ማጣቀሻ", "equation" to "እኩልታ", "ordered_axioms" to "የተደራጁ አክሲዮሞች (18,000+)", "origin_own" to "ትክክለኛ ቦታዎ", "dest_unspecified" to "አልተገለጸም", "no_path" to "ምንም መንገድ አልተመረጠም።", "lotus_greeting" to "እንኳን ደህና መጡ፣ ጠባቂ — እንደ ሎተስ ለሁሉም ክፍት።"),
        "yo" to mapOf("origin" to "Orísun", "dodecagram" to "Dódékágírámù", "proof" to "Ẹ̀rí", "reference" to "Ìtọ́kasí", "equation" to "Ìdọ́gba", "ordered_axioms" to "Àwọn Àkísíọ́mù Tí A Tò (18,000+)", "origin_own" to "Ibùgbé rẹ gangan", "dest_unspecified" to "A kò sọ", "no_path" to "A kò tíì yan ọ̀nà kankan.", "lotus_greeting" to "Ẹ kú àbọ̀, Olùṣọ́ — ṣí sílẹ̀ bí òdòdó lótúsì fún gbogbo ènìyàn."),
        "zu" to mapOf("origin" to "Umsuka", "dodecagram" to "IDodekagram", "proof" to "Ubufakazi", "reference" to "Inkomba", "equation" to "Isibalo", "ordered_axioms" to "Izimiso Ezihleliwe (18,000+)", "origin_own" to "Indawo yakho yangempela", "dest_unspecified" to "Akuchaziwe", "no_path" to "Ayikho indlela ekhethiwe.", "lotus_greeting" to "Siyakwamukela, Mgcini — kuvulekile njengembali ye-lotus kubo bonke."),
        "ha" to mapOf("origin" to "Asali", "dodecagram" to "Dodekagram", "proof" to "Shaida", "reference" to "Madogara", "equation" to "Ma'auni", "ordered_axioms" to "Ka'idoji Masu Tsari (18,000+)", "origin_own" to "Ainihin wurinka", "dest_unspecified" to "Ba a fayyace ba", "no_path" to "Ba a zaɓi wata hanya ba.", "lotus_greeting" to "Barka da zuwa, Mai Kula — buɗaɗɗe kamar furen lotus ga kowa."),
        "nl" to mapOf("origin" to "Oorsprong", "dodecagram" to "Dodecagram", "proof" to "Bewijs", "reference" to "Bron", "equation" to "Vergelijking", "ordered_axioms" to "Geordende axioma's (18.000+)", "origin_own" to "Je eigen plek (echte wereld)", "dest_unspecified" to "Onbepaald", "no_path" to "Er is geen pad gekozen.", "lotus_greeting" to "Welkom, Hoeder — open als de lotus voor ieder mens."),
        "pl" to mapOf("origin" to "Źródło", "dodecagram" to "Dodekagram", "proof" to "Dowód", "reference" to "Źródło ref.", "equation" to "Równanie", "ordered_axioms" to "Uporządkowane aksjomaty (18 000+)", "origin_own" to "Twoje rzeczywiste miejsce", "dest_unspecified" to "Nieokreślony", "no_path" to "Nie wybrano jeszcze drogi.", "lotus_greeting" to "Witaj, Strażniku — otwarte jak lotos dla każdego."),
        "el" to mapOf("origin" to "Αρχή", "dodecagram" to "Δωδεκάγραμμα", "proof" to "Απόδειξη", "reference" to "Αναφορά", "equation" to "Εξίσωση", "ordered_axioms" to "Διατεταγμένα αξιώματα (18.000+)", "origin_own" to "Η πραγματική σου θέση", "dest_unspecified" to "Απροσδιόριστος", "no_path" to "Δεν έχει επιλεγεί μονοπάτι.", "lotus_greeting" to "Καλώς ήρθες, Φύλακα — ανοιχτό σαν τον λωτό σε όλους."),
        "sv" to mapOf("origin" to "Ursprung", "dodecagram" to "Dodekagram", "proof" to "Bevis", "reference" to "Referens", "equation" to "Ekvation", "ordered_axioms" to "Ordnade axiom (18 000+)", "origin_own" to "Din egen plats", "dest_unspecified" to "Ospecificerad", "no_path" to "Ingen väg har valts.", "lotus_greeting" to "Välkommen, Väktare — öppet som lotusblomman för alla."),
        "uk" to mapOf("origin" to "Витік", "dodecagram" to "Додекаграма", "proof" to "Доведення", "reference" to "Джерело", "equation" to "Рівняння", "ordered_axioms" to "Впорядковані аксіоми (18 000+)", "origin_own" to "Ваше реальне місце", "dest_unspecified" to "Не визначено", "no_path" to "Шлях ще не обрано.", "lotus_greeting" to "Вітаємо, Хранителю — відкрито, як лотос, для кожного."),
        "cs" to mapOf("origin" to "Původ", "dodecagram" to "Dodekagram", "proof" to "Důkaz", "reference" to "Reference", "equation" to "Rovnice", "ordered_axioms" to "Seřazené axiomy (18 000+)", "origin_own" to "Vaše skutečné místo", "dest_unspecified" to "Neurčeno", "no_path" to "Nebyla zvolena žádná cesta.", "lotus_greeting" to "Vítejte, Strážce — otevřeno jako lotos všem."),
        "ro" to mapOf("origin" to "Origine", "dodecagram" to "Dodecagramă", "proof" to "Demonstrație", "reference" to "Referință", "equation" to "Ecuație", "ordered_axioms" to "Axiome ordonate (18.000+)", "origin_own" to "Locul tău real", "dest_unspecified" to "Nespecificat", "no_path" to "Nu a fost aleasă nicio cale.", "lotus_greeting" to "Bine ai venit, Păstrător — deschis ca lotusul pentru fiecare."),
        "hu" to mapOf("origin" to "Eredet", "dodecagram" to "Dodekagram", "proof" to "Bizonyítás", "reference" to "Hivatkozás", "equation" to "Egyenlet", "ordered_axioms" to "Rendezett axiómák (18 000+)", "origin_own" to "A valós helyed", "dest_unspecified" to "Meghatározatlan", "no_path" to "Még nincs kiválasztott út.", "lotus_greeting" to "Üdvözlünk, Őrző — nyitott, mint a lótusz, mindenki felé."),
        "nb" to mapOf("origin" to "Opprinnelse", "dodecagram" to "Dodekagram", "proof" to "Bevis", "reference" to "Referanse", "equation" to "Ligning", "ordered_axioms" to "Ordnede aksiomer (18 000+)", "origin_own" to "Ditt eget sted", "dest_unspecified" to "Uspesifisert", "no_path" to "Ingen sti er valgt.", "lotus_greeting" to "Velkommen, Vokter — åpent som lotusen for alle."),
        "fi" to mapOf("origin" to "Alkuperä", "dodecagram" to "Dodekagrammi", "proof" to "Todistus", "reference" to "Viite", "equation" to "Yhtälö", "ordered_axioms" to "Järjestetyt aksioomat (18 000+)", "origin_own" to "Oma todellinen paikkasi", "dest_unspecified" to "Määrittelemätön", "no_path" to "Polkua ei ole valittu.", "lotus_greeting" to "Tervetuloa, Valvoja — avoin kuin lootus jokaiselle."),
    )

    val SUPPORTED_LANGUAGE_COUNT: Int get() = LOCALIZED_TERMS.size

    fun supportedLanguageCodes(): Set<String> = LOCALIZED_TERMS.keys

    fun localizedUiTerm(langCode: String, key: String): String {
        val pack = LOCALIZED_TERMS[langCode] ?: LOCALIZED_TERMS["en"]!!
        return pack[key] ?: LOCALIZED_TERMS["en"]?.get(key) ?: key
    }

    fun localizedOpClassName(langCode: String, op: AxiomOperationClass): String {
        if (langCode == "en") return op.englishTitle
        val prefix = String.format(Locale.US, "%02d • ", op.orderIndex)
        return when (langCode) {
            "es" -> prefix + listOf("Lógica y conjuntos", "Álgebra y números", "Geometría y topología", "Cálculo y análisis", "Unidades SI", "Física clásica", "Relatividad y cuántica", "Química, bio y control")[op.ordinal]
            "fr" -> prefix + listOf("Logique et ensembles", "Algèbre et nombres", "Géométrie et topologie", "Calcul et analyse", "Unités SI", "Physique classique", "Relativité et quantique", "Chimie, bio et contrôle")[op.ordinal]
            "de" -> prefix + listOf("Logik & Mengen", "Algebra & Zahlen", "Geometrie & Topologie", "Analysis & Spektral", "SI-Einheiten", "Klassische Physik", "Relativität & Quanten", "Chemie, Bio & Regelung")[op.ordinal]
            "ja" -> prefix + listOf("論理と集合", "数論と線形作用素", "幾何学と位相", "微積分と解析", "SI基本単位", "古典物理学", "相対論と量子", "化学・生物・制御")[op.ordinal]
            "ko" -> prefix + listOf("논리와 집합", "수론과 선형연산자", "기하학과 위상", "미적분과 해석", "SI 기본단위", "고전물리학", "상대성과 양자", "화학·생물·제어")[op.ordinal]
            "zh-CN", "zh-TW" -> prefix + listOf("逻辑与集合", "数论与代数", "几何与拓扑", "微积分与分析", "SI 单位制", "经典物理", "相对论与量子", "化学·生物·控制")[op.ordinal]
            "ar" -> prefix + listOf("المنطق والمجموعات", "الجبر والأعداد", "الهندسة والطوبولوجيا", "التفاضل والتكامل", "وحدات SI", "الفيزياء الكلاسيكية", "النسبية والكم", "الكيمياء والأحياء والتحكم")[op.ordinal]
            "he" -> prefix + listOf("לוגיקה וקבוצות", "אלגברה ומספרים", "גאומטריה וטופולוגיה", "חדו\"א ואנליזה", "יחידות SI", "פיזיקה קלאסית", "יחסות וקוונטים", "כימיה, ביולוגיה ובקרה")[op.ordinal]
            "yi" -> prefix + listOf("לאָגיק און קווצות", "אַלגעברע און נומערן", "געאָמעטריע און טאָפּאָלאָגיע", "קאַלקולוס און אַנאַליז", "SI איינהייטן", "קלאַסישע פֿיזיק", "רעלאַטיוויטעט און קוואַנטן", "כעמיע, ביאָלאָגיע און קאָנטראָל")[op.ordinal]
            "ru", "uk" -> prefix + listOf("Логика и множества", "Алгебра и числа", "Геометрия и топология", "Анализ и ряды", "Единицы СИ", "Классическая физика", "Относительность и квант", "Химия, био и управление")[op.ordinal]
            "hi" -> prefix + listOf("तर्क व समुच्चय", "बीजगणित व संख्याएँ", "ज्यामिति व सांस्थिति", "कलन व विश्लेषण", "SI मात्रक", "शास्त्रीय भौतिकी", "सापेक्षता व क्वांटम", "रसायन, जीव व नियंत्रण")[op.ordinal]
            else -> op.englishTitle
        }
    }

    fun formatLocalizedLawCard(langCode: String, entry: CanonicalLawProofEntry): String {
        val eqLbl = localizedUiTerm(langCode, "equation")
        val prLbl = localizedUiTerm(langCode, "proof")
        val rfLbl = localizedUiTerm(langCode, "reference")
        return buildString {
            appendLine("[${localizedOpClassName(langCode, entry.opClass)}] ${entry.title}")
            appendLine("$eqLbl: ${entry.formula}")
            appendLine("$prLbl: ${entry.proofSketch}")
            append("$rfLbl: ${entry.publicReference}")
        }
    }
}
