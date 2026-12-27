package com.hfq.holdem.ui.table3d

import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sin
import kotlin.math.sqrt

/** 普通网格：pos(3) normal(3) uv(2)，交错步长 8 float。 */
class StandardMeshData(val vertices: FloatArray, val indices: ShortArray)

/** 扑克牌网格：pos(3) normal(3) uv(2) part(1)，交错步长 9 float。 */
class CardMeshData(val vertices: FloatArray, val indices: ShortArray)

class MeshBuilder(strideFloats: Int) {
    private val stride = strideFloats
    private val verts = ArrayList<Float>(4096)
    private val inds = ArrayList<Int>(4096)
    val vertexCount: Int get() = verts.size / stride

    fun vertexStandard(x: Float, y: Float, z: Float, nx: Float, ny: Float, nz: Float, u: Float, v: Float): Int {
        val index = vertexCount
        verts.add(x); verts.add(y); verts.add(z)
        verts.add(nx); verts.add(ny); verts.add(nz)
        verts.add(u); verts.add(v)
        return index
    }

    fun vertexCard(
        x: Float, y: Float, z: Float,
        nx: Float, ny: Float, nz: Float,
        u: Float, v: Float, part: Float,
    ): Int {
        val index = vertexCount
        verts.add(x); verts.add(y); verts.add(z)
        verts.add(nx); verts.add(ny); verts.add(nz)
        verts.add(u); verts.add(v)
        verts.add(part)
        return index
    }

    fun tri(a: Int, b: Int, c: Int) {
        inds.add(a); inds.add(b); inds.add(c)
    }

    fun quad(a: Int, b: Int, c: Int, d: Int) {
        tri(a, b, c); tri(a, c, d)
    }

    fun toStandard(): StandardMeshData {
        val idx = ShortArray(inds.size) { inds[it].toShort() }
        return StandardMeshData(verts.toFloatArray(), idx)
    }

    fun toCard(): CardMeshData {
        val idx = ShortArray(inds.size) { inds[it].toShort() }
        return CardMeshData(verts.toFloatArray(), idx)
    }
}

object Table3DMeshes {
    fun buildFeltDisk(): StandardMeshData {
        val b = MeshBuilder(8)
        val segments = 192
        val center = b.vertexStandard(0f, 0f, 0f, 0f, 1f, 0f, 0.5f, 0.5f)
        val rim = IntArray(segments + 1)
        for (i in 0..segments) {
            val a = (i.toFloat() / segments) * 2f * PI.toFloat()
            val x = TableGeometry.FELT_RX * cos(a)
            val z = TableGeometry.FELT_RZ * sin(a)
            val u = (x + TableGeometry.FELT_RX) / (2f * TableGeometry.FELT_RX)
            val v = (z + TableGeometry.FELT_RZ) / (2f * TableGeometry.FELT_RZ)
            rim[i] = b.vertexStandard(x, 0f, z, 0f, 1f, 0f, u, v)
        }
        for (i in 0 until segments) b.tri(center, rim[i], rim[i + 1])
        return b.toStandard()
    }

    /** 护栏剖面：(t 从内缘 0 到外缘 1, y)，圆润的马鞍皮包边。 */
    private val railProfile = listOf(
        0.000f to -0.100f,
        0.000f to 0.036f,
        0.005f to 0.082f,
        0.016f to 0.124f,
        0.042f to 0.163f,
        0.088f to 0.194f,
        0.160f to 0.216f,
        0.260f to 0.229f,
        0.380f to 0.236f,
        0.500f to 0.238f,
        0.620f to 0.236f,
        0.740f to 0.229f,
        0.840f to 0.216f,
        0.912f to 0.194f,
        0.958f to 0.163f,
        0.984f to 0.124f,
        0.995f to 0.082f,
        1.000f to 0.036f,
        1.000f to -0.170f,
    )

    private fun railNormal(t: Int): Pair<Float, Float> {
        val p = railProfile
        val prev = p[(t - 1).coerceAtLeast(0)]
        val next = p[(t + 1).coerceAtMost(p.size - 1)]
        val dt = next.first - prev.first
        val dy = next.second - prev.second
        var nr = -dy
        var ny = dt
        val l = sqrt(nr * nr + ny * ny).coerceAtLeast(1e-5f)
        return Pair(nr / l, ny / l)
    }

    fun buildRailRing(): StandardMeshData {
        val b = MeshBuilder(8)
        val segments = 192
        val p = railProfile
        val vCount = p.size - 1
        for (s in 0 until segments) {
            val a0 = (s.toFloat() / segments) * 2f * PI.toFloat()
            val a1 = ((s + 1).toFloat() / segments) * 2f * PI.toFloat()
            val ring = arrayOf(a0, a1)
            for (k in 0 until vCount) {
                val (t0, y0) = p[k]
                val (t1, y1) = p[k + 1]
                val v0 = k.toFloat() / vCount
                val v1 = (k + 1).toFloat() / vCount
                val (nr0, ny0) = railNormal(k)
                val (nr1, ny1) = railNormal(k + 1)
                fun make(theta: Float, t: Float, y: Float, nr: Float, ny: Float, v: Float): Int {
                    val c = cos(theta); val sn = sin(theta)
                    val ix = TableGeometry.FELT_RX * c; val iz = TableGeometry.FELT_RZ * sn
                    val ox = TableGeometry.OUTER_RX * c; val oz = TableGeometry.OUTER_RZ * sn
                    val x = ix + (ox - ix) * t
                    val z = iz + (oz - iz) * t
                    val rl = sqrt(x * x + z * z).coerceAtLeast(1e-5f)
                    val nx = (x / rl) * nr
                    val nz = (z / rl) * nr
                    val nl = sqrt(nx * nx + ny * ny + nz * nz).coerceAtLeast(1e-5f)
                    val u = (theta / (2f * PI.toFloat()) + 1f) % 1f
                    return b.vertexStandard(x, y, z, nx / nl, ny / nl, nz / nl, u, v)
                }
                val a = make(ring[0], t0, y0, nr0, ny0, v0)
                val c = make(ring[1], t0, y0, nr0, ny0, v0)
                val d = make(ring[1], t1, y1, nr1, ny1, v1)
                val e = make(ring[0], t1, y1, nr1, ny1, v1)
                b.quad(a, c, d, e)
            }
        }
        return b.toStandard()
    }

    fun buildOuterWall(): StandardMeshData {
        val b = MeshBuilder(8)
        val segments = 192
        // 与护栏外沿底边（-0.17）精确对齐，避免与护栏外侧面共面重叠导致旋转视角时接缝闪烁
        val topY = -0.17f
        val botY = TableGeometry.TABLE_BOTTOM
        for (s in 0 until segments) {
            val a0 = (s.toFloat() / segments) * 2f * PI.toFloat()
            val a1 = ((s + 1).toFloat() / segments) * 2f * PI.toFloat()
            fun vert(theta: Float, y: Float, v: Float): Int {
                val c = cos(theta); val sn = sin(theta)
                val x = TableGeometry.OUTER_RX * c
                val z = TableGeometry.OUTER_RZ * sn
                val rl = sqrt(x * x + z * z).coerceAtLeast(1e-5f)
                val u = (theta / (2f * PI.toFloat()) + 1f) % 1f
                return b.vertexStandard(x, y, z, x / rl, 0f, z / rl, u, v)
            }
            val a = vert(a0, topY, 0f)
            val c = vert(a1, topY, 0f)
            val d = vert(a1, botY, 1f)
            val e = vert(a0, botY, 1f)
            b.quad(a, c, d, e)
        }
        return b.toStandard()
    }

    /** 圆柱筹码：顶/底圆面 + 倒角 + 侧壁，全部合并进一个网格，方便实例化。 */
    fun buildChipMesh(): StandardMeshData {
        val b = MeshBuilder(8)
        val seg = 64
        val rFace = 0.148f
        val rSide = TableGeometry.CHIP_R
        val halfH = TableGeometry.CHIP_H * 0.5f
        val bevel = 0.0045f
        val sideTop = halfH - bevel
        val sideBot = -halfH + bevel
        val sideV0 = 768f / 1024f
        val sideV1 = 896f / 1024f
        val sideMargin = 0.008f
        val uvCenter = 0.25f
        val uvR = 0.246f

        // 顶面外圈 + 内凹的中央嵌片（真筹码的白色数字面略低于花边，形成浅碟形）
        val rShoulder = 0.0960f
        val rRecess = 0.0865f
        val recessDepth = 0.0048f
        val uvRShoulder = uvR * (rShoulder / rFace)
        val uvRRecess = uvR * (rRecess / rFace)
        val topRing = IntArray(seg + 1)
        val shoulderRing = IntArray(seg + 1)
        val floorRing = IntArray(seg + 1)
        val wallTopRing = IntArray(seg + 1)
        val wallBotRing = IntArray(seg + 1)
        val floorCenter = b.vertexStandard(0f, halfH - recessDepth, 0f, 0f, 1f, 0f, uvCenter, uvCenter)
        val botCenter = b.vertexStandard(0f, -halfH, 0f, 0f, -1f, 0f, uvCenter, uvCenter)
        val botRing = IntArray(seg + 1)
        val dr = rShoulder - rRecess
        val wallLen = sqrt(dr * dr + recessDepth * recessDepth).coerceAtLeast(1e-5f)
        val wallNr = -recessDepth / wallLen
        val wallNy = dr / wallLen
        for (i in 0..seg) {
            val a = (i.toFloat() / seg) * 2f * PI.toFloat()
            val c = cos(a); val s = sin(a)
            topRing[i] = b.vertexStandard(
                rFace * c, halfH, rFace * s,
                0f, 1f, 0f,
                uvCenter + uvR * c, uvCenter + uvR * s,
            )
            shoulderRing[i] = b.vertexStandard(
                rShoulder * c, halfH, rShoulder * s,
                0f, 1f, 0f,
                uvCenter + uvRShoulder * c, uvCenter + uvRShoulder * s,
            )
            floorRing[i] = b.vertexStandard(
                rRecess * c, halfH - recessDepth, rRecess * s,
                0f, 1f, 0f,
                uvCenter + uvRRecess * c, uvCenter + uvRRecess * s,
            )
            wallTopRing[i] = b.vertexStandard(
                rShoulder * c, halfH, rShoulder * s,
                c * wallNr, wallNy, s * wallNr,
                uvCenter + uvRShoulder * c, uvCenter + uvRShoulder * s,
            )
            wallBotRing[i] = b.vertexStandard(
                rRecess * c, halfH - recessDepth, rRecess * s,
                c * wallNr, wallNy, s * wallNr,
                uvCenter + uvRRecess * c, uvCenter + uvRRecess * s,
            )
            botRing[i] = b.vertexStandard(
                rFace * c, -halfH, rFace * s,
                0f, -1f, 0f,
                uvCenter + uvR * c, uvCenter + uvR * s,
            )
        }
        for (i in 0 until seg) {
            // 顶面外圈（花边环面）
            b.quad(topRing[i], topRing[i + 1], shoulderRing[i + 1], shoulderRing[i])
            // 凹槽斜壁
            b.quad(wallTopRing[i], wallTopRing[i + 1], wallBotRing[i + 1], wallBotRing[i])
            // 凹下的中央嵌片
            b.tri(floorCenter, floorRing[i], floorRing[i + 1])
            // 底面
            b.tri(botCenter, botRing[i + 1], botRing[i])
        }

        // 上/下倒角与侧壁
        for (i in 0 until seg) {
            val a0 = (i.toFloat() / seg) * 2f * PI.toFloat()
            val a1 = ((i + 1).toFloat() / seg) * 2f * PI.toFloat()
            val c0 = cos(a0); val s0 = sin(a0)
            val c1 = cos(a1); val s1 = sin(a1)
            val u0 = i.toFloat() / seg
            val u1 = (i + 1).toFloat() / seg
            // 上倒角
            val bevelNy = 0.55f
            val bevelLen = sqrt(1f + bevelNy * bevelNy)
            val bn = bevelNy / bevelLen
            val bh = 1f / bevelLen
            val ft0 = b.vertexStandard(rFace * c0, halfH, rFace * s0, c0 * bh, bn, s0 * bh, u0, sideV0)
            val ft1 = b.vertexStandard(rFace * c1, halfH, rFace * s1, c1 * bh, bn, s1 * bh, u1, sideV0)
            val fs0 = b.vertexStandard(rSide * c0, sideTop, rSide * s0, c0, bevelNy, s0, u0, sideV0 + sideMargin)
            val fs1 = b.vertexStandard(rSide * c1, sideTop, rSide * s1, c1, bevelNy, s1, u1, sideV0 + sideMargin)
            b.quad(ft0, ft1, fs1, fs0)
            // 侧壁
            val s0t = b.vertexStandard(rSide * c0, sideTop, rSide * s0, c0, 0f, s0, u0, sideV0 + sideMargin)
            val s1t = b.vertexStandard(rSide * c1, sideTop, rSide * s1, c1, 0f, s1, u1, sideV0 + sideMargin)
            val s1b = b.vertexStandard(rSide * c1, sideBot, rSide * s1, c1, 0f, s1, u1, sideV1 - sideMargin)
            val s0b = b.vertexStandard(rSide * c0, sideBot, rSide * s0, c0, 0f, s0, u0, sideV1 - sideMargin)
            b.quad(s0t, s1t, s1b, s0b)
            // 下倒角
            val bb0 = b.vertexStandard(rSide * c0, sideBot, rSide * s0, c0, -bevelNy, s0, u0, sideV1 - sideMargin)
            val bb1 = b.vertexStandard(rSide * c1, sideBot, rSide * s1, c1, -bevelNy, s1, u1, sideV1 - sideMargin)
            val bf1 = b.vertexStandard(rFace * c1, -halfH, rFace * s1, c1 * bh, -bn, s1 * bh, u1, sideV1)
            val bf0 = b.vertexStandard(rFace * c0, -halfH, rFace * s0, c0 * bh, -bn, s0 * bh, u0, sideV1)
            b.quad(bb0, bb1, bf1, bf0)
        }
        return b.toStandard()
    }

    fun buildCardMesh(): CardMeshData {
        val b = MeshBuilder(9)
        val hw = TableGeometry.CARD_W * 0.5f
        val hl = TableGeometry.CARD_L * 0.5f
        val ht = TableGeometry.CARD_T * 0.5f
        val r = 0.032f

        // 圆角矩形轮廓（x 右，z 下/朝向玩家）
        val perimeter = ArrayList<Pair<Float, Float>>()
        data class Corner(val cx: Float, val cz: Float, val startDeg: Float)
        val corners = arrayOf(
            Corner(hw - r, -hl + r, -90f),   // 右上
            Corner(hw - r, hl - r, 0f),      // 右下
            Corner(-hw + r, hl - r, 90f),    // 左下
            Corner(-hw + r, -hl + r, 180f),  // 左上
        )
        for (corner in corners) {
            for (k in 0 until 8) {
                val deg = corner.startDeg + k * (90f / 7f)
                val rad = deg * PI.toFloat() / 180f
                perimeter.add(Pair(corner.cx + r * cos(rad), corner.cz + r * sin(rad)))
            }
        }
        val n = perimeter.size
        val sideU = ((Table3DTextures.CARD_SIDE_CELL % Table3DTextures.CARD_ATLAS_COLS) + 0.5f) /
            Table3DTextures.CARD_ATLAS_COLS
        val sideV = ((Table3DTextures.CARD_SIDE_CELL / Table3DTextures.CARD_ATLAS_COLS) + 0.5f) /
            Table3DTextures.CARD_ATLAS_ROWS

        // 顶面（牌面）
        val topCenter = b.vertexCard(0f, ht, 0f, 0f, 1f, 0f, 0.5f, 0.5f, 1f)
        val topRing = IntArray(n)
        val botCenter = b.vertexCard(0f, -ht, 0f, 0f, -1f, 0f, 0.5f, 0.5f, 2f)
        val botRing = IntArray(n)
        for (i in 0 until n) {
            val (x, z) = perimeter[i]
            val u = (x + hw) / TableGeometry.CARD_W
            val v = (z + hl) / TableGeometry.CARD_L
            topRing[i] = b.vertexCard(x, ht, z, 0f, 1f, 0f, u, v, 1f)
            botRing[i] = b.vertexCard(x, -ht, z, 0f, -1f, 0f, u, v, 2f)
        }
        for (i in 0 until n) {
            val j = (i + 1) % n
            b.tri(topCenter, topRing[i], topRing[j])
            b.tri(botCenter, botRing[j], botRing[i])
        }
        // 侧壁
        for (i in 0 until n) {
            val p0 = perimeter[i]
            val p1 = perimeter[(i + 1) % n]
            val dx = p1.first - p0.first
            val dz = p1.second - p0.second
            var nx = dz
            var nz = -dx
            val mx = (p0.first + p1.first) * 0.5f
            val mz = (p0.second + p1.second) * 0.5f
            if (nx * mx + nz * mz < 0f) { nx = -nx; nz = -nz }
            val l = sqrt(nx * nx + nz * nz).coerceAtLeast(1e-5f)
            nx /= l; nz /= l
            val a = b.vertexCard(p0.first, ht, p0.second, nx, 0f, nz, sideU, sideV, 0f)
            val c = b.vertexCard(p1.first, ht, p1.second, nx, 0f, nz, sideU, sideV, 0f)
            val d = b.vertexCard(p1.first, -ht, p1.second, nx, 0f, nz, sideU, sideV, 0f)
            val e = b.vertexCard(p0.first, -ht, p0.second, nx, 0f, nz, sideU, sideV, 0f)
            b.quad(a, c, d, e)
        }
        return b.toCard()
    }

    /** 平放在 XZ 平面的单位方片（用于空卡位与高光贴片），UV 0..1，法线朝上。 */
    fun buildUnitPlane(): StandardMeshData {
        val b = MeshBuilder(8)
        val a = b.vertexStandard(-0.5f, 0f, -0.5f, 0f, 1f, 0f, 0f, 0f)
        val c = b.vertexStandard(0.5f, 0f, -0.5f, 0f, 1f, 0f, 1f, 0f)
        val d = b.vertexStandard(0.5f, 0f, 0.5f, 0f, 1f, 0f, 1f, 1f)
        val e = b.vertexStandard(-0.5f, 0f, 0.5f, 0f, 1f, 0f, 0f, 1f)
        b.quad(a, c, d, e)
        return b.toStandard()
    }
}
