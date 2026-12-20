package nn;

import com.hfq.holdem.engine.*;

import java.io.*;
import java.util.*;
import java.util.concurrent.*;

/**
 * 多桌型 / 淘汰缩桌 BC 数据采集：HARD 自博弈按桌型（默认 3..9）与 lateProb 缩桌局面采样，
 * 在每个决策点记录 (153 维特征, HARD 动作桶)。破产退出不补码，直到 1 人再开下一局，
 * 覆盖端上淘汰后 dead seat 编码；用法与 {@link BcCollector} 产物一致，可直接喂 train_sft.py。
 *
 * <p>用法：
 * <pre>
 *   java -cp ... nn.MultiBcCollector &lt;out.dat&gt; &lt;seeds&gt; &lt;hands&gt; &lt;threads&gt; \
 *       &lt;lateProb&gt; &lt;tablesCsv&gt; [baseSeed]
 * </pre>
 */
public final class MultiBcCollector {
    public static final int START = 2000;
    public static final int BB = 20;
    private static final long BASE_SEED = 20261216L;
    private static final int[] DEFAULT_TABLES = {3, 4, 5, 6, 7, 8, 9};

    private MultiBcCollector() {}

    public static BcCollector.Result collect(int seedIdx, int hands, long baseSeed,
                                             double lateProb, int[] tables) {
        long seed = baseSeed + seedIdx * 1_000_003L;
        Random r = new Random(seed ^ 0xA5A5A5A5L);
        int table = tables[r.nextInt(tables.length)];
        RoomConfig cfg = new RoomConfig(table, START, 10, BB, Difficulty.HARD, "P", "😎", 500);
        GameEngine e = new GameEngine(cfg, seed);
        BotBrain brain = new BotBrain(Difficulty.HARD, seed ^ 0x5DEECE66DL, true, 511);
        OpponentModel featsModel = new OpponentModel(false);
        List<BcCollector.Sample> samples = new ArrayList<>();
        long[] hist = new long[Actions.N];
        int played = 0;
        long guardAll = 0;
        while (played < hands && guardAll++ < hands * 4L + 100) {
            int alive = 0;
            for (PlayerState p : e.getPlayers()) if (p.getChips() > 0) alive++;
            if (alive < 2) {
                boolean late = table > 2 && lateProb > 0 && r.nextDouble() < lateProb;
                int liveCount = table;
                if (late) liveCount = 2 + r.nextInt(table - 2);
                List<Integer> order = new ArrayList<>();
                for (int s = 0; s < table; s++) order.add(s);
                for (int i = table - 1; i > 0; i--) {
                    int j = r.nextInt(i + 1);
                    int tmp = order.get(i); order.set(i, order.get(j)); order.set(j, tmp);
                }
                if (liveCount == table) {
                    for (PlayerState p : e.getPlayers()) p.setChips(START);
                } else {
                    for (PlayerState p : e.getPlayers()) p.setChips(0);
                    double[] w = new double[liveCount];
                    double wsum = 0;
                    for (int i = 0; i < liveCount; i++) {
                        w[i] = 0.6 + r.nextDouble() * 1.4;
                        wsum += w[i];
                    }
                    int remaining = table * START;
                    double remainingW = wsum;
                    for (int i = 0; i < liveCount; i++) {
                        int chips;
                        if (i == liveCount - 1) chips = remaining;
                        else {
                            chips = (int) Math.round(remaining * w[i] / remainingW);
                            int maxChips = remaining - BB * (liveCount - 1 - i);
                            if (maxChips < BB) maxChips = BB;
                            chips = Math.max(BB, Math.min(maxChips, chips));
                        }
                        remaining -= chips;
                        remainingW -= w[i];
                        e.getPlayers().get(order.get(i)).setChips(chips);
                    }
                }
            }
            if (!e.startHand()) break;
            brain.onHandStarted(e);
            BcCollector.feedHandStarted(featsModel, e);
            int guard = 0;
            while (e.getPhase() != Phase.HAND_OVER && guard++ < 4000) {
                if (e.getPhase() == Phase.ADVANCE) { e.advanceStreet(); continue; }
                if (e.getPhase() == Phase.BETTING) {
                    int seat = e.getToAct();
                    if (seat < 0) break;
                    double[] x = new double[Features.D];
                    Features.extract(e, seat, featsModel, x);
                    Action hard = brain.decide(e, seat);
                    int label = Actions.fromEngine(e, seat, hard);
                    samples.add(new BcCollector.Sample(x, label));
                    hist[label]++;
                    brain.observeAction(e, seat, hard);
                    BcCollector.recordAction(featsModel, e, seat, hard);
                    if (!e.applyAction(seat, hard)) throw new IllegalStateException("illegal " + hard);
                }
            }
            played++;
        }
        BcCollector.Result res = new BcCollector.Result(samples);
        System.arraycopy(hist, 0, res.hist, 0, hist.length);
        return res;
    }

    public static BcCollector.Result collectParallel(int seeds, int hands, int threads,
                                                     double lateProb, int[] tables, long baseSeed) {
        ExecutorService pool = Executors.newFixedThreadPool(Math.min(threads, seeds));
        List<Future<BcCollector.Result>> fs = new ArrayList<>();
        for (int i = 0; i < seeds; i++) {
            final int idx = i;
            fs.add(pool.submit(() -> collect(idx, hands, baseSeed, lateProb, tables)));
        }
        List<BcCollector.Sample> all = new ArrayList<>();
        long[] hist = new long[Actions.N];
        try {
            for (Future<BcCollector.Result> f : fs) {
                BcCollector.Result r = f.get();
                all.addAll(r.samples);
                for (int i = 0; i < Actions.N; i++) hist[i] += r.hist[i];
            }
        } catch (Exception ex) {
            throw new RuntimeException(ex);
        } finally {
            pool.shutdownNow();
        }
        BcCollector.Result out = new BcCollector.Result(all);
        System.arraycopy(hist, 0, out.hist, 0, hist.length);
        return out;
    }

    public static void main(String[] args) throws Exception {
        File out = new File(args.length > 0 ? args[0] : "tools/nn/build/multi_bc.dat");
        int seeds = args.length > 1 ? Integer.parseInt(args[1]) : 64;
        int hands = args.length > 2 ? Integer.parseInt(args[2]) : 60;
        int threads = args.length > 3 ? Integer.parseInt(args[3])
                : Runtime.getRuntime().availableProcessors();
        double lateProb = args.length > 4 ? Double.parseDouble(args[4]) : 0.5;
        String tablesCsv = args.length > 5 ? args[5] : "";
        long baseSeed = args.length > 6 ? Long.parseLong(args[6]) : 20261216L;
        int[] tables;
        if (tablesCsv.isEmpty()) {
            tables = DEFAULT_TABLES;
        } else {
            String[] parts = tablesCsv.split(",");
            tables = new int[parts.length];
            for (int i = 0; i < parts.length; i++) tables[i] = Integer.parseInt(parts[i].trim());
        }
        out.getParentFile().mkdirs();
        long t0 = System.currentTimeMillis();
        BcCollector.Result r = collectParallel(seeds, hands, threads, lateProb, tables, baseSeed);
        BcCollector.save(r, out);
        System.out.printf("multi BC collected: samples=%d seeds=%d hands=%d threads=%d late=%.2f tables=%s %dms -> %s%n",
                r.samples.size(), seeds, hands, threads, lateProb, Arrays.toString(tables),
                System.currentTimeMillis() - t0, out);
        System.out.print("hist: ");
        for (int i = 0; i < Actions.N; i++) System.out.printf("%s=%d ", Actions.NAMES[i], r.hist[i]);
        System.out.println();
    }
}
