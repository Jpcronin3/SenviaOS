// SenviaOS Sanctuary Hall & Grove — RipplePropagation + Limestone Micro-Variation + Post-Process Shader
// Reconstructed from Keep notes `HallPostProcessSetup.cs`, `AestheticAssistantWindow.cs`, and
// Sanctuary Hall `RipplePropagation` 5-Point Laplacian Damped Wave Kernel.
//
// Post-Process Profile:
//   Bloom:    intensity = 0.35, threshold = 1.0, scatter = 0.60
//   Vignette: intensity = 0.25, smoothness = 0.80, color = (0.05, 0.05, 0.10)
//   Emissive: emissiveCoupling = 0.30 * max(0, T_local - T_ambient), clamped <= 1.50 (bloom-safe)

cbuffer SanctuaryUniforms : register(b0) {
    float4 StoneCoolPreset;   // (0.80, 0.84, 0.88, smoothness=0.32)
    float4 GlyphWarmPreset;   // (1.00, 0.65, 0.40, emissionScale=1.20)
    float  WaveDamping;       // 0.045
    float  WaveSpeed;         // 0.210
    float  EmissiveCoupling;  // 0.300
    float  SolverDeltaTempC;
};

float StepRippleLaplacian5Pt(float c, float prev, float n, float s, float e, float w) {
    float laplacian = (n + s + e + w) - 4.0 * c;
    return (2.0 - WaveDamping) * c - (1.0 - WaveDamping) * prev + WaveSpeed * laplacian;
}

float3 EvaluateBloomSafeGlyphEmission(float3 baseColor, float mask) {
    float gain = clamp(1.0 + EmissiveCoupling * max(0.0, SolverDeltaTempC) * 0.45, 0.75, 1.50);
    return baseColor + GlyphWarmPreset.rgb * (mask * gain);
}
