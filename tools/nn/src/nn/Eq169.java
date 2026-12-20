package nn;

import com.hfq.holdem.engine.CardUtil;
import com.hfq.holdem.engine.HandEvaluator;

import java.io.*;
import java.util.*;

/**
 * 预计算 169×169 翻前手牌类的单挑胜率矩阵，供 CFR 推/弃求解器使用。
 *
 * <p>行/列都是 {@link com.hfq.holdem.engine.PreflopRanges} 的手牌类索引
 * （0..12 对子、13..90 同花、91..168 非同花）。eq[i][j] = i 对 j 的胜率（平局算半胜）。
 *
 * <p>每个类内部按真实组合数均匀抽样，并对两张手牌做去重（同一张牌不能同时出现在两边）；
 * 公共牌从剩余 48 张里抽 5 张。样本数默认 1500，单挑胜率的抽样标准误约 1.3%。
 *
 * <p>输出：169×169 的 little-endian double（约 228KB），路径由参数指定。
 * 运行：{@code java -cp <cp> nn.Eq169 tools/nn/data/eq169.bin [samples] [threads]}
 */
public final class Eq169 {
    private static final int N = 169;

    /** 手牌类的全部具体组合，每项是 [card1, card2]。 */
    private static final int[][][] COMBOS = new int[N][][];

    static {
        for (int i = 0; i < N; i++) COMBOS[i] = buildCombos(i);
    }

    private Eq169() {}

    private static int[][] buildCombos(int index) {
        if (index < 13) {
            int rank = index + 2;
            List<int[]> out = new ArrayList<>();
            for (int s1 = 0; s1 < 4; s1++) {
                for (int s2 = s1 + 1; s2 < 4; s2++) {
                    out.add(new int[]{CardUtil.INSTANCE.card(rank, s1), CardUtil.INSTANCE.card(rank, s2)});
                }
            }
            return out.toArray(new int[0][]);
        }
        boolean suited = index < 91;
        int offset = suited ? index - 13 : index - 91;
        int acc = 0;
        for (int hi = 3; hi <= 14; hi++) {
            int count = hi - 2;
            if (offset < acc + count) {
                int lo = 2 + (offset - acc);
                List<int[]> out = new ArrayList<>();
                if (suited) {
                    for (int s = 0; s < 4; s++) {
                        out.add(new int[]{CardUtil.INSTANCE.card(hi, s), CardUtil.INSTANCE.card(lo, s)});
                    }
                } else {
                    for (int s1 = 0; s1 < 4; s1++) {
                        for (int s2 = 0; s2 < 4; s2++) {
                            if (s1 != s2) {
                                out.add(new int[]{CardUtil.INSTANCE.card(hi, s1), CardUtil.INSTANCE.card(lo, s2)});
                            }
                        }
                    }
                }
                return out.toArray(new int[0][]);
            }
            acc += count;
        }
        return new int[][]{{CardUtil.INSTANCE.card(14, 0), CardUtil.INSTANCE.card(13, 1)}};
    }

    /** 单对类别的胜率估计。 */
    static double equity(int ci, int cj, int samples, Random rnd) {
        if (ci == cj) return 0.5;
        int[][] ai = COMBOS[ci];
        int[][] aj = COMBOS[cj];
        int[] board = new int[5];
        int[] hand = new int[7];
        int deckSize = 48;
        int[] deck = new int[deckSize];
        double sum = 0;
        int valid = 0;
        for (int s = 0; s < samples; s++) {
            int[] a = ai[rnd.nextInt(ai.length)];
            int[] b = null;
            for (int t = 0; t < 12; t++) {
                int[] cand = aj[rnd.nextInt(aj.length)];
                if (cand[0] != a[0] && cand[0] != a[1] && cand[1] != a[0] && cand[1] != a[1]) {
                    b = cand;
                    break;
                }
            }
            if (b == null) continue;
            boolean[] dead = new boolean[52];
            dead[a[0]] = dead[a[1]] = dead[b[0]] = dead[b[1]] = true;
            int k = 0;
            for (int c = 0; c < 52; c++) if (!dead[c]) deck[k++] = c;
            for (int i = 0; i < 5; i++) {
                int j = i + rnd.nextInt(deckSize - i);
                int tmp = deck[i];
                deck[i] = deck[j];
                deck[j] = tmp;
                board[i] = deck[i];
            }
            hand[0] = a[0]; hand[1] = a[1];
            for (int i = 0; i < 5; i++) hand[2 + i] = board[i];
            int sa = HandEvaluator.INSTANCE.score(hand);
            hand[0] = b[0]; hand[1] = b[1];
            for (int i = 0; i < 5; i++) hand[2 + i] = board[i];
            int sb = HandEvaluator.INSTANCE.score(hand);
            if (sa > sb) sum += 1.0;
            else if (sa == sb) sum += 0.5;
            valid++;
        }
        return valid == 0 ? 0.5 : sum / valid;
    }

    public static void main(String[] args) throws Exception {
        File out = new File(args.length > 0 ? args[0] : "tools/nn/data/eq169.bin");
        int samples = args.length > 1 ? Integer.parseInt(args[1]) : 1500;
        int threads = args.length > 2 ? Integer.parseInt(args[2])
                : Runtime.getRuntime().availableProcessors();
        double[][] eq = new double[N][N];
        for (int i = 0; i < N; i++) eq[i][i] = 0.5;
        // 只算上三角，利用 eq[j][i] = 1 - eq[i][j]。
        List<int[]> pairs = new ArrayList<>();
        for (int i = 0; i < N; i++) {
            for (int j = i + 1; j < N; j++) pairs.add(new int[]{i, j});
        }
        long t0 = System.currentTimeMillis();
        java.util.concurrent.atomic.AtomicInteger done = new java.util.concurrent.atomic.AtomicInteger();
        java.util.concurrent.ExecutorService pool =
                java.util.concurrent.Executors.newFixedThreadPool(threads);
        List<java.util.concurrent.Future<?>> fs = new ArrayList<>();
        for (int[] p : pairs) {
            fs.add(pool.submit(() -> {
                // 每个任务独立随机种子，保证并行结果可复现。
                Random rnd = new Random((p[0] * 1000003L + p[1]) ^ 0x5DEECE66DL);
                double v = equity(p[0], p[1], samples, rnd);
                eq[p[0]][p[1]] = v;
                eq[p[1]][p[0]] = 1.0 - v;
                int d = done.incrementAndGet();
                if (d % 2000 == 0) {
                    System.out.printf("  %d/%d pairs (%.1fs)%n",
                            d, pairs.size(), (System.currentTimeMillis() - t0) / 1000.0);
                }
            }));
        }
        for (java.util.concurrent.Future<?> f : fs) f.get();
        pool.shutdown();
        out.getParentFile().mkdirs();
        try (DataOutputStream dos = new DataOutputStream(
                new BufferedOutputStream(new FileOutputStream(out)))) {
            for (int i = 0; i < N; i++) {
                for (int j = 0; j < N; j++) dos.writeDouble(eq[i][j]);
            }
        }
        System.out.printf("wrote %s (%d bytes, %.1fs)%n",
                out, out.length(), (System.currentTimeMillis() - t0) / 1000.0);
    }
}
