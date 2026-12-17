package nn;

import java.util.Arrays;
import java.util.Random;

/**
 * 纯 Java 全连接网络：D -> H1 -> H2 -> N，ReLU + softmax，Adam 优化。
 * 无第三方依赖，权重可直接导出给 Kotlin 端上复刻。
 *
 * <p>前向：h1 =relu(W1 x + b1); h2 =relu(W2 h1 + b2); logits = W3 h2 + b3。
 */
public final class Mlp {
    public final int in, h1, h2, out;
    public final double[] W1, b1, W2, b2, W3, b3;
    // Adam 状态
    private final double[] mW1, vW1, mb1, vb1, mW2, vW2, mb2, vb2, mW3, vW3, mb3, vb3;
    private int t = 0;

    public Mlp(int in, int h1, int h2, int out, long seed) {
        this.in = in; this.h1 = h1; this.h2 = h2; this.out = out;
        W1 = new double[in * h1]; b1 = new double[h1];
        W2 = new double[h1 * h2]; b2 = new double[h2];
        W3 = new double[h2 * out]; b3 = new double[out];
        mW1 = new double[W1.length]; vW1 = new double[W1.length];
        mb1 = new double[b1.length]; vb1 = new double[b1.length];
        mW2 = new double[W2.length]; vW2 = new double[W2.length];
        mb2 = new double[b2.length]; vb2 = new double[b2.length];
        mW3 = new double[W3.length]; vW3 = new double[W3.length];
        mb3 = new double[b3.length]; vb3 = new double[b3.length];
        Random r = new Random(seed);
        he(W1, in, r); he(W2, h1, r); he(W3, h2, r);
    }

    private static void he(double[] w, int fanIn, Random r) {
        double s = Math.sqrt(2.0 / fanIn);
        for (int i = 0; i < w.length; i++) w[i] = r.nextGaussian() * s;
    }

    /** 前向，返回 logits（长度 out）。x 长度必须 >= in。 */
    public double[] forward(double[] x) {
        double[] a1 = new double[h1], a2 = new double[h2], z = new double[out];
        for (int j = 0; j < h1; j++) {
            double s = b1[j];
            int base = j * in;
            for (int i = 0; i < in; i++) s += W1[base + i] * x[i];
            a1[j] = Math.max(0.0, s);
        }
        for (int j = 0; j < h2; j++) {
            double s = b2[j];
            int base = j * h1;
            for (int i = 0; i < h1; i++) s += W2[base + i] * a1[i];
            a2[j] = Math.max(0.0, s);
        }
        for (int j = 0; j < out; j++) {
            double s = b3[j];
            int base = j * h2;
            for (int i = 0; i < h2; i++) s += W3[base + i] * a2[i];
            z[j] = s;
        }
        return z;
    }

    public static double[] softmax(double[] z) {
        double max = Double.NEGATIVE_INFINITY;
        for (double v : z) max = Math.max(max, v);
        double[] p = new double[z.length];
        double sum = 0.0;
        for (int i = 0; i < z.length; i++) { p[i] = Math.exp(z[i] - max); sum += p[i]; }
        for (int i = 0; i < z.length; i++) p[i] /= sum;
        return p;
    }

    public int argmax(double[] x) {
        double[] z = forward(x);
        int best = 0;
        for (int i = 1; i < z.length; i++) if (z[i] > z[best]) best = i;
        return best;
    }

    /** 单样本反向 + Adam 更新。y 为 one-hot 目标（BC），adv 为优势（RL，可为负）。 */
    public void trainOne(double[] x, int y, double adv, double lr, double l2) {
        t++;
        double[] a1 = new double[h1], a2 = new double[h2];
        for (int j = 0; j < h1; j++) {
            double s = b1[j]; int base = j * in;
            for (int i = 0; i < in; i++) s += W1[base + i] * x[i];
            a1[j] = Math.max(0.0, s);
        }
        for (int j = 0; j < h2; j++) {
            double s = b2[j]; int base = j * h1;
            for (int i = 0; i < h1; i++) s += W2[base + i] * a1[i];
            a2[j] = Math.max(0.0, s);
        }
        double[] z = new double[out];
        for (int j = 0; j < out; j++) {
            double s = b3[j]; int base = j * h2;
            for (int i = 0; i < h2; i++) s += W3[base + i] * a2[i];
            z[j] = s;
        }
        double[] p = softmax(z);
        // dlogits = (p - onehot(y)) * adv
        double[] dz = new double[out];
        for (int j = 0; j < out; j++) dz[j] = (p[j] - (j == y ? 1.0 : 0.0)) * adv;

        double[] dW3 = new double[W3.length], db3 = new double[b3.length];
        double[] da2 = new double[h2];
        for (int j = 0; j < out; j++) {
            db3[j] = dz[j];
            int base = j * h2;
            for (int i = 0; i < h2; i++) {
                dW3[base + i] = dz[j] * a2[i];
                da2[i] += dz[j] * W3[base + i];
            }
        }
        double[] dW2 = new double[W2.length], db2 = new double[b2.length];
        double[] da1 = new double[h1];
        for (int j = 0; j < h2; j++) {
            double d = da2[j] * (a2[j] > 0 ? 1.0 : 0.0);
            db2[j] = d;
            int base = j * h1;
            for (int i = 0; i < h1; i++) {
                dW2[base + i] = d * a1[i];
                da1[i] += d * W2[base + i];
            }
        }
        double[] dW1 = new double[W1.length], db1 = new double[b1.length];
        for (int j = 0; j < h1; j++) {
            double d = da1[j] * (a1[j] > 0 ? 1.0 : 0.0);
            db1[j] = d;
            int base = j * in;
            for (int i = 0; i < in; i++) dW1[base + i] = d * x[i];
        }
        // L2
        for (int i = 0; i < dW1.length; i++) dW1[i] += l2 * W1[i];
        for (int i = 0; i < dW2.length; i++) dW2[i] += l2 * W2[i];
        for (int i = 0; i < dW3.length; i++) dW3[i] += l2 * W3[i];

        adam(W1, mW1, vW1, dW1, lr);
        adam(b1, mb1, vb1, db1, lr);
        adam(W2, mW2, vW2, dW2, lr);
        adam(b2, mb2, vb2, db2, lr);
        adam(W3, mW3, vW3, dW3, lr);
        adam(b3, mb3, vb3, db3, lr);
    }

    private void adam(double[] w, double[] m, double[] v, double[] g, double lr) {
        double b1t = 0.9, b2t = 0.999;
        double c1 = 1.0 - Math.pow(b1t, t), c2 = 1.0 - Math.pow(b2t, t);
        for (int i = 0; i < w.length; i++) {
            m[i] = b1t * m[i] + (1 - b1t) * g[i];
            v[i] = b2t * v[i] + (1 - b2t) * g[i] * g[i];
            w[i] -= lr * (m[i] / c1) / (Math.sqrt(v[i] / c2) + 1e-8);
        }
    }

    /** 采样动作（按概率），用于自博弈探索。 */
    public int sample(double[] x, java.util.Random r) {
        double[] p = softmax(forward(x));
        double u = r.nextDouble();
        double acc = 0.0;
        for (int i = 0; i < p.length; i++) { acc += p[i]; if (u < acc) return i; }
        return out - 1;
    }

    /** 动作概率（BC 评估用）。 */
    public double[] probs(double[] x) { return softmax(forward(x)); }

    public Mlp copy() {
        Mlp c = new Mlp(in, h1, h2, out, 1);
        System.arraycopy(W1, 0, c.W1, 0, W1.length);
        System.arraycopy(b1, 0, c.b1, 0, b1.length);
        System.arraycopy(W2, 0, c.W2, 0, W2.length);
        System.arraycopy(b2, 0, c.b2, 0, b2.length);
        System.arraycopy(W3, 0, c.W3, 0, W3.length);
        System.arraycopy(b3, 0, c.b3, 0, b3.length);
        return c;
    }

    /** 导出权重为二进制：int(in,h1,h2,out) + 全部 double，小端。 */
    public byte[] serialize() {
        java.io.ByteArrayOutputStream bos = new java.io.ByteArrayOutputStream();
        java.io.DataOutputStream dos = new java.io.DataOutputStream(bos);
        try {
            dos.writeInt(in); dos.writeInt(h1); dos.writeInt(h2); dos.writeInt(out);
            write(dos, W1); write(dos, b1); write(dos, W2); write(dos, b2);
            write(dos, W3); write(dos, b3);
            dos.flush();
        } catch (java.io.IOException e) { throw new RuntimeException(e); }
        return bos.toByteArray();
    }

    private static void write(java.io.DataOutputStream dos, double[] a) throws java.io.IOException {
        for (double v : a) dos.writeDouble(v);
    }

    public static Mlp deserialize(byte[] bytes) {
        java.io.DataInputStream dis = new java.io.DataInputStream(new java.io.ByteArrayInputStream(bytes));
        try {
            int in = dis.readInt(), h1 = dis.readInt(), h2 = dis.readInt(), out = dis.readInt();
            Mlp m = new Mlp(in, h1, h2, out, 1);
            read(dis, m.W1); read(dis, m.b1); read(dis, m.W2); read(dis, m.b2);
            read(dis, m.W3); read(dis, m.b3);
            return m;
        } catch (java.io.IOException e) { throw new RuntimeException(e); }
    }

    private static void read(java.io.DataInputStream dis, double[] a) throws java.io.IOException {
        for (int i = 0; i < a.length; i++) a[i] = dis.readDouble();
    }
}
