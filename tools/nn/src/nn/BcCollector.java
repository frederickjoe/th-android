package nn;

import com.hfq.holdem.engine.Action;
import com.hfq.holdem.engine.BotBrain;
import com.hfq.holdem.engine.Difficulty;
import com.hfq.holdem.engine.GameEngine;
import com.hfq.holdem.engine.OpponentModel;
import com.hfq.holdem.engine.Phase;
import com.hfq.holdem.engine.PlayerState;
import com.hfq.holdem.engine.RoomConfig;

import java.io.*;
import java.util.*;
import java.util.concurrent.*;

/**
 * BC 数据采集：让 HARD BotBrain 自博弈，在每个决策点记录 (state, hard action)。
 * 多核并行，每个 seed 一组独立引擎/brain，结果按 seed 归位保证确定性。
 */
public final class BcCollector {
    public static final class Sample {
        public final double[] x;
        public final int y;
        public Sample(double[] x, int y) { this.x = x; this.y = y; }
    }

    public static final class Result {
        public final List<Sample> samples;
        public final long[] hist = new long[Actions.N];
        public Result(List<Sample> s) { this.samples = s; }
    }

    /** 跑一组种子，每个 seed 打 hands 手，收集所有决策样本。 */
    public static Result collect(int seedIdx, int hands, long baseSeed) {
        return collect(seedIdx, hands, baseSeed, 6);
    }

    /** 指定桌人数（2=单挑，6=常规）的 BC 采集。 */
    public static Result collect(int seedIdx, int hands, long baseSeed, int players) {
        long seed = baseSeed + seedIdx * 1_000_003L;
        RoomConfig cfg = new RoomConfig(players, 2000, 10, 20, Difficulty.HARD, "P", "😎", 500);
        GameEngine e = new GameEngine(cfg, seed);
        BotBrain brain = new BotBrain(Difficulty.HARD, seed ^ 0x5DEECE66DL, true, 511);
        // 特征视角的对手建模：按全桌动作流喂（与 NN 部署时自建 model 完全同构）。
        OpponentModel featsModel = new OpponentModel(false);
        List<Sample> samples = new ArrayList<>();
        long[] hist = new long[Actions.N];
        for (int h = 0; h < hands; h++) {
            if (!e.startHand()) break;
            brain.onHandStarted(e);
            feedHandStarted(featsModel, e);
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
                    samples.add(new Sample(x, label));
                    hist[label]++;
                    brain.observeAction(e, seat, hard);
                    recordAction(featsModel, e, seat, hard);
                    if (!e.applyAction(seat, hard)) throw new IllegalStateException("illegal HARD action " + hard);
                }
            }
            // 单挑：一方破产后重新补码，保证每个种子确实打满 hands 手（6 人桌保持旧口径不变）。
            if (players == 2) {
                for (PlayerState p : e.getPlayers()) if (p.getChips() <= 0) p.setChips(2000);
            }
        }
        Result r = new Result(samples);
        System.arraycopy(hist, 0, r.hist, 0, hist.length);
        return r;
    }

    /** 每手开始：把有筹码的座位计入手数统计（与 BotBrain.onHandStarted 相同口径）。 */
    public static void feedHandStarted(OpponentModel model, GameEngine e) {
        List<Integer> seats = new ArrayList<>();
        for (PlayerState p : e.getPlayers()) if (p.getChips() > 0) seats.add(p.getSeat());
        model.onHandStarted(seats);
    }

    /** 动作执行前调用：记录行为统计（与 BotBrain.observeAction 相同口径）。 */
    public static void recordAction(OpponentModel model, GameEngine e, int seat, Action action) {
        PlayerState p = e.getPlayers().get(seat);
        int toCall = Math.max(0, e.getCurrentBet() - p.getStreetBet());
        int maxTo = p.getStreetBet() + p.getChips();
        boolean allIn;
        if (action instanceof Action.Raise) {
            allIn = ((Action.Raise) action).getTo() >= maxTo;
        } else if (action == Action.Call.INSTANCE) {
            allIn = toCall >= p.getChips();
        } else {
            allIn = false;
        }
        model.record(seat, e.getStreet(), action, toCall > 0, allIn);
    }

    /** 并行采集，返回合并后的样本与全局动作直方图。 */
    public static Result collectParallel(int seeds, int hands, int threads, long baseSeed) {
        return collectParallel(seeds, hands, threads, baseSeed, 6);
    }

    /** 并行采集（指定桌人数）。 */
    public static Result collectParallel(int seeds, int hands, int threads, long baseSeed, int players) {
        ExecutorService pool = Executors.newFixedThreadPool(Math.min(threads, seeds));
        List<Future<Result>> fs = new ArrayList<>();
        for (int i = 0; i < seeds; i++) {
            final int idx = i;
            final int np = players;
            fs.add(pool.submit(() -> collect(idx, hands, baseSeed, np)));
        }
        List<Sample> all = new ArrayList<>();
        long[] hist = new long[Actions.N];
        try {
            for (Future<Result> f : fs) {
                Result r = f.get();
                all.addAll(r.samples);
                for (int i = 0; i < Actions.N; i++) hist[i] += r.hist[i];
            }
        } catch (Exception ex) { throw new RuntimeException(ex); }
        finally { pool.shutdownNow(); }
        Result out = new Result(all);
        System.arraycopy(hist, 0, out.hist, 0, hist.length);
        return out;
    }

    /** 写入二进制：int(count) + [int(y) + D*double(x)]*count */
    public static void save(Result r, File f) throws IOException {
        try (DataOutputStream dos = new DataOutputStream(new BufferedOutputStream(new FileOutputStream(f)))) {
            dos.writeInt(r.samples.size());
            for (Sample s : r.samples) {
                dos.writeInt(s.y);
                for (double v : s.x) dos.writeDouble(v);
            }
        }
    }

    public static List<Sample> load(File f) throws IOException {
        List<Sample> list = new ArrayList<>();
        try (DataInputStream dis = new DataInputStream(new BufferedInputStream(new FileInputStream(f)))) {
            int n = dis.readInt();
            for (int i = 0; i < n; i++) {
                int y = dis.readInt();
                double[] x = new double[Features.D];
                for (int j = 0; j < x.length; j++) x[j] = dis.readDouble();
                list.add(new Sample(x, y));
            }
        }
        return list;
    }

    public static void main(String[] args) throws Exception {
        int seeds = args.length > 0 ? Integer.parseInt(args[0]) : 8;
        int hands = args.length > 1 ? Integer.parseInt(args[1]) : 40;
        int threads = args.length > 2 ? Integer.parseInt(args[2]) : Runtime.getRuntime().availableProcessors();
        File out = new File(args.length > 3 ? args[3] : "tools/nn/build/bc.dat");
        int players = args.length > 4 ? Integer.parseInt(args[4]) : 6;
        long baseSeed = args.length > 5 ? Long.parseLong(args[5]) : 20261216L;
        out.getParentFile().mkdirs();
        long t0 = System.currentTimeMillis();
        Result r = collectParallel(seeds, hands, threads, baseSeed, players);
        save(r, out);
        System.out.printf("BC collected: samples=%d seeds=%d hands=%d threads=%d players=%d %dms%n",
                r.samples.size(), seeds, hands, threads, players, System.currentTimeMillis() - t0);
        System.out.print("hist: ");
        for (int i = 0; i < Actions.N; i++) System.out.printf("%s=%d ", Actions.NAMES[i], r.hist[i]);
        System.out.println();
    }
}
