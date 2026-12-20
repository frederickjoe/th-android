package nn;

import com.hfq.holdem.engine.*;

import java.io.*;
import java.util.*;
import java.util.concurrent.*;

/**
 * 单挑 DAgger 采集：NN 按自己的策略打 2 人桌，在每个 NN 决策点再向共享 HARD
 * 教师查询同一局面的动作作为监督标签——修正 BC 的状态分布偏移
 * （BC 数据来自 HARD 自博弈，NN 自己的落点可能没见过）。
 *
 * <p>用法：{@code nn.BcDagger <nn.mlp> <seeds> <hands> <threads> <out.dat> [baseSeed]}
 */
public final class BcDagger {
    private BcDagger() {}

    public static BcCollector.Result collect(int seedIdx, int hands, long baseSeed, Mlp net) {
        long seed = baseSeed + seedIdx * 1_000_003L;
        RoomConfig cfg = new RoomConfig(2, 2000, 10, 20, Difficulty.HARD, "P", "😎", 500);
        GameEngine e = new GameEngine(cfg, seed);
        BotBrain teacher = new BotBrain(Difficulty.HARD, seed ^ 0x5DEECE66DL, true, 511);
        OpponentModel featsModel = new OpponentModel(false);
        int nnSeat = (seedIdx & 1) == 0 ? 0 : 1;
        List<BcCollector.Sample> samples = new ArrayList<>();
        long[] hist = new long[Actions.N];
        for (int h = 0; h < hands; h++) {
            if (!e.startHand()) break;
            teacher.onHandStarted(e);
            BcCollector.feedHandStarted(featsModel, e);
            int guard = 0;
            while (e.getPhase() != Phase.HAND_OVER && guard++ < 4000) {
                if (e.getPhase() == Phase.ADVANCE) { e.advanceStreet(); continue; }
                if (e.getPhase() == Phase.BETTING) {
                    int seat = e.getToAct();
                    if (seat < 0) break;
                    Action a;
                    if (seat == nnSeat) {
                        double[] x = new double[Features.D];
                        Features.extract(e, seat, featsModel, x);
                        Action expert = teacher.decide(e, seat);
                        int label = Actions.fromEngine(e, seat, expert);
                        samples.add(new BcCollector.Sample(x, label));
                        hist[label]++;
                        a = Actions.toEngine(e, seat, net.argmax(x));
                    } else {
                        a = teacher.decide(e, seat);
                    }
                    teacher.observeAction(e, seat, a);
                    BcCollector.recordAction(featsModel, e, seat, a);
                    if (!e.applyAction(seat, a)) throw new IllegalStateException("illegal " + a);
                }
            }
            for (PlayerState p : e.getPlayers()) if (p.getChips() <= 0) p.setChips(2000);
        }
        BcCollector.Result r = new BcCollector.Result(samples);
        System.arraycopy(hist, 0, r.hist, 0, hist.length);
        return r;
    }

    public static BcCollector.Result collectParallel(int seeds, int hands, int threads,
                                                     long baseSeed, Mlp net) {
        ExecutorService pool = Executors.newFixedThreadPool(Math.min(threads, seeds));
        List<Future<BcCollector.Result>> fs = new ArrayList<>();
        for (int i = 0; i < seeds; i++) {
            final int idx = i;
            fs.add(pool.submit(() -> collect(idx, hands, baseSeed, net.copy())));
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
        File model = new File(args.length > 0 ? args[0] : "tools/nn/build/hu_v1.mlp");
        int seeds = args.length > 1 ? Integer.parseInt(args[1]) : 32;
        int hands = args.length > 2 ? Integer.parseInt(args[2]) : 300;
        int threads = args.length > 3 ? Integer.parseInt(args[3])
                : Runtime.getRuntime().availableProcessors();
        File out = new File(args.length > 4 ? args[4] : "tools/nn/build/hu_dagger.dat");
        long baseSeed = args.length > 5 ? Long.parseLong(args[5]) : 20261220L;
        Mlp net = Mlp.deserialize(java.nio.file.Files.readAllBytes(model.toPath()));
        out.getParentFile().mkdirs();
        long t0 = System.currentTimeMillis();
        BcCollector.Result r = collectParallel(seeds, hands, threads, baseSeed, net);
        BcCollector.save(r, out);
        System.out.printf("DAgger collected: samples=%d seeds=%d hands=%d threads=%d %dms -> %s%n",
                r.samples.size(), seeds, hands, threads, System.currentTimeMillis() - t0, out);
        System.out.print("hist: ");
        for (int i = 0; i < Actions.N; i++) System.out.printf("%s=%d ", Actions.NAMES[i], r.hist[i]);
        System.out.println();
    }
}
