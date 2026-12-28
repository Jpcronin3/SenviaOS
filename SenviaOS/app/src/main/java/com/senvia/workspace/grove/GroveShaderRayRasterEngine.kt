package com.senvia.workspace.grove

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RadialGradient
import android.graphics.Rect
import android.graphics.RectF
import android.graphics.Shader
import java.util.Locale
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.exp
import kotlin.math.max
import kotlin.math.min
import kotlin.math.pow
import kotlin.math.roundToInt
import kotlin.math.sin
import kotlin.math.sqrt

/**
 * Active shader program selection combining the user's retrieved Keep & Drive shaders.
 */
enum class GroveShaderProgramMode(val label: String, val assetFile: String) {
    SDF_BLINN_GLAZE_RIM("Shader: SDF Glaze+Rim", "sdf_ceremonial_raymarch.frag.glsl"),
    CANOPY_GEOMETRIC_STATE("Shader: GeometricState WGSL", "geometric_state.wgsl"),
    RESONANCE_WEB_GLSL("Shader: ResonanceWeb GLSL", "senvia_resonance_fshader.glsl"),
    SANCTUARY_URP_AURA("Shader: Sanctuary URP", "sanctuary_ripple_stone.hlsl");

    fun nextMode(): GroveShaderProgramMode {
        val all = values()
        return all[(ordinal + 1) % all.size]
    }
}

/**
 * SenviaOS DisplayFidelity Protocol (`senvia_display_fidelity.hpp`) tone & chromatic profiles.
 * Defaults to `WARM_BALANCED` (`R=1.05, G=0.98, B=0.92, warmth=0.72, gamma=2.1, S-curve`).
 */
enum class GroveDisplayFidelityProfile(
    val label: String,
    val rGain: Float,
    val gGain: Float,
    val bGain: Float,
    val gamma: Float,
    val sCurveStrength: Float,
    val warmth: Float,
    val uvRevealBoost: Float,
) {
    WARM_BALANCED("Tone: Warm Balanced", 1.05f, 0.98f, 0.92f, 2.10f, 0.34f, 0.72f, 0.0f),
    COOL_NEUTRAL("Tone: Cool Neutral", 0.96f, 1.00f, 1.05f, 2.20f, 0.22f, 0.35f, 0.0f),
    HIGH_CONTRAST("Tone: High Contrast", 1.04f, 1.02f, 0.98f, 2.05f, 0.68f, 0.55f, 0.0f),
    SOFT_DIFFUSE("Tone: Soft Diffuse", 1.02f, 1.00f, 0.96f, 2.25f, 0.12f, 0.62f, 0.0f),
    UV_REVEAL("Tone: UV Glyph Reveal", 0.92f, 0.96f, 1.80f, 2.00f, 0.42f, 0.18f, 1.0f),
    EMOTIONAL_MAP("Tone: Emotional Trace", 1.10f, 0.94f, 1.08f, 2.12f, 0.38f, 0.66f, 0.35f);

    fun nextProfile(): GroveDisplayFidelityProfile {
        val all = values()
        return all[(ordinal + 1) % all.size]
    }
}

/**
 * Sanctuary Hall Light-Source Rig presets controlling which physical emitters are active.
 */
enum class GroveLightRigPreset(val label: String) {
    FULL_SANCTUARY_RIG("Lights: Sun+12 Candles+Lantern+Star"),
    SOLAR_AND_STEWARD_LANTERN("Lights: Sun+Steward Lantern"),
    TWILIGHT_CANDLE_VIGIL("Lights: 12 Candles+Glyph Star"),
    SOLAR_SKY_ONLY("Lights: Natural Sun+Sky");

    fun nextPreset(): GroveLightRigPreset {
        val all = values()
        return all[(ordinal + 1) % all.size]
    }
}

/**
 * Scroll of Rendering Fidelity — Mirror & Water Ray-Tracing Reflection Modes.
 */
enum class GroveRayTraceMirrorMode(val label: String) {
    RAY_TRACED_REFLECTIONS("RT: Full BVH Ray+Caustics"),
    PLANAR_MIRROR("RT: Planar Pond Mirror"),
    SCREEN_SPACE_SSR("RT: Screen-Space SSR"),
    SKY_CUBEMAP("RT: Sky CubeMap+Shadows"),
    SHADOWS_ONLY_FAST("RT: Fast Shadows Only");

    fun nextMode(): GroveRayTraceMirrorMode {
        val all = values()
        return all[(ordinal + 1) % all.size]
    }
}

/**
 * Fixed-Point Kinetic & Raster Engine Post-Scaling / Anti-Aliasing Modes.
 */
enum class GroveRasterEffectMode(val label: String) {
    SUPEREAGLE_2X_BLOOM("Raster: SuperEagle 2x+Bloom"),
    FXAA_LUMA_BLOOM("Raster: FXAA+Bloom+Fog"),
    TAA_TEMPORAL_ACCUM("Raster: TAA Temporal+Fog"),
    SHINBUASA_Q16_SCANLINE("Raster: Q16.16 Blitter");

    fun nextMode(): GroveRasterEffectMode {
        val all = values()
        return all[(ordinal + 1) % all.size]
    }
}

/**
 * Porter-Duff Compositing Operators (`VM_PD_CLEAR` .. `VM_PD_XOR`) for Algebraic Layer Fusion.
 */
enum class GrovePorterDuffOp(val opcode: Int) {
    PD_CLEAR(0x0),
    PD_SRC(0x1),
    PD_DST(0x2),
    PD_SRC_OVER(0x3),
    PD_PLUS_ADDITIVE(0xB),
}

data class RasterCompositorLayerDesc(
    val layerName: String,
    val op: GrovePorterDuffOp,
    val uniformAlpha255: Int,
    val nonZeroPixels: Boolean = true,
)

/**
 * Physical Light Emitter descriptor in World Coordinates (+X=East, +Y=Up, +Z=South).
 */
enum class GroveLightEmitterKind {
    DIRECTIONAL_SUN_MOON,
    SKY_CANOPY_HEMISPHERE,
    SANCTUARY_CANDLE_65W,
    PERIMETER_QUADRANT_CANDLE,
    STEWARD_TRAVELING_LANTERN,
    EIGHT_POINT_GLYPH_STAR,
    BIOLUMINESCENT_GLOWCAP,
}

data class GroveLightEmitter(
    val id: String,
    val kind: GroveLightEmitterKind,
    var x: Float,
    var y: Float,
    var z: Float,
    var dirX: Float,
    var dirY: Float,
    var dirZ: Float,
    var colorR: Float,
    var colorG: Float,
    var colorB: Float,
    var intensityWattsOrLux: Float,
    var radiusMeters: Float,
    var flickerFactor: Float = 1.0f,
    var castsRayShadows: Boolean = true,
    var active: Boolean = true,
)

/**
 * Dirty-Rectangle Merger (`DirtyRectMerger`) from SenviaOS Fixed-Point Rendering Architecture.
 * Coalesces overlapping or nearby dynamic light/ripple screen regions to minimize redundant raster blits.
 */
class GroveDirtyRectMerger(private val maxRects: Int = 16) {
    val rects = Array(maxRects) { Rect() }
    var count: Int = 0
        private set
    var mergedCountThisFrame: Int = 0
        private set

    fun clear() {
        count = 0
        mergedCountThisFrame = 0
    }

    fun markDirty(left: Int, top: Int, right: Int, bottom: Int, maxW: Int, maxH: Int) {
        val cl = left.coerceIn(0, maxW)
        val ct = top.coerceIn(0, maxH)
        val cr = right.coerceIn(0, maxW)
        val cb = bottom.coerceIn(0, maxH)
        if (cr <= cl || cb <= ct) return

        for (i in 0 until count) {
            val r = rects[i]
            if (cl <= r.right + 8 && cr >= r.left - 8 && ct <= r.bottom + 8 && cb >= r.top - 8) {
                r.left = min(r.left, cl)
                r.top = min(r.top, ct)
                r.right = max(r.right, cr)
                r.bottom = max(r.bottom, cb)
                mergedCountThisFrame += 1
                return
            }
        }
        if (count < maxRects) {
            rects[count].set(cl, ct, cr, cb)
            count += 1
        } else {
            val last = rects[maxRects - 1]
            last.left = min(last.left, cl)
            last.top = min(last.top, ct)
            last.right = max(last.right, cr)
            last.bottom = max(last.bottom, cb)
            mergedCountThisFrame += 1
        }
    }
}

/**
 * Algebraic Porter-Duff Layer Fusion Validator (`PdFusionValidator` from Keep note 2026-08-21).
 * Folds redundant transparent layers (`PD_DST`, `PD_SRC_OVER` with alpha == 0) and promotes opaque
 * `PD_SRC_OVER` (`alpha == 255`) to `PD_SRC` while pruning occluded lower layers.
 */
object GrovePorterDuffLayerFuser {
    fun fuseLayerStack(
        inputLayers: List<RasterCompositorLayerDesc>,
        outActiveStack: MutableList<RasterCompositorLayerDesc>,
    ): Int {
        outActiveStack.clear()
        var eliminatedOps = 0
        for (layer in inputLayers) {
            if (!layer.nonZeroPixels || layer.op == GrovePorterDuffOp.PD_DST) {
                eliminatedOps += 1
                continue
            }
            if (layer.op == GrovePorterDuffOp.PD_SRC_OVER && layer.uniformAlpha255 <= 0) {
                eliminatedOps += 1
                continue
            }
            if (layer.op == GrovePorterDuffOp.PD_CLEAR) {
                eliminatedOps += outActiveStack.size
                outActiveStack.clear()
                outActiveStack.add(layer)
                continue
            }
            if (layer.op == GrovePorterDuffOp.PD_SRC ||
                (layer.op == GrovePorterDuffOp.PD_SRC_OVER && layer.uniformAlpha255 >= 255)
            ) {
                eliminatedOps += outActiveStack.size
                outActiveStack.clear()
                outActiveStack.add(
                    if (layer.op == GrovePorterDuffOp.PD_SRC_OVER) {
                        layer.copy(op = GrovePorterDuffOp.PD_SRC)
                    } else {
                        layer
                    }
                )
                continue
            }
            outActiveStack.add(layer)
        }
        return eliminatedOps
    }
}

/**
 * Pure Math Functions for the Retrieved User Shaders (`teacup_gui.cpp` SDF Glaze/Rim,
 * `geometric_state.wgsl` SDF Angle Glyphs & Curvature Contact, `invariant_solver.wgsl`,
 * and `senvia_display_fidelity.hpp`).
 */
object GroveRetrievedShaderMath {
    const val PHI_GOLDEN: Float = 1.618034f

    /** Polynomial smooth-minimum `smin(d1, d2, k)` from `teacup_gui.cpp` SDF ray-marcher. */
    fun smoothMin(d1: Float, d2: Float, k: Float): Float {
        val kk = max(1.0e-4f, k)
        val h = (0.5f + 0.5f * (d2 - d1) / kk).coerceIn(0.0f, 1.0f)
        return (d2 * (1.0f - h) + d1 * h) - kk * h * (1.0f - h)
    }

    /**
     * Evaluates `teacup_gui.cpp` Ceremonial Glaze Blinn-Phong / Reflect + Fresnel Rim-Glow shading:
     *   diff = max(0, dot(n, L))
     *   rim  = pow(max(0, 1 - abs(dot(n, rd))), 2.0)
     *   spec = pow(max(0, dot(reflect(-L, n), -rd)), mix(64.0, 4.0, roughness))
     */
    fun evaluateCeremonialGlazeLighting(
        nx: Float, ny: Float, nz: Float,
        lx: Float, ly: Float, lz: Float,
        rdx: Float, rdy: Float, rdz: Float,
        roughness: Float,
        rimGlowStrength: Float,
        outDiffSpecRim: FloatArray,
    ) {
        val diff = max(0.0f, nx * lx + ny * ly + nz * lz)
        val nDotRd = nx * rdx + ny * rdy + nz * rdz
        val rimBase = max(0.0f, 1.0f - abs(nDotRd))
        val rim = rimBase * rimBase * rimGlowStrength

        val twoNdotL = 2.0f * (nx * lx + ny * ly + nz * lz)
        val rx = -lx + twoNdotL * nx
        val ry = -ly + twoNdotL * ny
        val rz = -lz + twoNdotL * nz
        val rDotV = max(0.0f, rx * (-rdx) + ry * (-rdy) + rz * (-rdz))
        val shininess = 64.0f + (4.0f - 64.0f) * roughness.coerceIn(0.0f, 1.0f)
        val spec = if (diff > 0.0f && rDotV > 0.0f) rDotV.pow(shininess) else 0.0f

        outDiffSpecRim[0] = 0.15f + 0.85f * diff
        outDiffSpecRim[1] = spec
        outDiffSpecRim[2] = rim
    }

    /** Exact WGSL `sdf_equilateral_triangle(p, r)` from `geometric_state.wgsl`. */
    fun sdfEquilateralTriangle(pxIn: Float, pyIn: Float, r: Float): Float {
        val k = 1.7320508f
        var ptx = abs(pxIn) - r
        var pty = pyIn + r / k
        if (ptx + k * pty > 0.0f) {
            val nx = (ptx - k * pty) * 0.5f
            val ny = (-k * ptx - pty) * 0.5f
            ptx = nx
            pty = ny
        }
        ptx -= ptx.coerceIn(-2.0f * r, 0.0f)
        val len = sqrt(ptx * ptx + pty * pty)
        val sgn = if (pty > 0.0f) 1.0f else if (pty < 0.0f) -1.0f else 0.0f
        return -len * sgn
    }

    /** Exact WGSL `sdf_diamond(p, r)` from `geometric_state.wgsl`. */
    fun sdfDiamond(px: Float, py: Float, r: Float): Float {
        return (abs(px) + abs(py)) - r
    }

    /** Exact WGSL `sdf_box(p, b)` from `geometric_state.wgsl`. */
    fun sdfBox(px: Float, py: Float, bx: Float, by: Float): Float {
        val dx = abs(px) - bx
        val dy = abs(py) - by
        val ox = max(dx, 0.0f)
        val oy = max(dy, 0.0f)
        return sqrt(ox * ox + oy * oy) + min(max(dx, dy), 0.0f)
    }

    /**
     * Classifies branch junction angle [deg] into `invariant_solver.wgsl` Angle Glyph IDs:
     * - ~90 deg -> Glyph 8 (Cyan Orthogonal Box)
     * - ~45 deg -> Glyph 7 (Amber Diamond)
     * - ~60 deg -> Glyph 6 (Emerald Equilateral Triangle)
     * - Curvature contact |kappa| > 0.05 -> Glyph 9 (Osculating Circle)
     */
    fun classifyBranchInvariantGlyph(angleDeg: Float, curvatureKappa: Float): Int {
        return when {
            abs(angleDeg - 90.0f) < 9.0f -> 8
            abs(angleDeg - 45.0f) < 8.5f -> 7
            abs(angleDeg - 60.0f) < 9.5f -> 6
            abs(curvatureKappa) > 0.08f -> 9
            else -> 0
        }
    }

    /**
     * Applies `DisplayFidelity` tone profile (`senvia_display_fidelity.hpp`):
     * Per-channel warmth balance (`rGain, gGain, bGain`), cubic S-curve contrast `t^2 * (3 - 2t)`,
     * and gamma shaping while clamping bloom-safe highlights.
     */
    fun applyDisplayFidelityPixel(
        rLin: Float,
        gLin: Float,
        bLin: Float,
        uvGlyphSignal: Float,
        profile: GroveDisplayFidelityProfile,
    ): Int {
        var r = (rLin * profile.rGain).coerceIn(0.0f, 1.5f)
        var g = (gLin * profile.gGain).coerceIn(0.0f, 1.5f)
        var b = (bLin * profile.bGain).coerceIn(0.0f, 1.5f)

        if (profile.uvRevealBoost > 0.01f && uvGlyphSignal > 0.01f) {
            val uv = (uvGlyphSignal * profile.uvRevealBoost).coerceIn(0.0f, 1.2f)
            r = (r + uv * 0.34f).coerceAtMost(1.5f)
            g = (g + uv * 0.52f).coerceAtMost(1.5f)
            b = (b + uv * 1.15f).coerceAtMost(1.5f)
        }

        r = r / (1.0f + 0.34f * r)
        g = g / (1.0f + 0.34f * g)
        b = b / (1.0f + 0.34f * b)

        val sMix = profile.sCurveStrength.coerceIn(0.0f, 1.0f)
        if (sMix > 0.001f) {
            val sr = r * r * (3.0f - 2.0f * r)
            val sg = g * g * (3.0f - 2.0f * g)
            val sb = b * b * (3.0f - 2.0f * b)
            r += (sr - r) * sMix
            g += (sg - g) * sMix
            b += (sb - b) * sMix
        }

        val invGamma = (2.2f / profile.gamma).coerceIn(0.85f, 1.18f)
        if (abs(invGamma - 1.0f) > 0.015f) {
            r = r.coerceIn(0f, 1f).pow(invGamma)
            g = g.coerceIn(0f, 1f).pow(invGamma)
            b = b.coerceIn(0f, 1f).pow(invGamma)
        }

        val ri = (r * 255.0f).roundToInt().coerceIn(0, 255)
        val gi = (g * 255.0f).roundToInt().coerceIn(0, 255)
        val bi = (b * 255.0f).roundToInt().coerceIn(0, 255)
        return (0xFF shl 24) or (ri shl 16) or (gi shl 8) or bi
    }
}

/**
 * 1. Physical Multi-Light-Source Vector Map (`GroveLightSourceRegistry`):
 * Maintains Sanctuary Grove's physical emitters and updates their world vectors, spectral temperatures,
 * convective airflow / breath-trace flicker, and solver temperature-delta emissive coupling every timestep.
 */
class GroveLightSourceRegistry {
    var lightRigPreset: GroveLightRigPreset = GroveLightRigPreset.FULL_SANCTUARY_RIG
    val emitters = ArrayList<GroveLightEmitter>(24)

    var primaryDirX: Float = 0.22f
        private set
    var primaryDirY: Float = 0.58f
        private set
    var primaryDirZ: Float = 0.78f
        private set
    var primaryColorR: Float = 1.00f
        private set
    var primaryColorG: Float = 0.94f
        private set
    var primaryColorB: Float = 0.84f
        private set
    var primaryIrradianceNorm: Float = 0.85f
        private set
    var isLunarDominant: Boolean = false
        private set

    var skyAmbientR: Float = 0.18f
        private set
    var skyAmbientG: Float = 0.26f
        private set
    var skyAmbientB: Float = 0.30f
        private set

    var activeEmitterCount: Int = 0
        private set
    var stewardLanternEnabled: Boolean = true

    fun seedCanonicalSanctuaryLights(registry: GroveFieldRegistry) {
        emitters.clear()
        val wx = registry.worldExtentX()
        val wz = registry.worldExtentZ()

        emitters.add(
            GroveLightEmitter(
                id = "sun_moon_directional",
                kind = GroveLightEmitterKind.DIRECTIONAL_SUN_MOON,
                x = wx * 0.5f, y = 12.0f, z = wz * 0.5f,
                dirX = 0.22f, dirY = 0.58f, dirZ = 0.78f,
                colorR = 1.0f, colorG = 0.94f, colorB = 0.84f,
                intensityWattsOrLux = 540f,
                radiusMeters = 32f,
                castsRayShadows = true,
            )
        )

        emitters.add(
            GroveLightEmitter(
                id = "canopy_stained_glass_sky",
                kind = GroveLightEmitterKind.SKY_CANOPY_HEMISPHERE,
                x = wx * 0.5f, y = 6.0f, z = wz * 0.5f,
                dirX = 0f, dirY = 1f, dirZ = 0f,
                colorR = 0.42f, colorG = 0.68f, colorB = 0.64f,
                intensityWattsOrLux = 120f,
                radiusMeters = 24f,
                castsRayShadows = false,
            )
        )

        val cX = wx * 0.24f
        val cZ = wz * 0.76f
        emitters.add(
            GroveLightEmitter(
                id = "sanctuary_candle_65w",
                kind = GroveLightEmitterKind.SANCTUARY_CANDLE_65W,
                x = cX, y = registry.terrainHeightAt(cX, cZ) + 0.55f, z = cZ,
                dirX = 0f, dirY = 1f, dirZ = 0f,
                colorR = 1.00f, colorG = 0.68f, colorB = 0.28f,
                intensityWattsOrLux = 65.0f,
                radiusMeters = 4.2f,
                castsRayShadows = true,
            )
        )

        emitters.add(
            GroveLightEmitter(
                id = "steward_brass_lantern",
                kind = GroveLightEmitterKind.STEWARD_TRAVELING_LANTERN,
                x = wx * 0.48f, y = 1.45f, z = wz * 0.78f,
                dirX = 0f, dirY = -0.25f, dirZ = -1f,
                colorR = 1.00f, colorG = 0.78f, colorB = 0.42f,
                intensityWattsOrLux = 34.0f,
                radiusMeters = 3.8f,
                castsRayShadows = true,
            )
        )

        val starX = wx * 0.50f
        val starZ = wz * 0.50f
        emitters.add(
            GroveLightEmitter(
                id = "eight_point_glyph_star",
                kind = GroveLightEmitterKind.EIGHT_POINT_GLYPH_STAR,
                x = starX, y = registry.terrainHeightAt(starX, starZ) + 0.42f, z = starZ,
                dirX = 0f, dirY = 1f, dirZ = 0f,
                colorR = 0.38f, colorG = 0.92f, colorB = 0.96f,
                intensityWattsOrLux = 28.0f,
                radiusMeters = 3.4f,
                castsRayShadows = false,
            )
        )

        // Scattered perimeter quadrant lamps removed — only natural bioluminescent glowcap fungi remain outdoors!
        val glowCoords = arrayOf(
            floatArrayOf(0.19f, 0.35f),
            floatArrayOf(0.35f, 0.69f),
            floatArrayOf(0.78f, 0.43f),
        )
        for (g in glowCoords.indices) {
            val gx = wx * glowCoords[g][0]
            val gz = wz * glowCoords[g][1]
            emitters.add(
                GroveLightEmitter(
                    id = "glowcap_node_${g + 1}",
                    kind = GroveLightEmitterKind.BIOLUMINESCENT_GLOWCAP,
                    x = gx, y = registry.terrainHeightAt(gx, gz) + 0.16f, z = gz,
                    dirX = 0f, dirY = 1f, dirZ = 0f,
                    colorR = 0.30f, colorG = 0.96f, colorB = 0.76f,
                    intensityWattsOrLux = 9.5f,
                    radiusMeters = 1.65f,
                    castsRayShadows = false,
                )
            )
        }
    }

    fun updateLightSources(
        registry: GroveFieldRegistry,
        solar: SolarTraversalTracker,
        sky: RelativeSpaceSkyCloudSystem,
        vol: VolumetricMatterAndTrophicSystem,
        steward: StewardTraversalState,
        sanctuaryCandleLit: Boolean,
        lunarPhase: Float,
        emissiveCoupling: Float,
        ambientTempC: Float,
        avgTempC: Float,
        simTimeSec: Float,
    ) {
        if (emitters.isEmpty()) {
            seedCanonicalSanctuaryLights(registry)
        }

        val rhoRatio = (vol.meanAirDensityKgM3 / 1.204f).coerceIn(0.8f, 2.4f)
        val rig = lightRigPreset
        val forceTwilight = (rig == GroveLightRigPreset.TWILIGHT_CANDLE_VIGIL)

        if (solar.sunAboveHorizon && !forceTwilight) {
            isLunarDominant = false
            primaryDirX = solar.sunDirX
            primaryDirY = max(0.08f, solar.sunDirY)
            primaryDirZ = solar.sunDirZ
            val dLen = sqrt(primaryDirX * primaryDirX + primaryDirY * primaryDirY + primaryDirZ * primaryDirZ).coerceAtLeast(1e-4f)
            primaryDirX /= dLen
            primaryDirY /= dLen
            primaryDirZ /= dLen

            val airMass = (1.0f / max(0.11f, solar.sunDirY)).coerceIn(1.0f, 7.5f)
            val tauB = 0.14f * rhoRatio * airMass
            val tauG = 0.065f * rhoRatio * airMass
            val tauR = 0.028f * rhoRatio * airMass
            val cloudT = sky.cloudOpticalTransmission.coerceIn(0.18f, 1.0f)

            primaryColorR = (exp(-tauR) * 1.06f).coerceIn(0.35f, 1.15f)
            primaryColorG = (exp(-tauG) * 1.00f).coerceIn(0.24f, 1.05f)
            primaryColorB = (exp(-tauB) * 0.96f).coerceIn(0.14f, 1.00f)
            primaryIrradianceNorm = ((solar.clearSkyBeamWPerM2 * cloudT) / 700.0f).coerceIn(0.10f, 1.05f)
        } else {
            isLunarDominant = true
            val moonAng = lunarPhase * 2.0f * PI.toFloat()
            primaryDirX = cos(moonAng) * 0.52f
            primaryDirY = 0.72f
            primaryDirZ = sin(moonAng) * 0.46f
            val dLen = sqrt(primaryDirX * primaryDirX + primaryDirY * primaryDirY + primaryDirZ * primaryDirZ).coerceAtLeast(1e-4f)
            primaryDirX /= dLen
            primaryDirY /= dLen
            primaryDirZ /= dLen
            primaryColorR = 0.46f
            primaryColorG = 0.60f
            primaryColorB = 0.84f
            primaryIrradianceNorm = if (forceTwilight) 0.22f else 0.18f
        }

        val dayFactor = if (isLunarDominant) 0.24f else primaryIrradianceNorm
        skyAmbientR = (0.11f + 0.18f * dayFactor).coerceIn(0.08f, 0.38f)
        skyAmbientG = (0.16f + 0.25f * dayFactor + 0.03f * rhoRatio).coerceIn(0.10f, 0.48f)
        skyAmbientB = (0.20f + 0.26f * dayFactor + 0.06f * rhoRatio).coerceIn(0.14f, 0.56f)

        val fwdX = cos(steward.headingRad)
        val fwdZ = sin(steward.headingRad)
        val rightX = -fwdZ
        val rightZ = fwdX
        val armSwing = 0.14f * sin(steward.walkCyclePhase)
        val lanternX = (steward.x + fwdX * (0.26f + armSwing) + rightX * 0.26f).coerceIn(0.3f, registry.worldExtentX() - 0.3f)
        val lanternZ = (steward.z + fwdZ * (0.26f + armSwing) + rightZ * 0.26f).coerceIn(0.3f, registry.worldExtentZ() - 0.3f)
        val lanternY = steward.y + 0.94f

        val solverDeltaT = (avgTempC - ambientTempC).coerceIn(-2.0f, 12.0f)
        val bloomSafeEmissiveGain = (1.0f + emissiveCoupling * max(0.0f, solverDeltaT) * 0.45f).coerceIn(0.75f, 1.50f)

        var activeCnt = 0
        for (idx in emitters.indices) {
            val em = emitters[idx]
            when (em.kind) {
                GroveLightEmitterKind.DIRECTIONAL_SUN_MOON -> {
                    em.active = true
                    em.dirX = primaryDirX
                    em.dirY = primaryDirY
                    em.dirZ = primaryDirZ
                    em.colorR = primaryColorR
                    em.colorG = primaryColorG
                    em.colorB = primaryColorB
                    em.intensityWattsOrLux = primaryIrradianceNorm * 650.0f
                    em.flickerFactor = 1.0f
                }
                GroveLightEmitterKind.SKY_CANOPY_HEMISPHERE -> {
                    em.active = true
                    em.colorR = skyAmbientR
                    em.colorG = skyAmbientG
                    em.colorB = skyAmbientB
                    em.flickerFactor = 1.0f
                }
                GroveLightEmitterKind.SANCTUARY_CANDLE_65W -> {
                    em.active = sanctuaryCandleLit && (rig != GroveLightRigPreset.SOLAR_SKY_ONLY)
                    val wind = sampleLocalWindSpeed(registry, em.x, em.y, em.z)
                    val breathProx = stewardBreathFactor(steward, em.x, em.z)
                    val wave = sin(simTimeSec * 9.8f + 0.7f) * 0.55f + sin(simTimeSec * 17.3f) * 0.45f
                    val amp = (0.08f + 0.16f * wind + 0.14f * breathProx).coerceIn(0.05f, 0.36f)
                    em.flickerFactor = (1.0f + amp * wave).coerceIn(0.62f, 1.32f)
                }
                GroveLightEmitterKind.STEWARD_TRAVELING_LANTERN -> {
                    em.active = stewardLanternEnabled &&
                        (rig == GroveLightRigPreset.FULL_SANCTUARY_RIG || rig == GroveLightRigPreset.SOLAR_AND_STEWARD_LANTERN || rig == GroveLightRigPreset.TWILIGHT_CANDLE_VIGIL)
                    em.x = lanternX
                    em.y = lanternY
                    em.z = lanternZ
                    em.dirX = fwdX
                    em.dirY = -0.22f
                    em.dirZ = fwdZ
                    val swingWave = sin(simTimeSec * 7.4f + steward.walkCyclePhase)
                    em.flickerFactor = (0.94f + 0.08f * swingWave).coerceIn(0.82f, 1.12f)
                }
                GroveLightEmitterKind.PERIMETER_QUADRANT_CANDLE -> {
                    em.active = sanctuaryCandleLit &&
                        (rig == GroveLightRigPreset.FULL_SANCTUARY_RIG || rig == GroveLightRigPreset.TWILIGHT_CANDLE_VIGIL)
                    if (em.active) {
                        val wind = sampleLocalWindSpeed(registry, em.x, em.y, em.z)
                        val breathProx = stewardBreathFactor(steward, em.x, em.z)
                        val phaseSeed = idx * 1.93f
                        val wave = sin(simTimeSec * (8.2f + (idx % 4) * 1.3f) + phaseSeed) * 0.6f +
                            cos(simTimeSec * 14.7f + phaseSeed * 1.7f) * 0.4f
                        val amp = (0.07f + 0.18f * wind + 0.16f * breathProx).coerceIn(0.05f, 0.40f)
                        em.flickerFactor = (1.0f + amp * wave).coerceIn(0.58f, 1.34f)
                    }
                }
                GroveLightEmitterKind.EIGHT_POINT_GLYPH_STAR,
                GroveLightEmitterKind.BIOLUMINESCENT_GLOWCAP -> {
                    em.active = (rig == GroveLightRigPreset.FULL_SANCTUARY_RIG || rig == GroveLightRigPreset.TWILIGHT_CANDLE_VIGIL)
                    val pulse = 0.90f + 0.10f * sin(simTimeSec * 2.8f + idx)
                    em.flickerFactor = (bloomSafeEmissiveGain * pulse).coerceIn(0.60f, 1.50f)
                }
            }
            if (em.active) activeCnt += 1
        }
        activeEmitterCount = activeCnt
    }

    private fun sampleLocalWindSpeed(reg: GroveFieldRegistry, wx: Float, wy: Float, wz: Float): Float {
        val gx = (wx / reg.cellSizeX).toInt().coerceIn(0, reg.sizeX - 1)
        val gy = (wy / reg.cellSizeY).toInt().coerceIn(0, reg.sizeY - 1)
        val gz = (wz / reg.cellSizeZ).toInt().coerceIn(0, reg.sizeZ - 1)
        val i3 = reg.idx3D(gx, gy, gz)
        val u = reg.uAir[i3]
        val v = reg.vAir[i3]
        val w = reg.wAir[i3]
        return sqrt(u * u + v * v + w * w)
    }

    private fun stewardBreathFactor(steward: StewardTraversalState, lx: Float, lz: Float): Float {
        val dx = steward.x - lx
        val dz = steward.z - lz
        val d2 = dx * dx + dz * dz
        return if (d2 < 3.2f) exp(-d2 * 0.85f) else 0.0f
    }
}

/**
 * 2. Clean Analytical & Volumetric Ray Tracer (`GroveCleanRayTracer`):
 * Builds a flat-array 2-Level Bounding Volume Hierarchy (4 spatial quadrant clusters -> sphere/cylinder primitives)
 * over all 34 porous tree crowns & trunks, 14 basalt boulders, and 7 fauna capsules + Steward, paired with an
 * analytical Pond water plane & heightfield shadow/reflection/refraction solver.
 */
class GroveCleanRayTracer {
    var mirrorMode: GroveRayTraceMirrorMode = GroveRayTraceMirrorMode.RAY_TRACED_REFLECTIONS

    private val maxPrims = 96
    private val primKind = IntArray(maxPrims)
    private val primX = FloatArray(maxPrims)
    private val primY = FloatArray(maxPrims)
    private val primZ = FloatArray(maxPrims)
    private val primRadius = FloatArray(maxPrims)
    private val primHalfH = FloatArray(maxPrims)
    private val primOpticalDensity = FloatArray(maxPrims)
    private val primColorR = FloatArray(maxPrims)
    private val primColorG = FloatArray(maxPrims)
    private val primColorB = FloatArray(maxPrims)
    var primitiveCount: Int = 0
        private set

    private val clusterMinX = FloatArray(4)
    private val clusterMinY = FloatArray(4)
    private val clusterMinZ = FloatArray(4)
    private val clusterMaxX = FloatArray(4)
    private val clusterMaxY = FloatArray(4)
    private val clusterMaxZ = FloatArray(4)
    private val clusterPrimIndices = Array(4) { IntArray(maxPrims) }
    private val clusterPrimCounts = IntArray(4)

    var gridW: Int = 0
        private set
    var gridH: Int = 0
        private set
    var directBeamTransmittance2D = FloatArray(1)
        private set
    var pointLightR2D = FloatArray(1)
        private set
    var pointLightG2D = FloatArray(1)
        private set
    var pointLightB2D = FloatArray(1)
        private set
    var pondReflectR2D = FloatArray(1)
        private set
    var pondReflectG2D = FloatArray(1)
        private set
    var pondReflectB2D = FloatArray(1)
        private set
    var pondFresnel2D = FloatArray(1)
        private set
    var pondCaustic2D = FloatArray(1)
        private set

    private val waveN = 32
    private var wavePrev = FloatArray(waveN * waveN)
    private var waveCurr = FloatArray(waveN * waveN)
    private var waveNext = FloatArray(waveN * waveN)

    var raysTracedLastFrame: Int = 0
        private set
    var shadowHitsLastFrame: Int = 0
        private set
    var reflectionHitsLastFrame: Int = 0
        private set
    var activeRaySampleStride: Int = 1
        private set

    private val reflScratch = FloatArray(3)

    private fun addBvhPrimitive(
        wxHalf: Float,
        wzHalf: Float,
        kind: Int,
        x: Float,
        y: Float,
        z: Float,
        rad: Float,
        halfH: Float,
        sigma: Float,
        r: Float,
        g: Float,
        b: Float,
    ) {
        val n = primitiveCount
        if (n >= maxPrims) return
        primKind[n] = kind
        primX[n] = x
        primY[n] = y
        primZ[n] = z
        primRadius[n] = rad
        primHalfH[n] = halfH
        primOpticalDensity[n] = sigma
        primColorR[n] = r
        primColorG[n] = g
        primColorB[n] = b

        val qx = if (x >= wxHalf) 1 else 0
        val qz = if (z >= wzHalf) 2 else 0
        val cIdx = qx + qz
        val cnt = clusterPrimCounts[cIdx]
        clusterPrimIndices[cIdx][cnt] = n
        clusterPrimCounts[cIdx] = cnt + 1

        val extY = max(rad, halfH)
        if (x - rad < clusterMinX[cIdx]) clusterMinX[cIdx] = x - rad
        if (y - extY < clusterMinY[cIdx]) clusterMinY[cIdx] = y - extY
        if (z - rad < clusterMinZ[cIdx]) clusterMinZ[cIdx] = z - rad
        if (x + rad > clusterMaxX[cIdx]) clusterMaxX[cIdx] = x + rad
        if (y + extY > clusterMaxY[cIdx]) clusterMaxY[cIdx] = y + extY
        if (z + rad > clusterMaxZ[cIdx]) clusterMaxZ[cIdx] = z + rad
        primitiveCount = n + 1
    }

    fun rebuildBvh(
        registry: GroveFieldRegistry,
        trees: List<TreeEntity>,
        vol: VolumetricMatterAndTrophicSystem,
        animals: List<AnimalStructuralGraph>,
        steward: StewardTraversalState,
        season: GroveSeason,
    ) {
        primitiveCount = 0
        val wxHalf = registry.worldExtentX() * 0.5f
        val wzHalf = registry.worldExtentZ() * 0.5f

        for (c in 0 until 4) {
            clusterPrimCounts[c] = 0
            clusterMinX[c] = 1e6f; clusterMinY[c] = 1e6f; clusterMinZ[c] = 1e6f
            clusterMaxX[c] = -1e6f; clusterMaxY[c] = -1e6f; clusterMaxZ[c] = -1e6f
        }

        val deciduousFoliage = when (season) {
            GroveSeason.SPRING_BUDBREAK -> 0.74f
            GroveSeason.SUMMER_CANOPY -> 1.00f
            GroveSeason.AUTUMN_ABSCISSION -> 0.68f
            GroveSeason.WINTER_DORMANCY -> 0.18f
        }

        for (i in trees.indices) {
            if (primitiveCount + 2 > maxPrims) break
            val te = trees[i]
            val baseY = registry.terrainHeightAt(te.baseX, te.baseZ)
            val h = te.genome.baseTrunkLengthM * te.maturityScale * 1.38f
            val trunkR = (te.genome.baseTrunkRadiusM * te.maturityScale * 0.85f).coerceIn(0.05f, 0.34f)
            val swayX = te.currentPhysicalState.swayOffsetX
            val swayZ = te.currentPhysicalState.swayOffsetZ

            addBvhPrimitive(
                wxHalf, wzHalf, 1,
                te.baseX + swayX * 0.3f, baseY + h * 0.36f, te.baseZ + swayZ * 0.3f,
                trunkR, h * 0.38f, 12.0f, 0.36f, 0.25f, 0.17f,
            )

            val folCol = if (season == GroveSeason.AUTUMN_ABSCISSION && te.genome.isDeciduous) {
                te.genome.foliageAutumnArgb
            } else {
                te.genome.foliageSummerArgb
            }
            val crR = ((folCol shr 16) and 0xFF) / 255.0f
            val crG = ((folCol shr 8) and 0xFF) / 255.0f
            val crB = (folCol and 0xFF) / 255.0f
            val folFactor = if (te.genome.isDeciduous) deciduousFoliage else 0.94f
            val crownR = (0.58f * te.maturityScale * (0.78f + 0.26f * te.currentPhysicalState.growthPotentialG)).coerceIn(0.28f, 1.35f)
            addBvhPrimitive(
                wxHalf, wzHalf, 0,
                te.baseX + swayX, baseY + h * 0.78f, te.baseZ + swayZ,
                crownR, crownR, (1.35f * folFactor).coerceIn(0.22f, 1.75f),
                crR, crG, crB,
            )
        }

        for (i in vol.basaltBoulders.indices) {
            if (primitiveCount >= maxPrims) break
            val b = vol.basaltBoulders[i]
            val by = registry.terrainHeightAt(b.x, b.z) + b.radiusY * 0.55f
            val rAvg = 0.5f * (b.radiusX + b.radiusZ)
            addBvhPrimitive(wxHalf, wzHalf, 2, b.x, by, b.z, rAvg, b.radiusY, 20.0f, 0.36f, 0.44f, 0.42f)
        }

        for (i in animals.indices) {
            if (primitiveCount >= maxPrims) break
            val ag = animals[i]
            val col = ag.species.primaryCoatArgb
            val sh = ag.effectiveShoulderHeightM().coerceIn(0.16f, 1.15f)
            addBvhPrimitive(
                wxHalf, wzHalf, 3,
                ag.rootX, ag.rootY + ag.airborneAltitudeM + sh * 0.45f, ag.rootZ,
                (sh * 0.42f).coerceIn(0.10f, 0.46f), sh * 0.45f, 16.0f,
                ((col shr 16) and 0xFF) / 255.0f,
                ((col shr 8) and 0xFF) / 255.0f,
                (col and 0xFF) / 255.0f,
            )
        }
        if (primitiveCount < maxPrims) {
            addBvhPrimitive(wxHalf, wzHalf, 3, steward.x, steward.y + 0.82f, steward.z, 0.26f, 0.80f, 18.0f, 0.24f, 0.56f, 0.62f)
        }
    }

    fun stepPondRippleWaveGrid(
        registry: GroveFieldRegistry,
        droplets: List<SeasonalDroplet>,
        animals: List<AnimalStructuralGraph>,
        isPrecipitating: Boolean,
        simTimeSec: Float,
    ) {
        val damping = 0.045f
        val waveSpeed = 0.21f
        val wx = registry.worldExtentX().coerceAtLeast(1f)
        val wz = registry.worldExtentZ().coerceAtLeast(1f)

        for (d in droplets) {
            if (d.rippleAge in 0.005f..0.16f && registry.waterDepthAt(d.impactX, d.impactZ) > 0.01f) {
                val ix = ((d.impactX / wx) * (waveN - 1)).toInt().coerceIn(1, waveN - 2)
                val iz = ((d.impactZ / wz) * (waveN - 1)).toInt().coerceIn(1, waveN - 2)
                waveCurr[iz * waveN + ix] = (waveCurr[iz * waveN + ix] - 0.55f).coerceIn(-1.2f, 1.2f)
            }
        }
        for (ag in animals) {
            if (ag.wadingWaterDepthM > 0.02f) {
                val ix = ((ag.rootX / wx) * (waveN - 1)).toInt().coerceIn(1, waveN - 2)
                val iz = ((ag.rootZ / wz) * (waveN - 1)).toInt().coerceIn(1, waveN - 2)
                val osc = 0.26f * sin(simTimeSec * 6.0f + ag.gaitPhaseRad)
                waveCurr[iz * waveN + ix] = (waveCurr[iz * waveN + ix] + osc).coerceIn(-1.2f, 1.2f)
            }
        }
        if (isPrecipitating) {
            val rx = (((simTimeSec * 37.0f).toInt() * 13) % (waveN - 2)) + 1
            val rz = (((simTimeSec * 29.0f).toInt() * 17) % (waveN - 2)) + 1
            waveCurr[rz * waveN + rx] = (waveCurr[rz * waveN + rx] - 0.42f).coerceIn(-1.2f, 1.2f)
        }

        for (z in 1 until waveN - 1) {
            val row = z * waveN
            for (x in 1 until waveN - 1) {
                val idx = row + x
                val c = waveCurr[idx]
                val p = wavePrev[idx]
                val lap = waveCurr[idx - 1] + waveCurr[idx + 1] + waveCurr[idx - waveN] + waveCurr[idx + waveN] - 4.0f * c
                waveNext[idx] = ((2.0f - damping) * c - (1.0f - damping) * p + waveSpeed * lap).coerceIn(-1.25f, 1.25f)
            }
        }
        val tmp = wavePrev
        wavePrev = waveCurr
        waveCurr = waveNext
        waveNext = tmp
    }

    private fun rayHitsAabb(
        ox: Float, oy: Float, oz: Float,
        invDx: Float, invDy: Float, invDz: Float,
        minX: Float, minY: Float, minZ: Float,
        maxX: Float, maxY: Float, maxZ: Float,
        tMax: Float,
    ): Boolean {
        val tx1 = (minX - ox) * invDx
        val tx2 = (maxX - ox) * invDx
        var tmin = min(tx1, tx2)
        var tmax = max(tx1, tx2)

        val ty1 = (minY - oy) * invDy
        val ty2 = (maxY - oy) * invDy
        tmin = max(tmin, min(ty1, ty2))
        tmax = min(tmax, max(ty1, ty2))

        val tz1 = (minZ - oz) * invDz
        val tz2 = (maxZ - oz) * invDz
        tmin = max(tmin, min(tz1, tz2))
        tmax = min(tmax, max(tz1, tz2))

        return tmax >= max(0.0f, tmin) && tmin <= tMax
    }

    fun traceTransmittanceRay(
        registry: GroveFieldRegistry,
        ox: Float, oy: Float, oz: Float,
        dx: Float, dy: Float, dz: Float,
        maxDist: Float,
    ): Float {
        raysTracedLastFrame += 1
        val invDx = if (abs(dx) > 1e-5f) 1.0f / dx else 1e5f
        val invDy = if (abs(dy) > 1e-5f) 1.0f / dy else 1e5f
        val invDz = if (abs(dz) > 1e-5f) 1.0f / dz else 1e5f

        var opticalTau = 0.0f

        for (c in 0 until 4) {
            val count = clusterPrimCounts[c]
            if (count == 0) continue
            if (!rayHitsAabb(
                    ox, oy, oz, invDx, invDy, invDz,
                    clusterMinX[c], clusterMinY[c], clusterMinZ[c],
                    clusterMaxX[c], clusterMaxY[c], clusterMaxZ[c],
                    maxDist,
                )
            ) {
                continue
            }
            val indices = clusterPrimIndices[c]
            for (k in 0 until count) {
                val p = indices[k]
                val kind = primKind[p]
                val vx = primX[p] - ox
                val vy = primY[p] - oy
                val vz = primZ[p] - oz
                val r = primRadius[p]

                if (kind == 1) {
                    val dxzLen2 = dx * dx + dz * dz
                    if (dxzLen2 > 1e-5f) {
                        val tProj = (vx * dx + vz * dz) / dxzLen2
                        if (tProj in 0.05f..maxDist) {
                            val perpX = vx - dx * tProj
                            val perpZ = vz - dz * tProj
                            val d2 = perpX * perpX + perpZ * perpZ
                            if (d2 < r * r) {
                                val hitY = oy + dy * tProj
                                if (abs(hitY - primY[p]) <= primHalfH[p]) {
                                    shadowHitsLastFrame += 1
                                    return 0.06f
                                }
                            }
                        }
                    }
                } else {
                    val tca = vx * dx + vy * dy + vz * dz
                    if (tca < 0.03f || tca - r > maxDist) continue
                    val d2 = (vx * vx + vy * vy + vz * vz) - tca * tca
                    val r2 = r * r
                    if (d2 < r2) {
                        val thc = sqrt((r2 - d2).coerceAtLeast(0f))
                        val t0 = max(0.03f, tca - thc)
                        val t1 = min(maxDist, tca + thc)
                        val chord = (t1 - t0).coerceAtLeast(0f)
                        if (chord > 0.01f) {
                            shadowHitsLastFrame += 1
                            if (kind == 0) {
                                opticalTau += primOpticalDensity[p] * chord
                                if (opticalTau > 3.6f) return 0.04f
                            } else {
                                val edgeSoftness = (d2 / r2).coerceIn(0f, 1f)
                                opticalTau += 3.2f * (1.0f - 0.65f * edgeSoftness)
                                if (opticalTau > 3.6f) return 0.05f
                            }
                        }
                    }
                }
            }
        }

        if (dy < 0.55f) {
            val wxMax = registry.worldExtentX()
            val wzMax = registry.worldExtentZ()
            var t = 0.65f
            val stepT = 0.95f
            val limit = min(maxDist, 14.5f)
            while (t <= limit) {
                val sx = ox + dx * t
                val sy = oy + dy * t
                val sz = oz + dz * t
                if (sx !in 0.2f..(wxMax - 0.2f) || sz !in 0.2f..(wzMax - 0.2f) || sy > 8.5f) break
                val terrH = registry.terrainHeightAt(sx, sz)
                if (sy < terrH - 0.02f) {
                    shadowHitsLastFrame += 1
                    return 0.08f
                }
                t += stepT
            }
        }

        return exp(-opticalTau).coerceIn(0.04f, 1.0f)
    }

    private fun traceReflectionColor(
        lights: GroveLightSourceRegistry,
        vol: VolumetricMatterAndTrophicSystem,
        ox: Float, oy: Float, oz: Float,
        rx: Float, ry: Float, rz: Float,
        mode: GroveRayTraceMirrorMode,
        outRgb: FloatArray,
    ) {
        raysTracedLastFrame += 1
        val up = ry.coerceIn(0.0f, 1.0f)
        val rhoNorm = ((vol.meanAirDensityKgM3 - 1.15f) / 1.45f).coerceIn(0f, 1.1f)

        var envR = lights.skyAmbientR * (1.25f - 0.35f * up) + 0.08f * (1.0f - up)
        var envG = lights.skyAmbientG * (1.20f - 0.25f * up) + 0.06f * rhoNorm
        var envB = lights.skyAmbientB * (1.35f + 0.18f * up) + 0.12f * rhoNorm

        val sunDot = max(0.0f, rx * lights.primaryDirX + ry * lights.primaryDirY + rz * lights.primaryDirZ)
        if (sunDot > 0.82f) {
            val glint = ((sunDot - 0.82f) / 0.18f).pow(3.2f) * 1.35f
            envR += lights.primaryColorR * glint
            envG += lights.primaryColorG * glint
            envB += lights.primaryColorB * glint
        }

        if (mode == GroveRayTraceMirrorMode.SKY_CUBEMAP) {
            outRgb[0] = envR; outRgb[1] = envG; outRgb[2] = envB
            return
        }

        val invRx = if (abs(rx) > 1e-5f) 1.0f / rx else 1e5f
        val invRy = if (abs(ry) > 1e-5f) 1.0f / ry else 1e5f
        val invRz = if (abs(rz) > 1e-5f) 1.0f / rz else 1e5f

        var closestT = 38.0f
        var hitPrim = -1

        val searchLimit = if (mode == GroveRayTraceMirrorMode.SCREEN_SPACE_SSR) 16.0f else 34.0f
        for (c in 0 until 4) {
            val count = clusterPrimCounts[c]
            if (count == 0) continue
            if (!rayHitsAabb(
                    ox, oy, oz, invRx, invRy, invRz,
                    clusterMinX[c], clusterMinY[c], clusterMinZ[c],
                    clusterMaxX[c], clusterMaxY[c], clusterMaxZ[c],
                    searchLimit,
                )
            ) {
                continue
            }
            val indices = clusterPrimIndices[c]
            for (k in 0 until count) {
                val p = indices[k]
                val vx = primX[p] - ox
                val vy = primY[p] - oy
                val vz = primZ[p] - oz
                val r = primRadius[p]
                val tca = vx * rx + vy * ry + vz * rz
                if (tca < 0.08f || tca - r > closestT) continue
                val d2 = (vx * vx + vy * vy + vz * vz) - tca * tca
                if (d2 < r * r) {
                    val tHit = max(0.08f, tca - sqrt((r * r - d2).coerceAtLeast(0f)))
                    if (tHit < closestT) {
                        closestT = tHit
                        hitPrim = p
                    }
                }
            }
        }

        if (hitPrim >= 0) {
            reflectionHitsLastFrame += 1
            val hx = ox + rx * closestT
            val hy = oy + ry * closestT
            val hz = oz + rz * closestT
            var nx = hx - primX[hitPrim]
            var ny = hy - primY[hitPrim]
            var nz = hz - primZ[hitPrim]
            val nL = sqrt(nx * nx + ny * ny + nz * nz).coerceAtLeast(1e-4f)
            nx /= nL; ny /= nL; nz /= nL
            val lit = (0.30f + 0.70f * max(0.0f, nx * lights.primaryDirX + ny * lights.primaryDirY + nz * lights.primaryDirZ))
            val fog = (closestT / 34.0f).coerceIn(0f, 0.72f)
            val objR = primColorR[hitPrim] * lit * lights.primaryColorR
            val objG = primColorG[hitPrim] * lit * lights.primaryColorG
            val objB = primColorB[hitPrim] * lit * lights.primaryColorB
            envR = objR * (1.0f - fog) + envR * fog
            envG = objG * (1.0f - fog) + envG * fog
            envB = objB * (1.0f - fog) + envB * fog
        }

        for (i in lights.emitters.indices) {
            val em = lights.emitters[i]
            if (!em.active || em.kind == GroveLightEmitterKind.DIRECTIONAL_SUN_MOON || em.kind == GroveLightEmitterKind.SKY_CANOPY_HEMISPHERE) {
                continue
            }
            val lx = em.x - ox
            val ly = em.y - oy
            val lz = em.z - oz
            val dist = sqrt(lx * lx + ly * ly + lz * lz).coerceAtLeast(0.15f)
            if (dist > em.radiusMeters * 2.2f) continue
            val align = max(0.0f, (lx * rx + ly * ry + lz * rz) / dist)
            if (align > 0.75f) {
                val spec = ((align - 0.75f) / 0.25f).pow(2.4f) * em.flickerFactor * (1.6f / (1.0f + 0.35f * dist))
                envR += em.colorR * spec
                envG += em.colorG * spec
                envB += em.colorB * spec
            }
        }

        outRgb[0] = envR.coerceIn(0f, 1.5f)
        outRgb[1] = envG.coerceIn(0f, 1.5f)
        outRgb[2] = envB.coerceIn(0f, 1.5f)
    }

    fun traceLightingAndPondReflections(
        registry: GroveFieldRegistry,
        lights: GroveLightSourceRegistry,
        vol: VolumetricMatterAndTrophicSystem,
        rhp: ResolutionHierarchyManager,
        camWorldX: Float,
        camWorldY: Float,
        camWorldZ: Float,
    ) {
        val sx = registry.sizeX
        val sz = registry.sizeZ
        val total = sx * sz
        if (gridW != sx || gridH != sz || directBeamTransmittance2D.size != total) {
            gridW = sx
            gridH = sz
            directBeamTransmittance2D = FloatArray(total) { 1.0f }
            pointLightR2D = FloatArray(total)
            pointLightG2D = FloatArray(total)
            pointLightB2D = FloatArray(total)
            pondReflectR2D = FloatArray(total)
            pondReflectG2D = FloatArray(total)
            pondReflectB2D = FloatArray(total)
            pondFresnel2D = FloatArray(total)
            pondCaustic2D = FloatArray(total)
        }

        raysTracedLastFrame = 0
        shadowHitsLastFrame = 0
        reflectionHitsLastFrame = 0

        val fastMoving = rhp.observerSpeedMps > 0.85f && rhp.activeCameraZoom < 1.35f
        val stride = if (fastMoving || rhp.budgetPreset == RhpBudgetPreset.CONSTRAINED_LOAD) 2 else 1
        activeRaySampleStride = stride

        val betaAir = 0.045f * (vol.meanAirDensityKgM3 / 1.204f).coerceIn(0.8f, 2.4f)
        val wxMax = registry.worldExtentX().coerceAtLeast(1f)
        val wzMax = registry.worldExtentZ().coerceAtLeast(1f)

        for (z in 0 until sz step stride) {
            val wz = (z + 0.5f) * registry.cellSizeZ
            for (x in 0 until sx step stride) {
                val wx = (x + 0.5f) * registry.cellSizeX
                val i2 = z * sx + x
                val hw = registry.waterDepthM[i2]
                val surfY = registry.terrainElevationM[i2] + hw + 0.03f

                val sunTrans = traceTransmittanceRay(
                    registry = registry,
                    ox = wx, oy = surfY, oz = wz,
                    dx = lights.primaryDirX, dy = lights.primaryDirY, dz = lights.primaryDirZ,
                    maxDist = 28.5f,
                )
                directBeamTransmittance2D[i2] = sunTrans

                var accR = 0.0f
                var accG = 0.0f
                var accB = 0.0f
                for (eIdx in lights.emitters.indices) {
                    val em = lights.emitters[eIdx]
                    if (!em.active ||
                        em.kind == GroveLightEmitterKind.DIRECTIONAL_SUN_MOON ||
                        em.kind == GroveLightEmitterKind.SKY_CANOPY_HEMISPHERE
                    ) {
                        continue
                    }
                    val lx = em.x - wx
                    val ly = em.y - surfY
                    val lz = em.z - wz
                    val d2 = lx * lx + ly * ly + lz * lz
                    val rMax = em.radiusMeters * 1.45f
                    if (d2 > rMax * rMax) continue
                    val dist = sqrt(d2).coerceAtLeast(0.18f)
                    val normFalloff = (1.0f - (dist / rMax)).coerceIn(0f, 1f)
                    var atten = (normFalloff * normFalloff) * (em.intensityWattsOrLux / (28.0f * (1.0f + 0.42f * d2))) *
                        exp(-betaAir * dist) * em.flickerFactor

                    if (em.castsRayShadows && atten > 0.045f && dist > 0.38f && mirrorMode != GroveRayTraceMirrorMode.SHADOWS_ONLY_FAST) {
                        val invD = 1.0f / dist
                        val ptShadow = traceTransmittanceRay(registry, wx, surfY + 0.04f, wz, lx * invD, ly * invD, lz * invD, dist - 0.16f)
                        atten *= (0.22f + 0.78f * ptShadow)
                    }
                    accR += em.colorR * atten
                    accG += em.colorG * atten
                    accB += em.colorB * atten
                }
                pointLightR2D[i2] = accR.coerceAtMost(1.50f)
                pointLightG2D[i2] = accG.coerceAtMost(1.50f)
                pointLightB2D[i2] = accB.coerceAtMost(1.50f)

                if (hw > 0.015f) {
                    val uWave = ((wx / wxMax) * (waveN - 3) + 1).toInt().coerceIn(1, waveN - 2)
                    val vWave = ((wz / wzMax) * (waveN - 3) + 1).toInt().coerceIn(1, waveN - 2)
                    val wIdx = vWave * waveN + uWave
                    val dhdx = (waveCurr[wIdx + 1] - waveCurr[wIdx - 1]) * 0.28f
                    val dhdz = (waveCurr[wIdx + waveN] - waveCurr[wIdx - waveN]) * 0.28f
                    val lap = waveCurr[wIdx - 1] + waveCurr[wIdx + 1] + waveCurr[wIdx - waveN] + waveCurr[wIdx + waveN] - 4.0f * waveCurr[wIdx]

                    var nx = 0f
                    var ny = 1f
                    var nz = 0f
                    if (mirrorMode != GroveRayTraceMirrorMode.PLANAR_MIRROR) {
                        val nLen = sqrt(dhdx * dhdx + 1.0f + dhdz * dhdz)
                        nx = -dhdx / nLen
                        ny = 1.0f / nLen
                        nz = -dhdz / nLen
                    }

                    var ix = wx - camWorldX
                    var iy = surfY - camWorldY
                    var iz = wz - camWorldZ
                    val iLen = sqrt(ix * ix + iy * iy + iz * iz).coerceAtLeast(0.1f)
                    ix /= iLen; iy /= iLen; iz /= iLen

                    val cosTheta = (-ix * nx - iy * ny - iz * nz).coerceIn(0.02f, 1.0f)
                    val oneMinusCos = 1.0f - cosTheta
                    val fresnel = (0.0204f + 0.9796f * oneMinusCos.pow(5)).coerceIn(0.06f, 0.96f)
                    pondFresnel2D[i2] = fresnel

                    val eta = 1.0003f / 1.333f
                    val kSnell = 1.0f - eta * eta * (1.0f - cosTheta * cosTheta)
                    val refractFocus = if (kSnell > 0.0f) (1.0f + (-lap * 1.45f)).coerceIn(0.35f, 2.25f) else 0.5f
                    pondCaustic2D[i2] = (sunTrans * refractFocus * (1.0f - fresnel)).coerceIn(0.05f, 1.85f)

                    if (mirrorMode != GroveRayTraceMirrorMode.SHADOWS_ONLY_FAST) {
                        val twoNdotI = 2.0f * (ix * nx + iy * ny + iz * nz)
                        val rx = ix - twoNdotI * nx
                        val ry = max(0.03f, iy - twoNdotI * ny)
                        val rz = iz - twoNdotI * nz
                        val rLen = sqrt(rx * rx + ry * ry + rz * rz).coerceAtLeast(1e-4f)
                        traceReflectionColor(lights, vol, wx, surfY, wz, rx / rLen, ry / rLen, rz / rLen, mirrorMode, reflScratch)
                        pondReflectR2D[i2] = reflScratch[0]
                        pondReflectG2D[i2] = reflScratch[1]
                        pondReflectB2D[i2] = reflScratch[2]
                    }
                } else {
                    pondFresnel2D[i2] = 0f
                    pondCaustic2D[i2] = 0f
                }

                if (stride == 2) {
                    val x1 = min(sx - 1, x + 1)
                    val z1 = min(sz - 1, z + 1)
                    val neighbors = intArrayOf(z * sx + x1, z1 * sx + x, z1 * sx + x1)
                    for (nb in neighbors) {
                        if (nb != i2) {
                            directBeamTransmittance2D[nb] = directBeamTransmittance2D[i2]
                            pointLightR2D[nb] = pointLightR2D[i2]
                            pointLightG2D[nb] = pointLightG2D[i2]
                            pointLightB2D[nb] = pointLightB2D[i2]
                            pondReflectR2D[nb] = pondReflectR2D[i2]
                            pondReflectG2D[nb] = pondReflectG2D[i2]
                            pondReflectB2D[nb] = pondReflectB2D[i2]
                            pondFresnel2D[nb] = pondFresnel2D[i2]
                            pondCaustic2D[nb] = pondCaustic2D[i2]
                        }
                    }
                }
            }
        }
    }
}

/**
 * 3. Senvia Raster Engine Effects Pipeline (`GroveRasterEffectsEngine`):
 * Software scanline/buffer rasterizer executing Algebraic Porter-Duff Layer Fusion,
 * `DirtyRectMerger`, Shinbuasa `Q16.16` Fixed-Point Scanline Blitter, `SuperEagle 2x` Edge-Directed Pixel Scaler,
 * `FXAA` & `TAA`, Barometric Z-depth Aerial Perspective Fog, `HallPostProcessSetup` Bloom/Vignette, and `DisplayFidelity` LUT.
 */
class GroveRasterEffectsEngine {
    var shaderMode: GroveShaderProgramMode = GroveShaderProgramMode.SDF_BLINN_GLAZE_RIM
    var toneProfile: GroveDisplayFidelityProfile = GroveDisplayFidelityProfile.WARM_BALANCED
    var rasterMode: GroveRasterEffectMode = GroveRasterEffectMode.SUPEREAGLE_2X_BLOOM
    var geometricStateDimType: Int = 0

    private val bufW = 96
    private val bufH = 64
    private val outW = bufW * 2
    private val outH = bufH * 2

    private val linR = FloatArray(bufW * bufH)
    private val linG = FloatArray(bufW * bufH)
    private val linB = FloatArray(bufW * bufH)
    private val linUv = FloatArray(bufW * bufH)
    private val bloomBrightR = FloatArray(bufW * bufH)
    private val bloomBrightG = FloatArray(bufW * bufH)
    private val bloomBrightB = FloatArray(bufW * bufH)
    private val bloomBlurR = FloatArray(bufW * bufH)
    private val bloomBlurG = FloatArray(bufW * bufH)
    private val bloomBlurB = FloatArray(bufW * bufH)

    private val srcArgb = IntArray(bufW * bufH)
    private val taaHistoryArgb = IntArray(bufW * bufH)
    private var taaInitialized: Boolean = false
    private val scaledOutArgb = IntArray(outW * outH)
    private var postFxBitmap: Bitmap? = null

    val dirtyRectMerger = GroveDirtyRectMerger(16)
    private val rawLayerDescs = ArrayList<RasterCompositorLayerDesc>(6)
    private val fusedLayerDescs = ArrayList<RasterCompositorLayerDesc>(6)

    var pdEliminatedOpsLastFrame: Int = 0
        private set
    var scanlineSpansBlittedLastFrame: Int = 0
        private set

    private val quadPath = Path()
    private val lightingClipper = GroveTerrainMeshClipper()
    private val rayBeamPath = Path()
    private val dstBlitRect = RectF()
    private val glyphPath = Path()
    private val p00 = FloatArray(4)
    private val p10 = FloatArray(4)
    private val p11 = FloatArray(4)
    private val p01 = FloatArray(4)
    private val glazeBuf = FloatArray(3)

    private fun sampleClampedPixel(src: IntArray, srcW: Int, srcH: Int, x: Int, y: Int): Int {
        val cx = x.coerceIn(0, srcW - 1)
        val cy = y.coerceIn(0, srcH - 1)
        return src[cy * srcW + cx]
    }

    private fun blend50Argb(a: Int, b: Int): Int {
        val alpha = (((a ushr 24) and 0xFF) + ((b ushr 24) and 0xFF)) ushr 1
        val rb = (((a and 0x00FF00FF) + (b and 0x00FF00FF)) ushr 1) and 0x00FF00FF
        val g = (((a and 0x0000FF00) + (b and 0x0000FF00)) ushr 1) and 0x0000FF00
        return (alpha shl 24) or rb or g
    }

    private fun pixelsSimilar(a: Int, b: Int): Boolean {
        val dr = abs(((a ushr 16) and 0xFF) - ((b ushr 16) and 0xFF))
        val dg = abs(((a ushr 8) and 0xFF) - ((b ushr 8) and 0xFF))
        val db = abs((a and 0xFF) - (b and 0xFF))
        return (dr + dg + db) <= 36
    }

    fun blitQ16FixedPoint(
        src: IntArray, srcW: Int, srcH: Int,
        dst: IntArray, dstW: Int, dstH: Int,
    ): Int {
        val stepX = (srcW shl 16) / max(1, dstW)
        val stepY = (srcH shl 16) / max(1, dstH)
        var spans = 0
        var syFixed = 0
        for (j in 0 until dstH) {
            val sy = (syFixed ushr 16).coerceIn(0, srcH - 1)
            val srcRow = sy * srcW
            val dstRow = j * dstW
            var sxFixed = 0
            for (i in 0 until dstW) {
                val sx = (sxFixed ushr 16).coerceIn(0, srcW - 1)
                dst[dstRow + i] = src[srcRow + sx]
                sxFixed += stepX
            }
            syFixed += stepY
            spans += 1
        }
        return spans
    }

    fun scaleSuperEagle2x(
        src: IntArray, srcW: Int, srcH: Int,
        dst: IntArray,
    ): Int {
        val dstW = srcW * 2
        var spans = 0

        for (y in 0 until srcH) {
            val outY0 = (y * 2) * dstW
            val outY1 = (y * 2 + 1) * dstW
            for (x in 0 until srcW) {
                val c4 = sampleClampedPixel(src, srcW, srcH, x, y)
                val c5 = sampleClampedPixel(src, srcW, srcH, x + 1, y)
                val c7 = sampleClampedPixel(src, srcW, srcH, x, y + 1)
                val c8 = sampleClampedPixel(src, srcW, srcH, x + 1, y + 1)

                var p00Out = c4
                var p10Out = c5
                var p01Out = c7
                var p11Out = c8

                val diag48 = pixelsSimilar(c4, c8)
                val diag75 = pixelsSimilar(c7, c5)

                if (diag48 && !diag75) {
                    val diag = blend50Argb(c4, c8)
                    p00Out = c4
                    p10Out = blend50Argb(diag, c5)
                    p01Out = blend50Argb(diag, c7)
                    p11Out = diag
                } else if (diag75 && !diag48) {
                    val diag = blend50Argb(c7, c5)
                    p00Out = blend50Argb(c4, diag)
                    p10Out = diag
                    p01Out = diag
                    p11Out = blend50Argb(c8, diag)
                } else if (diag48 && diag75) {
                    var vote = 0
                    if (pixelsSimilar(c5, sampleClampedPixel(src, srcW, srcH, x - 1, y + 1))) vote += 1
                    if (pixelsSimilar(c5, sampleClampedPixel(src, srcW, srcH, x, y - 1))) vote += 1
                    if (pixelsSimilar(c4, sampleClampedPixel(src, srcW, srcH, x + 2, y + 1))) vote -= 1
                    if (pixelsSimilar(c4, sampleClampedPixel(src, srcW, srcH, x + 1, y + 2))) vote -= 1
                    if (vote > 0) {
                        val d75 = blend50Argb(c7, c5)
                        p00Out = c4; p10Out = d75; p01Out = d75; p11Out = c8
                    } else if (vote < 0) {
                        val d48 = blend50Argb(c4, c8)
                        p00Out = d48; p10Out = c5; p01Out = c7; p11Out = d48
                    } else {
                        p00Out = c4
                        p10Out = blend50Argb(c4, c5)
                        p01Out = blend50Argb(c4, c7)
                        p11Out = blend50Argb(blend50Argb(c4, c8), blend50Argb(c5, c7))
                    }
                } else {
                    p00Out = c4
                    p10Out = blend50Argb(c4, c5)
                    p01Out = blend50Argb(c4, c7)
                    p11Out = blend50Argb(blend50Argb(c4, c5), blend50Argb(c7, c8))
                }

                val ox = x * 2
                dst[outY0 + ox] = p00Out
                dst[outY0 + ox + 1] = p10Out
                dst[outY1 + ox] = p01Out
                dst[outY1 + ox + 1] = p11Out
            }
            spans += 2
        }
        return spans
    }

    fun renderRayTracedLightingAndPondPass(
        canvas: Canvas,
        w: Float,
        h: Float,
        reg: GroveFieldRegistry,
        lights: GroveLightSourceRegistry,
        rayTracer: GroveCleanRayTracer,
        trees: List<TreeEntity>,
        vol: VolumetricMatterAndTrophicSystem,
        cameraMode: GroveCameraMode,
        cameraZoom: Float,
        simTimeSec: Float,
        projectFn: (Float, Float, Float, FloatArray) -> Unit,
        d: Float,
        fillPaint: Paint,
        linePaint: Paint,
        badgePaint: Paint,
        camLookX: Float = 0.0f,
        camLookZ: Float = -1.0f,
        thirdPersonRig: ThirdPersonCameraRig? = null,
    ) {
        val sx = reg.sizeX
        val sz = reg.sizeZ
        if (sx < 2 || sz < 2 || rayTracer.gridW != sx || rayTracer.gridH != sz) return

        dirtyRectMerger.clear()
        fillPaint.shader = null
        val activeRig = if (cameraMode == GroveCameraMode.THIRD_PERSON) thirdPersonRig else null

        val zCount = sz - 1
        val xCount = sx - 1
        val zStart = if (camLookZ >= 0.0f) zCount - 1 else 0
        val zDir = if (camLookZ >= 0.0f) -1 else 1
        val xStart = if (camLookX >= 0.0f) xCount - 1 else 0
        val xDir = if (camLookX >= 0.0f) -1 else 1
        val drawTriAFirst = (camLookX >= camLookZ)

        // =========================================================================================
        // PASS 1: Ray-Traced Shadows & Point-Light Ground Illumination on Pure Terrain (`terrainElevationM`)
        // =========================================================================================
        for (zi in 0 until zCount) {
            val z = zStart + zi * zDir
            val zNext = z + 1
            val wz0 = (z + 0.5f) * reg.cellSizeZ
            val wz1 = (zNext + 0.5f) * reg.cellSizeZ

            for (xi in 0 until xCount) {
                val x = xStart + xi * xDir
                val xNext = x + 1
                val i00 = reg.idx2D(x, z)
                val i10 = reg.idx2D(xNext, z)
                val i11 = reg.idx2D(xNext, zNext)
                val i01 = reg.idx2D(x, zNext)

                val trans = rayTracer.directBeamTransmittance2D[i00]
                val ptR = rayTracer.pointLightR2D[i00]
                val ptG = rayTracer.pointLightG2D[i00]
                val ptB = rayTracer.pointLightB2D[i00]
                val ptMax = max(ptR, max(ptG, ptB))
                val maxHw = max(max(reg.waterDepthM[i00], reg.waterDepthM[i10]), max(reg.waterDepthM[i11], reg.waterDepthM[i01]))

                val shadowLift = (ptMax * 0.85f).coerceIn(0f, 0.85f)
                val transAvg4 = 0.25f * (
                    rayTracer.directBeamTransmittance2D[i00] +
                        rayTracer.directBeamTransmittance2D[i10] +
                        rayTracer.directBeamTransmittance2D[i11] +
                        rayTracer.directBeamTransmittance2D[i01]
                    )
                val effShadow = ((1.0f - transAvg4) * (1.0f - shadowLift)).coerceIn(0f, 1f)
                // Ground silhouette shadows are projected smoothly by GroveShadowProjectionEngine; keep cell dapple subtle so zero dark grid squares appear!
                val hasDryShadow = (maxHw <= 0.012f && effShadow > 0.36f)
                val hasDrySun = (maxHw <= 0.012f && !hasDryShadow && transAvg4 > 0.88f && !lights.isLunarDominant)
                val hasPointLight = (ptMax > 0.12f && maxHw <= 0.012f)
                if (!hasDryShadow && !hasDrySun && !hasPointLight) continue

                val wx0 = (x + 0.5f) * reg.cellSizeX
                val wx1 = (xNext + 0.5f) * reg.cellSizeX
                val y00 = reg.terrainElevationM[i00]
                val y10 = reg.terrainElevationM[i10]
                val y11 = reg.terrainElevationM[i11]
                val y01 = reg.terrainElevationM[i01]

                for (tStep in 0..1) {
                    val isTriA = if (drawTriAFirst) (tStep == 0) else (tStep == 1)
                    val vis = if (isTriA) {
                        lightingClipper.buildGroundTrianglePath(wx0, y00, wz0, wx1, y10, wz0, wx1, y11, wz1, w, h, activeRig, projectFn, quadPath)
                    } else {
                        lightingClipper.buildGroundTrianglePath(wx0, y00, wz0, wx1, y11, wz1, wx0, y01, wz1, w, h, activeRig, projectFn, quadPath)
                    }
                    if (!vis) continue

                    if (hasDryShadow) {
                        val sAlpha = ((effShadow - 0.32f) * (if (lights.isLunarDominant) 48f else 36f)).toInt().coerceIn(6, 32)
                        fillPaint.color = Color.argb(sAlpha, 10, 24, 18)
                        canvas.drawPath(quadPath, fillPaint)
                    } else if (hasDrySun) {
                        val sunAlpha = ((trans - 0.82f) * 165f * lights.primaryIrradianceNorm).toInt().coerceIn(8, 54)
                        fillPaint.color = Color.argb(
                            sunAlpha,
                            (lights.primaryColorR * 245f).toInt().coerceIn(0, 255),
                            (lights.primaryColorG * 230f).toInt().coerceIn(0, 255),
                            (lights.primaryColorB * 175f).toInt().coerceIn(0, 255),
                        )
                        canvas.drawPath(quadPath, fillPaint)
                    }

                    if (hasPointLight) {
                        val pAlpha = (min(1.0f, ptMax * 0.85f) * 124f).toInt().coerceIn(10, 142)
                        val scaleNorm = 1.0f / max(0.35f, ptMax)
                        val cr = (ptR * scaleNorm * 255f).toInt().coerceIn(0, 255)
                        val cg = (ptG * scaleNorm * 255f).toInt().coerceIn(0, 255)
                        val cb = (ptB * scaleNorm * 255f).toInt().coerceIn(0, 255)
                        fillPaint.color = Color.argb(pAlpha, cr, cg, cb)
                        canvas.drawPath(quadPath, fillPaint)

                        val cx = lightingClipper.lastCentroidScreenX.toInt()
                        val cy = lightingClipper.lastCentroidScreenY.toInt()
                        dirtyRectMerger.markDirty(cx - 24, cy - 24, cx + 24, cy + 24, w.toInt(), h.toInt())
                    }
                }
            }
        }

        // =========================================================================================
        // PASS 2: Separate Wet-Cell Pond Snell Caustics, Fresnel Reflections & Water Point-Light Glint
        // =========================================================================================
        for (zi in 0 until zCount) {
            val z = zStart + zi * zDir
            val zNext = z + 1
            val wz0 = (z + 0.5f) * reg.cellSizeZ
            val wz1 = (zNext + 0.5f) * reg.cellSizeZ

            for (xi in 0 until xCount) {
                val x = xStart + xi * xDir
                val xNext = x + 1
                val i00 = reg.idx2D(x, z)
                val i10 = reg.idx2D(xNext, z)
                val i11 = reg.idx2D(xNext, zNext)
                val i01 = reg.idx2D(x, zNext)

                val maxHw = max(max(reg.waterDepthM[i00], reg.waterDepthM[i10]), max(reg.waterDepthM[i11], reg.waterDepthM[i01]))
                if (maxHw <= 0.012f) continue

                val waterSurfaceY = lightingClipper.computeHydrostaticWaterSurfaceY(reg, i00, i10, i11, i01)
                if (waterSurfaceY.isNaN()) continue

                val caustic = 0.25f * (rayTracer.pondCaustic2D[i00] + rayTracer.pondCaustic2D[i10] + rayTracer.pondCaustic2D[i11] + rayTracer.pondCaustic2D[i01])
                val fres = max(max(rayTracer.pondFresnel2D[i00], rayTracer.pondFresnel2D[i10]), max(rayTracer.pondFresnel2D[i11], rayTracer.pondFresnel2D[i01]))
                val ptR = rayTracer.pointLightR2D[i00]
                val ptG = rayTracer.pointLightG2D[i00]
                val ptB = rayTracer.pointLightB2D[i00]
                val ptMax = max(ptR, max(ptG, ptB))

                val hasCaustic = (caustic > 0.22f)
                val hasFresnel = (fres > 0.03f)
                val hasPtGlint = (ptMax > 0.05f)
                if (!hasCaustic && !hasFresnel && !hasPtGlint) continue

                val wx0 = (x + 0.5f) * reg.cellSizeX
                val wx1 = (xNext + 0.5f) * reg.cellSizeX
                val y00 = reg.terrainElevationM[i00]
                val y10 = reg.terrainElevationM[i10]
                val y11 = reg.terrainElevationM[i11]
                val y01 = reg.terrainElevationM[i01]

                for (tStep in 0..1) {
                    val isTriA = if (drawTriAFirst) (tStep == 0) else (tStep == 1)
                    val vis = if (isTriA) {
                        lightingClipper.buildShorelineClippedWaterTrianglePath(wx0, y00, wz0, wx1, y10, wz0, wx1, y11, wz1, waterSurfaceY, w, h, activeRig, projectFn, quadPath)
                    } else {
                        lightingClipper.buildShorelineClippedWaterTrianglePath(wx0, y00, wz0, wx1, y11, wz1, wx0, y01, wz1, waterSurfaceY, w, h, activeRig, projectFn, quadPath)
                    }
                    if (!vis) continue

                    if (hasCaustic) {
                        val cAlpha = ((caustic - 0.18f) * 44f).toInt().coerceIn(8, 46)
                        fillPaint.color = Color.argb(cAlpha, 234, 236, 218)
                        canvas.drawPath(quadPath, fillPaint)
                    }
                    if (hasFresnel) {
                        val rr = (rayTracer.pondReflectR2D[i00] * 215f).toInt().coerceIn(0, 255)
                        val rg = (rayTracer.pondReflectG2D[i00] * 215f).toInt().coerceIn(0, 255)
                        val rb = (rayTracer.pondReflectB2D[i00] * 215f).toInt().coerceIn(0, 255)
                        val rAlpha = (fres * 195f).toInt().coerceIn(18, 195)
                        fillPaint.color = Color.argb(rAlpha, rr, rg, rb)
                        canvas.drawPath(quadPath, fillPaint)
                    }
                    if (hasPtGlint) {
                        val pAlpha = (min(1.0f, ptMax * 0.85f) * 124f).toInt().coerceIn(10, 142)
                        val scaleNorm = 1.0f / max(0.35f, ptMax)
                        val cr = (ptR * scaleNorm * 255f).toInt().coerceIn(0, 255)
                        val cg = (ptG * scaleNorm * 255f).toInt().coerceIn(0, 255)
                        val cb = (ptB * scaleNorm * 255f).toInt().coerceIn(0, 255)
                        fillPaint.color = Color.argb(pAlpha, cr, cg, cb)
                        canvas.drawPath(quadPath, fillPaint)

                        val cx = lightingClipper.lastCentroidScreenX.toInt()
                        val cy = lightingClipper.lastCentroidScreenY.toInt()
                        dirtyRectMerger.markDirty(cx - 24, cy - 24, cx + 24, cy + 24, w.toInt(), h.toInt())
                    }
                }
            }
        }

        val flameSpr = GroveTexturePack.sprite(GroveSpriteSheetId.CANDLE_FLAME)
        for (i in lights.emitters.indices) {
            val em = lights.emitters[i]
            if (!em.active) continue
            when (em.kind) {
                GroveLightEmitterKind.PERIMETER_QUADRANT_CANDLE -> {
                    projectFn(em.x, em.y - 0.28f, em.z, p00)
                    projectFn(em.x, em.y, em.z, p10)
                    if (p00[3] <= 0f || p10[3] <= 0f) continue
                    val sc = p10[2].coerceIn(0.35f, 3.2f)
                    linePaint.color = 0xFFD7CCC8.toInt()
                    linePaint.strokeWidth = max(1.4f, 2.4f * d * sc)
                    canvas.drawLine(p00[0], p00[1], p10[0], p10[1], linePaint)
                    val auraR = (10.5f * d * sc * em.flickerFactor).coerceIn(4f * d, 28f * d)
                    fillPaint.color = Color.argb(62, 255, 178, 72)
                    canvas.drawCircle(p10[0], p10[1], auraR, fillPaint)
                    if (flameSpr != null) {
                        val fFrame = ((simTimeSec * 10.5f + i).toInt()) and 3
                        fillPaint.shader = null
                        fillPaint.color = 0xFFFFFFFF.toInt()
                        val fh = (7.5f * d * sc * em.flickerFactor).coerceIn(3.5f * d, 19f * d)
                        flameSpr.drawFrame(canvas, fFrame, p10[0], p10[1] - fh * 0.25f, fh, fh, dstBlitRect, fillPaint)
                    } else {
                        fillPaint.color = 0xFFFFD54F.toInt()
                        canvas.drawCircle(p10[0], p10[1], 3.2f * d * sc, fillPaint)
                    }
                }
                GroveLightEmitterKind.EIGHT_POINT_GLYPH_STAR -> {
                    projectFn(em.x, em.y, em.z, p00)
                    if (p00[3] <= 0f) continue
                    val sc = p00[2].coerceIn(0.45f, 3.6f)
                    val outerR = (11.5f * d * sc * (0.9f + 0.1f * em.flickerFactor)).coerceIn(5f * d, 36f * d)
                    val innerR = outerR * 0.42f
                    val rot = simTimeSec * 0.45f
                    glyphPath.reset()
                    for (pt in 0 until 16) {
                        val ang = rot + pt * (PI.toFloat() / 8.0f)
                        val rUse = if (pt % 2 == 0) outerR else innerR
                        val gx = p00[0] + cos(ang) * rUse
                        val gy = p00[1] + sin(ang) * rUse * (if (cameraMode == GroveCameraMode.TOP_DOWN_ORTHO) 1.0f else 0.68f)
                        if (pt == 0) glyphPath.moveTo(gx, gy) else glyphPath.lineTo(gx, gy)
                    }
                    glyphPath.close()
                    val starAlpha = (145 * min(1.3f, em.flickerFactor)).toInt().coerceIn(80, 225)
                    fillPaint.color = Color.argb(starAlpha / 2, 64, 224, 235)
                    canvas.drawCircle(p00[0], p00[1], outerR * 1.35f, fillPaint)
                    linePaint.color = if (toneProfile == GroveDisplayFidelityProfile.UV_REVEAL) 0xFFE040FB.toInt() else 0xEE63D5D8.toInt()
                    linePaint.strokeWidth = 1.6f * d
                    canvas.drawPath(glyphPath, linePaint)
                }
                GroveLightEmitterKind.BIOLUMINESCENT_GLOWCAP -> {
                    projectFn(em.x, em.y, em.z, p00)
                    if (p00[3] <= 0f) continue
                    val sc = p00[2].coerceIn(0.4f, 3.0f)
                    val rad = (6.5f * d * sc * em.flickerFactor).coerceIn(3f * d, 20f * d)
                    fillPaint.color = if (toneProfile == GroveDisplayFidelityProfile.UV_REVEAL) {
                        Color.argb(135, 155, 110, 255)
                    } else {
                        Color.argb(88, 72, 245, 192)
                    }
                    canvas.drawCircle(p00[0], p00[1], rad, fillPaint)
                }
                else -> Unit
            }
        }

        if (shaderMode == GroveShaderProgramMode.SDF_BLINN_GLAZE_RIM) {
            val pondCx = reg.worldExtentX() * 0.26f
            val pondCz = reg.worldExtentZ() * 0.27f
            for (b in vol.basaltBoulders) {
                val by = reg.terrainHeightAt(b.x, b.z) + b.radiusY * 0.65f
                projectFn(b.x, by, b.z, p00)
                if (p00[3] <= 0f) continue
                val dPond = sqrt((b.x - pondCx) * (b.x - pondCx) + (b.z - pondCz) * (b.z - pondCz))
                val sdfBlend = GroveRetrievedShaderMath.smoothMin(b.radiusX, dPond * 0.15f, 0.24f)
                val wetRoughness = (0.14f + 0.30f * sdfBlend).coerceIn(0.12f, 0.55f)
                GroveRetrievedShaderMath.evaluateCeremonialGlazeLighting(
                    nx = lights.primaryDirX * 0.4f, ny = 0.91f, nz = lights.primaryDirZ * 0.4f,
                    lx = lights.primaryDirX, ly = lights.primaryDirY, lz = lights.primaryDirZ,
                    rdx = 0.0f, rdy = -0.35f, rdz = 0.93f,
                    roughness = wetRoughness,
                    rimGlowStrength = 0.58f,
                    outDiffSpecRim = glazeBuf,
                )
                val sc = p00[2].coerceIn(0.4f, 3.5f)
                val hlR = (b.radiusX * 14f * d * sc).coerceIn(2.0f * d, 22f * d)
                val specAlpha = ((glazeBuf[1] * 0.8f + glazeBuf[2] * 0.5f) * 145f).toInt().coerceIn(18, 138)
                linePaint.color = Color.argb(specAlpha, 215, 242, 255)
                linePaint.strokeWidth = 1.3f * d
                canvas.drawArc(p00[0] - hlR, p00[1] - hlR * 0.7f, p00[0] + hlR, p00[1] + hlR * 0.7f, 200f, 135f, false, linePaint)
            }
        } else if (shaderMode == GroveShaderProgramMode.CANOPY_GEOMETRIC_STATE) {
            drawCanopyGeometricStateWgslOverlay(canvas, trees, simTimeSec, projectFn, d, fillPaint, linePaint, badgePaint)
        }
    }

    private fun drawCanopyGeometricStateWgslOverlay(
        canvas: Canvas,
        trees: List<TreeEntity>,
        simTimeSec: Float,
        projectFn: (Float, Float, Float, FloatArray) -> Unit,
        d: Float,
        fillPaint: Paint,
        linePaint: Paint,
        badgePaint: Paint,
    ) {
        val pulse = 0.5f + 0.5f * sin(simTimeSec * 3.0f)
        var glyphsDrawn = 0
        for (tIdx in trees.indices step 2) {
            val te = trees[tIdx]
            val segs = te.currentPhysicalState.canopySegments
            if (segs.size < 3) continue
            val rootSeg = segs[0]
            val childSeg = segs[min(2, segs.size - 1)]

            projectFn(rootSeg.x1, rootSeg.y1, rootSeg.z1, p00)
            if (p00[3] <= 0f) continue
            val sc = p00[2].coerceIn(0.45f, 2.8f)

            val ax = rootSeg.x1 - rootSeg.x0
            val ay = rootSeg.y1 - rootSeg.y0
            val az = rootSeg.z1 - rootSeg.z0
            val bx = childSeg.x1 - childSeg.x0
            val by = childSeg.y1 - childSeg.y0
            val bz = childSeg.z1 - childSeg.z0
            val aLen = sqrt(ax * ax + ay * ay + az * az).coerceAtLeast(1e-4f)
            val bLen = sqrt(bx * bx + by * by + bz * bz).coerceAtLeast(1e-4f)
            val dotAB = ((ax * bx + ay * by + az * bz) / (aLen * bLen)).coerceIn(-1f, 1f)
            val crossMag = sqrt((1.0f - dotAB * dotAB).coerceAtLeast(0f))
            val deg = (atan2(crossMag, abs(dotAB)) * (180.0f / PI.toFloat()))
            val kappa = te.maxBranchLoadRatio * 0.24f
            val glyphId = GroveRetrievedShaderMath.classifyBranchInvariantGlyph(deg, kappa)

            val cx = p00[0]
            val cy = p00[1]
            val gR = 5.5f * d * sc

            if (glyphId == 6) {
                val sdfEdge = abs(GroveRetrievedShaderMath.sdfEquilateralTriangle(0.0f, -0.25f, 0.25f))
                glyphPath.reset()
                glyphPath.moveTo(cx, cy - gR)
                glyphPath.lineTo(cx + gR * 0.866f, cy + gR * 0.5f)
                glyphPath.lineTo(cx - gR * 0.866f, cy + gR * 0.5f)
                glyphPath.close()
                linePaint.color = 0xEE33FF80.toInt()
                linePaint.strokeWidth = (1.5f + sdfEdge * 0.5f) * d
                canvas.drawPath(glyphPath, linePaint)
            } else if (glyphId == 7) {
                val sdfEdge = abs(GroveRetrievedShaderMath.sdfDiamond(0.25f, 0.0f, 0.25f))
                glyphPath.reset()
                glyphPath.moveTo(cx, cy - gR)
                glyphPath.lineTo(cx + gR, cy)
                glyphPath.lineTo(cx, cy + gR)
                glyphPath.lineTo(cx - gR, cy)
                glyphPath.close()
                linePaint.color = 0xEEFFCC1A.toInt()
                linePaint.strokeWidth = (1.5f + sdfEdge * 0.5f) * d
                canvas.drawPath(glyphPath, linePaint)
            } else if (glyphId == 8) {
                val sdfEdge = abs(GroveRetrievedShaderMath.sdfBox(0.28f, 0.0f, 0.28f, 0.28f))
                linePaint.color = 0xEE4DCCFF.toInt()
                linePaint.strokeWidth = (1.5f + sdfEdge * 0.5f) * d
                canvas.drawRect(cx - gR * 0.8f, cy - gR * 0.8f, cx + gR * 0.8f, cy + gR * 0.8f, linePaint)
            }

            if (kappa > 0.04f) {
                val heat = (kappa * 4.5f).coerceIn(0f, 1f)
                val oscR = (3.8f + (1.0f - heat) * 8.0f) * d * sc
                val cr = (26 + 229 * heat).toInt().coerceIn(0, 255)
                val cg = (255 - 204 * heat).toInt().coerceIn(0, 255)
                val cb = (204 * (1f - 0.1f * heat)).toInt().coerceIn(0, 255)
                linePaint.color = Color.argb(225, cr, cg, cb)
                linePaint.strokeWidth = 1.35f * d
                canvas.drawCircle(cx, cy + oscR, oscR, linePaint)
                fillPaint.color = 0xFFFFFFFF.toInt()
                canvas.drawCircle(cx, cy, 1.8f * d, fillPaint)
            }

            if (tIdx == 0) {
                val rw = 20f * d * sc
                val rh = 16f * d * sc
                fillPaint.color = Color.argb((54 + 26 * pulse).toInt(), 13, 166, 242)
                dstBlitRect.set(cx - rw, cy - rh, cx + rw, cy + rh)
                canvas.drawRoundRect(dstBlitRect, 4f * d, 4f * d, fillPaint)
                linePaint.color = Color.argb((215 + 35 * pulse).toInt(), 51, 245, 255)
                linePaint.strokeWidth = 1.7f * d
                canvas.drawRoundRect(dstBlitRect, 4f * d, 4f * d, linePaint)
                badgePaint.color = 0xEE80F8FF.toInt()
                canvas.drawText(String.format(Locale.US, "WGSL κ=%.2f θ=%.0f°", kappa, deg), cx - rw, cy - rh - 3f * d, badgePaint)
            }

            glyphsDrawn += 1
            if (glyphsDrawn >= 14) break
        }
    }

    fun renderVolumetricBeamsAndRasterPostFx(
        canvas: Canvas,
        w: Float,
        h: Float,
        reg: GroveFieldRegistry,
        lights: GroveLightSourceRegistry,
        rayTracer: GroveCleanRayTracer,
        vol: VolumetricMatterAndTrophicSystem,
        rhp: ResolutionHierarchyManager,
        cameraMode: GroveCameraMode,
        simTimeSec: Float,
        projectFn: (Float, Float, Float, FloatArray) -> Unit,
        d: Float,
        fillPaint: Paint,
    ) {
        val rhoRatio = (vol.meanAirDensityKgM3 / 1.204f).coerceIn(0.8f, 2.4f)
        val hasCrepuscular = !lights.isLunarDominant && cameraMode != GroveCameraMode.TOP_DOWN_ORTHO && lights.primaryIrradianceNorm > 0.22f
        val hasUv = toneProfile == GroveDisplayFidelityProfile.UV_REVEAL || toneProfile == GroveDisplayFidelityProfile.EMOTIONAL_MAP

        rawLayerDescs.clear()
        rawLayerDescs.add(RasterCompositorLayerDesc("base_clear", GrovePorterDuffOp.PD_CLEAR, 0, true))
        rawLayerDescs.add(RasterCompositorLayerDesc("opaque_sky_terrain", GrovePorterDuffOp.PD_SRC_OVER, 255, true))
        rawLayerDescs.add(RasterCompositorLayerDesc("dormant_debug_dst", GrovePorterDuffOp.PD_DST, 0, false))
        rawLayerDescs.add(RasterCompositorLayerDesc("crepuscular_beams", GrovePorterDuffOp.PD_SRC_OVER, if (hasCrepuscular) 96 else 0, hasCrepuscular))
        rawLayerDescs.add(RasterCompositorLayerDesc("uv_glyph_trace", GrovePorterDuffOp.PD_SRC_OVER, if (hasUv) 118 else 0, hasUv))
        rawLayerDescs.add(RasterCompositorLayerDesc("bloom_vignette_lut", GrovePorterDuffOp.PD_PLUS_ADDITIVE, 140, true))
        pdEliminatedOpsLastFrame = GrovePorterDuffLayerFuser.fuseLayerStack(rawLayerDescs, fusedLayerDescs)

        if (hasCrepuscular && rayTracer.gridW == reg.sizeX) {
            fillPaint.shader = null
            val beamStep = 4
            var beamsDrawn = 0
            for (gz in 3 until reg.sizeZ - 3 step beamStep) {
                for (gx in 3 until reg.sizeX - 3 step beamStep) {
                    val i2 = gz * reg.sizeX + gx
                    val trans = rayTracer.directBeamTransmittance2D[i2]
                    val neighborShade = 1.0f - rayTracer.directBeamTransmittance2D[gz * reg.sizeX + (gx - 2).coerceAtLeast(0)]
                    if (trans > 0.72f && neighborShade > 0.28f && beamsDrawn < 9) {
                        val wx = (gx + 0.5f) * reg.cellSizeX
                        val wz = (gz + 0.5f) * reg.cellSizeZ
                        val gy0 = reg.terrainElevationM[i2] + 0.05f
                        val shaftLen = 3.4f
                        val topX = wx + lights.primaryDirX * shaftLen
                        val topY = gy0 + lights.primaryDirY * shaftLen
                        val topZ = wz + lights.primaryDirZ * shaftLen

                        projectFn(wx, gy0, wz, p00)
                        projectFn(topX, topY, topZ, p10)
                        if (p00[3] > 0f && p10[3] > 0f) {
                            val halfWBot = (13.0f * d * p00[2]).coerceIn(5f * d, 32f * d)
                            val halfWTop = (7.5f * d * p10[2]).coerceIn(3f * d, 20f * d)
                            rayBeamPath.reset()
                            rayBeamPath.moveTo(p10[0] - halfWTop, p10[1])
                            rayBeamPath.lineTo(p10[0] + halfWTop, p10[1])
                            rayBeamPath.lineTo(p00[0] + halfWBot, p00[1])
                            rayBeamPath.lineTo(p00[0] - halfWBot, p00[1])
                            rayBeamPath.close()

                            val shimmer = 0.88f + 0.12f * sin(simTimeSec * 1.4f + gx + gz)
                            val beamAlpha = (24.0f * rhoRatio * lights.primaryIrradianceNorm * shimmer).toInt().coerceIn(10, 58)
                            val colTop = Color.argb(
                                beamAlpha,
                                (lights.primaryColorR * 255f).toInt().coerceIn(0, 255),
                                (lights.primaryColorG * 238f).toInt().coerceIn(0, 255),
                                (lights.primaryColorB * 188f).toInt().coerceIn(0, 255),
                            )
                            fillPaint.color = 0xFFFFFFFF.toInt()
                            fillPaint.shader = LinearGradient(p10[0], p10[1], p00[0], p00[1], colTop, 0x00FFFFFF, Shader.TileMode.CLAMP)
                            canvas.drawPath(rayBeamPath, fillPaint)

                            // Luminous golden inner sunbeam core for volumetric depth
                            val coreTop = halfWTop * 0.45f
                            val coreBot = halfWBot * 0.45f
                            rayBeamPath.reset()
                            rayBeamPath.moveTo(p10[0] - coreTop, p10[1])
                            rayBeamPath.lineTo(p10[0] + coreTop, p10[1])
                            rayBeamPath.lineTo(p00[0] + coreBot, p00[1])
                            rayBeamPath.lineTo(p00[0] - coreBot, p00[1])
                            rayBeamPath.close()
                            val colCore = Color.argb((beamAlpha * 0.72f).toInt().coerceIn(4, 48), 255, 244, 206)
                            fillPaint.shader = LinearGradient(p10[0], p10[1], p00[0], p00[1], colCore, 0x00FFFFFF, Shader.TileMode.CLAMP)
                            canvas.drawPath(rayBeamPath, fillPaint)
                            fillPaint.shader = null
                            beamsDrawn += 1
                        }
                    }
                }
            }
        }

        linR.fill(0f)
        linG.fill(0f)
        linB.fill(0f)
        linUv.fill(0f)

        for (i in lights.emitters.indices) {
            val em = lights.emitters[i]
            if (!em.active || em.kind == GroveLightEmitterKind.SKY_CANOPY_HEMISPHERE) continue
            if (em.kind == GroveLightEmitterKind.DIRECTIONAL_SUN_MOON) continue
            projectFn(em.x, em.y, em.z, p00)
            if (p00[3] <= 0f) continue
            val bx = ((p00[0] / w) * bufW).toInt()
            val by = ((p00[1] / h) * bufH).toInt()
            if (bx !in -6..(bufW + 5) || by !in -6..(bufH + 5)) continue

            if (em.kind == GroveLightEmitterKind.STEWARD_TRAVELING_LANTERN) continue
            val radCells = when (em.kind) {
                GroveLightEmitterKind.SANCTUARY_CANDLE_65W -> 3
                GroveLightEmitterKind.EIGHT_POINT_GLYPH_STAR -> 3
                else -> 2
            }
            val energy = (em.intensityWattsOrLux / 145.0f).coerceIn(0.08f, 0.48f) * em.flickerFactor
            val isUvSource = (em.kind == GroveLightEmitterKind.EIGHT_POINT_GLYPH_STAR || em.kind == GroveLightEmitterKind.BIOLUMINESCENT_GLOWCAP)

            for (dy in -radCells..radCells) {
                val yy = by + dy
                if (yy !in 0 until bufH) continue
                val row = yy * bufW
                for (dx in -radCells..radCells) {
                    val xx = bx + dx
                    if (xx !in 0 until bufW) continue
                    val d2 = (dx * dx + dy * dy).toFloat()
                    val fall = exp(-d2 / max(2.0f, (radCells * radCells * 0.42f)))
                    val idx = row + xx
                    linR[idx] += em.colorR * energy * fall
                    linG[idx] += em.colorG * energy * fall
                    linB[idx] += em.colorB * energy * fall
                    if (isUvSource) {
                        linUv[idx] += energy * fall * 1.15f
                    }
                }
            }
        }

        val bloomIntensity = 0.35f
        for (i in 0 until bufW * bufH) {
            val lum = 0.2126f * linR[i] + 0.7152f * linG[i] + 0.0722f * linB[i]
            val excess = max(0.0f, lum - 0.62f)
            val scale = if (lum > 1e-4f) (excess / lum) else 0.0f
            bloomBrightR[i] = linR[i] * scale
            bloomBrightG[i] = linG[i] * scale
            bloomBrightB[i] = linB[i] * scale
        }

        for (y in 1 until bufH - 1) {
            val row = y * bufW
            for (x in 1 until bufW - 1) {
                val idx = row + x
                bloomBlurR[idx] = 0.36f * bloomBrightR[idx] + 0.16f * (bloomBrightR[idx - 1] + bloomBrightR[idx + 1] + bloomBrightR[idx - bufW] + bloomBrightR[idx + bufW])
                bloomBlurG[idx] = 0.36f * bloomBrightG[idx] + 0.16f * (bloomBrightG[idx - 1] + bloomBrightG[idx + 1] + bloomBrightG[idx - bufW] + bloomBrightG[idx + bufW])
                bloomBlurB[idx] = 0.36f * bloomBrightB[idx] + 0.16f * (bloomBrightB[idx - 1] + bloomBrightB[idx + 1] + bloomBrightB[idx - bufW] + bloomBrightB[idx + bufW])
            }
        }

        val stationaryTaa = (rasterMode == GroveRasterEffectMode.TAA_TEMPORAL_ACCUM && rhp.observerSpeedMps < 0.25f)
        for (y in 0 until bufH) {
            val ny = (y.toFloat() / (bufH - 1).toFloat())
            val dyC = (ny - 0.5f) * 2.0f
            val horizonBand = if (cameraMode == GroveCameraMode.TOP_DOWN_ORTHO) {
                0.0f
            } else {
                exp(-((ny - 0.40f) * (ny - 0.40f)) / 0.032f) * 0.18f * rhoRatio
            }
            val row = y * bufW
            for (x in 0 until bufW) {
                val nx = (x.toFloat() / (bufW - 1).toFloat())
                val dxC = (nx - 0.5f) * 2.0f
                val idx = row + x

                val rH = linR[idx] + bloomBlurR[idx] * bloomIntensity + lights.skyAmbientR * horizonBand
                val gH = linG[idx] + bloomBlurG[idx] * bloomIntensity + lights.skyAmbientG * horizonBand
                val bH = linB[idx] + bloomBlurB[idx] * bloomIntensity + lights.skyAmbientB * horizonBand
                val uv = linUv[idx]

                val vigDist = sqrt(dxC * dxC + dyC * dyC)
                val vigDark = ((vigDist - 0.72f) / 0.72f).coerceIn(0.0f, 1.0f).pow(1.4f) * 0.25f

                val rgb = GroveRetrievedShaderMath.applyDisplayFidelityPixel(rH, gH, bH, uv, toneProfile)
                val pr = (rgb ushr 16) and 0xFF
                val pg = (rgb ushr 8) and 0xFF
                val pb = rgb and 0xFF

                val lightAlpha = ((max(pr, max(pg, pb)) * 0.28f)).toInt().coerceIn(0, 56)
                val vigAlpha = (vigDark * 150.0f).toInt().coerceIn(0, 72)

                val outCol = if (lightAlpha >= vigAlpha) {
                    (lightAlpha shl 24) or (pr shl 16) or (pg shl 8) or pb
                } else {
                    (vigAlpha shl 24) or (13 shl 16) or (13 shl 8) or 26
                }

                if (stationaryTaa && taaInitialized) {
                    val hist = taaHistoryArgb[idx]
                    val ha = ((outCol ushr 24) * 4 + (hist ushr 24)) / 5
                    val hr = (((outCol ushr 16) and 0xFF) * 4 + ((hist ushr 16) and 0xFF)) / 5
                    val hg = (((outCol ushr 8) and 0xFF) * 4 + ((hist ushr 8) and 0xFF)) / 5
                    val hb = ((outCol and 0xFF) * 4 + (hist and 0xFF)) / 5
                    val taaCol = (ha shl 24) or (hr shl 16) or (hg shl 8) or hb
                    srcArgb[idx] = taaCol
                    taaHistoryArgb[idx] = taaCol
                } else {
                    srcArgb[idx] = outCol
                    taaHistoryArgb[idx] = outCol
                }
            }
        }
        taaInitialized = true

        if (rasterMode == GroveRasterEffectMode.FXAA_LUMA_BLOOM) {
            applyFxaaLumaPass(srcArgb, bufW, bufH)
        }

        scanlineSpansBlittedLastFrame = when (rasterMode) {
            GroveRasterEffectMode.SUPEREAGLE_2X_BLOOM,
            GroveRasterEffectMode.TAA_TEMPORAL_ACCUM -> scaleSuperEagle2x(srcArgb, bufW, bufH, scaledOutArgb)
            GroveRasterEffectMode.FXAA_LUMA_BLOOM,
            GroveRasterEffectMode.SHINBUASA_Q16_SCANLINE -> blitQ16FixedPoint(srcArgb, bufW, bufH, scaledOutArgb, outW, outH)
        }

        var bmp = postFxBitmap
        if (bmp == null || bmp.width != outW || bmp.height != outH) {
            bmp = Bitmap.createBitmap(outW, outH, Bitmap.Config.ARGB_8888)
            postFxBitmap = bmp
        }
        bmp.setPixels(scaledOutArgb, 0, outW, 0, 0, outW, outH)

        fillPaint.shader = null
        fillPaint.color = 0xFFFFFFFF.toInt()
        fillPaint.isFilterBitmap = (rasterMode != GroveRasterEffectMode.SHINBUASA_Q16_SCANLINE)
        dstBlitRect.set(1f, 1f, w - 1f, h - 1f)
        canvas.drawBitmap(bmp, null, dstBlitRect, fillPaint)
        fillPaint.isFilterBitmap = true

        val veilArgb = when (toneProfile) {
            GroveDisplayFidelityProfile.WARM_BALANCED -> Color.argb(14, 255, 214, 158)
            GroveDisplayFidelityProfile.COOL_NEUTRAL -> Color.argb(14, 175, 220, 255)
            GroveDisplayFidelityProfile.HIGH_CONTRAST -> Color.argb(12, 12, 18, 24)
            GroveDisplayFidelityProfile.SOFT_DIFFUSE -> Color.argb(18, 235, 228, 210)
            GroveDisplayFidelityProfile.UV_REVEAL -> Color.argb(34, 92, 38, 215)
            GroveDisplayFidelityProfile.EMOTIONAL_MAP -> Color.argb(22, 245, 118, 185)
        }
        fillPaint.color = veilArgb
        canvas.drawRoundRect(dstBlitRect, 16f * d, 16f * d, fillPaint)

        if (!lights.isLunarDominant && cameraMode != GroveCameraMode.TOP_DOWN_ORTHO) {
            drawSunlitAtmosphereDustMotes(canvas, w, h, reg, lights, simTimeSec, projectFn, d, fillPaint)
        }

        // Subtle peripheral optical framing vignette
        val vigR = max(w, h) * 0.78f
        fillPaint.shader = RadialGradient(
            w * 0.5f, h * 0.5f, vigR,
            intArrayOf(0x00000000, 0x00000000, 0x3002080C),
            floatArrayOf(0f, 0.72f, 1f),
            Shader.TileMode.CLAMP,
        )
        canvas.drawRoundRect(dstBlitRect, 16f * d, 16f * d, fillPaint)
        fillPaint.shader = null
    }

    private fun drawSunlitAtmosphereDustMotes(
        canvas: Canvas,
        w: Float,
        h: Float,
        reg: GroveFieldRegistry,
        lights: GroveLightSourceRegistry,
        simTimeSec: Float,
        projectFn: (Float, Float, Float, FloatArray) -> Unit,
        d: Float,
        fillPaint: Paint,
    ) {
        val extX = reg.worldExtentX()
        val extZ = reg.worldExtentZ()
        val irr = lights.primaryIrradianceNorm.coerceIn(0.2f, 1.0f)
        fillPaint.shader = null
        for (i in 0 until 28) {
            val h1 = (i * 1103515245 + 12345) and 0x7FFFFFFF
            val wx = extX * (0.14f + 0.72f * ((h1 and 0xFF) / 255.0f)) + 0.35f * sin(simTimeSec * 0.55f + i * 0.8f)
            val wz = extZ * (0.14f + 0.72f * (((h1 ushr 8) and 0xFF) / 255.0f)) + 0.35f * cos(simTimeSec * 0.48f + i * 1.1f)
            val gy = reg.terrainHeightAt(wx, wz)
            val wy = gy + 0.45f + 2.4f * (((h1 ushr 16) and 0xFF) / 255.0f) + 0.22f * sin(simTimeSec * 1.3f + i)
            projectFn(wx, wy, wz, p00)
            if (p00[3] > 0.6f && p00[0] in 6f..(w - 6f) && p00[1] in 6f..(h - 6f)) {
                val pulse = 0.45f + 0.55f * sin(simTimeSec * 2.1f + i * 1.7f)
                val alpha = (irr * pulse * 138f).toInt().coerceIn(14, 148)
                val rad = (1.1f + 0.5f * (i % 3)) * d * (p00[2] / 28f).coerceIn(0.6f, 1.8f)
                fillPaint.color = Color.argb(alpha, 255, 236, 178)
                canvas.drawCircle(p00[0], p00[1], rad, fillPaint)
            }
        }
    }

    private fun applyFxaaLumaPass(buf: IntArray, bw: Int, bh: Int) {
        for (y in 1 until bh - 1) {
            val row = y * bw
            for (x in 1 until bw - 1) {
                val idx = row + x
                val c = buf[idx]
                val n = buf[idx - bw]
                val s = buf[idx + bw]
                val w = buf[idx - 1]
                val e = buf[idx + 1]
                val lumC = ((c ushr 16) and 0xFF) * 2 + ((c ushr 8) and 0xFF) * 5 + (c and 0xFF)
                val lumN = ((n ushr 16) and 0xFF) * 2 + ((n ushr 8) and 0xFF) * 5 + (n and 0xFF)
                val lumS = ((s ushr 16) and 0xFF) * 2 + ((s ushr 8) and 0xFF) * 5 + (s and 0xFF)
                val lumW = ((w ushr 16) and 0xFF) * 2 + ((w ushr 8) and 0xFF) * 5 + (w and 0xFF)
                val lumE = ((e ushr 16) and 0xFF) * 2 + ((e ushr 8) and 0xFF) * 5 + (e and 0xFF)
                val lMax = max(lumC, max(max(lumN, lumS), max(lumW, lumE)))
                val lMin = min(lumC, min(min(lumN, lumS), min(lumW, lumE)))
                if (lMax - lMin > 180) {
                    val aa = (((c ushr 24) and 0xFF) * 2 + ((w ushr 24) and 0xFF) + ((e ushr 24) and 0xFF)) ushr 2
                    val rr = (((c ushr 16) and 0xFF) * 2 + ((w ushr 16) and 0xFF) + ((e ushr 16) and 0xFF)) ushr 2
                    val gg = (((c ushr 8) and 0xFF) * 2 + ((w ushr 8) and 0xFF) + ((e ushr 8) and 0xFF)) ushr 2
                    val bb = ((c and 0xFF) * 2 + (w and 0xFF) + (e and 0xFF)) ushr 2
                    buf[idx] = (aa shl 24) or (rr shl 16) or (gg shl 8) or bb
                }
            }
        }
    }

    fun inspectBundledShaderSource(context: Context, mode: GroveShaderProgramMode = shaderMode): String {
        return runCatching {
            context.assets.open("grove_shaders/${mode.assetFile}").bufferedReader(Charsets.UTF_8).use { reader ->
                val lines = reader.readLines()
                "=== grove_shaders/${mode.assetFile} (${lines.size} lines) ===\n" +
                    lines.take(18).joinToString("\n")
            }
        }.getOrElse { err ->
            "Shader asset lookup error (${mode.assetFile}): ${err.message}"
        }
    }

    fun formatShaderRayRasterReadout(lights: GroveLightSourceRegistry, rt: GroveCleanRayTracer): String {
        return String.format(
            Locale.US,
            "SHADER & RASTER [%s • %s • %s] PD-Fold=%d ops • Spans=%d • DirtyMerged=%d\n" +
                "RAY TRACER & LIGHTS [%s • %s (%d active)] BVH=%d prims • Rays=%d/f (Stride %d, ShadHits=%d, ReflHits=%d)",
            shaderMode.label,
            toneProfile.label,
            rasterMode.label,
            pdEliminatedOpsLastFrame,
            scanlineSpansBlittedLastFrame,
            dirtyRectMerger.mergedCountThisFrame,
            rt.mirrorMode.label,
            lights.lightRigPreset.label,
            lights.activeEmitterCount,
            rt.primitiveCount,
            rt.raysTracedLastFrame,
            rt.activeRaySampleStride,
            rt.shadowHitsLastFrame,
            rt.reflectionHitsLastFrame,
        )
    }
}
