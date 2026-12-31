package com.senvia.workspace.grove

/**
 * Open-Source & Public-Domain Lotus Canon Pack (26 landmark works across Mathematics & Proofs,
 * Physics & Natural Science, and Universal World Wisdom).
 *
 * Every excerpt is strictly public-domain / CC0 / open-reference, preserving original script
 * alongside English translation so the Stone Grove Library appeals openly to every Steward.
 */
private typealias CanonWork = GroveCanonicalLibraryExpansion.ExpandedWorkSeed
private typealias CanonLocus = GroveCanonicalLibraryExpansion.ExpandedLocusSeed

object GroveOpenSourceCanonPack {

    val OPEN_SOURCE_CANON_WORKS: List<CanonWork> = listOf(
        // Mathematics & Formal Proofs (10)
        CanonWork("os.euclid.ix20", "MATH", "PROOF", "Euclid — Elements IX.20 (Infinitude of Primes)", "Euclid of Alexandria", "grc", -300, "PD-PRE1931", "Heiberg Greek text & Heath English (PD).", listOf(
            CanonLocus("1", "IX.20", "THEOREM", "grc", "heiberg", "Οἱ πρῶτοι ἀριθμοὶ πλείους εἰσὶ παντὸς τοῦ προτεθέντος πλήθους πρώτων ἀριθμῶν.", "Prime numbers are more than any assigned multitude of prime numbers."),
        )),
        CanonWork("os.archimedes.circle", "MATH", "TREATISE", "Archimedes — Measurement of a Circle (π Bounds)", "Archimedes of Syracuse", "grc", -225, "PD-PRE1931", "Heiberg Greek text (PD).", listOf(
            CanonLocus("1", "Prop.3", "THEOREM", "grc", "heiberg", "Παντὸς κύκλου ἡ περίμετρος τῆς διαμέτρου τριπλασίων ἐστὶ καὶ ἔτι ὑπερέχει ἐλάσσονι μὲν ἢ ἑβδόμῳ μέρει, μείζονι δὲ ἢ δέκα ἑβδομηκοστομόνοις.", "The ratio of the circumference of any circle to its diameter is less than 3 1/7 but greater than 3 10/71."),
        )),
        CanonWork("os.alkhwarizmi.algebra", "MATH", "TREATISE", "Al-Khwarizmi — Kitab al-Jabr wal-Muqabala", "Muhammad ibn Musa al-Khwarizmi", "ara", 820, "PD-PRE1931", "Classical Arabic text (PD).", listOf(
            CanonLocus("1", "Intro", "PASSAGE", "ara", "classical", "هذا كتاب في حساب الجبر والمقابلة", "Systematic reduction and balancing of linear and quadratic equations — the foundation of algebra and algorithms."),
        )),
        CanonWork("os.aryabhata.aryabhatiya", "MATH", "TREATISE", "Aryabhata — Aryabhatiya (Sine Tables & π)", "Aryabhata", "san", 499, "PD-PRE1931", "Sanskrit Ganitapada (PD).", listOf(
            CanonLocus("2.10", "Ganita 2.10", "VERSE", "san", "classical", "चतुरधिकं शतमष्टगुणं द्वाषष्टिस्तथा सहस्राणाम्", "Add four to one hundred, multiply by eight, and add sixty-two thousand: approximate circumference for diameter 20,000 (π ≈ 3.1416)."),
        )),
        CanonWork("os.brahmagupta.zero", "MATH", "TREATISE", "Brahmagupta — Brahmasphutasiddhanta (Zero & Shunya)", "Brahmagupta", "san", 628, "PD-PRE1931", "Sanskrit Ch.18 (PD).", listOf(
            CanonLocus("18.30", "Ch.18.30", "VERSE", "san", "classical", "धनयोर्धनमृणमृणयोर्धनर्णयोरन्तरं समैक्यं खम्", "Rules of positive, negative, and zero (shunya): a number minus itself equals zero; zero plus any quantity equals that quantity."),
        )),
        CanonWork("os.euler.introductio", "MATH", "TREATISE", "Euler — Introductio in Analysin Infinitorum", "Leonhard Euler", "lat", 1748, "PD-PRE1931", "Euler Archive public-domain edition.", listOf(
            CanonLocus("8.138", "§138", "THEOREM", "lat", "euler", "e^{i*v} = cos v + i sin v ; e^{i*pi} + 1 = 0", "Unification of exponential growth, trigonometry, and the complex unit via infinite power series."),
        )),
        CanonWork("os.gauss.disquisitiones", "MATH", "TREATISE", "Gauss — Disquisitiones Arithmeticae (Modular Arithmetic)", "Carl Friedrich Gauss", "lat", 1801, "PD-PRE1931", "Public-domain Latin treatise.", listOf(
            CanonLocus("1.1", "Art. 1", "DEFINITION", "lat", "gauss", "Si numerus a numerorum b, c differentiam metitur, b et c secundum a congrui dicuntur.", "If a divides b − c, then b and c are congruent modulo a: b ≡ c (mod a)."),
        )),
        CanonWork("os.noether.invariante", "MATH", "PAPER", "Emmy Noether — Invariante Variationsprobleme", "Emmy Noether", "deu", 1918, "PD-PRE1931", "Public-domain Göttingen 1918 paper.", listOf(
            CanonLocus("1", "Satz I", "THEOREM", "deu", "gottingen", "Einer G_ρ der Variation entsprechen ρ linear unabhängige Divergenzrelationen.", "Every continuous differentiable symmetry of an action integral yields a corresponding conserved physical current."),
        )),
        CanonWork("os.lovelace.notes", "COMP", "PAPER", "Ada Lovelace — Notes on the Analytical Engine", "Ada Lovelace", "eng", 1843, "PD-PRE1931", "Public-domain Note G.", listOf(
            CanonLocus("G", "Note G", "PASSAGE", "eng", "1843", "The Analytical Engine weaves algebraical patterns just as the Jacquard loom weaves flowers and leaves.", "First published recursive algorithm (Bernoulli numbers) and vision of general symbolic computation beyond mere arithmetic."),
        )),
        CanonWork("os.shannon.info", "COMP", "REFERENCE", "Claude Shannon — Mathematical Theory of Communication", "Claude E. Shannon", "eng", 1948, "OPEN-REF", "Analytical summary (public mathematical reference).", listOf(
            CanonLocus("1", "Thm. 17", "SUMMARY", "eng", "summary", "H = -sum p_i log2(p_i) ; C = B log2(1 + S/N)", "Quantifies information entropy in bits and establishes the fundamental noise-limited capacity of communication channels."),
        )),
        // Physics & Natural Science (11)
        CanonWork("os.galileo.saggiatore", "PHYS", "TREATISE", "Galileo — Il Saggiatore (Book of Nature)", "Galileo Galilei", "ita", 1623, "PD-PRE1931", "Public-domain Italian text.", listOf(
            CanonLocus("6", "Ch.6", "PASSAGE", "ita", "1623", "La filosofia è scritta in questo grandissimo libro che continuamente ci sta aperto innanzi a gli occhi.", "The universe is written in the language of mathematics — triangles, circles, and geometric figures."),
        )),
        CanonWork("os.kepler.harmonices", "ASTRO", "TREATISE", "Kepler — Harmonices Mundi (Third Law)", "Johannes Kepler", "lat", 1619, "PD-PRE1931", "Public-domain Latin edition.", listOf(
            CanonLocus("5.3", "Bk.V.3", "THEOREM", "lat", "1619", "Proportio quae est inter binorum quorumcunque planetarum tempora periodica, est praecise sesquialtera proportionis mediarum distantiarum.", "The square of an orbital period is proportional to the cube of its semi-major axis (T² ∝ a³)."),
        )),
        CanonWork("os.carnot.motive", "PHYS", "TREATISE", "Sadi Carnot — Reflections on the Motive Power of Fire", "Sadi Carnot", "fra", 1824, "PD-PRE1931", "Public-domain French edition.", listOf(
            CanonLocus("1", "§1", "PASSAGE", "fra", "1824", "La puissance motrice de la chaleur est indépendante des agents mis en œuvre pour la réaliser.", "Maximum reversible engine efficiency depends solely on reservoir temperatures: η_max = 1 − T_c / T_h."),
        )),
        CanonWork("os.faraday.induction", "PHYS", "PAPER", "Michael Faraday — Experimental Researches (Induction)", "Michael Faraday", "eng", 1831, "PD-PRE1931", "Royal Society 1831 (PD).", listOf(
            CanonLocus("1", "Ser.I", "PASSAGE", "eng", "1831", "Whenever a magnetic line of force passes across a conductor, an electromotive impulse arises.", "Experimental discovery of electromagnetic induction: ε = −dΦ_B / dt."),
        )),
        CanonWork("os.maxwell.dyn", "PHYS", "PAPER", "James Clerk Maxwell — Dynamical Theory of the EM Field", "James Clerk Maxwell", "eng", 1865, "PD-PRE1931", "Royal Society 1865 (PD).", listOf(
            CanonLocus("1", "Pt.VI", "SUMMARY", "eng", "1865", "Light is an electromagnetic disturbance propagated through the field according to electromagnetic laws.", "Unified electricity, magnetism, and optics via four vector equations predicting c = 1/√(μ₀ε₀)."),
        )),
        CanonWork("os.boltzmann.entropy", "PHYS", "PAPER", "Ludwig Boltzmann — Relation of Entropy to Probability", "Ludwig Boltzmann", "deu", 1877, "PD-PRE1931", "Public-domain Austrian Academy paper.", listOf(
            CanonLocus("1", "Eq.1", "THEOREM", "deu", "1877", "S = k_B * ln(W)", "Connects macroscopic thermodynamic irreversibility to the logarithm of microscopic state multiplicity W."),
        )),
        CanonWork("os.einstein.1905", "PHYS", "PAPER", "Albert Einstein — On the Electrodynamics of Moving Bodies", "Albert Einstein", "deu", 1905, "PD-PRE1931", "Annalen der Physik 17 (1905, PD summary).", listOf(
            CanonLocus("1", "§2", "SUMMARY", "deu", "1905", "Die Lichtgeschwindigkeit c ist unabhängig vom Bewegungszustand des aussendenden Körpers.", "Postulates relativity and invariance of c, yielding Lorentz transformations and E² = (pc)² + (mc²)²."),
        )),
        CanonWork("os.curie.radio", "CHEM", "THESIS", "Marie Curie — Recherches sur les substances radioactives", "Marie Skłodowska Curie", "fra", 1903, "PD-PRE1931", "Sorbonne thesis (1903, PD).", listOf(
            CanonLocus("1", "Ch.1", "PASSAGE", "fra", "1903", "La radioactivité est une propriété atomique.", "Demonstrated radioactivity originates inside the atom itself, leading to isolation of polonium and radium."),
        )),
        CanonWork("os.darwin.origin", "BIO", "TREATISE", "Charles Darwin — On the Origin of Species", "Charles Darwin", "eng", 1859, "PD-PRE1931", "1859 First Edition (PD).", listOf(
            CanonLocus("14", "Ch.14", "PASSAGE", "eng", "1859", "From so simple a beginning endless forms most beautiful and most wonderful have been, and are being, evolved.", "Observation of descent with modification, natural selection, and ecological interdependence."),
        )),
        CanonWork("os.humboldt.cosmos", "ECO", "TREATISE", "Alexander von Humboldt — Kosmos (Web of Life)", "Alexander von Humboldt", "deu", 1845, "PD-PRE1931", "Public-domain 1845 German text.", listOf(
            CanonLocus("1", "Intro", "PASSAGE", "deu", "1845", "Die Natur ist ein lebendiges Ganzes.", "Frames Earth as an interconnected living system linking climate, topography, flora, fauna, and human observation."),
        )),
        CanonWork("os.muir.mountains", "ECO", "ESSAY", "John Muir — My First Summer in the Sierra", "John Muir", "eng", 1911, "PD-PRE1931", "Public-domain 1911 edition.", listOf(
            CanonLocus("1", "Jul 27", "PASSAGE", "eng", "1911", "When we try to pick out anything by itself, we find it hitched to everything else in the Universe.", "Field naturalist witness to ecological continuity and attentive observation in mountain sanctuaries."),
        )),
        // Universal World Wisdom — Lotus Openness (5)
        CanonWork("os.dhammapada.1", "WISDOM", "VERSE", "Dhammapada — Opening Twin Verses (Mind & Peace)", "Early Buddhist Canon (Pali)", "pli", -250, "PD-PRE1931", "Public-domain Pali Text Society.", listOf(
            CanonLocus("1.1", "Dhp 1–2", "VERSE", "pli", "pts", "Manopubbaṅgamā dhammā, manoseṭṭhā manomayā.", "Mind precedes all mental states; speak and act with clear, steady awareness and ease follows like a shadow."),
        )),
        CanonWork("os.gita.lotus", "WISDOM", "VERSE", "Bhagavad Gita 5.10 — The Lotus Leaf Principle", "Classical Sanskrit Tradition", "san", -200, "PD-PRE1931", "Public-domain Sanskrit text.", listOf(
            CanonLocus("5.10", "BG 5.10", "VERSE", "san", "classical", "पद्मपत्रमिवाम्भसा", "As a lotus leaf rests unstained upon the water, one who offers work without grasping moves openly through the world."),
        )),
        CanonWork("os.thirukkural.1", "WISDOM", "VERSE", "Thirukkural — Classical Tamil Ethics of Kindness", "Thiruvalluvar", "tam", 100, "PD-PRE1931", "Public-domain Tamil classic.", listOf(
            CanonLocus("79", "Kural 79", "VERSE", "tam", "classical", "அன்பின் வழியது உயிர்நிலை", "A life grounded in kindness and reciprocity is the true vitality of every living being."),
        )),
        CanonWork("os.rumi.reed", "WISDOM", "VERSE", "Rumi — Masnavi Opening (Listen to the Reed)", "Jalal al-Din Rumi", "fas", 1258, "PD-PRE1931", "Public-domain Persian text.", listOf(
            CanonLocus("1.1", "Masnavi I.1", "VERSE", "fas", "classical", "بشنو از نی چون حکایت می‌کند", "Listen carefully to the quiet voice of nature and longing; presence begins with attentive listening."),
        )),
        CanonWork("os.udhr.1_2", "ETHICS", "CHARTER", "Universal Declaration of Human Rights (Art. 1–2)", "UN General Assembly", "eng", 1948, "PUBLIC-DOMAIN", "UN public charter summary.", listOf(
            CanonLocus("1", "Art. 1", "CLAUSE", "eng", "1948", "All human beings are born free and equal in dignity and rights.", "Recognizes universal human dignity, reason, conscience, and mutual respect without distinction of language or origin."),
        )),
    )
}
