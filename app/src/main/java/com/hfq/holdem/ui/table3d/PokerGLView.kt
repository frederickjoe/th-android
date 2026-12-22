package com.hfq.holdem.ui.table3d

import android.content.Context
import android.opengl.GLSurfaceView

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

    init {
        setEGLContextClientVersion(3)
        setEGLConfigChooser(8, 8, 8, 8, 24, 0)
        preserveEGLContextOnPause = true
        setRenderer(renderer)
        renderMode = RENDERMODE_WHEN_DIRTY
        camera.onChanged = { requestRender() }
        renderer.requestRender = { requestRender() }
        setOnTouchListener(TableOrbitTouchListener(this, camera))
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
