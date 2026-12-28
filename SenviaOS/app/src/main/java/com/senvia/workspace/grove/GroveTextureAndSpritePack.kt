package com.senvia.workspace.grove

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.BitmapShader
import android.graphics.Canvas
import android.graphics.Matrix
import android.graphics.Paint
import android.graphics.Rect
import android.graphics.RectF
import android.graphics.Shader
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.ln
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sin
import kotlin.math.sqrt

enum class GroveMaterialTexture(val assetFileName: String, val isSeamlessTile: Boolean) {
    FOREST_MOSS_LOAM("forest_moss_loam.png", true),
    MEADOW_SUN_GRASS("meadow_sun_grass.png", true),
    BASALT_RIDGE_STONE("basalt_ridge_stone.png", true),
    POND_CAUSTIC_WATER("pond_caustic_water.png", true),
    BARK_CEDAR_FIBROUS("bark_cedar_fibrous.png", true),
    BARK_MAPLE_LICHEN("bark_maple_lichen.png", true),
    FOLIAGE_MAPLE_AMBER("foliage_maple_amber.png", false),
    FOLIAGE_CONIFER_BOUGH("foliage_conifer_bough.png", false),
    FOLIAGE_ALDER_SERRATE("foliage_alder_serrate.png", false),
    PELAGE_DEER_RUSSET("pelage_deer_russet.png", true),
    PLUMAGE_AVIAN_IRIDESCENT("plumage_avian_iridescent.png", true),
    SCALES_RIPARIAN_DORSAL("scales_riparian_dorsal.png", true),
    BARK_PINE_PUZZLE("bark_pine_puzzle.png", true),
    FOLIAGE_PINE_FASCICLES("foliage_pine_fascicles.png", false),
    FOLIAGE_VINE_MAPLE_PALMATE("foliage_vine_maple_palmate.png", false),
    UNDERSTORY_ROSE_PETAL_DEW("understory_rose_petal_dew.png", false),
    MOSS_CUSHION_BRYOPHYTE("moss_cushion_bryophyte.png", true),
    SOIL_HUMUS_CRUMB("soil_humus_crumb.png", true),
    PELAGE_COTTONTAIL_AGOUTI("pelage_cottontail_agouti.png", true),
}

enum class GroveSpriteSheetId(val assetFileName: String, val frameCount: Int) {
    CANDLE_FLAME("sprites_candle_flame.png", 4),
    FALLING_MAPLE_LEAVES("sprites_falling_maple_leaves.png", 4),
    POLLEN_FIREFLIES("sprites_pollen_fireflies.png", 4),
    KEYSTONE_AURAS("sprites_keystone_auras.png", 4),
    WATER_RIPPLES("sprites_water_ripples.png", 4),
    RAINDROPS_AND_DEW("sprites_raindrops_dew.png", 4),
    FOREST_DECOMPOSER_BUGS("sprites_forest_bugs.png", 4),
}

enum class AnimalAnatomyDisplayMode(val label: String) {
    COAT_FUR_FEATHERS("Skin/Fur/Feathers"),
    EXPOSED_MUSCLES("Muscle & Tendons"),
    PURE_SKELETON("Skeleton"),
    SKELETON_MUSCLE_XRAY("Bone+Muscle X-Ray"),
}

/**
 * Precomputed 5-level GPU-friendly Mipmap Chain (Mip 0 = 128x128 .. Mip 4 = 8x8)
 * with cached REPEAT/CLAMP BitmapShaders so zero Bitmaps or Shaders allocate during onDraw().
 * Directly honors ResolutionHierarchyProtocol's textureMip and Mip-OFF (768x1080 full-res) mode.
 */
class MipTextureChain(
    baseBitmap: Bitmap,
    tileRepeat: Boolean,
) {
    val mipBitmaps: Array<Bitmap> = run {
        val levels = ArrayList<Bitmap>(5)
        var curW = baseBitmap.width.coerceAtLeast(8)
        var curH = baseBitmap.height.coerceAtLeast(8)
        levels.add(baseBitmap)
        for (lvl in 1..4) {
            curW = (curW / 2).coerceAtLeast(8)
            curH = (curH / 2).coerceAtLeast(8)
            levels.add(Bitmap.createScaledBitmap(baseBitmap, curW, curH, true))
        }
        levels.toTypedArray()
    }
    val mipShaders: Array<BitmapShader> = run {
        val mode = if (tileRepeat) Shader.TileMode.REPEAT else Shader.TileMode.CLAMP
        Array(mipBitmaps.size) { idx ->
            BitmapShader(mipBitmaps[idx], mode, mode)
        }
    }
    private val shaderMatrix = Matrix()

    fun bitmapAtMip(mipLevel: Int, mipFilteringEnabled: Boolean): Bitmap {
        val idx = if (!mipFilteringEnabled) 0 else mipLevel.coerceIn(0, mipBitmaps.size - 1)
        return mipBitmaps[idx]
    }

    fun configuredShader(
        mipLevel: Int,
        mipFilteringEnabled: Boolean,
        scaleX: Float,
        scaleY: Float,
        offsetX: Float = 0f,
        offsetY: Float = 0f,
        rotationDeg: Float = 0f,
        pivotX: Float = 0f,
        pivotY: Float = 0f,
    ): BitmapShader {
        val idx = if (!mipFilteringEnabled) 0 else mipLevel.coerceIn(0, mipShaders.size - 1)
        val bmp = mipBitmaps[idx]
        val shader = mipShaders[idx]
        // Scale inverse to mip downsampling so world-space UV frequency stays invariant across Mip 0..4!
        val mipCompensation = (128.0f / bmp.width.coerceAtLeast(1).toFloat())
        shaderMatrix.reset()
        shaderMatrix.postScale(scaleX * mipCompensation, scaleY * mipCompensation)
        if (rotationDeg != 0f) {
            shaderMatrix.postRotate(rotationDeg, pivotX, pivotY)
        }
        shaderMatrix.postTranslate(offsetX, offsetY)
        shader.setLocalMatrix(shaderMatrix)
        return shader
    }

    /**
     * Configures a non-repeating world-anchored BitmapShader with Wang-hashed texel phase offset,
     * anisotropic UV frequency jitter (`0.81x..1.19x`), mirror flip parity (`+-1`), and either
     * 16-angle irrational rotation (for isotropic soil/grass/stone/moss/water) or natural fiber-twist
     * jitter (`baseRotationDeg +- 9.5 deg`, for directional bark/fur/plumage).
     */
    fun configuredVariedShader(
        mipLevel: Int,
        mipFilteringEnabled: Boolean,
        baseScaleX: Float,
        baseScaleY: Float,
        anchorScreenX: Float,
        anchorScreenY: Float,
        spatialHash: Int,
        allowIsotropicRotation: Boolean = true,
        baseRotationDeg: Float = 0f,
    ): BitmapShader {
        val idx = if (!mipFilteringEnabled) 0 else mipLevel.coerceIn(0, mipShaders.size - 1)
        val bmp = mipBitmaps[idx]
        val shader = mipShaders[idx]
        val mipCompensation = (128.0f / bmp.width.coerceAtLeast(1).toFloat())

        val jx = GroveTextureVariance.scaleJitter(spatialHash, 2, 0.19f)
        val jy = GroveTextureVariance.scaleJitter(spatialHash, 9, 0.19f)
        val flipX = if (allowIsotropicRotation) GroveTextureVariance.mirrorParity(spatialHash, 18) else 1.0f
        val flipY = if (allowIsotropicRotation) GroveTextureVariance.mirrorParity(spatialHash, 19) else 1.0f
        val phaseU = GroveTextureVariance.uvPhaseOffsetPx(spatialHash, 6)
        val phaseV = GroveTextureVariance.uvPhaseOffsetPx(spatialHash, 14)
        val rotDeg = if (allowIsotropicRotation) {
            baseRotationDeg + GroveTextureVariance.isotropicRotationDeg(spatialHash)
        } else {
            baseRotationDeg + GroveTextureVariance.signedFromHash(spatialHash, 5) * 9.5f
        }

        shaderMatrix.reset()
        shaderMatrix.postTranslate(phaseU, phaseV)
        shaderMatrix.postScale(baseScaleX * jx * flipX * mipCompensation, baseScaleY * jy * flipY * mipCompensation)
        if (rotDeg != 0f) {
            shaderMatrix.postRotate(rotDeg, 0f, 0f)
        }
        shaderMatrix.postTranslate(anchorScreenX, anchorScreenY)
        shader.setLocalMatrix(shaderMatrix)
        return shader
    }

    /**
     * Continuous floating-point trilinear mip level with anisotropic oblique foreshortening compensation
     * so grazing forest floor, bark, and root surfaces sample sharper mip levels without shimmering.
     */
    fun sampleContinuousTrilinearMip(effPixelScale: Float, obliqueCos: Float = 1.0f): Float {
        val baseTexelsPerPx = (1.0f / effPixelScale.coerceAtLeast(0.0625f)).coerceAtLeast(0.5f)
        val anisoComp = obliqueCos.coerceIn(0.25f, 1.0f)
        val rho = (baseTexelsPerPx * sqrt(anisoComp)).coerceAtLeast(1.0f)
        val log2Rho = ln(rho) / 0.6931472f
        return log2Rho.coerceIn(0.0f, (mipBitmaps.size - 1).toFloat())
    }
}

class SpriteSheetAsset(
    val bitmap: Bitmap,
    val frameCount: Int,
) {
    private val frameRects: Array<Rect> = run {
        val fw = (bitmap.width / frameCount.coerceAtLeast(1)).coerceAtLeast(1)
        val fh = bitmap.height.coerceAtLeast(1)
        Array(frameCount) { f ->
            Rect(f * fw, 0, (f + 1) * fw, fh)
        }
    }

    fun drawFrame(
        canvas: Canvas,
        frameIndex: Int,
        centerX: Float,
        centerY: Float,
        halfWidthPx: Float,
        halfHeightPx: Float,
        destScratch: RectF,
        paint: Paint,
        rotationDeg: Float = 0f,
    ) {
        val f = ((frameIndex % frameCount) + frameCount) % frameCount
        destScratch.set(centerX - halfWidthPx, centerY - halfHeightPx, centerX + halfWidthPx, centerY + halfHeightPx)
        if (rotationDeg != 0f) {
            canvas.save()
            canvas.rotate(rotationDeg, centerX, centerY)
            canvas.drawBitmap(bitmap, frameRects[f], destScratch, paint)
            canvas.restore()
        } else {
            canvas.drawBitmap(bitmap, frameRects[f], destScratch, paint)
        }
    }
}

/**
 * Lazy asset-backed Sanctuary Grove Texture & Active Sprite Pack manager.
 * Falls back gracefully to a procedural checker bitmap only if called in headless tests without assets.
 */
object GroveTexturePack {
    @Volatile private var loaded: Boolean = false
    private val chains = HashMap<GroveMaterialTexture, MipTextureChain>()
    private val sprites = HashMap<GroveSpriteSheetId, SpriteSheetAsset>()

    @Synchronized
    fun ensureLoaded(context: Context) {
        if (loaded) return
        val am = context.assets
        for (tex in GroveMaterialTexture.values()) {
            val raw = runCatching {
                am.open("grove_textures/${tex.assetFileName}").use { stream ->
                    BitmapFactory.decodeStream(stream)
                }
            }.getOrNull() ?: createFallbackBitmap(128, 128)
            val naturalBmp = enhanceMaterialTextureNatural(raw, tex)
            chains[tex] = MipTextureChain(naturalBmp, tileRepeat = tex.isSeamlessTile)
        }
        for (sp in GroveSpriteSheetId.values()) {
            val bmp = runCatching {
                am.open("grove_textures/${sp.assetFileName}").use { stream ->
                    BitmapFactory.decodeStream(stream)
                }
            }.getOrNull() ?: createFallbackBitmap(256, 64)
            sprites[sp] = SpriteSheetAsset(bmp, sp.frameCount)
        }
        loaded = true
    }

    private fun enhanceMaterialTextureNatural(src: Bitmap, tex: GroveMaterialTexture): Bitmap {
        val w = src.width.coerceAtLeast(8)
        val h = src.height.coerceAtLeast(8)
        val bmp = if (src.isMutable && src.config == Bitmap.Config.ARGB_8888) src
        else src.copy(Bitmap.Config.ARGB_8888, true) ?: createFallbackBitmap(w, h)
        val pixels = IntArray(w * h)
        bmp.getPixels(pixels, 0, w, 0, 0, w, h)
        val seed = tex.ordinal * 2654435761L.toInt()
        for (y in 0 until h) {
            val fy = y.toFloat() / h.toFloat()
            for (x in 0 until w) {
                val fx = x.toFloat() / w.toFloat()
                val idx = y * w + x
                val c = pixels[idx]
                val a = (c ushr 24) and 0xFF
                if (a < 8) continue
                var r = (c ushr 16) and 0xFF
                var g = (c ushr 8) and 0xFF
                var b = c and 0xFF

                val w1 = sin((fx * 6.283185f * 2f) + (seed and 0xF)) * cos((fy * 6.283185f * 2f))
                val w2 = sin((fx * 6.283185f * 5f - fy * 6.283185f * 3f) + ((seed ushr 4) and 0xF))
                val hVal = (((x * 374761393 + y * 668265263 + seed) xor ((x * 1274126177) ushr 13)) and 255) / 255.0f - 0.5f
                val relief = 1.0f + 0.14f * w1 + 0.09f * w2 + 0.10f * hVal
                // Organic earthiness & botanical toning by material role
                val luma = (r * 0.299f + g * 0.587f + b * 0.114f)
                when {
                    tex.name.startsWith("FOLIAGE") -> {
                        val blendLuma = luma * 0.22f
                        r = ((r * 0.78f + blendLuma) * relief).toInt().coerceIn(0, 255)
                        g = ((g * 0.80f + blendLuma * 1.06f) * relief).toInt().coerceIn(0, 255)
                        b = ((b * 0.74f + blendLuma * 0.85f) * relief).toInt().coerceIn(0, 255)
                    }
                    tex.name.startsWith("BARK") || tex == GroveMaterialTexture.SOIL_HUMUS_CRUMB -> {
                        val grain = 1.0f + 0.16f * sin(fx * 6.283185f * 7f + w2) + 0.08f * hVal
                        r = (r * grain * 0.96f).toInt().coerceIn(0, 255)
                        g = (g * grain * 0.93f).toInt().coerceIn(0, 255)
                        b = (b * grain * 0.88f).toInt().coerceIn(0, 255)
                    }
                    tex == GroveMaterialTexture.BASALT_RIDGE_STONE -> {
                        val speckle = if (hVal > 0.36f) 1.14f else if (hVal < -0.36f) 0.84f else 1.0f
                        r = (r * relief * speckle).toInt().coerceIn(0, 255)
                        g = (g * relief * speckle).toInt().coerceIn(0, 255)
                        b = (b * relief * speckle * 1.02f).toInt().coerceIn(0, 255)
                    }
                    else -> {
                        r = (r * relief).toInt().coerceIn(0, 255)
                        g = (g * relief).toInt().coerceIn(0, 255)
                        b = (b * relief).toInt().coerceIn(0, 255)
                    }
                }
                pixels[idx] = (a shl 24) or (r shl 16) or (g shl 8) or b
            }
        }
        bmp.setPixels(pixels, 0, w, 0, 0, w, h)
        return bmp
    }

    fun chain(tex: GroveMaterialTexture): MipTextureChain? = chains[tex]

    fun sprite(id: GroveSpriteSheetId): SpriteSheetAsset? = sprites[id]

    /**
     * Builds a seamless power-of-two albedo bitmap (`sizePx x sizePx`) for hardware OpenGL ES 2.0
     * mipmapped trilinear + anisotropic sampling, blending primary/secondary material textures when
     * loaded or synthesizing organic procedural grain as a safe fallback.
     */
    fun buildSeamlessGlPbrTileBitmap(
        texPrimary: GroveMaterialTexture,
        texSecondary: GroveMaterialTexture? = null,
        sizePx: Int = 256,
    ): Bitmap {
        val sz = sizePx.coerceIn(64, 512)
        val primRaw = chains[texPrimary]?.bitmapAtMip(0, false)
        val secRaw = if (texSecondary != null) chains[texSecondary]?.bitmapAtMip(0, false) else null
        val out = Bitmap.createBitmap(sz, sz, Bitmap.Config.ARGB_8888)
        if (primRaw != null) {
            val cnv = Canvas(out)
            val paint = Paint(Paint.FILTER_BITMAP_FLAG or Paint.DITHER_FLAG)
            val pScaled = Bitmap.createScaledBitmap(primRaw, sz, sz, true)
            cnv.drawBitmap(pScaled, 0f, 0f, paint)
            if (secRaw != null) {
                val sScaled = Bitmap.createScaledBitmap(secRaw, sz, sz, true)
                paint.alpha = 96
                cnv.drawBitmap(sScaled, 0f, 0f, paint)
            }
            return out
        }
        val px = IntArray(sz * sz)
        val isBark = texPrimary.name.startsWith("BARK")
        val isStone = texPrimary == GroveMaterialTexture.BASALT_RIDGE_STONE
        val seed = texPrimary.ordinal * 1973 + 41
        for (y in 0 until sz) {
            val v = y.toFloat() / sz.toFloat()
            for (x in 0 until sz) {
                val u = x.toFloat() / sz.toFloat()
                val tau = 6.2831855f
                val f1 = sin(u * tau * 3f + seed) * cos(v * tau * 3f)
                val f2 = sin(u * tau * (if (isBark) 14f else 7f) + v * tau * (if (isBark) 2f else 5f))
                val f3 = cos(u * tau * 17f - v * tau * 13f) * 0.5f
                val grain = (0.5f + 0.22f * f1 + 0.18f * f2 + 0.10f * f3).coerceIn(0.08f, 1.0f)
                val r = when {
                    isBark -> (72f + 68f * grain).toInt()
                    isStone -> (82f + 78f * grain).toInt()
                    else -> (58f + 62f * grain).toInt()
                }.coerceIn(0, 255)
                val g = when {
                    isBark -> (56f + 50f * grain).toInt()
                    isStone -> (88f + 80f * grain).toInt()
                    else -> (86f + 74f * grain).toInt()
                }.coerceIn(0, 255)
                val b = when {
                    isBark -> (42f + 36f * grain).toInt()
                    isStone -> (94f + 82f * grain).toInt()
                    else -> (52f + 46f * grain).toInt()
                }.coerceIn(0, 255)
                px[y * sz + x] = (0xFF shl 24) or (r shl 16) or (g shl 8) or b
            }
        }
        out.setPixels(px, 0, sz, 0, 0, sz, sz)
        return out
    }

    /**
     * Synthesizes a seamless tangent-space Sobel/Scharr normal map (`RGB = (nx, ny, nz) * 0.5 + 0.5`)
     * with micro-cavity roughness packed into the alpha channel (`A = 0..255`).
     */
    fun synthesizePbrNormalAndRoughnessMap(
        albedo: Bitmap,
        reliefScale: Float,
        baseRoughness: Float,
    ): Bitmap {
        val w = albedo.width.coerceAtLeast(8)
        val h = albedo.height.coerceAtLeast(8)
        val srcPx = IntArray(w * h)
        val outPx = IntArray(w * h)
        albedo.getPixels(srcPx, 0, w, 0, 0, w, h)
        val luma = FloatArray(w * h)
        for (i in srcPx.indices) {
            val c = srcPx[i]
            val r = (c ushr 16) and 0xFF
            val g = (c ushr 8) and 0xFF
            val b = c and 0xFF
            luma[i] = (0.2126f * r + 0.7152f * g + 0.0722f * b) / 255.0f
        }
        fun hAt(ix: Int, iy: Int): Float {
            val wx = ((ix % w) + w) % w
            val wy = ((iy % h) + h) % h
            return luma[wy * w + wx]
        }
        for (y in 0 until h) {
            for (x in 0 until w) {
                val gx = (hAt(x + 1, y - 1) + 2f * hAt(x + 1, y) + hAt(x + 1, y + 1)) -
                    (hAt(x - 1, y - 1) + 2f * hAt(x - 1, y) + hAt(x - 1, y + 1))
                val gy = (hAt(x - 1, y + 1) + 2f * hAt(x, y + 1) + hAt(x + 1, y + 1)) -
                    (hAt(x - 1, y - 1) + 2f * hAt(x, y - 1) + hAt(x + 1, y - 1))
                var nx = -gx * reliefScale
                var ny = -gy * reliefScale
                var nz = 1.0f
                val invLen = 1.0f / sqrt(nx * nx + ny * ny + nz * nz).coerceAtLeast(1e-5f)
                nx *= invLen; ny *= invLen; nz *= invLen
                val nr = ((nx * 0.5f + 0.5f) * 255f).toInt().coerceIn(0, 255)
                val ng = ((ny * 0.5f + 0.5f) * 255f).toInt().coerceIn(0, 255)
                val nb = ((nz * 0.5f + 0.5f) * 255f).toInt().coerceIn(0, 255)
                val cavity = (0.5f - luma[y * w + x]).coerceIn(-0.25f, 0.35f)
                val roughByte = ((baseRoughness + cavity * 0.36f).coerceIn(0.18f, 0.98f) * 255f).toInt().coerceIn(0, 255)
                outPx[y * w + x] = (roughByte shl 24) or (nr shl 16) or (ng shl 8) or nb
            }
        }
        val normBmp = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
        normBmp.setPixels(outPx, 0, w, 0, 0, w, h)
        return normBmp
    }

    private fun createFallbackBitmap(w: Int, h: Int): Bitmap =
        Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
}

enum class ActiveWorldSpriteKind {
    FALLING_MAPLE_LEAF,
    POLLEN_DRAGONFLY,
}

data class ActiveWorldSprite(
    val kind: ActiveWorldSpriteKind,
    var x: Float,
    var y: Float,
    var z: Float,
    var vx: Float,
    var vy: Float,
    var vz: Float,
    var animPhase: Float,
    var animFps: Float,
    var spinDeg: Float,
    var scaleMeters: Float,
    var groundRestSec: Float = 0f,
)

/**
 * Physics-coupled Active Sprite System advecting tumbling autumn maple/alder leaves and
 * hovering pond dragonflies / luminous pollen motes through GroveFieldRegistry 3D airflow.
 */
class ActiveGroveSpriteSystem {
    val worldSprites = ArrayList<ActiveWorldSprite>(48)
    private val velBuf = FloatArray(3)
    private var rngSeed: Long = 0x7A3F91C42026L

    private fun nextUnitFloat(): Float {
        rngSeed = rngSeed * 6364136223846793005L + 1442695040888963407L
        return (((rngSeed ushr 40).toInt() and 0xFFFF).toFloat() / 65535.0f)
    }

    fun seedSprites(registry: GroveFieldRegistry, trees: List<TreeEntity>) {
        worldSprites.clear()
        val wx = registry.worldExtentX()
        val wy = registry.worldExtentY()
        val wz = registry.worldExtentZ()

        // 28 wind-advected tumbling autumn leaves shedding from deciduous tree crowns
        val deciduous = trees.filter { it.genome.isDeciduous }
        for (i in 0 until 28) {
            val host = if (deciduous.isNotEmpty()) deciduous[i % deciduous.size] else trees.getOrNull(i % max(1, trees.size))
            val hx = host?.baseX ?: (wx * 0.5f)
            val hz = host?.baseZ ?: (wz * 0.5f)
            val baseElev = registry.terrainHeightAt(hx, hz)
            val lx = (hx + (nextUnitFloat() - 0.5f) * 1.9f).coerceIn(0.5f, wx - 0.5f)
            val lz = (hz + (nextUnitFloat() - 0.5f) * 1.9f).coerceIn(0.5f, wz - 0.5f)
            val ly = (baseElev + 0.6f + nextUnitFloat() * 2.4f).coerceIn(0.4f, wy - 0.3f)
            worldSprites.add(
                ActiveWorldSprite(
                    kind = ActiveWorldSpriteKind.FALLING_MAPLE_LEAF,
                    x = lx, y = ly, z = lz,
                    vx = 0f, vy = -0.28f, vz = 0f,
                    animPhase = nextUnitFloat() * 4.0f,
                    animFps = 5.5f + nextUnitFloat() * 3.0f,
                    spinDeg = nextUnitFloat() * 360f,
                    scaleMeters = 0.14f + nextUnitFloat() * 0.06f,
                )
            )
        }

        // 16 hovering pond dragonflies & sunlit clearing pollen/firefly sprites
        for (i in 0 until 16) {
            val nearPond = (i % 2 == 0)
            val cx = if (nearPond) wx * 0.27f else wx * 0.54f
            val cz = if (nearPond) wz * 0.28f else wz * 0.64f
            val px = (cx + (nextUnitFloat() - 0.5f) * 3.4f).coerceIn(0.6f, wx - 0.6f)
            val pz = (cz + (nextUnitFloat() - 0.5f) * 3.4f).coerceIn(0.6f, wz - 0.6f)
            val surf = registry.terrainHeightAt(px, pz) + registry.waterDepthAt(px, pz)
            worldSprites.add(
                ActiveWorldSprite(
                    kind = ActiveWorldSpriteKind.POLLEN_DRAGONFLY,
                    x = px, y = surf + 0.35f + nextUnitFloat() * 1.1f, z = pz,
                    vx = (nextUnitFloat() - 0.5f) * 0.45f,
                    vy = 0f,
                    vz = (nextUnitFloat() - 0.5f) * 0.45f,
                    animPhase = nextUnitFloat() * 4.0f,
                    animFps = 13.5f,
                    spinDeg = 0f,
                    scaleMeters = 0.15f,
                )
            )
        }
    }

    fun step(
        registry: GroveFieldRegistry,
        solver: AirThermoSolver,
        trees: List<TreeEntity>,
        dt: Float,
        steward: StewardTraversalState? = null,
    ) {
        if (worldSprites.isEmpty()) {
            seedSprites(registry, trees)
        }
        val wx = registry.worldExtentX()
        val wy = registry.worldExtentY()
        val wz = registry.worldExtentZ()
        val deciduous = trees.filter { it.genome.isDeciduous }

        for (i in worldSprites.indices) {
            val s = worldSprites[i]
            when (s.kind) {
                ActiveWorldSpriteKind.FALLING_MAPLE_LEAF -> {
                    val surfY = registry.terrainHeightAt(s.x, s.z) + registry.waterDepthAt(s.x, s.z)
                    if (s.groundRestSec > 0f) {
                        s.groundRestSec -= dt
                        if (s.groundRestSec <= 0f) {
                            // Enrich topsoil humus nutrients where the leaf rested, then spawn a fresh falling leaf from canopy!
                            val gx = (s.x / registry.cellSizeX).toInt().coerceIn(0, registry.sizeX - 1)
                            val gz = (s.z / registry.cellSizeZ).toInt().coerceIn(0, registry.sizeZ - 1)
                            val s0 = registry.idxSoil(gx, 0, gz)
                            registry.soilNutrientsN[s0] = (registry.soilNutrientsN[s0] + 0.0004f).coerceAtMost(0.98f)

                            val host = if (deciduous.isNotEmpty()) deciduous[(i + solver.stepCount.toInt()) % deciduous.size]
                            else trees.getOrNull(i % max(1, trees.size))
                            val hx = host?.baseX ?: (wx * 0.4f)
                            val hz = host?.baseZ ?: (wz * 0.4f)
                            val hElev = registry.terrainHeightAt(hx, hz)
                            s.x = (hx + (nextUnitFloat() - 0.5f) * 1.6f).coerceIn(0.5f, wx - 0.5f)
                            s.z = (hz + (nextUnitFloat() - 0.5f) * 1.6f).coerceIn(0.5f, wz - 0.5f)
                            s.y = (hElev + 1.55f + nextUnitFloat() * 1.25f).coerceAtMost(wy - 0.3f)
                            s.groundRestSec = 0f
                        }
                    } else {
                        solver.sampleVelocityWorld(s.x, s.y, s.z, velBuf)
                        val flutter = sin(s.animPhase * 1.7f + i)
                        s.vx = 0.80f * s.vx + 0.20f * (velBuf[0] * 1.25f + 0.32f * flutter)
                        s.vz = 0.80f * s.vz + 0.20f * (velBuf[2] * 1.25f + 0.26f * cos(s.animPhase * 1.3f))
                        s.vy = (-0.28f + 0.12f * abs(flutter) + velBuf[1] * 0.5f).coerceIn(-0.55f, 0.20f)
                        s.x = (s.x + s.vx * dt).coerceIn(0.45f, wx - 0.45f)
                        s.z = (s.z + s.vz * dt).coerceIn(0.45f, wz - 0.45f)
                        s.y += s.vy * dt
                        s.animPhase += s.animFps * dt
                        s.spinDeg = (s.spinDeg + 68f * flutter * dt) % 360f
                        if (s.y <= surfY + 0.03f) {
                            s.y = surfY + 0.03f
                            s.groundRestSec = 1.8f + nextUnitFloat() * 2.2f
                        }
                    }
                }
                ActiveWorldSpriteKind.POLLEN_DRAGONFLY -> {
                    s.animPhase += s.animFps * dt
                    val nearPond = (i % 2 == 0)
                    val homeX = if (nearPond) wx * 0.27f else wx * 0.54f
                    val homeZ = if (nearPond) wz * 0.28f else wz * 0.64f
                    var pullX = (homeX - s.x) * 0.35f + 0.55f * cos(solver.simTimeSec * 1.4f + i * 1.9f) +
                        0.28f * sin(solver.simTimeSec * 3.1f + i * 0.8f)
                    var pullZ = (homeZ - s.z) * 0.35f + 0.55f * sin(solver.simTimeSec * 1.7f + i * 1.3f) +
                        0.28f * cos(solver.simTimeSec * 2.7f + i * 1.1f)
                    // Gentle undulating wake swirl when the Steward walks nearby
                    if (steward != null) {
                        val dxSt = s.x - steward.x
                        val dzSt = s.z - steward.z
                        val dSt = kotlin.math.sqrt(dxSt * dxSt + dzSt * dzSt)
                        if (dSt in 0.08f..2.2f) {
                            val inv = (1.0f - dSt / 2.2f) * 1.15f / dSt
                            pullX += (-dzSt * inv + dxSt * inv * 0.35f)
                            pullZ += (dxSt * inv + dzSt * inv * 0.35f)
                        }
                    }
                    s.vx = (0.86f * s.vx + 0.14f * pullX).coerceIn(-1.45f, 1.45f)
                    s.vz = (0.86f * s.vz + 0.14f * pullZ).coerceIn(-1.45f, 1.45f)
                    s.x = (s.x + s.vx * dt).coerceIn(0.55f, wx - 0.55f)
                    s.z = (s.z + s.vz * dt).coerceIn(0.55f, wz - 0.55f)
                    val surf = registry.terrainHeightAt(s.x, s.z) + registry.waterDepthAt(s.x, s.z)
                    val targetY = surf + 0.48f + 0.24f * sin(solver.simTimeSec * 2.8f + i) +
                        0.09f * cos(solver.simTimeSec * 5.2f + i * 1.4f)
                    s.y += (targetY - s.y) * min(1f, 3.8f * dt)
                }
            }
        }
    }
}
