#version 450
// SenviaOS Canopy Compositor — Vulkan / OpenGL Vertex Shader

layout(binding = 0) uniform CompositorUniforms {
    mat4 mvp;
    mat4 normal_matrix;
    vec4 displacement;
    vec4 color_tint;
    vec4 dimensional_params; // x: dim_type, y: bloom_factor, z: fault_severity, w: z_order
} u;

layout(location = 0) in vec3 in_position;
layout(location = 1) in vec2 in_uv;

layout(location = 0) out vec2 out_uv;
layout(location = 1) out vec4 out_tint;
layout(location = 2) out vec4 out_params;

void main() {
    vec4 displaced_pos = vec4(in_position + u.displacement.xyz, 1.0);
    gl_Position = u.mvp * displaced_pos;
    out_uv = in_uv;
    out_tint = u.color_tint;
    out_params = u.dimensional_params;
}
