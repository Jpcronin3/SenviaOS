#ifdef GL_ES
precision highp float;
#endif

attribute vec3 vPosition;
attribute vec2 vTexCoords;

varying vec2 tex_coords;
varying float v_resonance;

// Gravity Wells Uniform Arrays (Max 8 wells)
#define MAX_WELLS 8
uniform vec2 wellPos[MAX_WELLS];      // Normalized screen space [0, 1]
uniform float wellRadius[MAX_WELLS];  // Normalized well radii
uniform float wellStrength[MAX_WELLS];// Deviation magnitude
uniform float wellResonance[MAX_WELLS]; // Resonance values (0 to 1)
uniform int activeWells;

uniform mat4 modelview_mat;
uniform mat4 projection_mat;

void main() {
    tex_coords = vTexCoords;
    
    float accum_displacement = 0.0;
    float accum_resonance = 0.0;
    float total_weight = 0.0;
    
    for (int i = 0; i < MAX_WELLS; i++) {
        if (i >= activeWells) break;
        
        float dist = distance(vTexCoords, wellPos[i]);
        float radius = max(1e-5, wellRadius[i]);
        
        // Gaussian falloff
        float weight = exp(-(dist * dist) / (2.0 * radius * radius));
        accum_displacement += wellStrength[i] * weight;
        accum_resonance += wellResonance[i] * weight;
        total_weight += weight;
    }
    
    v_resonance = (total_weight > 0.0) ? (accum_resonance / total_weight) : 0.0;
    
    vec3 displaced_position = vPosition;
    displaced_position.z += accum_displacement;
    
    gl_Position = projection_mat * modelview_mat * vec4(displaced_position, 1.0);
}
