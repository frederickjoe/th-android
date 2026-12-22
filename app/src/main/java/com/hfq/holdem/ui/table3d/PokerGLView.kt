package com.hfq.holdem.ui.table3d

import android.content.Context
import android.opengl.GLSurfaceView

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
        setEGLConfigChooser(8, 8, 8, 8, 24, 0)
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
