#version 450
// SenviaOS Canopy Compositor — Vulkan / OpenGL Fragment Shader

layout(location = 0) in vec2 in_uv;
layout(location = 1) in vec4 in_tint;
layout(location = 2) in vec4 in_params;

layout(location = 0) out vec4 out_color;

void main() {
    vec4 color = in_tint;
    float dim_type = in_params.x;
    float bloom = in_params.y;
    float fault = in_params.z;

    if (dim_type == 1.0) { // Imaginary (displacement / fault leak)
        color.r = clamp(color.r + fault * 0.2, 0.0, 1.0);
    } else if (dim_type == 2.0) { // Hypercomplex (bloom glow)
        color.rgb += vec3(0.1, 0.2, 0.3) * bloom;
    } else if (dim_type == 3.0) { // Incomplete (ghosted)
        color.a *= 0.35;
    }

    out_color = color;
}
