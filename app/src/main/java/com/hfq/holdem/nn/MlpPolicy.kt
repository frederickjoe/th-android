package com.hfq.holdem.nn

import java.io.BufferedInputStream
import java.io.ByteArrayInputStream
import java.io.DataInputStream
import java.io.InputStream
import kotlin.math.exp
import kotlin.random.Random

/**
 * 纯 Kotlin MLP 前向：inDim -> h1 -> h2 -> outDim，ReLU + softmax。
 *
 * 权重来自训练侧导出的二进制（大端，`DataInputStream` 自动处理，与设备小端无关）：
 * `int(in,h1,h2,out)` + `W1(h1*in 行主序)` + `b1(h1)` + `W2(h2*h1)` + `b2(h2)` + `W3(out*h2)` + `b3(out)`，
 * 与桌面侧 `nn.Mlp` / `torch_bridge.save_mlp` 逐字节一致。
 *
 * 前向与桌面 `nn.Mlp.forward` 同循环序，double 逐位一致；层间无激活缩放。
 * 推理一次约 2 万次乘加（微秒级），可在主线程安全调用。
 */
class MlpPolicy private constructor(
    val inDim: Int,
    val h1: Int,
    val h2: Int,
    val outDim: Int,
    private val w1: DoubleArray,
    private val b1: DoubleArray,
    private val w2: DoubleArray,
    private val b2: DoubleArray,
    private val w3: DoubleArray,
    private val b3: DoubleArray,
) {

    /** 前向：返回 outDim 个 logits。x 长度必须 >= inDim。 */
    fun forward(x: DoubleArray): DoubleArray {
        require(x.size >= inDim) { "输入维度 ${x.size} < $inDim" }
        val a1 = DoubleArray(h1)
        for (j in 0 until h1) {
            var s = b1[j]
            val base = j * inDim
            for (i in 0 until inDim) s += w1[base + i] * x[i]
            a1[j] = if (s > 0.0) s else 0.0
        }
        val a2 = DoubleArray(h2)
        for (j in 0 until h2) {
            var s = b2[j]
            val base = j * h1
            for (i in 0 until h1) s += w2[base + i] * a1[i]
            a2[j] = if (s > 0.0) s else 0.0
        }
        val z = DoubleArray(outDim)
        for (j in 0 until outDim) {
            var s = b3[j]
            val base = j * h2
            for (i in 0 until h2) s += w3[base + i] * a2[i]
            z[j] = s
        }
        return z
    }

    /** 贪心动作（与桌面 argmax 同语义）。 */
    fun argmax(x: DoubleArray): Int {
        val z = forward(x)
        var best = 0
        for (i in 1 until z.size) if (z[i] > z[best]) best = i
        return best
    }

    /** 动作概率分布（softmax，和为 1）。 */
    fun probs(x: DoubleArray): DoubleArray = softmax(forward(x))

    /** 按概率采样动作（与桌面 `nn.Mlp.sample` 同语义：u < 累积概率即返回）。 */
    fun sample(x: DoubleArray, random: Random): Int {
        val p = probs(x)
        val u = random.nextDouble()
        var acc = 0.0
        for (i in p.indices) {
            acc += p[i]
            if (u < acc) return i
        }
        return p.size - 1
    }

    companion object {

        /** 从二进制字节解析（大端）。 */
        fun fromBytes(bytes: ByteArray): MlpPolicy = fromStream(ByteArrayInputStream(bytes))

        /** 从任意流解析；assets 用 `context.assets.open("nn/ppo_v4.mlp")` 传入。 */
        fun fromStream(stream: InputStream): MlpPolicy {
            DataInputStream(BufferedInputStream(stream)).use { dis ->
                val inDim = dis.readInt()
                val h1 = dis.readInt()
                val h2 = dis.readInt()
                val outDim = dis.readInt()
                require(inDim in 1..4096 && h1 in 1..4096 && h2 in 1..4096 && outDim in 1..4096) {
                    "不合理的网络维度 $inDim/$h1/$h2/$outDim"
                }
                fun read(n: Int): DoubleArray {
                    val a = DoubleArray(n)
                    for (i in 0 until n) a[i] = dis.readDouble()
                    return a
                }
                val w1 = read(h1 * inDim)
                val b1 = read(h1)
                val w2 = read(h2 * h1)
                val b2 = read(h2)
                val w3 = read(outDim * h2)
                val b3 = read(outDim)
                return MlpPolicy(inDim, h1, h2, outDim, w1, b1, w2, b2, w3, b3)
            }
        }

        /** 数值稳定 softmax（减 max）。 */
        fun softmax(z: DoubleArray): DoubleArray {
            var max = Double.NEGATIVE_INFINITY
            for (v in z) if (v > max) max = v
            val p = DoubleArray(z.size)
            var sum = 0.0
            for (i in z.indices) {
                p[i] = exp(z[i] - max)
                sum += p[i]
            }
            for (i in p.indices) p[i] /= sum
            return p
        }
    }
}
