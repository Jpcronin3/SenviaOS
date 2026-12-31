package com.senvia.workspace.grove

import android.content.Context
import android.graphics.Bitmap
import com.senvia.workspace.config.SenviaHardwareProfileManager
import android.graphics.Color
import android.opengl.GLES20
import android.opengl.GLSurfaceView
import android.opengl.GLUtils
import android.opengl.Matrix
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.nio.FloatBuffer
import javax.microedition.khronos.egl.EGLConfig
import javax.microedition.khronos.opengles.GL10
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sin
import kotlin.math.sqrt

/**
 * Hardware-Accelerated OpenGL ES 2.0 3D Renderer for Sanctuary Grove:
 *
 * Uses custom GLSL ES 2.0 vertex & fragment shaders with hardware Z-buffering (`GL_DEPTH_TEST`)
 * and zero per-frame heap allocations (direct NIO FloatBuffers) to render:
 *   1. 3D Hillshaded Terrain Mesh (`terrainElevationM`) with soil-moisture & moss/meadow/basalt Biome shading
 *      plus proximity firefly soft surface illumination on nearby vines, clover blossoms & understory.
 *   2. Fresnel Sky-Mirroring Reflecting Pond (`waterDepthM`) AND Topographic Low-Spot Rain Accumulation Puddles
 *      (`dewAndRainEngine.lowSpotRainPuddleDepthM`) pooling in natural terrain concavities during storms.
 *   3. 3D Tapered Bark Tree Trunks, Canopy Crowns, Stone Sanctuary Architecture, Clover Flower Corollas,
 *      and 240 Dispersed Flower-Clinging Dew Micro-Beads glinting on individual petals.
 *   4. All Articulated Fauna Multigraphs rendered in 3D across the 3 anatomical structural layers:
 *        - `COAT_FUR_FEATHERS`: Textured/countershaded 3D dermal skin, fur ruffs/tail brushes, slotted wing feathers, or scales
 *        - `EXPOSED_MUSCLES`: Hill-activated bulging crimson fusiform muscle bellies + silvery-white collagenous tendons
 *        - `PURE_SKELETON` (and `SKELETON_MUSCLE_XRAY`): Articulated cranium & mandible, vertebral spine + spinous processes,
 *          curved 3D thoracic ribcage hoops, scapular/pelvic girdles, and bicondylar limb shafts!
 */
class GroveOpenGlSurfaceView(
    context: Context,
    sim: SanctuaryGroveSimulation,
) : GLSurfaceView(context) {

    val glRenderer: GroveOpenGlRenderer = GroveOpenGlRenderer(sim, context.applicationContext)

    init {
        com.senvia.workspace.sky.SenviaSkyCatalog.preload(context.applicationContext)
        this.setEGLContextClientVersion(2)
        this.setEGLConfigChooser(SenviaHardwareProfileManager.createSafeEglConfigChooser(context))
        this.preserveEGLContextOnPause = true
        this.setRenderer(glRenderer)
        this.renderMode = GLSurfaceView.RENDERMODE_WHEN_DIRTY
    }

    fun syncCameraAndModes(
        cameraMode: GroveCameraMode,
        cameraZoom: Float,
        orbitYawRad: Float,
        orbitPitchRad: Float,
        anatomyMode: AnimalAnatomyDisplayMode,
        showCanopy: Boolean,
        showTapRoots: Boolean,
        showStreamlines: Boolean = false,
        orthoPanX: Float = 0f,
        orthoPanZ: Float = 0f,
    ) {
        glRenderer.cameraMode = cameraMode
        glRenderer.cameraZoom = cameraZoom
        glRenderer.orbitYawRad = orbitYawRad
        glRenderer.orbitPitchRad = orbitPitchRad
        glRenderer.anatomyMode = anatomyMode
        glRenderer.showCanopyTrees = showCanopy
        glRenderer.showTapRoots = showTapRoots
        glRenderer.showStreamlines = showStreamlines
        glRenderer.orthoPanX = orthoPanX
        glRenderer.orthoPanZ = orthoPanZ
    }
}

class GroveOpenGlRenderer(
    private val sim: SanctuaryGroveSimulation,
    private val hostContext: Context? = null,
) : GLSurfaceView.Renderer {

    companion object {
        // 14 floats per lit triangle vertex: pos(3), normal(3), color(4), mat(matId, roughness, emissive, normalStrength)
        private const val LIT_FLOATS_PER_VERT = 14
        private const val MAX_LIT_VERTS = 240000
        private const val EXPANDED_LIT_VERTS = 420000
        private const val MAX_TRANS_VERTS = 96000
        private const val GL_TEXTURE_MAX_ANISOTROPY_EXT = 0x84FE
        private const val GL_MAX_TEXTURE_MAX_ANISOTROPY_EXT = 0x84FF

        // 8 floats per point-sprite vertex: pos(3), color(4), pointSizePx(1)
        private const val PT_FLOATS_PER_VERT = 8
        private const val MAX_PT_VERTS = 2400

        private const val LIT_VERTEX_SHADER = """
            uniform mat4 uVPMatrix;

            attribute vec3 aPos;
            attribute vec3 aNormal;
            attribute vec4 aColor;
            attribute vec4 aMat;

            varying vec3 vWorldPos;
            varying vec3 vNormal;
            varying vec4 vBaseColor;
            varying vec4 vMat;

            void main() {
                gl_Position = uVPMatrix * vec4(aPos, 1.0);
                vWorldPos = aPos;
                vNormal = aNormal;
                vBaseColor = aColor;
                vMat = aMat;
            }
        """

        private const val LIT_FRAGMENT_SHADER = """
            #ifdef GL_FRAGMENT_PRECISION_HIGH
            precision highp float;
            #else
            precision mediump float;
            #endif

            uniform sampler2D uTexGround;
            uniform sampler2D uTexGroundNorm;
            uniform sampler2D uTexBark;
            uniform sampler2D uTexBarkNorm;
            uniform sampler2D uTexStoneFoliage;

            uniform vec3 uSunDir;
            uniform vec3 uSunColor;
            uniform float uSunGain;
            uniform float uAmbientGain;
            uniform vec3 uCandlePos;
            uniform float uCandleOn;
            uniform vec3 uHearthPos;
            uniform float uHearthOn;
            uniform vec3 uLanternPos;
            uniform float uLanternGain;
            uniform vec3 uFireflyA;
            uniform vec3 uFireflyB;
            uniform float uFireflyGain;
            uniform vec3 uWispPos[4];
            uniform vec3 uWispColor[4];
            uniform float uWispGain;
            uniform vec3 uEyePos;
            uniform vec3 uFogColor;
            uniform float uApplyFog;
            uniform float uFogDensity;
            uniform float uMistBoost;
            uniform float uGroundWetness;
            uniform float uAirDensityScale;
            uniform float uTimeSec;

            varying vec3 vWorldPos;
            varying vec3 vNormal;
            varying vec4 vBaseColor;
            varying vec4 vMat;

            vec3 acesFilm(vec3 x) {
                return clamp((x * (2.51 * x + 0.03)) / (x * (2.43 * x + 0.59) + 0.14), 0.0, 1.0);
            }

            float ignDither(vec2 fragCoord) {
                return fract(52.9829189 * fract(dot(fragCoord, vec2(0.06711056, 0.00583715))));
            }

            vec3 sampleTriplanarAlbedo(sampler2D tex, vec3 pos, vec3 triW, float freq) {
                vec2 uvY = pos.xz * freq;
                vec2 uvX = pos.zy * freq;
                vec2 uvZ = pos.xy * freq;
                vec3 cFine = texture2D(tex, uvY).rgb * triW.y +
                             texture2D(tex, uvX).rgb * triW.x +
                             texture2D(tex, uvZ).rgb * triW.z;
                vec2 rotY = vec2(uvY.x * 0.80 - uvY.y * 0.60, uvY.x * 0.60 + uvY.y * 0.80) * 0.37;
                vec3 cMacro = texture2D(tex, rotY).rgb;
                return mix(cFine, cMacro, 0.28);
            }

            void main() {
                vec3 N = vNormal / max(length(vNormal), 0.0001);
                vec3 L = uSunDir / max(length(uSunDir), 0.0001);
                vec3 toEye = uEyePos - vWorldPos;
                float camDist = length(toEye);
                vec3 V = toEye / max(camDist, 0.0001);

                // Stage 139: Volumetric Light Shafts & Soft Fresnel-Edge Bloom Shells (matId > 6.5)
                if (vMat.x > 6.5) {
                    float ndv = abs(dot(N, V));
                    float edgeSoft = pow(max(ndv, 0.0001), mix(1.75, 2.35, clamp(vMat.z, 0.0, 1.0)));
                    float nearFade = smoothstep(0.75, 2.4, camDist);
                    float distFade = 1.0 - smoothstep(26.0, 52.0, camDist);
                    float ign = (ignDither(gl_FragCoord.xy) - 0.5) / 255.0;
                    vec3 shaftRgb = acesFilm(vBaseColor.rgb * (1.0 + 0.45 * vMat.z)) + vec3(ign);
                    float outAlpha = clamp(vBaseColor.a * edgeSoft * nearFade * distFade, 0.0, 0.72);
                    gl_FragColor = vec4(clamp(shaftRgb, 0.0, 1.0), outAlpha);
                    return;
                }

                // World-space triplanar anti-tiling weights + distance-adaptive normal fade (anti-shimmer/moiré)
                vec3 absN = abs(N);
                vec3 triW = absN * absN * absN * absN;
                triW /= max(triW.x + triW.y + triW.z, 0.0001);
                float normalFade = (1.0 - smoothstep(3.5, 26.0, camDist)) * vMat.w;

                vec3 albedoBase = vBaseColor.rgb;
                float texRoughness = clamp(vMat.y, 0.08, 0.96);
                vec3 N_pbr = N;
                float matId = vMat.x;

                if (uApplyFog > 0.5) {
                    if (matId < 0.5) {
                        vec3 gTex = sampleTriplanarAlbedo(uTexGround, vWorldPos, triW, 0.42);
                        albedoBase = mix(albedoBase, albedoBase * (0.68 + 0.78 * gTex), 0.72);
                        vec4 nSample = texture2D(uTexGroundNorm, vWorldPos.xz * 0.42);
                        vec3 nPert = (nSample.xyz * 2.0 - 1.0) * normalFade;
                        N_pbr = normalize(N + vec3(nPert.x, 0.0, nPert.y) * 0.72);
                        texRoughness = mix(texRoughness, clamp(nSample.a, 0.35, 0.96), 0.55);
                    } else if (matId < 1.5) {
                        vec3 bTex = sampleTriplanarAlbedo(uTexBark, vWorldPos, triW, 0.78);
                        albedoBase = mix(albedoBase, albedoBase * (0.62 + 0.88 * bTex), 0.76);
                        vec4 nSampleB = texture2D(uTexBarkNorm, vec2(vWorldPos.x + vWorldPos.z, vWorldPos.y) * 0.82);
                        vec3 nPertB = (nSampleB.xyz * 2.0 - 1.0) * normalFade;
                        N_pbr = normalize(N + vec3(nPertB.x, nPertB.y * 0.35, nPertB.x) * 0.68);
                        texRoughness = mix(texRoughness, clamp(nSampleB.a, 0.45, 0.96), 0.60);
                    } else if (matId < 2.5) {
                        vec3 fTex = sampleTriplanarAlbedo(uTexStoneFoliage, vWorldPos, triW, 0.95);
                        albedoBase = mix(albedoBase, albedoBase * (0.76 + 0.56 * fTex), 0.44);
                    } else if (matId < 3.5) {
                        vec3 sTex = sampleTriplanarAlbedo(uTexStoneFoliage, vWorldPos, triW, 0.52);
                        albedoBase = mix(albedoBase, albedoBase * (0.68 + 0.74 * sTex), 0.64);
                    } else if (matId < 4.5) {
                        float rxW = cos(vWorldPos.x * 5.4 + uTimeSec * 2.4) * 0.08 + sin(vWorldPos.z * 4.1 - uTimeSec * 1.9) * 0.05;
                        float rzW = -sin(vWorldPos.z * 4.8 - uTimeSec * 2.1) * 0.08 + cos(vWorldPos.x * 3.7 + uTimeSec * 1.7) * 0.05;
                        N_pbr = normalize(N + vec3(rxW, 0.0, rzW) * (0.65 + 0.35 * normalFade));
                    }
                }
                // Rain / mist wet-ground darkening & glossy film response for flagstones, soil & boulders
                if (uApplyFog > 0.5 && matId < 3.5 && uGroundWetness > 0.01) {
                    albedoBase *= mix(1.0, 0.79, uGroundWetness);
                    texRoughness = mix(texRoughness, 0.17, uGroundWetness * 0.68);
                }
                // Natural soft physical diffuse reflectance (zero harsh oversaturation)
                float albLuma = dot(albedoBase, vec3(0.2126, 0.7152, 0.0722));
                albedoBase = mix(vec3(albLuma), albedoBase, 0.82) * 0.94;

                vec3 H = (L + V) / max(length(L + V), 0.0001);
                float distAa = clamp(camDist / 36.0, 0.0, 1.0);
                // Toksvig-style anti-shimmer effective roughness across distance & grazing angles
                float roughEff = clamp(texRoughness + 0.30 * distAa + 0.16 * (1.0 - max(dot(N_pbr, V), 0.0)), 0.08, 0.96);
                float alphaR = roughEff * roughEff;
                float a2 = alphaR * alphaR;

                float ndotl = max(dot(N_pbr, L), 0.0);
                float ndotv = max(dot(N_pbr, V), 0.0001);
                float ndoth = max(dot(N_pbr, H), 0.0);
                float vdoth = max(dot(V, H), 0.0);
                float wrapDiff = max((dot(N_pbr, L) + 0.25) / 1.25, 0.0);

                // Cool blue atmospheric hemisphere ambient + warm soil bounce + wind-drifting canopy dappled sunbeams
                float dapple = 1.0;
                if (uApplyFog > 0.5 && matId < 3.5 && uSunGain > 0.04) {
                    float dWave = 0.5 + 0.27 * sin(vWorldPos.x * 1.35 + uTimeSec * 0.48 + sin(vWorldPos.z * 0.85))
                                      + 0.23 * cos(vWorldPos.z * 1.62 - uTimeSec * 0.36);
                    dapple = 0.80 + 0.34 * smoothstep(0.28, 0.74, dWave);
                }
                vec3 canopySoilBounce = mix(vec3(0.24, 0.27, 0.22), vec3(0.46, 0.68, 0.92), 0.5 + 0.5 * clamp(N_pbr.y, -1.0, 1.0));
                vec3 diffLight = canopySoilBounce * (0.52 * uAmbientGain) + uSunColor * (0.72 * uSunGain * dapple * mix(ndotl, wrapDiff, 0.26));

                // Cook-Torrance GGX specular BRDF for sun/moon
                float denom = ndoth * ndoth * (a2 - 1.0) + 1.0;
                float D = a2 / max(3.14159265 * denom * denom, 0.0001);
                float kG = (roughEff + 1.0);
                kG = (kG * kG) * 0.125;
                float G = (ndotv / (ndotv * (1.0 - kG) + kG)) * (ndotl / max(ndotl * (1.0 - kG) + kG, 0.0001));
                float F0 = mix(0.04, 0.12, 1.0 - vBaseColor.a);
                if (uApplyFog > 0.5 && matId < 3.5 && uGroundWetness > 0.01) {
                    F0 = mix(F0, 0.088, uGroundWetness);
                }
                float F = F0 + (1.0 - F0) * pow(max(1.0 - vdoth, 0.0), 5.0);
                float specGain = (0.14 * uAmbientGain + 0.86 * uSunGain) * (1.0 - 0.36 * distAa);
                float spec = clamp((D * G * F) / max(4.0 * ndotv * max(ndotl, 0.05), 0.05), 0.0, 1.65) * specGain * (0.35 + 0.65 * (1.0 - vBaseColor.a));

                vec3 warmAdd = vec3(0.0);
                vec3 warmSpec = vec3(0.0);
                if (uCandleOn > 0.5) {
                    vec3 dC = uCandlePos - vWorldPos;
                    float r2C = dot(dC, dC);
                    float winC = clamp(1.0 - r2C / 36.0, 0.0, 1.0);
                    float attenC = (2.65 * winC * winC) / (r2C + 0.34);
                    vec3 lC = dC / max(sqrt(r2C), 0.0001);
                    float nlc = max(dot(N_pbr, lC), 0.08);
                    warmAdd += vec3(1.0, 0.64, 0.25) * (attenC * nlc);
                    vec3 hC = (lC + V) / max(length(lC + V), 0.0001);
                    warmSpec += vec3(1.0, 0.78, 0.44) * (pow(max(dot(N_pbr, hC), 0.0), mix(36.0, 10.0, roughEff)) * 0.34 * attenC);
                }
                if (uHearthOn > 0.5) {
                    vec3 dH = uHearthPos - vWorldPos;
                    float r2H = dot(dH, dH);
                    float winH = clamp(1.0 - r2H / 64.0, 0.0, 1.0);
                    float attenH = (3.40 * winH * winH) / (r2H + 0.42);
                    vec3 lH = dH / max(sqrt(r2H), 0.0001);
                    float nlh = max(dot(N_pbr, lH), 0.08);
                    warmAdd += vec3(1.0, 0.52, 0.18) * (attenH * nlh);
                    vec3 hH = (lH + V) / max(length(lH + V), 0.0001);
                    warmSpec += vec3(1.0, 0.66, 0.30) * (pow(max(dot(N_pbr, hH), 0.0), mix(32.0, 8.0, roughEff)) * 0.38 * attenH);
                }
                if (uLanternGain > 0.02) {
                    vec3 dL = uLanternPos - vWorldPos;
                    float r2L = dot(dL, dL);
                    // 2x wider lantern beam (~15m radius, r2=225) at ~0.5x softer intensity!
                    float winL = clamp(1.0 - r2L / 225.0, 0.0, 1.0);
                    float attenL = (1.52 * uLanternGain * winL * winL) / (r2L + 0.72);
                    vec3 lLan = dL / max(sqrt(r2L), 0.0001);
                    bool isStewardMat = (matId > 5.5 && matId < 6.5);
                    if (isStewardMat) {
                        // Strict self-occlusion on Steward: lantern never shines through the cloak/torso or blows out the Steward!
                        float frontDot = max(dot(N_pbr, lLan), 0.0);
                        float cappedAtten = min(attenL, 0.50) * 0.20;
                        warmAdd += vec3(1.0, 0.72, 0.34) * (cappedAtten * frontDot * frontDot);
                        vec3 hLan = (lLan + V) / max(length(lLan + V), 0.0001);
                        warmSpec += vec3(1.0, 0.82, 0.48) * (pow(max(dot(N_pbr, hLan), 0.0), 26.0) * 0.10 * cappedAtten * frontDot);
                    } else {
                        float nll = max(dot(N_pbr, lLan), 0.06);
                        float rimLan = pow(max(1.0 - ndotv, 0.0), 3.0) * 0.14 * attenL;
                        warmAdd += vec3(1.0, 0.74, 0.36) * (attenL * nll + rimLan);
                        vec3 hLan = (lLan + V) / max(length(lLan + V), 0.0001);
                        warmSpec += vec3(1.0, 0.84, 0.52) * (pow(max(dot(N_pbr, hLan), 0.0), mix(36.0, 10.0, roughEff)) * 0.24 * attenL);
                    }
                }
                if (uFireflyGain > 0.02) {
                    vec3 dF1 = uFireflyA - vWorldPos;
                    vec3 dF2 = uFireflyB - vWorldPos;
                    float g1 = exp(-dot(dF1, dF1) * 0.62) * uFireflyGain;
                    float g2 = exp(-dot(dF2, dF2) * 0.62) * uFireflyGain;
                    warmAdd += vec3(0.32, 0.96, 0.72) * clamp(g1 + g2, 0.0, 0.76);
                }
                if (uWispGain > 0.02) {
                    for (int wi = 0; wi < 4; wi++) {
                        vec3 dW = uWispPos[wi] - vWorldPos;
                        float r2W = dot(dW, dW);
                        float winW = clamp(1.0 - r2W / 26.0, 0.0, 1.0);
                        float attenW = (2.05 * uWispGain * winW * winW) / (r2W + 0.34);
                        vec3 lW = dW / max(sqrt(r2W), 0.0001);
                        float nlw = max(dot(N_pbr, lW), 0.14);
                        warmAdd += uWispColor[wi] * (attenW * nlw);
                        vec3 hW = (lW + V) / max(length(lW + V), 0.0001);
                        warmSpec += uWispColor[wi] * (pow(max(dot(N_pbr, hW), 0.0), mix(28.0, 8.0, roughEff)) * 0.36 * attenW);
                    }
                }

                // Stage 132: Foliage Subsurface Backlight Scattering (SSS) + Fresnel Water Sky Reflection
                float fresnel = pow(max(1.0 - ndotv, 0.0), 4.0) * (0.12 + 0.44 * (1.0 - vBaseColor.a)) * uAmbientGain;
                vec3 skyReflect = uFogColor * (fresnel * 0.92);
                float greenMask = clamp((albedoBase.g - max(albedoBase.r, albedoBase.b)) * 3.2, 0.0, 1.0);
                float sssGlow = pow(max(dot(-V, L), 0.0), 3.0) * greenMask * uSunGain * 0.48;
                vec3 sssTint = vec3(0.54, 0.88, 0.24) * sssGlow;

                // Controlled Soft-Knee Emissive Radiance (luminous entities & flame cores, zero blowout!)
                vec3 emCol = vec3(0.0);
                if (vMat.z > 0.02) {
                    emCol = vBaseColor.rgb * vMat.z;
                    float emPeak = max(emCol.r, max(emCol.g, emCol.b));
                    emCol *= 1.0 / (1.0 + 0.35 * emPeak);
                }

                vec3 linearRgb = albedoBase * (diffLight + warmAdd) + emCol + warmSpec + sssTint + vec3(spec) + skyReflect;

                // Stage 140: Dielectric Translucent Fresnel-Reflective Water (zero opaque cyan/blue paint!)
                if (uApplyFog > 0.5 && matId > 3.5 && matId < 4.5) {
                    float F_w = 0.02 + 0.98 * pow(max(1.0 - max(dot(N_pbr, V), 0.0), 0.0), 5.0);
                    float canopyTilt = clamp(0.5 + 0.5 * (N_pbr.x * 1.8 - N_pbr.z * 1.2), 0.0, 1.0);
                    vec3 skyDomeRefl = mix(uFogColor, vec3(0.76, 0.81, 0.86) * max(uAmbientGain, 0.14), 0.45);
                    vec3 canopyRefl = vec3(0.14, 0.19, 0.15) * max(uAmbientGain, 0.12);
                    vec3 waterEnvRefl = mix(skyDomeRefl, canopyRefl, 0.28 * canopyTilt);
                    vec3 waterRgb = mix(albedoBase * diffLight * 0.65, waterEnvRefl, clamp(0.35 + 0.65 * F_w, 0.0, 1.0)) + warmSpec * 2.1 + vec3(spec * 1.45);
                    float hLayerW = exp(-max(vWorldPos.y - 0.6, 0.0) * 0.22);
                    float tauW = camDist * uFogDensity * uAirDensityScale * (0.42 + 0.58 * hLayerW);
                    float fogW = clamp(1.0 - exp(-tauW), 0.0, 0.72);
                    float ignW = (ignDither(gl_FragCoord.xy) - 0.5) / 255.0;
                    vec3 finalWaterRgb = clamp(acesFilm(mix(waterRgb, uFogColor, fogW)) + vec3(ignW), 0.0, 1.0);
                    float outWaterAlpha = clamp(vBaseColor.a * 0.55 + F_w * 0.78 + clamp(spec * 0.65 + dot(warmSpec, vec3(0.35)), 0.0, 0.52), 0.10, 0.90);
                    gl_FragColor = vec4(finalWaterRgb, outWaterAlpha);
                    return;
                }

                // Height-layered exponential Beer-Lambert volumetric scattering + Henyey-Greenstein Mie shafts + Mist boost
                float hLayer = exp(-max(vWorldPos.y - 0.6, 0.0) * 0.22);
                float valleyMistLayer = exp(-max(vWorldPos.y - 0.30, 0.0) * 0.42);
                float mistScale = 1.0 + uMistBoost * (1.25 + 1.35 * valleyMistLayer);
                float opticalTau = max(camDist - (1.2 - 0.9 * uMistBoost), 0.0) * uFogDensity * uAirDensityScale * (0.42 + 0.58 * hLayer) * mistScale;
                float fogCap = mix(0.78, 0.985, uMistBoost);
                float fogFactor = clamp((1.0 - exp(-opticalTau)) * uApplyFog, 0.0, fogCap);
                float lanMist = 0.0;
                if (uLanternGain > 0.02) {
                    vec3 dLM = uLanternPos - vWorldPos;
                    lanMist = clamp(1.35 * uLanternGain / (dot(dLM, dLM) + 1.4), 0.0, 0.85);
                    fogFactor *= (1.0 - 0.38 * lanMist);
                }
                float gHg = 0.68;
                float cosT = dot(-V, L);
                float mieHg = clamp(((1.0 - gHg * gHg) / pow(max(1.0 + gHg * gHg - 2.0 * gHg * cosT, 0.05), 1.5)) * (0.12 + 0.14 * uMistBoost) * uSunGain, 0.0, 0.52);
                float luma = dot(linearRgb, vec3(0.2126, 0.7152, 0.0722));
                float mipLod01 = clamp(camDist / 28.0, 0.0, 1.0);
                vec3 coolMist = mix(uFogColor, vec3(0.52, 0.74, 0.84) * max(uAmbientGain * 1.12, 0.22), mix(0.28, 0.56, uMistBoost));
                vec3 fogTarget = mix(coolMist, vec3(1.0, 0.92, 0.78), mieHg);
                fogTarget = mix(fogTarget, vec3(1.0, 0.78, 0.44), lanMist * (0.28 + 0.34 * uMistBoost));
                // Multi-scale distance-mip color & contrast harmonization unifying foreground and canopy
                vec3 mipHarmony = mix(vec3(luma), mix(fogTarget, linearRgb, 0.74), 0.88);
                linearRgb = mix(linearRgb, mipHarmony, 0.22 + 0.34 * mipLod01);
                linearRgb = mix(vec3(luma), linearRgb, mix(1.0, 0.52, fogFactor));

                float ign = (ignDither(gl_FragCoord.xy) - 0.5) / 255.0;
                vec3 finalRgb = clamp(acesFilm(mix(linearRgb, fogTarget, fogFactor)) + vec3(ign), 0.0, 1.0);
                gl_FragColor = vec4(finalRgb, vBaseColor.a);
            }
        """

        private const val POINT_VERTEX_SHADER = """
            uniform mat4 uVPMatrix;
            attribute vec3 aPos;
            attribute vec4 aColor;
            attribute float aPointSize;
            varying vec4 vColor;

            void main() {
                gl_Position = uVPMatrix * vec4(aPos, 1.0);
                float dist = max(gl_Position.w, 1.2);
                gl_PointSize = clamp(aPointSize * (11.0 / dist), 1.8, 16.0);
                vColor = aColor;
            }
        """

        private const val POINT_FRAGMENT_SHADER = """
            precision mediump float;
            varying vec4 vColor;

            void main() {
                vec2 uv = gl_PointCoord * 2.0 - 1.0;
                float r2 = dot(uv, uv);
                if (r2 > 1.0) discard;
                float lens = sqrt(max(0.0, 1.0 - r2));
                vec2 glintUv = uv - vec2(-0.32, -0.32);
                float catchlight = exp(-dot(glintUv, glintUv) * 9.5);
                vec3 rgb = clamp(vColor.rgb * (0.62 + 0.45 * lens) + vec3(catchlight * 0.85), 0.0, 1.0);
                float alpha = vColor.a * (1.0 - smoothstep(0.68, 1.0, r2));
                gl_FragColor = vec4(rgb, alpha);
            }
        """
    }

    @Volatile var cameraMode: GroveCameraMode = GroveCameraMode.THIRD_PERSON
    @Volatile var cameraZoom: Float = 1.0f
    @Volatile var orbitYawRad: Float = 0.68f
    @Volatile var orbitPitchRad: Float = 0.48f
    @Volatile var orthoPanX: Float = 0f
    @Volatile var orthoPanZ: Float = 0f
    @Volatile var anatomyMode: AnimalAnatomyDisplayMode = AnimalAnatomyDisplayMode.COAT_FUR_FEATHERS
    @Volatile var showCanopyTrees: Boolean = true
    @Volatile var showTapRoots: Boolean = false
    @Volatile var cinematicForestEnabled: Boolean = false

    // Zero-allocation scratch arrays for drawLitBatch (eliminates per-batch sortedBy & texture arrays)
    private val nearestWispIdx = IntArray(4) { -1 }
    private val nearestWispD2 = FloatArray(4) { Float.MAX_VALUE }
    private val texBindScratch = IntArray(5)
    private val texSamplerNames = arrayOf("uTexGround", "uTexGroundNorm", "uTexBark", "uTexBarkNorm", "uTexStoneFoliage")
    @Volatile var showStreamlines: Boolean = false

    private var viewportW: Int = 1
    private var viewportH: Int = 1

    private var litProgram: Int = 0
    private var ptProgram: Int = 0
    private val glSkyDome = SenviaGlCelestialSkyDomeRenderer()
    private val glRealTimeSky = com.senvia.workspace.render.SenviaRealTimeGlSkyRenderer()
    private val glCloudDome = SenviaGlSoftwareStyleCloudDomeRenderer()
    private var texGroundAlbedo: Int = 0
    private var texGroundNorm: Int = 0
    private var texBarkAlbedo: Int = 0
    private var texBarkNorm: Int = 0
    private var texStoneFoliageAlbedo: Int = 0
    private var maxAnisotropySupported: Float = 1.0f

    private var curMatId: Float = 0.0f
    private var curRoughness: Float = 0.74f
    private var curEmissive: Float = 0.0f
    private var curNormalStrength: Float = 0.85f

    private fun setMaterialPbr(
        matId: Float,
        roughness: Float = 0.74f,
        emissive: Float = 0.0f,
        normalStrength: Float = 0.85f,
    ) {
        curMatId = matId
        curRoughness = roughness
        curEmissive = emissive
        curNormalStrength = normalStrength
    }

    private fun uploadMipTrilinearAnisoTexture(bmp: Bitmap): Int {
        val ids = IntArray(1)
        GLES20.glGenTextures(1, ids, 0)
        val tid = ids[0]
        if (tid == 0) return 0
        GLES20.glBindTexture(GLES20.GL_TEXTURE_2D, tid)
        GLES20.glTexParameteri(GLES20.GL_TEXTURE_2D, GLES20.GL_TEXTURE_MIN_FILTER, GLES20.GL_LINEAR_MIPMAP_LINEAR)
        GLES20.glTexParameteri(GLES20.GL_TEXTURE_2D, GLES20.GL_TEXTURE_MAG_FILTER, GLES20.GL_LINEAR)
        GLES20.glTexParameteri(GLES20.GL_TEXTURE_2D, GLES20.GL_TEXTURE_WRAP_S, GLES20.GL_REPEAT)
        GLES20.glTexParameteri(GLES20.GL_TEXTURE_2D, GLES20.GL_TEXTURE_WRAP_T, GLES20.GL_REPEAT)
        GLUtils.texImage2D(GLES20.GL_TEXTURE_2D, 0, bmp, 0)
        GLES20.glGenerateMipmap(GLES20.GL_TEXTURE_2D)
        if (maxAnisotropySupported > 1.0f) {
            GLES20.glTexParameterf(GLES20.GL_TEXTURE_2D, GL_TEXTURE_MAX_ANISOTROPY_EXT, maxAnisotropySupported)
        }
        return tid
    }

    private fun initPbrTexturesGl() {
        val exts = GLES20.glGetString(GLES20.GL_EXTENSIONS).orEmpty()
        if (exts.contains("GL_EXT_texture_filter_anisotropic")) {
            val anisoBuf = FloatArray(1)
            GLES20.glGetFloatv(GL_MAX_TEXTURE_MAX_ANISOTROPY_EXT, anisoBuf, 0)
            maxAnisotropySupported = anisoBuf[0].coerceIn(1.0f, 8.0f)
        }
        val groundBmp = GroveTexturePack.buildSeamlessGlPbrTileBitmap(GroveMaterialTexture.FOREST_MOSS_LOAM, GroveMaterialTexture.MOSS_CUSHION_BRYOPHYTE, 256)
        val groundNormBmp = GroveTexturePack.synthesizePbrNormalAndRoughnessMap(groundBmp, 2.4f, 0.82f)
        texGroundAlbedo = uploadMipTrilinearAnisoTexture(groundBmp)
        texGroundNorm = uploadMipTrilinearAnisoTexture(groundNormBmp)
        groundBmp.recycle()
        groundNormBmp.recycle()

        val barkBmp = GroveTexturePack.buildSeamlessGlPbrTileBitmap(GroveMaterialTexture.BARK_CEDAR_FIBROUS, GroveMaterialTexture.BARK_MAPLE_LICHEN, 256)
        val barkNormBmp = GroveTexturePack.synthesizePbrNormalAndRoughnessMap(barkBmp, 3.1f, 0.86f)
        texBarkAlbedo = uploadMipTrilinearAnisoTexture(barkBmp)
        texBarkNorm = uploadMipTrilinearAnisoTexture(barkNormBmp)
        barkBmp.recycle()
        barkNormBmp.recycle()

        val stoneFoliageBmp = GroveTexturePack.buildSeamlessGlPbrTileBitmap(GroveMaterialTexture.BASALT_RIDGE_STONE, GroveMaterialTexture.FOLIAGE_CONIFER_BOUGH, 256)
        texStoneFoliageAlbedo = uploadMipTrilinearAnisoTexture(stoneFoliageBmp)
        stoneFoliageBmp.recycle()
    }

    private val projMatrix = FloatArray(16)
    private val viewMatrix = FloatArray(16)
    private val vpMatrix = FloatArray(16)

    private var opaqueData: FloatArray? = null
    private var transData: FloatArray? = null
    private val ptData = FloatArray(MAX_PT_VERTS * PT_FLOATS_PER_VERT)

    private var opaqueBuf: FloatBuffer? = null
    private var transBuf: FloatBuffer? = null
    private val ptBuf: FloatBuffer = ByteBuffer.allocateDirect(ptData.size * 4)
        .order(ByteOrder.nativeOrder()).asFloatBuffer()

    private var opaqueVertCount: Int = 0
    private var transVertCount: Int = 0
    private var ptVertCount: Int = 0

    // Stage 141: Static Sector Terrain Mesh Cache (eliminates ~4,000 trail/snow/normal recomputations per frame!)
    private var terrainCacheKey: Long = Long.MIN_VALUE
    private var cachedTerrainGen: Long = -1L
    private var cachedTerrainColors: IntArray = IntArray(0)
    private var cachedTerrainVerts: FloatArray = FloatArray(0)
    private var cachedTerrainVertCount: Int = 0

    private var eyeX: Float = 18f
    private var eyeY: Float = 4f
    private var eyeZ: Float = 28f
    // Stage 132: Zero-GC Camera Horizontal Frustum Culler (cuts off-screen Sanctuary geometry by 60–75%!)
    private var camHorizFwdX: Float = 0f
    private var camHorizFwdZ: Float = -1f
    private var camHorizRightX: Float = 1f
    private var camHorizRightZ: Float = 0f
    private var camTanHalfFovX: Float = 1.25f
    private var frustumCullActive: Boolean = false

    private fun isSphereInFrustumGl(wx: Float, wz: Float, radiusM: Float): Boolean {
        val extX = sim.solver.worldExtentX()
        val extZ = sim.solver.worldExtentZ()
        // Clip objects strictly to the rendered ground texture footprint so nothing floats beyond the terrain edge!
        if (wx < -1.2f || wx > extX + 1.2f || wz < -1.2f || wz > extZ + 1.2f) return false
        if (!frustumCullActive) return true
        val dx = wx - eyeX
        val dz = wz - eyeZ
        val zCam = dx * camHorizFwdX + dz * camHorizFwdZ
        val maxGroundVis = max(extX, extZ) * 1.15f
        if (zCam < -radiusM || zCam > maxGroundVis + radiusM) return false
        val xCam = dx * camHorizRightX + dz * camHorizRightZ
        return abs(xCam) <= (zCam * camTanHalfFovX + radiusM)
    }

    private fun ensureBuffersAllocated(): Boolean {
        if (opaqueData == null || transData == null || opaqueBuf == null || transBuf == null) {
            return runCatching {
                val op = FloatArray(EXPANDED_LIT_VERTS * LIT_FLOATS_PER_VERT)
                val tr = FloatArray(MAX_TRANS_VERTS * LIT_FLOATS_PER_VERT)
                val ob = ByteBuffer.allocateDirect(op.size * 4).order(ByteOrder.nativeOrder()).asFloatBuffer()
                val tb = ByteBuffer.allocateDirect(tr.size * 4).order(ByteOrder.nativeOrder()).asFloatBuffer()
                opaqueData = op
                transData = tr
                opaqueBuf = ob
                transBuf = tb
                true
            }.getOrDefault(false)
        }
        return true
    }

    override fun onSurfaceCreated(gl: GL10?, config: EGLConfig?) {
        ensureBuffersAllocated()
        GLES20.glEnable(GLES20.GL_DEPTH_TEST)
        GLES20.glDepthFunc(GLES20.GL_LEQUAL)
        GLES20.glDisable(GLES20.GL_CULL_FACE)
        GLES20.glEnable(GLES20.GL_BLEND)
        GLES20.glBlendFunc(GLES20.GL_SRC_ALPHA, GLES20.GL_ONE_MINUS_SRC_ALPHA)
        litProgram = buildShaderProgram(LIT_VERTEX_SHADER, LIT_FRAGMENT_SHADER)
        ptProgram = buildShaderProgram(POINT_VERTEX_SHADER, POINT_FRAGMENT_SHADER)
        glSkyDome.initGl()
        glRealTimeSky.initGl()
        glCloudDome.initGl()
        initPbrTexturesGl()
    }

    override fun onSurfaceChanged(gl: GL10?, width: Int, height: Int) {
        viewportW = width.coerceAtLeast(1)
        viewportH = height.coerceAtLeast(1)
        GLES20.glViewport(0, 0, viewportW, viewportH)
    }

    override fun onDrawFrame(gl: GL10?) {
        val reg = sim.fieldRegistry
        val solar = sim.solarTracker
        val isDay = solar.sunAboveHorizon
        val dayFrac = if (isDay) sin(solar.solarElevationRad).coerceIn(0.02f, 1.0f) else 0.0f
        val nightDepth01 = ((-solar.solarElevationDeg) / 9.0f).coerceIn(0.0f, 1.0f)
        val nightDim = 1.0f - 0.68f * nightDepth01
        val overcast01 = sim.skyClouds.effectivePrecipitationOvercast01()
        val storm01 = GroveStormWindAndRainEngine.stormIntensity01.coerceIn(0.0f, 1.0f)
        val lightningGl = GroveStormWindAndRainEngine.lightningFlash01.coerceIn(0.0f, 1.0f)
        val isSnowOvercast = (sim.skyClouds.isPrecipitating || sim.skyClouds.isWinterSnowActive()) && sim.skyClouds.isWinterSnowActive()
        val isStormTempest = sim.skyClouds.weatherMode == GroveWeatherMode.TEMPEST_GALE

        val clrR = (0.016f + 0.38f * dayFrac) * nightDim
        val clrG = (0.026f + 0.56f * dayFrac) * nightDim
        val clrB = (0.056f + 0.76f * dayFrac) * (1.0f - 0.48f * nightDepth01)
        val ovScaleGl = (0.14f + 0.86f * dayFrac) * nightDim * (1.0f - (if (isSnowOvercast) 0.08f else if (isStormTempest) 0.38f * storm01 else 0.14f * storm01))
        val ovBaseR = (if (isSnowOvercast) 0.58f else if (isStormTempest) 0.14f else 0.28f) * ovScaleGl
        val ovBaseG = (if (isSnowOvercast) 0.62f else if (isStormTempest) 0.17f else 0.34f) * ovScaleGl
        val ovBaseB = (if (isSnowOvercast) 0.68f else if (isStormTempest) 0.22f else 0.42f) * ovScaleGl
        val skyR = (clrR + (ovBaseR - clrR) * overcast01 + lightningGl * 0.48f).coerceIn(0.014f, 0.94f)
        val skyG = (clrG + (ovBaseG - clrG) * overcast01 + lightningGl * 0.54f).coerceIn(0.020f, 0.96f)
        val skyB = (clrB + (ovBaseB - clrB) * overcast01 + lightningGl * 0.62f).coerceIn(0.036f, 0.99f)
        GLES20.glClearColor(skyR, skyG, skyB, 1.0f)
        GLES20.glClear(GLES20.GL_COLOR_BUFFER_BIT or GLES20.GL_DEPTH_BUFFER_BIT)

        if (litProgram == 0 || ptProgram == 0 || !ensureBuffersAllocated()) return
        val opData = opaqueData ?: return
        val trData = transData ?: return
        val opBuf = opaqueBuf ?: return
        val trBuf = transBuf ?: return

        opaqueVertCount = 0
        transVertCount = 0
        ptVertCount = 0
        var skyDomeOpaqueVertCount = 0
        var skyDomeTransVertCount = 0

        try {
            synchronized(sim.renderSyncLock) {
                configureCameraMatrices(reg)

                // 0. Build 3D Atmospheric Sky Dome, Overcast Cloud Canopy & Solar/Lunar Corona
                if (cameraMode != GroveCameraMode.TOP_DOWN_ORTHO) {
                    buildAtmosphericSkyDome3D(solar, isDay, dayFrac, overcast01, isSnowOvercast)
                    skyDomeOpaqueVertCount = opaqueVertCount
                    skyDomeTransVertCount = transVertCount
                }

                // 1. Hero Steward, Active Fauna, Biome Landmarks & Ground Flora BEFORE dense canopy trees
                val activeBiomeGl = SenviaNoaaBiomeAndWorldManager.activeBiome
                setMaterialPbr(6.0f, 0.68f, 0.0f, 0.50f)
                buildSteward3D(reg)
                for (i in sim.animalGraphs.indices) {
                    val ag = sim.animalGraphs[i]
                    if (!GroveSanctuaryFaunaUpgrades.isAnimalActiveInBiome(ag, activeBiomeGl)) continue
                    buildAnatomicalAnimal3D(ag)
                }
                setMaterialPbr(3.0f, 0.76f, 0.0f, 0.88f)
                buildBiomeLandmarksAndCanopyWildlife3D(reg, activeBiomeGl)
                buildBouldersBushesPondLifeAndLeaves3D(reg)

                // 2. Build 3D Terrain Mesh + Reflecting Pond + Topographic Low-Spot Rain Accumulation Puddles
                setMaterialPbr(0.0f, 0.82f, 0.0f, 0.90f)
                buildTerrainPondAndRainPuddles(reg, isDay, dayFrac)

                // 3. Build Stone Sanctuary Plinth, Trail Network Flagstones/Curbs/Signposts, Library & Clover Flower Corollas + Dispersed Dew Beads
                setMaterialPbr(3.0f, 0.76f, 0.0f, 0.88f)
                buildSanctuaryFloraAndPetalDew(reg, isDay)
                buildSanctuaryTrailFlagstonesCurbsAndSignposts3D(reg, isDay)
                GroveOpenWorldGatewaysAndBorders.buildOpenWorldGl(
                    reg = reg,
                    isDay = isDay,
                    emitQuad = { op, ax, ay, az, ca, bx, by, bz, cb, cx, cy, cz, cc, dx, dy, dz, cd ->
                        pushQuadAutoNormal(op, ax, ay, az, ca, bx, by, bz, cb, cx, cy, cz, cc, dx, dy, dz, cd)
                    },
                    emitPrism = { op, x0, y0, z0, x1, y1, z1, r0, r1, col ->
                        pushTaperedPrism3D(op, x0, y0, z0, x1, y1, z1, r0, r1, col)
                    },
                    emitBox = { op, cx, cy, cz, hx, hy, hz, col ->
                        pushBox3D(op, cx, cy, cz, hx, hy, hz, col)
                    },
                )
                if (activeBiomeGl == GroveBiomeEnvironment.COASTAL_ESTUARY_MEADOW) {
                    buildSanctuarySalishShoreDockAndBoat3D(reg, sim.solver.simTimeSec)
                }

                // 4. Build 3D Tapered Trees & Foliage Crowns
                if (showCanopyTrees) {
                    setMaterialPbr(1.0f, 0.86f, 0.0f, 0.95f)
                    buildCanopyTrees3D(reg)
                }

                // 5. Build Soft Volumetric Canopy Light Shafts, Luminous Filament Entities, Lightning & Rain/Snow
                buildVolumetricLightShafts3D(reg, solar, isDay, overcast01)
                buildLuminousFilamentEntities3D(reg, isDay, sim.solver.simTimeSec)
                GroveOriginAndDodecagramSanctuary.emitOriginOrbTrailAndDodecagramLatticeGl(
                    sim = sim,
                    tSec = sim.solver.simTimeSec,
                    setMaterial = { matId, rough, em, ns -> setMaterialPbr(matId, rough, em, ns) },
                    emitQuad = { op, ax, ay, az, ca, bx, by, bz, cb, cx, cy, cz, cc, dx, dy, dz, cd ->
                        pushQuadUpwardGl(op, ax, ay, az, ca, bx, by, bz, cb, cx, cy, cz, cc, dx, dy, dz, cd)
                    },
                    emitPrism = { op, x0, y0, z0, x1, y1, z1, r0, r1, col ->
                        pushTaperedPrism3D(op, x0, y0, z0, x1, y1, z1, r0, r1, col)
                    },
                    emitEllipsoid = { op, cx, cy, cz, rx, ry, rz, col, lon, lat ->
                        pushEllipsoid3DGl(op, cx, cy, cz, rx, ry, rz, col, lon, lat)
                    },
                    emitPoint = { x, y, z, col, sz -> pushPoint(x, y, z, col, sz) },
                )
                setMaterialPbr(5.0f, 0.25f, 1.80f, 0.0f)
                GroveStormWindAndRainEngine.emitLightningBoltGl { x0, y0, z0, x1, y1, z1, r, col ->
                    pushTaperedPrism3D(false, x0, y0, z0, x1, y1, z1, r, r * 0.75f, col)
                }
                setMaterialPbr(0.0f, 0.74f, 0.0f, 0.75f)
                buildRainAndFireflySparks(reg, isDay)
            }
        } catch (_: Throwable) {
            // Protect GLThread from transient resize or sector-swap edge cases
        }

        // Draw opaque lit 3D geometry with depth write ON and blending OFF
        GLES20.glDisable(GLES20.GL_CULL_FACE)
        GLES20.glDisable(GLES20.GL_BLEND)
        GLES20.glDepthMask(true)
        if (skyDomeOpaqueVertCount > 0) {
            drawLitBatch(opData, opBuf, 0, skyDomeOpaqueVertCount, skyR, skyG, skyB, isDay, isSkyPass = true)
        }
        val nightSkyAlpha = ((1.0f - dayFrac * 1.35f) * (1.0f - 0.85f * overcast01)).coerceIn(0f, 0.92f)
        val mistSuppressSky = if (cinematicForestEnabled || sim.fogEngine.cinematicMistEnabled) 0.14f else 1.0f
        if (cameraMode != GroveCameraMode.TOP_DOWN_ORTHO) {
            val snapGl = solar.chronometer.skySnapshot
            val catGl = com.senvia.workspace.sky.SenviaSkyCatalog.peek()
            val densGl = hostContext?.resources?.displayMetrics?.density ?: 2.5f
            val usedRealSky = if (snapGl != null && catGl != null) {
                glRealTimeSky.draw(
                    vpMatrix = vpMatrix,
                    eyeX = eyeX,
                    eyeY = eyeY,
                    eyeZ = eyeZ,
                    radiusM = 174.0f,
                    snap = snapGl,
                    catalog = catGl,
                    overcast01 = overcast01,
                    clarity01 = mistSuppressSky,
                    density = densGl,
                )
            } else {
                false
            }
            if (!usedRealSky && (nightSkyAlpha * mistSuppressSky) > 0.03f) {
                // Place star/Milky Way dome at 174m (fallback when catalog is still loading)
                glSkyDome.draw(vpMatrix, eyeX, eyeY, eyeZ, 174.0f, nightSkyAlpha * mistSuppressSky, upperHemisphereOnly = true)
            }
            GLES20.glDisable(GLES20.GL_BLEND)
            GLES20.glDepthMask(true)
        }
        if (cameraMode != GroveCameraMode.TOP_DOWN_ORTHO && !(cinematicForestEnabled || sim.fogEngine.cinematicMistEnabled)) {
            // Render exact Software-mode Gaussian-FBM cumulus/cirrus/stratus clouds on world-locked dome at 158m
            // (hidden inside dense ground-to-canopy mist so background clouds never punch through fog!)
            glCloudDome.updateAndDraw(vpMatrix, eyeX, eyeY, eyeZ, 158.0f, sim.skyClouds, sim.solarTracker, sim.solver.simTimeSec)
            GLES20.glDisable(GLES20.GL_BLEND)
            GLES20.glDepthMask(true)
        }
        if (opaqueVertCount > skyDomeOpaqueVertCount) {
            drawLitBatch(opData, opBuf, skyDomeOpaqueVertCount, opaqueVertCount - skyDomeOpaqueVertCount, skyR, skyG, skyB, isDay, isSkyPass = false)
        }

        // Draw refractive water, low-spot rain puddles & X-ray layers with depth test ON, depth write OFF
        if (transVertCount > 0) {
            GLES20.glEnable(GLES20.GL_BLEND)
            GLES20.glBlendFunc(GLES20.GL_SRC_ALPHA, GLES20.GL_ONE_MINUS_SRC_ALPHA)
            GLES20.glDepthMask(false)
            if (skyDomeTransVertCount > 0) {
                drawLitBatch(trData, trBuf, 0, skyDomeTransVertCount, skyR, skyG, skyB, isDay, isSkyPass = true)
            }
            if (transVertCount > skyDomeTransVertCount) {
                drawLitBatch(trData, trBuf, skyDomeTransVertCount, transVertCount - skyDomeTransVertCount, skyR, skyG, skyB, isDay, isSkyPass = false)
            }
            GLES20.glDepthMask(true)
        }

        // Draw dispersed flower-clinging refractive dew beads & raindrop point-sprites
        if (ptVertCount > 0) {
            GLES20.glEnable(GLES20.GL_BLEND)
            GLES20.glBlendFunc(GLES20.GL_SRC_ALPHA, GLES20.GL_ONE_MINUS_SRC_ALPHA)
            GLES20.glDepthMask(false)
            drawPointBatch(ptData, ptBuf, ptVertCount)
            GLES20.glDepthMask(true)
        }
    }

    private fun configureCameraMatrices(reg: GroveFieldRegistry) {
        val aspect = viewportW.toFloat() / viewportH.toFloat().coerceAtLeast(1f)
        val extX = reg.worldExtentX().coerceAtLeast(1f)
        val extY = reg.worldExtentY().coerceAtLeast(1f)
        val extZ = reg.worldExtentZ().coerceAtLeast(1f)
        val zoom = cameraZoom.coerceIn(0.55f, 24.0f)

        when (cameraMode) {
            GroveCameraMode.THIRD_PERSON -> {
                val rig = sim.thirdPersonRig
                eyeX = rig.eyeX
                eyeY = rig.eyeY
                eyeZ = rig.eyeZ
                val lookX = eyeX + rig.fwdX * 8.0f
                val lookY = eyeY + rig.fwdY * 8.0f
                val lookZ = eyeZ + rig.fwdZ * 8.0f
                val fovBase = rig.framingPreset.baseFovYDeg + rig.dynamicFovBoostDeg
                val fovDeg = (fovBase / zoom.coerceIn(0.65f, 4.2f)).coerceIn(14.0f, 74.0f)
                Matrix.perspectiveM(projMatrix, 0, fovDeg, aspect, 0.25f, 260.0f)
                Matrix.setLookAtM(viewMatrix, 0, eyeX, eyeY, eyeZ, lookX, lookY, lookZ, 0f, 1f, 0f)
                val hLen = hypot(rig.fwdX, rig.fwdZ).coerceAtLeast(1e-4f)
                camHorizFwdX = rig.fwdX / hLen
                camHorizFwdZ = rig.fwdZ / hLen
                camHorizRightX = -camHorizFwdZ
                camHorizRightZ = camHorizFwdX
                camTanHalfFovX = (kotlin.math.tan((fovDeg * 0.5f * PI.toFloat() / 180f).toDouble()).toFloat() * aspect * 1.18f).coerceIn(0.45f, 2.8f)
                frustumCullActive = true
            }
            GroveCameraMode.FREE_ORBIT -> {
                val cx = extX * 0.5f
                val cy = extY * 0.22f
                val cz = extZ * 0.5f
                val dist = (max(extX, extZ) * 1.25f) / zoom.coerceIn(0.55f, 5.5f)
                eyeX = cx - sin(orbitYawRad) * cos(orbitPitchRad) * dist
                eyeY = cy + sin(orbitPitchRad) * dist + 1.2f
                eyeZ = cz - cos(orbitYawRad) * cos(orbitPitchRad) * dist
                Matrix.perspectiveM(projMatrix, 0, 48.0f, aspect, 0.4f, 280.0f)
                Matrix.setLookAtM(viewMatrix, 0, eyeX, eyeY, eyeZ, cx, cy, cz, 0f, 1f, 0f)
                val fx = cx - eyeX; val fz = cz - eyeZ
                val hLen = hypot(fx, fz).coerceAtLeast(1e-4f)
                camHorizFwdX = fx / hLen
                camHorizFwdZ = fz / hLen
                camHorizRightX = -camHorizFwdZ
                camHorizRightZ = camHorizFwdX
                camTanHalfFovX = (kotlin.math.tan((24.0f * PI.toFloat() / 180f).toDouble()).toFloat() * aspect * 1.22f).coerceIn(0.50f, 2.8f)
                frustumCullActive = true
            }
            GroveCameraMode.TOP_DOWN_ORTHO -> {
                val anchorX = if (zoom > 1.15f) sim.steward.x else extX * 0.5f
                val anchorZ = if (zoom > 1.15f) sim.steward.z else extZ * 0.5f
                val cx = (anchorX + orthoPanX).coerceIn(0.5f, extX - 0.5f)
                val cz = (anchorZ + orthoPanZ).coerceIn(0.5f, extZ - 0.5f)
                val halfSpanZ = (extZ * 0.54f) / zoom.coerceIn(0.55f, 24.0f)
                val halfSpanX = halfSpanZ * aspect
                eyeX = cx
                eyeY = 42.0f
                eyeZ = cz + 0.01f
                Matrix.orthoM(projMatrix, 0, -halfSpanX, halfSpanX, -halfSpanZ, halfSpanZ, 0.5f, 95.0f)
                Matrix.setLookAtM(viewMatrix, 0, cx, 42.0f, cz + 0.01f, cx, 0.0f, cz, 0f, 0f, -1f)
                frustumCullActive = false
            }
        }
        Matrix.multiplyMM(vpMatrix, 0, projMatrix, 0, viewMatrix, 0)
    }

    private fun buildTerrainPondAndRainPuddles(reg: GroveFieldRegistry, isDay: Boolean, dayFrac: Float) {
        val sx = reg.sizeX
        val sz = reg.sizeZ
        val cxStep = reg.cellSizeX
        val czStep = reg.cellSizeZ
        val puddles = sim.dewAndRainEngine.lowSpotRainPuddleDepthM
        val hasPuddles = puddles.size == reg.cellCount2D()
        val tSec = sim.solver.simTimeSec

        val cellCullR = max(cxStep, czStep) * 1.48f
        val opArr = opaqueData
        val snowBucket = (sim.skyClouds.snowAccumulationMeters * 20f).toInt().coerceIn(0, 60)
        val cacheKey = (SenviaNoaaBiomeAndWorldManager.sectorX.toLong() and 0xFFL) or
            ((SenviaNoaaBiomeAndWorldManager.sectorZ.toLong() and 0xFFL) shl 8) or
            ((SenviaNoaaBiomeAndWorldManager.activeBiome.ordinal.toLong() and 0x3FL) shl 16) or
            ((sim.microEcology.currentSeason.ordinal.toLong() and 0xFL) shl 22) or
            ((snowBucket.toLong() and 0x3FL) shl 26) or
            ((SanctuaryStewardshipQuestEngine.repairedPathTilesCount.toLong() and 0x7L) shl 32) or
            ((if (sim.kyotoTeahouse.presentInSector) 1L else 0L) shl 35) or
            ((if (sim.stoneGroveLibrary.presentInSector) 1L else 0L) shl 36) or
            (((sx * 256 + sz).toLong() and 0xFFFFL) shl 38)

        val terrainGenNow = SenviaWorldHeritageAndSiteGrading.terrainGenerationCounter
        if (opArr != null && terrainCacheKey == cacheKey && cachedTerrainGen == terrainGenNow && cachedTerrainVertCount > 0 &&
            (opaqueVertCount + cachedTerrainVertCount) * LIT_FLOATS_PER_VERT <= opArr.size
        ) {
            System.arraycopy(
                cachedTerrainVerts,
                0,
                opArr,
                opaqueVertCount * LIT_FLOATS_PER_VERT,
                cachedTerrainVertCount * LIT_FLOATS_PER_VERT,
            )
            opaqueVertCount += cachedTerrainVertCount
        } else {
            val neededColors = sx * sz
            if (cachedTerrainColors.size != neededColors) cachedTerrainColors = IntArray(neededColors)
            for (zc in 0 until sz) {
                for (xc in 0 until sx) {
                    cachedTerrainColors[zc * sx + xc] = terrainCellColorArgb(reg, xc, zc)
                }
            }
            val startTerrainVert = opaqueVertCount
            setMaterialPbr(0.0f, 0.82f, 0.0f, 0.90f)
            val extXMesh = reg.worldExtentX()
            val extZMesh = reg.worldExtentZ()
            for (z in 0 until sz - 1) {
                val z0 = if (z == 0) 0f else (z + 0.5f) * czStep
                val z1 = if (z == sz - 2) extZMesh else (z + 1.5f) * czStep
                val zMidCell = 0.5f * (z0 + z1)
                for (x in 0 until sx - 1) {
                    val x0 = if (x == 0) 0f else (x + 0.5f) * cxStep
                    val x1 = if (x == sx - 2) extXMesh else (x + 1.5f) * cxStep
                    val i00 = reg.idx2D(x, z)
                    val i10 = reg.idx2D(x + 1, z)
                    val i01 = reg.idx2D(x, z + 1)
                    val i11 = reg.idx2D(x + 1, z + 1)
                    val y00 = reg.terrainElevationM[i00]
                    val y10 = reg.terrainElevationM[i10]
                    val y01 = reg.terrainElevationM[i01]
                    val y11 = reg.terrainElevationM[i11]
                    val c00 = cachedTerrainColors[z * sx + x]
                    val c10 = cachedTerrainColors[z * sx + (x + 1)]
                    val c01 = cachedTerrainColors[(z + 1) * sx + x]
                    val c11 = cachedTerrainColors[(z + 1) * sx + (x + 1)]
                    val xm = 0.5f * (x0 + x1)
                    val ym = reg.terrainHeightAt(xm, zMidCell)
                    val cm = GrovePiTessellationMath.averageArgb4(c00, c01, c11, c10)
                    pushTessellatedCell4TriGl(
                        opaque = true,
                        x0 = x0, y00 = y00, z0 = z0, c00 = c00,
                        x0b = x0, y01 = y01, z1 = z1, c01 = c01,
                        x1 = x1, y11 = y11, z1b = z1, c11 = c11,
                        x1b = x1, y10 = y10, z0b = z0, c10 = c10,
                        xm = xm, ym = ym, zm = zMidCell, cm = cm,
                    )
                }
            }
            val builtCount = (opaqueVertCount - startTerrainVert).coerceAtLeast(0)
            val builtFloats = builtCount * LIT_FLOATS_PER_VERT
            if (opArr != null && builtFloats > 0 && (startTerrainVert + builtCount) * LIT_FLOATS_PER_VERT <= opArr.size) {
                if (cachedTerrainVerts.size < builtFloats) {
                    cachedTerrainVerts = FloatArray(builtFloats)
                }
                System.arraycopy(opArr, startTerrainVert * LIT_FLOATS_PER_VERT, cachedTerrainVerts, 0, builtFloats)
                cachedTerrainVertCount = builtCount
                terrainCacheKey = cacheKey
                cachedTerrainGen = terrainGenNow
            }
        }

        // Dynamic Water & Shallow-Water Rain Puddle Pass (fast early skip on dry terrain cells!)
        val extXWater = reg.worldExtentX()
        val extZWater = reg.worldExtentZ()
        for (z in 0 until sz - 1) {
            val z0 = if (z == 0) 0f else (z + 0.5f) * czStep
            val z1 = if (z == sz - 2) extZWater else (z + 1.5f) * czStep
            val zMid = 0.5f * (z0 + z1)
            for (x in 0 until sx - 1) {
                val i00 = reg.idx2D(x, z)
                val i10 = reg.idx2D(x + 1, z)
                val i01 = reg.idx2D(x, z + 1)
                val i11 = reg.idx2D(x + 1, z + 1)
                val wMean = 0.25f * (reg.waterDepthM[i00] + reg.waterDepthM[i10] + reg.waterDepthM[i01] + reg.waterDepthM[i11])
                if (wMean <= 0.018f && !hasPuddles) continue

                val x0 = if (x == 0) 0f else (x + 0.5f) * cxStep
                val x1 = if (x == sx - 2) extXWater else (x + 1.5f) * cxStep
                if (!isSphereInFrustumGl(0.5f * (x0 + x1), zMid, cellCullR)) continue

                val y00 = reg.terrainElevationM[i00]
                val y10 = reg.terrainElevationM[i10]
                val y01 = reg.terrainElevationM[i01]
                val y11 = reg.terrainElevationM[i11]
                val xm = 0.5f * (x0 + x1)
                val zMidCell = zMid

                // Permanent Reflecting Pond & Biome River surface with shallow-water flow-advected wave shimmer
                if (wMean > 0.018f) {
                    setMaterialPbr(4.0f, 0.12f, 0.0f, 0.45f)
                    val vxW = reg.waterVelX[i00]
                    val vzW = reg.waterVelZ[i00]
                    val flowMag = sqrt(vxW * vxW + vzW * vzW)
                    val wavePhase = tSec * (2.8f + flowMag * 2.2f) + (x - vxW * tSec * 1.1f) * 0.7f + (z - vzW * tSec * 1.1f) * 0.6f
                    val rip = sin(wavePhase) * (0.009f + flowMag * 0.005f)
                    val wy00 = y00 + max(0.01f, reg.waterDepthM[i00]) + rip
                    val wy10 = y10 + max(0.01f, reg.waterDepthM[i10]) - rip
                    val wy01 = y01 + max(0.01f, reg.waterDepthM[i01]) - rip
                    val wy11 = y11 + max(0.01f, reg.waterDepthM[i11]) + rip
                    val crest01 = (0.5f + 0.5f * sin(wavePhase)).coerceIn(0f, 1f)
                    val glintBoost = (crest01 * crest01 * (if (isDay) 22f else 12f)).toInt()
                    val baseClearA = (28 + (wMean * 88f).toInt()).coerceIn(26, 76)
                    val pondColA = if (isDay) {
                        Color.argb(baseClearA, (168 + glintBoost).coerceIn(0, 232), (182 + glintBoost).coerceIn(0, 236), (186 + glintBoost).coerceIn(0, 238))
                    } else {
                        Color.argb(baseClearA, (54 + glintBoost).coerceIn(0, 140), (68 + glintBoost).coerceIn(0, 152), (82 + glintBoost).coerceIn(0, 166))
                    }
                    val pondColB = if (isDay) Color.argb((baseClearA - 4).coerceAtLeast(22), 156, 170, 174) else Color.argb(baseClearA, 48, 60, 74)
                    val wym = 0.25f * (wy00 + wy10 + wy01 + wy11) + rip * 0.6f
                    pushTessellatedCell4TriGl(
                        opaque = false,
                        x0 = x0, y00 = wy00, z0 = z0, c00 = pondColA,
                        x0b = x0, y01 = wy01, z1 = z1, c01 = pondColB,
                        x1 = x1, y11 = wy11, z1b = z1, c11 = pondColA,
                        x1b = x1, y10 = wy10, z0b = z0, c10 = pondColB,
                        xm = xm, ym = wym, zm = zMidCell, cm = pondColA,
                    )
                } else if (hasPuddles) {
                    setMaterialPbr(4.0f, 0.14f, 0.0f, 0.42f)
                    // Coalescing Shallow-Water Rain Puddles: crystal-clear sky-reflective water film
                    val pDepth = 0.25f * (puddles[i00] + puddles[i10] + puddles[i01] + puddles[i11])
                    if (pDepth >= 0.0014f) {
                        val prip = sin(tSec * 4.0f + x * 1.1f + z * 0.9f) * 0.0025f
                        val py00 = y00 + 0.012f + puddles[i00].coerceAtLeast(pDepth * 0.6f) * 0.65f + prip
                        val py10 = y10 + 0.012f + puddles[i10].coerceAtLeast(pDepth * 0.6f) * 0.65f + prip
                        val py01 = y01 + 0.012f + puddles[i01].coerceAtLeast(pDepth * 0.6f) * 0.65f + prip
                        val py11 = y11 + 0.012f + puddles[i11].coerceAtLeast(pDepth * 0.6f) * 0.65f + prip

                        val hasW = x > 0 && (puddles[reg.idx2D(x - 1, z)] >= 0.0014f || puddles[reg.idx2D(x - 1, z + 1)] >= 0.0014f)
                        val hasE = x + 2 < sx && (puddles[reg.idx2D(x + 2, z)] >= 0.0014f || puddles[reg.idx2D(x + 2, z + 1)] >= 0.0014f)
                        val hasN = z > 0 && (puddles[reg.idx2D(x, z - 1)] >= 0.0014f || puddles[reg.idx2D(x + 1, z - 1)] >= 0.0014f)
                        val hasS = z + 2 < sz && (puddles[reg.idx2D(x, z + 2)] >= 0.0014f || puddles[reg.idx2D(x + 1, z + 2)] >= 0.0014f)

                        val axP = if (hasW) x0 else x0 + 0.05f
                        val cxP = if (hasE) x1 else x1 - 0.05f
                        val azP = if (hasN) z0 else z0 + 0.05f
                        val czP = if (hasS) z1 else z1 - 0.05f

                        val pAlpha = (20 + (pDepth * 850f).toInt()).coerceIn(18, 58)
                        val puddleCol = if (isDay) {
                            Color.argb(pAlpha, 178, 188, 194)
                        } else {
                            Color.argb(pAlpha, 48, 60, 74)
                        }
                        val cxCell = 0.5f * (x0 + x1)
                        val czCell = 0.5f * (z0 + z1)
                        val cyCell = reg.terrainHeightAt(cxCell, czCell) + 0.011f + pDepth * 0.65f + prip
                        val halfCell = 0.5f * (x1 - x0)
                        val baseRad = halfCell * (0.76f + 0.16f * (pDepth * 12f).coerceIn(0f, 1f))
                        for (sec in 0 until 8) {
                            val a0 = sec * (PI.toFloat() * 0.25f)
                            val a1 = (sec + 1) * (PI.toFloat() * 0.25f)
                            val dx0 = cos(a0); val dz0 = sin(a0)
                            val dx1 = cos(a1); val dz1 = sin(a1)
                            val wet0 = (dx0 > 0.35f && hasE) || (dx0 < -0.35f && hasW) || (dz0 > 0.35f && hasS) || (dz0 < -0.35f && hasN)
                            val wet1 = (dx1 > 0.35f && hasE) || (dx1 < -0.35f && hasW) || (dz1 > 0.35f && hasS) || (dz1 < -0.35f && hasN)
                            val r0 = if (wet0) halfCell * 1.12f else baseRad * (0.88f + 0.12f * sin(a0 * 3f + x * 1.3f + z * 1.9f))
                            val r1 = if (wet1) halfCell * 1.12f else baseRad * (0.88f + 0.12f * sin(a1 * 3f + x * 1.3f + z * 1.9f))
                            val px0 = cxCell + dx0 * r0; val pz0 = czCell + dz0 * r0
                            val px1 = cxCell + dx1 * r1; val pz1 = czCell + dz1 * r1
                            pushTriUpwardGl(
                                opaque = false,
                                ax = cxCell, ay = cyCell, az = czCell, ca = puddleCol,
                                bx = px0, by = reg.terrainHeightAt(px0, pz0) + 0.011f + pDepth * 0.45f, bz = pz0, cb = puddleCol,
                                cx = px1, cy = reg.terrainHeightAt(px1, pz1) + 0.011f + pDepth * 0.45f, cz = pz1, cc = puddleCol,
                            )
                        }
                    }
                }
            }
        }
    }

    private fun terrainCellColorArgb(reg: GroveFieldRegistry, x: Int, z: Int): Int {
        val cx = x.coerceIn(0, reg.sizeX - 1)
        val cz = z.coerceIn(0, reg.sizeZ - 1)
        val i2 = reg.idx2D(cx, cz)
        if (reg.waterDepthM[i2] > 0.02f) return Color.argb(255, 62, 76, 84)

        val s0 = reg.idxSoil(cx, 0, cz)
        val moist = reg.soilMoistureW[s0].coerceIn(0f, 1f)
        val shade = reg.canopyShadow2D[i2].coerceIn(0f, 1f)

        // Smooth 3x3 neighborhood rock-fraction interpolation for rounded stone-to-grass junctions!
        var rockAcc = 0f
        var wSum = 0f
        for (dz in -1..1) {
            for (dx in -1..1) {
                val nx = (cx + dx).coerceIn(0, reg.sizeX - 1)
                val nz = (cz + dz).coerceIn(0, reg.sizeZ - 1)
                val ni = reg.idx2D(nx, nz)
                val w = if (dx == 0 && dz == 0) 2.5f else if (dx == 0 || dz == 0) 1.0f else 0.6f
                val isRock = if (reg.soilConductivity[ni] > 1.75f) 1f else 0f
                rockAcc += isRock * w
                wSum += w
            }
        }
        val rockBlend = (rockAcc / wSum.coerceAtLeast(1f)).coerceIn(0f, 1f)

        var grassR = if (shade < 0.25f) 84 else 56
        var grassG = if (shade < 0.25f) (126 + (34f * moist).toInt()).coerceIn(90, 178) else (104 + (30f * moist).toInt()).coerceIn(76, 152)
        var grassB = if (shade < 0.25f) 58 else 52
        val biomeGl = SenviaNoaaBiomeAndWorldManager.activeBiome
        if (biomeGl == GroveBiomeEnvironment.SONORAN_ARID_DESERT) {
            grassR = 204; grassG = 168; grassB = 116
        } else if (biomeGl == GroveBiomeEnvironment.RED_ROCK_CANYON_MESA) {
            grassR = 178; grassG = 94; grassB = 62
        } else if (biomeGl == GroveBiomeEnvironment.TROPICAL_JUNGLE_PYRAMID) {
            grassR = 46; grassG = (118 + (28f * moist).toInt()).coerceIn(88, 154); grassB = 64
        }

        var r = (grassR + ((114 - grassR) * rockBlend).toInt()).coerceIn(38, 225)
        var g = (grassG + ((119 - grassG) * rockBlend).toInt()).coerceIn(48, 215)
        var b = (grassB + ((124 - grassB) * rockBlend).toInt()).coerceIn(42, 210)
        // Smooth Sanctuary Trail Network coloration (compacted crushed sandstone gravel + slate-moss curb edging)
        val cellWx = (cx + 0.5f) * reg.cellSizeX
        val cellWz = (cz + 0.5f) * reg.cellSizeZ
        val trailDist = GroveSanctuaryTrailNetwork.distanceToTrailCenterM(
            cellWx, cellWz,
            reg.worldExtentX(), reg.worldExtentZ(),
            sim.stoneGroveLibrary.presentInSector, sim.stoneGroveLibrary.centerX, sim.stoneGroveLibrary.centerZ,
            sim.kyotoTeahouse.presentInSector, sim.kyotoTeahouse.centerX, sim.kyotoTeahouse.centerZ,
        )
        if (trailDist < 1.05f) {
            val wBed = GroveSanctuaryTrailNetwork.trailSurfaceWeights(trailDist)
            if (trailDist in 0.74f..0.98f) {
                val curbW = 0.55f
                r = (r + ((122 - r) * curbW).toInt()).coerceIn(0, 255)
                g = (g + ((126 - g) * curbW).toInt()).coerceIn(0, 255)
                b = (b + ((118 - b) * curbW).toInt()).coerceIn(0, 255)
            } else {
                r = (r + ((198 - r) * wBed).toInt()).coerceIn(0, 255)
                g = (g + ((180 - g) * wBed).toInt()).coerceIn(0, 255)
                b = (b + ((144 - b) * wBed).toInt()).coerceIn(0, 255)
            }
        }
        val snowCov = SenviaNoaaBiomeAndWorldManager.seasonalSnowCoverAt(
            reg,
            cellWx,
            cellWz,
        )
        if (snowCov > 0.02f) {
            r = (r + ((236 - r) * snowCov).toInt()).coerceIn(0, 255)
            g = (g + ((244 - g) * snowCov).toInt()).coerceIn(0, 255)
            b = (b + ((252 - b) * snowCov).toInt()).coerceIn(0, 255)
        }
        return Color.argb(255, r, g, b)
    }

    private fun build3dModeledObeliskGl(wx: Float, yBase: Float, wz: Float, totalH: Float, baseHalfW: Float) {
        val pedH = totalH * 0.14f
        val shaftTopY = yBase + totalH * 0.83f
        val apexY = yBase + totalH
        val w0 = baseHalfW * 1.24f
        val w1 = baseHalfW * 0.94f
        val w2 = baseHalfW * 0.56f
        val stoneLight = 0xFFD6CFC2.toInt()
        val stoneMid = 0xFFB8B0A2.toInt()
        val goldApex = 0xFFEAB308.toInt()
        val goldBright = 0xFFFACC15.toInt()

        // 1. Stepped granite pedestal
        pushBox3D(true, wx, yBase + pedH * 0.5f, wz, w0, pedH * 0.5f, w0, stoneMid)
        // 2. 4-sided tapered monolith shaft
        val yS0 = yBase + pedH
        pushQuadAutoNormal(true, wx - w1, yS0, wz + w1, stoneLight, wx + w1, yS0, wz + w1, stoneLight, wx + w2, shaftTopY, wz + w2, stoneLight, wx - w2, shaftTopY, wz + w2, stoneLight)
        pushQuadAutoNormal(true, wx + w1, yS0, wz - w1, stoneMid, wx - w1, yS0, wz - w1, stoneMid, wx - w2, shaftTopY, wz - w2, stoneMid, wx + w2, shaftTopY, wz - w2, stoneMid)
        pushQuadAutoNormal(true, wx - w1, yS0, wz - w1, stoneMid, wx - w1, yS0, wz + w1, stoneMid, wx - w2, shaftTopY, wz + w2, stoneMid, wx - w2, shaftTopY, wz - w2, stoneMid)
        pushQuadAutoNormal(true, wx + w1, yS0, wz + w1, stoneLight, wx + w1, yS0, wz - w1, stoneLight, wx + w2, shaftTopY, wz - w2, stoneLight, wx + w2, shaftTopY, wz + w2, stoneLight)
        // 3. 4-face golden pyramidion apex
        pushTriAutoNormal(true, wx - w2, shaftTopY, wz + w2, goldBright, wx + w2, shaftTopY, wz + w2, goldBright, wx, apexY, wz, goldBright)
        pushTriAutoNormal(true, wx + w2, shaftTopY, wz - w2, goldApex, wx - w2, shaftTopY, wz - w2, goldApex, wx, apexY, wz, goldApex)
        pushTriAutoNormal(true, wx - w2, shaftTopY, wz - w2, goldApex, wx - w2, shaftTopY, wz + w2, goldApex, wx, apexY, wz, goldApex)
        pushTriAutoNormal(true, wx + w2, shaftTopY, wz + w2, goldBright, wx + w2, shaftTopY, wz - w2, goldBright, wx, apexY, wz, goldBright)
        // 4. Amber crystal finial & gently pulsing brazier flame spark
        val tSec = sim.solver.simTimeSec
        val flicker = 0.5f + 0.5f * sin(tSec * 5.2f + wx * 1.7f + wz * 2.3f)
        val isDayNow = sim.solarTracker.sunDirY > 0.02f
        pushOctaFoliageCluster(wx, apexY + 0.055f, wz, baseHalfW * 0.28f, if (isDayNow) 0xFFF59E0B.toInt() else 0xFFFFD54F.toInt())
        pushPoint(
            wx,
            apexY + 0.08f,
            wz,
            Color.argb(if (isDayNow) 195 else 242, 255, (190 + 48 * flicker).toInt().coerceIn(0, 255), 95),
            if (isDayNow) 5.5f else 9.5f,
        )
    }

    private fun buildSanctuaryFloraAndPetalDew(reg: GroveFieldRegistry, isDay: Boolean) {
        // 1. Full 3D Sanctuary Architecture: 3-tier octagonal plinth, 8 physical 3D pillars, 4 modeled 3D obelisks & opaque shingled roof dome!
        val arch = sim.sanctuaryArchitecture
        arch.configureInClearing(reg)
        val baseGy = arch.baseGroundY
        val yFloor = baseGy + GroveSanctuaryArchitecture.FLOOR_RISE_M
        val yEave = baseGy + GroveSanctuaryArchitecture.EAVE_HEIGHT_M
        val yApex = baseGy + GroveSanctuaryArchitecture.DOME_APEX_HEIGHT_M

        for (tier in 0..2) {
            val rTier = GroveSanctuaryArchitecture.OUTER_PLINTH_RADIUS_M * (1.14f - tier * 0.08f)
            val yBot = if (tier == 0) baseGy - 0.95f else baseGy + tier * 0.085f
            val yTop = baseGy + (tier + 1) * 0.095f
            pushRegularPrismVerticalGl(true, arch.centerX, yBot, yTop, arch.centerZ, rTier, rTier * 0.98f, 8, 0xFF8C96A4.toInt(), capTop = true)
        }
        val prevMedMat = curMatId
        val prevMedRough = curRoughness
        val prevMedEm = curEmissive
        val prevMedNs = curNormalStrength
        GroveOriginAndDodecagramSanctuary.emitPavilionDodecagramMedallionGl(
            centerX = arch.centerX,
            yFloor = yFloor,
            centerZ = arch.centerZ,
            activeSegment = sim.activeDodecagramSegment,
            simTimeSec = sim.solver.simTimeSec,
            setMaterial = { matId, rough, em, ns -> setMaterialPbr(matId, rough, em, ns) },
            emitQuad = { op, ax, ay, az, ca, bx, by, bz, cb, cx, cy, cz, cc, dx, dy, dz, cd ->
                pushQuadUpwardGl(op, ax, ay, az, ca, bx, by, bz, cb, cx, cy, cz, cc, dx, dy, dz, cd)
            },
            emitEllipsoid = { op, cx, cy, cz, rx, ry, rz, col, lon, lat ->
                pushEllipsoid3DGl(op, cx, cy, cz, rx, ry, rz, col, lon, lat)
            },
            emitPoint = { x, y, z, col, sz -> pushPoint(x, y, z, col, sz) },
        )
        setMaterialPbr(prevMedMat, prevMedRough, prevMedEm, prevMedNs)
        // Central carved octagonal Sanctuary altar + Modeled 3D Bronze Hearth Brazier & 8-Point Glyph Star!
        val tLightSec = sim.solver.simTimeSec
        val brazierBaseY = yFloor + 0.62f
        pushRegularPrismVerticalGl(true, arch.centerX, yFloor, brazierBaseY, arch.centerZ, 0.56f, 0.48f, 8, 0xFFCBD5E1.toInt(), capTop = true)
        pushFlatDiscDiamond(true, arch.centerX, brazierBaseY + 0.015f, arch.centerZ, 0.42f, 0xFF22D3EE.toInt())
        pushFlatDiscDiamond(true, arch.centerX, brazierBaseY + 0.022f, arch.centerZ, 0.30f, 0xFFF4C95D.toInt())
        for (leg in 0..2) {
            val la = leg * (2.0f * PI.toFloat() / 3.0f) + 0.4f
            pushTaperedPrism3D(true, arch.centerX + cos(la) * 0.24f, brazierBaseY, arch.centerZ + sin(la) * 0.24f, arch.centerX + cos(la) * 0.16f, brazierBaseY + 0.22f, arch.centerZ + sin(la) * 0.16f, 0.032f, 0.024f, 0xFF5D4037.toInt())
        }
        val hearthObj = SenviaWorldObjectRegistry.getObject(SenviaWorldObjectRegistry.ID_SANCTUARY_HEARTH)
        val hearthScale = (hearthObj?.scaleMul ?: 1.0f).coerceIn(0.60f, 1.80f)
        val hearthCol = hearthObj?.texture?.albedoArgb ?: 0xFF8D5B3C.toInt()
        pushRegularPrismVerticalGl(true, arch.centerX, brazierBaseY + 0.18f, brazierBaseY + 0.30f * hearthScale, arch.centerZ, 0.18f * hearthScale, 0.32f * hearthScale, 8, hearthCol, capTop = true)
        val hearthDryLit = sim.effectiveHearthBrazierLit
        pushFlatDiscDiamond(true, arch.centerX, brazierBaseY + 0.308f * hearthScale, arch.centerZ, 0.25f * hearthScale, if (hearthDryLit) 0xFFDC2626.toInt() else 0xFF27272A.toInt())
        if (hearthDryLit) {
            val prevMat = curMatId
            val prevRough = curRoughness
            val prevEm = curEmissive
            val prevNs = curNormalStrength
            val emBoost = (hearthObj?.texture?.emissive01 ?: 0.72f).coerceIn(0.25f, 1.5f) * 2.1f
            setMaterialPbr(5.0f, (hearthObj?.texture?.roughness01 ?: 0.25f), emBoost, 0.0f)
            val fPulse = 0.90f + 0.16f * sin(tLightSec * 9.6f)
            pushTaperedPrism3D(false, arch.centerX, brazierBaseY + 0.30f * hearthScale, arch.centerZ, arch.centerX + sin(tLightSec * 6.3f) * 0.02f, brazierBaseY + (0.30f + 0.32f * fPulse) * hearthScale, arch.centerZ, 0.11f * hearthScale, 0.012f, 0xCCFF9800.toInt())
            pushTaperedPrism3D(false, arch.centerX, brazierBaseY + 0.31f * hearthScale, arch.centerZ, arch.centerX, brazierBaseY + (0.31f + 0.21f * fPulse) * hearthScale, arch.centerZ, 0.062f * hearthScale, 0.008f, 0xEEFFF59D.toInt())
            pushPoint(arch.centerX, brazierBaseY + 0.44f * hearthScale, arch.centerZ, 0xFFFFB74D.toInt(), 9.5f)
            setMaterialPbr(7.0f, 0.50f, 1.0f, 0.0f)
            pushEllipsoid3DGl(false, arch.centerX, brazierBaseY + 0.42f * hearthScale, arch.centerZ, 0.44f * hearthScale, 0.34f * hearthScale, 0.44f * hearthScale, 0x2AFF9800, 6, 3)
            setMaterialPbr(prevMat, prevRough, prevEm, prevNs)
        }

        // 8 Physical 8-sided 3D Pillars with carved bases & capitals
        for (i in 0 until GroveSanctuaryArchitecture.PILLAR_COUNT) {
            val px = arch.pillarWorldX[i]
            val pz = arch.pillarWorldZ[i]
            pushRegularPrismVerticalGl(true, px, yFloor, yFloor + 0.36f, pz, 0.27f, 0.24f, 8, 0xFF7B8694.toInt(), capTop = true)
            pushRegularPrismVerticalGl(true, px, yFloor + 0.36f, yEave - 0.24f, pz, 0.21f, 0.175f, 8, 0xFF8D5B3C.toInt(), capTop = false)
            pushRegularPrismVerticalGl(true, px, yEave - 0.24f, yEave, pz, 0.20f, 0.29f, 8, 0xFFC59B6D.toInt(), capTop = true)
        }

        // 4 True 3D Modeled Obelisks scaled live by SenviaWorldObjectRegistry Basalt Axiom Stele
        val steleObj = SenviaWorldObjectRegistry.getObject(SenviaWorldObjectRegistry.ID_AXIOM_STELE)
        val steleScale = (steleObj?.scaleMul ?: 1.0f).coerceIn(0.55f, 2.0f)
        for (s in 0 until 4) {
            build3dModeledObeliskGl(arch.steleWorldX[s], yFloor, arch.steleWorldZ[s], totalH = 1.08f * steleScale, baseHalfW = 0.145f * steleScale)
        }

        // Pavilion Shingled Roof Dome + Rim Ring (auto-cutaway translucent along camera sightline!)
        val rEave = GroveSanctuaryArchitecture.PILLAR_RING_RADIUS_M + 0.46f
        val rOculus = 0.52f
        val archCutGl = sim.thirdPersonRig.shouldCutawayStructureRoof(arch.centerX, arch.centerZ, 3.45f, 3.45f, baseGy, yApex, sim.steward)
        val archRoofA = if (archCutGl) 72 else 255
        val roofTopCol = ((if (isDay) 0x003E4C5E else 0x00243040) or (archRoofA shl 24))
        val roofSoffitCol = (0x005A4232 or (archRoofA shl 24))
        for (i in 0 until 8) {
            val a0 = i * (PI.toFloat() * 0.25f) + (PI.toFloat() / 8f)
            val a1 = (i + 1) * (PI.toFloat() * 0.25f) + (PI.toFloat() / 8f)
            val c0 = cos(a0); val s0 = sin(a0)
            val c1 = cos(a1); val s1 = sin(a1)
            // Exterior slate roof slope
            pushQuadUpwardGl(
                opaque = !archCutGl,
                ax = arch.centerX + c0 * rEave, ay = yEave, az = arch.centerZ + s0 * rEave, ca = roofTopCol,
                bx = arch.centerX + c1 * rEave, by = yEave, bz = arch.centerZ + s1 * rEave, cb = roofTopCol,
                cx = arch.centerX + c1 * rOculus, cy = yApex, cz = arch.centerZ + s1 * rOculus, cc = roofTopCol,
                dx = arch.centerX + c0 * rOculus, dy = yApex, dz = arch.centerZ + s0 * rOculus, cd = roofTopCol,
            )
            // Interior timber soffit underside
            pushQuadAutoNormal(
                opaque = !archCutGl,
                ax = arch.centerX + c1 * (rEave * 0.96f), ay = yEave - 0.04f, az = arch.centerZ + s1 * (rEave * 0.96f), ca = roofSoffitCol,
                bx = arch.centerX + c0 * (rEave * 0.96f), by = yEave - 0.04f, bz = arch.centerZ + s0 * (rEave * 0.96f), cb = roofSoffitCol,
                cx = arch.centerX + c0 * rOculus, cy = yApex - 0.05f, cz = arch.centerZ + s0 * rOculus, cc = roofSoffitCol,
                dx = arch.centerX + c1 * rOculus, dy = yApex - 0.05f, dz = arch.centerZ + s1 * rOculus, cd = roofSoffitCol,
            )
        }

        // 2. Full 3D Stone Grove Library Structure (stepped granite plinth, masonry walls, portico columns & sightline cutaway slate roof!)
        val lib = sim.stoneGroveLibrary
        if (lib.presentInSector) {
            val lx = lib.centerX
            val lz = lib.centerZ
            val lgy = reg.terrainHeightAt(lx, lz)
            val hw = 3.1f
            val hd = 2.4f
            val wallH = 2.85f
            val yLibFloor = lgy + 0.24f
            val yLibEave = yLibFloor + wallH
            val yLibRidge = yLibEave + 1.18f
            val libCutGl = sim.thirdPersonRig.shouldCutawayStructureRoof(lx, lz, hw, hd, lgy, yLibRidge, sim.steward)
            val libRoofA = if (libCutGl) 72 else 255
            // Stepped granite plinth with deep -0.94m foundation skirt
            pushBox3D(true, lx, lgy - 0.35f, lz, hw + 0.28f, 0.59f, hd + 0.28f, 0xFF7B8492.toInt())
            // Back & side stone masonry walls + front flanking piers framing the 2.10m central arched portal on +Z
            pushBox3D(true, lx, yLibFloor + wallH * 0.5f, lz - hd + 0.18f, hw, wallH * 0.5f, 0.18f, 0xFF5D6675.toInt())
            pushBox3D(true, lx - hw + 0.18f, yLibFloor + wallH * 0.5f, lz, 0.18f, wallH * 0.5f, hd, 0xFF667080.toInt())
            pushBox3D(true, lx + hw - 0.18f, yLibFloor + wallH * 0.5f, lz, 0.18f, wallH * 0.5f, hd, 0xFF667080.toInt())
            // Front-left masonry pier `[lx - hw, lx - 1.05]` & front-right pier `[lx + 1.05, lx + hw]`
            val pierHalfW = (hw - 1.05f) * 0.5f
            pushBox3D(true, lx - hw + pierHalfW, yLibFloor + wallH * 0.5f, lz + hd - 0.18f, pierHalfW, wallH * 0.5f, 0.18f, 0xFF6E7888.toInt())
            pushBox3D(true, lx + hw - pierHalfW, yLibFloor + wallH * 0.5f, lz + hd - 0.18f, pierHalfW, wallH * 0.5f, 0.18f, 0xFF6E7888.toInt())
            // Upper portal stone lintel spanning `[lx - 1.08, lx + 1.08]`, `y in [yLibFloor + 2.05, yLibEave]`
            val lintelH = (wallH - 2.05f) * 0.5f
            pushBox3D(true, lx, yLibFloor + 2.05f + lintelH, lz + hd - 0.18f, 1.08f, lintelH, 0.18f, 0xFF838F9E.toInt())
            // Interior coffered ivory & slate reading-hall floor, mahogany rear bookshelf, central lectern & east reading table
            pushBox3D(true, lx, yLibFloor + 0.015f, lz, hw - 0.36f, 0.015f, hd - 0.36f, 0xFFA69882.toInt())
            pushBox3D(true, lx, yLibFloor + 1.08f, lz - hd + 0.34f, 2.38f, 1.06f, 0.14f, 0xFF5D3A24.toInt())
            pushRegularPrismVerticalGl(true, lx, yLibFloor + 0.02f, yLibFloor + 1.02f, lz + 0.15f, 0.18f, 0.14f, 6, 0xFF5D4037.toInt(), capTop = true)
            pushBox3D(true, lx, yLibFloor + 1.06f, lz + 0.15f, 0.24f, 0.04f, 0.16f, 0xFFFFF3C4.toInt())
            pushBox3D(true, lx + 1.45f, yLibFloor + 0.42f, lz - 0.15f, 0.37f, 0.36f, 0.25f, 0xFF6D4C41.toInt())
            // 4 Front Portico Columns aligned identically with solid colliders + Twin Bronze Reading Braziers
            val porticoXs = floatArrayOf(lx - 2.62f, lx - 1.18f, lx + 1.18f, lx + 2.62f)
            for (cIdx in porticoXs.indices) {
                pushRegularPrismVerticalGl(true, porticoXs[cIdx], yLibFloor, yLibEave, lz + hd + 0.06f, 0.17f, 0.15f, 8, 0xFF94A3B8.toInt(), capTop = true)
            }
            for (side in intArrayOf(-1, 1)) {
                val bxL = lx + side * 1.45f
                val bzL = lz + hd + 0.14f
                pushRegularPrismVerticalGl(true, bxL, yLibFloor, yLibFloor + 0.72f, bzL, 0.11f, 0.09f, 6, 0xFF5D4037.toInt(), capTop = true)
                pushRegularPrismVerticalGl(true, bxL, yLibFloor + 0.72f, yLibFloor + 0.86f, bzL, 0.14f, 0.18f, 6, 0xFF8D5B3C.toInt(), capTop = true)
                val lampDry = !sim.isPositionInWaterFeature(reg, bxL, bzL, yLibFloor + 0.88f)
                if (lampDry) {
                    pushTaperedPrism3D(false, bxL, yLibFloor + 0.86f, bzL, bxL, yLibFloor + 1.02f, bzL, 0.055f, 0.01f, 0xDDFFD54F.toInt())
                    pushPoint(bxL, yLibFloor + 0.96f, bzL, 0xFFFFCA62.toInt(), 6.8f)
                }
            }
            // Left & Right Pitched Slate Roof Slopes + Gable Triangles (auto-cutaway translucent along camera sightline!)
            val eaveOverW = hw + 0.32f
            val eaveOverD = hd + 0.28f
            val slateCol = ((if (isDay) 0x00334155 else 0x001E293B) or (libRoofA shl 24))
            val gableCol = (0x00475569 or (libRoofA shl 24))
            pushQuadUpwardGl(
                opaque = !libCutGl,
                ax = lx - eaveOverW, ay = yLibEave, az = lz - eaveOverD, ca = slateCol,
                bx = lx - eaveOverW, by = yLibEave, bz = lz + eaveOverD, cb = slateCol,
                cx = lx, cy = yLibRidge, cz = lz + eaveOverD, cc = slateCol,
                dx = lx, dy = yLibRidge, dz = lz - eaveOverD, cd = slateCol,
            )
            pushQuadUpwardGl(
                opaque = !libCutGl,
                ax = lx, ay = yLibRidge, az = lz - eaveOverD, ca = slateCol,
                bx = lx, by = yLibRidge, bz = lz + eaveOverD, cb = slateCol,
                cx = lx + eaveOverW, cy = yLibEave, cz = lz + eaveOverD, cc = slateCol,
                dx = lx + eaveOverW, dy = yLibEave, dz = lz - eaveOverD, cd = slateCol,
            )
            pushTriAutoNormal(!libCutGl, lx - eaveOverW, yLibEave, lz + hd, gableCol, lx + eaveOverW, yLibEave, lz + hd, gableCol, lx, yLibRidge, lz + hd, gableCol)
            pushTriAutoNormal(!libCutGl, lx + eaveOverW, yLibEave, lz - hd, gableCol, lx - eaveOverW, yLibEave, lz - hd, gableCol, lx, yLibRidge, lz - hd, gableCol)
            GroveSanctuaryCitadelComplex.emitCitadelComplexWingsGl(
                sim = sim, reg = reg, isDay = isDay, tSec = sim.solver.simTimeSec,
                emitBox = { op, cx, cy, cz, hx, hy, hz, col -> pushBox3D(op, cx, cy, cz, hx, hy, hz, col) },
                emitPrism = { op, x0, y0, z0, x1, y1, z1, r0, r1, col -> pushTaperedPrism3D(op, x0, y0, z0, x1, y1, z1, r0, r1, col) },
                emitQuad = { op, ax, ay, az, ca, bx, by, bz, cb, cx, cy, cz, cc, dx, dy, dz, cd -> pushQuadAutoNormal(op, ax, ay, az, ca, bx, by, bz, cb, cx, cy, cz, cc, dx, dy, dz, cd) },
                emitPoint = { x, y, z, col, sz -> pushPoint(x, y, z, col, sz) },
            )
        }

        // 2B. Arashiyama Kyoto Bamboo Teahouse (`Chashitsu`) with Engawa, Tatami, Shoji, Kettle Steam & Cutaway Hipped Roof
        if (sim.kyotoTeahouse.presentInSector) {
            buildKyotoTeahouseGl(reg, isDay, sim.solver.simTimeSec)
        }
        // 2C. Sierra-Style Stewardship World Objects (Woodshed + Stacked Firewood, Fallen Cedar, Flagstone Tiles, Tools, Quarry, Bridge)
        buildStewardshipWorldObjectsGl(reg, sim.solver.simTimeSec)
        // 2D. Modeled 3D Walkable Stairs, Canopy Overlook Balcony & Porch Steps
        GroveWalkableStairsAndPerchedOwl.emitStairsAndTerracesGl(
            sim = sim,
            emitBox = { op, cx, cy, cz, hx, hy, hz, col -> pushBox3D(op, cx, cy, cz, hx, hy, hz, col) },
            emitPrism = { op, x0, y0, z0, x1, y1, z1, r0, r1, col -> pushTaperedPrism3D(op, x0, y0, z0, x1, y1, z1, r0, r1, col) },
        )

        // All Sanctuary Artifacts (Candle Lantern, Harvest Gourd & Maple Litter, Basalt Cairn & Biome Shrines!)
        for (art in sim.sanctuaryArtifacts) {
            if (art.id == "reflecting_pond_basin") continue
            val ax = art.x; val ay = art.y; val az = art.z
            when (art.id) {
                "sanctuary_candle_lantern" -> {
                    // Modeled carved granite pedestal + 6-sided bronze/stone lantern cage + pagoda cap + candle flame!
                    pushRegularPrismVerticalGl(true, ax, ay, ay + 0.12f, az, 0.23f, 0.19f, 6, 0xFF64748B.toInt(), capTop = true)
                    pushRegularPrismVerticalGl(true, ax, ay + 0.12f, ay + 0.42f, az, 0.14f, 0.12f, 6, 0xFF788496.toInt(), capTop = true)
                    build3dHexBrassLanternGl(ax, ay + 0.54f, az, sim.effectiveCandleLanternLit, tLightSec, updateStewardPos = false, castGroundPool = sim.effectiveCandleLanternLit)
                }
                "autumn_harvest_gourd_litter" -> {
                    pushEllipsoid3DGl(true, ax, ay + 0.14f, az, 0.20f, 0.14f, 0.20f, 0xFFE67E22.toInt(), 6, 3)
                    pushTaperedPrism3D(true, ax, ay + 0.26f, az, ax + 0.03f, ay + 0.36f, az + 0.02f, 0.026f, 0.014f, 0xFF4E342E.toInt())
                    for (ml in 0 until 6) {
                        val ang = ml * 1.047f
                        pushFlatDiscDiamond(true, ax + cos(ang) * 0.34f, ay + 0.025f, az + sin(ang) * 0.34f, 0.08f, if ((ml and 1) == 0) 0xFFD97706.toInt() else 0xFFB91C1C.toInt())
                    }
                }
                "windward_basalt_cairn" -> {
                    for (tier in 0 until 5) {
                        val r = 0.30f - tier * 0.048f
                        val h = 0.095f
                        pushEllipsoid3DGl(true, ax + (tier % 2 - 0.5f) * 0.02f, ay + tier * 0.12f + 0.06f, az, r, h, r * 0.92f, if ((tier and 1) == 0) 0xFF64748B.toInt() else 0xFF475569.toInt(), 6, 2)
                    }
                }
                else -> {
                    pushRegularPrismVerticalGl(true, ax, ay, ay + 0.55f, az, 0.24f, 0.18f, 6, art.primaryArgb, capTop = true)
                    if (art.isLit) {
                        build3dHexBrassLanternGl(ax, ay + 0.67f, az, true, tLightSec, updateStewardPos = false, castGroundPool = true)
                    }
                }
            }
        }

        // Physical 3D Models for ALL Canonical GroveLightSourceRegistry Emitters (Zero Phantom Lights!)
        for (em in sim.lightRegistry.emitters) {
            when (em.kind) {
                GroveLightEmitterKind.PERIMETER_QUADRANT_CANDLE -> {
                    if (!isSphereInFrustumGl(em.x, em.z, 1.4f)) continue
                    val gyEm = reg.terrainHeightAt(em.x, em.z)
                    val dry = em.active && !sim.isPositionInWaterFeature(reg, em.x, em.z, gyEm + 0.24f)
                    pushRegularPrismVerticalGl(true, em.x, gyEm, gyEm + 0.16f, em.z, 0.13f, 0.11f, 6, 0xFF6B7280.toInt(), capTop = true)
                    for (s in 0..3) {
                        val sa = s * (PI.toFloat() * 0.5f) + 0.785f
                        pushTaperedPrism3D(true, em.x + cos(sa) * 0.075f, gyEm + 0.16f, em.z + sin(sa) * 0.075f, em.x + cos(sa) * 0.075f, gyEm + 0.30f, em.z + sin(sa) * 0.075f, 0.012f, 0.010f, 0xFF4B5563.toInt())
                    }
                    pushRegularPrismVerticalGl(true, em.x, gyEm + 0.30f, gyEm + 0.37f, em.z, 0.13f, 0.03f, 4, 0xFF475569.toInt(), capTop = true)
                    if (dry) {
                        pushRegularPrismVerticalGl(true, em.x, gyEm + 0.16f, gyEm + 0.24f, em.z, 0.032f, 0.030f, 6, 0xFFF5E6C8.toInt(), capTop = true)
                        pushTaperedPrism3D(false, em.x, gyEm + 0.24f, em.z, em.x, gyEm + 0.31f, em.z, 0.025f, 0.005f, 0xEEFFD54F.toInt())
                        pushPoint(em.x, gyEm + 0.29f, em.z, 0xFFFFCA62.toInt(), 5.5f)
                    }
                }
                GroveLightEmitterKind.BIOLUMINESCENT_GLOWCAP -> {
                    if (!isSphereInFrustumGl(em.x, em.z, 1.2f)) continue
                    val gyEm = reg.terrainHeightAt(em.x, em.z)
                    pushEllipsoid3DGl(true, em.x, gyEm + 0.03f, em.z, 0.18f, 0.06f, 0.16f, 0xFF365314.toInt(), 5, 2)
                    for (m in 0..3) {
                        val ma = m * 1.57f + 0.4f
                        val mr = 0.06f + (m % 2) * 0.05f
                        val mx = em.x + cos(ma) * mr
                        val mz = em.z + sin(ma) * mr
                        val sh = 0.08f + (m % 3) * 0.035f
                        pushTaperedPrism3D(true, mx, gyEm + 0.03f, mz, mx, gyEm + 0.03f + sh, mz, 0.015f, 0.010f, 0xFFCCFBF1.toInt())
                        val prevMat = curMatId
                        val prevRough = curRoughness
                        val prevEm = curEmissive
                        val prevNs = curNormalStrength
                        setMaterialPbr(5.0f, 0.28f, if (!isDay) 1.45f else 0.42f, 0.0f)
                        pushEllipsoid3DGl(false, mx, gyEm + 0.04f + sh, mz, 0.052f, 0.024f, 0.052f, if (!isDay) 0xEE2DD4BF.toInt() else 0xAA14B8A6.toInt(), 5, 2)
                        if (!isDay && m == 0) {
                            pushPoint(mx, gyEm + 0.08f + sh, mz, 0xEEA7F3D0.toInt(), 5.2f)
                        }
                        setMaterialPbr(prevMat, prevRough, prevEm, prevNs)
                    }
                }
                else -> Unit
            }
        }

        // Stage 123: Complete OpenGL Parity for Logarithmic Flora (Sword Ferns & Riparian Cattails),
        // Forest-Floor Micro-Ecology (Fallen Nurse Logs, Mushroom Colonies, Wild Roses, Bunchgrass) & Placed CAD .OBJ Props!
        val entBiome = SenviaNoaaBiomeAndWorldManager.activeBiome
        for (fn in sim.logarithmicFlora.swordFerns) {
            if (SenviaEnterableBuildingInteriors.isInsideCourtyard(reg, entBiome, fn.x, fn.z, 0.95f)) continue
            if (!isSphereInFrustumGl(fn.x, fn.z, 1.2f)) continue
            val fgy = reg.terrainHeightAt(fn.x, fn.z)
            val cnt = fn.frondCount.coerceIn(5, 10)
            for (k in 0 until cnt) {
                val az = fn.seedPhaseRad + k * (2f * PI.toFloat() / cnt)
                val len = fn.frondLengthM.coerceIn(0.28f, 0.72f)
                val mx = fn.x + cos(az) * len * 0.55f
                val my = fgy + fn.crownArchM.coerceIn(0.18f, 0.48f)
                val mz = fn.z + sin(az) * len * 0.55f
                val tx = fn.x + cos(az) * len
                val ty = fgy + 0.08f
                val tz = fn.z + sin(az) * len
                val rx = -sin(az) * 0.065f; val rz = cos(az) * 0.065f
                val fCol = if ((k and 1) == 0) 0xFF2E7D32.toInt() else 0xFF388E3C.toInt()
                pushQuadAutoNormal(true, fn.x, fgy + 0.04f, fn.z, 0xFF1B5E20.toInt(), mx - rx, my, mz - rz, fCol, tx, ty, tz, 0xFF4CAF50.toInt(), mx + rx, my, mz + rz, fCol)
            }
        }
        for (rd in sim.logarithmicFlora.riparianCattails) {
            if (SenviaEnterableBuildingInteriors.isInsideCourtyard(reg, entBiome, rd.x, rd.z, 0.95f)) continue
            if (!isSphereInFrustumGl(rd.x, rd.z, 1.2f)) continue
            val rgy = reg.terrainHeightAt(rd.x, rd.z)
            val cnt = rd.culmCount.coerceIn(3, 7)
            for (k in 0 until cnt) {
                val az = rd.seedPhaseRad + k * 1.12f
                val ox = rd.x + cos(az) * 0.14f; val oz = rd.z + sin(az) * 0.14f
                val h = rd.stalkHeightM * (0.78f + (k % 3) * 0.12f)
                pushTaperedPrism3D(true, ox, rgy, oz, ox + cos(az) * 0.06f, rgy + h, oz + sin(az) * 0.06f, 0.018f, 0.008f, 0xFF4D7C0F.toInt())
                if (rd.hasVelvetSpike && k < 2) {
                    pushTaperedPrism3D(true, ox + cos(az) * 0.045f, rgy + h * 0.68f, oz + sin(az) * 0.045f, ox + cos(az) * 0.055f, rgy + h * 0.90f, oz + sin(az) * 0.055f, 0.032f, 0.028f, 0xFF4E342E.toInt())
                }
            }
        }
        val micro = sim.microEcology
        for (log in micro.fallenBranches) {
            if (SenviaEnterableBuildingInteriors.isInsideCourtyard(reg, entBiome, 0.5f * (log.x0 + log.x1), 0.5f * (log.z0 + log.z1), 0.95f)) continue
            val r = log.initialRadiusM.coerceIn(0.05f, 0.22f)
            pushTaperedPrism3D(true, log.x0, log.y0 + r * 0.6f, log.z0, log.x1, log.y1 + r * 0.5f, log.z1, r, r * 0.72f, 0xFF5D4037.toInt())
            if (log.colonizedByFungi) {
                val mx = 0.5f * (log.x0 + log.x1); val my = 0.5f * (log.y0 + log.y1) + r; val mz = 0.5f * (log.z0 + log.z1)
                pushFlatDiscDiamond(true, mx, my, mz, r * 1.1f, 0xFF65A30D.toInt())
            }
        }
        for (mc in micro.mushroomColonies) {
            if (SenviaEnterableBuildingInteriors.isInsideCourtyard(reg, entBiome, mc.centerX, mc.centerZ, 0.95f)) continue
            if (!isSphereInFrustumGl(mc.centerX, mc.centerZ, mc.colonyRadiusM + 0.8f)) continue
            val caps = mc.fruitingCapCount.coerceIn(2, 6)
            for (m in 0 until caps) {
                val ang = mc.id * 0.9f + m * (2f * PI.toFloat() / caps)
                val mx = mc.centerX + cos(ang) * mc.colonyRadiusM * 0.58f
                val mz = mc.centerZ + sin(ang) * mc.colonyRadiusM * 0.58f
                val mgy = reg.terrainHeightAt(mx, mz)
                val stemH = 0.07f + 0.06f * mc.maturity
                pushTaperedPrism3D(true, mx, mgy, mz, mx, mgy + stemH, mz, 0.018f, 0.012f, 0xFFF5EFE6.toInt())
                pushEllipsoid3DGl(true, mx, mgy + stemH + 0.015f, mz, 0.052f, 0.024f, 0.052f, mc.capArgb, 5, 2)
            }
        }
        for (wr in micro.wildRoses) {
            if (SenviaEnterableBuildingInteriors.isInsideCourtyard(reg, entBiome, wr.x, wr.z, 0.95f)) continue
            if (!isSphereInFrustumGl(wr.x, wr.z, 1.0f)) continue
            val wgy = reg.terrainHeightAt(wr.x, wr.z)
            for (c in 0 until 4) {
                val az = wr.id * 1.1f + c * 1.57f
                val tx = wr.x + cos(az) * 0.36f; val ty = wgy + wr.caneHeightM.coerceIn(0.32f, 0.78f); val tz = wr.z + sin(az) * 0.36f
                pushTaperedPrism3D(true, wr.x, wgy, wr.z, tx, ty, tz, 0.018f, 0.008f, 0xFF3F6212.toInt())
                pushEllipsoid3DGl(true, tx, ty + 0.02f, tz, 0.045f, 0.028f, 0.045f, 0xFFF472B6.toInt(), 4, 2)
            }
        }
        for (bg in micro.bunchgrasses) {
            if (SenviaEnterableBuildingInteriors.isInsideCourtyard(reg, entBiome, bg.x, bg.z, 0.95f)) continue
            if (!isSphereInFrustumGl(bg.x, bg.z, 0.8f)) continue
            val bgy = reg.terrainHeightAt(bg.x, bg.z)
            val bh = bg.bladeHeightM.coerceIn(0.14f, 0.42f)
            val gCol = if (bg.greenness > 0.5f) 0xFF4D7C0F.toInt() else 0xFFA16207.toInt()
            for (k in 0 until 3) {
                val az = bg.id * 0.7f + k * 2.094f
                pushTaperedPrism3D(true, bg.x, bgy, bg.z, bg.x + cos(az) * 0.14f, bgy + bh, bg.z + sin(az) * 0.14f, 0.022f, 0.004f, gCol)
            }
        }
        // User-placed 3D Wavefront CAD .OBJ Props in Sanctuary Grove (with 42° crease-smoothed normals!)
        for (prop in com.senvia.workspace.cad.SenviaGroveObjStudioBridge.interactiveProps) {
            val mesh = prop.mesh
            val vc = mesh.vertexCount
            val tc = mesh.triangleCount
            if (vc < 3 || tc < 1) continue
            val yaw = prop.baseYawRad + prop.spinYawRad
            val cy = cos(yaw); val sy = sin(yaw)
            val cp = cos(prop.windPitchRad); val sp = sin(prop.windPitchRad)
            val cr = cos(prop.windRollRad); val sr = sin(prop.windRollRad)
            val sc = prop.scaleMeters
            val verts = mesh.verticesXYZ
            val tris = mesh.triIndices
            val smoothOk = tc <= 1200
            val tx = FloatArray(vc); val ty = FloatArray(vc); val tz = FloatArray(vc)
            for (vIdx in 0 until vc) {
                val lx = verts[vIdx * 3] * sc; val ly = verts[vIdx * 3 + 1] * sc; val lz = verts[vIdx * 3 + 2] * sc
                val x1 = lx * cr - ly * sr; val y1 = lx * sr + ly * cr; val z2 = y1 * sp + lz * cp
                tx[vIdx] = prop.worldX + x1 * cy + z2 * sy
                ty[vIdx] = prop.worldY + y1 * cp - lz * sp
                tz[vIdx] = prop.worldZ - x1 * sy + z2 * cy
            }
            val fnx = FloatArray(tc); val fny = FloatArray(tc); val fnz = FloatArray(tc)
            val vnx = if (smoothOk) FloatArray(vc) else FloatArray(0)
            val vny = if (smoothOk) FloatArray(vc) else FloatArray(0)
            val vnz = if (smoothOk) FloatArray(vc) else FloatArray(0)
            for (t in 0 until tc) {
                val i0 = tris[t * 3]; val i1 = tris[t * 3 + 1]; val i2 = tris[t * 3 + 2]
                if (i0 < vc && i1 < vc && i2 < vc) {
                    val ux = tx[i1] - tx[i0]; val uy = ty[i1] - ty[i0]; val uz = tz[i1] - tz[i0]
                    val wx = tx[i2] - tx[i0]; val wy = ty[i2] - ty[i0]; val wz = tz[i2] - tz[i0]
                    var nx = uy * wz - uz * wy; var ny = uz * wx - ux * wz; var nz = ux * wy - uy * wx
                    val len = sqrt(nx * nx + ny * ny + nz * nz)
                    if (len > 1e-6f) {
                        nx /= len; ny /= len; nz /= len
                        fnx[t] = nx; fny[t] = ny; fnz[t] = nz
                        if (smoothOk) {
                            vnx[i0] += nx; vny[i0] += ny; vnz[i0] += nz
                            vnx[i1] += nx; vny[i1] += ny; vnz[i1] += nz
                            vnx[i2] += nx; vny[i2] += ny; vnz[i2] += nz
                        }
                    }
                }
            }
            if (smoothOk) {
                for (vIdx in 0 until vc) {
                    val len = sqrt(vnx[vIdx] * vnx[vIdx] + vny[vIdx] * vny[vIdx] + vnz[vIdx] * vnz[vIdx])
                    if (len > 1e-6f) { vnx[vIdx] /= len; vny[vIdx] /= len; vnz[vIdx] /= len }
                }
            }
            val creaseCos = 0.743f // cos(42 deg)
            val stepT = if (tc > 1200) 2 else 1
            var t = 0
            while (t < tc) {
                val i0 = tris[t * 3]; val i1 = tris[t * 3 + 1]; val i2 = tris[t * 3 + 2]
                if (i0 < vc && i1 < vc && i2 < vc) {
                    val nxF = fnx[t]; val nyF = fny[t]; val nzF = fnz[t]
                    if (smoothOk && (nxF != 0f || nyF != 0f || nzF != 0f)) {
                        val d0 = vnx[i0] * nxF + vny[i0] * nyF + vnz[i0] * nzF
                        val d1 = vnx[i1] * nxF + vny[i1] * nyF + vnz[i1] * nzF
                        val d2 = vnx[i2] * nxF + vny[i2] * nyF + vnz[i2] * nzF
                        pushLitVert(true, tx[i0], ty[i0], tz[i0], if (d0 >= creaseCos) vnx[i0] else nxF, if (d0 >= creaseCos) vny[i0] else nyF, if (d0 >= creaseCos) vnz[i0] else nzF, prop.primaryArgb)
                        pushLitVert(true, tx[i1], ty[i1], tz[i1], if (d1 >= creaseCos) vnx[i1] else nxF, if (d1 >= creaseCos) vny[i1] else nyF, if (d1 >= creaseCos) vnz[i1] else nzF, prop.primaryArgb)
                        pushLitVert(true, tx[i2], ty[i2], tz[i2], if (d2 >= creaseCos) vnx[i2] else nxF, if (d2 >= creaseCos) vny[i2] else nyF, if (d2 >= creaseCos) vnz[i2] else nzF, prop.primaryArgb)
                    } else {
                        pushTriAutoNormal(
                            true,
                            tx[i0], ty[i0], tz[i0], prop.primaryArgb,
                            tx[i1], ty[i1], tz[i1], prop.primaryArgb,
                            tx[i2], ty[i2], tz[i2], prop.primaryArgb,
                        )
                    }
                }
                t += stepT
            }
            if (prop.isLit) {
                pushPoint(prop.worldX, prop.worldY + sc * 0.9f, prop.worldZ, 0xFFFDE047.toInt(), 9.0f)
            }
        }
        // Optional Subsurface Tap-Root Networks when Steward enables Tap Roots view!
        if (showTapRoots) {
            for (tree in sim.treeEntities) {
                val tgy = reg.terrainHeightAt(tree.baseX, tree.baseZ)
                pushTaperedPrism3D(false, tree.baseX, tgy + 0.05f, tree.baseZ, tree.baseX, tgy - 1.35f, tree.baseZ, 0.14f, 0.03f, 0xBB92400E.toInt())
                for (r in 0 until 4) {
                    val az = tree.entityIndex * 0.8f + r * 1.57f
                    pushTaperedPrism3D(false, tree.baseX, tgy - 0.18f, tree.baseZ, tree.baseX + cos(az) * 1.25f, tgy - 0.65f, tree.baseZ + sin(az) * 1.25f, 0.07f, 0.015f, 0xAA78350F.toInt())
                }
            }
        }

        // 28 Meadow Clover & Wildflower Blossoms
        for (cp in sim.floraAndCollisions.cloverPatches) {
            val gy = reg.terrainHeightAt(cp.x, cp.z) + 0.022f
            val matR = cp.radiusM * 0.72f
            pushFlatDiscDiamond(true, cp.x, gy, cp.z, matR, 0xFF3E7B3B.toInt())
            val blossomCol = if (cp.pinkBlossomVariety) 0xFFF48FB1.toInt() else 0xFFFFF9E6.toInt()
            val cnt = min(cp.flowerCount, 7)
            for (f in 0 until cnt) {
                val ang = cp.seedAngleRad + 0.65f + f * 2.39996f
                val rr = cp.radiusM * (0.20f + 0.56f * ((f + 1).toFloat() / (cnt + 1).toFloat()))
                val fx = cp.x + cos(ang) * rr
                val fz = cp.z + sin(ang) * rr
                val fy = reg.terrainHeightAt(fx, fz) + 0.068f
                pushBox3D(true, fx, fy, fz, 0.032f, 0.024f, 0.032f, blossomCol)
            }
        }

        // Relatable Outlined Circle/Oval Dew Drops (camera-facing thin 3D rings, low brightness, zero glaring dots)
        val dewList = sim.dewAndRainEngine.dewBeads
        val dewRimCol = if (isDay) Color.argb(124, 194, 228, 242) else Color.argb(98, 152, 200, 226)
        val dewGlintCol = if (isDay) Color.argb(92, 230, 248, 255) else Color.argb(72, 206, 234, 250)
        val camRx = camHorizRightX
        val camRz = camHorizRightZ
        val dewAxes = FloatArray(2)
        val dewSegs = 8
        for (i in dewList.indices) {
            val b = dewList[i]
            if (b.radiusMm < 0.09f) continue
            val baseM = (0.0048f + b.radiusMm * 0.0056f).coerceIn(0.0052f, 0.0155f)
            GroveDewAndTopographicRainEngine.dewAspectAxes(b.radiusMm, baseM, dewAxes)
            val rxM = dewAxes[0]
            val ryM = dewAxes[1] * 0.88f
            val innerScale = 0.72f
            val wy = b.worldY + 0.010f
            for (s in 0 until dewSegs) {
                val a0 = s * (2.0f * PI.toFloat() / dewSegs)
                val a1 = (s + 1) * (2.0f * PI.toFloat() / dewSegs)
                val c0 = cos(a0); val s0 = sin(a0)
                val c1 = cos(a1); val s1 = sin(a1)
                val colSeg = if (s == 2 || s == 3) dewGlintCol else dewRimCol
                val o0x = b.worldX + camRx * (c0 * rxM)
                val o0y = wy + s0 * ryM
                val o0z = b.worldZ + camRz * (c0 * rxM)
                val o1x = b.worldX + camRx * (c1 * rxM)
                val o1y = wy + s1 * ryM
                val o1z = b.worldZ + camRz * (c1 * rxM)
                val i0x = b.worldX + camRx * (c0 * rxM * innerScale)
                val i0y = wy + s0 * ryM * innerScale
                val i0z = b.worldZ + camRz * (c0 * rxM * innerScale)
                val i1x = b.worldX + camRx * (c1 * rxM * innerScale)
                val i1y = wy + s1 * ryM * innerScale
                val i1z = b.worldZ + camRz * (c1 * rxM * innerScale)
                pushQuadAutoNormal(false, o0x, o0y, o0z, colSeg, o1x, o1y, o1z, colSeg, i1x, i1y, i1z, colSeg, i0x, i0y, i0z, colSeg)
            }
        }
    }

    private fun buildCanopyTrees3D(reg: GroveFieldRegistry) {
        val season = sim.microEcology.currentSeason
        val phen = sim.microEcology.phenology
        for (tree in sim.treeEntities) {
            // Stage 132: Frustum culling + 3-tier distance LOD cuts tree vertex load by ~65% with zero pop-in!
            if (!isSphereInFrustumGl(tree.baseX, tree.baseZ, 4.6f)) continue
            val treeDistSqGl = (tree.baseX - eyeX) * (tree.baseX - eyeX) + (tree.baseZ - eyeZ) * (tree.baseZ - eyeZ)
            val treeLod = GroveObjectProcessPipeline.evaluateContinuousLod(sqrt(treeDistSqGl), cameraZoom)
            val nearTreeLodGl = treeLod.nearHero01 > 0.08f
            val midTreeLodGl = treeLod.midDetail01 > 0.08f
            val segs = tree.canopySegments
            val barkCol = when {
                tree.genome.speciesId.contains("thuja") -> 0xFF6D4C41.toInt()
                tree.genome.speciesId.contains("pinus") -> 0xFF795548.toInt()
                else -> 0xFF5D4A3E.toInt()
            }
            val leafCol = GroveCalendarPhenology.foliageColorFor(
                summerArgb = tree.genome.foliageSummerArgb,
                autumnArgb = tree.genome.foliageAutumnArgb,
                isDeciduous = tree.genome.isDeciduous,
                phenology = phen,
                speciesSeed = tree.entityIndex,
                solarExposure01 = 0.55f,
            )
            val budColGl = GroveCalendarPhenology.budColorFor(phen, tree.genome.isDeciduous)
            val ageFullGl = ((tree.maturityScale - 0.48f) / 0.72f).coerceIn(0.0f, 1.0f)
            val spIdGl = tree.genome.speciesId
            val isPineGl = spIdGl.contains("pinus") || spIdGl.contains("pseudotsuga") || spIdGl.contains("thuja") || spIdGl.contains("picea") || spIdGl.contains("abies")
            val isCactusGl = (spIdGl == "carnegiea_saguaro")
            val treeBaseGy = reg.terrainHeightAt(tree.baseX, tree.baseZ)
            // Soft ground-contact ambient-occlusion shadow disc beneath every tree trunk in OpenGL!
            val shRad = (0.72f + 0.92f * tree.maturityScale).coerceIn(0.65f, 2.25f)
            pushFlatDiscDiamond(false, tree.baseX, treeBaseGy + 0.018f, tree.baseZ, shRad, 0x4406100C)
            pushFlatDiscDiamond(false, tree.baseX, treeBaseGy + 0.021f, tree.baseZ, shRad * 0.55f, 0x56040A08)

            // Basal trunk cylinder is pushed FIRST, then trunk-bound collar skirt & 3-segment tangent roots are seated over it
            val lodSegCap = (48 + (120f * treeLod.nearHero01 + 52f * treeLod.midDetail01).toInt()).coerceIn(48, 220)
            val maxSegs = if (isPineGl) segs.size else min(segs.size, lodSegCap)
            val tSecGl = sim.solver.simTimeSec
            val isMapleGl = spIdGl.startsWith("acer_")
            val isWinterBareGl = (tree.genome.isDeciduous && season == GroveSeason.WINTER_DORMANCY)
            for (s in 0 until maxSegs) {
                val seg = segs[s]
                if (isPineGl && !GroveWalkableStairsAndPerchedOwl.shouldKeepTreeSegmentGl(seg.depth, s, true, treeLod.nearHero01, treeLod.midDetail01)) continue
                val segTaper = (1.0f - (s.toFloat() / maxSegs.coerceAtLeast(1).toFloat()) * 0.28f).coerceIn(0.65f, 1.0f)
                setMaterialPbr(1.0f, 0.86f, 0.0f, 0.95f)
                pushTaperedPrism3D(
                    opaque = true,
                    x0 = seg.x0, y0 = seg.y0, z0 = seg.z0,
                    x1 = seg.x1, y1 = seg.y1, z1 = seg.z1,
                    r0 = (seg.r0 * segTaper).coerceAtLeast(0.025f),
                    r1 = (seg.r1 * segTaper).coerceAtLeast(0.018f),
                    colorArgb = barkCol,
                )
                if (s == 0 && !isCactusGl && midTreeLodGl) {
                    val bx = tree.baseX
                    val bz = tree.baseZ
                    val bGy = treeBaseGy
                    val trunkR = seg.r0.coerceAtLeast(0.11f)
                    val trunkOuterR = trunkR * 1.48f
                    val collarOuterR = trunkOuterR * (1.85f + 0.65f * ageFullGl)
                    val collarInnerCol = 0xFF4A3B2C.toInt()
                    val collarMossCol = 0xFF466838.toInt()
                    for (sec in 0 until 8) {
                        val a0 = sec * (PI.toFloat() * 0.25f)
                        val a1 = (sec + 1) * (PI.toFloat() * 0.25f)
                        val ix0 = bx + cos(a0) * (trunkOuterR * 0.72f)
                        val iz0 = bz + sin(a0) * (trunkOuterR * 0.72f)
                        val ix1 = bx + cos(a1) * (trunkOuterR * 0.72f)
                        val iz1 = bz + sin(a1) * (trunkOuterR * 0.72f)
                        val ox0 = bx + cos(a0) * collarOuterR
                        val oz0 = bz + sin(a0) * collarOuterR
                        val ox1 = bx + cos(a1) * collarOuterR
                        val oz1 = bz + sin(a1) * collarOuterR
                        pushQuadUpwardGl(
                            opaque = true,
                            ax = ix0, ay = reg.terrainHeightAt(ix0, iz0) + trunkOuterR * 0.34f, az = iz0, ca = collarInnerCol,
                            bx = ix1, by = reg.terrainHeightAt(ix1, iz1) + trunkOuterR * 0.34f, bz = iz1, cb = collarInnerCol,
                            cx = ox1, cy = reg.terrainHeightAt(ox1, oz1) + 0.018f, cz = oz1, cc = collarMossCol,
                            dx = ox0, dy = reg.terrainHeightAt(ox0, oz0) + 0.018f, dz = oz0, cd = collarMossCol,
                        )
                    }
                    if (nearTreeLodGl) {
                        val rFade = treeLod.nearHero01
                        val nRoots = 5 + (tree.entityIndex and 1)
                        val seedPhase = (tree.entityIndex and 255) * 0.37f
                        for (ri in 0 until nRoots) {
                            val az0 = seedPhase + ri * (2.0f * PI.toFloat() / nRoots.toFloat())
                            val rSpan = trunkOuterR * (2.1f + 1.45f * ageFullGl) * (0.45f + 0.55f * rFade)
                            val rootR0 = trunkOuterR * 0.44f * (0.45f + 0.55f * rFade)
                            val rootR1 = trunkOuterR * 0.28f * (0.45f + 0.55f * rFade)
                            val rootR2 = trunkOuterR * 0.16f * (0.45f + 0.55f * rFade)
                            val rx0 = bx + cos(az0) * (trunkOuterR * 0.62f)
                            val rz0 = bz + sin(az0) * (trunkOuterR * 0.62f)
                            val ry0 = reg.terrainHeightAt(rx0, rz0) + trunkOuterR * 0.52f
                            val sx1 = bx + cos(az0 + 0.08f) * (rSpan * 0.34f)
                            val sz1 = bz + sin(az0 + 0.08f) * (rSpan * 0.34f)
                            val sy1 = reg.terrainHeightAt(sx1, sz1) + trunkOuterR * 0.30f * rFade
                            val kx = bx + cos(az0 + 0.18f) * (rSpan * 0.68f)
                            val kz = bz + sin(az0 + 0.18f) * (rSpan * 0.68f)
                            val ky = reg.terrainHeightAt(kx, kz) + trunkOuterR * 0.16f * rFade
                            val txR = bx + cos(az0 + 0.28f) * rSpan
                            val tzR = bz + sin(az0 + 0.28f) * rSpan
                            val tyR = reg.terrainHeightAt(txR, tzR) - 0.035f
                            pushTaperedPrism3D(true, rx0, ry0, rz0, sx1, sy1, sz1, rootR0, rootR1, barkCol)
                            pushTaperedPrism3D(true, sx1, sy1, sz1, kx, ky, kz, rootR1, rootR2, barkCol)
                            pushTaperedPrism3D(true, kx, ky, kz, txR, tyR, tzR, rootR2, trunkOuterR * 0.06f, barkCol)
                            if (rFade > 0.15f && (ri and 1) == 0) {
                                setMaterialPbr(0.0f, 0.88f, 0.0f, 0.85f)
                                pushEllipsoid3DGl(true, kx, ky + trunkR * 0.06f, kz, trunkR * 0.34f * rFade, trunkR * 0.12f * rFade, trunkR * 0.28f * rFade, 0xFF3E6B38.toInt(), 5, 2)
                                setMaterialPbr(1.0f, 0.86f, 0.0f, 0.95f)
                            }
                        }
                    }
                }
                val pineInteriorBough = isPineGl && seg.depth >= 2 && seg.y1 > treeBaseGy + 1.15f
                val hasLeavesGl = !isCactusGl && !isWinterBareGl && (seg.leafClusterRadius > 0.02f)

                // Visible forked secondary woody twiglets along intermediate & outer limbs (smooth LOD)
                if (nearTreeLodGl && !isCactusGl && !isPineGl && seg.depth in 2..4 && ((s + tree.entityIndex) and 1) == 0) {
                    val fAng = (s * 2.39996f) + tree.entityIndex * 0.7f
                    val brLen = sqrt((seg.x1 - seg.x0) * (seg.x1 - seg.x0) + (seg.y1 - seg.y0) * (seg.y1 - seg.y0) + (seg.z1 - seg.z0) * (seg.z1 - seg.z0)).coerceAtLeast(0.18f)
                    val twLen = brLen * 0.55f * (0.4f + 0.6f * treeLod.nearHero01)
                    val midX = 0.58f * seg.x1 + 0.42f * seg.x0
                    val midY = 0.58f * seg.y1 + 0.42f * seg.y0
                    val midZ = 0.58f * seg.z1 + 0.42f * seg.z0
                    val tx = midX + cos(fAng) * twLen * 0.76f
                    val ty = midY + twLen * 0.44f
                    val tz = midZ + sin(fAng) * twLen * 0.76f
                    pushTaperedPrism3D(true, midX, midY, midZ, tx, ty, tz, seg.r1.coerceAtLeast(0.015f), seg.r1 * 0.45f, barkCol)
                    if (hasLeavesGl && seg.depth >= 3) {
                        setMaterialPbr(2.0f, 0.62f, 0.0f, 0.65f)
                        val heightRelTw = (ty - treeBaseGy).coerceAtLeast(0f)
                        val wAmpTw = 0.014f * heightRelTw.coerceIn(0f, 3.5f) * (0.55f + 0.45f * sim.skyClouds.cloudCoverageFraction)
                        val sxTw = sin(tSecGl * 1.45f + tx * 0.65f) * wAmpTw
                        val szTw = cos(tSecGl * 1.18f + tz * 0.60f) * wAmpTw * 0.75f
                        pushDispersedLeafSprigGl(tx + sxTw, ty, tz + szTw, (seg.leafClusterRadius * 0.68f).coerceIn(0.10f, 0.36f), fAng, leafCol)
                    }
                }

                // Render dormant winter buds, swelling spring leaf buds & pine apical candles directly at twig tips!
                if (!isCactusGl && seg.budRadius > 0.008f && midTreeLodGl) {
                    val bR = (seg.budRadius * (0.75f + 0.55f * phen.budSwelling01)).coerceIn(0.012f, 0.085f)
                    setMaterialPbr(2.0f, 0.55f, 0.0f, 0.72f)
                    pushEllipsoid3DGl(true, seg.x1, seg.y1 + bR * 0.55f, seg.z1, bR * 0.72f, bR * 1.38f, bR * 0.72f, budColGl, 5, 2)
                }

                val segLeafCol = if (seg.leafClusterRadius > 0.02f && seg.tintArgb != 0xFF6D5442.toInt()) seg.tintArgb else leafCol
                if ((hasLeavesGl && seg.depth >= 2) || (!isCactusGl && !isWinterBareGl && pineInteriorBough)) {
                    setMaterialPbr(2.0f, 0.62f, 0.0f, 0.65f)
                    val baseR = if (seg.leafClusterRadius > 0.02f) seg.leafClusterRadius else (0.19f + 0.10f * ageFullGl)
                    val rawCrownR = baseR * (0.76f + 0.30f * ageFullGl)
                    val crownR = (rawCrownR * (if (isMapleGl) 0.48f else if (isPineGl) 0.64f else 0.52f)).coerceIn(0.08f, 0.37f)
                    val heightRel = (seg.y1 - treeBaseGy).coerceAtLeast(0f)
                    val windAmp = 0.014f * heightRel.coerceIn(0f, 3.5f) * (0.55f + 0.45f * sim.skyClouds.cloudCoverageFraction)
                    val swayX = sin(tSecGl * 1.45f + seg.x1 * 0.65f + seg.z1 * 0.45f) * windAmp
                    val swayZ = cos(tSecGl * 1.18f + seg.z1 * 0.60f - seg.x1 * 0.35f) * (windAmp * 0.75f)
                    if (isPineGl) {
                        if (opaqueVertCount < EXPANDED_LIT_VERTS - 2400) {
                            GroveWalkableStairsAndPerchedOwl.emitPineSubBranchesAndNeedlesGl(
                                seg = seg,
                                segIdx = s,
                                barkCol = barkCol,
                                leafCol = segLeafCol,
                                tSec = tSecGl,
                                treeBaseGy = treeBaseGy,
                                cloudFrac = sim.skyClouds.cloudCoverageFraction,
                                nearHero01 = treeLod.nearHero01,
                                emitPrism = { op, x0, y0, z0, x1, y1, z1, r0, r1, col -> pushTaperedPrism3D(op, x0, y0, z0, x1, y1, z1, r0, r1, col) },
                                emitTri = { op, ax, ay, az, ca, bx, by, bz, cb, cx, cy, cz, cc -> pushTriAutoNormal(op, ax, ay, az, ca, bx, by, bz, cb, cx, cy, cz, cc) },
                            )
                        }
                    } else {
                        pushDispersedLeafSprigGl(seg.x1 + swayX, seg.y1, seg.z1 + swayZ, crownR, s * 2.39996f, segLeafCol)
                    }
                    if (spIdGl == "vachellia_tortilis" && seg.depth >= 2) {
                        // Characteristic flat umbrella-thorn acacia canopy shelf
                        pushEllipsoid3DGl(true, seg.x1 + swayX, seg.y1 + 0.08f, seg.z1 + swayZ, crownR * 1.95f, crownR * 0.30f, crownR * 1.75f, segLeafCol, 6, 2)
                    } else if (spIdGl.startsWith("ficus_") && seg.depth == 2 && (s and 1) == 0 && seg.y1 > treeBaseGy + 1.4f) {
                        // Aerial prop roots dropping from rubber-fig / banyan lower limbs down into soil
                        val rGy = reg.terrainHeightAt(seg.x1, seg.z1) - 0.12f
                        pushTaperedPrism3D(true, seg.x1, seg.y1, seg.z1, seg.x1 + 0.04f, rGy, seg.z1 - 0.03f, 0.048f, 0.030f, barkCol)
                    }
                }
            }
            if (showTapRoots) {
                val rSegs = tree.rootSegments
                for (r in 0 until min(rSegs.size, 16)) {
                    val rs = rSegs[r]
                    pushTaperedPrism3D(
                        opaque = false,
                        x0 = rs.x0, y0 = rs.y0, z0 = rs.z0,
                        x1 = rs.x1, y1 = rs.y1, z1 = rs.z1,
                        r0 = rs.r0.coerceAtLeast(0.02f),
                        r1 = rs.r1.coerceAtLeast(0.012f),
                        colorArgb = 0xAAFFB74D.toInt(),
                    )
                }
            }
        }
    }

    private fun buildKyotoTeahouseGl(reg: GroveFieldRegistry, isDay: Boolean, tSec: Float) {
        val tea = sim.kyotoTeahouse
        val cx = tea.centerX
        val cz = tea.centerZ
        val gy = reg.terrainHeightAt(cx, cz)
        tea.baseGroundY = gy
        val hw = tea.halfW
        val hd = tea.halfD
        val yFloor = gy + tea.engawaFloorRiseM
        val yEave = gy + tea.eaveHeightM
        val yRidge = gy + tea.ridgeHeightM
        val cutaway = sim.thirdPersonRig.shouldCutawayStructureRoof(cx, cz, hw, hd, gy, yRidge, sim.steward)
        val roofAlpha = if (cutaway) 68 else 255

        // 5 roji river stepping stones + stone tsukubai water basin outside front engawa
        for (i in 0 until 5) {
            val sx = cx + sin(i * 0.9f) * 0.24f
            val sz = cz + hd + 0.45f + i * 0.56f
            pushFlatDiscDiamond(true, sx, reg.terrainHeightAt(sx, sz) + 0.03f, sz, 0.24f, 0xFF6B7280.toInt())
        }
        pushRegularPrismVerticalGl(true, cx - 1.75f, gy, gy + 0.42f, cz + hd + 0.65f, 0.30f, 0.26f, 8, 0xFF64748B.toInt(), capTop = false)
        pushFlatDiscDiamond(true, cx - 1.75f, gy + 0.38f, cz + hd + 0.65f, 0.20f, 0xFF38BDF8.toInt())

        // Raised hinoki cypress engawa deck & -0.85m foundation skirt + 4.5-mat tatami rush floor
        pushBox3D(true, cx, gy + (tea.engawaFloorRiseM - 0.85f) * 0.5f, cz, hw + 0.35f, (tea.engawaFloorRiseM + 0.85f) * 0.5f, hd + 0.45f, 0xFF8B6542.toInt())
        pushBox3D(true, cx, yFloor + 0.03f, cz - 0.12f, hw - 0.35f, 0.03f, hd - 0.35f, 0xFFC8C28A.toInt())
        pushBox3D(true, cx, yFloor + 0.062f, cz - 0.12f, hw - 0.35f, 0.005f, 0.04f, 0xFF1E3A5F.toInt())
        pushBox3D(true, cx, yFloor + 0.062f, cz - 0.12f, 0.04f, 0.005f, hd - 0.35f, 0xFF1E3A5F.toInt())

        // 6 cedar/bamboo structural posts + translucent shoji paper-lattice side/rear walls (wide open front!)
        for (px in floatArrayOf(cx - hw + 0.18f, cx, cx + hw - 0.18f)) {
            pushRegularPrismVerticalGl(true, px, yFloor, yEave, cz - hd + 0.18f, 0.08f, 0.07f, 6, 0xFF5D4037.toInt(), capTop = true)
            if (px != cx) {
                pushRegularPrismVerticalGl(true, px, yFloor, yEave, cz + hd - 0.18f, 0.08f, 0.07f, 6, 0xFF5D4037.toInt(), capTop = true)
            }
        }
        val shojiCol = if (isDay) 0xCCF8F5EA.toInt() else 0xB8EED8A8.toInt()
        pushBox3D(false, cx, yFloor + (yEave - yFloor) * 0.5f, cz - hd + 0.22f, hw - 0.22f, (yEave - yFloor) * 0.48f, 0.04f, shojiCol)
        pushBox3D(false, cx - hw + 0.22f, yFloor + (yEave - yFloor) * 0.5f, cz - 0.15f, 0.04f, (yEave - yFloor) * 0.48f, hd - 0.38f, shojiCol)
        pushBox3D(false, cx + hw - 0.22f, yFloor + (yEave - yFloor) * 0.5f, cz - 0.15f, 0.04f, (yEave - yFloor) * 0.48f, hd - 0.38f, shojiCol)

        // Rear tokonoma scroll alcove + hanging calligraphy scroll + red camellia vase
        pushBox3D(true, cx, yFloor + 1.05f, cz - hd + 0.30f, 0.38f, 0.58f, 0.02f, 0xFFEDE4CE.toInt())
        pushBox3D(true, cx + 0.48f, yFloor + 0.20f, cz - hd + 0.52f, 0.08f, 0.18f, 0.08f, 0xFF374151.toInt())
        pushOctaFoliageCluster(cx + 0.48f, yFloor + 0.44f, cz - hd + 0.52f, 0.09f, 0xFFDC2626.toInt())

        // Sunken ro hearth, cast-iron kama kettle + rising steam wisps
        pushBox3D(true, cx + 0.52f, yFloor + 0.08f, cz - 0.12f, 0.22f, 0.08f, 0.22f, 0xFF27272A.toInt())
        pushRegularPrismVerticalGl(true, cx + 0.52f, yFloor + 0.14f, yFloor + 0.32f, cz - 0.12f, 0.14f, 0.10f, 8, 0xFF1F2937.toInt(), capTop = true)
        for (st in 0..2) {
            val ph = (tSec * 0.9f + st * 0.33f) % 1.0f
            pushPoint(cx + 0.52f + sin(tSec * 2.1f + st) * 0.06f, yFloor + 0.36f + ph * 0.55f, cz - 0.12f, 0x99F1F5F9.toInt(), 5.8f)
        }

        // Low dark-lacquer chabudai table, two jade chawan bowls, chasen whisk & two indigo zabuton cushions
        pushBox3D(true, cx, yFloor + 0.24f, cz + 0.08f, 0.58f, 0.04f, 0.36f, 0xFF3E2318.toInt())
        for (legX in floatArrayOf(-0.46f, 0.46f)) {
            for (legZ in floatArrayOf(-0.26f, 0.26f)) {
                pushBox3D(true, cx + legX, yFloor + 0.11f, cz + 0.08f + legZ, 0.035f, 0.11f, 0.035f, 0xFF2B160D.toInt())
            }
        }
        val teaGl = SenviaWorldObjectRegistry.getObject(SenviaWorldObjectRegistry.ID_SANCTUARY_TEA)
        val teaBowlCol = teaGl?.texture?.albedoArgb ?: 0xFF2D7A5C.toInt()
        val teaSc = (teaGl?.scaleMul ?: 1.0f).coerceIn(0.60f, 1.85f)
        val teaBowlYTop = yFloor + 0.28f + 0.08f * teaSc
        pushRegularPrismVerticalGl(true, cx - 0.22f, yFloor + 0.28f, teaBowlYTop, cz + 0.06f, 0.055f * teaSc, 0.068f * teaSc, 8, teaBowlCol, capTop = true)
        pushRegularPrismVerticalGl(true, cx + 0.22f, yFloor + 0.28f, teaBowlYTop, cz + 0.10f, 0.055f * teaSc, 0.068f * teaSc, 8, teaBowlCol, capTop = true)
        pushRegularPrismVerticalGl(true, cx, yFloor + 0.28f, yFloor + 0.38f, cz + 0.08f, 0.030f, 0.022f, 6, 0xFFD9C182.toInt(), capTop = true)
        // Rising volumetric teacup steam plumes when tea is hot/boiled (driven by Physical Object Schema & boiled kettle!)
        val teaSteam01 = max(SenviaWorldObjectRegistry.teaSteamFactor01(), if (SanctuaryStewardshipQuestEngine.teaBrewedSteaming) 0.85f else 0f)
        if (teaSteam01 > 0.05f) {
            for (cupIdx in 0..1) {
                val cupX = if (cupIdx == 0) cx - 0.22f else cx + 0.22f
                val cupZ = if (cupIdx == 0) cz + 0.06f else cz + 0.10f
                for (wisp in 0 until 4) {
                    val ph = ((tSec * 0.65f + wisp * 0.25f + cupIdx * 0.17f) % 1.0f)
                    val wy = teaBowlYTop + 0.03f + ph * (0.34f * teaSteam01)
                    val swayX = sin(tSec * 2.4f + wisp * 1.5f + cupIdx) * (0.025f + 0.04f * ph)
                    val swayZ = cos(tSec * 2.1f + wisp * 1.3f) * (0.020f + 0.03f * ph)
                    val rWisp = (0.024f + 0.042f * ph) * teaSteam01
                    val aWisp = ((1.0f - ph) * 145f * teaSteam01).toInt().coerceIn(14, 155)
                    pushEllipsoid3DGl(false, cupX + swayX, wy, cupZ + swayZ, rWisp, rWisp * 1.35f, rWisp, Color.argb(aWisp, 236, 248, 255), 5, 3)
                }
            }
        }
        pushBox3D(true, cx - 0.52f, yFloor + 0.07f, cz - 0.18f, 0.30f, 0.04f, 0.30f, 0xFF1E3A5F.toInt())
        pushBox3D(true, cx + 0.52f, yFloor + 0.07f, cz + 0.44f, 0.30f, 0.04f, 0.30f, 0xFF1E3A5F.toInt())

        // Hanging cedar-framed Kyoto andon paper lantern beneath the front right eave
        val andonX = cx + hw - 0.35f
        val andonY = yEave - 0.28f
        val andonZ = cz + hd + 0.12f
        pushTaperedPrism3D(true, andonX, yEave, andonZ, andonX, andonY + 0.12f, andonZ, 0.012f, 0.012f, 0xFF4E342E.toInt())
        pushBox3D(true, andonX, andonY + 0.10f, andonZ, 0.13f, 0.025f, 0.13f, 0xFF4E342E.toInt())
        pushBox3D(false, andonX, andonY, andonZ, 0.10f, 0.10f, 0.10f, if (isDay) 0xCCFCEFC7.toInt() else 0xEEFFE082.toInt())
        pushBox3D(true, andonX, andonY - 0.11f, andonZ, 0.12f, 0.02f, 0.12f, 0xFF4E342E.toInt())
        if (!isDay) pushPoint(andonX, andonY, andonZ, 0xFFFFD54F.toInt(), 7.2f)

        // Hipped kawara/cedar-bark roof slopes (auto-cutaway translucent along camera sightline!)
        val ow = hw + 0.52f
        val od = hd + 0.52f
        val rHalf = 1.05f
        val roofCol = (0x002B3D32 or (roofAlpha shl 24))
        val ridgeCol = (0x0052463A or (roofAlpha shl 24))
        pushQuadUpwardGl(!cutaway, cx - ow, yEave, cz + od, roofCol, cx + ow, yEave, cz + od, roofCol, cx + rHalf, yRidge, cz, ridgeCol, cx - rHalf, yRidge, cz, ridgeCol)
        pushQuadUpwardGl(!cutaway, cx + ow, yEave, cz - od, roofCol, cx - ow, yEave, cz - od, roofCol, cx - rHalf, yRidge, cz, ridgeCol, cx + rHalf, yRidge, cz, ridgeCol)
        pushTriAutoNormal(!cutaway, cx - ow, yEave, cz - od, roofCol, cx - ow, yEave, cz + od, roofCol, cx - rHalf, yRidge, cz, ridgeCol)
        pushTriAutoNormal(!cutaway, cx + ow, yEave, cz + od, roofCol, cx + ow, yEave, cz - od, roofCol, cx + rHalf, yRidge, cz, ridgeCol)
    }

    /**
     * Renders persistent Sierra-Style Stewardship craft stations, path obstacles, and discoverable tools in OpenGL ES 2.0:
     * Timber Woodshed (with dynamically growing cordwood stack), Fallen Cedar Trunk, Broken/Repaired Basalt Flagstone Tiles,
     * Glowing Tools (Crosscut Saw, Stone Chisel & Mallet, Cast-Iron Kettle, Glazed Ceramic Teacup + Steam, Pruning Shears),
     * Basalt Quarry Seam, Thorny Brambles, and Creek Footbridge!
     */
    private fun buildStewardshipWorldObjectsGl(reg: GroveFieldRegistry, tSec: Float) {
        val extX = reg.worldExtentX()
        val extZ = reg.worldExtentZ()
        val sx = SenviaNoaaBiomeAndWorldManager.sectorX
        val sz = SenviaNoaaBiomeAndWorldManager.sectorZ
        val q = SanctuaryStewardshipQuestEngine

        fun emitGlowingToolBeaconGl(wx: Float, wz: Float, coreCol: Int, r: Float = 0.16f) {
            val gy = reg.terrainHeightAt(wx, wz)
            val bob = sin(tSec * 2.8f) * 0.05f
            // Mossy wooden stump pedestal + glowing collectible item + soft beacon halo
            pushRegularPrismVerticalGl(true, wx, gy, gy + 0.24f, wz, 0.20f, 0.17f, 6, 0xFF5D4037.toInt(), capTop = true)
            pushEllipsoid3DGl(true, wx, gy + 0.36f + bob, wz, r, r * 0.85f, r, coreCol, 6, 3)
            pushEllipsoid3DGl(false, wx, gy + 0.36f + bob, wz, r * 1.65f, r * 1.45f, r * 1.65f, (coreCol and 0x00FFFFFF) or 0x44000000, 6, 3)
        }

        if (sx == 0 && sz == 0) {
            // 1) Timber Woodshed with sloped cedar roof & dynamically stacked cut firewood rounds!
            val (shX, shZ) = q.woodshedXZ(extX, extZ)
            val shY = reg.terrainHeightAt(shX, shZ)
            // Floor deck with -0.65m foundation skirt, 4 timber corner posts, back wall, sloped cedar roof
            pushBox3D(true, shX, shY - 0.265f, shZ, 0.92f, 0.385f, 0.62f, 0xFF5D4037.toInt())
            for (px in intArrayOf(-1, 1)) {
                for (pz in intArrayOf(-1, 1)) {
                    val hPost = if (pz < 0) 1.18f else 1.38f
                    pushTaperedPrism3D(true, shX + px * 0.84f, shY + 0.08f, shZ + pz * 0.54f, shX + px * 0.84f, shY + hPost, shZ + pz * 0.54f, 0.055f, 0.048f, 0xFF4E342E.toInt())
                }
            }
            pushBox3D(true, shX, shY + 0.66f, shZ - 0.56f, 0.88f, 0.56f, 0.05f, 0xFF4A3222.toInt())
            pushBox3D(true, shX, shY + 1.32f, shZ, 1.06f, 0.08f, 0.76f, 0xFF2F4035.toInt())
            // Dynamically stacked firewood rounds inside the woodshed as user stores cut wood!
            val stored = q.shedStoredWoodLogs.coerceIn(0, 12)
            for (li in 0 until stored) {
                val colI = li % 4
                val rowI = li / 4
                val lx = shX - 0.54f + colI * 0.36f
                val ly = shY + 0.22f + rowI * 0.22f
                pushTaperedPrism3D(true, lx, ly, shZ - 0.34f, lx, ly, shZ + 0.28f, 0.095f, 0.095f, 0xFFC68B53.toInt())
            }

            if (!q.hasCrosscutSaw) {
                val (wx, wz) = q.sawXZ(extX, extZ)
                emitGlowingToolBeaconGl(wx, wz, 0xFFF59E0B.toInt(), 0.17f)
            }
            if (!q.hasBrassLantern) {
                val (lx, lz) = q.lanternPickupXZ(extX, extZ)
                val ly = reg.terrainHeightAt(lx, lz)
                pushRegularPrismVerticalGl(true, lx, ly, ly + 0.34f, lz, 0.22f, 0.18f, 6, 0xFF64748B.toInt(), capTop = true)
                build3dHexBrassLanternGl(lx, ly + 0.46f, lz, true, tSec, updateStewardPos = false, castGroundPool = false)
            }

            // 2) Fallen Western Red Cedar Trunk blocking East Trail until sawed!
            if (!q.fallenCedarCleared) {
                val (lx, lz) = q.fallenLogXZ(extX, extZ)
                val ly = reg.terrainHeightAt(lx, lz) + 0.26f
                pushTaperedPrism3D(true, lx - 0.18f, ly, lz - 1.32f, lx + 0.18f, ly + 0.04f, lz + 1.32f, 0.28f, 0.22f, 0xFF5D3A24.toInt())
                pushTaperedPrism3D(true, lx + 0.06f, ly + 0.12f, lz + 0.35f, lx + 0.58f, ly + 0.45f, lz + 0.72f, 0.09f, 0.03f, 0xFF4E342E.toInt())
            }

            // 3) Broken vs Permanently Restored Basalt Flagstone Path Tiles
            val (tx, tz) = q.brokenTilesXZ(extX, extZ)
            val ty = reg.terrainHeightAt(tx, tz) + 0.03f
            for (ti in 0 until 3) {
                val wx = tx + (ti - 1) * 0.62f
                val wz = tz + (ti - 1) * 0.32f
                val fixed = ti < q.repairedPathTilesCount
                if (fixed) {
                    pushBox3D(true, wx, ty + 0.02f, wz, 0.28f, 0.04f, 0.24f, 0xFF64748B.toInt())
                } else {
                    // Broken jagged stone shards
                    pushBox3D(true, wx - 0.10f, ty + 0.01f, wz - 0.06f, 0.11f, 0.03f, 0.09f, 0xFF3F2E26.toInt())
                    pushBox3D(true, wx + 0.11f, ty + 0.02f, wz + 0.08f, 0.10f, 0.025f, 0.08f, 0xFF475569.toInt())
                }
            }

            // 4) Hearth Alcove Steaming Teacup (when not in Kyoto biome)
            if (q.teacupPlacedAtTable && !sim.kyotoTeahouse.presentInSector) {
                val (hx, hz) = q.hearthTeaTableXZ(sim, extX, extZ)
                val hy = reg.terrainHeightAt(hx, hz)
                pushRegularPrismVerticalGl(true, hx, hy, hy + 0.32f, hz, 0.26f, 0.24f, 8, 0xFF3E2318.toInt(), capTop = true)
                pushRegularPrismVerticalGl(true, hx, hy + 0.32f, hy + 0.42f, hz, 0.068f, 0.082f, 8, 0xFF2D7A5C.toInt(), capTop = true)
                val cupSteam = max(SenviaWorldObjectRegistry.teaSteamFactor01(), if (q.teaBrewedSteaming) 0.88f else 0f)
                if (cupSteam > 0.05f) {
                    for (wisp in 0 until 4) {
                        val ph = ((tSec * 0.65f + wisp * 0.25f) % 1.0f)
                        val wy = hy + 0.44f + ph * (0.40f * cupSteam)
                        val rW = (0.028f + 0.048f * ph) * cupSteam
                        val aW = ((1f - ph) * 150f * cupSteam).toInt().coerceIn(16, 160)
                        pushEllipsoid3DGl(false, hx + sin(tSec * 2.5f + wisp) * 0.04f, wy, hz + cos(tSec * 2.1f + wisp) * 0.03f, rW, rW * 1.35f, rW, Color.argb(aW, 236, 248, 255), 5, 3)
                    }
                }
            }
        }

        if (sx > 0) {
            if (!q.hasStoneChisel) {
                val (wx, wz) = q.chiselXZ(extX, extZ)
                emitGlowingToolBeaconGl(wx, wz, 0xFF38BDF8.toInt(), 0.17f)
            }
            val (qx, qz) = q.quarryXZ(extX, extZ)
            val qy = reg.terrainHeightAt(qx, qz)
            pushCragRockGl(qx, qy + 0.55f, qz, 1.05f, 0.78f, 0.88f, 0xFF334155.toInt())
            emitGlowingToolBeaconGl(qx - 0.65f, qz + 0.55f, 0xFF60A5FA.toInt(), 0.13f)
        }
        if (sz < 0 && !q.hasIronKettle) {
            val (wx, wz) = q.kettleXZ(extX, extZ)
            val wy = reg.terrainHeightAt(wx, wz)
            // Sculpted Cast-Iron Kama Kettle on mossy spring stone
            pushRegularPrismVerticalGl(true, wx, wy, wy + 0.18f, wz, 0.24f, 0.21f, 6, 0xFF475569.toInt(), capTop = true)
            pushEllipsoid3DGl(true, wx, wy + 0.32f, wz, 0.16f, 0.13f, 0.16f, 0xFF1E293B.toInt(), 8, 4)
            pushRegularPrismVerticalGl(true, wx, wy + 0.42f, wy + 0.47f, wz, 0.08f, 0.06f, 8, 0xFF334155.toInt(), capTop = true)
            pushTaperedPrism3D(true, wx + 0.11f, wy + 0.34f, wz, wx + 0.23f, wy + 0.44f, wz, 0.025f, 0.016f, 0xFF1E293B.toInt())
            pushTaperedPrism3D(true, wx - 0.13f, wy + 0.39f, wz, wx, wy + 0.56f, wz, 0.014f, 0.014f, 0xFF64748B.toInt())
            pushTaperedPrism3D(true, wx + 0.13f, wy + 0.39f, wz, wx, wy + 0.56f, wz, 0.014f, 0.014f, 0xFF64748B.toInt())
            emitGlowingToolBeaconGl(wx, wz, 0xFFFB7185.toInt(), 0.12f)
        }
        if (sx < 0 && !q.hasCeramicTeacup) {
            val (wx, wz) = q.teacupXZ(extX, extZ)
            val wy = reg.terrainHeightAt(wx, wz)
            // Sculpted Jade-Glazed Kyoto Ceramic Chawan Teacup on cedar stand
            pushBox3D(true, wx, wy + 0.12f, wz, 0.22f, 0.12f, 0.22f, 0xFF4A3222.toInt())
            pushRegularPrismVerticalGl(true, wx, wy + 0.24f, wy + 0.37f, wz, 0.075f, 0.095f, 10, 0xFF2D7A5C.toInt(), capTop = true)
            pushRegularPrismVerticalGl(true, wx, wy + 0.36f, wy + 0.38f, wz, 0.096f, 0.096f, 10, 0xFF5EEAD4.toInt(), capTop = false)
            emitGlowingToolBeaconGl(wx, wz, 0xFF2DD4BF.toInt(), 0.11f)
        }
        if (sz > 0) {
            if (!q.hasPruningRope) {
                val (wx, wz) = q.pruningRopeXZ(extX, extZ)
                emitGlowingToolBeaconGl(wx, wz, 0xFF34D399.toInt(), 0.16f)
            }
            if (!q.outerBramblesCleared) {
                val (bx, bz) = q.bramblesXZ(extX, extZ)
                val by = reg.terrainHeightAt(bx, bz)
                // Multi-cluster tangled wild bramble thicket blocking South creek trail
                pushEllipsoid3DGl(true, bx, by + 0.44f, bz, 0.96f, 0.54f, 0.84f, 0xFF14532D.toInt(), 7, 3)
                pushEllipsoid3DGl(true, bx - 0.58f, by + 0.32f, bz + 0.36f, 0.58f, 0.38f, 0.54f, 0xFF166534.toInt(), 6, 3)
                pushEllipsoid3DGl(true, bx + 0.54f, by + 0.36f, bz - 0.32f, 0.54f, 0.40f, 0.52f, 0xFF1E3A2F.toInt(), 6, 3)
                for (ci in 0..3) {
                    val ca = ci * 1.57f + 0.4f
                    pushTaperedPrism3D(true, bx + cos(ca) * 0.25f, by + 0.2f, bz + sin(ca) * 0.25f, bx + cos(ca) * 1.05f, by + 0.72f, bz + sin(ca) * 1.05f, 0.035f, 0.015f, 0xFF3F2E26.toInt())
                }
            }
            val (brX, brZ) = q.bridgeXZ(extX, extZ)
            val brY = reg.terrainHeightAt(brX, brZ)
            val curBiome = SenviaNoaaBiomeAndWorldManager.activeBiome
            val curHer = SenviaBiomeStructuresAndWorldHeritage.activeHeritageLocaleId
            val isLivingRoot = curBiome == GroveBiomeEnvironment.MEGHALAYA_LIVING_ROOT_FOREST || curHer == "meghalaya_living_root_sanctuary"
            if (isLivingRoot) {
                SenviaSavannaIndiaAndCompositeRelief.emitLivingRubberRootBridge3D(
                    brX = brX,
                    brY = brY,
                    brZ = brZ,
                    isDoubleDecker = (curHer == "meghalaya_living_root_sanctuary"),
                    pushBoxCenter = { x, cy, z, hx, hy, hz, col -> pushBox3D(true, x, cy, z, hx, hy, hz, col) },
                    pushPrism = { x0, y0, z0, x1, y1, z1, r0, r1, col -> pushTaperedPrism3D(true, x0, y0, z0, x1, y1, z1, r0, r1, col) },
                )
            } else if (q.creekBridgeRepaired) {
                // Full 3D Rebuilt Creek Footbridge: basalt abutments seated -0.65m deep, twin cedar stringers, 7 lashed planks & rope handrails!
                pushBox3D(true, brX - 1.42f, brY - 0.155f, brZ, 0.32f, 0.495f, 1.04f, 0xFF64748B.toInt())
                pushBox3D(true, brX + 1.42f, brY - 0.155f, brZ, 0.32f, 0.495f, 1.04f, 0xFF64748B.toInt())
                pushTaperedPrism3D(true, brX - 1.38f, brY + 0.24f, brZ - 0.62f, brX + 1.38f, brY + 0.24f, brZ - 0.62f, 0.075f, 0.075f, 0xFF5D3A24.toInt())
                pushTaperedPrism3D(true, brX - 1.38f, brY + 0.24f, brZ + 0.62f, brX + 1.38f, brY + 0.24f, brZ + 0.62f, 0.075f, 0.075f, 0xFF5D3A24.toInt())
                for (pl in -3..3) {
                    val pxP = brX + pl * 0.36f
                    pushBox3D(true, pxP, brY + 0.31f, brZ, 0.15f, 0.04f, 0.88f, if (pl % 2 == 0) 0xFF9C6B3B.toInt() else 0xFF8C5D32.toInt())
                }
                for (sideZ in intArrayOf(-1, 1)) {
                    val rz = brZ + sideZ * 0.84f
                    pushTaperedPrism3D(true, brX - 1.24f, brY + 0.28f, rz, brX - 1.24f, brY + 1.08f, rz, 0.048f, 0.042f, 0xFF4E342E.toInt())
                    pushTaperedPrism3D(true, brX + 1.24f, brY + 0.28f, rz, brX + 1.24f, brY + 1.08f, rz, 0.048f, 0.042f, 0xFF4E342E.toInt())
                    pushTaperedPrism3D(true, brX - 1.24f, brY + 0.96f, rz, brX + 1.24f, brY + 0.96f, rz, 0.022f, 0.022f, 0xFFD6B588.toInt())
                }
            } else {
                // Broken weathered planks & slumped bank abutment awaiting restoration
                pushBox3D(true, brX - 1.35f, brY + 0.10f, brZ, 0.26f, 0.11f, 0.86f, 0xFF475569.toInt())
                pushBox3D(true, brX - 0.68f, brY + 0.12f, brZ - 0.14f, 0.44f, 0.05f, 0.30f, 0xFF4A3222.toInt())
                pushBox3D(true, brX + 0.72f, brY + 0.08f, brZ + 0.22f, 0.38f, 0.05f, 0.28f, 0xFF3E2723.toInt())
                emitGlowingToolBeaconGl(brX, brZ, 0xFFFACC15.toInt(), 0.14f)
            }
        }
        SenviaStewardshipCraftAndScriptorium.emitCraftStationsGl(
            reg = reg,
            pushBox = { x, cy, z, hx, hy, hz, col -> pushBox3D(true, x, cy, z, hx, hy, hz, col) },
            pushEllipsoid = { x, cy, z, rx, ry, rz, col -> pushEllipsoid3DGl(true, x, cy, z, rx, ry, rz, col, 6, 3) },
        )
    }

    private fun build3dHexBrassLanternGl(
        lx: Float,
        ly: Float,
        lz: Float,
        lit: Boolean,
        tSec: Float,
        updateStewardPos: Boolean,
        castGroundPool: Boolean,
    ) {
        if (updateStewardPos) {
            StewardLanternLighting.worldX = lx
            StewardLanternLighting.worldY = ly
            StewardLanternLighting.worldZ = lz
        }
        val r = 0.068f
        val hHalf = 0.082f
        val brassDark = 0xFF8D6E3F.toInt()
        val brassCap = 0xFFA67C37.toInt()
        // Hexagonal base tray, stepped pagoda vent cap & suspension ring
        pushRegularPrismVerticalGl(true, lx, ly - hHalf - 0.025f, ly - hHalf, lz, r * 1.18f, r * 1.02f, 6, brassDark, capTop = true)
        pushRegularPrismVerticalGl(true, lx, ly + hHalf, ly + hHalf + 0.042f, lz, r * 1.24f, r * 0.56f, 6, brassCap, capTop = true)
        pushRegularPrismVerticalGl(true, lx, ly + hHalf + 0.042f, ly + hHalf + 0.085f, lz, r * 0.28f, r * 0.14f, 6, brassDark, capTop = true)
        // 6 slender brass corner mullions framing the glass chamber
        for (k in 0 until 6) {
            val a = k * (PI.toFloat() / 3.0f)
            val mx = lx + cos(a) * r
            val mz = lz + sin(a) * r
            pushTaperedPrism3D(true, mx, ly - hHalf, mz, mx, ly + hHalf, mz, 0.008f, 0.007f, brassDark)
        }
        // Ivory beeswax candle pillar inside chamber
        pushRegularPrismVerticalGl(true, lx, ly - hHalf, ly + 0.015f, lz, 0.022f, 0.020f, 6, 0xFFF5E6C8.toInt(), capTop = true)
        if (lit) {
            val prevMat = curMatId
            val prevRough = curRoughness
            val prevEm = curEmissive
            val prevNs = curNormalStrength
            val flicker = 0.90f + 0.14f * sin(tSec * 9.8f)
            setMaterialPbr(5.0f, 0.22f, 1.35f, 0.0f)
            pushRegularPrismVerticalGl(false, lx, ly - hHalf + 0.008f, ly + hHalf - 0.008f, lz, r * 0.90f, r * 0.90f, 6, 0x88FFD54F.toInt(), capTop = false)
            setMaterialPbr(5.0f, 0.18f, 1.65f, 0.0f)
            pushTaperedPrism3D(false, lx, ly + 0.014f, lz, lx + sin(tSec * 6.4f) * 0.008f, ly + 0.014f + 0.056f * flicker, lz, 0.020f, 0.004f, 0xEEFFF3B0.toInt())
            setMaterialPbr(7.0f, 0.50f, 1.0f, 0.0f)
            pushEllipsoid3DGl(false, lx, ly + 0.02f, lz, 0.22f * flicker, 0.22f * flicker, 0.22f * flicker, 0x36FFB74D, 6, 3)
            setMaterialPbr(5.0f, 0.20f, 1.50f, 0.0f)
            pushPoint(lx, ly + 0.03f, lz, 0xFFFFDF78.toInt(), 9.5f)
            setMaterialPbr(prevMat, prevRough, prevEm, prevNs)
            if (castGroundPool) {
                val gy = sim.fieldRegistry.terrainHeightAt(lx, lz) + 0.022f
                pushFlatDiscDiamond(false, lx, gy, lz, 1.85f, 0x2EFFC864)
                pushFlatDiscDiamond(false, lx, gy + 0.004f, lz, 0.85f, 0x42FFE082)
            }
        } else {
            pushRegularPrismVerticalGl(false, lx, ly - hHalf + 0.008f, ly + hHalf - 0.008f, lz, r * 0.88f, r * 0.88f, 6, 0x55475569, capTop = false)
            pushTaperedPrism3D(true, lx, ly + 0.014f, lz, lx, ly + 0.030f, lz, 0.005f, 0.003f, 0xFF1F2937.toInt())
        }
    }

    private fun buildSteward3D(reg: GroveFieldRegistry) {
        val st = sim.steward
        val tSecSt = sim.solver.simTimeSec
        StewardLanternLighting.updateFromSteward(st, tSecSt)
        val gy = reg.terrainHeightAt(st.x, st.z)
        val fwdX = cos(st.headingRad)
        val fwdZ = sin(st.headingRad)
        val rightX = -fwdZ
        val rightZ = fwdX
        val speed = hypot(st.vx, st.vz)
        val moveScale = (speed / 1.4f).coerceIn(0.0f, 1.0f)
        val ph = st.walkCyclePhase
        val bobY = if (moveScale > 0.04f) kotlin.math.abs(sin(ph)) * 0.045f * moveScale else 0.012f * sin(tSecSt * 1.8f)

        val bootCol = 0xFF4E3624.toInt()
        val trouserCol = 0xFF2B3A40.toInt()
        val tunicCol = 0xFF245C5E.toInt()
        val mantleCol = 0xFF194245.toInt()
        val goldTrimCol = 0xFFE6C88A.toInt()
        val leatherCol = 0xFF6D4C30.toInt()
        val skinCol = 0xFFE9C46A.toInt()
        val hoodCol = 0xFF1A4345.toInt()
        val staffCol = 0xFFA67B51.toInt()
        val lanternLit = StewardLanternLighting.lanternEnabled

        if (st.isSittingForTea) {
            val seatY = st.y
            val sipLift = max(0f, sin(st.teaSessionSec * 0.9f)) * 0.14f
            // Folded seiza thighs, knees, shins & boots
            for (side in -1..1 step 2) {
                val sf = side.toFloat()
                val kX = st.x + fwdX * 0.24f + rightX * (0.18f * sf)
                val kZ = st.z + fwdZ * 0.24f + rightZ * (0.18f * sf)
                val aX = st.x - fwdX * 0.08f + rightX * (0.09f * sf)
                val aZ = st.z - fwdZ * 0.08f + rightZ * (0.09f * sf)
                pushTaperedPrism3D(true, st.x + rightX * (0.09f * sf), seatY + 0.22f, st.z + rightZ * (0.09f * sf), kX, seatY + 0.12f, kZ, 0.082f, 0.068f, trouserCol)
                pushTaperedPrism3D(true, kX, seatY + 0.10f, kZ, aX, seatY + 0.06f, aZ, 0.065f, 0.056f, bootCol)
            }
            // Draped seated cloak, shoulder mantle cowl, belt & botanist pouch
            pushTaperedPrism3D(true, st.x, seatY + 0.10f, st.z, st.x, seatY + 0.78f, st.z, 0.29f, 0.18f, tunicCol)
            pushTaperedPrism3D(true, st.x, seatY + 0.68f, st.z, st.x, seatY + 0.84f, st.z, 0.23f, 0.17f, mantleCol)
            pushTaperedPrism3D(true, st.x, seatY + 0.66f, st.z, st.x, seatY + 0.70f, st.z, 0.235f, 0.225f, goldTrimCol)
            pushBox3D(true, st.x + rightX * 0.22f, seatY + 0.36f, st.z + rightZ * 0.22f, 0.06f, 0.06f, 0.04f, leatherCol)
            // Solid opaque cowl/neck bridge + smooth rounded hood, dark inner recess, visage & eyes
            pushTaperedPrism3D(true, st.x, seatY + 0.78f, st.z, st.x, seatY + 1.02f, st.z, 0.165f, 0.132f, hoodCol)
            pushTaperedPrism3D(true, st.x - fwdX * 0.04f, seatY + 1.03f, st.z - fwdZ * 0.04f, st.x - fwdX * 0.22f, seatY + 0.90f, st.z - fwdZ * 0.22f, 0.098f, 0.032f, hoodCol)
            pushEllipsoid3DGl(true, st.x, seatY + 0.99f, st.z, 0.134f, 0.140f, 0.134f, hoodCol, 10, 5)
            pushEllipsoid3DGl(true, st.x + fwdX * 0.025f, seatY + 0.98f, st.z + fwdZ * 0.025f, 0.098f, 0.106f, 0.098f, 0xFF0B1C1E.toInt(), 8, 4)
            pushEllipsoid3DGl(true, st.x + fwdX * 0.056f, seatY + 0.98f, st.z + fwdZ * 0.056f, 0.086f, 0.092f, 0.086f, skinCol, 8, 4)
            for (es in -1..1 step 2) {
                pushEllipsoid3DGl(true, st.x + fwdX * 0.120f + rightX * (es * 0.032f), seatY + 1.00f, st.z + fwdZ * 0.120f + rightZ * (es * 0.032f), 0.014f, 0.014f, 0.014f, 0xFF1E293B.toInt(), 4, 2)
            }
            // Resting Yew walking staff with carved crook beside cushion + hex brass lantern upright on engawa deck!
            val stfA_x = st.x - rightX * 0.44f - fwdX * 0.56f; val stfA_z = st.z - rightZ * 0.44f - fwdZ * 0.56f
            val stfB_x = st.x - rightX * 0.44f + fwdX * 0.56f; val stfB_z = st.z - rightZ * 0.44f + fwdZ * 0.56f
            pushTaperedPrism3D(true, stfA_x, seatY + 0.04f, stfA_z, stfB_x, seatY + 0.04f, stfB_z, 0.022f, 0.020f, staffCol)
            pushEllipsoid3DGl(true, stfB_x, seatY + 0.05f, stfB_z, 0.048f, 0.038f, 0.048f, 0xFFD7A86E.toInt(), 6, 3)
            build3dHexBrassLanternGl(st.x + rightX * 0.46f, seatY + 0.12f, st.z + rightZ * 0.24f, lanternLit, tSecSt, updateStewardPos = true, castGroundPool = lanternLit)
            // 2-segment upper arms + elbows + forearms cradling steaming jade chawan matcha bowl
            val cupX = st.x + fwdX * 0.28f
            val cupY = seatY + 0.64f + sipLift
            val cupZ = st.z + fwdZ * 0.28f
            for (side in -1..1 step 2) {
                val sf = side.toFloat()
                val shX = st.x + rightX * (0.19f * sf); val shZ = st.z + rightZ * (0.19f * sf)
                val elX = shX + rightX * (0.05f * sf) + fwdX * 0.10f; val elZ = shZ + rightZ * (0.05f * sf) + fwdZ * 0.10f
                pushTaperedPrism3D(true, shX, seatY + 0.76f, shZ, elX, seatY + 0.60f, elZ, 0.050f, 0.042f, tunicCol)
                pushTaperedPrism3D(true, elX, seatY + 0.60f, elZ, cupX + rightX * (0.06f * sf), cupY, cupZ + rightZ * (0.06f * sf), 0.042f, 0.034f, tunicCol)
            }
            val teaObjGl = SenviaWorldObjectRegistry.getObject(SenviaWorldObjectRegistry.ID_SANCTUARY_TEA)
            val bowlColGl = teaObjGl?.texture?.albedoArgb ?: 0xFF2D7A5C.toInt()
            val cupSc = (teaObjGl?.scaleMul ?: 1.0f).coerceIn(0.60f, 1.85f)
            pushRegularPrismVerticalGl(true, cupX, cupY - 0.045f * cupSc, cupY + 0.035f * cupSc, cupZ, 0.048f * cupSc, 0.062f * cupSc, 8, bowlColGl, capTop = false)
            pushFlatDiscDiamond(true, cupX, cupY + 0.022f * cupSc, cupZ, 0.050f * cupSc, 0xFF8BC34A.toInt())
            val steam01Gl = SenviaWorldObjectRegistry.teaSteamFactor01()
            if (steam01Gl > 0.08f) {
                val steamSway = sin(tSecSt * 2.8f) * 0.03f
                pushPoint(cupX + steamSway, cupY + (0.09f + 0.09f * steam01Gl), cupZ, 0xAAE2E8F0.toInt(), 3.2f + 4.2f * steam01Gl)
            }
            return
        }

        val pelvisY = gy + 0.88f + bobY
        val chestY = gy + 1.44f + bobY
        // 1) 3-Segment Articulated Legs: Hip -> Hinged Knee -> Ankle -> Forward Boot
        for (side in -1..1 step 2) {
            val sf = side.toFloat()
            val legPhase = if (side == -1) ph else (ph + PI.toFloat())
            val swing = sin(legPhase) * 0.34f * moveScale
            val lift = max(0f, cos(legPhase)) * 0.14f * moveScale
            val hipX = st.x + rightX * (0.105f * sf)
            val hipZ = st.z + rightZ * (0.105f * sf)
            val kneeX = hipX + fwdX * (swing * 0.52f + 0.05f)
            val kneeY = gy + 0.46f + lift * 0.65f + bobY * 0.5f
            val kneeZ = hipZ + fwdZ * (swing * 0.52f + 0.05f)
            val footX = hipX + fwdX * swing
            val footZ = hipZ + fwdZ * swing
            val footY = max(reg.terrainHeightAt(footX, footZ), gy) + lift
            pushTaperedPrism3D(true, hipX, pelvisY, hipZ, kneeX, kneeY, kneeZ, 0.072f, 0.058f, trouserCol)
            pushEllipsoid3DGl(true, kneeX, kneeY, kneeZ, 0.056f, 0.056f, 0.056f, trouserCol, 5, 2)
            pushTaperedPrism3D(true, kneeX, kneeY, kneeZ, footX, footY + 0.04f, footZ, 0.056f, 0.048f, trouserCol)
            pushTaperedPrism3D(true, footX, footY + 0.04f, footZ, footX + fwdX * 0.16f, footY + 0.03f, footZ + fwdZ * 0.16f, 0.056f, 0.042f, bootCol)
        }

        // 2) Body-Clinging 2-Tier Sculpted Sanctuary Cloak (strictly behind back & legs, zero torso clipping!)
        val gx = (st.x / reg.cellSizeX).toInt().coerceIn(0, reg.sizeX - 1)
        val gz = (st.z / reg.cellSizeZ).toInt().coerceIn(0, reg.sizeZ - 1)
        val windU = reg.uAir[reg.idx3D(gx, 2, gz)]
        val windW = reg.wAir[reg.idx3D(gx, 2, gz)]
        val stormGust = GroveStormWindAndRainEngine.stormIntensity01
        // Project wind into Steward local basis and clamp forward push <= 0 so wind NEVER pushes the cape through the body!
        val windFwdRaw = windU * fwdX + windW * fwdZ
        val windLatRaw = windU * rightX + windW * rightZ
        val windBackPush = (-windFwdRaw).coerceIn(0f, 1.2f) * (0.06f + 0.05f * stormGust)
        val windLatPush = windLatRaw.coerceIn(-1.2f, 1.2f) * (0.045f + 0.035f * stormGust)
        val cloakFlutter = (0.018f + 0.055f * stormGust) * sin(tSecSt * (5.2f + 6.5f * stormGust))

        // Upper shoulder yoke sits snug against the rear shoulder blades (just outside the 0.16m tunic cylinder)
        val shLx = st.x - fwdX * 0.105f - rightX * 0.195f; val shLz = st.z - fwdZ * 0.105f - rightZ * 0.195f
        val shRx = st.x - fwdX * 0.105f + rightX * 0.195f; val shRz = st.z - fwdZ * 0.105f + rightZ * 0.195f
        val shMx = st.x - fwdX * 0.155f; val shMy = chestY + 0.02f; val shMz = st.z - fwdZ * 0.155f

        // Mid-back contour tier clings outside the waist/hips (strictly >= 0.195m behind spine so torso & legs never clip!)
        val midY = gy + 0.94f + bobY * 0.65f
        val midBack = 0.200f + 0.045f * moveScale + windBackPush * 0.45f
        val hemY = gy + 0.44f + bobY * 0.35f + stormGust * 0.05f
        val hemBack = 0.235f + 0.115f * moveScale + windBackPush

        val midX = FloatArray(5); val midZ = FloatArray(5)
        val hemX = FloatArray(5); val hemYArr = FloatArray(5); val hemZ = FloatArray(5)
        for (k in 0..4) {
            val t = k / 4.0f
            val sLat = (t - 0.5f) * 2.0f // -1..+1 left to right
            // Slight concave curve around the back so lateral edges hug the sides cleanly without passing through ribs
            val wrapForward = (sLat * sLat) * 0.075f
            val pleat = 0.016f * (0.35f + 0.65f * moveScale) * sin(k * (PI.toFloat() * 0.5f) + tSecSt * 4.2f)
            val midLat = sLat * 0.215f + windLatPush * 0.45f
            val midB = (midBack - wrapForward).coerceAtLeast(0.165f)
            midX[k] = st.x - fwdX * midB + rightX * midLat
            midZ[k] = st.z - fwdZ * midB + rightZ * midLat

            val hemLat = sLat * (0.245f + cloakFlutter * 0.5f) + windLatPush
            val hemB = (hemBack - wrapForward * 0.7f + abs(pleat) * 0.6f).coerceAtLeast(0.195f)
            hemX[k] = st.x - fwdX * hemB + rightX * hemLat
            hemZ[k] = st.z - fwdZ * hemB + rightZ * hemLat
            hemYArr[k] = hemY + pleat
        }
        val topX = floatArrayOf(shLx, (shLx + shMx) * 0.5f, shMx, (shMx + shRx) * 0.5f, shRx)
        val topY = floatArrayOf(chestY - 0.01f, chestY + 0.01f, shMy, chestY + 0.01f, chestY - 0.01f)
        val topZ = floatArrayOf(shLz, (shLz + shMz) * 0.5f, shMz, (shMz + shRz) * 0.5f, shRz)
        val colFoldBright = 0xFF2B6A6D.toInt()
        val colFoldDeep = 0xFF15383A.toInt()
        for (k in 0..3) {
            val cA = if ((k and 1) == 0) tunicCol else colFoldBright
            val cB = if ((k and 1) == 0) colFoldBright else colFoldDeep
            // Upper clinging torso-hugging cape strip
            pushTriAutoNormal(true, topX[k], topY[k], topZ[k], cA, topX[k + 1], topY[k + 1], topZ[k + 1], cB, midX[k + 1], midY, midZ[k + 1], cB)
            pushTriAutoNormal(true, topX[k], topY[k], topZ[k], cA, midX[k + 1], midY, midZ[k + 1], cB, midX[k], midY, midZ[k], cA)
            // Lower flowing pleated skirt strip behind legs
            pushTriAutoNormal(true, midX[k], midY, midZ[k], cA, midX[k + 1], midY, midZ[k + 1], cB, hemX[k + 1], hemYArr[k + 1], hemZ[k + 1], colFoldDeep)
            pushTriAutoNormal(true, midX[k], midY, midZ[k], cA, hemX[k + 1], hemYArr[k + 1], hemZ[k + 1], colFoldDeep, hemX[k], hemYArr[k], hemZ[k], cA)
            pushTaperedPrism3D(true, hemX[k], hemYArr[k], hemZ[k], hemX[k + 1], hemYArr[k + 1], hemZ[k + 1], 0.011f, 0.011f, 0xFF63D5D8.toInt())
        }
        // Solid inner tunic, belt sash, hooded shoulder mantle cowl & cross-body botanist satchel
        pushTaperedPrism3D(true, st.x, pelvisY - 0.14f, st.z, st.x, chestY, st.z, 0.155f, 0.150f, tunicCol)
        pushTaperedPrism3D(true, st.x, pelvisY + 0.10f, st.z, st.x, pelvisY + 0.18f, st.z, 0.162f, 0.162f, leatherCol)
        pushEllipsoid3DGl(true, st.x, chestY - 0.02f, st.z, 0.22f, 0.105f, 0.18f, mantleCol, 10, 4)
        pushTaperedPrism3D(true, shLx, chestY + 0.02f, shLz, st.x + rightX * 0.20f + fwdX * 0.04f, pelvisY + 0.08f, st.z + rightZ * 0.20f + fwdZ * 0.04f, 0.016f, 0.016f, leatherCol)
        pushBox3D(true, st.x + rightX * 0.22f + fwdX * 0.05f, pelvisY + 0.02f, st.z + rightZ * 0.22f + fwdZ * 0.05f, 0.06f, 0.07f, 0.045f, 0xFF5D3F26.toInt())
        pushEllipsoid3DGl(true, st.x + rightX * 0.25f + fwdX * 0.06f, pelvisY + 0.04f, st.z + rightZ * 0.25f + fwdZ * 0.06f, 0.015f, 0.015f, 0.015f, goldTrimCol, 4, 2)

        // 2B) Back-Carried Wood Logs & Cut Basalt Stones lashed across the Steward's back with cross-chest braided rope & leather harness straps!
        val carriedWood = SanctuaryStewardshipQuestEngine.carriedWoodLogs.coerceIn(0, 12)
        val carriedStone = SanctuaryStewardshipQuestEngine.carriedCutStones.coerceIn(0, 12)
        if ((carriedWood > 0 || carriedStone > 0) && !SenviaEnterableBuildingInteriors.isStewardInside(sim)) {
            val ropeCol = 0xFFC8A97E.toInt()
            val strapCol = 0xFF6B4423.toInt()
            val barkCol = 0xFF7C4D2B.toInt()
            val heartwoodCol = 0xFFE6C896.toInt()
            val basaltCol = 0xFF64748B.toInt()
            val basaltDark = 0xFF475569.toInt()
            val packBack = 0.235f + 0.025f * moveScale
            val packX = st.x - fwdX * packBack
            val packZ = st.z - fwdZ * packBack
            val packMidY = gy + 1.18f + bobY * 0.85f

            // Cross-chest diagonal X-straps & over-shoulder braided hemp rope harness wrapping securely around torso to back pack
            val frLx = st.x + fwdX * 0.155f - rightX * 0.135f; val frLz = st.z + fwdZ * 0.155f - rightZ * 0.135f
            val frRx = st.x + fwdX * 0.155f + rightX * 0.135f; val frRz = st.z + fwdZ * 0.155f + rightZ * 0.135f
            val waistLx = st.x + fwdX * 0.145f - rightX * 0.145f; val waistLz = st.z + fwdZ * 0.145f - rightZ * 0.145f
            val waistRx = st.x + fwdX * 0.145f + rightX * 0.145f; val waistRz = st.z + fwdZ * 0.145f + rightZ * 0.145f
            // Diagonal X-harness across chest (Left Shoulder -> Right Waist, Right Shoulder -> Left Waist)
            pushTaperedPrism3D(true, frLx, chestY - 0.02f, frLz, waistRx, pelvisY + 0.13f, waistRz, 0.015f, 0.015f, strapCol)
            pushTaperedPrism3D(true, frRx, chestY - 0.02f, frRz, waistLx, pelvisY + 0.13f, waistLz, 0.015f, 0.015f, strapCol)
            // Braided hemp rope cinch crossing over sternum + over both shoulders to back cargo bundle
            pushEllipsoid3DGl(true, st.x + fwdX * 0.165f, chestY - 0.20f, st.z + fwdZ * 0.165f, 0.026f, 0.026f, 0.022f, ropeCol, 5, 3)
            pushTaperedPrism3D(true, frLx, chestY - 0.02f, frLz, packX - rightX * 0.14f, packMidY + 0.16f, packZ - rightZ * 0.14f, 0.014f, 0.014f, ropeCol)
            pushTaperedPrism3D(true, frRx, chestY - 0.02f, frRz, packX + rightX * 0.14f, packMidY + 0.16f, packZ + rightZ * 0.14f, 0.014f, 0.014f, ropeCol)
            pushTaperedPrism3D(true, waistLx, pelvisY + 0.13f, waistLz, packX - rightX * 0.16f, packMidY - 0.14f, packZ - rightZ * 0.16f, 0.014f, 0.014f, ropeCol)
            pushTaperedPrism3D(true, waistRx, pelvisY + 0.13f, waistRz, packX + rightX * 0.16f, packMidY - 0.14f, packZ + rightZ * 0.16f, 0.014f, 0.014f, ropeCol)

            // Stacked cedar firewood / timber logs lashed across the upper-mid back
            if (carriedWood > 0) {
                val visLogs = carriedWood.coerceAtMost(4)
                val logHalfLen = 0.29f
                for (li in 0 until visLogs) {
                    val row = li / 2
                    val col = li % 2
                    val ly = packMidY + 0.06f + row * 0.095f + (if (carriedStone > 0) 0.06f else 0.0f)
                    val lBack = packBack + 0.055f + col * 0.085f
                    val lxC = st.x - fwdX * lBack
                    val lzC = st.z - fwdZ * lBack
                    val tiltY = (if ((li and 1) == 0) 0.022f else -0.022f)
                    val p0x = lxC - rightX * logHalfLen; val p0z = lzC - rightZ * logHalfLen
                    val p1x = lxC + rightX * logHalfLen; val p1z = lzC + rightZ * logHalfLen
                    pushTaperedPrism3D(true, p0x, ly - tiltY, p0z, p1x, ly + tiltY, p1z, 0.048f, 0.045f, barkCol)
                    // Pale cut heartwood end-grain caps on both ends of each log
                    pushEllipsoid3DGl(true, p0x, ly - tiltY, p0z, 0.038f, 0.038f, 0.038f, heartwoodCol, 5, 3)
                    pushEllipsoid3DGl(true, p1x, ly + tiltY, p1z, 0.038f, 0.038f, 0.038f, heartwoodCol, 5, 3)
                }
                // Twin braided hemp lashing loops binding the log bundle tightly
                for (side in intArrayOf(-1, 1)) {
                    val lashX = packX - fwdX * 0.06f + rightX * (side * 0.16f)
                    val lashZ = packZ - fwdZ * 0.06f + rightZ * (side * 0.16f)
                    val baseY = packMidY + (if (carriedStone > 0) 0.08f else 0.02f)
                    pushTaperedPrism3D(true, lashX, baseY - 0.04f, lashZ, lashX, baseY + 0.19f, lashZ, 0.013f, 0.013f, ropeCol)
                }
            }

            // Dressed basalt paving stones cradled in leather/rope back-sling
            if (carriedStone > 0) {
                val visStones = carriedStone.coerceAtMost(4)
                val stoneBaseY = packMidY - (if (carriedWood > 0) 0.12f else 0.02f)
                // Woven leather backing frame resting behind cloak
                pushBox3D(true, packX - fwdX * 0.03f, stoneBaseY, packZ - fwdZ * 0.03f, 0.13f, 0.12f, 0.04f, strapCol)
                for (si in 0 until visStones) {
                    val sxOff = (if ((si % 2) == 0) -0.075f else 0.075f) * (if (visStones == 1) 0f else 1f)
                    val syOff = (si / 2) * 0.085f - 0.03f
                    val stPosX = packX - fwdX * 0.085f + rightX * sxOff
                    val stPosZ = packZ - fwdZ * 0.085f + rightZ * sxOff
                    pushEllipsoid3DGl(true, stPosX, stoneBaseY + syOff, stPosZ, 0.068f, 0.052f, 0.056f, if ((si and 1) == 0) basaltCol else basaltDark, 6, 3)
                }
                // Criss-cross rope lashing over stone cradle
                pushTaperedPrism3D(true, packX - fwdX * 0.11f - rightX * 0.13f, stoneBaseY - 0.09f, packZ - fwdZ * 0.11f - rightZ * 0.13f, packX - fwdX * 0.11f + rightX * 0.13f, stoneBaseY + 0.10f, packZ - fwdZ * 0.11f + rightZ * 0.13f, 0.012f, 0.012f, ropeCol)
                pushTaperedPrism3D(true, packX - fwdX * 0.11f + rightX * 0.13f, stoneBaseY - 0.09f, packZ - fwdZ * 0.11f + rightZ * 0.13f, packX - fwdX * 0.11f - rightX * 0.13f, stoneBaseY + 0.10f, packZ - fwdZ * 0.11f - rightZ * 0.13f, 0.012f, 0.012f, ropeCol)
            }
        }

        // 3) 2-Segment Articulated Arms: Left = Carved Yew Staff + Spiral Finial, Right = Outstretched Hex Brass Lantern!
        for (side in -1..1 step 2) {
            val sf = side.toFloat()
            val armSwing = sin(ph + (if (side == -1) PI.toFloat() else 0f)) * 0.24f * moveScale
            val shX = st.x + rightX * (sf * 0.19f)
            val shZ = st.z + rightZ * (sf * 0.19f)
            val elX = shX + rightX * (sf * 0.10f) + fwdX * (armSwing * 0.5f + 0.08f)
            val elY = chestY - 0.24f
            val elZ = shZ + rightZ * (sf * 0.10f) + fwdZ * (armSwing * 0.5f + 0.08f)
            val handLat = if (side == 1) 0.09f else 0.04f
            val handFwd = if (side == 1) (0.24f + armSwing * 0.45f) else (0.16f + armSwing * 0.6f)
            val handX = elX + rightX * (sf * handLat) + fwdX * handFwd
            val handY = chestY - 0.40f + (if (side == 1) 0.10f else 0.0f)
            val handZ = elZ + rightZ * (sf * handLat) + fwdZ * handFwd
            pushTaperedPrism3D(true, shX, chestY - 0.03f, shZ, elX, elY, elZ, 0.052f, 0.044f, 0xFF285E61.toInt())
            pushTaperedPrism3D(true, elX, elY, elZ, handX, handY, handZ, 0.044f, 0.036f, 0xFF285E61.toInt())
            if (side == -1) {
                val staffTipX = handX + fwdX * 0.12f - rightX * 0.04f
                val staffTipZ = handZ + fwdZ * 0.12f - rightZ * 0.04f
                val staffBaseY = reg.terrainHeightAt(staffTipX, staffTipZ)
                val staffTopX = handX - fwdX * 0.05f - rightX * 0.03f
                val staffTopY = handY + 0.44f
                val staffTopZ = handZ - fwdZ * 0.05f - rightZ * 0.03f
                pushTaperedPrism3D(true, staffTipX, staffBaseY, staffTipZ, staffTopX, staffTopY, staffTopZ, 0.024f, 0.020f, staffCol)
                pushEllipsoid3DGl(true, staffTopX + fwdX * 0.03f, staffTopY + 0.035f, staffTopZ + fwdZ * 0.03f, 0.052f, 0.042f, 0.052f, 0xFFD7A86E.toInt(), 6, 3)
            } else if (SanctuaryStewardshipQuestEngine.hasBrassLantern || lanternLit) {
                val swingX = handX + windU * (0.022f + 0.020f * stormGust) + 0.015f * stormGust * sin(tSecSt * 8.2f)
                val swingZ = handZ + windW * (0.022f + 0.020f * stormGust) + 0.015f * stormGust * cos(tSecSt * 7.6f)
                val ly = handY - 0.12f + 0.03f * stormGust
                pushTaperedPrism3D(true, handX, handY, handZ, swingX, ly + 0.09f, swingZ, 0.008f, 0.007f, 0xFF8D6E3F.toInt())
                build3dHexBrassLanternGl(swingX, ly, swingZ, lanternLit, tSecSt, updateStewardPos = true, castGroundPool = lanternLit)
            }
        }

        // 4) Solid Opaque Hooded Head, Cowl/Neck Bridge, Rear Hood Mantle, Heading-Aligned Gold Trim Arch & Visage
        val headY = gy + 1.62f + bobY
        pushTaperedPrism3D(true, st.x, chestY - 0.06f, st.z, st.x, headY + 0.04f, st.z, 0.165f, 0.132f, hoodCol)
        pushTaperedPrism3D(true, st.x - fwdX * 0.03f, chestY + 0.04f, st.z - fwdZ * 0.03f, st.x - fwdX * 0.11f, chestY - 0.06f, st.z - fwdZ * 0.11f, 0.145f, 0.195f, mantleCol)
        pushEllipsoid3DGl(true, st.x, headY, st.z, 0.134f, 0.140f, 0.134f, hoodCol, 10, 5)
        pushTaperedPrism3D(true, st.x - fwdX * 0.04f, headY + 0.04f, st.z - fwdZ * 0.04f, st.x - fwdX * 0.23f, headY - 0.08f, st.z - fwdZ * 0.23f, 0.102f, 0.030f, hoodCol)
        // Dark interior recess backing behind face so camera orbits never see through the hood opening
        pushEllipsoid3DGl(true, st.x + fwdX * 0.028f, headY - 0.01f, st.z + fwdZ * 0.028f, 0.098f, 0.106f, 0.098f, 0xFF0B1C1E.toInt(), 8, 4)
        pushEllipsoid3DGl(true, st.x + fwdX * 0.056f, headY - 0.01f, st.z + fwdZ * 0.056f, 0.086f, 0.092f, 0.086f, skinCol, 8, 4)
        for (es in -1..1 step 2) {
            pushEllipsoid3DGl(true, st.x + fwdX * 0.122f + rightX * (es * 0.032f), headY + 0.008f, st.z + fwdZ * 0.122f + rightZ * (es * 0.032f), 0.014f, 0.014f, 0.014f, 0xFF1E293B.toInt(), 4, 2)
        }
        // Steward-heading-aligned gold hood opening arch (replaces world-Z misaligned ellipsoid!)
        for (ai in 0 until 7) {
            val tA = -1.25f + (ai.toFloat() / 6f) * 2.50f
            val tB = -1.25f + ((ai + 1).toFloat() / 6f) * 2.50f
            if (ai == 6) break
            val ax0 = st.x + fwdX * 0.095f + rightX * (sin(tA) * 0.098f)
            val ay0 = headY + cos(tA) * 0.118f
            val az0 = st.z + fwdZ * 0.095f + rightZ * (sin(tA) * 0.098f)
            val ax1 = st.x + fwdX * 0.095f + rightX * (sin(tB) * 0.098f)
            val ay1 = headY + cos(tB) * 0.118f
            val az1 = st.z + fwdZ * 0.095f + rightZ * (sin(tB) * 0.098f)
            pushTaperedPrism3D(true, ax0, ay0, az0, ax1, ay1, az1, 0.014f, 0.014f, goldTrimCol)
        }
        val localAirC = reg.tempAirC[reg.idx3D(gx, 3, gz)]
        val breathPhase = (tSecSt * 0.55f) % 1.0f
        if (localAirC < 17.8f && breathPhase < 0.58f) {
            val bDist = 0.14f + breathPhase * 0.34f
            pushPoint(st.x + fwdX * bDist, headY + 0.02f + breathPhase * 0.10f, st.z + fwdZ * bDist, 0x66E0F4FA, 4.5f + breathPhase * 5.0f)
        }

        // Expanding translucent wading ripples when traversing stream or pond water
        val wadeDepth = max(st.wadingDepthM, reg.waterDepthAt(st.x, st.z))
        if (wadeDepth > 0.02f) {
            val waterY = gy + wadeDepth + 0.018f
            val tSec = sim.solver.simTimeSec
            for (ring in 0..1) {
                val phase = (tSec * 0.85f + ring * 0.50f) % 1.0f
                val rIn = 0.24f + phase * 0.72f
                val rOut = rIn + 0.055f
                val alpha = ((1.0f - phase) * 140f).toInt().coerceIn(18, 150)
                val ripCol = Color.argb(alpha, 195, 244, 255)
                val segs = 10
                for (s in 0 until segs) {
                    val a0 = (s.toFloat() / segs) * 2.0f * PI.toFloat()
                    val a1 = ((s + 1).toFloat() / segs) * 2.0f * PI.toFloat()
                    pushQuadUpwardGl(
                        opaque = false,
                        ax = st.x + cos(a0) * rIn, ay = waterY, az = st.z + sin(a0) * rIn, ca = ripCol,
                        bx = st.x + cos(a1) * rIn, by = waterY, bz = st.z + sin(a1) * rIn, cb = ripCol,
                        cx = st.x + cos(a1) * rOut, cy = waterY, cz = st.z + sin(a1) * rOut, cc = ripCol,
                        dx = st.x + cos(a0) * rOut, dy = waterY, dz = st.z + sin(a0) * rOut, cd = ripCol,
                    )
                }
            }
        }

        // 3D Animated Tap-to-Walk Ground Target Ripple Ring & Soft Beacon Mote
        if (st.hasTapTarget) {
            val tSecTap = sim.solver.simTimeSec
            val ty = reg.terrainHeightAt(st.targetX, st.targetZ) + 0.045f
            val prevMat = curMatId
            val prevRough = curRoughness
            val prevEm = curEmissive
            val prevNorm = curNormalStrength
            setMaterialPbr(5.0f, 0.35f, 0.75f, 0.2f)
            for (ring in 0..1) {
                val ph = (tSecTap * 0.95f + ring * 0.50f) % 1.0f
                val rIn = 0.14f + ph * 0.44f
                val rOut = rIn + 0.048f
                val alpha = ((1.0f - ph) * 210f).toInt().coerceIn(32, 220)
                val ringCol = if (ring == 0) Color.argb(alpha, 250, 204, 21) else Color.argb(alpha, 56, 248, 255)
                val segs = 14
                for (s in 0 until segs) {
                    val a0 = (s.toFloat() / segs) * 2.0f * PI.toFloat()
                    val a1 = ((s + 1).toFloat() / segs) * 2.0f * PI.toFloat()
                    pushQuadUpwardGl(
                        opaque = false,
                        ax = st.targetX + cos(a0) * rIn, ay = ty, az = st.targetZ + sin(a0) * rIn, ca = ringCol,
                        bx = st.targetX + cos(a1) * rIn, by = ty, bz = st.targetZ + sin(a1) * rIn, cb = ringCol,
                        cx = st.targetX + cos(a1) * rOut, cy = ty, cz = st.targetZ + sin(a1) * rOut, cc = ringCol,
                        dx = st.targetX + cos(a0) * rOut, dy = ty, dz = st.targetZ + sin(a0) * rOut, cd = ringCol,
                    )
                }
            }
            val moteY = ty + 0.20f + 0.08f * sin(tSecTap * 3.8f)
            pushPoint(st.targetX, moteY, st.targetZ, 0xCCFDE047.toInt(), 8.0f)
            setMaterialPbr(prevMat, prevRough, prevEm, prevNorm)
        }
    }

    /**
     * Renders every articulated AnimalStructuralGraph in true 3D geometry matching the active 3-layer mode:
     *   1) COAT_FUR_FEATHERS: Full dermal skin/pelage/plumage/scales + species head/ear/tail/wing silhouettes
     *   2) EXPOSED_MUSCLES: Hill-activated contracting crimson fusiform muscle bellies + white collagenous tendons
     *   3) PURE_SKELETON / SKELETON_MUSCLE_XRAY: Ivory cranium, vertebral spine + dorsal processes, 3D ribcage hoops,
     *      scapular/pelvic girdles & bicondylar limb bones!
     */
    private fun buildAnatomicalAnimal3D(ag: AnimalStructuralGraph) {
        val bones = ag.bones
        val nb = bones.size
        if (nb == 0) return
        val mode = anatomyMode
        val coatArgb = (ag.species.primaryCoatArgb and 0x00FFFFFF) or (0xFF shl 24)
        val accentArgb = (ag.species.accentCoatArgb and 0x00FFFFFF) or (0xFF shl 24)

        // Compute anatomical body centroid so mirrored CC0 & muscle triangles always orient normals outward!
        var bodyCx = 0f; var bodyCy = 0f; var bodyCz = 0f
        for (i in 0 until nb) {
            bodyCx += 0.5f * (bones[i].startX + bones[i].endX)
            bodyCy += 0.5f * (bones[i].startY + bones[i].endY)
            bodyCz += 0.5f * (bones[i].startZ + bones[i].endZ)
        }
        val invNb = 1.0f / nb.toFloat()
        bodyCx *= invNb; bodyCy *= invNb; bodyCz *= invNb

        when (mode) {
            AnimalAnatomyDisplayMode.COAT_FUR_FEATHERS -> {
                val spOwlChk = ag.species.speciesId.lowercase(java.util.Locale.US)
                if (spOwlChk.contains("strix_varia") || spOwlChk.contains("tyto_alba")) {
                    GroveWalkableStairsAndPerchedOwl.emitOwl3DGl(
                        ag = ag,
                        simTimeSec = sim.solver.simTimeSec,
                        stewardX = sim.steward.x,
                        stewardZ = sim.steward.z,
                        emitPrism = { op, x0, y0, z0, x1, y1, z1, r0, r1, col -> pushTaperedPrism3D(op, x0, y0, z0, x1, y1, z1, r0, r1, col) },
                        emitEllipsoid = { op, cx, cy, cz, rx, ry, rz, col, lon, lat -> pushEllipsoid3DGl(op, cx, cy, cz, rx, ry, rz, col, lon, lat) },
                        emitTri = { op, ax, ay, az, ca, bx, by, bz, cb, cx, cy, cz, cc -> pushTriAutoNormal(op, ax, ay, az, ca, bx, by, bz, cb, cx, cy, cz, cc) },
                    )
                    return
                }
                // Smooth-normal upgrade over emitArticulatedCc0AnimalWorldTriangles + dorsal/ventral countershading in OpenGL ES 2.0!
                val emittedCc0 = GroveCc0ArticulatedFaunaMeshes.emitArticulatedCc0AnimalSmoothWorldTriangles(ag) { vBuf, cBuf ->
                    pushSmoothCc0TriangleGl(vBuf, cBuf)
                }
                if (emittedCc0) {
                    build3dFaunaCraniumEyesAndSpeciesAccentsGl(ag)
                } else {
                    val spGl = ag.species.speciesId.lowercase(java.util.Locale.US)
                    if (spGl.contains("eunectes")) {
                        // Sculpted 3D Green Anaconda boa cranium + joint-bridged vertebral coils & 22 dorsal ocelli saddles
                        val bHead = bones[0]
                        val hdx = bHead.endX - bHead.startX
                        val hdy = bHead.endY - bHead.startY
                        val hdz = bHead.endZ - bHead.startZ
                        val hL = sqrt(hdx * hdx + hdz * hdz).coerceAtLeast(0.04f)
                        val fwdHx = hdx / hL; val fwdHz = hdz / hL
                        val rHx = -fwdHz; val rHz = fwdHx
                        val boaR = bHead.radiusM.coerceAtLeast(0.028f)
                        pushTaperedPrism3D(true, bHead.startX, bHead.startY + 0.014f, bHead.startZ, bHead.endX, bHead.endY + 0.008f, bHead.endZ, boaR * 1.56f, boaR * 0.78f, 0xFF3E5E24.toInt())
                        pushEllipsoid3DGl(true, bHead.startX * 0.6f + bHead.endX * 0.4f, bHead.startY + 0.016f, bHead.startZ * 0.6f + bHead.endZ * 0.4f, boaR * 1.4f, boaR * 0.92f, boaR * 1.4f, 0xFF3B5A21.toInt())
                        for (sE in intArrayOf(-1, 1)) {
                            val ex = bHead.startX * 0.42f + bHead.endX * 0.58f + rHx * sE * boaR * 0.72f
                            val ey = bHead.startY + boaR * 0.74f
                            val ez = bHead.startZ * 0.42f + bHead.endZ * 0.58f + rHz * sE * boaR * 0.72f
                            pushEllipsoid3DGl(true, ex, ey, ez, 0.014f, 0.012f, 0.014f, 0xFFDDAA34.toInt(), 5, 2)
                            pushEllipsoid3DGl(true, ex + fwdHx * 0.004f, ey, ez + fwdHz * 0.004f, 0.008f, 0.009f, 0.008f, 0xFF101210.toInt(), 5, 2)
                        }
                        if ((sim.solver.simTimeSec % 2.1f) < 0.48f) {
                            val tx = bHead.endX + fwdHx * 0.14f
                            val tz = bHead.endZ + fwdHz * 0.14f
                            pushTaperedPrism3D(true, bHead.endX, bHead.endY, bHead.endZ, tx, bHead.endY - 0.01f, tz, 0.008f, 0.004f, 0xFFD32F2F.toInt())
                            pushTaperedPrism3D(true, tx, bHead.endY - 0.01f, tz, tx + (fwdHx * 0.7f - rHx * 0.5f) * 0.055f, bHead.endY - 0.01f, tz + (fwdHz * 0.7f - rHz * 0.5f) * 0.055f, 0.004f, 0.002f, 0xFFD32F2F.toInt())
                            pushTaperedPrism3D(true, tx, bHead.endY - 0.01f, tz, tx + (fwdHx * 0.7f + rHx * 0.5f) * 0.055f, bHead.endY - 0.01f, tz + (fwdHz * 0.7f + rHz * 0.5f) * 0.055f, 0.004f, 0.002f, 0xFFD32F2F.toInt())
                        }
                        for (i in 1 until nb) {
                            val b = bones[i]
                            val rBase = b.radiusM.coerceAtLeast(0.016f) * 1.28f
                            val segCol = if (i % 3 == 0) 0xFF2B3E1D.toInt() else if ((i and 1) == 1) 0xFF4D6B29.toInt() else 0xFF667C31.toInt()
                            pushTaperedPrism3D(
                                opaque = true,
                                x0 = b.startX, y0 = b.startY, z0 = b.startZ,
                                x1 = b.endX, y1 = b.endY, z1 = b.endZ,
                                r0 = rBase,
                                r1 = (rBase * 0.88f).coerceAtLeast(0.012f),
                                colorArgb = segCol,
                            )
                            pushEllipsoid3DGl(true, b.startX, b.startY, b.startZ, rBase * 1.02f, rBase * 0.94f, rBase * 1.02f, segCol, 5, 2)
                            if (i < nb - 2 && (i % 2 == 1)) {
                                val mx = 0.5f * (b.startX + b.endX)
                                val my = 0.5f * (b.startY + b.endY) + rBase * 0.62f
                                val mz = 0.5f * (b.startZ + b.endZ)
                                pushEllipsoid3DGl(true, mx, my, mz, rBase * 0.82f, rBase * 0.34f, rBase * 0.82f, 0xFF1A1E14.toInt(), 5, 2)
                                pushEllipsoid3DGl(true, mx, my + rBase * 0.14f, mz, rBase * 0.52f, rBase * 0.22f, rBase * 0.52f, 0xFFB89C34.toInt(), 5, 2)
                            }
                        }
                    } else if (spGl.contains("puma")) {
                        // Sculpted 3D Mesoamerican Puma: tawny musculature, joint ellipsoids, cream chest/muzzle, white-spotted black-backed ears, amber eyes & black-tipped tail
                        for (i in 0 until nb) {
                            val b = bones[i]
                            val isTailTip = (i == nb - 1 && nb >= 19)
                            val isSkull = (i == 4)
                            val isPaw = b.isGroundContactTip
                            val r0 = when {
                                isSkull -> b.radiusM * 1.46f
                                i in 1..2 -> b.radiusM * 1.40f
                                else -> b.radiusM * 1.24f
                            }
                            val r1 = if (isSkull) b.radiusM * 0.84f else (r0 * 0.84f).coerceAtLeast(0.016f)
                            val colP = when {
                                isTailTip -> 0xFF1A1512.toInt()
                                isPaw -> 0xFFB08452.toInt()
                                else -> coatArgb
                            }
                            pushTaperedPrism3D(true, b.startX, b.startY, b.startZ, b.endX, b.endY, b.endZ, r0, r1, colP)
                            pushEllipsoid3DGl(true, b.startX, b.startY, b.startZ, r0 * 1.02f, r0 * 1.02f, r0 * 1.02f, colP, 5, 2)
                            if (i in 0..2) {
                                pushEllipsoid3DGl(true, 0.5f * (b.startX + b.endX), 0.5f * (b.startY + b.endY) - r0 * 0.45f, 0.5f * (b.startZ + b.endZ), r0 * 0.85f, r0 * 0.58f, r0 * 0.85f, 0xFFF2E6D2.toInt(), 5, 2)
                            }
                            if (isPaw) {
                                pushEllipsoid3DGl(true, b.endX, b.endY + 0.016f, b.endZ, 0.036f, 0.020f, 0.036f, 0xFFA67848.toInt(), 5, 2)
                            }
                            if (isSkull) {
                                val hdx = b.endX - b.startX; val hdz = b.endZ - b.startZ
                                val hL = sqrt(hdx * hdx + hdz * hdz).coerceAtLeast(0.05f)
                                val fwdPx = hdx / hL; val fwdPz = hdz / hL
                                val rx = -fwdPz; val rz = fwdPx
                                pushEllipsoid3DGl(true, b.startX * 0.4f + b.endX * 0.6f, b.startY + 0.01f, b.startZ * 0.4f + b.endZ * 0.6f, 0.072f, 0.064f, 0.072f, coatArgb, 6, 3)
                                for (sEar in intArrayOf(-1, 1)) {
                                    val ex0 = b.startX + rx * sEar * 0.048f; val ey0 = b.startY + 0.042f; val ez0 = b.startZ + rz * sEar * 0.048f
                                    val ex1 = b.startX + rx * sEar * 0.076f; val ey1 = b.startY + 0.112f; val ez1 = b.startZ + rz * sEar * 0.076f
                                    pushTaperedPrism3D(true, ex0, ey0, ez0, ex1, ey1, ez1, 0.030f, 0.014f, 0xFF221A14.toInt())
                                    pushEllipsoid3DGl(true, (ex0 + ex1) * 0.5f - fwdPx * 0.014f, (ey0 + ey1) * 0.5f, (ez0 + ez1) * 0.5f - fwdPz * 0.014f, 0.013f, 0.013f, 0.013f, 0xFFF4EFE6.toInt(), 5, 2)
                                    val eyeX = b.startX * 0.45f + b.endX * 0.55f + rx * sEar * 0.042f
                                    val eyeY = b.startY + 0.028f
                                    val eyeZ = b.startZ * 0.45f + b.endZ * 0.55f + rz * sEar * 0.042f
                                    pushEllipsoid3DGl(true, eyeX, eyeY, eyeZ, 0.015f, 0.014f, 0.015f, 0xFFE5A93B.toInt(), 5, 2)
                                    pushEllipsoid3DGl(true, eyeX + fwdPx * 0.008f, eyeY + 0.004f, eyeZ + fwdPz * 0.008f, 0.005f, 0.005f, 0.005f, 0xFFFFFFFF.toInt(), 4, 2)
                                }
                                pushEllipsoid3DGl(true, b.endX - fwdPx * 0.02f, b.endY - 0.014f, b.endZ - fwdPz * 0.02f, 0.042f, 0.030f, 0.042f, 0xFFF4E8D4.toInt(), 5, 2)
                                pushEllipsoid3DGl(true, b.endX + fwdPx * 0.018f, b.endY - 0.006f, b.endZ + fwdPz * 0.018f, 0.016f, 0.012f, 0.016f, 0xFF281D1A.toInt(), 4, 2)
                            }
                        }
                    } else {
                        val isGarter = spGl.contains("thamnophis")
                        for (i in 0 until nb) {
                            val b = bones[i]
                            val rBase = b.radiusM.coerceAtLeast(0.016f) * 1.24f
                            val segCol = if (isGarter) 0xFF243022.toInt() else if ((i and 1) == 1) accentArgb else coatArgb
                            pushTaperedPrism3D(
                                opaque = true,
                                x0 = b.startX, y0 = b.startY, z0 = b.startZ,
                                x1 = b.endX, y1 = b.endY, z1 = b.endZ,
                                r0 = rBase,
                                r1 = (rBase * 0.84f).coerceAtLeast(0.012f),
                                colorArgb = segCol,
                            )
                            pushEllipsoid3DGl(true, b.startX, b.startY, b.startZ, rBase * 0.98f, rBase * 0.92f, rBase * 0.98f, segCol, 5, 2)
                            if (isGarter) {
                                pushTaperedPrism3D(true, b.startX, b.startY + rBase * 0.65f, b.startZ, b.endX, b.endY + rBase * 0.65f, b.endZ, rBase * 0.36f, rBase * 0.30f, 0xFFEECC58.toInt())
                            }
                        }
                        if (isGarter && nb > 0) {
                            val b0 = bones[0]
                            val hdx = b0.endX - b0.startX; val hdz = b0.endZ - b0.startZ
                            val hL = sqrt(hdx * hdx + hdz * hdz).coerceAtLeast(0.02f)
                            val rx = -hdz / hL; val rz = hdx / hL
                            for (sE in intArrayOf(-1, 1)) {
                                pushEllipsoid3DGl(true, b0.startX * 0.45f + b0.endX * 0.55f + rx * sE * b0.radiusM * 0.85f, b0.startY + b0.radiusM * 0.65f, b0.startZ * 0.45f + b0.endZ * 0.55f + rz * sE * b0.radiusM * 0.85f, 0.008f, 0.008f, 0.008f, 0xFF141818.toInt(), 4, 2)
                            }
                        }
                    }
                }
            }

            AnimalAnatomyDisplayMode.EXPOSED_MUSCLES -> {
                // Full 3D osteological skeleton core (ribcage, scapular blades, pelvic wings, skull) under muscles
                AnatomicalFaunaRenderer.emitVertebrateOsteologyTrianglesWorld(ag) {
                    ax, ay, az, bx, by, bz, cx, cy, cz, triArgb ->
                    val opaqueCol = (triArgb and 0x00FFFFFF) or (0xFF shl 24)
                    pushTriOutwardFromGl(true, bodyCx, bodyCy, bodyCz, ax, ay, az, bx, by, bz, cx, cy, cz, opaqueCol)
                }
                // Exact same bone-bound Hill-contracting 3D fusiform muscle spindles & tendons as Software 3D+!
                AnatomicalFaunaRenderer.emitBoneBoundMusculatureTrianglesWorld(ag) {
                    ax, ay, az, bx, by, bz, cx, cy, cz, triArgb ->
                    val opaqueCol = (triArgb and 0x00FFFFFF) or (0xFF shl 24)
                    pushTriOutwardFromGl(true, bodyCx, bodyCy, bodyCz, ax, ay, az, bx, by, bz, cx, cy, cz, opaqueCol)
                }
            }

            AnimalAnatomyDisplayMode.PURE_SKELETON,
            AnimalAnatomyDisplayMode.SKELETON_MUSCLE_XRAY -> {
                if (mode == AnimalAnatomyDisplayMode.SKELETON_MUSCLE_XRAY) {
                    // Translucent bone-bound 3D musculature envelope around opaque ivory skeleton
                    AnatomicalFaunaRenderer.emitBoneBoundMusculatureTrianglesWorld(ag) {
                        ax, ay, az, bx, by, bz, cx, cy, cz, triArgb ->
                        val xrayCol = (triArgb and 0x00FFFFFF) or (0x54 shl 24)
                        pushTriOutwardFromGl(false, bodyCx, bodyCy, bodyCz, ax, ay, az, bx, by, bz, cx, cy, cz, xrayCol)
                    }
                }
                AnatomicalFaunaRenderer.emitVertebrateOsteologyTrianglesWorld(ag) {
                    ax, ay, az, bx, by, bz, cx, cy, cz, triArgb ->
                    val opaqueCol = (triArgb and 0x00FFFFFF) or (0xFF shl 24)
                    pushTriOutwardFromGl(true, bodyCx, bodyCy, bodyCz, ax, ay, az, bx, by, bz, cx, cy, cz, opaqueCol)
                }
            }
        }
    }

    private fun buildRainAndFireflySparks(reg: GroveFieldRegistry, isDay: Boolean) {
        val tSec = sim.solver.simTimeSec
        val extX = reg.worldExtentX()
        val extZ = reg.worldExtentZ()
        val stX = sim.steward.x
        val stZ = sim.steward.z
        if (isDay) {
            // Soft drifting golden sunlit pollen / meadow spore motes with gentle undulation & Steward-wake swirl
            for (p in 0 until 30) {
                val seed = (p * 1.618034f)
                val baseX = ((p * 29 + 11) % 97) / 97.0f * extX
                val baseZ = ((p * 47 + 19) % 89) / 89.0f * extZ
                var px = (baseX + 0.65f * sin(tSec * 0.42f + seed * 3.1f) + 0.18f * cos(tSec * 1.85f + seed)).coerceIn(0.4f, extX - 0.4f)
                var pz = (baseZ + 0.65f * cos(tSec * 0.35f + seed * 2.7f) + 0.18f * sin(tSec * 1.65f + seed)).coerceIn(0.4f, extZ - 0.4f)
                val dxS = px - stX; val dzS = pz - stZ
                val dS = hypot(dxS, dzS)
                if (dS in 0.05f..2.4f) {
                    val sw = (1.0f - dS / 2.4f) * 0.55f / dS
                    px = (px - dzS * sw).coerceIn(0.4f, extX - 0.4f)
                    pz = (pz + dxS * sw).coerceIn(0.4f, extZ - 0.4f)
                }
                val py = reg.terrainHeightAt(px, pz) + 0.35f + (p % 5) * 0.34f +
                    0.16f * sin(tSec * 1.55f + seed * 4.2f) + 0.06f * cos(tSec * 3.1f + seed)
                val shimmer = 115 + (95f * (0.5f + 0.5f * sin(tSec * 1.7f + p * 0.8f))).toInt()
                pushPoint(px, py, pz, Color.argb(shimmer.coerceIn(75, 220), 255, 240, 175), 2.8f + (p % 2) * 0.9f)
            }
        } else {
            // 24 Undulating bioluminescent firefly sparks orbiting clearings & gently swirling near Steward
            for (f in 0 until 24) {
                val phase = f * 0.83f
                val cx = (((f * 37 + 13) % 88) / 100.0f + 0.06f) * extX
                val cz = (((f * 53 + 23) % 84) / 100.0f + 0.08f) * extZ
                var fx = (cx + 1.15f * sin(tSec * 0.48f + phase) + 0.20f * sin(tSec * 2.1f + phase * 1.7f)).coerceIn(0.5f, extX - 0.5f)
                var fz = (cz + 1.10f * cos(tSec * 0.41f + phase * 1.3f) + 0.20f * cos(tSec * 1.8f + phase)).coerceIn(0.5f, extZ - 0.5f)
                val dxS = fx - stX; val dzS = fz - stZ
                val dS = hypot(dxS, dzS)
                if (dS in 0.05f..2.4f) {
                    val sw = (1.0f - dS / 2.4f) * 0.65f / dS
                    fx = (fx - dzS * sw).coerceIn(0.5f, extX - 0.5f)
                    fz = (fz + dxS * sw).coerceIn(0.5f, extZ - 0.5f)
                }
                val fy = reg.terrainHeightAt(fx, fz) + 0.36f + (f % 4) * 0.22f +
                    0.20f * sin(tSec * 2.15f + phase) + 0.07f * cos(tSec * 3.9f + phase)
                val pulse = 0.5f + 0.5f * sin(tSec * 2.6f + f * 1.15f)
                val alpha = (110 + 135 * pulse).toInt().coerceIn(85, 248)
                pushPoint(fx, fy, fz, Color.argb(alpha, 206, 255, 118), 3.0f + 1.6f * pulse)
            }
        }
        if (sim.skyClouds.isPrecipitating) {
            val isWinterSnow = sim.skyClouds.isWinterSnowActive()
            val snowScale = if (sim.skyClouds.snowfallIntensity != GroveSnowfallIntensity.NONE) {
                sim.skyClouds.snowfallIntensity.flakeDensityScale
            } else {
                0.78f
            }
            val count = if (isWinterSnow) (110f * snowScale).toInt().coerceIn(36, 220) else 120
            val windSwirl = if (sim.skyClouds.snowfallIntensity == GroveSnowfallIntensity.BLIZZARD_STORM) 0.85f else 0.32f
            for (r in 0 until count) {
                val baseX = ((r * 73 + (tSec * (if (isWinterSnow) (3.5f + 4.5f * snowScale) else 18f)).toInt()) % 100) / 100.0f * extX
                val rz = ((r * 41 + 17) % 100) / 100.0f * extZ
                val rx = if (isWinterSnow) (baseX + sin(tSec * 1.8f + r) * windSwirl).coerceIn(0.2f, extX - 0.2f) else baseX
                val fallRate = if (isWinterSnow) (1.15f + 0.55f * snowScale) else 7.5f
                val fall = ((tSec * fallRate + r * 0.19f) % 1.0f)
                val ry = reg.terrainHeightAt(rx, rz) + (1.0f - fall) * 9.5f
                val pCol = if (isWinterSnow) Color.argb(232, 245, 250, 255) else Color.argb(175, 186, 232, 255)
                val pSize = if (isWinterSnow) (3.4f + 1.2f * snowScale).coerceAtMost(5.8f) else 2.6f
                pushPoint(rx, ry, rz, pCol, pSize)
            }
        }
    }

    private fun buildVolumetricLightShafts3D(
        reg: GroveFieldRegistry,
        solar: SolarTraversalTracker,
        isDay: Boolean,
        overcast01: Float,
    ) {
        if (overcast01 >= 0.75f) return
        val visFade = (1.0f - overcast01 / 0.75f).coerceIn(0.0f, 1.0f)
        val extX = reg.worldExtentX()
        val extZ = reg.worldExtentZ()
        val sx = if (isDay) solar.sunDirX else -solar.sunDirX * 0.4f
        val sy = (if (isDay) solar.sunDirY else 0.62f).coerceAtLeast(0.28f)
        val sz = if (isDay) solar.sunDirZ else -solar.sunDirZ * 0.4f
        val lenS = sqrt(sx * sx + sy * sy + sz * sz).coerceAtLeast(1e-4f)
        val ux = sx / lenS; val uy = sy / lenS; val uz = sz / lenS
        val shaftCol = if (isDay) {
            Color.argb((42f * visFade).toInt().coerceIn(6, 46), 255, 236, 186)
        } else {
            Color.argb((28f * visFade).toInt().coerceIn(4, 32), 148, 198, 255)
        }
        val shaftColFade = (shaftCol and 0x00FFFFFF) or (0x04 shl 24)
        setMaterialPbr(7.0f, 0.5f, 0.0f, 0.0f)
        val sites = arrayOf(
            floatArrayOf(0.50f, 0.50f),
            floatArrayOf(0.32f, 0.42f),
            floatArrayOf(0.66f, 0.58f),
            floatArrayOf(0.42f, 0.68f),
            floatArrayOf(0.58f, 0.34f),
            floatArrayOf(0.24f, 0.62f),
            floatArrayOf(0.74f, 0.46f),
            floatArrayOf(0.46f, 0.28f),
        )
        for (i in sites.indices) {
            val gx = extX * sites[i][0]
            val gz = extZ * sites[i][1]
            if (!isSphereInFrustumGl(gx, gz, 3.5f)) continue
            val gy = reg.terrainHeightAt(gx, gz) + 0.08f
            val hBeam = 12.5f
            val tx = gx + ux * hBeam
            val ty = gy + uy * hBeam
            val tz = gz + uz * hBeam
            val rBot = 1.65f + (i % 3) * 0.42f
            val rTop = 0.62f + (i % 2) * 0.24f
            for (s in 0 until 8) {
                val a0 = s * (PI.toFloat() * 0.25f)
                val a1 = (s + 1) * (PI.toFloat() * 0.25f)
                val c0 = cos(a0); val s0 = sin(a0)
                val c1 = cos(a1); val s1 = sin(a1)
                pushQuadAutoNormal(
                    false,
                    gx + c0 * rBot, gy, gz + s0 * rBot, shaftColFade,
                    gx + c1 * rBot, gy, gz + s1 * rBot, shaftColFade,
                    tx + c1 * rTop, ty, tz + s1 * rTop, shaftCol,
                    tx + c0 * rTop, ty, tz + s0 * rTop, shaftCol,
                )
            }
        }
    }

    private val wispSpineX = FloatArray(9)
    private val wispSpineY = FloatArray(9)
    private val wispSpineZ = FloatArray(9)

    private fun buildLuminousFilamentEntities3D(
        reg: GroveFieldRegistry,
        isDay: Boolean,
        tSec: Float,
    ) {
        val stX = sim.steward.x
        val stY = sim.steward.y + 1.10f
        val stZ = sim.steward.z
        for (eIdx in sim.entities.indices) {
            val e = sim.entities[eIdx]
            val wx = e.x
            val wy = e.renderY
            val wz = e.z
            if (!isSphereInFrustumGl(wx, wz, 2.4f)) continue
            val baseRgb = e.accentArgb and 0x00FFFFFF
            val bond = e.stewardBond01.coerceIn(0f, 1f)
            val amp = 1.0f + 0.45f * bond + (if (e.swirlFlourishSec > 0f) 0.55f else 0f)
            val pulse = 0.88f + 0.12f * sin(e.undulationPhaseRad * 1.4f + eIdx)
            val fwdX = cos(e.headingRad)
            val fwdZ = sin(e.headingRad)
            val rightX = -fwdZ
            val rightZ = fwdX

            // 1) Compact Luminous Bell Head + Pearlescent Inner Nucleus
            setMaterialPbr(5.0f, 0.18f, (1.55f + 0.35f * bond) * pulse, 0.08f)
            pushEllipsoid3DGl(true, wx, wy, wz, 0.062f * pulse, 0.056f * pulse, 0.062f * pulse, (0xFFF8FAFC.toInt()), 6, 3)
            pushEllipsoid3DGl(false, wx, wy, wz, 0.115f * pulse, 0.095f * pulse, 0.125f * pulse, (baseRgb or (0xD8 shl 24)), 8, 4)

            // 2) 8-Segment 3D Traveling-Wave Ribbon Spine & Central Tapered Luminous Spine
            setMaterialPbr(5.0f, 0.24f, 1.25f + 0.25f * bond, 0.0f)
            for (s in 0..8) {
                val u = s / 8.0f
                val waveArg = e.undulationPhaseRad * 1.70f - u * 4.5f
                val dy = sin(waveArg) * (0.02f + 0.15f * u) * amp
                val dLat = cos(waveArg * 0.85f + 0.55f) * (0.02f + 0.13f * u) * amp
                val back = u * 0.86f
                wispSpineX[s] = wx - fwdX * back + rightX * dLat
                wispSpineY[s] = wy + dy
                wispSpineZ[s] = wz - fwdZ * back + rightZ * dLat
            }
            for (s in 0 until 8) {
                val u0 = s / 8.0f
                val u1 = (s + 1) / 8.0f
                val hw0 = 0.14f * (1f - u0 * 0.78f) * sin(u0 * PI.toFloat() * 0.82f + 0.38f)
                val hw1 = 0.14f * (1f - u1 * 0.78f) * sin(u1 * PI.toFloat() * 0.82f + 0.38f)
                val a0 = ((1.0f - u0 * 0.72f) * (if (isDay) 152f else 212f) * e.alpha).toInt().coerceIn(22, 224)
                val a1 = ((1.0f - u1 * 0.82f) * (if (isDay) 140f else 196f) * e.alpha).toInt().coerceIn(14, 212)
                val c0 = baseRgb or (a0 shl 24)
                val c1 = baseRgb or (a1 shl 24)
                pushTaperedPrism3D(false, wispSpineX[s], wispSpineY[s], wispSpineZ[s], wispSpineX[s + 1], wispSpineY[s + 1], wispSpineZ[s + 1], 0.068f * (1f - u0 * 0.88f), 0.068f * (1f - u1 * 0.88f), c0)
                pushQuadAutoNormal(
                    false,
                    wispSpineX[s] - rightX * hw0, wispSpineY[s], wispSpineZ[s] - rightZ * hw0, c0,
                    wispSpineX[s] + rightX * hw0, wispSpineY[s], wispSpineZ[s] + rightZ * hw0, c0,
                    wispSpineX[s + 1] + rightX * hw1, wispSpineY[s + 1], wispSpineZ[s + 1] + rightZ * hw1, c1,
                    wispSpineX[s + 1] - rightX * hw1, wispSpineY[s + 1], wispSpineZ[s + 1] - rightZ * hw1, c1,
                )
            }

            // 3) Paired Undulating Lateral Wing-Fin Veils along segments 1..4
            for (side in intArrayOf(-1, 1)) {
                for (s in 1..4) {
                    val flap0 = sin(e.undulationPhaseRad * 2.15f - s * 0.72f) * 0.11f * amp
                    val flap1 = sin(e.undulationPhaseRad * 2.15f - (s + 1) * 0.72f) * 0.11f * amp
                    val span0 = (0.14f + 0.10f * sin((s / 4.0f) * PI.toFloat())) * amp
                    val span1 = (0.14f + 0.10f * sin(((s + 1) / 5.0f) * PI.toFloat())) * amp
                    val innerA = ((if (isDay) 128f else 172f) * e.alpha).toInt().coerceIn(20, 185)
                    val outerA = ((if (isDay) 36f else 64f) * e.alpha).toInt().coerceIn(10, 82)
                    val cIn = baseRgb or (innerA shl 24)
                    val cOut = baseRgb or (outerA shl 24)
                    pushQuadAutoNormal(
                        false,
                        wispSpineX[s], wispSpineY[s], wispSpineZ[s], cIn,
                        wispSpineX[s] + rightX * side * span0, wispSpineY[s] + flap0, wispSpineZ[s] + rightZ * side * span0, cOut,
                        wispSpineX[s + 1] + rightX * side * span1, wispSpineY[s + 1] + flap1, wispSpineZ[s + 1] + rightZ * side * span1, cOut,
                        wispSpineX[s + 1], wispSpineY[s + 1], wispSpineZ[s + 1], cIn,
                    )
                }
            }

            // 4) 4 Delicate Trailing Wave-Propagating Silk Filaments
            for (f in 0 until 4) {
                val latOff = (f - 1.5f) * 0.055f
                var px = wx + rightX * latOff
                var py = wy - 0.02f
                var pz = wz + rightZ * latOff
                for (seg in 1..5) {
                    val u = seg / 5.0f
                    val back = 0.06f + u * 0.68f
                    val wPh = e.undulationPhaseRad * 2.0f + f * 1.35f - u * 4.8f
                    val nx = wx - fwdX * back + rightX * (latOff + sin(wPh) * 0.14f * u * amp)
                    val ny = wy - 0.05f * u + cos(wPh * 0.9f) * 0.12f * u * amp
                    val nz = wz - fwdZ * back + rightZ * (latOff + sin(wPh) * 0.14f * u * amp)
                    val fa = ((1.0f - u * 0.80f) * (if (isDay) 118f else 176f) * e.alpha).toInt().coerceIn(14, 185)
                    pushTaperedPrism3D(false, px, py, pz, nx, ny, nz, 0.013f * (1f - u * 0.60f), 0.006f, baseRgb or (fa shl 24))
                    px = nx; py = ny; pz = nz
                }
            }

            // 5) 3-Shell Concentric Fresnel Emitted Glow Coronas + Projected Ground Light Pool + Wake Motes
            setMaterialPbr(7.0f, 0.5f, 1.0f, 0.0f)
            val bloomScale = 1.0f + 0.25f * bond
            val bloomInnerA = ((if (isDay) 86f else 128f) * (0.85f + 0.25f * bond) * e.alpha).toInt().coerceIn(24, 168)
            val bloomMidA = ((if (isDay) 44f else 74f) * (0.85f + 0.25f * bond) * e.alpha).toInt().coerceIn(14, 108)
            val bloomOuterA = ((if (isDay) 22f else 42f) * (0.85f + 0.25f * bond) * e.alpha).toInt().coerceIn(8, 66)
            pushEllipsoid3DGl(false, wx, wy, wz, 0.28f * pulse * bloomScale, 0.24f * pulse * bloomScale, 0.28f * pulse * bloomScale, baseRgb or (bloomInnerA shl 24), 8, 4)
            pushEllipsoid3DGl(false, wx, wy, wz, 0.58f * pulse * bloomScale, 0.48f * pulse * bloomScale, 0.58f * pulse * bloomScale, baseRgb or (bloomMidA shl 24), 8, 4)
            pushEllipsoid3DGl(false, wx, wy, wz, 1.02f * pulse * bloomScale, 0.84f * pulse * bloomScale, 1.02f * pulse * bloomScale, baseRgb or (bloomOuterA shl 24), 8, 4)
            // Ground illumination pool cast onto trail flagstones/terrain directly underneath each wisp
            val gYPool = reg.terrainHeightAt(wx, wz) + 0.025f
            val hPool = (wy - gYPool).coerceAtLeast(0.25f)
            val hAtten = (1.15f / (0.65f + hPool * 0.65f)).coerceIn(0.35f, 1.15f)
            val poolInA = ((if (isDay) 58f else 108f) * hAtten * e.alpha).toInt().coerceIn(16, 132)
            val poolOutA = ((if (isDay) 28f else 54f) * hAtten * e.alpha).toInt().coerceIn(10, 72)
            setMaterialPbr(5.0f, 0.20f, 1.75f, 0.0f)
            pushEllipsoid3DGl(false, wx, gYPool, wz, 0.65f * pulse, 0.018f, 0.65f * pulse, baseRgb or (poolInA shl 24), 10, 2)
            pushEllipsoid3DGl(false, wx, gYPool, wz, 1.45f * pulse, 0.016f, 1.45f * pulse, baseRgb or (poolOutA shl 24), 10, 2)
            // 6 Drifting luminous trail wake spark motes
            for (wm in 0 until 6) {
                val u = ((wm * 0.16f) + tSec * 0.55f) % 1.0f
                val mxW = wx - fwdX * (0.14f + u * 1.05f) + rightX * sin(tSec * 3.6f + wm * 1.8f) * 0.20f
                val myW = wy + cos(tSec * 2.9f + wm * 1.3f) * 0.14f - 0.10f * u
                val mzW = wz - fwdZ * (0.14f + u * 1.05f) + rightZ * sin(tSec * 3.6f + wm * 1.8f) * 0.20f
                val mA = ((1.0f - u) * (if (isDay) 165f else 230f) * e.alpha).toInt().coerceIn(18, 235)
                pushPoint(mxW, myW, mzW, baseRgb or (mA shl 24), 3.6f + (1.0f - u) * 3.4f)
            }

            // 6) Steward Communion Shimmer Arc Motes when wisp bonds close to the character
            if (bond > 0.38f) {
                val arcAlpha = ((bond - 0.35f) * 240f).toInt().coerceIn(45, 220)
                for (m in 1..3) {
                    val u = ((m * 0.28f) + tSec * 0.65f) % 0.90f + 0.05f
                    val ax = wx + (stX - wx) * u + rightX * sin(tSec * 4.2f + m * 2.1f) * 0.14f
                    val ay = wy + (stY - wy) * u + sin(u * PI.toFloat()) * 0.24f
                    val az = wz + (stZ - wz) * u + rightZ * cos(tSec * 4.2f + m * 2.1f) * 0.14f
                    pushPoint(ax, ay, az, baseRgb or (arcAlpha shl 24), 4.2f)
                }
            }
        }
        // Subtle glowcap spore wisps rising above modeled bioluminescent Mycena clusters at dusk/night
        if (!isDay) {
            val glowEms = sim.lightRegistry.emitters.filter { it.kind == GroveLightEmitterKind.BIOLUMINESCENT_GLOWCAP }
            setMaterialPbr(7.0f, 0.5f, 1.15f, 0.0f)
            for ((idx, em) in glowEms.withIndex()) {
                if (!isSphereInFrustumGl(em.x, em.z, 1.8f)) continue
                val gy = reg.terrainHeightAt(em.x, em.z)
                val rise = ((tSec * 0.25f + idx * 0.33f) % 1.0f)
                val wx = em.x + sin(tSec * 1.4f + idx) * 0.14f
                val wy = gy + 0.18f + rise * 0.95f
                val wz = em.z + cos(tSec * 1.2f + idx) * 0.14f
                val wa = ((1.0f - rise) * 92f).toInt().coerceIn(10, 96)
                pushEllipsoid3DGl(false, wx, wy, wz, 0.16f, 0.16f, 0.16f, (0x2DD4BF or (wa shl 24)), 6, 3)
            }
        }
    }

    private fun buildAtmosphericSkyDome3D(
        solar: SolarTraversalTracker,
        isDay: Boolean,
        dayFrac: Float,
        overcast01: Float = 0.0f,
        isSnowOvercast: Boolean = false,
    ) {
        // Center celestial sky dome strictly at camera eye inside 260m farZ (zero far-plane clipping artifacts!)
        val rDome = 190.0f
        val cx = eyeX
        val cy = eyeY
        val cz = eyeZ
        val nSegs = 24
        setMaterialPbr(6.0f, 0.92f, 0.0f, 0.0f)
        val twilight = if (solar.solarElevationDeg in -8.0f..14.0f) {
            (1.0f - kotlin.math.abs(solar.solarElevationDeg - 2.0f) / 12.0f).coerceIn(0.0f, 1.0f) * (1f - 0.7f * overcast01)
        } else 0.0f

        fun lerpRgb(cA: Int, cB: Int, tRaw: Float): Int {
            val t = tRaw.coerceIn(0f, 1f)
            val r = (((cA ushr 16) and 0xFF) + ((((cB ushr 16) and 0xFF) - ((cA ushr 16) and 0xFF)) * t)).toInt().coerceIn(0, 255)
            val g = (((cA ushr 8) and 0xFF) + ((((cB ushr 8) and 0xFF) - ((cA ushr 8) and 0xFF)) * t)).toInt().coerceIn(0, 255)
            val b = ((cA and 0xFF) + (((cB and 0xFF) - (cA and 0xFF)) * t)).toInt().coerceIn(0, 255)
            return Color.rgb(r, g, b)
        }

        val nightDepth01 = ((-solar.solarElevationDeg) / 9.0f).coerceIn(0.0f, 1.0f)
        val storm01 = GroveStormWindAndRainEngine.stormIntensity01.coerceIn(0.0f, 1.0f)
        val clearHorizon = if (isDay) {
            Color.rgb(
                (118 + 86 * dayFrac + 44 * twilight).toInt().coerceIn(0, 255),
                (166 + 68 * dayFrac + 18 * twilight).toInt().coerceIn(0, 255),
                (198 + 48 * dayFrac).toInt().coerceIn(0, 255),
            )
        } else {
            Color.rgb((7 + 34 * twilight * (1f - nightDepth01)).toInt(), (12 + 24 * twilight * (1f - nightDepth01)).toInt(), (26 + 22 * twilight * (1f - nightDepth01)).toInt())
        }
        val clearMid = if (isDay) {
            Color.rgb((48 + 36 * dayFrac).toInt(), (108 + 56 * dayFrac).toInt(), (176 + 54 * dayFrac).toInt())
        } else {
            Color.rgb((4 + 6 * (1f - nightDepth01)).toInt(), (7 + 10 * (1f - nightDepth01)).toInt(), (18 + 20 * (1f - nightDepth01)).toInt())
        }
        val clearZenith = if (isDay) {
            Color.rgb((18 + 20 * dayFrac).toInt(), (54 + 44 * dayFrac).toInt(), (118 + 72 * dayFrac).toInt())
        } else {
            Color.rgb(2, 4, (11 + 8 * (1f - nightDepth01)).toInt())
        }

        val ovLight = (0.12f + 0.88f * dayFrac) * (1.0f - 0.68f * nightDepth01) * (1.0f - (if (isSnowOvercast) 0.10f else 0.34f * storm01))
        val ovHor = Color.rgb(
            ((if (isSnowOvercast) 162f else 54f) * ovLight).toInt().coerceIn(5, 204),
            ((if (isSnowOvercast) 170f else 62f) * ovLight).toInt().coerceIn(7, 210),
            ((if (isSnowOvercast) 184f else 76f) * ovLight).toInt().coerceIn(10, 218),
        )
        val ovMid = Color.rgb(
            ((if (isSnowOvercast) 138f else 42f) * ovLight).toInt().coerceIn(4, 184),
            ((if (isSnowOvercast) 148f else 50f) * ovLight).toInt().coerceIn(5, 192),
            ((if (isSnowOvercast) 162f else 62f) * ovLight).toInt().coerceIn(8, 202),
        )
        val ovZen = Color.rgb(
            ((if (isSnowOvercast) 118f else 32f) * ovLight).toInt().coerceIn(3, 166),
            ((if (isSnowOvercast) 128f else 38f) * ovLight).toInt().coerceIn(4, 174),
            ((if (isSnowOvercast) 144f else 48f) * ovLight).toInt().coerceIn(7, 186),
        )
        val mistHorizonOn = cinematicForestEnabled || sim.fogEngine.cinematicMistEnabled
        val rawHorizonCol = lerpRgb(clearHorizon, ovHor, overcast01)
        val rawMidCol = lerpRgb(clearMid, ovMid, overcast01)
        val rawZenithCol = lerpRgb(clearZenith, ovZen, overcast01)
        val mistSkyTarget = if (isDay) {
            Color.rgb(
                (Color.red(rawHorizonCol) * 0.48f + 102f).toInt().coerceIn(85, 224),
                (Color.green(rawHorizonCol) * 0.48f + 118f).toInt().coerceIn(102, 234),
                (Color.blue(rawHorizonCol) * 0.48f + 128f).toInt().coerceIn(115, 242),
            )
        } else {
            Color.rgb(
                (Color.red(rawHorizonCol) * 0.50f + 26f).toInt().coerceIn(22, 92),
                (Color.green(rawHorizonCol) * 0.50f + 56f).toInt().coerceIn(44, 126),
                (Color.blue(rawHorizonCol) * 0.50f + 72f).toInt().coerceIn(60, 144),
            )
        }
        // When Mist is active, veil the sky dome itself into the exact mist fog color so clear sky never shows through fog!
        val horizonCol = if (mistHorizonOn) lerpRgb(rawHorizonCol, mistSkyTarget, 0.92f) else rawHorizonCol
        val midCol = if (mistHorizonOn) lerpRgb(rawMidCol, mistSkyTarget, 0.78f) else rawMidCol
        val zenithCol = if (mistHorizonOn) lerpRgb(rawZenithCol, mistSkyTarget, 0.56f) else rawZenithCol

        // Seal sky dome seamlessly from below horizon (-0.22 rad) all the way to exact zenith (PI/2 = 1.5708 rad)!
        val elevBands = floatArrayOf(-0.22f, 0.16f, 0.56f, 1.12f, 1.5708f)
        val bandColors = intArrayOf(horizonCol, horizonCol, midCol, zenithCol, zenithCol)
        for (b in 0 until 4) {
            val e0 = elevBands[b]; val e1 = elevBands[b + 1]
            val c0 = bandColors[b]; val c1 = bandColors[b + 1]
            val r0 = cos(e0) * rDome; val y0 = cy + sin(e0) * rDome
            val r1 = cos(e1) * rDome; val y1 = cy + sin(e1) * rDome
            for (s in 0 until nSegs) {
                val a0 = (s.toFloat() / nSegs.toFloat()) * 2.0f * PI.toFloat()
                val a1 = ((s + 1).toFloat() / nSegs.toFloat()) * 2.0f * PI.toFloat()
                val ax = cx + cos(a0) * r0; val az = cz + sin(a0) * r0
                val bx = cx + cos(a1) * r0; val bz = cz + sin(a1) * r0
                val dx = cx + cos(a0) * r1; val dz = cz + sin(a0) * r1
                val cx1 = cx + cos(a1) * r1; val cz1 = cz + sin(a1) * r1
                pushLitVert(true, ax, y0, az, 0f, 1f, 0f, c0)
                pushLitVert(true, bx, y0, bz, 0f, 1f, 0f, c0)
                pushLitVert(true, cx1, y1, cz1, 0f, 1f, 0f, c1)
                pushLitVert(true, ax, y0, az, 0f, 1f, 0f, c0)
                pushLitVert(true, cx1, y1, cz1, 0f, 1f, 0f, c1)
                pushLitVert(true, dx, y1, dz, 0f, 1f, 0f, c1)
            }
        }

        // Horizon silhouette walls removed when mist is off so the real-time night sky stays unobstructed.
        // Keep only a subtle low atmospheric skirt (-0.12..-0.01 rad) in clear air, or veiled rings when mist is active.
        run {
            val dayMulGl = (0.22f + 0.78f * dayFrac) * (1.0f - 0.65f * nightDepth01)
            val ringSegs = 36
            if (mistHorizonOn) {
                val ringSpecs = arrayOf(
                    floatArrayOf(136f, -0.04f, 0.16f, 2f, 5f, 0.35f, 94f, 120f, 148f),
                    floatArrayOf(120f, -0.05f, 0.11f, 3f, 7f, 1.45f, 58f, 88f, 108f),
                    floatArrayOf(104f, -0.06f, 0.07f, 5f, 13f, 2.30f, 30f, 62f, 64f),
                )
                for (ri in ringSpecs.indices) {
                    val rs = ringSpecs[ri]
                    val rr = rs[0]
                    val baseY = cy + sin(rs[1]) * rr
                    val baseRingCol = Color.rgb(
                        (rs[6] * dayMulGl).toInt().coerceIn(6, 200),
                        (rs[7] * dayMulGl).toInt().coerceIn(10, 212),
                        (rs[8] * dayMulGl).toInt().coerceIn(14, 226),
                    )
                    val mistBlend = (0.97f - ri * 0.03f).coerceIn(0.88f, 0.98f)
                    val topCol = lerpRgb(baseRingCol, mistSkyTarget, mistBlend)
                    val botCol = lerpRgb(topCol, mistSkyTarget, 0.92f)
                    for (s in 0 until ringSegs) {
                        val a0 = (s.toFloat() / ringSegs.toFloat()) * 2.0f * PI.toFloat()
                        val a1 = ((s + 1).toFloat() / ringSegs.toFloat()) * 2.0f * PI.toFloat()
                        val w0 = (0.52f * sin(a0 * rs[3] + rs[5]) + 0.32f * cos(a0 * rs[4] - rs[5]) + 0.16f * sin(a0 * rs[4] * 1.9f)) * 0.5f + 0.54f
                        val w1 = (0.52f * sin(a1 * rs[3] + rs[5]) + 0.32f * cos(a1 * rs[4] - rs[5]) + 0.16f * sin(a1 * rs[4] * 1.9f)) * 0.5f + 0.54f
                        val jag0 = if (ri == 2) abs(sin(a0 * 28f)) * 0.22f else 0f
                        val jag1 = if (ri == 2) abs(sin(a1 * 28f)) * 0.22f else 0f
                        val yTop0 = cy + sin((rs[1] + (w0 + jag0) * rs[2]).coerceIn(-0.04f, 0.40f)) * rr
                        val yTop1 = cy + sin((rs[1] + (w1 + jag1) * rs[2]).coerceIn(-0.04f, 0.40f)) * rr
                        val x0 = cx + cos(a0) * rr; val z0 = cz + sin(a0) * rr
                        val x1 = cx + cos(a1) * rr; val z1 = cz + sin(a1) * rr
                        pushLitVert(true, x0, baseY, z0, 0f, 1f, 0f, botCol)
                        pushLitVert(true, x1, baseY, z1, 0f, 1f, 0f, botCol)
                        pushLitVert(true, x1, yTop1, z1, 0f, 1f, 0f, topCol)
                        pushLitVert(true, x0, baseY, z0, 0f, 1f, 0f, botCol)
                        pushLitVert(true, x1, yTop1, z1, 0f, 1f, 0f, topCol)
                        pushLitVert(true, x0, yTop0, z0, 0f, 1f, 0f, topCol)
                    }
                }
            } else {
                val rr = 148f
                val baseY = cy + sin(-0.12f) * rr
                val topY = cy + sin(-0.01f) * rr
                val skirtTop = lerpRgb(horizonCol, Color.rgb((24 * dayMulGl).toInt().coerceIn(4, 48), (34 * dayMulGl).toInt().coerceIn(6, 58), (32 * dayMulGl).toInt().coerceIn(8, 52)), 0.35f)
                val skirtBot = Color.rgb((10 * dayMulGl).toInt().coerceIn(3, 28), (18 * dayMulGl).toInt().coerceIn(5, 36), (16 * dayMulGl).toInt().coerceIn(5, 34))
                for (s in 0 until ringSegs) {
                    val a0 = (s.toFloat() / ringSegs.toFloat()) * 2.0f * PI.toFloat()
                    val a1 = ((s + 1).toFloat() / ringSegs.toFloat()) * 2.0f * PI.toFloat()
                    val x0 = cx + cos(a0) * rr; val z0 = cz + sin(a0) * rr
                    val x1 = cx + cos(a1) * rr; val z1 = cz + sin(a1) * rr
                    pushLitVert(true, x0, baseY, z0, 0f, 1f, 0f, skirtBot)
                    pushLitVert(true, x1, baseY, z1, 0f, 1f, 0f, skirtBot)
                    pushLitVert(true, x1, topY, z1, 0f, 1f, 0f, skirtTop)
                    pushLitVert(true, x0, baseY, z0, 0f, 1f, 0f, skirtBot)
                    pushLitVert(true, x1, topY, z1, 0f, 1f, 0f, skirtTop)
                    pushLitVert(true, x0, topY, z0, 0f, 1f, 0f, skirtTop)
                }
            }
        }

        // 3D Volumetric Cloud Canopy Dome (World-anchored high above 18-22m perimeter trees!)
        val tSec = sim.solver.simTimeSec
        val cloudCov = max(sim.skyClouds.cloudCoverageFraction, overcast01)
        if (cloudCov > 0.10f || sim.skyClouds.cloudPresence) {
            val cloudAlpha = (108f + 98f * overcast01 + 42f * cloudCov).toInt().coerceIn(88, 224)
            val stormDark = (overcast01 * overcast01).coerceIn(0f, 1f)
            val dayLightScale = (0.28f + 0.72f * dayFrac) * (1.0f - 0.62f * nightDepth01)
            val fairCrownR = 234f + 16f * twilight
            val fairCrownG = 238f + 4f * twilight
            val fairCrownB = 244f - 8f * twilight
            val fairBellyR = 172f + 18f * twilight
            val fairBellyG = 184f + 4f * twilight
            val fairBellyB = 198f
            val stormBellyR = if (isSnowOvercast) 168f else 72f
            val stormBellyG = if (isSnowOvercast) 174f else 82f
            val stormBellyB = if (isSnowOvercast) 186f else 96f
            val stormCrownR = if (isSnowOvercast) 208f else 108f
            val stormCrownG = if (isSnowOvercast) 214f else 116f
            val stormCrownB = if (isSnowOvercast) 224f else 130f

            val puffBellyR = ((fairBellyR + (stormBellyR - fairBellyR) * stormDark) * dayLightScale).toInt().coerceIn(24, 228)
            val puffBellyG = ((fairBellyG + (stormBellyG - fairBellyG) * stormDark) * dayLightScale).toInt().coerceIn(28, 232)
            val puffBellyB = ((fairBellyB + (stormBellyB - fairBellyB) * stormDark) * dayLightScale).toInt().coerceIn(36, 238)
            val puffTopR = ((fairCrownR + (stormCrownR - fairCrownR) * stormDark) * dayLightScale).toInt().coerceIn(36, 246)
            val puffTopG = ((fairCrownG + (stormCrownG - fairCrownG) * stormDark) * dayLightScale).toInt().coerceIn(40, 246)
            val puffTopB = ((fairCrownB + (stormCrownB - fairCrownB) * stormDark) * dayLightScale).toInt().coerceIn(48, 250)
            val bellyCol = Color.argb(cloudAlpha, puffBellyR, puffBellyG, puffBellyB)
            val rimCol = Color.argb((cloudAlpha * 0.90f).toInt().coerceIn(68, 224), puffTopR, puffTopG, puffTopB)

            // World-anchored high-altitude cloud deck (30..46m, well above 18-22m perimeter trees!)
            val worldCx = sim.fieldRegistry.worldExtentX() * 0.5f
            val worldCz = sim.fieldRegistry.worldExtentZ() * 0.5f
            val worldBaseY = 30.0f
            val driftX = sim.skyClouds.worldCloudDriftX
            val driftZ = sim.skyClouds.worldCloudDriftZ

            // Clouds in OpenGL are now rendered by `glCloudDome` using the exact Software Gaussian-FBM cloud painter!
            // Keep skyDomeTransVertCount clean of crude faceted 3D ellipsoid puffs.
        }
        setMaterialPbr(0.0f, 0.82f, 0.0f, 0.90f)

        // Solar Corona Orb or Starry Night / Twilight Dome Points (attenuated behind overcast clouds)
        val clearVis = (1.0f - 0.88f * overcast01).coerceIn(0.05f, 1.0f)
        if (isDay && solar.sunDirY > -0.05f && clearVis > 0.14f) {
            val sx = cx + solar.sunDirX * (rDome * 0.88f)
            val sy = cy + solar.sunDirY * (rDome * 0.88f)
            val sz = cz + solar.sunDirZ * (rDome * 0.88f)
            pushPoint(sx, sy, sz, Color.argb((255 * clearVis).toInt(), 255, 248, 210), 16.0f)
            pushPoint(sx, sy, sz, Color.argb((145 * clearVis).toInt(), 255, 212, 130), 16.0f)
            if (twilight > 0.35f && solar.solarElevationDeg < 5.0f && clearVis > 0.30f) {
                val visScale = ((twilight - 0.35f) / 0.65f).coerceIn(0f, 1f) * clearVis
                for (i in 0 until 32) {
                    val h = (i * 2654435761L) and 0x7FFFFFFFL
                    val az = ((h and 0xFFFF) / 65535.0f) * 2.0f * PI.toFloat()
                    val el = 0.52f + (((h ushr 16) and 0x7FFF) / 32767.0f) * 0.85f
                    val starR = rDome * 0.90f
                    val tw = (135 * visScale * (0.6f + 0.4f * sin(tSec * 2.1f + i * 0.9f))).toInt().coerceIn(20, 145)
                    pushPoint(
                        cx + cos(el) * cos(az) * starR,
                        cy + sin(el) * starR,
                        cz + cos(el) * sin(az) * starR,
                        Color.argb(tw, 224, 238, 255),
                        2.3f,
                    )
                }
            }
        } else if (!isDay && clearVis > 0.20f) {
            // Lightweight 16-quad Milky Way galactic band + 4 visible Solar System planets (Venus, Jupiter, Mars, Saturn)
            val mwAlphaGl = (clearVis * 62f).toInt().coerceIn(10, 68)
            val mwColCore = Color.argb(mwAlphaGl, 212, 206, 224)
            val mwColEdge = Color.argb((mwAlphaGl * 0.25f).toInt(), 92, 128, 210)
            val mwR = rDome * 0.92f
            for (seg in 0 until 16) {
                val a0 = (seg / 16.0f) * 2.0f * PI.toFloat()
                val a1 = ((seg + 1) / 16.0f) * 2.0f * PI.toFloat()
                val el0 = (0.48f + 0.34f * sin(a0 - 0.72f)).coerceIn(0.14f, 1.32f)
                val el1 = (0.48f + 0.34f * sin(a1 - 0.72f)).coerceIn(0.14f, 1.32f)
                val bandHalfEl = 0.14f
                pushQuadAutoNormal(
                    false,
                    cx + cos(el0 - bandHalfEl) * cos(a0) * mwR, cy + sin(el0 - bandHalfEl) * mwR, cz + cos(el0 - bandHalfEl) * sin(a0) * mwR, mwColEdge,
                    cx + cos(el1 - bandHalfEl) * cos(a1) * mwR, cy + sin(el1 - bandHalfEl) * mwR, cz + cos(el1 - bandHalfEl) * sin(a1) * mwR, mwColEdge,
                    cx + cos(el1) * cos(a1) * mwR, cy + sin(el1) * mwR, cz + cos(el1) * sin(a1) * mwR, mwColCore,
                    cx + cos(el0) * cos(a0) * mwR, cy + sin(el0) * mwR, cz + cos(el0) * sin(a0) * mwR, mwColCore,
                )
                pushQuadAutoNormal(
                    false,
                    cx + cos(el0) * cos(a0) * mwR, cy + sin(el0) * mwR, cz + cos(el0) * sin(a0) * mwR, mwColCore,
                    cx + cos(el1) * cos(a1) * mwR, cy + sin(el1) * mwR, cz + cos(el1) * sin(a1) * mwR, mwColCore,
                    cx + cos(el1 + bandHalfEl) * cos(a1) * mwR, cy + sin(el1 + bandHalfEl) * mwR, cz + cos(el1 + bandHalfEl) * sin(a1) * mwR, mwColEdge,
                    cx + cos(el0 + bandHalfEl) * cos(a0) * mwR, cy + sin(el0 + bandHalfEl) * mwR, cz + cos(el0 + bandHalfEl) * sin(a0) * mwR, mwColEdge,
                )
            }
            val planetAz = floatArrayOf(2.32f, 0.94f, -0.62f, -1.96f)
            val planetEl = floatArrayOf(0.32f, 0.64f, 0.48f, 0.54f)
            val planetCols = intArrayOf(0xFFFFF8DC.toInt(), 0xFFFFE5B8.toInt(), 0xFFFFA578.toInt(), 0xFFF3DDA2.toInt())
            val planetSz = floatArrayOf(7.2f, 6.4f, 5.2f, 5.6f)
            for (p in 0 until 4) {
                val pA = (255f * clearVis).toInt().coerceIn(48, 255)
                val pCol = (planetCols[p] and 0x00FFFFFF) or (pA shl 24)
                val pr = rDome * 0.89f
                pushPoint(
                    cx + cos(planetEl[p]) * cos(planetAz[p]) * pr,
                    cy + sin(planetEl[p]) * pr,
                    cz + cos(planetEl[p]) * sin(planetAz[p]) * pr,
                    pCol,
                    planetSz[p],
                )
            }
            for (i in 0 until 72) {
                val h = (i * 2654435761L) and 0x7FFFFFFFL
                val az = ((h and 0xFFFF) / 65535.0f) * 2.0f * PI.toFloat()
                val el = 0.24f + (((h ushr 16) and 0x7FFF) / 32767.0f) * 1.10f
                val starR = rDome * 0.90f
                val tw = ((160 + (65f * (0.5f + 0.5f * sin(tSec * 2.4f + i * 0.9f))).toInt()) * clearVis).toInt()
                pushPoint(
                    cx + cos(el) * cos(az) * starR,
                    cy + sin(el) * starR,
                    cz + cos(el) * sin(az) * starR,
                    Color.argb(tw.coerceIn(18, 245), 220, 236, 255),
                    2.6f + (i % 3) * 0.9f,
                )
            }
        }
    }

    private fun drawLitBatch(
        arr: FloatArray,
        buf: FloatBuffer,
        startVert: Int,
        vertCount: Int,
        fogR: Float,
        fogG: Float,
        fogB: Float,
        isDay: Boolean,
        isSkyPass: Boolean,
    ) {
        if (vertCount <= 0) return
        val startFloat = startVert * LIT_FLOATS_PER_VERT
        val floatCount = vertCount * LIT_FLOATS_PER_VERT
        if (startVert < 0 || floatCount > arr.size - startFloat || floatCount > buf.capacity()) return
        buf.clear()
        buf.put(arr, startFloat, floatCount)
        buf.position(0)

        GLES20.glUseProgram(litProgram)
        val uVP = GLES20.glGetUniformLocation(litProgram, "uVPMatrix")
        val uSun = GLES20.glGetUniformLocation(litProgram, "uSunDir")
        val uSunCol = GLES20.glGetUniformLocation(litProgram, "uSunColor")
        val uSunGainLoc = GLES20.glGetUniformLocation(litProgram, "uSunGain")
        val uAmbGainLoc = GLES20.glGetUniformLocation(litProgram, "uAmbientGain")
        val uCandlePos = GLES20.glGetUniformLocation(litProgram, "uCandlePos")
        val uCandleOn = GLES20.glGetUniformLocation(litProgram, "uCandleOn")
        val uHearthPos = GLES20.glGetUniformLocation(litProgram, "uHearthPos")
        val uHearthOn = GLES20.glGetUniformLocation(litProgram, "uHearthOn")
        val uLanternPos = GLES20.glGetUniformLocation(litProgram, "uLanternPos")
        val uLanternGain = GLES20.glGetUniformLocation(litProgram, "uLanternGain")
        val uFfA = GLES20.glGetUniformLocation(litProgram, "uFireflyA")
        val uFfB = GLES20.glGetUniformLocation(litProgram, "uFireflyB")
        val uFfGain = GLES20.glGetUniformLocation(litProgram, "uFireflyGain")
        val uEye = GLES20.glGetUniformLocation(litProgram, "uEyePos")
        val uFog = GLES20.glGetUniformLocation(litProgram, "uFogColor")
        val uApplyFog = GLES20.glGetUniformLocation(litProgram, "uApplyFog")

        val solar = sim.solarTracker
        val sdx = if (isDay) solar.sunDirX else -solar.sunDirX * 0.4f
        val sdy = if (isDay) max(0.18f, solar.sunDirY) else 0.55f
        val sdz = if (isDay) solar.sunDirZ else -solar.sunDirZ * 0.4f

        val candle = sim.sanctuaryArtifacts.firstOrNull { it.id == "sanctuary_candle_lantern" }
        val cx = candle?.x ?: (sim.fieldRegistry.worldExtentX() * 0.24f)
        val cy = (candle?.y ?: 0.6f) + 0.55f
        val cz = candle?.z ?: (sim.fieldRegistry.worldExtentZ() * 0.76f)
        val archU = sim.sanctuaryArchitecture
        val hx = archU.centerX
        val hy = archU.baseGroundY + GroveSanctuaryArchitecture.FLOOR_RISE_M + 0.92f
        val hz = archU.centerZ

        val extX = sim.fieldRegistry.worldExtentX()
        val extZ = sim.fieldRegistry.worldExtentZ()
        val glowEmitters = sim.lightRegistry.emitters.filter { it.kind == GroveLightEmitterKind.BIOLUMINESCENT_GLOWCAP }
        val g0 = glowEmitters.getOrNull(0)
        val g1 = glowEmitters.getOrNull(1)
        val f1x = g0?.x ?: (extX * 0.19f)
        val f1z = g0?.z ?: (extZ * 0.35f)
        val f1y = (g0?.y ?: sim.fieldRegistry.terrainHeightAt(f1x, f1z)) + 0.16f
        val f2x = g1?.x ?: (extX * 0.35f)
        val f2z = g1?.z ?: (extZ * 0.69f)
        val f2y = (g1?.y ?: sim.fieldRegistry.terrainHeightAt(f2x, f2z)) + 0.16f

        val ambExposure = sim.skyClouds.evaluateAmbientExposureScale(solar)
        val sunBeamGain = sim.skyClouds.evaluateDirectSolarBeamScale(solar)

        GLES20.glUniformMatrix4fv(uVP, 1, false, vpMatrix, 0)
        GLES20.glUniform3f(uSun, sdx, sdy, sdz)
        if (isSkyPass) {
            GLES20.glUniform3f(uSunCol, 1.0f, 1.0f, 1.0f)
            GLES20.glUniform1f(uSunGainLoc, 0.52f)
            GLES20.glUniform1f(uAmbGainLoc, 1.08f)
            GLES20.glUniform1f(uCandleOn, 0.0f)
            GLES20.glUniform1f(uHearthOn, 0.0f)
            GLES20.glUniform1f(uLanternGain, 0.0f)
            GLES20.glUniform1f(uFfGain, 0.0f)
            GLES20.glUniform1f(uApplyFog, 0.0f)
        } else {
            if (isDay) {
                GLES20.glUniform3f(uSunCol, 1.0f, 0.97f, 0.92f)
                GLES20.glUniform1f(uSunGainLoc, sunBeamGain)
            } else {
                val lunarScale = (0.11f * (1.0f - 0.65f * sim.skyClouds.effectivePrecipitationOvercast01())).coerceIn(0.03f, 0.13f)
                GLES20.glUniform3f(uSunCol, 0.56f, 0.68f, 0.94f)
                GLES20.glUniform1f(uSunGainLoc, lunarScale)
            }
            GLES20.glUniform1f(uAmbGainLoc, ambExposure)
            GLES20.glUniform1f(uCandleOn, if (sim.effectiveCandleLanternLit) 1.0f else 0.0f)
            GLES20.glUniform1f(uHearthOn, if (sim.effectiveHearthBrazierLit) 1.0f else 0.0f)
            val lGain = if (StewardLanternLighting.lanternEnabled) {
                if (isDay) 0.72f * StewardLanternLighting.flickerGain else 1.48f * StewardLanternLighting.flickerGain
            } else 0.0f
            GLES20.glUniform1f(uLanternGain, lGain)
            GLES20.glUniform1f(uFfGain, if (!isDay) 0.78f else 0.0f)
            GLES20.glUniform1f(uApplyFog, 1.0f)
        }
        GLES20.glUniform3f(uCandlePos, cx, cy, cz)
        GLES20.glUniform3f(uHearthPos, hx, hy, hz)
        GLES20.glUniform3f(uLanternPos, StewardLanternLighting.worldX, StewardLanternLighting.worldY, StewardLanternLighting.worldZ)
        GLES20.glUniform3f(uFfA, f1x, f1y, f1z)
        GLES20.glUniform3f(uFfB, f2x, f2y, f2z)
        val uWispPosLoc = GLES20.glGetUniformLocation(litProgram, "uWispPos")
        val uWispColLoc = GLES20.glGetUniformLocation(litProgram, "uWispColor")
        val uWispGainLoc = GLES20.glGetUniformLocation(litProgram, "uWispGain")
        if (uWispPosLoc >= 0 && uWispColLoc >= 0 && uWispGainLoc >= 0) {
            val stX = sim.steward.x
            val stZ = sim.steward.z
            // Zero-allocation top-4 nearest wisp selection (replaces per-batch entities.sortedBy allocation)
            for (k in 0 until 4) {
                nearestWispIdx[k] = -1
                nearestWispD2[k] = Float.MAX_VALUE
            }
            val ents = sim.entities
            for (ei in ents.indices) {
                val e = ents[ei]
                val dx = e.x - stX
                val dz = e.z - stZ
                val d2 = dx * dx + dz * dz
                if (d2 < nearestWispD2[3]) {
                    var ins = 3
                    while (ins > 0 && d2 < nearestWispD2[ins - 1]) {
                        nearestWispD2[ins] = nearestWispD2[ins - 1]
                        nearestWispIdx[ins] = nearestWispIdx[ins - 1]
                        ins--
                    }
                    nearestWispD2[ins] = d2
                    nearestWispIdx[ins] = ei
                }
            }
            for (wi in 0 until 4) {
                val eIdx = nearestWispIdx[wi]
                val w = if (eIdx in ents.indices) ents[eIdx] else null
                if (w != null) {
                    wispPosArr[wi * 3] = w.x
                    wispPosArr[wi * 3 + 1] = w.renderY
                    wispPosArr[wi * 3 + 2] = w.z
                    val rgb = w.accentArgb and 0x00FFFFFF
                    wispColArr[wi * 3] = min(1.0f, (((rgb ushr 16) and 0xFF) / 255.0f) * 0.78f + 0.26f)
                    wispColArr[wi * 3 + 1] = min(1.0f, (((rgb ushr 8) and 0xFF) / 255.0f) * 0.78f + 0.26f)
                    wispColArr[wi * 3 + 2] = min(1.0f, ((rgb and 0xFF) / 255.0f) * 0.78f + 0.26f)
                } else {
                    wispPosArr[wi * 3] = -999f; wispPosArr[wi * 3 + 1] = -999f; wispPosArr[wi * 3 + 2] = -999f
                    wispColArr[wi * 3] = 0f; wispColArr[wi * 3 + 1] = 0f; wispColArr[wi * 3 + 2] = 0f
                }
            }
            GLES20.glUniform3fv(uWispPosLoc, 4, wispPosArr, 0)
            GLES20.glUniform3fv(uWispColLoc, 4, wispColArr, 0)
            val wispGain = when {
                isSkyPass -> 0.0f
                cinematicForestEnabled -> if (isDay) 0.95f else 1.75f
                else -> if (isDay) 0.65f else 1.42f
            }
            GLES20.glUniform1f(uWispGainLoc, wispGain)
        }
        GLES20.glUniform3f(uEye, eyeX, eyeY, eyeZ)
        val mistActiveNow = (cinematicForestEnabled || sim.fogEngine.cinematicMistEnabled) && !isSkyPass
        if (mistActiveNow) {
            val mistR = if (isDay) (fogR * 0.48f + 0.36f).coerceIn(0.32f, 0.84f) else (fogR * 0.50f + 0.10f).coerceIn(0.10f, 0.36f)
            val mistG = if (isDay) (fogG * 0.48f + 0.44f).coerceIn(0.40f, 0.90f) else (fogG * 0.50f + 0.22f).coerceIn(0.18f, 0.48f)
            val mistB = if (isDay) (fogB * 0.48f + 0.48f).coerceIn(0.46f, 0.94f) else (fogB * 0.50f + 0.28f).coerceIn(0.24f, 0.56f)
            GLES20.glUniform3f(uFog, mistR, mistG, mistB)
        } else {
            GLES20.glUniform3f(uFog, fogR, fogG, fogB)
        }
        val uFogDensLoc = GLES20.glGetUniformLocation(litProgram, "uFogDensity")
        val uMistBoostLoc = GLES20.glGetUniformLocation(litProgram, "uMistBoost")
        val uGroundWetLoc = GLES20.glGetUniformLocation(litProgram, "uGroundWetness")
        val uAirDensLoc = GLES20.glGetUniformLocation(litProgram, "uAirDensityScale")
        val uTimeLoc = GLES20.glGetUniformLocation(litProgram, "uTimeSec")
        if (uFogDensLoc >= 0) {
            val physicalFog = (0.016f + 0.024f * sim.fogEngine.fogDensityNorm).coerceIn(0.012f, 0.055f)
            val visualFog = if (mistActiveNow) {
                (physicalFog * 2.85f).coerceIn(0.068f, 0.145f)
            } else {
                physicalFog
            }
            GLES20.glUniform1f(uFogDensLoc, visualFog)
        }
        if (uMistBoostLoc >= 0) {
            GLES20.glUniform1f(uMistBoostLoc, if (mistActiveNow) 1.0f else 0.0f)
        }
        if (uGroundWetLoc >= 0) {
            val isSnowNow = sim.skyClouds.isWinterSnowActive()
            val wet01 = if (isSkyPass) 0f else max(
                if (sim.skyClouds.isPrecipitating && !isSnowNow) 0.86f else 0f,
                if (mistActiveNow) 0.54f else 0f,
            )
            GLES20.glUniform1f(uGroundWetLoc, wet01)
        }
        if (uAirDensLoc >= 0) GLES20.glUniform1f(uAirDensLoc, (sim.volumetricCycle.meanAirDensityKgM3 / 1.204f).coerceIn(0.85f, 2.2f))
        if (uTimeLoc >= 0) GLES20.glUniform1f(uTimeLoc, sim.solver.simTimeSec)

        // Bind hardware mipmapped trilinear + anisotropic PBR textures to units 0..4 (zero per-call array allocs)
        texBindScratch[0] = texGroundAlbedo
        texBindScratch[1] = texGroundNorm
        texBindScratch[2] = texBarkAlbedo
        texBindScratch[3] = texBarkNorm
        texBindScratch[4] = texStoneFoliageAlbedo
        for (u in 0 until 5) {
            val tid = texBindScratch[u]
            if (tid != 0) {
                GLES20.glActiveTexture(GLES20.GL_TEXTURE0 + u)
                GLES20.glBindTexture(GLES20.GL_TEXTURE_2D, tid)
                val sLoc = GLES20.glGetUniformLocation(litProgram, texSamplerNames[u])
                if (sLoc >= 0) GLES20.glUniform1i(sLoc, u)
            }
        }
        GLES20.glActiveTexture(GLES20.GL_TEXTURE0)

        val strideBytes = LIT_FLOATS_PER_VERT * 4
        val aPos = GLES20.glGetAttribLocation(litProgram, "aPos")
        val aNorm = GLES20.glGetAttribLocation(litProgram, "aNormal")
        val aCol = GLES20.glGetAttribLocation(litProgram, "aColor")
        val aMat = GLES20.glGetAttribLocation(litProgram, "aMat")
        if (aPos < 0 || aNorm < 0 || aCol < 0) return

        buf.position(0)
        GLES20.glEnableVertexAttribArray(aPos)
        GLES20.glVertexAttribPointer(aPos, 3, GLES20.GL_FLOAT, false, strideBytes, buf)

        buf.position(3)
        GLES20.glEnableVertexAttribArray(aNorm)
        GLES20.glVertexAttribPointer(aNorm, 3, GLES20.GL_FLOAT, false, strideBytes, buf)

        buf.position(6)
        GLES20.glEnableVertexAttribArray(aCol)
        GLES20.glVertexAttribPointer(aCol, 4, GLES20.GL_FLOAT, false, strideBytes, buf)

        if (aMat >= 0) {
            buf.position(10)
            GLES20.glEnableVertexAttribArray(aMat)
            GLES20.glVertexAttribPointer(aMat, 4, GLES20.GL_FLOAT, false, strideBytes, buf)
        }

        GLES20.glDrawArrays(GLES20.GL_TRIANGLES, 0, vertCount)

        GLES20.glDisableVertexAttribArray(aPos)
        GLES20.glDisableVertexAttribArray(aNorm)
        GLES20.glDisableVertexAttribArray(aCol)
        if (aMat >= 0) GLES20.glDisableVertexAttribArray(aMat)
    }

    private fun drawPointBatch(arr: FloatArray, buf: FloatBuffer, count: Int) {
        if (count <= 0) return
        buf.clear()
        buf.put(arr, 0, count * PT_FLOATS_PER_VERT)
        buf.position(0)

        GLES20.glUseProgram(ptProgram)
        val uVP = GLES20.glGetUniformLocation(ptProgram, "uVPMatrix")
        GLES20.glUniformMatrix4fv(uVP, 1, false, vpMatrix, 0)

        val strideBytes = PT_FLOATS_PER_VERT * 4
        val aPos = GLES20.glGetAttribLocation(ptProgram, "aPos")
        val aCol = GLES20.glGetAttribLocation(ptProgram, "aColor")
        val aSize = GLES20.glGetAttribLocation(ptProgram, "aPointSize")
        if (aPos < 0 || aCol < 0 || aSize < 0) return

        buf.position(0)
        GLES20.glEnableVertexAttribArray(aPos)
        GLES20.glVertexAttribPointer(aPos, 3, GLES20.GL_FLOAT, false, strideBytes, buf)

        buf.position(3)
        GLES20.glEnableVertexAttribArray(aCol)
        GLES20.glVertexAttribPointer(aCol, 4, GLES20.GL_FLOAT, false, strideBytes, buf)

        buf.position(7)
        GLES20.glEnableVertexAttribArray(aSize)
        GLES20.glVertexAttribPointer(aSize, 1, GLES20.GL_FLOAT, false, strideBytes, buf)

        GLES20.glDrawArrays(GLES20.GL_POINTS, 0, count)

        GLES20.glDisableVertexAttribArray(aPos)
        GLES20.glDisableVertexAttribArray(aCol)
        GLES20.glDisableVertexAttribArray(aSize)
    }

    private fun pushPoint(x: Float, y: Float, z: Float, argb: Int, sizePx: Float) {
        if (ptVertCount >= MAX_PT_VERTS) return
        val o = ptVertCount * PT_FLOATS_PER_VERT
        ptData[o] = x
        ptData[o + 1] = y
        ptData[o + 2] = z
        ptData[o + 3] = ((argb ushr 16) and 0xFF) / 255.0f
        ptData[o + 4] = ((argb ushr 8) and 0xFF) / 255.0f
        ptData[o + 5] = (argb and 0xFF) / 255.0f
        ptData[o + 6] = ((argb ushr 24) and 0xFF) / 255.0f
        ptData[o + 7] = sizePx
        ptVertCount++
    }

    private fun pushLitVert(
        opaque: Boolean,
        x: Float, y: Float, z: Float,
        nx: Float, ny: Float, nz: Float,
        argb: Int,
    ) {
        if (!x.isFinite() || !y.isFinite() || !z.isFinite()) return
        val targetArr: FloatArray = (if (opaque) opaqueData else transData) ?: return
        val idx: Int = if (opaque) {
            if (opaqueVertCount >= EXPANDED_LIT_VERTS) return
            opaqueVertCount++
        } else {
            if (transVertCount >= MAX_TRANS_VERTS) return
            transVertCount++
        }
        val o = idx * LIT_FLOATS_PER_VERT
        targetArr[o] = x
        targetArr[o + 1] = y
        targetArr[o + 2] = z
        targetArr[o + 3] = nx
        targetArr[o + 4] = ny
        targetArr[o + 5] = nz
        targetArr[o + 6] = ((argb ushr 16) and 0xFF) / 255.0f
        targetArr[o + 7] = ((argb ushr 8) and 0xFF) / 255.0f
        targetArr[o + 8] = (argb and 0xFF) / 255.0f
        targetArr[o + 9] = if (opaque) 1.0f else ((argb ushr 24) and 0xFF) / 255.0f
        targetArr[o + 10] = curMatId
        targetArr[o + 11] = curRoughness
        targetArr[o + 12] = curEmissive
        targetArr[o + 13] = curNormalStrength
    }

    private fun pushSmoothCc0TriangleGl(vBuf: FloatArray, cBuf: IntArray) {
        pushLitVert(true, vBuf[0], vBuf[1], vBuf[2], vBuf[3], vBuf[4], vBuf[5], cBuf[0])
        pushLitVert(true, vBuf[6], vBuf[7], vBuf[8], vBuf[9], vBuf[10], vBuf[11], cBuf[1])
        pushLitVert(true, vBuf[12], vBuf[13], vBuf[14], vBuf[15], vBuf[16], vBuf[17], cBuf[2])
    }

    private fun pushTriAutoNormal(
        opaque: Boolean,
        ax: Float, ay: Float, az: Float, ca: Int,
        bx: Float, by: Float, bz: Float, cb: Int,
        cx: Float, cy: Float, cz: Float, cc: Int,
    ) {
        val ux = bx - ax; val uy = by - ay; val uz = bz - az
        val vx = cx - ax; val vy = cy - ay; val vz = cz - az
        var nx = uy * vz - uz * vy
        var ny = uz * vx - ux * vz
        var nz = ux * vy - uy * vx
        val len = sqrt(nx * nx + ny * ny + nz * nz).coerceAtLeast(1.0e-5f)
        nx /= len; ny /= len; nz /= len
        pushLitVert(opaque, ax, ay, az, nx, ny, nz, ca)
        pushLitVert(opaque, bx, by, bz, nx, ny, nz, cb)
        pushLitVert(opaque, cx, cy, cz, nx, ny, nz, cc)
    }

    private fun pushTriOutwardFromGl(
        opaque: Boolean,
        refCx: Float, refCy: Float, refCz: Float,
        ax: Float, ay: Float, az: Float,
        bx: Float, by: Float, bz: Float,
        cx: Float, cy: Float, cz: Float,
        argb: Int,
    ) {
        val ux = bx - ax; val uy = by - ay; val uz = bz - az
        val vx = cx - ax; val vy = cy - ay; val vz = cz - az
        var nx = uy * vz - uz * vy
        var ny = uz * vx - ux * vz
        var nz = ux * vy - uy * vx
        val len = sqrt(nx * nx + ny * ny + nz * nz).coerceAtLeast(1.0e-5f)
        nx /= len; ny /= len; nz /= len
        val mx = (ax + bx + cx) * 0.3333333f - refCx
        val my = (ay + by + cy) * 0.3333333f - refCy
        val mz = (az + bz + cz) * 0.3333333f - refCz
        if (nx * mx + ny * my + nz * mz < 0f) {
            nx = -nx; ny = -ny; nz = -nz
        }
        pushLitVert(opaque, ax, ay, az, nx, ny, nz, argb)
        pushLitVert(opaque, bx, by, bz, nx, ny, nz, argb)
        pushLitVert(opaque, cx, cy, cz, nx, ny, nz, argb)
    }

    private fun pushQuadUpwardGl(
        opaque: Boolean,
        ax: Float, ay: Float, az: Float, ca: Int,
        bx: Float, by: Float, bz: Float, cb: Int,
        cx: Float, cy: Float, cz: Float, cc: Int,
        dx: Float, dy: Float, dz: Float, cd: Int,
    ) {
        val ux = bx - ax; val uy = by - ay; val uz = bz - az
        val vx = cx - ax; val vy = cy - ay; val vz = cz - az
        var nx = uy * vz - uz * vy
        var ny = uz * vx - ux * vz
        var nz = ux * vy - uy * vx
        val len = sqrt(nx * nx + ny * ny + nz * nz).coerceAtLeast(1.0e-5f)
        nx /= len; ny /= len; nz /= len
        if (ny < 0f) {
            nx = -nx; ny = -ny; nz = -nz
        }
        pushLitVert(opaque, ax, ay, az, nx, ny, nz, ca)
        pushLitVert(opaque, bx, by, bz, nx, ny, nz, cb)
        pushLitVert(opaque, cx, cy, cz, nx, ny, nz, cc)
        pushLitVert(opaque, ax, ay, az, nx, ny, nz, ca)
        pushLitVert(opaque, cx, cy, cz, nx, ny, nz, cc)
        pushLitVert(opaque, dx, dy, dz, nx, ny, nz, cd)
    }

    private fun pushTriUpwardGl(
        opaque: Boolean,
        ax: Float, ay: Float, az: Float, ca: Int,
        bx: Float, by: Float, bz: Float, cb: Int,
        cx: Float, cy: Float, cz: Float, cc: Int,
    ) {
        val ux = bx - ax; val uy = by - ay; val uz = bz - az
        val vx = cx - ax; val vy = cy - ay; val vz = cz - az
        var nx = uy * vz - uz * vy
        var ny = uz * vx - ux * vz
        var nz = ux * vy - uy * vx
        val len = sqrt(nx * nx + ny * ny + nz * nz).coerceAtLeast(1.0e-5f)
        nx /= len; ny /= len; nz /= len
        if (ny < 0f) {
            nx = -nx; ny = -ny; nz = -nz
        }
        pushLitVert(opaque, ax, ay, az, nx, ny, nz, ca)
        pushLitVert(opaque, bx, by, bz, nx, ny, nz, cb)
        pushLitVert(opaque, cx, cy, cz, nx, ny, nz, cc)
    }

    private fun pushTessellatedCell4TriGl(
        opaque: Boolean,
        x0: Float, y00: Float, z0: Float, c00: Int,
        x0b: Float, y01: Float, z1: Float, c01: Int,
        x1: Float, y11: Float, z1b: Float, c11: Int,
        x1b: Float, y10: Float, z0b: Float, c10: Int,
        xm: Float, ym: Float, zm: Float, cm: Int,
    ) {
        pushTriUpwardGl(opaque, x0, y00, z0, c00, x0b, y01, z1, c01, xm, ym, zm, cm)
        pushTriUpwardGl(opaque, x0b, y01, z1, c01, x1, y11, z1b, c11, xm, ym, zm, cm)
        pushTriUpwardGl(opaque, x1, y11, z1b, c11, x1b, y10, z0b, c10, xm, ym, zm, cm)
        pushTriUpwardGl(opaque, x1b, y10, z0b, c10, x0, y00, z0, c00, xm, ym, zm, cm)
    }

    private fun pushRegularPrismVerticalGl(
        opaque: Boolean,
        cx: Float, y0: Float, y1: Float, cz: Float,
        r0: Float, r1: Float,
        sides: Int,
        col: Int,
        capTop: Boolean = true,
    ) {
        val nS = sides.coerceIn(4, 16)
        var prevC = 1f
        var prevS = 0f
        for (s in 1..nS) {
            val ang = (s.toFloat() / nS.toFloat()) * 2.0f * PI.toFloat()
            val curC = cos(ang)
            val curS = sin(ang)
            val ax = cx + prevC * r0; val az = cz + prevS * r0
            val bx = cx + curC * r0; val bz = cz + curS * r0
            val cx1 = cx + curC * r1; val cz1 = cz + curS * r1
            val dx1 = cx + prevC * r1; val dz1 = cz + prevS * r1
            val nx = 0.5f * (prevC + curC)
            val nz = 0.5f * (prevS + curS)
            val nLen = hypot(nx, nz).coerceAtLeast(1e-4f)
            val unx = nx / nLen; val unz = nz / nLen
            pushLitVert(opaque, ax, y0, az, unx, 0.08f, unz, col)
            pushLitVert(opaque, bx, y0, bz, unx, 0.08f, unz, col)
            pushLitVert(opaque, cx1, y1, cz1, unx, 0.08f, unz, col)
            pushLitVert(opaque, ax, y0, az, unx, 0.08f, unz, col)
            pushLitVert(opaque, cx1, y1, cz1, unx, 0.08f, unz, col)
            pushLitVert(opaque, dx1, y1, dz1, unx, 0.08f, unz, col)
            if (capTop) {
                pushLitVert(opaque, cx, y1, cz, 0f, 1f, 0f, col)
                pushLitVert(opaque, dx1, y1, dz1, 0f, 1f, 0f, col)
                pushLitVert(opaque, cx1, y1, cz1, 0f, 1f, 0f, col)
            }
            prevC = curC; prevS = curS
        }
    }

    private fun build3dFaunaCraniumEyesAndSpeciesAccentsGl(ag: AnimalStructuralGraph) {
        val spId = ag.species.speciesId.lowercase(java.util.Locale.US)
        val bones = ag.bones
        val nb = bones.size
        when {
            spId.contains("ardea") || spId.contains("corvus") || spId.contains("geococcyx") -> {
                val isHeron = spId.contains("ardea")
                val isRoadrunner = spId.contains("geococcyx")
                val headIdx = if (isHeron || isRoadrunner) 3 else 2
                if (headIdx >= nb) return
                val b = bones[headIdx]
                val hdx = b.endX - b.startX; val hdy = b.endY - b.startY; val hdz = b.endZ - b.startZ
                val hL = sqrt(hdx * hdx + hdy * hdy + hdz * hdz).coerceAtLeast(0.03f)
                val fx = hdx / hL; val fy = hdy / hL; val fz = hdz / hL
                val xzL = sqrt(fx * fx + fz * fz).coerceAtLeast(0.03f)
                val rx = -fz / xzL; val rz = fx / xzL
                val eyeBaseX = b.startX * 0.42f + b.endX * 0.58f
                val eyeBaseY = b.startY * 0.42f + b.endY * 0.58f + (if (isHeron) 0.015f else 0.012f)
                val eyeBaseZ = b.startZ * 0.42f + b.endZ * 0.58f
                val halfSep = if (isHeron) 0.026f else if (isRoadrunner) 0.020f else 0.022f
                val eyeR = if (isHeron) 0.011f else if (isRoadrunner) 0.0085f else 0.009f
                for (sE in intArrayOf(-1, 1)) {
                    val ex = eyeBaseX + rx * sE * halfSep
                    val ez = eyeBaseZ + rz * sE * halfSep
                    pushEllipsoid3DGl(true, ex, eyeBaseY, ez, eyeR, eyeR, eyeR, 0xFF14181E.toInt(), 5, 2)
                    pushEllipsoid3DGl(true, ex + fx * eyeR * 0.55f, eyeBaseY + eyeR * 0.40f, ez + fz * eyeR * 0.55f, eyeR * 0.36f, eyeR * 0.36f, eyeR * 0.36f, 0xFFF8FAFC.toInt(), 4, 2)
                    if (isRoadrunner) {
                        pushEllipsoid3DGl(true, ex - fx * 0.016f, eyeBaseY, ez - fz * 0.016f, 0.007f, 0.005f, 0.007f, 0xFF2563EB.toInt(), 4, 2)
                        pushEllipsoid3DGl(true, ex - fx * 0.028f, eyeBaseY, ez - fz * 0.028f, 0.006f, 0.004f, 0.006f, 0xFFF97316.toInt(), 4, 2)
                    }
                }
                val beakLen = if (isHeron) 0.145f else if (isRoadrunner) 0.105f else 0.072f
                pushTaperedPrism3D(
                    true,
                    b.endX, b.endY, b.endZ,
                    b.endX + fx * beakLen, b.endY + fy * beakLen - (if (isRoadrunner) 0.024f else 0.008f), b.endZ + fz * beakLen,
                    if (isHeron) 0.018f else if (isRoadrunner) 0.015f else 0.020f,
                    0.003f,
                    if (isHeron) 0xFFDAA834.toInt() else if (isRoadrunner) 0xFF3E342C.toInt() else 0xFF1A1E24.toInt(),
                )
                if (isRoadrunner) {
                    pushTaperedPrism3D(true, b.startX, b.startY + 0.022f, b.startZ, b.startX - fx * 0.068f, b.startY + 0.065f, b.startZ - fz * 0.068f, 0.014f, 0.003f, 0xFF2B2118.toInt())
                    if (nb > 1) {
                        val tb = bones[1]
                        pushTaperedPrism3D(true, tb.startX, tb.startY, tb.startZ, tb.endX - fx * 0.24f, tb.endY + 0.09f, tb.endZ - fz * 0.24f, 0.024f, 0.010f, 0xFF5D4037.toInt())
                        pushEllipsoid3DGl(true, tb.endX - fx * 0.24f, tb.endY + 0.09f, tb.endZ - fz * 0.24f, 0.015f, 0.008f, 0.015f, 0xFFF5F5F4.toInt(), 4, 2)
                    }
                } else if (isHeron) {
                    for (sPl in intArrayOf(-1, 1)) {
                        val px0 = b.startX + rx * sPl * 0.016f
                        val pz0 = b.startZ + rz * sPl * 0.016f
                        pushTaperedPrism3D(true, px0, b.startY + 0.02f, pz0, px0 - fx * 0.12f, b.startY + 0.006f, pz0 - fz * 0.12f, 0.010f, 0.003f, 0xFF161C24.toInt())
                    }
                }
            }
            spId.contains("actinemys") -> {
                if (nb < 3) return
                val b = bones[2]
                val hdx = b.endX - b.startX; val hdz = b.endZ - b.startZ
                val hL = sqrt(hdx * hdx + hdz * hdz).coerceAtLeast(0.02f)
                val fx = hdx / hL; val fz = hdz / hL
                val rx = -fz; val rz = fx
                for (sE in intArrayOf(-1, 1)) {
                    val ex = b.endX * 0.6f + b.startX * 0.4f + rx * sE * 0.016f
                    val ez = b.endZ * 0.6f + b.startZ * 0.4f + rz * sE * 0.016f
                    pushEllipsoid3DGl(true, ex, b.endY + 0.010f, ez, 0.0075f, 0.0075f, 0.0075f, 0xFF141818.toInt(), 4, 2)
                }
            }
            nb >= 5 -> {
                val bHead = bones[4]
                val hdx = bHead.endX - bHead.startX; val hdz = bHead.endZ - bHead.startZ
                val hL = sqrt(hdx * hdx + hdz * hdz).coerceAtLeast(0.03f)
                val fx = hdx / hL; val fz = hdz / hL
                val rx = -fz; val rz = fx
                val isDeer = spId.contains("odocoileus")
                val isFox = spId.contains("vulpes")
                val isBunny = spId.contains("sylvilagus")
                val headScale = if (isDeer) 1.0f else if (isFox) 0.72f else 0.56f
                val eyeSep = 0.044f * headScale
                val eyeR = 0.016f * headScale
                val eyeCx = bHead.startX * 0.55f + bHead.endX * 0.45f
                val eyeCy = bHead.startY * 0.62f + bHead.endY * 0.38f + 0.018f * headScale
                val eyeCz = bHead.startZ * 0.55f + bHead.endZ * 0.45f
                for (sE in intArrayOf(-1, 1)) {
                    val ex = eyeCx + rx * sE * eyeSep
                    val ez = eyeCz + rz * sE * eyeSep
                    pushEllipsoid3DGl(true, ex, eyeCy, ez, eyeR, eyeR, eyeR, if (isFox) 0xFFE6A12E.toInt() else 0xFF1A1410.toInt(), 5, 2)
                    pushEllipsoid3DGl(true, ex + fx * eyeR * 0.52f, eyeCy + eyeR * 0.36f, ez + fz * eyeR * 0.52f, eyeR * 0.36f, eyeR * 0.36f, eyeR * 0.36f, 0xFFF8FAFC.toInt(), 4, 2)
                }
                val noseCol = if (isBunny) 0xFFE5989B.toInt() else 0xFF1E1916.toInt()
                val noseR = 0.018f * headScale
                pushEllipsoid3DGl(true, bHead.endX, bHead.endY, bHead.endZ, noseR, noseR * 0.84f, noseR, noseCol, 4, 2)
                if (isDeer && nb >= 17) {
                    // Seamless 3D joint-bridging anatomical muscle sleeves & joint-fillet ellipsoids (zero disjointed leg gaps in OpenGL!)
                    val coatBase = (ag.species.primaryCoatArgb and 0x00FFFFFF) or (0xFF shl 24)
                    val legDark = 0xFF4A3728.toInt()
                    val hoofDark = 0xFF1F1A17.toInt()
                    val whitePatch = 0xFFF4EDE2.toInt()
                    for (L in 0 until 4) {
                        val bU = bones[5 + L * 3]
                        val bM = bones[6 + L * 3]
                        val bF = bones[7 + L * 3]
                        val pB = bones[bU.parentBoneId.coerceIn(0, nb - 1)]
                        val pAnchX = if (L >= 2) pB.startX else pB.endX
                        val pAnchY = if (L >= 2) pB.startY else pB.endY
                        val pAnchZ = if (L >= 2) pB.startZ else pB.endZ
                        // Enforce exact continuous joint chain (no visual gap between upper->mid->lower leg segments!)
                        val kneeX = bU.endX; val kneeY = bU.endY; val kneeZ = bU.endZ
                        val hockX = bM.endX; val hockY = bM.endY; val hockZ = bM.endZ
                        // Fused shoulder/haunch bridge from axial spine straight into upper femur/humerus socket
                        pushTaperedPrism3D(true, pAnchX, pAnchY - 0.02f, pAnchZ, bU.startX, bU.startY, bU.startZ, 0.098f, 0.075f, coatBase)
                        pushEllipsoid3DGl(true, bU.startX, bU.startY, bU.startZ, 0.080f, 0.082f, 0.080f, coatBase, 6, 3)
                        // Continuous stylopod -> stifle/elbow -> zeugopod -> hock/carpus -> cannon -> cloven hoof
                        pushTaperedPrism3D(true, bU.startX, bU.startY, bU.startZ, kneeX, kneeY, kneeZ, 0.070f, 0.050f, coatBase)
                        pushEllipsoid3DGl(true, kneeX, kneeY, kneeZ, 0.054f, 0.054f, 0.054f, coatBase, 6, 3)
                        pushTaperedPrism3D(true, kneeX, kneeY, kneeZ, hockX, hockY, hockZ, 0.048f, 0.034f, coatBase)
                        pushEllipsoid3DGl(true, hockX, hockY, hockZ, 0.038f, 0.038f, 0.038f, legDark, 6, 3)
                        pushTaperedPrism3D(true, hockX, hockY, hockZ, bF.endX, bF.endY, bF.endZ, 0.032f, 0.022f, legDark)
                        pushEllipsoid3DGl(true, bF.endX, bF.endY + 0.016f, bF.endZ, 0.028f, 0.020f, 0.032f, hoofDark, 5, 2)
                    }
                    // Deer white rump patch & tail underside + cupped inner-pink ears + adult buck branching antlers
                    val bPelv = bones[0]
                    pushEllipsoid3DGl(true, bPelv.startX - fx * 0.06f, bPelv.startY + 0.02f, bPelv.startZ - fz * 0.06f, 0.092f, 0.115f, 0.092f, whitePatch, 5, 2)
                    for (sEar in intArrayOf(-1, 1)) {
                        val ear0x = bHead.startX + rx * sEar * 0.046f
                        val ear0z = bHead.startZ + rz * sEar * 0.046f
                        pushTaperedPrism3D(true, ear0x, bHead.startY + 0.045f, ear0z, ear0x + rx * sEar * 0.088f - fx * 0.03f, bHead.startY + 0.155f, ear0z + rz * sEar * 0.088f - fz * 0.03f, 0.028f, 0.010f, coatBase)
                        pushTaperedPrism3D(true, ear0x + fx * 0.012f, bHead.startY + 0.055f, ear0z + fz * 0.012f, ear0x + rx * sEar * 0.072f, bHead.startY + 0.138f, ear0z + rz * sEar * 0.072f, 0.016f, 0.006f, 0xFFE8B4B8.toInt())
                    }
                    val showBuckAntlers = ag.displayName.contains("Buck", ignoreCase = true) ||
                        ag.displayName.contains("Stag", ignoreCase = true) ||
                        (ag.maturityAge >= 0.98f && !ag.displayName.contains("Doe", ignoreCase = true) && !ag.displayName.contains("Fawn", ignoreCase = true))
                    if (showBuckAntlers) {
                        val antCol = 0xFFD9C7A3.toInt()
                        for (sA in intArrayOf(-1, 1)) {
                            val ax0 = bHead.startX + rx * sA * 0.034f; val ay0 = bHead.startY + 0.052f; val az0 = bHead.startZ + rz * sA * 0.034f
                            val ax1 = ax0 + rx * sA * 0.10f - fx * 0.04f; val ay1 = ay0 + 0.16f; val az1 = az0 + rz * sA * 0.10f - fz * 0.04f
                            val ax2 = ax1 + rx * sA * 0.08f + fx * 0.09f; val ay2 = ay1 + 0.14f; val az2 = az1 + rz * sA * 0.08f + fz * 0.09f
                            pushTaperedPrism3D(true, ax0, ay0, az0, ax1, ay1, az1, 0.016f, 0.012f, antCol)
                            pushTaperedPrism3D(true, ax1, ay1, az1, ax2, ay2, az2, 0.012f, 0.005f, antCol)
                            pushTaperedPrism3D(true, ax1, ay1, az1, ax1 + fx * 0.11f, ay1 + 0.08f, az1 + fz * 0.11f, 0.010f, 0.004f, antCol)
                        }
                    }
                }
                if (isFox && nb >= 20) {
                    val bTail = bones[19]
                    val tr = (bTail.radiusM * 1.42f).coerceAtLeast(0.036f)
                    pushEllipsoid3DGl(true, bTail.endX, bTail.endY, bTail.endZ, tr, tr, tr * 1.15f, 0xFFFBF8F0.toInt(), 5, 2)
                } else if (isBunny && nb > 0) {
                    val bRump = bones[0]
                    val puffR = (0.044f * (0.45f + 0.55f * ag.maturityAge)).coerceAtLeast(0.026f)
                    pushEllipsoid3DGl(true, bRump.startX - fx * puffR * 0.48f, bRump.startY + puffR * 0.15f, bRump.startZ - fz * puffR * 0.48f, puffR, puffR, puffR, 0xFFFAF7F0.toInt(), 5, 2)
                    // Upright swiveling ears with soft pink inner ear channel + periscope alert angle
                    val periscopeLift = if (ag.activeTaskStage == "RABBIT_PERISCOPE_SCAN" || ag.activeTaskStage == "RABBIT_THUMP_WARNING") 0.065f else 0f
                    val earSwivel = ag.headYawOffsetRad.coerceIn(-0.45f, 0.45f) * 0.045f
                    val earOuterCol = (ag.species.primaryCoatArgb and 0x00FFFFFF) or (0xFF shl 24)
                    for (sEar in intArrayOf(-1, 1)) {
                        val ex0 = bHead.startX + rx * sEar * 0.028f; val ez0 = bHead.startZ + rz * sEar * 0.028f
                        val ex1 = ex0 + rx * (sEar * 0.020f + earSwivel) - fx * (0.052f - periscopeLift * 0.4f)
                        val ey1 = bHead.startY + 0.19f + periscopeLift
                        val ez1 = ez0 + rz * (sEar * 0.020f + earSwivel) - fz * (0.052f - periscopeLift * 0.4f)
                        pushTaperedPrism3D(true, ex0, bHead.startY + 0.025f, ez0, ex1, ey1, ez1, 0.021f, 0.011f, earOuterCol)
                        // Soft pink inner auricle inset along forward-facing ear channel
                        pushTaperedPrism3D(true, ex0 + fx * 0.012f, bHead.startY + 0.042f, ez0 + fz * 0.012f, ex1 + fx * 0.008f, ey1 - 0.022f, ez1 + fz * 0.008f, 0.010f, 0.006f, 0xFFE9A8B4.toInt())
                    }
                }
            }
        }
    }

    private fun pushEllipsoid3DGl(
        opaque: Boolean,
        cx: Float, cy: Float, cz: Float,
        rx: Float, ry: Float, rz: Float,
        col: Int,
        lonSteps: Int = 6,
        latSteps: Int = 3,
    ) {
        val invRx = 1.0f / rx.coerceAtLeast(1e-4f)
        val invRy = 1.0f / ry.coerceAtLeast(1e-4f)
        val invRz = 1.0f / rz.coerceAtLeast(1e-4f)
        for (lat in 0 until latSteps) {
            val phi0 = (-0.5f + lat.toFloat() / latSteps) * PI.toFloat()
            val phi1 = (-0.5f + (lat + 1).toFloat() / latSteps) * PI.toFloat()
            val cp0 = cos(phi0); val sp0 = sin(phi0)
            val cp1 = cos(phi1); val sp1 = sin(phi1)
            for (lon in 0 until lonSteps) {
                val th0 = (lon.toFloat() / lonSteps) * 2.0f * PI.toFloat()
                val th1 = ((lon + 1).toFloat() / lonSteps) * 2.0f * PI.toFloat()
                val ct0 = cos(th0); val st0 = sin(th0)
                val ct1 = cos(th1); val st1 = sin(th1)

                val u00x = cp0 * ct0; val u00y = sp0; val u00z = cp0 * st0
                val u10x = cp0 * ct1; val u10y = sp0; val u10z = cp0 * st1
                val u11x = cp1 * ct1; val u11y = sp1; val u11z = cp1 * st1
                val u01x = cp1 * ct0; val u01y = sp1; val u01z = cp1 * st0

                fun emitSphVert(ux: Float, uy: Float, uz: Float) {
                    var nx = ux * invRx; var ny = uy * invRy; var nz = uz * invRz
                    val nl = sqrt(nx * nx + ny * ny + nz * nz).coerceAtLeast(1e-4f)
                    nx /= nl; ny /= nl; nz /= nl
                    pushLitVert(opaque, cx + ux * rx, cy + uy * ry, cz + uz * rz, nx, ny, nz, col)
                }

                if (lat < latSteps - 1) {
                    emitSphVert(u00x, u00y, u00z)
                    emitSphVert(u10x, u10y, u10z)
                    emitSphVert(u11x, u11y, u11z)
                }
                if (lat > 0) {
                    emitSphVert(u00x, u00y, u00z)
                    emitSphVert(u11x, u11y, u11z)
                    emitSphVert(u01x, u01y, u01z)
                }
            }
        }
    }

    private fun pushQuadAutoNormal(
        opaque: Boolean,
        ax: Float, ay: Float, az: Float, ca: Int,
        bx: Float, by: Float, bz: Float, cb: Int,
        cx: Float, cy: Float, cz: Float, cc: Int,
        dx: Float, dy: Float, dz: Float, cd: Int,
    ) {
        pushTriAutoNormal(opaque, ax, ay, az, ca, bx, by, bz, cb, cx, cy, cz, cc)
        pushTriAutoNormal(opaque, ax, ay, az, ca, cx, cy, cz, cc, dx, dy, dz, cd)
    }

    private fun pushFlatDiscDiamond(opaque: Boolean, cx: Float, cy: Float, cz: Float, r: Float, col: Int) {
        pushQuadAutoNormal(
            opaque,
            cx - r, cy, cz, col,
            cx, cy, cz + r, col,
            cx + r, cy, cz, col,
            cx, cy, cz - r, col,
        )
    }

    private fun pushDispersedLeafSprigGl(cx: Float, cy: Float, cz: Float, r: Float, seedPhase: Float, col: Int) {
        val rr = r.coerceAtLeast(0.06f)
        val colTip = Color.argb(
            255,
            min(255, (Color.red(col) * 1.10f).toInt()),
            min(255, (Color.green(col) * 1.10f).toInt()),
            min(255, (Color.blue(col) * 1.04f).toInt()),
        )
        for (lf in 0 until 4) {
            val az = seedPhase + lf * 2.39996f
            val dx = cos(az); val dz = sin(az)
            val rx = -dz; val rz = dx
            val stemOff = rr * 0.22f
            val bx = cx + dx * stemOff; val bz = cz + dz * stemOff
            val lLen = rr * (0.88f + 0.24f * (lf and 1))
            val hw = lLen * 0.18f
            val pitchY = rr * (0.12f + 0.14f * ((lf + 1) % 3))
            val tx = bx + dx * lLen; val ty = cy + pitchY * 1.3f; val tz = bz + dz * lLen
            val mx = bx + dx * (lLen * 0.45f); val my = cy + pitchY * 0.7f; val mz = bz + dz * (lLen * 0.45f)
            pushQuadAutoNormal(
                opaque = true,
                ax = bx, ay = cy, az = bz, ca = col,
                bx = mx + rx * hw, by = my, bz = mz + rz * hw, cb = col,
                cx = tx, cy = ty, cz = tz, cc = colTip,
                dx = mx - rx * hw, dy = my, dz = mz - rz * hw, cd = col,
            )
            // Opposite underside shading
            pushTriAutoNormal(true, bx, cy, bz, col, tx, ty, tz, colTip, mx + rx * hw, my, mz + rz * hw, col)
            pushTriAutoNormal(true, bx, cy, bz, col, mx - rx * hw, my, mz - rz * hw, col, tx, ty, tz, colTip)
        }
    }

    private fun pushCragRockGl(cx: Float, cy: Float, cz: Float, rx: Float, ry: Float, rz: Float, col: Int) {
        val sides = 6
        val yBase = cy - ry * 0.45f
        val yMid = cy + ry * 0.25f
        val yTop = cy + ry * 0.72f
        val colTop = Color.argb(255, min(255, Color.red(col) + 18), min(255, Color.green(col) + 18), min(255, Color.blue(col) + 18))
        var prevA = 0f
        for (s in 1..sides) {
            val a1 = s * (2.0f * PI.toFloat() / sides.toFloat())
            val j0 = 0.82f + 0.26f * abs(sin(prevA * 2.1f + cx))
            val j1 = 0.82f + 0.26f * abs(sin(a1 * 2.1f + cx))
            val bx0 = cx + cos(prevA) * rx * j0; val bz0 = cz + sin(prevA) * rz * j0
            val bx1 = cx + cos(a1) * rx * j1; val bz1 = cz + sin(a1) * rz * j1
            val tx0 = cx + cos(prevA) * rx * 0.56f * j0; val tz0 = cz + sin(prevA) * rz * 0.56f * j0
            val tx1 = cx + cos(a1) * rx * 0.56f * j1; val tz1 = cz + sin(a1) * rz * 0.56f * j1
            pushQuadAutoNormal(true, bx0, yBase, bz0, col, bx1, yBase, bz1, col, tx1, yMid, tz1, colTop, tx0, yMid, tz0, colTop)
            pushTriAutoNormal(true, tx0, yMid, tz0, colTop, tx1, yMid, tz1, colTop, cx + rx * 0.12f, yTop, cz - rz * 0.08f, colTop)
            prevA = a1
        }
    }

    private fun pushOctaFoliageCluster(cx: Float, cy: Float, cz: Float, r: Float, col: Int) {
        val rings = 3
        val segs = 8
        for (ri in 0 until rings) {
            val phi0 = (-0.5f + ri.toFloat() / rings.toFloat()) * PI.toFloat()
            val phi1 = (-0.5f + (ri + 1).toFloat() / rings.toFloat()) * PI.toFloat()
            val cp0 = cos(phi0); val sp0 = sin(phi0)
            val cp1 = cos(phi1); val sp1 = sin(phi1)
            for (si in 0 until segs) {
                val t0 = (si.toFloat() / segs.toFloat()) * 2.0f * PI.toFloat()
                val t1 = ((si + 1).toFloat() / segs.toFloat()) * 2.0f * PI.toFloat()
                val ax = cx + cp0 * cos(t0) * r; val ay = cy + sp0 * r * 0.85f; val az = cz + cp0 * sin(t0) * r
                val bx = cx + cp0 * cos(t1) * r; val by = cy + sp0 * r * 0.85f; val bz = cz + cp0 * sin(t1) * r
                val dx = cx + cp1 * cos(t1) * r; val dy = cy + sp1 * r * 0.85f; val dz = cz + cp1 * sin(t1) * r
                val ex = cx + cp1 * cos(t0) * r; val ey = cy + sp1 * r * 0.85f; val ez = cz + cp1 * sin(t0) * r
                if (ri > 0) {
                    pushTriAutoNormal(true, ax, ay, az, col, bx, by, bz, col, dx, dy, dz, col)
                }
                if (ri < rings - 1) {
                    pushTriAutoNormal(true, ax, ay, az, col, dx, dy, dz, col, ex, ey, ez, col)
                }
            }
        }
    }

    private fun pushBox3D(opaque: Boolean, cx: Float, cy: Float, cz: Float, hx: Float, hy: Float, hz: Float, col: Int) {
        val x0 = cx - hx; val x1 = cx + hx
        val y0 = cy - hy; val y1 = cy + hy
        val z0 = cz - hz; val z1 = cz + hz
        pushQuadAutoNormal(opaque, x0, y1, z0, col, x0, y1, z1, col, x1, y1, z1, col, x1, y1, z0, col)
        pushQuadAutoNormal(opaque, x0, y0, z1, col, x1, y0, z1, col, x1, y1, z1, col, x0, y1, z1, col)
        pushQuadAutoNormal(opaque, x1, y0, z0, col, x0, y0, z0, col, x0, y1, z0, col, x1, y1, z0, col)
        pushQuadAutoNormal(opaque, x0, y0, z0, col, x0, y0, z1, col, x0, y1, z1, col, x0, y1, z0, col)
        pushQuadAutoNormal(opaque, x1, y0, z1, col, x1, y0, z0, col, x1, y1, z0, col, x1, y1, z1, col)
    }

    private fun pushTaperedPrism3D(
        opaque: Boolean,
        x0: Float, y0: Float, z0: Float,
        x1: Float, y1: Float, z1: Float,
        r0: Float,
        r1: Float,
        colorArgb: Int,
    ) {
        val dx = x1 - x0; val dy = y1 - y0; val dz = z1 - z0
        val len = sqrt(dx * dx + dy * dy + dz * dz)
        if (len < 1.0e-4f) return
        val ux = dx / len; val uy = dy / len; val uz = dz / len

        // Orthonormal basis (px, py, pz) and (qx, qy, qz) perpendicular to segment axis
        var rx = 0f; var ry = 1f; var rz = 0f
        if (kotlin.math.abs(uy) > 0.92f) {
            rx = 1f; ry = 0f; rz = 0f
        }
        var px = uy * rz - uz * ry
        var py = uz * rx - ux * rz
        var pz = ux * ry - uy * rx
        val pLen = sqrt(px * px + py * py + pz * pz).coerceAtLeast(1.0e-4f)
        px /= pLen; py /= pLen; pz /= pLen

        val qx = uy * pz - uz * py
        val qy = uz * px - ux * pz
        val qz = ux * py - uy * px

        // 8-sided smooth cylindrical prism
        val sides = 8
        var prevC = 1f
        var prevS = 0f
        for (s in 1..sides) {
            val ang = (s.toFloat() / sides.toFloat()) * 2.0f * PI.toFloat()
            val curC = cos(ang)
            val curS = sin(ang)

            val n0x = px * prevC + qx * prevS
            val n0y = py * prevC + qy * prevS
            val n0z = pz * prevC + qz * prevS

            val n1x = px * curC + qx * curS
            val n1y = py * curC + qy * curS
            val n1z = pz * curC + qz * curS

            pushQuadAutoNormal(
                opaque = opaque,
                ax = x0 + n0x * r0, ay = y0 + n0y * r0, az = z0 + n0z * r0, ca = colorArgb,
                bx = x0 + n1x * r0, by = y0 + n1y * r0, bz = z0 + n1z * r0, cb = colorArgb,
                cx = x1 + n1x * r1, cy = y1 + n1y * r1, cz = z1 + n1z * r1, cc = colorArgb,
                dx = x1 + n0x * r1, dy = y1 + n0y * r1, dz = z1 + n0z * r1, cd = colorArgb,
            )
            prevC = curC
            prevS = curS
        }
    }

    private val windGlSample = FloatArray(3)
    private val flockSnapGl = FloatArray(16 * 7)
    private val flockColsGl = IntArray(16)
    private val flockScalesGl = FloatArray(16)
    private val flockBreastsGl = IntArray(16)
    private val flockSpeciesGl = IntArray(16)
    private val hummingSnapGl = FloatArray(3 * 6)
    private val hummingColsGl = IntArray(3)
    private val monkeySnapGl = FloatArray(3 * 6)
    private val monkeyColsGl = IntArray(3)
    private val parrotSnapGl = FloatArray(5)

    private fun buildBiomeLandmarksAndCanopyWildlife3D(reg: GroveFieldRegistry, biome: GroveBiomeEnvironment) {
        val extX = reg.worldExtentX()
        val extZ = reg.worldExtentZ()
        val tSec = sim.solver.simTimeSec

        when (biome) {
            GroveBiomeEnvironment.TROPICAL_JUNGLE_PYRAMID -> {
                val pyrCx = extX * 0.68f
                val pyrCz = extZ * 0.34f
                val baseY = reg.terrainHeightAt(pyrCx, pyrCz)
                val tiers = floatArrayOf(4.2f, 3.1f, 2.1f, 1.25f)
                val tierCols = intArrayOf(0xFF7D7B6E.toInt(), 0xFF8C897A.toInt(), 0xFF9C9888.toInt(), 0xFFAFA996.toInt())
                for (t in tiers.indices) {
                    val ty = baseY + t * 0.56f
                    if (t == 0) {
                        pushBox3D(true, pyrCx, baseY - 0.195f, pyrCz, tiers[0], 0.755f, tiers[0], tierCols[0])
                    } else {
                        pushBox3D(true, pyrCx, ty + 0.28f, pyrCz, tiers[t], 0.28f, tiers[t], tierCols[t])
                    }
                }
                val topY = baseY + tiers.size * 0.56f
                // Climbable 12-step staircase & summit terrace emitted by GroveWalkableStairsAndPerchedOwl; mossy temple crest here:
                pushBox3D(true, pyrCx, topY + 0.22f, pyrCz, 0.52f, 0.22f, 0.52f, 0xFF566B58.toInt())
                pushRegularPrismVerticalGl(true, pyrCx, topY + 0.44f, topY + 0.56f, pyrCz, 0.16f, 0.24f, 6, 0xFF334155.toInt(), capTop = true)
                pushTaperedPrism3D(false, pyrCx, topY + 0.56f, pyrCz, pyrCx, topY + 0.72f, pyrCz, 0.08f, 0.01f, 0xEE34D399.toInt())
                pushPoint(pyrCx, topY + 0.66f, pyrCz, 0xEE34D399.toInt(), 7.5f)
                // Hanging Jungle Canopy Liana Vines
                for (v in 0 until 8) {
                    val vx = extX * (0.18f + (v * 0.095f))
                    val vz = extZ * (0.20f + ((v * 37) % 60) / 100f)
                    val vgy = reg.terrainHeightAt(vx, vz)
                    val sway = sin(tSec * 1.1f + v) * 0.24f
                    pushTaperedPrism3D(true, vx, vgy + 5.8f, vz, vx + sway, vgy + 1.4f, vz + sway * 0.5f, 0.032f, 0.016f, 0xFF2E6E36.toInt())
                }
                val nM = GroveBiomesFlocksAndJungle.copyMonkeySnapshots(monkeySnapGl, monkeyColsGl)
                for (m in 0 until nM) {
                    val o = m * 6
                    val mx = (extX * 0.5f + monkeySnapGl[o] * 0.85f).coerceIn(1.5f, extX - 1.5f)
                    val my = reg.terrainHeightAt(mx, extZ * 0.5f) + monkeySnapGl[o + 1]
                    val mz = (extZ * 0.5f + monkeySnapGl[o + 2] * 0.85f).coerceIn(1.5f, extZ - 1.5f)
                    val ax = (extX * 0.5f + monkeySnapGl[o + 4] * 0.85f).coerceIn(1.5f, extX - 1.5f)
                    val az = (extZ * 0.5f + monkeySnapGl[o + 5] * 0.85f).coerceIn(1.5f, extZ - 1.5f)
                    val colM = monkeyColsGl[m] or (0xFF shl 24)
                    val vDx = ax - mx; val vDz = az - mz
                    val vL = hypot(vDx, vDz).coerceAtLeast(0.15f)
                    val rxM = -vDz / vL; val rzM = vDx / vL
                    pushTaperedPrism3D(true, ax, my + 2.6f, az, mx, my + 0.55f, mz, 0.025f, 0.018f, 0xFF2E6E36.toInt())
                    pushTaperedPrism3D(true, mx, my - 0.14f, mz, mx, my + 0.24f, mz, 0.095f, 0.075f, colM)
                    pushEllipsoid3DGl(true, mx, my + 0.04f, mz, 0.096f, 0.16f, 0.090f, colM, 5, 2)
                    pushEllipsoid3DGl(true, mx, my + 0.30f, mz, 0.088f, 0.088f, 0.088f, colM, 5, 2)
                    pushEllipsoid3DGl(true, mx + (vDx / vL) * 0.06f, my + 0.28f, mz + (vDz / vL) * 0.06f, 0.056f, 0.048f, 0.052f, 0xFFD9B28B.toInt(), 4, 2)
                    for (sArm in intArrayOf(-1, 1)) {
                        pushTaperedPrism3D(true, mx + rxM * sArm * 0.065f, my + 0.20f, mz + rzM * sArm * 0.065f, mx + (ax - mx) * 0.28f + rxM * sArm * 0.04f, my + 0.55f, mz + (az - mz) * 0.28f + rzM * sArm * 0.04f, 0.026f, 0.016f, colM)
                        pushTaperedPrism3D(true, mx + rxM * sArm * 0.060f, my - 0.11f, mz + rzM * sArm * 0.060f, mx + rxM * sArm * 0.085f, my - 0.30f, mz + rzM * sArm * 0.085f, 0.032f, 0.016f, colM)
                    }
                    pushTaperedPrism3D(true, mx, my - 0.10f, mz, mx - 0.18f, my + 0.02f, mz, 0.028f, 0.020f, colM)
                    pushTaperedPrism3D(true, mx - 0.18f, my + 0.02f, mz, mx - 0.28f, my + 0.22f, mz + 0.06f, 0.020f, 0.012f, colM)
                }
                GroveBiomesFlocksAndJungle.copyParrotSnapshot(parrotSnapGl)
                val px = (extX * 0.5f + parrotSnapGl[0]).coerceIn(1.2f, extX - 1.2f)
                val py = reg.terrainHeightAt(px, extZ * 0.5f) + parrotSnapGl[1]
                val pz = (extZ * 0.5f + parrotSnapGl[2]).coerceIn(1.2f, extZ - 1.2f)
                val flapP = if (parrotSnapGl[4] > 0.5f) 0.02f else sin(tSec * 14f) * 0.14f
                pushEllipsoid3DGl(true, px + 0.02f, py + 0.04f, pz, 0.13f, 0.065f, 0.065f, 0xFFE53935.toInt(), 5, 2)
                pushEllipsoid3DGl(true, px + 0.14f, py + 0.08f, pz, 0.055f, 0.052f, 0.048f, 0xFFE53935.toInt(), 4, 2)
                pushTaperedPrism3D(true, px + 0.17f, py + 0.08f, pz, px + 0.24f, py + 0.055f, pz, 0.022f, 0.004f, 0xFFEDE0C8.toInt())
                pushTaperedPrism3D(true, px - 0.08f, py + 0.02f, pz, px - 0.34f, py - 0.02f, pz, 0.045f, 0.016f, 0xFF1E88E5.toInt())
                pushQuadAutoNormal(true, px + 0.06f, py + 0.05f, pz, 0xFFFDD835.toInt(), px + 0.02f, py + 0.07f + flapP, pz - 0.32f, 0xFF1E88E5.toInt(), px - 0.08f, py + 0.04f + flapP * 0.85f, pz - 0.26f, 0xFF1E88E5.toInt(), px - 0.06f, py + 0.03f, pz, 0xFFE53935.toInt())
                pushQuadAutoNormal(true, px + 0.06f, py + 0.05f, pz, 0xFFFDD835.toInt(), px - 0.06f, py + 0.03f, pz, 0xFFE53935.toInt(), px - 0.08f, py + 0.04f + flapP * 0.85f, pz + 0.26f, 0xFF1E88E5.toInt(), px + 0.02f, py + 0.07f + flapP, pz + 0.32f, 0xFF1E88E5.toInt())
            }
            GroveBiomeEnvironment.SONORAN_ARID_DESERT,
            GroveBiomeEnvironment.RED_ROCK_CANYON_MESA -> {
                val cactusColor = 0xFF4F7D3E.toInt()
                for (c in 0 until 8) {
                    val cx = extX * (0.16f + ((c * 37) % 68) / 100f)
                    val cz = extZ * (0.16f + ((c * 53) % 68) / 100f)
                    val gy = reg.terrainHeightAt(cx, cz)
                    val h = 1.65f + (c % 3) * 0.55f
                    pushTaperedPrism3D(true, cx, gy, cz, cx, gy + h, cz, 0.14f, 0.11f, cactusColor)
                    pushTaperedPrism3D(true, cx, gy + h * 0.52f, cz, cx + 0.34f, gy + h * 0.62f, cz, 0.09f, 0.08f, cactusColor)
                    pushTaperedPrism3D(true, cx + 0.34f, gy + h * 0.62f, cz, cx + 0.34f, gy + h * 0.92f, cz, 0.08f, 0.065f, cactusColor)
                }
                // Branched Mojave/Sonoran Joshua Trees + Bubbling Oasis Spring Pool
                for (j in 0 until 5) {
                    val jx = extX * (0.20f + j * 0.15f)
                    val jz = extZ * (0.24f + ((j * 41) % 52) / 100f)
                    val jgy = reg.terrainHeightAt(jx, jz)
                    pushTaperedPrism3D(true, jx, jgy, jz, jx, jgy + 1.85f, jz, 0.16f, 0.12f, 0xFF6D5A47.toInt())
                    for (arm in intArrayOf(-1, 1)) {
                        val ax = jx + arm * 0.55f; val ay = jgy + 2.55f; val az = jz + arm * 0.22f
                        pushTaperedPrism3D(true, jx, jgy + 1.65f, jz, ax, ay, az, 0.10f, 0.07f, 0xFF6D5A47.toInt())
                        pushEllipsoid3DGl(true, ax, ay + 0.18f, az, 0.34f, 0.24f, 0.34f, 0xFF658A4A.toInt(), 5, 2)
                    }
                }
                val oasisX = extX * 0.36f; val oasisZ = extZ * 0.64f
                val ogy = reg.terrainHeightAt(oasisX, oasisZ) + 0.04f
                pushFlatDiscDiamond(false, oasisX, ogy, oasisZ, 2.2f, 0xCC0EA5E9.toInt())
            }
            GroveBiomeEnvironment.CYPRESS_SWAMP_BAYOU -> {
                val kneeCol = 0xFF5D4B3B.toInt()
                for (k in 0 until 14) {
                    val kx = extX * (0.18f + ((k * 43) % 64) / 100f)
                    val kz = extZ * (0.18f + ((k * 29) % 64) / 100f)
                    val gy = reg.terrainHeightAt(kx, kz) + reg.waterDepthAt(kx, kz) * 0.4f
                    pushTaperedPrism3D(true, kx, gy - 0.1f, kz, kx, gy + 0.38f + (k % 3) * 0.14f, kz, 0.09f, 0.028f, kneeCol)
                }
                // Flared Bald Cypress Buttress Trunks & Hanging Spanish Moss Curtains
                for (c in 0 until 4) {
                    val cx = extX * (0.24f + c * 0.18f)
                    val cz = extZ * (0.32f + (c % 2) * 0.34f)
                    val cgy = reg.terrainHeightAt(cx, cz)
                    pushTaperedPrism3D(true, cx, cgy - 0.1f, cz, cx, cgy + 3.8f, cz, 0.44f, 0.16f, 0xFF4A4238.toInt())
                    for (m in -1..1) {
                        val sway = sin(tSec * 1.2f + c + m) * 0.18f
                        pushTaperedPrism3D(false, cx + m * 0.45f, cgy + 3.4f, cz, cx + m * 0.45f + sway, cgy + 2.0f, cz, 0.08f, 0.02f, 0xBB94A38B.toInt())
                    }
                }
            }
            GroveBiomeEnvironment.KYOTO_BAMBOO_GROVE -> {
                // Vermilion Sanctuary Torii Gate + Segmented Emerald Bamboo Culms
                val tx = extX * 0.50f; val tz = extZ * 0.24f
                val tgy = reg.terrainHeightAt(tx, tz)
                pushTaperedPrism3D(true, tx - 1.35f, tgy, tz, tx - 1.35f, tgy + 3.2f, tz, 0.16f, 0.14f, 0xFFDC2626.toInt())
                pushTaperedPrism3D(true, tx + 1.35f, tgy, tz, tx + 1.35f, tgy + 3.2f, tz, 0.16f, 0.14f, 0xFFDC2626.toInt())
                pushBox3D(true, tx, tgy + 3.25f, tz, 2.05f, 0.14f, 0.22f, 0xFF1E293B.toInt())
                pushBox3D(true, tx, tgy + 2.65f, tz, 1.65f, 0.10f, 0.14f, 0xFFDC2626.toInt())
                for (b in 0 until 14) {
                    val bx = extX * (0.14f + ((b * 29) % 72) / 100f)
                    val bz = extZ * (0.16f + ((b * 47) % 68) / 100f)
                    val bgy = reg.terrainHeightAt(bx, bz)
                    pushTaperedPrism3D(true, bx, bgy, bz, bx + sin(tSec + b) * 0.08f, bgy + 4.4f + (b % 3) * 0.9f, bz, 0.065f, 0.042f, 0xFF4D7C0F.toInt())
                }
            }
            else -> Unit
        }
        SenviaBiomeStructuresAndWorldHeritage.emitActiveBiomeVernacularAndHeritageGl(
            sim = sim,
            biome = biome,
            pushBox = { cx, cy, cz, hx, hy, hz, col -> pushBox3D(true, cx, cy, cz, hx, hy, hz, col) },
            pushEmissive = { ex, ey, ez, col, intensity -> pushPoint(ex, ey, ez, col, intensity) },
        )

        val nFlock = GroveBiomesFlocksAndJungle.copyFlockSnapshots(flockSnapGl, flockColsGl)
        GroveBiomesFlocksAndJungle.copyFlockDiversitySnapshots(flockScalesGl, flockBreastsGl, flockSpeciesGl)
        for (i in 0 until nFlock) {
            val o = i * 7
            val bx = (extX * 0.5f + flockSnapGl[o]).coerceIn(1f, extX - 1f)
            val by = reg.terrainHeightAt(bx, extZ * 0.5f) + flockSnapGl[o + 1]
            val bz = (extZ * 0.5f + flockSnapGl[o + 2]).coerceIn(1f, extZ - 1f)
            val colF = flockColsGl[i] or (0xFF shl 24)
            val colBreast = flockBreastsGl[i] or (0xFF shl 24)
            val scB = flockScalesGl[i].coerceIn(0.82f, 2.0f)
            val spOrd = flockSpeciesGl[i]
            val isHawk = spOrd == GroveBiomesFlocksAndJungle.GroveBirdSpecies.RED_TAILED_HAWK.ordinal
            val isSwallow = spOrd == GroveBiomesFlocksAndJungle.GroveBirdSpecies.BARN_SWALLOW.ordinal
            val hasCrest = spOrd == GroveBiomesFlocksAndJungle.GroveBirdSpecies.STELLERS_JAY.ordinal ||
                spOrd == GroveBiomesFlocksAndJungle.GroveBirdSpecies.CEDAR_WAXWING.ordinal ||
                spOrd == GroveBiomesFlocksAndJungle.GroveBirdSpecies.BELTED_KINGFISHER.ordinal
            val wingY = (if (isHawk) sin(flockSnapGl[o + 6] * 0.35f) * 0.06f else sin(flockSnapGl[o + 6]) * 0.12f) * scB
            pushEllipsoid3DGl(true, bx + 0.01f * scB, by + 0.01f * scB, bz, 0.085f * scB, 0.038f * scB, 0.038f * scB, colF, 4, 2)
            pushEllipsoid3DGl(true, bx + 0.035f * scB, by - 0.008f * scB, bz, 0.048f * scB, 0.026f * scB, 0.032f * scB, colBreast, 4, 2)
            if (hasCrest) {
                pushTaperedPrism3D(true, bx + 0.05f * scB, by + 0.04f * scB, bz, bx + 0.015f * scB, by + 0.10f * scB, bz, 0.018f * scB, 0.004f, colF)
            }
            pushTaperedPrism3D(true, bx + 0.08f * scB, by + 0.02f * scB, bz, bx + 0.14f * scB, by + 0.015f * scB, bz, 0.014f * scB, 0.003f, 0xFF1F2428.toInt())
            if (isSwallow) {
                pushTaperedPrism3D(true, bx - 0.05f * scB, by + 0.01f, bz, bx - 0.22f * scB, by + 0.005f, bz - 0.045f * scB, 0.018f * scB, 0.006f, colF)
                pushTaperedPrism3D(true, bx - 0.05f * scB, by + 0.01f, bz, bx - 0.22f * scB, by + 0.005f, bz + 0.045f * scB, 0.018f * scB, 0.006f, colF)
            } else {
                pushTaperedPrism3D(true, bx - 0.05f * scB, by + 0.01f, bz, bx - 0.19f * scB, by + 0.005f, bz, 0.030f * scB, 0.012f * scB, colF)
            }
            val wSpan = (if (isHawk) 0.26f else 0.17f) * scB
            pushQuadAutoNormal(true, bx + 0.03f * scB, by + 0.02f * scB, bz, colF, bx, by + wingY, bz - wSpan, colF, bx - 0.06f * scB, by + wingY * 0.8f, bz - wSpan * 0.82f, colF, bx - 0.04f * scB, by + 0.01f, bz, colF)
            pushQuadAutoNormal(true, bx + 0.03f * scB, by + 0.02f * scB, bz, colF, bx - 0.04f * scB, by + 0.01f, bz, colF, bx - 0.06f * scB, by + wingY * 0.8f, bz + wSpan * 0.82f, colF, bx, by + wingY, bz + wSpan, colF)
        }

        if (GroveBiomesFlocksAndJungle.isHummingbirdBiome(biome)) {
            val nHum = GroveBiomesFlocksAndJungle.copyHummingbirdStudySnapshots(hummingSnapGl, hummingColsGl)
            for (h in 0 until nHum) {
                val o = h * 6
                val hx = (extX * 0.5f + hummingSnapGl[o]).coerceIn(1f, extX - 1f)
                val hy = reg.terrainHeightAt(hx, extZ * 0.5f) + hummingSnapGl[o + 1]
                val hz = (extZ * 0.5f + hummingSnapGl[o + 2]).coerceIn(1f, extZ - 1f)
                val phaseH = hummingSnapGl[o + 3]
                val wingAct = hummingSnapGl[o + 4].coerceIn(0f, 1f)
                val yaw = hummingSnapGl[o + 5]
                val fx = cos(yaw); val fz = sin(yaw)
                val rx = -fz; val rz = fx
                val colG = hummingColsGl[h] or (0xFF shl 24)
                val isPerched = wingAct < 0.25f
                if (isPerched) {
                    // 3D twig perch under perched & watching hummingbird
                    pushTaperedPrism3D(true, hx - rx * 0.14f, hy - 0.018f, hz - rz * 0.14f, hx + rx * 0.14f, hy - 0.014f, hz + rz * 0.14f, 0.008f, 0.006f, 0xFF5D4037.toInt())
                }
                // Sleek streamlined hummingbird silhouette (tapered teardrop torso, iridescent crown/gorget, curved tail fan, swept crescent wings — zero square quads!)
                val hs = 1.65f
                val bellyCol = 0xFFD1FAE5.toInt()
                val backCol = 0xFF047857.toInt()
                val tailCol = 0xFF064E3B.toInt()
                // Streamlined tapered body: chest -> belly -> narrow rump -> fanned fork tail
                pushEllipsoid3DGl(true, hx + fx * 0.006f * hs, hy + 0.012f * hs, hz + fz * 0.006f * hs, 0.036f * hs, 0.021f * hs, 0.020f * hs, backCol, 10, 5)
                pushEllipsoid3DGl(true, hx + fx * 0.012f * hs, hy + 0.005f * hs, hz + fz * 0.012f * hs, 0.028f * hs, 0.016f * hs, 0.017f * hs, bellyCol, 8, 4)
                pushTaperedPrism3D(true, hx - fx * 0.018f * hs, hy + 0.010f * hs, hz - fz * 0.018f * hs, hx - fx * 0.068f * hs, hy - 0.002f * hs, hz - fz * 0.068f * hs, 0.013f * hs, 0.005f * hs, tailCol)
                for (tSide in intArrayOf(-1, 1)) {
                    pushTaperedPrism3D(true, hx - fx * 0.036f * hs, hy + 0.006f * hs, hz - fz * 0.036f * hs, hx - fx * 0.078f * hs + rx * tSide * 0.018f * hs, hy - 0.006f * hs, hz - fz * 0.078f * hs + rz * tSide * 0.018f * hs, 0.007f * hs, 0.003f * hs, tailCol)
                }
                // Round glossy head + vibrant ruby/magenta throat gorget + slender needle beak
                pushEllipsoid3DGl(true, hx + fx * 0.040f * hs, hy + 0.022f * hs, hz + fz * 0.040f * hs, 0.018f * hs, 0.016f * hs, 0.016f * hs, 0xFF059669.toInt(), 9, 4)
                pushEllipsoid3DGl(true, hx + fx * 0.044f * hs, hy + 0.015f * hs, hz + fz * 0.044f * hs, 0.014f * hs, 0.011f * hs, 0.014f * hs, colG, 8, 4)
                pushTaperedPrism3D(true, hx + fx * 0.056f * hs, hy + 0.021f * hs, hz + fz * 0.056f * hs, hx + fx * 0.128f * hs, hy + 0.017f * hs, hz + fz * 0.128f * hs, 0.0036f * hs, 0.0012f * hs, 0xFF14181A.toInt())
                if (isPerched) {
                    for (side in intArrayOf(-1, 1)) {
                        pushTaperedPrism3D(true, hx + fx * 0.008f * hs + rx * side * 0.016f * hs, hy + 0.018f * hs, hz + fz * 0.008f * hs + rz * side * 0.016f * hs, hx - fx * 0.056f * hs + rx * side * 0.008f * hs, hy + 0.008f * hs, hz - fz * 0.056f * hs + rz * side * 0.008f * hs, 0.009f * hs, 0.0035f * hs, 0xFF065F46.toInt())
                    }
                } else {
                    // Sleek swept-back tapered elliptical/crescent wing arcs (2 smooth tapered triangles per wing!)
                    val blurY = sin(phaseH * 3.0f) * 0.058f * hs * wingAct
                    val wAlpha = (0xA8 * wingAct).toInt().coerceIn(0x32, 0xBE)
                    val wRootCol = (wAlpha shl 24) or 0x6EE7B7
                    val wTipCol = ((wAlpha / 2) shl 24) or 0xECFEFF
                    for (side in intArrayOf(-1, 1)) {
                        val s = side.toFloat()
                        val shX = hx + fx * 0.014f * hs + rx * s * 0.010f * hs
                        val shY = hy + 0.020f * hs
                        val shZ = hz + fz * 0.014f * hs + rz * s * 0.010f * hs
                        val midX = hx - fx * 0.008f * hs + rx * s * 0.056f * hs
                        val midY = hy + 0.032f * hs + blurY * 0.65f
                        val midZ = hz - fz * 0.008f * hs + rz * s * 0.056f * hs
                        val tipX = hx - fx * 0.034f * hs + rx * s * 0.102f * hs
                        val tipY = hy + 0.022f * hs + blurY
                        val tipZ = hz - fz * 0.034f * hs + rz * s * 0.102f * hs
                        val trX = hx - fx * 0.024f * hs + rx * s * 0.036f * hs
                        val trY = hy + 0.014f * hs + blurY * 0.35f
                        val trZ = hz - fz * 0.024f * hs + rz * s * 0.036f * hs
                        pushTriAutoNormal(false, shX, shY, shZ, wRootCol, midX, midY, midZ, wTipCol, trX, trY, trZ, wRootCol)
                        pushTriAutoNormal(false, midX, midY, midZ, wTipCol, tipX, tipY, tipZ, wTipCol, trX, trY, trZ, wRootCol)
                    }
                }
            }
        }
    }

    private val wispPosArr = FloatArray(12)
    private val wispColArr = FloatArray(12)

    private fun buildSanctuaryTrailFlagstonesCurbsAndSignposts3D(reg: GroveFieldRegistry, isDay: Boolean) {
        val extX = reg.worldExtentX()
        val extZ = reg.worldExtentZ()
        val cx = GroveSanctuaryTrailNetwork.clearingCenterX(extX)
        val cz = GroveSanctuaryTrailNetwork.clearingCenterZ(extZ)
        val rRing = GroveSanctuaryTrailNetwork.ringRadiusM()
        val hasLib = sim.stoneGroveLibrary.presentInSector
        val hasTea = sim.kyotoTeahouse.presentInSector
        val flagColA = if (isDay) 0xFF7B8791.toInt() else 0xFF5A656E.toInt()
        val flagColB = if (isDay) 0xFF6B7882.toInt() else 0xFF4B5660.toInt()
        val curbCol = 0xFF526058.toInt()

        setMaterialPbr(3.0f, 0.78f, 0.0f, 0.86f)
        GroveSanctuaryTrailNetwork.visitAllTrailSegments(
            extX, extZ,
            hasLib, sim.stoneGroveLibrary.centerX, sim.stoneGroveLibrary.centerZ,
            hasTea, sim.kyotoTeahouse.centerX, sim.kyotoTeahouse.centerZ,
            1.10f,
        ) { wx, wz, dirX, dirZ, _, idx ->
            if (isSphereInFrustumGl(wx, wz, 1.4f)) {
                val gy = reg.terrainHeightAt(wx, wz)
                pushBox3D(true, wx, gy + 0.018f, wz, 0.34f, 0.024f, 0.28f, if ((idx and 1) == 0) flagColA else flagColB)
                if ((idx and 1) == 0) {
                    val side = if ((idx and 2) == 0) 1f else -1f
                    val cxW = wx + (-dirZ) * 0.82f * side
                    val czW = wz + dirX * 0.82f * side
                    pushEllipsoid3DGl(true, cxW, reg.terrainHeightAt(cxW, czW) + 0.04f, czW, 0.14f, 0.08f, 0.12f, curbCol, 5, 2)
                }
            }
        }

        // 4 Cedar directional trailhead signposts framing clearing trails
        setMaterialPbr(1.0f, 0.84f, 0.0f, 0.88f)
        fun emitSignpost(px: Float, pz: Float, dirX: Float, dirZ: Float, bladeCol: Int) {
            if (!isSphereInFrustumGl(px, pz, 1.6f)) return
            val gy = reg.terrainHeightAt(px, pz)
            pushTaperedPrism3D(true, px, gy, pz, px, gy + 1.24f, pz, 0.065f, 0.055f, 0xFF5D4037.toInt())
            pushBox3D(true, px + dirX * 0.22f, gy + 0.98f, pz + dirZ * 0.22f, if (abs(dirX) > 0.5f) 0.28f else 0.06f, 0.11f, if (abs(dirZ) > 0.5f) 0.28f else 0.06f, bladeCol)
        }
        emitSignpost(cx + rRing + 1.05f, cz - 1.05f, 1f, 0f, 0xFF4D8A38.toInt()) // Bamboo Forest East
        emitSignpost(cx + 1.05f, cz + rRing + 1.05f, 0f, 1f, 0xFF0E7490.toInt()) // Salish Dock South
        if (hasLib) emitSignpost(cx + rRing * 0.82f + 0.7f, cz - rRing * 0.82f - 0.5f, 0.71f, -0.71f, 0xFF9A7B4F.toInt())
        emitSignpost(cx - rRing - 1.05f, cz - 1.05f, -1f, 0f, 0xFF2B6CB0.toInt()) // Pond / Teahouse West
    }

    private fun buildSanctuarySalishShoreDockAndBoat3D(reg: GroveFieldRegistry, tSec: Float) {
        val extX = reg.worldExtentX()
        val extZ = reg.worldExtentZ()
        val shoreZ = extZ - 2.95f
        val dockCx = extX * 0.50f
        val gyShore = reg.terrainHeightAt(dockCx, shoreZ)
        // Pebble beach margin along southern Salish coastline
        pushQuadAutoNormal(true, 0.5f, gyShore + 0.04f, shoreZ - 0.85f, 0xFFBFA980.toInt(), extX - 0.5f, gyShore + 0.04f, shoreZ - 0.85f, 0xFFC7B28B.toInt(), extX - 0.5f, gyShore - 0.04f, shoreZ + 0.25f, 0xFF9C8463.toInt(), 0.5f, gyShore - 0.04f, shoreZ + 0.25f, 0xFF9C8463.toInt())
        // Rolling incoming Salish Sea waves with whitecap foam crests along coastline
        val seaY = gyShore - 0.08f
        val cols = 12
        val dxS = (extX - 1.0f) / cols.toFloat()
        for (i in 0 until cols) {
            val x0 = 0.5f + i * dxS
            val x1 = x0 + dxS
            val w0 = sin(x0 * 0.65f + tSec * 1.9f) * 0.07f
            val w1 = sin(x1 * 0.65f + tSec * 1.9f) * 0.07f
            val foam0 = if (sin(x0 * 0.9f + tSec * 2.4f) > 0.45f) 0xFFECFEFF.toInt() else 0xFF0E7490.toInt()
            pushQuadAutoNormal(false, x0, seaY + w0, shoreZ + 0.15f, foam0, x1, seaY + w1, shoreZ + 0.15f, foam0, x1, seaY - 0.02f, extZ, 0xFF084C61.toInt(), x0, seaY - 0.02f, extZ, 0xFF084C61.toInt())
        }
        // Walkable cedar timber pier dock on 6 weathered pilings + lantern post
        val deckY = gyShore + 0.28f
        pushBox3D(true, dockCx, deckY - 0.06f, extZ - 1.85f, 1.08f, 0.08f, 1.55f, 0xFF8C6239.toInt())
        for (pxOff in floatArrayOf(-0.92f, 0.92f)) {
            for (pz in floatArrayOf(shoreZ + 0.05f, shoreZ + 1.35f, extZ - 0.42f)) {
                pushTaperedPrism3D(true, dockCx + pxOff, seaY - 0.45f, pz, dockCx + pxOff, deckY + 0.42f, pz, 0.10f, 0.09f, 0xFF4A321E.toInt())
            }
        }
        // Brass mooring lantern post on pier corner
        pushTaperedPrism3D(true, dockCx - 0.92f, deckY, extZ - 0.48f, dockCx - 0.92f, deckY + 1.25f, extZ - 0.48f, 0.045f, 0.035f, 0xFF3A281A.toInt())
        pushEllipsoid3DGl(true, dockCx - 0.92f, deckY + 1.30f, extZ - 0.48f, 0.11f, 0.14f, 0.11f, 0xFFFDE68A.toInt(), 6, 3)

        // Moored V-hull Salish Dive/Research Boat berthed right at the pier end with cedar boarding gangplank
        val bx = dockCx + 0.42f
        val bz = extZ - 0.18f
        val bob = sin(tSec * 2.1f) * 0.065f
        val roll = sin(tSec * 1.7f + 0.6f) * 0.08f
        // Cedar boarding gangplank directly linking pier tip to boat deck
        pushBox3D(true, 0.5f * (dockCx + 0.20f + bx), 0.5f * (deckY - 0.02f + seaY + 0.36f + bob), 0.5f * (extZ - 0.72f + bz - 0.82f), 0.42f, 0.04f, 0.55f, 0xFFA47148.toInt())
        pushBox3D(true, bx, seaY + 0.22f + bob, bz, 0.56f, 0.24f, 1.25f, 0xFFF8FAFC.toInt())
        pushTaperedPrism3D(true, bx, seaY + 0.26f + bob, bz + 1.05f, bx, seaY + 0.36f + bob + roll, bz + 1.78f, 0.52f, 0.08f, 0xFF0F766E.toInt())
        pushBox3D(true, bx, seaY + 0.62f + bob, bz - 0.15f, 0.38f, 0.26f, 0.52f, 0xFF1E3A5F.toInt())
        // Mooring line tying boat bow to dock piling cleat
        pushTaperedPrism3D(true, dockCx + 0.92f, deckY + 0.20f, extZ - 0.45f, bx + 0.36f, seaY + 0.34f + bob, bz + 0.45f, 0.016f, 0.016f, 0xFFD6C29F.toInt())
    }

    private fun buildFaunaShelters3D(reg: GroveFieldRegistry) {
        for (sh in sim.floraAndCollisions.faunaShelters) {
            if (!isSphereInFrustumGl(sh.x, sh.z, sh.radiusM + 1.5f)) continue
            val gy = reg.terrainHeightAt(sh.x, sh.z)
            val fx = cos(sh.entranceHeadingRad)
            val fz = sin(sh.entranceHeadingRad)
            val rx = -fz
            val rz = fx
            when (sh.kind) {
                FaunaShelterKind.RABBIT_BURROW -> {
                    // Excavated earth apron + grassy turf dome + dark arched burrow mouth + exposed root brow
                    pushFlatDiscDiamond(true, sh.x + fx * 0.42f, gy + 0.02f, sh.z + fz * 0.42f, 0.44f, 0xFF7D6248.toInt())
                    pushEllipsoid3DGl(true, sh.x - fx * 0.14f, gy + 0.12f, sh.z - fz * 0.14f, sh.radiusM * 0.85f, 0.40f, sh.radiusM * 0.78f, 0xFF594433.toInt(), 8, 4)
                    pushEllipsoid3DGl(true, sh.x - fx * 0.14f, gy + 0.30f, sh.z - fz * 0.14f, sh.radiusM * 0.72f, 0.20f, sh.radiusM * 0.66f, 0xFF3F6A3B.toInt(), 8, 3)
                    pushEllipsoid3DGl(true, sh.x + fx * 0.24f, gy + 0.16f, sh.z + fz * 0.24f, 0.21f, 0.20f, 0.16f, 0xFF14110F.toInt(), 6, 3)
                    pushTaperedPrism3D(true, sh.x + fx * 0.22f - rx * 0.26f, gy + 0.12f, sh.z + fz * 0.22f - rz * 0.26f, sh.x + fx * 0.28f + rx * 0.26f, gy + 0.36f, sh.z + fz * 0.28f + rz * 0.26f, 0.048f, 0.036f, 0xFF6B4C35.toInt())
                }
                FaunaShelterKind.DEER_BED -> {
                    // Raised moss & bracken-fern outer bolster ring + pressed golden pine-needle oval
                    pushEllipsoid3DGl(true, sh.x, gy + 0.04f, sh.z, sh.radiusM, 0.10f, sh.radiusM * 0.82f, 0xFF3A6032.toInt(), 10, 3)
                    pushEllipsoid3DGl(true, sh.x, gy + 0.055f, sh.z, sh.radiusM * 0.76f, 0.055f, sh.radiusM * 0.60f, 0xFF8C6B43.toInt(), 10, 2)
                    for (k in 0 until 6) {
                        val a = k * 1.047f + 0.3f
                        val bx = sh.x + cos(a) * sh.radiusM * 0.90f
                        val bz = sh.z + sin(a) * sh.radiusM * 0.74f
                        pushTaperedPrism3D(true, bx, gy + 0.06f, bz, bx + cos(a) * 0.22f, gy + 0.22f, bz + sin(a) * 0.22f, 0.025f, 0.008f, 0xFF4D7C3C.toInt())
                    }
                }
                FaunaShelterKind.FOX_DEN -> {
                    // Slanted basalt slab overhang + root buttresses + dark sheltered earth chamber
                    pushCragRockGl(sh.x - fx * 0.10f, gy + 0.42f, sh.z - fz * 0.10f, 0.82f, 0.34f, 0.68f, 0xFF475569.toInt())
                    pushTaperedPrism3D(true, sh.x - rx * 0.56f, gy, sh.z - rz * 0.56f, sh.x - rx * 0.22f, gy + 0.52f, sh.z - rz * 0.22f, 0.065f, 0.042f, 0xFF5D4037.toInt())
                    pushTaperedPrism3D(true, sh.x + rx * 0.56f, gy, sh.z + rz * 0.56f, sh.x + rx * 0.22f, gy + 0.52f, sh.z + rz * 0.22f, 0.065f, 0.042f, 0xFF5D4037.toInt())
                    pushEllipsoid3DGl(true, sh.x + fx * 0.24f, gy + 0.18f, sh.z + fz * 0.24f, 0.28f, 0.22f, 0.22f, 0xFF171311.toInt(), 6, 3)
                    pushFlatDiscDiamond(true, sh.x + fx * 0.54f, gy + 0.02f, sh.z + fz * 0.54f, 0.48f, 0xFF6B533E.toInt())
                }
                FaunaShelterKind.HOLLOW_LOG_ROOST -> {
                    val x0 = sh.x - fx * 0.72f; val z0 = sh.z - fz * 0.72f
                    val x1 = sh.x + fx * 0.72f; val z1 = sh.z + fz * 0.72f
                    pushTaperedPrism3D(true, x0, gy + 0.24f, z0, x1, gy + 0.22f, z1, 0.28f, 0.25f, 0xFF5D4037.toInt())
                    pushEllipsoid3DGl(true, x1, gy + 0.22f, z1, 0.18f, 0.18f, 0.18f, 0xFF14100E.toInt(), 6, 3)
                    pushEllipsoid3DGl(true, sh.x, gy + 0.44f, sh.z, 0.34f, 0.08f, 0.22f, 0xFF4D7C0F.toInt(), 6, 2)
                }
            }
        }
    }

    private fun buildBouldersBushesPondLifeAndLeaves3D(reg: GroveFieldRegistry) {
        buildFaunaShelters3D(reg)
        GroveWorldInspectorAndMicroEcology.emitForestFloorMicroFaunaGl(
            sim = sim, reg = reg,
            emitEllipsoid = { op, cx, cy, cz, rx, ry, rz, col, lon, lat -> pushEllipsoid3DGl(op, cx, cy, cz, rx, ry, rz, col, lon, lat) },
            emitPrism = { op, x0, y0, z0, x1, y1, z1, r0, r1, col -> pushTaperedPrism3D(op, x0, y0, z0, x1, y1, z1, r0, r1, col) },
            emitPoint = { x, y, z, col, sz -> pushPoint(x, y, z, col, sz) },
        )
        // 1. 3D Sculpted Faceted Basalt Outcrop Boulders + North-Side Bryophyte Moss / Snow Accumulation Caps
        val boulderSnow = if (SenviaNoaaBiomeAndWorldManager.canExperienceWinterSnow()) {
            SenviaNoaaBiomeAndWorldManager.dynamicSnowAccumulation01
        } else {
            0f
        }
        for (i in sim.volumetricCycle.basaltBoulders.indices) {
            val rk = sim.volumetricCycle.basaltBoulders[i]
            if (!isSphereInFrustumGl(rk.x, rk.z, rk.radiusX + 1.8f)) continue
            val gy = reg.terrainHeightAt(rk.x, rk.z)
            val isCliffCrag = (rk.radiusY >= 0.85f || rk.radiusX >= 0.95f)
            // Soft ambient-occlusion ground-contact shadow disc grounding every boulder/crag on the terrain
            val bShR = (max(rk.radiusX, rk.radiusZ) * 1.18f).coerceIn(0.32f, 3.2f)
            pushFlatDiscDiamond(false, rk.x, gy + 0.016f, rk.z, bShR, 0x48050D12)
            if (isCliffCrag) {
                // Multi-tiered sculpted basalt cliff face / monumental boulder with broad talus base & stepped crag ledge!
                pushCragRockGl(rk.x, gy + rk.radiusY * 0.28f, rk.z, rk.radiusX * 1.12f, rk.radiusY * 0.44f, rk.radiusZ * 1.10f, 0xFF334155.toInt())
                pushCragRockGl(rk.x + rk.radiusX * 0.08f, gy + rk.radiusY * 0.64f, rk.z - rk.radiusZ * 0.06f, rk.radiusX * 0.82f, rk.radiusY * 0.46f, rk.radiusZ * 0.80f, 0xFF475569.toInt())
                pushCragRockGl(rk.x - rk.radiusX * 0.18f, gy + rk.radiusY * 0.44f, rk.z + rk.radiusZ * 0.16f, rk.radiusX * 0.56f, rk.radiusY * 0.36f, rk.radiusZ * 0.54f, 0xFF3E4C5E.toInt())
            } else {
                pushCragRockGl(rk.x, gy + rk.radiusY * 0.36f, rk.z, rk.radiusX, rk.radiusY * 0.72f, rk.radiusZ, 0xFF475569.toInt())
            }
            if (boulderSnow > 0.14f) {
                val capScale = (0.48f + 0.44f * boulderSnow).coerceAtMost(0.94f)
                val capThick = (0.12f + 0.26f * boulderSnow) * rk.radiusY.coerceAtMost(1.2f)
                pushEllipsoid3DGl(
                    true,
                    rk.x,
                    gy + rk.radiusY * (if (isCliffCrag) 0.96f else 0.78f) + capThick * 0.30f,
                    rk.z,
                    rk.radiusX * capScale * (if (isCliffCrag) 0.72f else 1.0f),
                    capThick,
                    rk.radiusZ * capScale * (if (isCliffCrag) 0.72f else 1.0f),
                    0xFFEAF3FF.toInt(),
                    5,
                    2,
                )
            } else if (rk.northMossCoverage > 0.35f) {
                pushFlatDiscDiamond(true, rk.x, gy + rk.radiusY * (if (isCliffCrag) 1.04f else 0.88f), rk.z - rk.radiusZ * 0.14f, rk.radiusX * (if (isCliffCrag) 0.62f else 0.52f), 0xFF4D7C0F.toInt())
            }
        }

        // 2. Dense Natural Multi-Species Woodland Understory Brush (Salal, Huckleberry, Thimbleberry, Sword Ferns, Oregon Grape, Wild Azalea)
        val goldenAngle = 2.3999631f
        for (i in sim.floraAndCollisions.woodlandBushes.indices) {
            val b = sim.floraAndCollisions.woodlandBushes[i]
            if (!isSphereInFrustumGl(b.x, b.z, b.crownRadiusM + 1.2f)) continue
            val bDistSq = (b.x - eyeX) * (b.x - eyeX) + (b.z - eyeZ) * (b.z - eyeZ)
            val isFern = (b.species == WoodlandBushSpecies.SWORD_FERN_ROSETTE)
            val caneCount = if (bDistSq < 15f * 15f) (if (isFern) 12 else 11) else if (bDistSq < 28f * 28f) 7 else 4
            val gy = reg.terrainHeightAt(b.x, b.z)
            val leanX = b.pushLeanX * 0.24f
            val leanZ = b.pushLeanZ * 0.24f
            for (k in 0 until caneCount) {
                val frac = (k + 0.5f) / caneCount.toFloat()
                val az = b.seedPhase + k * goldenAngle
                val radDist = b.crownRadiusM * (if (isFern) (0.45f + 0.65f * frac) else (0.28f + 0.76f * sqrt(frac)))
                val dxW = cos(az) * radDist + leanX
                val dzW = sin(az) * radDist + leanZ
                val domeY = gy + b.heightM * (if (isFern) (0.55f + 0.45f * sin(frac * PI.toFloat())) else (0.26f + 0.56f * (1.0f - 0.54f * frac)))
                val leafSprigR = b.crownRadiusM * (if (isFern) 0.26f else (0.23f - 0.05f * frac))
                val midX = b.x + dxW * 0.52f
                val midY = gy + (domeY - gy) * (if (isFern) 0.72f else 0.54f)
                val midZ = b.z + dzW * 0.52f
                val stemCol = if (isFern) b.species.deepFoliageArgb else 0xFF5D4037.toInt()
                pushTaperedPrism3D(
                    true,
                    b.x + cos(az) * 0.03f, gy + 0.02f, b.z + sin(az) * 0.03f,
                    midX, midY, midZ,
                    if (isFern) 0.018f else 0.026f, if (isFern) 0.012f else 0.017f, stemCol,
                )
                if (bDistSq < 22f * 22f) {
                    pushTaperedPrism3D(
                        true,
                        midX, midY, midZ,
                        b.x + dxW, domeY, b.z + dzW,
                        if (isFern) 0.012f else 0.017f, 0.008f, stemCol,
                    )
                }
                val domeCol = when (k % 3) {
                    0 -> b.species.sunlitFoliageArgb
                    1 -> b.species.midFoliageArgb
                    else -> b.species.deepFoliageArgb
                }
                pushDispersedLeafSprigGl(b.x + dxW, domeY, b.z + dzW, leafSprigR, az, domeCol)
                // Botanical berries or woodland blossoms on close-range shrubs
                if (!isFern && bDistSq < 14f * 14f && (k % 3) == 0) {
                    pushEllipsoid3DGl(
                        true,
                        b.x + dxW * 1.04f, domeY + 0.03f, b.z + dzW * 1.04f,
                        0.036f, 0.032f, 0.036f, b.species.berryOrBloomArgb, 4, 2,
                    )
                }
            }
        }

        // 2B. Dense Surrounding Forest Perimeter Wall & Narrow Walkable Trail Corridors (frustum-culled + distance LOD!)
        val extXGl = reg.worldExtentX()
        val extZGl = reg.worldExtentZ()
        val midXGl = extXGl * 0.5f
        val midZGl = extZGl * 0.5f
        val biomeNow = SenviaNoaaBiomeAndWorldManager.activeBiome
        val snowFracGl = if (SenviaNoaaBiomeAndWorldManager.canExperienceWinterSnow()) {
            SenviaNoaaBiomeAndWorldManager.dynamicSnowAccumulation01
        } else {
            0f
        }
        for (pIdx in 0 until 104) {
            val edgeSide = pIdx and 3
            val ringIdx = (pIdx / 4) and 1
            val alongSlot = pIdx / 8
            val along = (alongSlot + (if (ringIdx == 1) 0.5f else 0.0f)) / 13.0f
            val jitter = (((pIdx * 29) % 19) / 19f)
            val depthM = if (ringIdx == 0) (0.25f + jitter * 1.10f) else (1.35f + jitter * 2.05f)
            val wx = when (edgeSide) {
                0, 1 -> (0.35f + along * (extXGl - 0.70f)).coerceIn(0.25f, extXGl - 0.25f)
                2 -> depthM
                else -> extXGl - depthM
            }
            val wz = when (edgeSide) {
                0 -> depthM
                1 -> extZGl - depthM
                else -> (0.35f + along * (extZGl - 0.70f)).coerceIn(0.25f, extZGl - 0.25f)
            }
            if (!isSphereInFrustumGl(wx, wz, 3.2f)) continue
            // Leave walkable gateway corridors (±2.65 m) matching the 4.6m overgrowth tunnel gateways
            if ((abs(wx - midXGl) < 2.65f && (wz < 4.5f || wz > extZGl - 4.5f)) ||
                (abs(wz - midZGl) < 2.65f && (wx < 4.5f || wx > extXGl - 4.5f))
            ) {
                continue
            }
            val wd = reg.waterDepthAt(wx, wz)
            if (wd > 0.35f) continue
            val gy = reg.terrainHeightAt(wx, wz)
            val pDistSq = (wx - eyeX) * (wx - eyeX) + (wz - eyeZ) * (wz - eyeZ)
            val isTallTree = (ringIdx == 0 || (pIdx % 3 != 0))
            val rawCol = when {
                biomeNow.isAridDesert -> 0xFF5E7B48.toInt()
                biomeNow == GroveBiomeEnvironment.KYOTO_BAMBOO_GROVE -> 0xFF3B7D34.toInt()
                biomeNow == GroveBiomeEnvironment.TROPICAL_JUNGLE_PYRAMID -> 0xFF1D5D2A.toInt()
                else -> if ((pIdx and 1) == 0) 0xFF1F522B.toInt() else 0xFF2B6334.toInt()
            }
            val tipCol = SenviaNoaaBiomeAndWorldManager.ecotoneBlendColorArgb(rawCol, wx, wz, extXGl, extZGl)
            if (isTallTree) {
                val pDistM = sqrt(pDistSq)
                val highDet = pDistM < 18.0f
                val midDet = pDistM < 28.0f
                val treeH = if (biomeNow.isAridDesert) (1.1f + 1.7f * jitter) else (1.1f + 2.8f * jitter)
                when {
                    biomeNow == GroveBiomeEnvironment.KYOTO_BAMBOO_GROVE -> {
                        // Cluster of 2-3 gently curving segmented jade Moso bamboo culms + feathery sprays
                        val culms = if (highDet) 3 else 2
                        for (c in 0 until culms) {
                            val azC = pIdx * 1.3f + c * 2.1f
                            val ox = cos(azC) * 0.24f; val oz = sin(azC) * 0.24f
                            val leanX = cos(azC + 0.4f) * (0.45f + 0.25f * jitter)
                            val leanZ = sin(azC + 0.4f) * (0.45f + 0.25f * jitter)
                            val hC = treeH * (0.86f + 0.14f * ((c + pIdx) % 3) / 2f)
                            val mx = wx + ox + leanX * 0.45f; val mz = wz + oz + leanZ * 0.45f
                            pushTaperedPrism3D(true, wx + ox, gy, wz + oz, mx, gy + hC * 0.52f, mz, 0.085f, 0.068f, 0xFF4D8A38.toInt())
                            pushTaperedPrism3D(true, mx, gy + hC * 0.52f, mz, wx + ox + leanX, gy + hC, wz + oz + leanZ, 0.068f, 0.042f, 0xFF5FA145.toInt())
                            val sprCnt = if (highDet) 3 else 2
                            for (sp in 0 until sprCnt) {
                                val sf = 0.62f + sp * 0.18f
                                val spX = wx + ox + leanX * sf; val spY = gy + hC * sf; val spZ = wz + oz + leanZ * sf
                                pushDispersedLeafSprigGl(spX + cos(azC + sp * 2.1f) * 0.42f, spY, spZ + sin(azC + sp * 2.1f) * 0.42f, 0.72f, azC + sp, tipCol)
                            }
                        }
                    }
                    biomeNow.isAridDesert -> {
                        // Ribbed desert saguaro with curved side arms
                        pushTaperedPrism3D(true, wx, gy, wz, wx, gy + treeH, wz, 0.26f, 0.20f, 0xFF4E7A44.toInt())
                        if (midDet) {
                            for (arm in intArrayOf(-1, 1)) {
                                val az = pIdx * 0.7f + arm * 1.57f
                                val ax = wx + cos(az) * 0.62f; val azW = wz + sin(az) * 0.62f
                                val baseY = gy + treeH * (if (arm < 0) 0.44f else 0.56f)
                                pushTaperedPrism3D(true, wx, baseY, wz, ax, baseY + 0.18f, azW, 0.14f, 0.13f, 0xFF4E7A44.toInt())
                                pushTaperedPrism3D(true, ax, baseY + 0.18f, azW, ax, baseY + treeH * 0.34f, azW, 0.13f, 0.11f, 0xFF5A8A4E.toInt())
                            }
                        }
                    }
                    biomeNow == GroveBiomeEnvironment.PNW_SANCTUARY_FOREST ||
                        biomeNow == GroveBiomeEnvironment.ALPINE_MOUNTAIN_RIVER ||
                        biomeNow == GroveBiomeEnvironment.PATAGONIA_GLACIAL_FJORD -> {
                        // Irregular conifer with slightly curved flared trunk, pointed apical spire & asymmetric sweeping boughs
                        val leanX = sin(pIdx * 1.9f) * 0.32f; val leanZ = cos(pIdx * 1.7f) * 0.32f
                        pushTaperedPrism3D(true, wx, gy, wz, wx + leanX * 0.45f, gy + treeH * 0.52f, wz + leanZ * 0.45f, 0.28f, 0.15f, 0xFF473324.toInt())
                        pushTaperedPrism3D(true, wx + leanX * 0.45f, gy + treeH * 0.52f, wz + leanZ * 0.45f, wx + leanX, gy + treeH, wz + leanZ, 0.15f, 0.03f, 0xFF473324.toInt())
                        val tiers = if (highDet) 5 else if (midDet) 3 else 2
                        for (tier in 0 until tiers) {
                            val tf = tier.toFloat() / max(1, tiers - 1).toFloat()
                            val ty = gy + treeH * (0.26f + tf * 0.66f)
                            val bLen = (2.15f - tf * 1.48f).coerceAtLeast(0.45f)
                            val subLobes = if (highDet) 3 else 2
                            for (sl in 0 until subLobes) {
                                val az = pIdx * 2.39996f + tier * 1.9f + sl * 2.094f
                                val lx = wx + leanX * tf + cos(az) * bLen * 0.55f
                                val lz = wz + leanZ * tf + sin(az) * bLen * 0.55f
                                pushTaperedPrism3D(true, wx + leanX * tf, ty + 0.12f, wz + leanZ * tf, lx, ty - 0.16f, lz, 0.08f, 0.025f, 0xFF4E3929.toInt())
                                pushEllipsoid3DGl(true, lx, ty - 0.12f, lz, bLen * 0.62f, 0.42f - tf * 0.12f, bLen * 0.54f, tipCol, 5, 2)
                                if (snowFracGl > 0.15f && sl == 0) {
                                    pushEllipsoid3DGl(true, lx, ty + 0.10f, lz, bLen * 0.50f, 0.18f, bLen * 0.44f, 0xFFEAF3FF.toInt(), 5, 2)
                                }
                            }
                        }
                    }
                    else -> {
                        // Forked broadleaf / jungle / swamp / meadow with asymmetric dappled cloud-foliage clusters
                        val forkY = gy + treeH * 0.42f
                        pushTaperedPrism3D(true, wx, gy, wz, wx, forkY, wz, 0.28f, 0.16f, 0xFF4E3A2B.toInt())
                        val limbs = if (highDet) 3 else 2
                        for (lb in 0 until limbs) {
                            val az = pIdx * 1.7f + lb * 2.094f
                            val lTopX = wx + cos(az) * (1.25f + 0.45f * jitter)
                            val lTopY = gy + treeH * (0.76f + 0.16f * ((lb + pIdx) % 2))
                            val lTopZ = wz + sin(az) * (1.25f + 0.45f * jitter)
                            pushTaperedPrism3D(true, wx, forkY, wz, lTopX, lTopY, lTopZ, 0.12f, 0.05f, 0xFF5A4232.toInt())
                            pushEllipsoid3DGl(true, lTopX, lTopY + 0.15f, lTopZ, 1.35f, 0.68f, 1.25f, tipCol, 5, 2)
                            if (snowFracGl > 0.15f) {
                                pushEllipsoid3DGl(true, lTopX, lTopY + 0.52f, lTopZ, 1.05f, 0.26f, 0.98f, 0xFFEAF3FF.toInt(), 5, 2)
                            }
                        }
                    }
                }
            } else {
                val clumpH = 0.95f + 0.85f * ((pIdx % 5) / 4f)
                for (cane in 0 until 3) {
                    val az = pIdx * 1.7f + cane * 2.094f
                    val tipX = wx + cos(az) * 0.44f
                    val tipY = gy + clumpH * (0.72f + cane * 0.14f)
                    val tipZ = wz + sin(az) * 0.44f
                    pushTaperedPrism3D(true, wx, gy, wz, tipX, tipY, tipZ, 0.032f, 0.014f, 0xFF543C2D.toInt())
                    pushDispersedLeafSprigGl(tipX, tipY, tipZ, 0.38f, az, tipCol)
                }
            }
        }

        // 3. Reflecting Pond Lily Pads, Pacific Chorus Frogs & Swimming Koi/Rainbow Trout
        val frogs = sim.pondFrogSystem
        for (p in 0 until SanctuaryPondFrogSystem.LILY_PAD_COUNT) {
            val px = frogs.padX[p]; val pz = frogs.padZ[p]
            val py = reg.terrainHeightAt(px, pz) + reg.waterDepthAt(px, pz) + 0.025f
            pushFlatDiscDiamond(true, px, py, pz, frogs.padRadiusM[p].coerceAtLeast(0.16f), 0xFF2E7D32.toInt())
            if (frogs.padHasLotus[p]) {
                pushFlatDiscDiamond(true, px, py + 0.03f, pz, 0.08f, 0xFFF48FB1.toInt())
            }
        }
        val tSecPond = sim.solver.simTimeSec
        var cc0FrogsEmitted = 0
        for (f in 0 until SanctuaryPondFrogSystem.FROG_COUNT) {
            val fx = frogs.frogX[f]; val fy = frogs.frogY[f]; val fz = frogs.frogZ[f]
            val hdg = frogs.frogHeading[f]
            val distSq = (fx - eyeX) * (fx - eyeX) + (fz - eyeZ) * (fz - eyeZ)
            if (distSq <= 400f && cc0FrogsEmitted < 4) {
                val hopExt = if (frogs.frogHopProgress[f] >= 0f) sin(frogs.frogHopProgress[f].coerceIn(0f, 1f) * PI.toFloat()) else 0f
                GroveCc0ArticulatedFaunaMeshes.emitRigidCc0FrogWorldTriangles(
                    fx, fy, fz, hdg, hopExt, frogs.frogMorphBronze[f],
                ) { vBuf, cBuf ->
                    pushSmoothCc0TriangleGl(vBuf, cBuf)
                }
                cc0FrogsEmitted++
            } else {
                val fCol = if (frogs.frogMorphBronze[f]) 0xFF8D6E63.toInt() else 0xFF4CAF50.toInt()
                val fdx = sin(hdg); val fdz = cos(hdg)
                val rxF = fdz; val rzF = -fdx
                pushEllipsoid3DGl(true, fx, fy + 0.036f, fz, 0.055f, 0.034f, 0.068f, fCol, 4, 2)
                pushEllipsoid3DGl(true, fx + fdx * 0.055f, fy + 0.050f, fz + fdz * 0.055f, 0.036f, 0.026f, 0.038f, fCol, 4, 2)
                for (sLeg in intArrayOf(-1, 1)) {
                    pushTaperedPrism3D(true, fx - fdx * 0.035f + rxF * sLeg * 0.032f, fy + 0.028f, fz - fdz * 0.035f + rzF * sLeg * 0.032f, fx - fdx * 0.075f + rxF * sLeg * 0.052f, fy + 0.012f, fz - fdz * 0.075f + rzF * sLeg * 0.052f, 0.016f, 0.008f, fCol)
                    pushEllipsoid3DGl(true, fx + fdx * 0.062f + rxF * sLeg * 0.020f, fy + 0.064f, fz + fdz * 0.062f + rzF * sLeg * 0.020f, 0.008f, 0.008f, 0.008f, 0xFFE6C23E.toInt(), 4, 2)
                }
            }
        }

        val fish = sim.pondFishSystem
        for (k in 0 until SanctuaryPondFishSystem.MAX_FISH) {
            val kx = fish.fx[k]; val kz = fish.fz[k]
            val wd = reg.waterDepthAt(kx, kz)
            if (wd > 0.06f) {
                val ky = reg.terrainHeightAt(kx, kz) + wd * 0.55f
                val kh = fish.fHeading[k]
                val fwdFx = cos(kh); val fwdFz = sin(kh)
                val rxFish = -fwdFz; val rzFish = fwdFx
                val sway = sin(tSecPond * 6.4f + k * 1.9f) * 0.024f
                val fCol = fish.fPalette[k]
                val noseX = kx + fwdFx * 0.14f; val noseZ = kz + fwdFz * 0.14f
                val midX = kx + rxFish * sway * 0.45f; val midZ = kz + rzFish * sway * 0.45f
                val pedX = kx - fwdFx * 0.12f - rxFish * sway; val pedZ = kz - fwdFz * 0.12f - rzFish * sway
                val tailX = kx - fwdFx * 0.21f - rxFish * sway * 1.45f; val tailZ = kz - fwdFz * 0.21f - rzFish * sway * 1.45f
                pushTaperedPrism3D(true, noseX, ky, noseZ, midX, ky + 0.006f, midZ, 0.024f, 0.044f, fCol)
                pushTaperedPrism3D(true, midX, ky + 0.006f, midZ, pedX, ky, pedZ, 0.042f, 0.016f, fCol)
                pushTriAutoNormal(true, midX + fwdFx * 0.04f, ky + 0.036f, midZ + fwdFz * 0.04f, fCol, pedX, ky + 0.018f, pedZ, fCol, midX - fwdFx * 0.02f, ky + 0.068f, midZ - fwdFz * 0.02f, fCol)
                pushQuadAutoNormal(true, pedX, ky + 0.012f, pedZ, fCol, tailX, ky + 0.045f, tailZ, fCol, tailX + fwdFx * 0.025f, ky, tailZ + fwdFz * 0.025f, fCol, tailX, ky - 0.042f, tailZ, fCol)
            }
        }

        // 4. Wind-Advected 3D Fluttering Falling Autumn Leaves
        val leaves = sim.windFallingLeaves
        for (l in 0 until 48) {
            val lx = leaves.lx[l]; val ly = leaves.ly[l]; val lz = leaves.lz[l]
            if (lx > 0.1f && lz > 0.1f) {
                pushFlatDiscDiamond(true, lx, ly + 0.02f, lz, 0.065f, leaves.lColor[l])
            }
        }

        // 4B. Contact Burst Particles (bush leaf rustles, clover petal motes, impact dust puffs & water splash drops)
        for (pt in sim.floraAndCollisions.particles) {
            if (!pt.active) continue
            val u = (pt.ageSec / pt.maxAgeSec.coerceAtLeast(0.1f)).coerceIn(0f, 1f)
            val a = ((1f - u * u) * Color.alpha(pt.argb)).toInt().coerceIn(28, 255)
            val col = (pt.argb and 0x00FFFFFF) or (a shl 24)
            when (pt.kind) {
                ContactEffectKind.BUSH_LEAF_RUSTLE,
                ContactEffectKind.CLOVER_PETAL_MOTE -> {
                    pushFlatDiscDiamond(false, pt.x, pt.y, pt.z, (pt.radiusM * 1.45f).coerceAtLeast(0.032f), col)
                }
                ContactEffectKind.IMPACT_DUST_PUFF,
                ContactEffectKind.WATER_SPLASH_DROP -> {
                    pushPoint(pt.x, pt.y, pt.z, col, (5.8f * (1f - u * 0.45f)).coerceAtLeast(2.4f))
                }
            }
        }

        // 5. Optional 3D Coupled Navier-Stokes Wind Streamlines across the Grove
        if (showStreamlines) {
            val extX = reg.worldExtentX()
            val extZ = reg.worldExtentZ()
            for (gx in 1..5) {
                for (gz in 1..5) {
                    val wx = extX * (gx / 6.0f)
                    val wz = extZ * (gz / 6.0f)
                    val wy = reg.terrainHeightAt(wx, wz) + 1.45f
                    sim.solver.sampleVelocityWorld(wx, wy, wz, windGlSample)
                    val ex = wx + windGlSample[0] * 1.35f
                    val ey = wy + windGlSample[1] * 1.35f
                    val ez = wz + windGlSample[2] * 1.35f
                    pushTaperedPrism3D(false, wx, wy, wz, ex, ey, ez, 0.035f, 0.012f, 0x9938F8FF.toInt())
                }
            }
        }
    }

    private fun buildShaderProgram(vsSrc: String, fsSrc: String): Int {
        val vs = compileShader(GLES20.GL_VERTEX_SHADER, vsSrc)
        val fs = compileShader(GLES20.GL_FRAGMENT_SHADER, fsSrc)
        if (vs == 0 || fs == 0) return 0
        val prog = GLES20.glCreateProgram()
        if (prog == 0) return 0
        GLES20.glAttachShader(prog, vs)
        GLES20.glAttachShader(prog, fs)
        GLES20.glLinkProgram(prog)
        val linkStatus = IntArray(1)
        GLES20.glGetProgramiv(prog, GLES20.GL_LINK_STATUS, linkStatus, 0)
        if (linkStatus[0] == 0) {
            GLES20.glDeleteProgram(prog)
            return 0
        }
        return prog
    }

    private fun compileShader(type: Int, src: String): Int {
        val sh = GLES20.glCreateShader(type)
        if (sh == 0) return 0
        GLES20.glShaderSource(sh, src)
        GLES20.glCompileShader(sh)
        val status = IntArray(1)
        GLES20.glGetShaderiv(sh, GLES20.GL_COMPILE_STATUS, status, 0)
        if (status[0] == 0) {
            GLES20.glDeleteShader(sh)
            return 0
        }
        return sh
    }
}
