package com.hfq.holdem.ui.table3d

import android.animation.ValueAnimator
import android.content.Context
import android.view.MotionEvent
import android.view.View
import android.view.ViewConfiguration
import android.view.animation.DecelerateInterpolator
import androidx.compose.runtime.mutableStateOf
import kotlin.math.abs
import kotlin.math.atan2
import kotlin.math.hypot
import kotlin.math.PI

/**
 * 共享相机状态：Compose 层读取 [poseState] 投影座位/文字，GL 线程读取 [renderPose]。
 * 所有写入都在主线程（触摸、惯性、重置动画）。
 */
class CameraController {
    val poseState = mutableStateOf(CameraPose.Default)

    @Volatile
    var renderPose: CameraPose = CameraPose.Default
        private set

    /** 视角变化时通知 GLSurfaceView 请求重绘。 */
    var onChanged: (() -> Unit)? = null

    private var resetAnimator: ValueAnimator? = null

    fun update(newPose: CameraPose) {
        val clamped = newPose.copy(
            pitchDeg = newPose.pitchDeg.coerceIn(CameraPose.MIN_PITCH, CameraPose.MAX_PITCH),
            distance = newPose.distance.coerceIn(CameraPose.MIN_DISTANCE, CameraPose.MAX_DISTANCE),
        )
        if (clamped == poseState.value) return
        poseState.value = clamped
        renderPose = clamped
        onChanged?.invoke()
    }

    fun cancelReset() {
        resetAnimator?.cancel()
        resetAnimator = null
    }

    /** 双击回到默认视角（带缓动，yaw 走最短路径）。 */
    fun resetAnimated() {
        cancelReset()
        val start = poseState.value
        val targetYaw = nearestEquivalentYaw(start.yawDeg, CameraPose.Default.yawDeg)
        val animator = ValueAnimator.ofFloat(0f, 1f).apply {
            duration = 460L
            interpolator = DecelerateInterpolator(1.8f)
            addUpdateListener { anim ->
                val t = anim.animatedValue as Float
                update(
                    CameraPose(
                        yawDeg = start.yawDeg + (targetYaw - start.yawDeg) * t,
                        pitchDeg = start.pitchDeg + (CameraPose.Default.pitchDeg - start.pitchDeg) * t,
                        distance = start.distance + (CameraPose.Default.distance - start.distance) * t,
                    ),
                )
            }
        }
        resetAnimator = animator
        animator.start()
    }

    private fun nearestEquivalentYaw(from: Float, target: Float): Float {
        var t = target
        while (t - from > 180f) t -= 360f
        while (t - from < -180f) t += 360f
        return t
    }
}

/** 单指拖动旋转、双指捏合缩放、甩动惯性、双击复位。 */
class TableOrbitTouchListener(
    private val view: View,
    private val camera: CameraController,
    /** 返回 true 表示这次点击已被牌面预览消费（不再走双击复位）。 */
    private val onTap: ((Float, Float) -> Boolean)? = null,
) : View.OnTouchListener {
    private val touchSlop = ViewConfiguration.get(view.context).scaledTouchSlop.toFloat()
    private var mode = 0 // 0 idle, 1 rotate, 2 pinch
    private var lastX = 0f
    private var lastY = 0f
    private var downX = 0f
    private var downY = 0f
    private var downTime = 0L
    private var lastMoveTime = 0L
    private var moved = false
    private var prevPinch = 0f
    private var velYaw = 0f
    private var velPitch = 0f
    private var inertiaActive = false
    private var lastInertiaNanos = 0L
    private var lastTapTime = 0L
    private var lastTapX = 0f
    private var lastTapY = 0f

    private val inertiaRunnable = object : Runnable {
        override fun run() {
            if (!inertiaActive) return
            val now = System.nanoTime()
            val dt = ((now - lastInertiaNanos) / 1_000_000_000f).coerceIn(0.001f, 0.05f)
            lastInertiaNanos = now
            val pose = camera.poseState.value
            camera.update(
                pose.copy(
                    yawDeg = pose.yawDeg + velYaw * dt,
                    pitchDeg = pose.pitchDeg + velPitch * dt,
                ),
            )
            val decay = kotlin.math.exp(-3.4f * dt)
            velYaw *= decay
            velPitch *= decay
            if (abs(velYaw) < 2.5f && abs(velPitch) < 2.5f) {
                inertiaActive = false
                return
            }
            view.postOnAnimation(this)
        }
    }

    private fun stopInertia() {
        inertiaActive = false
        view.removeCallbacks(inertiaRunnable)
    }

    private fun startInertia() {
        if (abs(velYaw) < 25f && abs(velPitch) < 25f) return
        inertiaActive = true
        lastInertiaNanos = System.nanoTime()
        view.removeCallbacks(inertiaRunnable)
        view.postOnAnimation(inertiaRunnable)
    }

    private fun pointerDistance(event: MotionEvent): Float {
        if (event.pointerCount < 2) return 0f
        val dx = event.getX(1) - event.getX(0)
        val dy = event.getY(1) - event.getY(0)
        return hypot(dx.toDouble(), dy.toDouble()).toFloat()
    }

    override fun onTouch(v: View, event: MotionEvent): Boolean {
        val width = v.width.coerceAtLeast(1).toFloat()
        val height = v.height.coerceAtLeast(1).toFloat()
        when (event.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                camera.cancelReset()
                stopInertia()
                mode = 1
                lastX = event.x
                lastY = event.y
                downX = event.x
                downY = event.y
                downTime = event.eventTime
                lastMoveTime = event.eventTime
                moved = false
                velYaw = 0f
                velPitch = 0f
            }

            MotionEvent.ACTION_POINTER_DOWN -> {
                if (event.pointerCount >= 2) {
                    mode = 2
                    prevPinch = pointerDistance(event)
                    moved = true
                    velYaw = 0f
                    velPitch = 0f
                }
            }

            MotionEvent.ACTION_MOVE -> {
                if (mode == 2 && event.pointerCount >= 2) {
                    val dist = pointerDistance(event)
                    if (prevPinch > 1f && dist > 1f) {
                        val pose = camera.poseState.value
                        val scale = prevPinch / dist
                        camera.update(pose.copy(distance = pose.distance * scale))
                    }
                    prevPinch = dist
                } else if (mode == 1) {
                    // 多指退化时取当前主指针
                    val x = event.x
                    val y = event.y
                    val dx = x - lastX
                    val dy = y - lastY
                    if (!moved && hypot((x - downX).toDouble(), (y - downY).toDouble()) > touchSlop) {
                        moved = true
                    }
                    if (moved) {
                        val yawDelta = -(dx / width) * 300f
                        val pitchDelta = (dy / height) * 150f
                        val pose = camera.poseState.value
                        camera.update(
                            pose.copy(
                                yawDeg = pose.yawDeg + yawDelta,
                                pitchDeg = pose.pitchDeg + pitchDelta,
                            ),
                        )
                        val dtMs = (event.eventTime - lastMoveTime).coerceAtLeast(1L)
                        val dtSec = dtMs / 1000f
                        velYaw = (yawDelta / dtSec * 0.65f + velYaw * 0.35f).coerceIn(-900f, 900f)
                        velPitch = (pitchDelta / dtSec * 0.65f + velPitch * 0.35f).coerceIn(-700f, 700f)
                        lastMoveTime = event.eventTime
                    }
                    lastX = x
                    lastY = y
                }
            }

            MotionEvent.ACTION_POINTER_UP -> {
                if (event.pointerCount - 1 == 1) {
                    // 回到单指旋转，重新对齐剩下的手指，避免跳变
                    val remaining = if (event.actionIndex == 0) 1 else 0
                    if (remaining < event.pointerCount) {
                        lastX = event.getX(remaining)
                        lastY = event.getY(remaining)
                    }
                    mode = 1
                    prevPinch = 0f
                    moved = true
                }
            }

            MotionEvent.ACTION_UP -> {
                val wasPinch = mode == 2
                mode = 0
                val duration = event.eventTime - downTime
                if (!wasPinch && !moved && duration < 320L) {
                    val consumed = onTap?.invoke(event.x, event.y) ?: false
                    if (consumed) {
                        lastTapTime = 0L
                    } else {
                        val now = System.currentTimeMillis()
                        val isDouble = now - lastTapTime < 340L &&
                            hypot((event.x - lastTapX).toDouble(), (event.y - lastTapY).toDouble()) < 120.0
                        if (isDouble) {
                            lastTapTime = 0L
                            camera.resetAnimated()
                        } else {
                            lastTapTime = now
                            lastTapX = event.x
                            lastTapY = event.y
                        }
                    }
                } else if (!wasPinch) {
                    // 松手前如果已经停住，不触发惯性
                    if (System.currentTimeMillis() - lastMoveTime > 140L) {
                        velYaw = 0f
                        velPitch = 0f
                    }
                    startInertia()
                }
            }

            MotionEvent.ACTION_CANCEL -> {
                mode = 0
                stopInertia()
            }
        }
        return true
    }
}
