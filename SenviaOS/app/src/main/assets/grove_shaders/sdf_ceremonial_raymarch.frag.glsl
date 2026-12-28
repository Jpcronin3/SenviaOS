#version 450
// SenviaOS Sanctuary Grove — Ceremonial SDF Sphere-Trace & Glaze/Rim-Glow Fragment Shader
// Reconstructed from Keep note `teacup_gui.cpp` (2025-12-05):
// Golden Ratio Phi = (1 + sqrt(5)) / 2, smoothMin(d1, d2, uChi), central-difference normals,
// diffuse + Fresnel rim pow(1 - |dot(n, rd)|, 2) + Blinn-Phong / reflect(-L, n) specular glaze.

precision highp float;

layout(location = 0) in vec2 v_uv;
layout(location = 0) out vec4 fragColor;

uniform vec2 uResolution;
uniform float uTime;
uniform float uPhi;        // Golden Ratio 1.618034
uniform float uChi;        // Smooth union blend k
uniform float uRoughness;  // Surface glaze roughness [0..1]
uniform float uRimGlow;    // Fresnel rim glow gain
uniform vec3 uSunDir;      // Normalized traversing sun/lantern vector
uniform vec3 uBaseTint;

float smoothMin(float d1, float d2, float k) {
    float kk = max(1e-4, k);
    float h = clamp(0.5 + 0.5 * (d2 - d1) / kk, 0.0, 1.0);
    return mix(d2, d1, h) - kk * h * (1.0 - h);
}

float sceneSDF(vec3 p) {
    float rBasin = length(p - vec3(0.0, -0.15, 0.0)) - 0.62 * (uPhi * 0.618034);
    float rStone = length(p - vec3(0.42 * cos(uTime * 0.25), 0.05, 0.42 * sin(uTime * 0.25))) - 0.24;
    return smoothMin(rBasin, rStone, uChi);
}

vec3 estimateNormal(vec3 p) {
    const float eps = 1e-3;
    return normalize(vec3(
        sceneSDF(p + vec3(eps, 0.0, 0.0)) - sceneSDF(p - vec3(eps, 0.0, 0.0)),
        sceneSDF(p + vec3(0.0, eps, 0.0)) - sceneSDF(p - vec3(0.0, eps, 0.0)),
        sceneSDF(p + vec3(0.0, 0.0, eps)) - sceneSDF(p - vec3(0.0, 0.0, eps))
    ));
}

void main() {
    vec2 uv = (v_uv * 2.0 - 1.0) * vec2(uResolution.x / max(1.0, uResolution.y), 1.0);
    vec3 ro = vec3(0.0, 0.55, 2.45);
    vec3 rd = normalize(vec3(uv, -1.65));

    float t = 0.0;
    bool hit = false;
    for (int step = 0; step < 256; step++) {
        vec3 pos = ro + rd * t;
        float d = sceneSDF(pos);
        if (d < 1e-3) {
            hit = true;
            break;
        }
        t += d;
        if (t > 12.0) break;
    }

    if (!hit) {
        fragColor = vec4(0.04, 0.09, 0.12, 1.0);
        return;
    }

    vec3 hitPos = ro + rd * t;
    vec3 n = estimateNormal(hitPos);
    vec3 L = normalize(uSunDir);

    float diff = max(0.0, dot(n, L));
    float rim = pow(max(0.0, 1.0 - abs(dot(n, rd))), 2.0);
    float shade = mix(0.15, 1.0, diff) + uRimGlow * rim;
    float spec = pow(max(0.0, dot(reflect(-L, n), -rd)), mix(64.0, 4.0, clamp(uRoughness, 0.0, 1.0)));

    vec3 col = uBaseTint * shade + vec3(spec);
    fragColor = vec4(clamp(col, 0.0, 1.5), 1.0);
}
