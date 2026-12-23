package com.hfq.holdem.ui.table3d

import android.content.Context
import android.opengl.GLSurfaceView
import javax.microedition.khronos.egl.EGL10
import javax.microedition.khronos.egl.EGLConfig
import javax.microedition.khronos.egl.EGLDisplay

/** 3D 牌桌上被点中的牌。 */
data class CardHit(
    val card: Int,
    val ownerSeat: Int,
    val slotIndex: Int,
)

/** Compose 里的 3D 牌桌视图：持有 GL 渲染器、注册拖动/缩放手势。 */
class PokerGLView(
    context: Context,
    val camera: CameraController,
) : GLSurfaceView(context) {
    val renderer = PokerTableRenderer(context.applicationContext, camera)

    var onFlyingChanged: ((Boolean) -> Unit)? = null
        set(value) {
            field = value
            renderer.onFlyingChanged = value
        }

    var onCardTap: ((CardHit) -> Unit)? = null

    init {
        setEGLContextClientVersion(3)
        // 4x MSAA 多重采样抗锯齿（硬件不支持时自动退回 2x / 关闭）
        setEGLConfigChooser(MsaaConfigChooser())
        preserveEGLContextOnPause = true
        setRenderer(renderer)
        renderMode = RENDERMODE_WHEN_DIRTY
        camera.onChanged = { requestRender() }
        renderer.requestRender = { requestRender() }
        setOnTouchListener(
            TableOrbitTouchListener(this, camera) { x, y ->
                val hit = renderer.hitTestCard(x, y)
                if (hit != null) {
                    onCardTap?.invoke(hit)
                    true
                } else {
                    false
                }
            },
        )
    }

    fun updateSnapshot(snapshot: TableUiSnapshot) {
        renderer.latestSnapshot = snapshot
        requestRender()
    }

    override fun onResume() {
        super.onResume()
        requestRender()
    }
}

/** 优先选 4x MSAA 的 RGB888 + 24 位深度 EGL 配置，失败时依次退回 2x、无 MSAA。 */
private class MsaaConfigChooser : GLSurfaceView.EGLConfigChooser {
    override fun chooseConfig(egl: EGL10, display: EGLDisplay): EGLConfig? {
        val configs = arrayOfNulls<EGLConfig>(1)
        val num = IntArray(1)
        for (samples in intArrayOf(4, 2, 0)) {
            val attrs = intArrayOf(
                EGL10.EGL_RED_SIZE, 8,
                EGL10.EGL_GREEN_SIZE, 8,
                EGL10.EGL_BLUE_SIZE, 8,
                EGL10.EGL_ALPHA_SIZE, 8,
                EGL10.EGL_DEPTH_SIZE, 24,
                EGL10.EGL_STENCIL_SIZE, 0,
                EGL10.EGL_SURFACE_TYPE, EGL10.EGL_WINDOW_BIT,
                EGL10.EGL_SAMPLE_BUFFERS, if (samples > 0) 1 else 0,
                EGL10.EGL_SAMPLES, samples,
                EGL_RENDERABLE_TYPE, EGL_OPENGL_ES3_BIT,
                EGL10.EGL_NONE,
            )
            if (egl.eglChooseConfig(display, attrs, configs, 1, num) && num[0] > 0) {
                configs[0]?.let { return it }
            }
        }
        // 极端驱动兜底：退回普通 RGB888 + 深度配置
        val fallback = intArrayOf(
            EGL10.EGL_RED_SIZE, 8,
            EGL10.EGL_GREEN_SIZE, 8,
            EGL10.EGL_BLUE_SIZE, 8,
            EGL10.EGL_DEPTH_SIZE, 24,
            EGL10.EGL_SURFACE_TYPE, EGL10.EGL_WINDOW_BIT,
            EGL10.EGL_NONE,
        )
        if (egl.eglChooseConfig(display, fallback, configs, 1, num) && num[0] > 0) {
            return configs[0]
        }
        return null
    }

    private companion object {
        const val EGL_RENDERABLE_TYPE = 0x3040
        const val EGL_OPENGL_ES3_BIT = 0x0040
    }
}
