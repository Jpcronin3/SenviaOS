package com.senvia.workspace.render

import android.graphics.Color
import com.senvia.workspace.cad.CadArtStudioDocument
import com.senvia.workspace.cad.CadTexGenPreset
import com.senvia.workspace.cad.SenviaWavefrontObjIo
import com.senvia.workspace.cad.WavefrontObjMesh
import java.util.concurrent.ConcurrentHashMap
import kotlin.math.abs
import kotlin.math.roundToInt

/**
 * Shared first-principles procedural surface texture cache for internal use across
 * CAD/CAB 3D assemblies, Sanctuary Grove vernacular architecture, World Heritage locales,
 * and simulators. Resolution scales dynamically via the Adaptive Environment Governor.
 */
object SenviaProceduralSurfaceTextures {
    private val cache = ConcurrentHashMap<String, CadArtStudioDocument>()
    @Volatile var defaultResolution: Int = 64

    fun documentFor(preset: CadTexGenPreset, resolution: Int = defaultResolution): CadArtStudioDocument {
        val clamped = resolution.coerceIn(32, 256)
        val key = "${preset.name}@$clamped"
        cache[key]?.let { return it }
        val doc = CadArtStudioDocument(size = clamped)
        doc.generateProceduralTexture(preset)
        cache[key] = doc
        return doc
    }

    fun clearCache() {
        cache.clear()
    }

    fun sampleFaceColor(
        preset: CadTexGenPreset,
        u: Float,
        v: Float,
        shade01: Float = 1.0f,
    ): Int {
        val raw = documentFor(preset).sampleUvArgb(u, v)
        val s = shade01.coerceIn(0.18f, 1.25f)
        val r = (((raw ushr 16) and 0xFF) * s).roundToInt().coerceIn(0, 255)
        val g = (((raw ushr 8) and 0xFF) * s).roundToInt().coerceIn(0, 255)
        val b = ((raw and 0xFF) * s).roundToInt().coerceIn(0, 255)
        return Color.argb(255, r, g, b)
    }

    fun averageColor(preset: CadTexGenPreset): Int {
        val doc = documentFor(preset)
        val buf = doc.layers[0]
        var r = 0L; var g = 0L; var b = 0L
        val step = (buf.size / 256).coerceAtLeast(1)
        var cnt = 0L
        var i = 0
        while (i < buf.size) {
            val c = buf[i]
            r += (c ushr 16) and 0xFF
            g += (c ushr 8) and 0xFF
            b += c and 0xFF
            cnt++
            i += step
        }
        if (cnt == 0L) return 0xFF888888.toInt()
        return Color.argb(255, (r / cnt).toInt(), (g / cnt).toInt(), (b / cnt).toInt())
    }

    fun defaultPresetForMaterialId(materialId: String): CadTexGenPreset {
        val m = materialId.lowercase()
        return when {
            "adobe" in m || "clay" in m || "earthen" in m || "terracotta" in m -> CadTexGenPreset.EARTHEN_ADOBE_MUDBRICK
            "salish" in m || "red_cedar" in m || "plank" in m -> CadTexGenPreset.SALISH_RED_CEDAR_PLANK
            "cedar" in m || "wood" in m || "timber" in m || "larch" in m || "cypress" in m -> CadTexGenPreset.CEDAR_WOOD
            "bamboo" in m -> CadTexGenPreset.BAMBOO_CULM_WATTLE
            "limestone" in m || "giza" in m || "ashlar" in m -> CadTexGenPreset.NUMMULITIC_LIMESTONE_ASHLAR
            "sarsen" in m || "lichen" in m || "sandstone" in m -> CadTexGenPreset.SARSEN_MEGALITH_LICHEN
            "ochre" in m || "cave" in m || "fresco" in m -> CadTexGenPreset.CAVE_OCHRE_CHARCOAL_WALL
            "deccan" in m || "ellora" in m || "temple" in m || "carved" in m -> CadTexGenPreset.CARVED_DECCAN_BASALT_RELIEF
            "root" in m || "ficus" in m || "banyan" in m || "rubber" in m -> CadTexGenPreset.FICUS_LIVING_ROOT_WEAVE
            "c360" in m || "brass" in m || "electrum" in m || "gold" in m -> CadTexGenPreset.BRUSHED_BRASS
            "6061" in m || "304" in m || "316" in m || "174" in m -> CadTexGenPreset.ANODIZED_6061
            "cfqi" in m || "carbon" in m -> CadTexGenPreset.CARBON_WEAVE
            else -> CadTexGenPreset.BASALT_MARBLE
        }
    }

    /**
     * Paints every triangle of a CAB assembly mesh using tri-planar UV sampling against
     * each component's assigned first-principles procedural texture preset.
     */
    fun paintCabComponentFaces(
        mesh: WavefrontObjMesh,
        componentRanges: List<IntRange>,
        componentPresets: List<CadTexGenPreset>,
        outFaceColors: MutableMap<Int, Int>,
        uvScale: Float = 1.6f,
    ) {
        val v = mesh.verticesXYZ
        val t = mesh.triIndices
        val triCount = mesh.triangleCount
        for (i in componentRanges.indices) {
            val preset = componentPresets.getOrElse(i) { CadTexGenPreset.BASALT_MARBLE }
            val doc = documentFor(preset)
            for (f in componentRanges[i]) {
                if (f !in 0 until triCount) continue
                val i0 = t[f * 3] * 3
                val i1 = t[f * 3 + 1] * 3
                val i2 = t[f * 3 + 2] * 3
                val cx = (v[i0] + v[i1] + v[i2]) / 3f
                val cy = (v[i0 + 1] + v[i1 + 1] + v[i2 + 1]) / 3f
                val cz = (v[i0 + 2] + v[i1 + 2] + v[i2 + 2]) / 3f
                val ax = v[i1] - v[i0]; val ay = v[i1 + 1] - v[i0 + 1]; val az = v[i1 + 2] - v[i0 + 2]
                val bx = v[i2] - v[i0]; val by = v[i2 + 1] - v[i0 + 1]; val bz = v[i2 + 2] - v[i0 + 2]
                val nx = abs(ay * bz - az * by)
                val ny = abs(az * bx - ax * bz)
                val nz = abs(ax * by - ay * bx)
                val u: Float
                val wv: Float
                if (ny >= nx && ny >= nz) {
                    u = cx * uvScale
                    wv = cz * uvScale
                } else if (nx >= nz) {
                    u = cz * uvScale
                    wv = -cy * uvScale
                } else {
                    u = cx * uvScale
                    wv = -cy * uvScale
                }
                outFaceColors[f] = doc.sampleUvArgb(u, wv)
            }
        }
    }

    /**
     * Builds a watertight, vertex-welded [-1..+1]^3 cube subdivided into subdiv x subdiv quads
     * per face with strict outward CCW winding so procedural textures (adobe mudbrick courses,
     * Salish cedar planks, Giza limestone, sarsen lichen, ochre veins) read clearly on 3D meshes.
     */
    fun buildTexturedSubdividedBoxMesh(title: String, subdiv: Int = 6): WavefrontObjMesh {
        val n = subdiv.coerceIn(2, 10)
        val vertIndex = HashMap<Int, Int>((n + 1) * (n + 1) * 6)
        val verts = ArrayList<Float>()
        val tris = ArrayList<Int>(n * n * 36)
        fun vId(ix: Int, iy: Int, iz: Int): Int {
            val key = (ix * 1024 + iy) * 1024 + iz
            vertIndex[key]?.let { return it }
            val id = verts.size / 3
            verts.add(-1f + 2f * (ix.toFloat() / n))
            verts.add(-1f + 2f * (iy.toFloat() / n))
            verts.add(-1f + 2f * (iz.toFloat() / n))
            vertIndex[key] = id
            return id
        }
        fun addQuad(a: Int, b: Int, c: Int, d: Int) {
            tris.add(a); tris.add(b); tris.add(c)
            tris.add(a); tris.add(c); tris.add(d)
        }
        for (i in 0 until n) {
            for (j in 0 until n) {
                // +Z (outward normal 0,0,+1)
                addQuad(vId(i, j, n), vId(i + 1, j, n), vId(i + 1, j + 1, n), vId(i, j + 1, n))
                // -Z (outward normal 0,0,-1)
                addQuad(vId(i + 1, j, 0), vId(i, j, 0), vId(i, j + 1, 0), vId(i + 1, j + 1, 0))
                // +X (outward normal +1,0,0)
                addQuad(vId(n, j, i + 1), vId(n, j, i), vId(n, j + 1, i), vId(n, j + 1, i + 1))
                // -X (outward normal -1,0,0)
                addQuad(vId(0, j, i), vId(0, j, i + 1), vId(0, j + 1, i + 1), vId(0, j + 1, i))
                // +Y (outward normal 0,+1,0)
                addQuad(vId(i, n, j + 1), vId(i + 1, n, j + 1), vId(i + 1, n, j), vId(i, n, j))
                // -Y (outward normal 0,-1,0)
                addQuad(vId(i, 0, j), vId(i + 1, 0, j), vId(i + 1, 0, j + 1), vId(i, 0, j + 1))
            }
        }
        return SenviaWavefrontObjIo.buildMeshFromRaw(title, verts.toFloatArray(), tris.toIntArray(), normalize = false)
    }
}
