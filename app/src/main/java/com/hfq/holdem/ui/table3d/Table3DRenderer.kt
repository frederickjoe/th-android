package com.hfq.holdem.ui.table3d

import android.graphics.Bitmap
import android.graphics.Typeface
import android.opengl.GLES30
import androidx.core.content.res.ResourcesCompat
import com.hfq.holdem.R
import android.opengl.GLSurfaceView
import android.opengl.GLUtils
import java.nio.FloatBuffer
import java.nio.IntBuffer
import java.nio.ShortBuffer
import javax.microedition.khronos.egl.EGLConfig
import javax.microedition.khronos.opengles.GL10

private class GlProgram(val id: Int, val label: String) {
    private val locations = HashMap<String, Int>()

    fun use() {
        GLES30.glUseProgram(id)
    }

    fun loc(name: String): Int = locations.getOrPut(name) {
        GLES30.glGetUniformLocation(id, name)
    }

    fun setInt(name: String, value: Int) {
        val l = loc(name)
        if (l >= 0) GLES30.glUniform1i(l, value)
    }

    fun setFloat(name: String, value: Float) {
        val l = loc(name)
        if (l >= 0) GLES30.glUniform1f(l, value)
    }

    fun setVec3(name: String, x: Float, y: Float, z: Float) {
        val l = loc(name)
        if (l >= 0) GLES30.glUniform3f(l, x, y, z)
    }

    fun setVec2(name: String, x: Float, y: Float) {
        val l = loc(name)
        if (l >= 0) GLES30.glUniform2f(l, x, y)
    }

    fun setVec4(name: String, x: Float, y: Float, z: Float, w: Float) {
        val l = loc(name)
        if (l >= 0) GLES30.glUniform4f(l, x, y, z, w)
    }

    fun setMat4(name: String, m: FloatArray) {
        val l = loc(name)
        if (l >= 0) GLES30.glUniformMatrix4fv(l, 1, false, m, 0)
    }

    companion object {
        fun compile(vertexSrc: String, fragmentSrc: String, label: String): GlProgram {
            val vs = compileShader(GLES30.GL_VERTEX_SHADER, vertexSrc, "$label.vert")
            val fs = compileShader(GLES30.GL_FRAGMENT_SHADER, fragmentSrc, "$label.frag")
            val program = GLES30.glCreateProgram()
            GLES30.glAttachShader(program, vs)
            GLES30.glAttachShader(program, fs)
            GLES30.glLinkProgram(program)
            val status = IntArray(1)
            GLES30.glGetProgramiv(program, GLES30.GL_LINK_STATUS, status, 0)
            if (status[0] == 0) {
                val log = GLES30.glGetProgramInfoLog(program)
                GLES30.glDeleteProgram(program)
                throw RuntimeException("GL program link failed ($label): $log")
            }
            GLES30.glDeleteShader(vs)
            GLES30.glDeleteShader(fs)
            return GlProgram(program, label)
        }

        private fun compileShader(type: Int, src: String, label: String): Int {
            val shader = GLES30.glCreateShader(type)
            GLES30.glShaderSource(shader, src)
            GLES30.glCompileShader(shader)
            val status = IntArray(1)
            GLES30.glGetShaderiv(shader, GLES30.GL_COMPILE_STATUS, status, 0)
            if (status[0] == 0) {
                val log = GLES30.glGetShaderInfoLog(shader)
                GLES30.glDeleteShader(shader)
                throw RuntimeException("GL shader compile failed ($label): $log")
            }
            return shader
        }
    }
}

private class GlMesh(
    val vao: Int,
    val vbo: Int,
    val ebo: Int,
    val indexCount: Int,
)

class PokerTableRenderer(
    private val context: android.content.Context,
    private val camera: CameraController,
) : GLSurfaceView.Renderer {
    val scene = Table3DScene()

    @Volatile
    var latestSnapshot: TableUiSnapshot? = null

    @Volatile
    var onFlyingChanged: ((Boolean) -> Unit)? = null

    @Volatile
    var requestRender: (() -> Unit)? = null

    private var processedSnapshot: TableUiSnapshot? = null
    private var lastFrameNanos = 0L
    private var lastReportedFlying = false
    private val mainHandler = android.os.Handler(android.os.Looper.getMainLooper())

    private var viewWidth = 1
    private var viewHeight = 1

    @Volatile
    private var humanSeat = 0

    private data class CardHitRegion(
        val corners: FloatArray,
        val hit: CardHit,
        val depth: Float,
    )

    @Volatile
    private var cardHitRegions: List<CardHitRegion> = emptyList()

    fun hitTestCard(viewX: Float, viewY: Float): CardHit? {
        val regions = cardHitRegions
        for (region in regions) {
            if (pointInQuad(region.corners, viewX, viewY)) return region.hit
        }
        return null
    }

    private fun pointInQuad(corners: FloatArray, px: Float, py: Float): Boolean {
        var positive = false
        var negative = false
        for (i in 0 until 4) {
            val j = (i + 1) % 4
            val x1 = corners[i * 2]
            val y1 = corners[i * 2 + 1]
            val x2 = corners[j * 2]
            val y2 = corners[j * 2 + 1]
            val cross = (x2 - x1) * (py - y1) - (y2 - y1) * (px - x1)
            if (cross > 0.5f) positive = true
            if (cross < -0.5f) negative = true
            if (positive && negative) return false
        }
        return true
    }
    private val aspect: Float get() = viewWidth.toFloat() / viewHeight.coerceAtLeast(1).toFloat()

    // programs
    private lateinit var sceneProgram: GlProgram
    private lateinit var sceneInstProgram: GlProgram
    private lateinit var cardProgram: GlProgram
    private lateinit var depthProgram: GlProgram
    private lateinit var depthInstProgram: GlProgram
    private lateinit var bgProgram: GlProgram

    // meshes
    private lateinit var feltMesh: GlMesh
    private lateinit var railMesh: GlMesh
    private lateinit var wallMesh: GlMesh
    private lateinit var chipMesh: GlMesh
    private lateinit var cardMesh: GlMesh
    private lateinit var planeMesh: GlMesh
    private var chipInstanceVbo = 0
    private var bgVao = 0

    // textures
    private var cardAtlasTex = 0
    private var feltTex = 0
    private var railTex = 0
    private var woodTex = 0
    private var slotTex = 0
    private var glowTex = 0
    private var chipContactTex = 0
    private var cardContactTex = 0
    private val chipTextures = HashMap<Int, Int>()

    // shadow
    private var shadowFbo = 0
    private var shadowTex = 0
    private val shadowSize = 2048
    private lateinit var lightViewProj: FloatArray
    private lateinit var lightDir: Vec3

    override fun onSurfaceCreated(gl: GL10?, config: EGLConfig?) {
        GLES30.glDisable(GLES30.GL_CULL_FACE)
        GLES30.glEnable(GLES30.GL_DEPTH_TEST)
        GLES30.glDepthFunc(GLES30.GL_LEQUAL)
        GLES30.glClearColor(0.012f, 0.035f, 0.025f, 1f)

        sceneProgram = GlProgram.compile(SHADER_SCENE_VERT, SHADER_SCENE_FRAG, "scene")
        sceneInstProgram = GlProgram.compile(SHADER_SCENE_INST_VERT, SHADER_SCENE_FRAG, "sceneInst")
        cardProgram = GlProgram.compile(SHADER_CARD_VERT, SHADER_SCENE_FRAG, "card")
        depthProgram = GlProgram.compile(SHADER_DEPTH_VERT, SHADER_DEPTH_FRAG, "depth")
        depthInstProgram = GlProgram.compile(SHADER_DEPTH_INST_VERT, SHADER_DEPTH_FRAG, "depthInst")
        bgProgram = GlProgram.compile(SHADER_BG_VERT, SHADER_BG_FRAG, "bg")

        // 几何体
        feltMesh = uploadStandard(Table3DMeshes.buildFeltDisk(), card = false)
        railMesh = uploadStandard(Table3DMeshes.buildRailRing(), card = false)
        wallMesh = uploadStandard(Table3DMeshes.buildOuterWall(), card = false)
        chipMesh = uploadStandard(Table3DMeshes.buildChipMesh(), card = false)
        cardMesh = uploadCard(Table3DMeshes.buildCardMesh())
        planeMesh = uploadStandard(Table3DMeshes.buildUnitPlane(), card = false)
        setupChipInstanceBuffer()

        // 贴图：牌面点数与筹码面额使用与放大预览牌一致的打包衬线字体
        val displayFont = try {
            ResourcesCompat.getFont(context, R.font.display_serif)
        } catch (_: Throwable) {
            null
        } ?: Typeface.create(Typeface.SERIF, Typeface.BOLD)
        Table3DTextures.installFont(displayFont)

        cardAtlasTex = uploadBitmap(Table3DTextures.createCardAtlas(), mipmap = true)
        feltTex = uploadBitmap(Table3DTextures.createFeltTexture(), mipmap = true)
        railTex = uploadBitmap(Table3DTextures.createRailTexture(), mipmap = true)
        woodTex = uploadBitmap(Table3DTextures.createWoodTexture(), mipmap = true)
        slotTex = uploadBitmap(Table3DTextures.createCardSlotTexture(), mipmap = false)
        glowTex = uploadBitmap(Table3DTextures.createCardGlowTexture(), mipmap = false)
        chipContactTex = uploadBitmap(Table3DTextures.createChipContactShadowTexture(), mipmap = false)
        cardContactTex = uploadBitmap(Table3DTextures.createCardContactShadowTexture(), mipmap = false)
        chipTextures.clear()
        for (denom in CHIP_DENOMS) {
            chipTextures[denom] = uploadBitmap(Table3DTextures.createChipAtlas(denom), mipmap = true)
        }

        // 阴影贴图
        createShadowMap()

        // 灯光方向与正交阴影相机
        lightDir = GlMath.normalize(-0.70f, 0.86f, -0.44f)
        val lightTarget = Vec3(0f, 0.10f, -0.05f)
        val lightEye = Vec3(
            lightTarget.x + lightDir.x * 12f,
            lightTarget.y + lightDir.y * 12f,
            lightTarget.z + lightDir.z * 12f,
        )
        val lightView = GlMath.lookAt(lightEye, lightTarget, Vec3(0f, 1f, 0f))
        val lightProj = GlMath.ortho(-6.8f, 6.8f, -6.8f, 6.8f, 1f, 30f)
        lightViewProj = GlMath.multiply(lightProj, lightView)

        val bg = IntArray(1)
        GLES30.glGenVertexArrays(1, bg, 0)
        bgVao = bg[0]
    }

    override fun onSurfaceChanged(gl: GL10?, width: Int, height: Int) {
        viewWidth = width.coerceAtLeast(1)
        viewHeight = height.coerceAtLeast(1)
        GLES30.glViewport(0, 0, viewWidth, viewHeight)
    }

    override fun onDrawFrame(gl: GL10?) {
        val now = System.nanoTime()
        val dt = if (lastFrameNanos == 0L) 0f else ((now - lastFrameNanos) / 1_000_000_000f)
        lastFrameNanos = now

        val snap = latestSnapshot
        if (snap != null && snap !== processedSnapshot) {
            processedSnapshot = snap
            humanSeat = snap.humanSeat
            scene.onUi(snap, now)
        }
        scene.step(now, dt.coerceIn(0f, 0.05f))

        val flyingNow = scene.isFlying
        if (flyingNow != lastReportedFlying) {
            lastReportedFlying = flyingNow
            val cb = onFlyingChanged
            if (cb != null) {
                mainHandler.post { cb(flyingNow) }
            }
        }

        render(now)
        if (scene.isAnimating(now)) {
            requestRender?.invoke()
        }
    }

    private fun render(nowNanos: Long) {
        val cam = TableCamera.build(camera.renderPose, aspect)
        val cards = scene.collectCards(nowNanos)
        val cardModels = Array(cards.size) { i -> cardModelMatrix(cards[i]) }
        val chipBatches = buildChipBatches()
        updateCardHitRegions(cards, cam.viewProj)

        // ---------------- shadow pass ----------------
        GLES30.glBindFramebuffer(GLES30.GL_FRAMEBUFFER, shadowFbo)
        GLES30.glViewport(0, 0, shadowSize, shadowSize)
        GLES30.glDisable(GLES30.GL_BLEND)
        GLES30.glEnable(GLES30.GL_DEPTH_TEST)
        GLES30.glDepthMask(true)
        GLES30.glClear(GLES30.GL_DEPTH_BUFFER_BIT)

        depthProgram.use()
        depthProgram.setMat4("uLightViewProj", lightViewProj)
        depthProgram.setMat4("uModel", GlMath.identity())
        drawMesh(railMesh)
        drawMesh(wallMesh)
        for (i in cards.indices) {
            depthProgram.setMat4("uModel", cardModels[i])
            drawMesh(cardMesh)
        }

        depthInstProgram.use()
        depthInstProgram.setMat4("uLightViewProj", lightViewProj)
        for ((denom, data) in chipBatches) {
            if (data.isEmpty()) continue
            drawChipInstances(data)
        }

        // ---------------- main pass ----------------
        GLES30.glBindFramebuffer(GLES30.GL_FRAMEBUFFER, 0)
        GLES30.glViewport(0, 0, viewWidth, viewHeight)
        GLES30.glDisable(GLES30.GL_DEPTH_TEST)
        GLES30.glDepthMask(true)
        GLES30.glDisable(GLES30.GL_BLEND)
        GLES30.glClearColor(0.012f, 0.035f, 0.025f, 1f)
        GLES30.glClear(GLES30.GL_COLOR_BUFFER_BIT or GLES30.GL_DEPTH_BUFFER_BIT)
        GLES30.glDepthMask(false)

        // 背景渐变
        bgProgram.use()
        bgProgram.setVec2("uResolution", viewWidth.toFloat(), viewHeight.toFloat())
        bgProgram.setFloat("uTime", nowNanos / 1_000_000_000f)
        GLES30.glBindVertexArray(bgVao)
        GLES30.glDrawArrays(GLES30.GL_TRIANGLES, 0, 3)
        GLES30.glBindVertexArray(0)

        GLES30.glEnable(GLES30.GL_DEPTH_TEST)
        GLES30.glDepthFunc(GLES30.GL_LEQUAL)
        GLES30.glDepthMask(true)

        // 绑定阴影贴图到纹理单元 1
        GLES30.glActiveTexture(GLES30.GL_TEXTURE1)
        GLES30.glBindTexture(GLES30.GL_TEXTURE_2D, shadowTex)
        GLES30.glActiveTexture(GLES30.GL_TEXTURE0)

        // 桌面、护栏、桌身
        sceneProgram.use()
        applyGlobals(sceneProgram, cam, nowNanos)
        sceneProgram.setInt("uTex", 0)
        sceneProgram.setInt("uShadowMap", 1)
        sceneProgram.setFloat("uUnlit", 0f)
        sceneProgram.setVec4("uTint", 1f, 1f, 1f, 1f)
        val identity = GlMath.identity()

        GLES30.glBindTexture(GLES30.GL_TEXTURE_2D, feltTex)
        sceneProgram.setMat4("uModel", identity)
        setMaterial(sceneProgram, roughness = 0.93f, f0 = 0.028f, bump = 0.004f, sheen = 0.34f)
        drawMesh(feltMesh)

        GLES30.glBindTexture(GLES30.GL_TEXTURE_2D, railTex)
        setMaterial(sceneProgram, roughness = 0.40f, f0 = 0.042f, bump = 0.005f, sheen = 0.16f)
        drawMesh(railMesh)

        GLES30.glBindTexture(GLES30.GL_TEXTURE_2D, woodTex)
        setMaterial(sceneProgram, roughness = 0.30f, f0 = 0.048f, bump = 0.010f, sheen = 0.0f)
        drawMesh(wallMesh)

        // 空卡位 / 获胜高光（半透明贴片）
        GLES30.glEnable(GLES30.GL_BLEND)
        GLES30.glBlendFunc(GLES30.GL_SRC_ALPHA, GLES30.GL_ONE_MINUS_SRC_ALPHA)
        GLES30.glDepthMask(false)
        sceneProgram.setFloat("uUnlit", 1f)
        sceneProgram.setVec4("uTint", 1f, 1f, 1f, 1f)

        // 接触阴影（环境遮蔽）：先铺在桌面，再由筹码/扑克牌本体遮住中心，只露出贴合边缘的柔和暗晕
        GLES30.glBindTexture(GLES30.GL_TEXTURE_2D, chipContactTex)
        val chipShadowSize = TableGeometry.CHIP_DIAMETER * 1.16f
        scene.forEachChip { chip ->
            if (chip.y <= 0.010f && !chip.flying) {
                val m = GlMath.multiply(
                    GlMath.translation(chip.x, 0.0010f, chip.z),
                    GlMath.scaling(chipShadowSize, 1f, chipShadowSize),
                )
                sceneProgram.setMat4("uModel", m)
                drawMesh(planeMesh)
            }
        }
        GLES30.glBindTexture(GLES30.GL_TEXTURE_2D, cardContactTex)
        for (c in cards) {
            if (c.y <= 0.05f) {
                val m = GlMath.multiply(
                    GlMath.translation(c.x, 0.0011f, c.z),
                    GlMath.multiply(
                        GlMath.rotationY(c.yaw),
                        GlMath.scaling(
                            TableGeometry.CARD_W * 1.07f * c.scale,
                            1f,
                            TableGeometry.CARD_L * 1.06f * c.scale,
                        ),
                    ),
                )
                sceneProgram.setMat4("uModel", m)
                drawMesh(planeMesh)
            }
        }

        GLES30.glBindTexture(GLES30.GL_TEXTURE_2D, slotTex)
        for (i in 0 until TableGeometry.BOARD_CARDS) {
            val m = GlMath.multiply(
                GlMath.translation(TableGeometry.boardSlotX(i), 0.0015f, TableGeometry.BOARD_Z),
                GlMath.scaling(TableGeometry.CARD_W, 1f, TableGeometry.CARD_L),
            )
            sceneProgram.setMat4("uModel", m)
            drawMesh(planeMesh)
        }

        GLES30.glBindTexture(GLES30.GL_TEXTURE_2D, glowTex)
        for (i in cards.indices) {
            val c = cards[i]
            if (!c.highlight || !c.faceUp) continue
            val m = GlMath.multiply(
                GlMath.translation(c.x, 0.0028f, c.z),
                GlMath.multiply(
                    GlMath.rotationY(c.yaw),
                    GlMath.scaling(
                        TableGeometry.CARD_W * 1.38f * c.scale,
                        1f,
                        TableGeometry.CARD_L * 1.30f * c.scale,
                    ),
                ),
            )
            sceneProgram.setMat4("uModel", m)
            drawMesh(planeMesh)
        }
        GLES30.glDepthMask(true)
        GLES30.glDisable(GLES30.GL_BLEND)
        sceneProgram.setFloat("uUnlit", 0f)

        // 筹码（实例化）
        sceneInstProgram.use()
        applyGlobals(sceneInstProgram, cam, nowNanos)
        sceneInstProgram.setInt("uTex", 0)
        sceneInstProgram.setInt("uShadowMap", 1)
        sceneInstProgram.setFloat("uUnlit", 0f)
        sceneInstProgram.setVec4("uTint", 1f, 1f, 1f, 1f)
        setMaterial(sceneInstProgram, roughness = 0.68f, f0 = 0.032f, bump = 0.0f, sheen = 0.03f)
        for ((denom, data) in chipBatches) {
            if (data.isEmpty()) continue
            val tex = chipTextures[denom] ?: continue
            GLES30.glBindTexture(GLES30.GL_TEXTURE_2D, tex)
            drawChipInstances(data)
        }

        // 扑克牌
        cardProgram.use()
        applyGlobals(cardProgram, cam, nowNanos)
        cardProgram.setInt("uTex", 0)
        cardProgram.setInt("uShadowMap", 1)
        cardProgram.setFloat("uUnlit", 0f)
        cardProgram.setVec4("uTint", 1f, 1f, 1f, 1f)
        setMaterial(cardProgram, roughness = 0.50f, f0 = 0.032f, bump = 0.004f, sheen = 0.02f)
        cardProgram.setVec4("uFaceRect", 0f, 0f, 0.125f, 0.1429f)
        val backRect = cardCellRect(Table3DTextures.CARD_BACK_CELL)
        cardProgram.setVec4("uBackRect", backRect[0], backRect[1], backRect[2], backRect[3])
        GLES30.glBindTexture(GLES30.GL_TEXTURE_2D, cardAtlasTex)
        for (i in cards.indices) {
            val c = cards[i]
            val r = cardCellRect(c.card)
            cardProgram.setVec4("uFaceRect", r[0], r[1], r[2], r[3])
            cardProgram.setMat4("uModel", cardModels[i])
            drawMesh(cardMesh)
        }

        GLES30.glBindVertexArray(0)
        GLES30.glActiveTexture(GLES30.GL_TEXTURE0)
    }

    private fun updateCardHitRegions(cards: List<CardDraw>, viewProj: FloatArray) {
        val regions = ArrayList<CardHitRegion>(8)
        val w = viewWidth.toFloat()
        val h = viewHeight.toFloat()
        for (c in cards) {
            if (!c.faceUp) continue
            if (c.slotIndex < 0 && c.ownerSeat != humanSeat) continue
            val halfW = TableGeometry.CARD_W * c.scale * 0.5f * 1.06f
            val halfL = TableGeometry.CARD_L * c.scale * 0.5f * 1.06f
            val ux = kotlin.math.cos(c.yaw) * halfW
            val uz = -kotlin.math.sin(c.yaw) * halfW
            val vx = kotlin.math.sin(c.yaw) * halfL
            val vz = kotlin.math.cos(c.yaw) * halfL
            val corners = FloatArray(8)
            // 四角顺序：(-u,-v), (+u,-v), (+u,+v), (-u,+v)
            val signs = floatArrayOf(-1f, -1f, 1f, -1f, 1f, 1f, -1f, 1f)
            var ok = true
            for (k in 0 until 4) {
                val su = signs[k * 2]
                val sv = signs[k * 2 + 1]
                val wx = c.x + ux * su + vx * sv
                val wz = c.z + uz * su + vz * sv
                val sp = projectWorld(viewProj, wx, c.y, wz)
                if (!sp.visible) {
                    ok = false
                    break
                }
                corners[k * 2] = sp.nx * w
                corners[k * 2 + 1] = sp.ny * h
            }
            if (!ok) continue
            val centerSp = projectWorld(viewProj, c.x, c.y, c.z)
            regions += CardHitRegion(
                corners = corners,
                hit = CardHit(c.card, c.ownerSeat, c.slotIndex),
                depth = centerSp.depth,
            )
        }
        regions.sortBy { it.depth }
        cardHitRegions = regions
    }

    private fun setMaterial(p: GlProgram, roughness: Float, f0: Float, bump: Float, sheen: Float) {
        p.setFloat("uRoughness", roughness)
        p.setFloat("uF0", f0)
        p.setFloat("uBump", bump)
        p.setFloat("uSheen", sheen)
    }

    private fun applyGlobals(p: GlProgram, cam: CameraMatrices, nowNanos: Long) {
        p.setMat4("uViewProj", cam.viewProj)
        p.setMat4("uLightViewProj", lightViewProj)
        p.setVec3("uCameraPos", cam.eye.x, cam.eye.y, cam.eye.z)
        p.setVec3("uLightDir", lightDir.x, lightDir.y, lightDir.z)
        p.setVec3("uLightColor", 2.62f, 2.34f, 1.90f)
        val fill = GlMath.normalize(0.62f, 0.42f, -0.58f)
        p.setVec3("uFillDir", fill.x, fill.y, fill.z)
        p.setVec3("uFillColor", 0.66f, 0.80f, 0.98f)
        p.setVec3("uPointPos", 0.15f, 4.25f, 0.55f)
        val pulse = 0.95f + 0.05f * kotlin.math.sin((nowNanos / 1_000_000_000f) * 0.9f).toFloat()
        p.setVec3("uPointColor", 1.65f * pulse, 1.38f * pulse, 1.00f * pulse)
        p.setVec3("uAmbientSky", 0.190f, 0.228f, 0.208f)
        p.setVec3("uAmbientGround", 0.074f, 0.092f, 0.080f)
        p.setVec2("uShadowTexel", 1f / shadowSize, 1f / shadowSize)
    }

    private fun uploadCard(data: CardMeshData): GlMesh =
        uploadRaw(data.vertices, data.indices, 9, card = true)

    private fun uploadStandard(data: StandardMeshData, card: Boolean): GlMesh =
        uploadRaw(data.vertices, data.indices, if (card) 9 else 8, card)

    private fun uploadRaw(vertices: FloatArray, indices: ShortArray, strideFloats: Int, card: Boolean): GlMesh {
        val vao = IntArray(1); val vbo = IntArray(1); val ebo = IntArray(1)
        GLES30.glGenVertexArrays(1, vao, 0)
        GLES30.glGenBuffers(1, vbo, 0)
        GLES30.glGenBuffers(1, ebo, 0)
        GLES30.glBindVertexArray(vao[0])
        GLES30.glBindBuffer(GLES30.GL_ARRAY_BUFFER, vbo[0])
        GLES30.glBufferData(
            GLES30.GL_ARRAY_BUFFER,
            vertices.size * 4,
            FloatBuffer.wrap(vertices),
            GLES30.GL_STATIC_DRAW,
        )
        GLES30.glBindBuffer(GLES30.GL_ELEMENT_ARRAY_BUFFER, ebo[0])
        GLES30.glBufferData(
            GLES30.GL_ELEMENT_ARRAY_BUFFER,
            indices.size * 2,
            ShortBuffer.wrap(indices),
            GLES30.GL_STATIC_DRAW,
        )
        val stride = strideFloats * 4
        GLES30.glEnableVertexAttribArray(0)
        GLES30.glVertexAttribPointer(0, 3, GLES30.GL_FLOAT, false, stride, 0)
        GLES30.glEnableVertexAttribArray(1)
        GLES30.glVertexAttribPointer(1, 3, GLES30.GL_FLOAT, false, stride, 12)
        GLES30.glEnableVertexAttribArray(2)
        GLES30.glVertexAttribPointer(2, 2, GLES30.GL_FLOAT, false, stride, 24)
        if (card) {
            GLES30.glEnableVertexAttribArray(3)
            GLES30.glVertexAttribPointer(3, 1, GLES30.GL_FLOAT, false, stride, 32)
        }
        GLES30.glBindVertexArray(0)
        return GlMesh(vao[0], vbo[0], ebo[0], indices.size)
    }

    private fun setupChipInstanceBuffer() {
        val ids = IntArray(1)
        GLES30.glGenBuffers(1, ids, 0)
        chipInstanceVbo = ids[0]
        GLES30.glBindVertexArray(chipMesh.vao)
        GLES30.glBindBuffer(GLES30.GL_ARRAY_BUFFER, chipInstanceVbo)
        GLES30.glEnableVertexAttribArray(3)
        GLES30.glVertexAttribPointer(3, 4, GLES30.GL_FLOAT, false, 20, 0)
        GLES30.glVertexAttribDivisor(3, 1)
        GLES30.glEnableVertexAttribArray(4)
        GLES30.glVertexAttribPointer(4, 1, GLES30.GL_FLOAT, false, 20, 16)
        GLES30.glVertexAttribDivisor(4, 1)
        GLES30.glBindVertexArray(0)
    }

    private fun uploadBitmap(bitmap: Bitmap, mipmap: Boolean): Int {
        val ids = IntArray(1)
        GLES30.glGenTextures(1, ids, 0)
        val id = ids[0]
        GLES30.glBindTexture(GLES30.GL_TEXTURE_2D, id)
        GLES30.glPixelStorei(GLES30.GL_UNPACK_ALIGNMENT, 1)
        GLUtils.texImage2D(GLES30.GL_TEXTURE_2D, 0, bitmap, 0)
        if (mipmap) GLES30.glGenerateMipmap(GLES30.GL_TEXTURE_2D)
        GLES30.glTexParameteri(
            GLES30.GL_TEXTURE_2D,
            GLES30.GL_TEXTURE_MIN_FILTER,
            if (mipmap) GLES30.GL_LINEAR_MIPMAP_LINEAR else GLES30.GL_LINEAR,
        )
        GLES30.glTexParameteri(GLES30.GL_TEXTURE_2D, GLES30.GL_TEXTURE_MAG_FILTER, GLES30.GL_LINEAR)
        GLES30.glTexParameteri(GLES30.GL_TEXTURE_2D, GLES30.GL_TEXTURE_WRAP_S, GLES30.GL_CLAMP_TO_EDGE)
        GLES30.glTexParameteri(GLES30.GL_TEXTURE_2D, GLES30.GL_TEXTURE_WRAP_T, GLES30.GL_CLAMP_TO_EDGE)
        // 斜视桌面时启用各向异性过滤（设备支持时），显著减少斜向边缘和细纹理的锯齿
        val extensions = GLES30.glGetString(GLES30.GL_EXTENSIONS)
        if (extensions != null && extensions.contains("GL_EXT_texture_filter_anisotropic")) {
            val maxAniso = IntArray(1)
            GLES30.glGetIntegerv(0x84FF, maxAniso, 0)
            if (maxAniso[0] > 1) {
                GLES30.glTexParameterf(
                    GLES30.GL_TEXTURE_2D,
                    0x84FE,
                    minOf(maxAniso[0], 8).toFloat(),
                )
            }
        }
        bitmap.recycle()
        return id
    }

    private fun createShadowMap() {
        val tex = IntArray(1)
        GLES30.glGenTextures(1, tex, 0)
        shadowTex = tex[0]
        GLES30.glBindTexture(GLES30.GL_TEXTURE_2D, shadowTex)
        GLES30.glTexImage2D(
            GLES30.GL_TEXTURE_2D,
            0,
            GLES30.GL_DEPTH_COMPONENT24,
            shadowSize,
            shadowSize,
            0,
            GLES30.GL_DEPTH_COMPONENT,
            GLES30.GL_UNSIGNED_INT,
            null as java.nio.Buffer?,
        )
        GLES30.glTexParameteri(GLES30.GL_TEXTURE_2D, GLES30.GL_TEXTURE_MIN_FILTER, GLES30.GL_NEAREST)
        GLES30.glTexParameteri(GLES30.GL_TEXTURE_2D, GLES30.GL_TEXTURE_MAG_FILTER, GLES30.GL_NEAREST)
        GLES30.glTexParameteri(GLES30.GL_TEXTURE_2D, GLES30.GL_TEXTURE_WRAP_S, GLES30.GL_CLAMP_TO_EDGE)
        GLES30.glTexParameteri(GLES30.GL_TEXTURE_2D, GLES30.GL_TEXTURE_WRAP_T, GLES30.GL_CLAMP_TO_EDGE)

        val fbo = IntArray(1)
        GLES30.glGenFramebuffers(1, fbo, 0)
        shadowFbo = fbo[0]
        GLES30.glBindFramebuffer(GLES30.GL_FRAMEBUFFER, shadowFbo)
        GLES30.glFramebufferTexture2D(
            GLES30.GL_FRAMEBUFFER,
            GLES30.GL_DEPTH_ATTACHMENT,
            GLES30.GL_TEXTURE_2D,
            shadowTex,
            0,
        )
        GLES30.glDrawBuffers(1, intArrayOf(GLES30.GL_NONE), 0)
        GLES30.glReadBuffer(GLES30.GL_NONE)
        val status = GLES30.glCheckFramebufferStatus(GLES30.GL_FRAMEBUFFER)
        if (status != GLES30.GL_FRAMEBUFFER_COMPLETE) {
            throw RuntimeException("Shadow FBO incomplete: $status")
        }
        GLES30.glBindFramebuffer(GLES30.GL_FRAMEBUFFER, 0)
    }

    private fun drawMesh(mesh: GlMesh) {
        GLES30.glBindVertexArray(mesh.vao)
        GLES30.glDrawElements(GLES30.GL_TRIANGLES, mesh.indexCount, GLES30.GL_UNSIGNED_SHORT, 0)
    }

    private fun drawChipInstances(data: FloatArray) {
        GLES30.glBindBuffer(GLES30.GL_ARRAY_BUFFER, chipInstanceVbo)
        GLES30.glBufferData(
            GLES30.GL_ARRAY_BUFFER,
            data.size * 4,
            FloatBuffer.wrap(data),
            GLES30.GL_DYNAMIC_DRAW,
        )
        GLES30.glBindVertexArray(chipMesh.vao)
        val count = data.size / 5
        GLES30.glDrawElementsInstanced(
            GLES30.GL_TRIANGLES,
            chipMesh.indexCount,
            GLES30.GL_UNSIGNED_SHORT,
            0,
            count,
        )
    }

    private fun buildChipBatches(): Map<Int, FloatArray> {
        val lists = HashMap<Int, ArrayList<Float>>()
        scene.forEachChip { chip ->
            val list = lists.getOrPut(chip.denom) { ArrayList() }
            list.add(chip.x)
            list.add(chip.y + TableGeometry.CHIP_H * 0.5f)
            list.add(chip.z)
            list.add(chip.yaw)
            // 每枚筹码轻微色差（同一面额也有自然新旧/受光差异）
            list.add(TableGeometry.pseudoRandom(chip.id * 7919L + 13L))
        }
        val out = HashMap<Int, FloatArray>(lists.size)
        for ((denom, list) in lists) {
            val arr = FloatArray(list.size)
            for (i in list.indices) arr[i] = list[i]
            out[denom] = arr
        }
        return out
    }

    private fun cardModelMatrix(c: CardDraw): FloatArray {
        val t = GlMath.translation(c.x, c.y, c.z)
        val ry = GlMath.rotationY(c.yaw)
        val rz = GlMath.rotationZ(c.rollRad)
        val s = GlMath.scaling(c.scale, c.scale, c.scale)
        return GlMath.multiply(t, GlMath.multiply(ry, GlMath.multiply(rz, s)))
    }

    private fun cardCellRect(card: Int): FloatArray {
        val cell = card.coerceIn(0, 52)
        val col = cell % Table3DTextures.CARD_ATLAS_COLS
        val row = cell / Table3DTextures.CARD_ATLAS_COLS
        val du = 1f / Table3DTextures.CARD_ATLAS_COLS
        val dv = 1f / Table3DTextures.CARD_ATLAS_ROWS
        val insetU = 0.0012f
        val insetV = 0.0012f
        return floatArrayOf(
            col * du + insetU,
            row * dv + insetV,
            (col + 1) * du - insetU,
            (row + 1) * dv - insetV,
        )
    }

    companion object {
        private val CHIP_DENOMS = intArrayOf(5, 10, 20, 50, 100, 500, 1000)

        private const val SHADER_SCENE_VERT = """#version 300 es
precision highp float;
layout(location = 0) in vec3 aPos;
layout(location = 1) in vec3 aNormal;
layout(location = 2) in vec2 aUv;
uniform mat4 uModel;
uniform mat4 uViewProj;
uniform mat4 uLightViewProj;
out vec3 vWorld;
out vec3 vNormal;
out vec2 vUv;
out vec4 vShadowCoord;
out float vPart;
out float vTint;
void main() {
    vec4 wp = uModel * vec4(aPos, 1.0);
    vWorld = wp.xyz;
    vNormal = normalize(mat3(uModel) * aNormal);
    vUv = aUv;
    vPart = 0.0;
    vTint = 0.5;
    vShadowCoord = uLightViewProj * vec4(wp.xyz + vNormal * 0.004, 1.0);
    gl_Position = uViewProj * wp;
}
"""

        private const val SHADER_SCENE_INST_VERT = """#version 300 es
precision highp float;
layout(location = 0) in vec3 aPos;
layout(location = 1) in vec3 aNormal;
layout(location = 2) in vec2 aUv;
layout(location = 3) in vec4 aInst;
layout(location = 4) in float aTint;
uniform mat4 uViewProj;
uniform mat4 uLightViewProj;
out vec3 vWorld;
out vec3 vNormal;
out vec2 vUv;
out vec4 vShadowCoord;
out float vPart;
out float vTint;
void main() {
    float c = cos(aInst.w);
    float s = sin(aInst.w);
    vec3 lp = vec3(aPos.x * c + aPos.z * s, aPos.y, -aPos.x * s + aPos.z * c);
    vec3 ln = vec3(aNormal.x * c + aNormal.z * s, aNormal.y, -aNormal.x * s + aNormal.z * c);
    vec3 wp = lp + aInst.xyz;
    vWorld = wp;
    vNormal = normalize(ln);
    vUv = aUv;
    vPart = 0.0;
    vTint = aTint;
    vShadowCoord = uLightViewProj * vec4(wp + vNormal * 0.004, 1.0);
    gl_Position = uViewProj * vec4(wp, 1.0);
}
"""

        private const val SHADER_CARD_VERT = """#version 300 es
precision highp float;
layout(location = 0) in vec3 aPos;
layout(location = 1) in vec3 aNormal;
layout(location = 2) in vec2 aUv;
layout(location = 3) in float aPart;
uniform mat4 uModel;
uniform mat4 uViewProj;
uniform mat4 uLightViewProj;
uniform vec4 uFaceRect;
uniform vec4 uBackRect;
out vec3 vWorld;
out vec3 vNormal;
out vec2 vUv;
out vec4 vShadowCoord;
out float vPart;
out float vTint;
void main() {
    vec4 wp = uModel * vec4(aPos, 1.0);
    vWorld = wp.xyz;
    vNormal = normalize(mat3(uModel) * aNormal);
    vPart = aPart;
    vTint = 0.5;
    if (aPart > 1.5) {
        vUv = mix(uBackRect.xy, uBackRect.zw, aUv);
    } else if (aPart > 0.5) {
        vUv = mix(uFaceRect.xy, uFaceRect.zw, aUv);
    } else {
        vUv = aUv;
    }
    vShadowCoord = uLightViewProj * vec4(wp.xyz + vNormal * 0.003, 1.0);
    gl_Position = uViewProj * wp;
}
"""

        private const val SHADER_SCENE_FRAG = """#version 300 es
precision highp float;
in vec3 vWorld;
in vec3 vNormal;
in vec2 vUv;
in vec4 vShadowCoord;
in float vPart;
in float vTint;
uniform sampler2D uTex;
uniform sampler2D uShadowMap;
uniform vec2 uShadowTexel;
uniform vec3 uCameraPos;
uniform vec3 uLightDir;
uniform vec3 uLightColor;
uniform vec3 uFillDir;
uniform vec3 uFillColor;
uniform vec3 uPointPos;
uniform vec3 uPointColor;
uniform vec3 uAmbientSky;
uniform vec3 uAmbientGround;
uniform float uRoughness;
uniform float uF0;
uniform float uBump;
uniform float uSheen;
uniform vec4 uTint;
uniform float uUnlit;
out vec4 fragColor;

const float PI = 3.14159265;

float hash12(vec2 p) {
    vec3 p3 = fract(vec3(p.xyx) * 0.1031);
    p3 += dot(p3, p3.yzx + 33.33);
    return fract((p3.x + p3.y) * p3.z);
}

float shadowFactor(vec4 sc, float bias) {
    vec3 p = sc.xyz / sc.w;
    p = p * 0.5 + 0.5;
    if (p.z > 1.0 || p.z < 0.0 || p.x < 0.0 || p.x > 1.0 || p.y < 0.0 || p.y > 1.0) return 1.0;
    // 16 点 Vogel 圆盘 PCF + 每像素随机旋转，柔化阴影边缘且避免条带
    float rot = hash12(gl_FragCoord.xy) * 6.2831853;
    float sum = 0.0;
    for (int i = 0; i < 16; i++) {
        float fi = float(i);
        float r = sqrt((fi + 0.5) / 16.0);
        float a = fi * 2.39996323 + rot;
        vec2 off = vec2(cos(a), sin(a)) * r * 2.0 * uShadowTexel;
        float d = texture(uShadowMap, p.xy + off).r;
        sum += step(p.z - bias, d);
    }
    return sum / 16.0;
}

// 屏幕空间导数扰动法线（Mikkelsen bump mapping）：无需切线/法线贴图，
// 直接用材质贴图的明度梯度给纸面、皮革、绒面、木纹和筹码增加立体凹凸。
vec3 perturbNormal(vec3 pos, vec3 n, float height, float strength) {
    if (strength <= 0.0001) return n;
    vec3 dpdx = dFdx(pos);
    vec3 dpdy = dFdy(pos);
    float dhdx = dFdx(height) * strength;
    float dhdy = dFdy(height) * strength;
    vec3 r1 = cross(dpdy, n);
    vec3 r2 = cross(n, dpdx);
    float det = dot(dpdx, r1);
    if (abs(det) < 1e-12) return n;
    vec3 grad = sign(det) * (dhdx * r1 + dhdy * r2);
    return normalize(abs(det) * n - grad);
}

float D_GGX(float NoH, float a) {
    float a2 = a * a;
    float d = NoH * NoH * (a2 - 1.0) + 1.0;
    return a2 / (PI * d * d + 1e-6);
}

float V_SmithGGX(float NoV, float NoL, float a) {
    float a2 = a * a;
    float gv = NoL * sqrt(NoV * NoV * (1.0 - a2) + a2);
    float gl = NoV * sqrt(NoL * NoL * (1.0 - a2) + a2);
    return 0.5 / (gv + gl + 1e-5);
}

vec3 evalLight(vec3 N, vec3 V, vec3 L, vec3 radiance, vec3 albedo, float rough, vec3 f0, float shadow) {
    float NoL = max(dot(N, L), 0.0);
    if (NoL <= 0.0 || shadow <= 0.0) return vec3(0.0);
    vec3 H = normalize(V + L);
    float NoV = max(dot(N, V), 1e-4);
    float NoH = max(dot(N, H), 0.0);
    float VoH = max(dot(V, H), 0.0);
    float a = rough * rough;
    float D = D_GGX(NoH, a);
    float Vis = V_SmithGGX(NoV, NoL, a);
    vec3 F = f0 + (1.0 - f0) * pow(1.0 - VoH, 5.0);
    vec3 spec = F * D * Vis;
    vec3 diff = albedo * (1.0 - F) / PI;
    return (diff + spec) * radiance * NoL * shadow;
}

// 程序化摄影棚环境反射：顶部暖色主光柔光箱 + 冷色补光 + 牌桌绿色回弹
vec3 envMap(vec3 dir, float rough) {
    vec3 col = mix(vec3(0.014, 0.022, 0.019), vec3(0.085, 0.115, 0.105), smoothstep(-0.55, 0.9, dir.y));
    vec3 keyDir = normalize(uLightDir);
    float kd = max(dot(dir, keyDir), 0.0);
    float sharp = mix(120.0, 4.0, rough);
    col += vec3(1.25, 1.04, 0.78) * pow(kd, sharp) * mix(1.9, 0.45, rough);
    vec3 l2 = normalize(vec3(0.30, 0.95, -0.32));
    float k2 = max(dot(dir, l2), 0.0);
    col += vec3(0.48, 0.62, 0.75) * pow(k2, mix(46.0, 3.0, rough)) * mix(0.85, 0.22, rough);
    float bounce = smoothstep(0.3, -0.75, dir.y);
    col += vec3(0.08, 0.19, 0.12) * bounce * 0.55;
    return col;
}

void main() {
    vec4 tex = texture(uTex, vUv);
    if (uUnlit > 0.5) {
        fragColor = vec4(tex.rgb * uTint.rgb, tex.a * uTint.a);
        return;
    }
    vec3 albedo = pow(max(tex.rgb, vec3(0.0)), vec3(2.2)) * uTint.rgb;
    // 非筹码材质 vTint=0.5 保持不变；筹码按实例轻微明暗变化
    albedo *= 0.92 + vTint * 0.16;
    vec3 N0 = normalize(vNormal);
    float height = dot(tex.rgb, vec3(0.299, 0.587, 0.114));
    // 牌背花纹凹凸压到很弱，并提高牌背粗糙度，避免细金纹在缩小时闪烁/锯齿
    float backMask = step(1.5, vPart);
    // 贴图在屏幕上被明显缩小时自动衰减凹凸扰动，避免高频凹凸产生锯齿闪烁
    vec2 texSize = vec2(textureSize(uTex, 0));
    vec2 uvDx = dFdx(vUv) * texSize;
    vec2 uvDy = dFdy(vUv) * texSize;
    float texelsPerPixel = max(length(uvDx), length(uvDy));
    float bumpLodFade = 1.0 / (1.0 + texelsPerPixel * 0.35);
    float bumpScale = uBump * bumpLodFade * mix(1.0, 0.18, backMask);
    vec3 N = perturbNormal(vWorld, N0, height, bumpScale);
    vec3 V = normalize(uCameraPos - vWorld);
    float rough = clamp(uRoughness + backMask * 0.10, 0.045, 1.0);
    vec3 f0 = vec3(uF0);

    float NoLKey = max(dot(N0, uLightDir), 0.0);
    // 小斜率偏置 + 顶点法线偏移，足够防止自身阴影的同时让单层筹码也能投影
    float bias = mix(0.00020, 0.00005, NoLKey);
    float shadow = shadowFactor(vShadowCoord, bias);

    vec3 color = vec3(0.0);
    // 阴影里保留部分主光与更高环境光，降低明暗反差，避免画面发闷发黑
    float keyShadow = mix(0.24, 1.0, shadow);
    color += evalLight(N, V, uLightDir, uLightColor, albedo, rough, f0, keyShadow);
    color += evalLight(N, V, uFillDir, uFillColor, albedo, rough, f0, 1.0);

    vec3 lp = uPointPos - vWorld;
    float dist2 = dot(lp, lp);
    vec3 Lp = normalize(lp);
    float atten = 1.0 / (1.0 + 0.32 * dist2);
    color += evalLight(N, V, Lp, uPointColor * atten, albedo, rough, f0, 1.0);

    // 半球环境漫反射：阴影区环境光也略收一点，避免物体贴地发飘
    float hemi = N.y * 0.5 + 0.5;
    vec3 ambient = mix(uAmbientGround, uAmbientSky, hemi);
    color += albedo * ambient * (0.88 + 0.12 * shadow);

    // 环境镜面反射（掠射角增强，粗糙度越高越暗越散）
    vec3 R = reflect(-V, N);
    vec3 env = envMap(R, rough);
    float NoV = max(dot(N, V), 0.0);
    vec3 Fenv = f0 + (max(vec3(1.0 - rough), f0) - f0) * pow(1.0 - NoV, 5.0);
    color += env * Fenv * (0.84 + 0.16 * shadow);

    // 绒面/皮革的掠射柔光（sheen）
    float fres = pow(1.0 - NoV, 3.0);
    color += (albedo * 1.7 + vec3(0.012, 0.018, 0.015)) * uSheen * fres * (0.68 + 0.32 * shadow);

    // ACES 电影级色调映射 + sRGB
    color *= 1.08;
    vec3 mapped = (color * (2.51 * color + 0.03)) / (color * (2.43 * color + 0.59) + 0.14);
    mapped = clamp(mapped, 0.0, 1.0);
    fragColor = vec4(pow(mapped, vec3(1.0 / 2.2)), tex.a * uTint.a);
}
"""

        private const val SHADER_DEPTH_VERT = """#version 300 es
precision highp float;
layout(location = 0) in vec3 aPos;
uniform mat4 uModel;
uniform mat4 uLightViewProj;
void main() {
    gl_Position = uLightViewProj * uModel * vec4(aPos, 1.0);
}
"""

        private const val SHADER_DEPTH_INST_VERT = """#version 300 es
precision highp float;
layout(location = 0) in vec3 aPos;
layout(location = 3) in vec4 aInst;
uniform mat4 uLightViewProj;
void main() {
    float c = cos(aInst.w);
    float s = sin(aInst.w);
    vec3 lp = vec3(aPos.x * c + aPos.z * s, aPos.y, -aPos.x * s + aPos.z * c) + aInst.xyz;
    gl_Position = uLightViewProj * vec4(lp, 1.0);
}
"""

        private const val SHADER_DEPTH_FRAG = """#version 300 es
precision highp float;
void main() {
}
"""

        private const val SHADER_BG_VERT = """#version 300 es
precision highp float;
void main() {
    vec2 p = vec2(float((gl_VertexID << 1) & 2), float(gl_VertexID & 2));
    gl_Position = vec4(p * 2.0 - 1.0, 0.0, 1.0);
}
"""

        private const val SHADER_BG_FRAG = """#version 300 es
precision highp float;
uniform vec2 uResolution;
uniform float uTime;
out vec4 fragColor;
void main() {
    vec2 uv = gl_FragCoord.xy / uResolution;
    vec2 p = uv - vec2(0.5, 0.44);
    p.x *= uResolution.x / max(uResolution.y, 1.0);
    float r = length(p);
    vec3 top = vec3(0.060, 0.205, 0.152);
    vec3 bottom = vec3(0.018, 0.058, 0.043);
    vec3 col = mix(bottom, top, smoothstep(0.0, 1.0, uv.y));
    // 牌桌上方台灯的暖色光晕
    vec2 lampUv = (uv - vec2(0.5, 0.34)) * vec2(0.82, 1.18);
    float halo = exp(-pow(length(lampUv) * 1.75, 1.45) * 2.2);
    col += vec3(0.130, 0.102, 0.056) * halo * (0.92 + 0.04 * sin(uTime * 0.5));
    // 牌桌绿色环境的柔和反射
    float glow = exp(-r * r * 2.3);
    col += vec3(0.082, 0.205, 0.142) * glow * (0.76 + 0.035 * sin(uTime * 0.6));
    // 暗角与轻微胶片颗粒，避免大面积渐变色带
    float vig = smoothstep(0.32, 1.08, length(uv - 0.5));
    col *= 1.0 - 0.34 * vig;
    float n = fract(sin(dot(gl_FragCoord.xy, vec2(12.9898, 78.233))) * 43758.5453);
    col += (n - 0.5) * (1.2 / 255.0);
    fragColor = vec4(max(col, vec3(0.0)), 1.0);
}
"""
    }
}
