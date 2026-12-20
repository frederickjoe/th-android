package nn;

import java.io.*;
import java.util.concurrent.ConcurrentHashMap;

/**
 * 单挑翻前推/弃（push/fold）纳什均衡求解器：CFR+。
 *
 * <p>博弈定义（有效筹码 S 个大盲，SB 0.5bb / BB 1bb）：
 * <pre>
 *   SB: 弃牌（-0.5）或全下（推 S）
 *     BB: 弃牌（SB +1）或跟注（双方全下，按 eq[i][j] 分池）
 * </pre>
 * 这是 NLHE 里少数可以精确求解的子博弈，也是短码单挑的 GTO 基准。
 *
 * <p>胜率矩阵来自 {@link Eq169}（{@code tools/nn/data/eq169.bin}，169×169）。
 * 每档深度按需求解并缓存；CFR+ 使用后悔值截断与线性平均策略，2000 轮足够收敛。
 *
 * <p>注意：这是「推/弃」抽象下的均衡，不是完整 NLHE 的 GTO。深码/多人池由
 * {@link GtoBrain} 用范围表 + 蒙特卡洛胜率补齐。
 */
public final class PushFoldCfr {
    /** 支持的最大有效筹码深度（bb）。超过后不再走推/弃均衡。 */
    public static final int MAX_BB = 40;
    static final int N = 169;
    private static final int ITERS = 2000;

    /** 手牌类的先验权重（组合数）。 */
    private static final double[] W = new double[N];
    private static final double SUM_W;
    /** 169×169 单挑胜率矩阵：EQ[i][j] = i 对 j 的胜率。 */
    private static final double[][] EQ = new double[N][N];

    /** depth -> {sbPush[169], bbCall[169]}。按需求解，多线程共享。 */
    private static final ConcurrentHashMap<Integer, double[][]> CACHE = new ConcurrentHashMap<>();

    static {
        double sum = 0;
        for (int i = 0; i < N; i++) {
            W[i] = comboWeight(i);
            sum += W[i];
        }
        SUM_W = sum;
        loadEquity();
    }

    private PushFoldCfr() {}

    static double comboWeight(int index) {
        if (index < 13) return 6;
        if (index < 91) return 4;
        return 12;
    }

    private static void loadEquity() {
        File f = new File("tools/nn/data/eq169.bin");
        if (!f.exists()) {
            f = new File("data/eq169.bin");
        }
        if (!f.exists()) {
            throw new IllegalStateException(
                    "缺少 " + f.getPath() + "：先运行 java nn.Eq169 tools/nn/data/eq169.bin 4000");
        }
        try (DataInputStream in = new DataInputStream(
                new BufferedInputStream(new FileInputStream(f)))) {
            for (int i = 0; i < N; i++) {
                for (int j = 0; j < N; j++) EQ[i][j] = in.readDouble();
            }
        } catch (IOException ex) {
            throw new UncheckedIOException("读取胜率矩阵失败: " + f, ex);
        }
    }

    /** SB 在 depthBb 深度用该类手牌全下的均衡频率。 */
    public static double sbPushFreq(int depthBb, int handClass) {
        int d = clampDepth(depthBb);
        return table(d)[0][handClass];
    }

    /** BB 面对全下时用该类手牌跟注的均衡频率。 */
    public static double bbCallFreq(int depthBb, int handClass) {
        int d = clampDepth(depthBb);
        return table(d)[1][handClass];
    }

    public static int clampDepth(int depthBb) {
        return Math.max(1, Math.min(MAX_BB, depthBb));
    }

    private static double[][] table(int depthBb) {
        return CACHE.computeIfAbsent(depthBb, PushFoldCfr::solve);
    }

    /** 求解一档深度，返回 {sbPush, bbCall}。 */
    private static double[][] solve(int depthBb) {
        double s = depthBb;
        double[] sbPush = new double[N];
        double[] bbCall = new double[N];
        double[] sbRegPush = new double[N];
        double[] sbRegFold = new double[N];
        double[] bbRegCall = new double[N];
        double[] bbRegFold = new double[N];
        double[] sbSum = new double[N];
        double[] bbSum = new double[N];
        double[] p = new double[N];
        double[] c = new double[N];

        for (int t = 1; t <= ITERS; t++) {
            // 当前策略（后悔匹配）。
            for (int i = 0; i < N; i++) {
                double rp = Math.max(0, sbRegPush[i]);
                double rf = Math.max(0, sbRegFold[i]);
                p[i] = rp + rf > 0 ? rp / (rp + rf) : 0.5;
            }
            for (int j = 0; j < N; j++) {
                double rc = Math.max(0, bbRegCall[j]);
                double rf = Math.max(0, bbRegFold[j]);
                c[j] = rc + rf > 0 ? rc / (rc + rf) : 0.5;
            }

            // SB 的动作价值：push 对 BB 当前跟注范围。
            double a = 0;
            for (int j = 0; j < N; j++) a += W[j] * c[j];
            for (int i = 0; i < N; i++) {
                double b = 0;
                for (int j = 0; j < N; j++) b += W[j] * c[j] * EQ[i][j];
                double pushV = (SUM_W - a + s * (2 * b - a)) / SUM_W;
                double foldV = -0.5;
                double nodeV = p[i] * pushV + (1 - p[i]) * foldV;
                sbRegPush[i] = Math.max(0, sbRegPush[i] + pushV - nodeV);
                sbRegFold[i] = Math.max(0, sbRegFold[i] + foldV - nodeV);
                sbSum[i] += p[i] * t;
            }

            // BB 的动作价值：call 对 SB 当前全下范围（用条件到达概率加权）。
            double z = 0;
            for (int i = 0; i < N; i++) z += W[i] * p[i];
            if (z > 1e-12) {
                for (int j = 0; j < N; j++) {
                    double d = 0;
                    for (int i = 0; i < N; i++) d += W[i] * p[i] * EQ[i][j];
                    double callV = s * (z - 2 * d) / z;
                    double foldV = -1.0;
                    double nodeV = c[j] * callV + (1 - c[j]) * foldV;
                    bbRegCall[j] = Math.max(0, bbRegCall[j] + callV - nodeV);
                    bbRegFold[j] = Math.max(0, bbRegFold[j] + foldV - nodeV);
                    bbSum[j] += c[j] * t;
                }
            } else {
                for (int j = 0; j < N; j++) bbSum[j] += c[j] * t;
            }
        }
        double total = (double) ITERS * (ITERS + 1) / 2;
        for (int i = 0; i < N; i++) {
            sbPush[i] = sbSum[i] / total;
            bbCall[i] = bbSum[i] / total;
        }
        return new double[][]{sbPush, bbCall};
    }

    /** 诊断：打印某档深度的推/弃范围（按手牌类顺序）。 */
    public static void main(String[] args) {
        int[] depths = args.length > 0
                ? java.util.Arrays.stream(args).mapToInt(Integer::parseInt).toArray()
                : new int[]{5, 10, 15, 20, 25, 30};
        for (int d : depths) {
            double[][] tb = table(clampDepth(d));
            int pushCount = 0, callCount = 0;
            StringBuilder push = new StringBuilder();
            StringBuilder call = new StringBuilder();
            for (int i = 0; i < N; i++) {
                if (tb[0][i] >= 0.5) {
                    pushCount++;
                    if (push.length() < 220) push.append(label(i)).append(' ');
                }
                if (tb[1][i] >= 0.5) {
                    callCount++;
                    if (call.length() < 220) call.append(label(i)).append(' ');
                }
            }
            System.out.printf("%2dbb  SB push %d/169 (%.0f%%)  BB call %d/169 (%.0f%%)%n",
                    d, pushCount, pushCount * 100.0 / N, callCount, callCount * 100.0 / N);
            System.out.println("  push: " + push);
            System.out.println("  call: " + call);
        }
    }

    private static String label(int index) {
        return com.hfq.holdem.engine.PreflopRanges.INSTANCE.labelOf(index);
    }
}
