#ifdef GL_ES
precision highp float;
#endif

varying vec2 tex_coords;
varying float v_resonance;

uniform float time;
uniform float forgiveness_threshold; // Slider config: 0.0 to 1.0

const vec3 NoiseColor = vec3(0.3, 0.3, 0.3); // Deep grey/red
const vec3 TruthColor = vec3(0.0, 0.9, 1.0); // Glowing cyan/gold

void main() {
    float res = clamp(v_resonance, 0.0, 1.0);
    
    // Color blend
    vec3 blended_color = mix(NoiseColor, TruthColor, res);
    
    // Emote pulse if above threshold
    if (res > forgiveness_threshold) {
        float pulse = 0.2 * sin(time * 5.0) + 1.0; // 5Hz pulse
        blended_color *= pulse;
    }
    
    // Low resonance yields high transparency
    float alpha = mix(0.05, 0.8, res);
    
    gl_FragColor = vec4(blended_color, alpha);
}
