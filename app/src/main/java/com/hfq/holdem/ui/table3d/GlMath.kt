package com.hfq.holdem.ui.table3d

import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.sin
import kotlin.math.sqrt
import kotlin.math.tan

/** 可拖拽旋转/缩放的相机姿态（角度制）。 */
data class CameraPose(
    val yawDeg: Float = 0f,
    val pitchDeg: Float = 58f,
    val distance: Float = 21.0f,
) {
    companion object {
        val Default = CameraPose()
        const val MIN_PITCH = 18f
        const val MAX_PITCH = 78f
        const val MIN_DISTANCE = 2.5f
        const val MAX_DISTANCE = 28.0f
    }
}

class Vec3(val x: Float, val y: Float, val z: Float)

/** 列主序 4x4 矩阵工具（与 OpenGL 一致）。 */
object GlMath {
    fun identity(): FloatArray = floatArrayOf(
        1f, 0f, 0f, 0f,
        0f, 1f, 0f, 0f,
        0f, 0f, 1f, 0f,
        0f, 0f, 0f, 1f,
    )

    fun multiply(a: FloatArray, b: FloatArray): FloatArray {
        val r = FloatArray(16)
        for (c in 0 until 4) {
            for (row in 0 until 4) {
                var s = 0f
                for (k in 0 until 4) s += a[k * 4 + row] * b[c * 4 + k]
                r[c * 4 + row] = s
            }
        }
        return r
    }

    fun translation(x: Float, y: Float, z: Float): FloatArray = floatArrayOf(
        1f, 0f, 0f, 0f,
        0f, 1f, 0f, 0f,
        0f, 0f, 1f, 0f,
        x, y, z, 1f,
    )

    fun scaling(sx: Float, sy: Float, sz: Float): FloatArray = floatArrayOf(
        sx, 0f, 0f, 0f,
        0f, sy, 0f, 0f,
        0f, 0f, sz, 0f,
        0f, 0f, 0f, 1f,
    )

    fun rotationX(rad: Float): FloatArray {
        val c = cos(rad)
        val s = sin(rad)
        return floatArrayOf(
            1f, 0f, 0f, 0f,
            0f, c, s, 0f,
            0f, -s, c, 0f,
            0f, 0f, 0f, 1f,
        )
    }

    fun rotationY(rad: Float): FloatArray {
        val c = cos(rad)
        val s = sin(rad)
        return floatArrayOf(
            c, 0f, -s, 0f,
            0f, 1f, 0f, 0f,
            s, 0f, c, 0f,
            0f, 0f, 0f, 1f,
        )
    }

    fun rotationZ(rad: Float): FloatArray {
        val c = cos(rad)
        val s = sin(rad)
        return floatArrayOf(
            c, s, 0f, 0f,
            -s, c, 0f, 0f,
            0f, 0f, 1f, 0f,
            0f, 0f, 0f, 1f,
        )
    }

    fun lookAt(eye: Vec3, center: Vec3, up: Vec3): FloatArray {
        val fx = center.x - eye.x
        val fy = center.y - eye.y
        val fz = center.z - eye.z
        val fl = sqrt(fx * fx + fy * fy + fz * fz).coerceAtLeast(1e-6f)
        val f = Vec3(fx / fl, fy / fl, fz / fl)
        // s = f x up
        var sx = f.y * up.z - f.z * up.y
        var sy = f.z * up.x - f.x * up.z
        var sz = f.x * up.y - f.y * up.x
        val sl = sqrt(sx * sx + sy * sy + sz * sz).coerceAtLeast(1e-6f)
        sx /= sl; sy /= sl; sz /= sl
        // u = s x f
        val ux = sy * f.z - sz * f.y
        val uy = sz * f.x - sx * f.z
        val uz = sx * f.y - sy * f.x
        return floatArrayOf(
            sx, ux, -f.x, 0f,
            sy, uy, -f.y, 0f,
            sz, uz, -f.z, 0f,
            -(sx * eye.x + sy * eye.y + sz * eye.z),
            -(ux * eye.x + uy * eye.y + uz * eye.z),
            f.x * eye.x + f.y * eye.y + f.z * eye.z,
            1f,
        )
    }

    fun perspective(fovYDeg: Float, aspect: Float, near: Float, far: Float): FloatArray {
        val f = 1f / tan(fovYDeg * PI.toFloat() / 360f)
        val m = FloatArray(16)
        m[0] = f / aspect
        m[5] = f
        m[10] = (far + near) / (near - far)
        m[11] = -1f
        m[14] = 2f * far * near / (near - far)
        return m
    }

    fun ortho(left: Float, right: Float, bottom: Float, top: Float, near: Float, far: Float): FloatArray {
        val m = FloatArray(16)
        m[0] = 2f / (right - left)
        m[5] = 2f / (top - bottom)
        m[10] = -2f / (far - near)
        m[12] = -(right + left) / (right - left)
        m[13] = -(top + bottom) / (top - bottom)
        m[14] = -(far + near) / (far - near)
        m[15] = 1f
        return m
    }

    fun normalize(x: Float, y: Float, z: Float): Vec3 {
        val l = sqrt(x * x + y * y + z * z).coerceAtLeast(1e-6f)
        return Vec3(x / l, y / l, z / l)
    }
}

data class CameraMatrices(
    val eye: Vec3,
    val target: Vec3,
    val view: FloatArray,
    val proj: FloatArray,
    val viewProj: FloatArray,
)

object TableCamera {
    const val FOV_Y = 38f
    const val NEAR = 0.4f
    const val FAR = 60f
    /** 画面整体上移量（NDC），让牌桌在底部操作区上方留出空间、同时利用顶部空白。 */
    const val SCREEN_SHIFT_Y_NDC = 0.20f
    val target = Vec3(0f, 0.02f, -0.08f)

    fun build(pose: CameraPose, aspect: Float): CameraMatrices {
        val yaw = pose.yawDeg * PI.toFloat() / 180f
        val pitch = pose.pitchDeg * PI.toFloat() / 180f
        val cp = cos(pitch)
        val sp = sin(pitch)
        val sy = sin(yaw)
        val cy = cos(yaw)
        val eye = Vec3(
            target.x + pose.distance * cp * sy,
            target.y + pose.distance * sp,
            target.z + pose.distance * cp * cy,
        )
        val view = GlMath.lookAt(eye, target, Vec3(0f, 1f, 0f))
        val proj = GlMath.perspective(FOV_Y, aspect.coerceAtLeast(0.1f), NEAR, FAR)
        val viewProj = GlMath.multiply(proj, view)
        // 把整个牌桌画面略微上移，避免视觉重心偏下（同时作用于 3D 渲染和 Compose 投影）
        for (col in 0 until 4) {
            viewProj[col * 4 + 1] += SCREEN_SHIFT_Y_NDC * viewProj[col * 4 + 3]
        }
        return CameraMatrices(eye, target, view, proj, viewProj)
    }
}

data class ScreenPoint(
    /** 归一化屏幕坐标（0..1，左上角原点，y 向下）。 */
    val nx: Float,
    val ny: Float,
    /** 裁剪空间深度，越大越远；<=0 表示在相机后方。 */
    val depth: Float,
    val visible: Boolean,
)

fun projectWorld(viewProj: FloatArray, x: Float, y: Float, z: Float): ScreenPoint {
    val cx = viewProj[0] * x + viewProj[4] * y + viewProj[8] * z + viewProj[12]
    val cy = viewProj[1] * x + viewProj[5] * y + viewProj[9] * z + viewProj[13]
    val cz = viewProj[2] * x + viewProj[6] * y + viewProj[10] * z + viewProj[14]
    val cw = viewProj[3] * x + viewProj[7] * y + viewProj[11] * z + viewProj[15]
    if (cw <= 1e-5f) return ScreenPoint(0.5f, 0.5f, 1f, false)
    val ndcX = cx / cw
    val ndcY = cy / cw
    return ScreenPoint(
        nx = ndcX * 0.5f + 0.5f,
        ny = 0.5f - ndcY * 0.5f,
        depth = cz / cw,
        visible = ndcX in -1.25f..1.25f && ndcY in -1.25f..1.25f,
    )
}
