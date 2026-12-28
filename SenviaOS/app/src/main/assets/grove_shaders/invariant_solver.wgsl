// SenviaOS Canopy Invariant Solver — WGSL Compute Shader (v2.5.0)
// GPU-Accelerated Geometric Algebra Invariant Evaluation & Threshold Heuristics

struct StrokeGPU {
    p0: vec2<f32>,
    p1: vec2<f32>,
    dir: vec2<f32>,
    curvature_kappa: f32,
    pressure: f32,
};

struct ThresholdHeuristics {
    eps_tangent: f32,       // 0.035 (~10 deg)
    eps_ortho: f32,         // 0.045 (~3 deg)
    eps_real_closure: f32,  // 2.0 pixels
    eps_imaginary: f32,     // 25.0 pixels
    eps_curvature: f32,     // 0.05 curvature delta
    cluster_count: u32,
    _pad0: u32,
    _pad1: u32,
};

struct InvariantResultGPU {
    connection_type: u32,   // 0: Perfect, 1: Near, 2: Hyper, 3: Tangent, 4: Perp, 5: Parallel, 6: Collinear, 7: Curvature, 8: Angle
    dimensionality: u32,    // 0: Real, 1: Imaginary, 2: Hypercomplex, 3: Incomplete, 4: Reticule
    angle_glyph: u32,       // 0: None .. 6: Tri, 7: Diamond, 8: Rect, 9: Curv
    is_valid: u32,
    convergence_pt: vec2<f32>,
    displacement: vec2<f32>,
    quaternion: vec4<f32>,
    fault_severity: f32,
    bloom_factor: f32,
    angular_degrees: f32,
    curvature_kappa: f32,
};

@group(0) @binding(0) var<storage, read> strokes: array<StrokeGPU>;
@group(0) @binding(1) var<uniform> thresholds: ThresholdHeuristics;
@group(0) @binding(2) var<storage, read_write> results: array<InvariantResultGPU>;

// 2D Line Intersection Helper: p + t*r = q + u*s
fn intersect_lines_gpu(p0: vec2<f32>, d0: vec2<f32>, p1: vec2<f32>, d1: vec2<f32>, out_pt: ptr<function, vec2<f32>>) -> bool {
    let denom = d0.x * d1.y - d0.y * d1.x; // cross/wedge product
    if (abs(denom) < 1e-5) {
        return false;
    }
    let dp = p1 - p0;
    let t = (dp.x * d1.y - dp.y * d1.x) / denom;
    *out_pt = p0 + d0 * t;
    return true;
}

// Distance from point to line
fn dist_point_to_line_gpu(pt: vec2<f32>, line_p: vec2<f32>, line_d: vec2<f32>) -> f32 {
    let v = pt - line_p;
    return abs(v.x * line_d.y - v.y * line_d.x);
}

// ----------------------------------------------------------------------------
// Compute Kernel 1: Pairwise Invariant Evaluation with Threshold Heuristics
// ----------------------------------------------------------------------------
@compute @workgroup_size(64, 1, 1)
fn cs_solve_pairwise_invariants(@builtin(global_invocation_id) global_id: vec3<u32>) {
    let idx = global_id.x;
    let total_pairs = thresholds.cluster_count;
    if (idx >= total_pairs) {
        return;
    }

    let a = strokes[idx * 2u];
    let b = strokes[idx * 2u + 1u];

    var res: InvariantResultGPU;
    res.is_valid = 1u;
    res.quaternion = vec4<f32>(0.0, 0.0, 0.0, 1.0);
    res.fault_severity = 0.0;
    res.bloom_factor = 0.0;
    res.displacement = vec2<f32>(0.0, 0.0);
    res.curvature_kappa = a.curvature_kappa;

    let dot_prod = dot(a.dir, b.dir);
    let abs_dot = abs(dot_prod);
    let wedge = a.dir.x * b.dir.y - a.dir.y * b.dir.x;

    var inter_pt = vec2<f32>(0.0, 0.0);
    let has_inter = intersect_lines_gpu(a.p0, a.dir, b.p0, b.dir, &inter_pt);

    // Grade-0: Parallelism & Collinearity Threshold Heuristic
    if (abs_dot >= (1.0 - thresholds.eps_tangent) && !has_inter) {
        let dist = dist_point_to_line_gpu(b.p0, a.p0, a.dir);
        if (dist < thresholds.eps_real_closure) {
            res.connection_type = 6u; // Collinear
            res.dimensionality = 0u;  // Real
            res.angle_glyph = 0u;
            res.convergence_pt = (a.p0 + b.p0) * 0.5;
        } else {
            res.connection_type = 5u; // Parallel
            res.dimensionality = 0u;  // Real
            res.angle_glyph = 0u;
            res.convergence_pt = a.p0;
        }
        results[idx] = res;
        return;
    }

    // Grade-1: Tangency & Curvature Contact Threshold Heuristic
    if (abs_dot >= (1.0 - thresholds.eps_tangent)) {
        let delta_kappa = abs(a.curvature_kappa - b.curvature_kappa);
        if (delta_kappa < thresholds.eps_curvature && abs(a.curvature_kappa) > 0.01) {
            res.connection_type = 7u; // Curvature Contact
            res.dimensionality = 0u;  // Real
            res.angle_glyph = 9u;     // GLYPH_SHAPE_CURVATURE_CONTACT
        } else {
            res.connection_type = 3u; // Tangency
            res.dimensionality = 0u;  // Real
            res.angle_glyph = 1u;     // GLYPH_ANGLE_0_DEG
        }
        res.convergence_pt = select((a.p1 + b.p0) * 0.5, inter_pt, has_inter);
        results[idx] = res;
        return;
    }

    // Grade-2: Perpendicularity Threshold Heuristic
    if (abs_dot <= thresholds.eps_ortho) {
        res.connection_type = 4u; // Perpendicularity
        res.dimensionality = 0u;  // Real
        res.angle_glyph = 8u;     // GLYPH_SHAPE_RECTANGLE / Ortho Corner
        res.angular_degrees = 90.0;
        res.convergence_pt = select(a.p1, inter_pt, has_inter);
        results[idx] = res;
        return;
    }

    // Quantized Discrete Angle Families: 30, 45, 60, 120 deg
    let rad = atan2(abs(wedge), abs_dot);
    let deg = rad * (180.0 / 3.14159265);
    res.angular_degrees = deg;
    res.connection_type = 8u; // Discrete Angle
    res.dimensionality = 0u;
    res.convergence_pt = select(a.p1, inter_pt, has_inter);

    if (abs(deg - 30.0) < 5.0) {
        res.angle_glyph = 1u; // 30 deg
    } else if (abs(deg - 45.0) < 5.0) {
        res.angle_glyph = 7u; // GLYPH_SHAPE_DIAMOND (45 deg)
    } else if (abs(deg - 60.0) < 5.0) {
        res.angle_glyph = 6u; // GLYPH_SHAPE_TRIANGLE (60 deg)
    } else if (abs(deg - 120.0) < 6.0) {
        res.angle_glyph = 5u; // 120 deg
    } else {
        res.angle_glyph = 0u;
    }

    results[idx] = res;
}

// ----------------------------------------------------------------------------
// Compute Kernel 2: 3-Stroke Junction Triplet Convergence Solver (GPU Residual Loop)
// ----------------------------------------------------------------------------
@compute @workgroup_size(16, 1, 1)
fn cs_solve_triplet_convergence(@builtin(global_invocation_id) global_id: vec3<u32>) {
    let idx = global_id.x;
    if (idx >= thresholds.cluster_count) {
        return;
    }

    let base_idx = idx * 3u;
    let s0 = strokes[base_idx];
    let s1 = strokes[base_idx + 1u];
    let s2 = strokes[base_idx + 2u];

    var p12 = vec2<f32>(0.0, 0.0);
    var p23 = vec2<f32>(0.0, 0.0);
    var p31 = vec2<f32>(0.0, 0.0);

    let ok12 = intersect_lines_gpu(s0.p0, s0.dir, s1.p0, s1.dir, &p12);
    let ok23 = intersect_lines_gpu(s1.p0, s1.dir, s2.p0, s2.dir, &p23);
    let ok31 = intersect_lines_gpu(s2.p0, s2.dir, s0.p0, s0.dir, &p31);

    var res: InvariantResultGPU;
    res.is_valid = 1u;
    res.quaternion = vec4<f32>(0.0, 0.0, 0.0, 1.0);
    res.bloom_factor = 0.0;
    res.curvature_kappa = 0.0;

    if (!ok12 || !ok23 || !ok31) {
        res.connection_type = 5u; // Parallel
        res.dimensionality = 3u;  // Incomplete
        res.fault_severity = 1.0;
        res.angle_glyph = 0u;
        results[idx] = res;
        return;
    }

    // Residual loop between the 3 intersection points
    let d1 = length(p12 - p23);
    let d2 = length(p23 - p31);
    let d3 = length(p31 - p12);
    let max_disp = max(max(d1, d2), d3);
    let centroid = (p12 + p23 + p31) * (1.0 / 3.0);

    res.convergence_pt = centroid;

    if (max_disp <= thresholds.eps_real_closure) {
        // Real Closure: 3 strokes meet at one point
        res.connection_type = 0u; // Real Intersection
        res.dimensionality = 0u;  // Real
        res.displacement = vec2<f32>(0.0, 0.0);
        res.fault_severity = 0.0;
        res.angle_glyph = 6u;     // Triangle glyph
    } else {
        // Imaginary Closure: 3 strokes almost meet, returning displacement fault
        res.connection_type = 1u; // Imaginary Intersection
        res.dimensionality = 1u;  // Imaginary
        res.displacement = p12 - centroid;
        res.fault_severity = min(1.0, max_disp / thresholds.eps_imaginary);
        res.angle_glyph = 7u;     // Diamond glyph
    }

    results[idx] = res;
}
