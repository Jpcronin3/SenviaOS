// SenviaOS Canopy Compositor — WGPU Shader (v2.5.0)
// Maps CGeometricState uniform buffer to screen rendering with Reticule Surfaces,
// Angle Glyphs (Triangles, Diamonds, Rectangles), and Curvature Contact Visualization.

struct Uniforms {
    mvp: mat4x4<f32>,
    normal_matrix: mat4x4<f32>,
    displacement: vec4<f32>,
    color_tint: vec4<f32>,
    dimensional_params: vec4<f32>, // (dim_type, bloom_factor, fault_severity, z_order)
    temporal_params: vec4<f32>,    // (phase, phase_vel, coherence_R, anim_damping)
    glyph_params: vec4<f32>,       // (angle_glyph, glyph_scale, curvature_kappa, selection_curvature)
};

@group(0) @binding(0)
var<uniform> u: Uniforms;

struct VertexInput {
    @location(0) position: vec3<f32>,
    @location(1) uv: vec2<f32>,
};

struct VertexOutput {
    @builtin(position) clip_pos: vec4<f32>,
    @location(0) uv: vec2<f32>,
    @location(1) tint: vec4<f32>,
    @location(2) dim_type: f32,
    @location(3) bloom: f32,
    @location(4) phase: f32,
    @location(5) glyph_data: vec4<f32>,
};

@vertex
fn vs_main(in: VertexInput) -> VertexOutput {
    var out: VertexOutput;
    let displaced_pos = vec4<f32>(in.position + u.displacement.xyz, 1.0);
    out.clip_pos = u.mvp * displaced_pos;
    out.uv = in.uv;
    out.tint = u.color_tint;
    out.dim_type = u.dimensional_params.x;
    out.bloom = u.dimensional_params.y;
    out.phase = u.temporal_params.x;
    out.glyph_data = u.glyph_params;
    return out;
}

// Signed Distance Function (SDF) helpers for Angle Glyphs
fn sdf_equilateral_triangle(p: vec2<f32>, r: f32) -> f32 {
    let k = sqrt(3.0);
    var pt = vec2<f32>(abs(p.x) - r, p.y + r / k);
    if (pt.x + k * pt.y > 0.0) {
        pt = vec2<f32>(pt.x - k * pt.y, -k * pt.x - pt.y) * 0.5;
    }
    pt.x = pt.x - clamp(pt.x, -2.0 * r, 0.0);
    return -length(pt) * sign(pt.y);
}

fn sdf_diamond(p: vec2<f32>, r: f32) -> f32 {
    return (abs(p.x) + abs(p.y)) - r;
}

fn sdf_box(p: vec2<f32>, b: vec2<f32>) -> f32 {
    let d = abs(p) - b;
    return length(max(d, vec2<f32>(0.0))) + min(max(d.x, d.y), 0.0);
}

@fragment
fn fs_main(in: VertexOutput) -> @location(0) vec4<f32> {
    var base_color = in.tint;
    let p = in.uv - vec2<f32>(0.5, 0.5);
    let glyph_id = u32(in.glyph_data.x + 0.5);
    let glyph_scale = max(in.glyph_data.y, 0.2);
    let kappa = in.glyph_data.z;
    let sel_curvature = in.glyph_data.w;

    // ------------------------------------------------------------------------
    // 1. Dimensionality Type Shading
    // ------------------------------------------------------------------------

    // Dim type 1: Imaginary (error leak pulse)
    if (in.dim_type == 1.0) {
        let pulse = sin(in.uv.x * 20.0 + in.phase * 4.0) * 0.1;
        base_color = vec4<f32>(base_color.r + pulse, base_color.g, base_color.b, base_color.a);
    }
    // Dim type 2: Hypercomplex (bloom glow)
    else if (in.dim_type == 2.0) {
        let glow = in.bloom * 0.3;
        base_color = vec4<f32>(base_color.rgb + vec3<f32>(glow, glow, glow * 1.2), base_color.a);
    }
    // Dim type 3: Incomplete (ghosted)
    else if (in.dim_type == 3.0) {
        base_color = vec4<f32>(base_color.rgb * 0.7, base_color.a * 0.35);
    }
    // Dim type 4: Reticule Surface (Interactive Selection Window)
    else if (in.dim_type == 4.0) {
        // Active selection window styling:
        // Pulsing selection boundary and reticule corner brackets
        let edge_x = abs(p.x);
        let edge_y = abs(p.y);
        let is_border = (edge_x > 0.47 || edge_y > 0.47);
        let is_corner = (edge_x > 0.42 && edge_y > 0.42);

        // Curved selection window boundary evaluation:
        var in_curved_sel = true;
        if (abs(sel_curvature) > 0.001) {
            let curved_bound = 0.45 - sel_curvature * p.x * p.x;
            if (p.y > curved_bound || p.y < -curved_bound) {
                in_curved_sel = false;
            }
        }

        let pulse = 0.5 + 0.5 * sin(in.phase * 3.0);
        if (is_border || is_corner) {
            // High-contrast electric cyan border with corner emphasis
            let corner_glow = select(0.0, 0.4, is_corner);
            base_color = vec4<f32>(0.2, 0.95 + corner_glow, 1.0, 0.9 + 0.1 * pulse);
        } else if (in_curved_sel) {
            // Translucent selection window fill
            base_color = vec4<f32>(0.05, 0.65, 0.95, 0.25 + 0.1 * pulse);
        } else {
            // Outside curved selection region
            base_color = vec4<f32>(0.0, 0.0, 0.0, 0.0);
        }
    }

    // ------------------------------------------------------------------------
    // 2. Angle Glyphs Rendering (Triangles, Diamonds, Rectangles, etc.)
    // ------------------------------------------------------------------------
    let glyph_p = p / glyph_scale;
    let stroke_width = 0.025 / glyph_scale;

    // Glyph 6 or Glyph 3 (Triangle ∆):
    if (glyph_id == 3u || glyph_id == 6u) {
        let d_tri = sdf_equilateral_triangle(glyph_p, 0.25);
        if (abs(d_tri) < stroke_width) {
            let tri_color = vec4<f32>(0.2, 1.0, 0.5, 0.95); // Emerald delta
            base_color = mix(base_color, tri_color, 0.85);
        }
    }
    // Glyph 7 (Diamond / Rhombus):
    else if (glyph_id == 7u) {
        let d_diam = sdf_diamond(glyph_p, 0.25);
        if (abs(d_diam) < stroke_width) {
            let diam_color = vec4<f32>(1.0, 0.8, 0.1, 0.95); // Amber diamond
            base_color = mix(base_color, diam_color, 0.85);
        }
    }
    // Glyph 4 or Glyph 8 (Rectangle / Orthogonal Corner / Box):
    else if (glyph_id == 4u || glyph_id == 8u) {
        let d_rect = sdf_box(glyph_p, vec2<f32>(0.28, 0.28));
        if (abs(d_rect) < stroke_width) {
            let rect_color = vec4<f32>(0.3, 0.8, 1.0, 0.95); // Cyan box
            base_color = mix(base_color, rect_color, 0.85);
        }
    }

    // ------------------------------------------------------------------------
    // 3. Curvature Contact Visualization
    // ------------------------------------------------------------------------
    if (abs(kappa) > 0.001 || glyph_id == 9u) {
        // Radius of curvature R = 1 / |kappa|
        let r_curv = clamp(1.0 / max(abs(kappa), 0.005) * 0.02, 0.05, 0.45);
        let center_offset = vec2<f32>(0.0, -r_curv);
        let dist_to_center = length(p - center_offset);
        let d_osculating = abs(dist_to_center - r_curv);

        // Render osculating circle contact arc
        if (d_osculating < 0.015) {
            // Color transitions from turquoise to magenta based on curvature magnitude
            let heat = clamp(abs(kappa) * 5.0, 0.0, 1.0);
            let arc_color = mix(vec4<f32>(0.1, 1.0, 0.8, 0.9), vec4<f32>(1.0, 0.2, 0.8, 0.95), heat);
            base_color = mix(base_color, arc_color, 0.9);
        }

        // Curvature contact point highlight dot at (0, 0)
        let d_dot = length(p);
        if (d_dot < 0.03) {
            base_color = vec4<f32>(1.0, 1.0, 1.0, 1.0);
        }
    }

    return base_color;
}
