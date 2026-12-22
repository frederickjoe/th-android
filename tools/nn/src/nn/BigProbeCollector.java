package nn;

import com.hfq.holdem.engine.*;

import java.io.*;
import java.util.*;
import java.util.concurrent.*;

/**
 * 大注偷池防守样本采集（ppo_v9 大注防守门控适配器训练用）：
 * 0 号座位模拟偷池者（翻后前面全过牌时按 0.75~1.75 倍池下注；面对下注弃牌），
 * 其余座位用 NN 基线策略行动；在对手面对该下注、且特征
 * {@link Features#probeDefenseGate} 激活的决策点，记录 491 维特征与
 * 规则教师 BotBrain(HARD) 的动作标签，供「rl+启发式」门控适配器学习大注防守策略。
 *
 * <p>用法：nn.BigProbeCollector &lt;out.dat&gt; &lt;seeds&gt; &lt;hands&gt; &lt;threads&gt; &lt;seedOffset&gt; &lt;nnModel&gt;
 *     [tablesCsv] [startsCsv] [looseProb]
 */
public final class BigProbeCollector {
    private static final int BB = 20;
    private static final long BASE_SEED = 20261216L;
    private static final double[] PROBE_FRACS = {0.75, 1.0, 1.25, 1.5, 1.75};

    private BigProbeCollector() {}

    public static final class Result {
        public final List<double[]> xs = new ArrayList<>();
        public final List<Integer> ys = new ArrayList<>();
        public final long[] hist = new long[Actions.N];
    }

    private static Action probeHeroAction(GameEngine e, int seat, Random r, boolean heroActive) {
        PlayerState p = e.getPlayers().get(seat);
        int toCall = Math.max(0, e.getCurrentBet() - p.getStreetBet());
        if (e.getStreet() == Street.PREFLOP) {
            if (toCall == 0) return Action.Check.INSTANCE;
            return heroActive ? Action.Call.INSTANCE : Action.Fold.INSTANCE;
        }
        if (toCall == 0) {
            int maxTo = e.maxRaiseToFor(seat);
            if (maxTo > e.getCurrentBet()) {
                int minTo = Math.min(e.minRaiseToFor(seat), maxTo);
                double f = PROBE_FRACS[r.nextInt(PROBE_FRACS.length)];
                int raw = e.getCurrentBet() + (int) Math.round(f * e.getPot());
                int bb = e.getBigBlind();
                int target = ((raw + bb / 2) / bb) * bb;
                if (target < minTo) target = minTo;
                if (target > maxTo) target = maxTo;
                return new Action.Raise(target);
            }
            return Action.Check.INSTANCE;
        }
        return Action.Fold.INSTANCE;
    }

    public static Result one(int seedIdx, int hands, int table, int startChips,
                             Mlp net, long seedOffset, double looseProb) {
        long seed = BASE_SEED + seedOffset + seedIdx * 104_729L;
        Random r = new Random(seed ^ 0xA5A5A5A5L);
        RoomConfig cfg = new RoomConfig(table, startChips, 10, BB, Difficulty.HARD, "P", "😎", 500);
        GameEngine e = new GameEngine(cfg, seed);
        OpponentModel nnModel = new OpponentModel(false);
        int nnDim = Features.featureDimFor(net.in);
        BotBrain hard = new BotBrain(Difficulty.HARD, seed ^ 0x5DEECE66DL, true, 511);
        Result res = new Result();
        Random rr = new Random(seed ^ 0x55AA55AAL);
        int hero = 0;
        for (int h = 0; h < hands; h++) {
            boolean heroActive = looseProb >= 1.0 || rr.nextDouble() < looseProb;
            if (!e.startHand()) break;
            hard.onHandStarted(e);
            BcCollector.feedHandStarted(nnModel, e);
            boolean probeActive = false;
            boolean probeOppRaised = false;
            int guard = 0;
            while (e.getPhase() != Phase.HAND_OVER && guard++ < 5000) {
                if (e.getPhase() == Phase.ADVANCE) {
                    probeActive = false;
                    probeOppRaised = false;
                    e.advanceStreet();
                    continue;
                }
                if (e.getPhase() != Phase.BETTING) break;
                int seat = e.getToAct();
                if (seat < 0) break;
                if (probeActive && seat == hero) probeActive = false;
                Action a;
                if (seat == hero) {
                    a = probeHeroAction(e, seat, r, heroActive);
                    if (a instanceof Action.Raise && e.getStreet() != Street.PREFLOP && e.getCurrentBet() == 0) {
                        probeActive = true;
                        probeOppRaised = false;
                    }
                } else {
                    if (probeActive && !probeOppRaised && e.getCurrentBet() > 0) {
                        double[] x = new double[Features.GATED_V3_D];
                        Features.extract(e, seat, nnModel, x);
                        if (x[Features.GATED_V2_D] > 0.5) {
                            int label = Actions.fromEngine(e, seat, hard.decide(e, seat));
                            res.xs.add(x);
                            res.ys.add(label);
                            res.hist[label]++;
                        }
                    }
                    double[] x = new double[nnDim];
                    Features.extract(e, seat, nnModel, x);
                    a = Actions.toEngine(e, seat, net.argmax(x));
                    if (probeActive && a instanceof Action.Raise) probeOppRaised = true;
                }
                hard.observeAction(e, seat, a);
                BcCollector.recordAction(nnModel, e, seat, a);
                if (!e.applyAction(seat, a)) throw new IllegalStateException("illegal " + a);
            }
            if (e.getPhase() != Phase.HAND_OVER) throw new IllegalStateException("hand stuck");
            for (int s = 0; s < table; s++) {
                PlayerState p = e.getPlayers().get(s);
                if (p.getChips() <= 0) p.setChips(startChips);
            }
        }
        return res;
    }

    public static void save(Result r, File out) throws IOException {
        try (DataOutputStream dos = new DataOutputStream(new BufferedOutputStream(new FileOutputStream(out)))) {
            dos.writeInt(r.xs.size());
            for (int i = 0; i < r.xs.size(); i++) {
                dos.writeInt(r.ys.get(i));
                for (double v : r.xs.get(i)) dos.writeDouble(v);
            }
        }
    }

    public static void main(String[] args) throws Exception {
        File out = new File(args[0]);
        int seeds = Integer.parseInt(args[1]);
        int hands = Integer.parseInt(args[2]);
        int threads = Integer.parseInt(args[3]);
        long offset = Long.parseLong(args[4]);
        Mlp net = Mlp.deserialize(java.nio.file.Files.readAllBytes(new File(args[5]).toPath()));
        String tablesCsv = args.length > 6 ? args[6] : "2,3,4,5,6,7,8,9";
        String startsCsv = args.length > 7 ? args[7] : "1000,2000,3000,5000";
        double looseProb = args.length > 8 ? Double.parseDouble(args[8]) : 1.0;
        int[] tables = Arrays.stream(tablesCsv.split(",")).mapToInt(x -> Integer.parseInt(x.trim())).toArray();
        int[] starts = Arrays.stream(startsCsv.split(",")).mapToInt(x -> Integer.parseInt(x.trim())).toArray();
        ExecutorService pool = Executors.newFixedThreadPool(Math.min(threads, seeds));
        List<Future<Result>> fs = new ArrayList<>();
        for (int i = 0; i < seeds; i++) {
            final int idx = i;
            fs.add(pool.submit(() -> {
                long seed = BASE_SEED + offset + idx * 104_729L;
                Random pick = new Random(seed ^ 0x9E3779B97F4A7C15L);
                int table = tables[pick.nextInt(tables.length)];
                int start = starts[pick.nextInt(starts.length)];
                return one(idx, hands, table, start, net.copy(), offset, looseProb);
            }));
        }
        Result total = new Result();
        try {
            for (Future<Result> f : fs) {
                Result r = f.get();
                total.xs.addAll(r.xs);
                total.ys.addAll(r.ys);
                for (int i = 0; i < Actions.N; i++) total.hist[i] += r.hist[i];
            }
        } finally { pool.shutdownNow(); }
        out.getParentFile().mkdirs();
        save(total, out);
        System.out.printf("big probe collected: samples=%d seeds=%d hands=%d threads=%d -> %s%n",
                total.xs.size(), seeds, hands, threads, out);
        System.out.print("hist: ");
        for (int i = 0; i < Actions.N; i++) if (total.hist[i] > 0) System.out.printf("%s=%d ", Actions.NAMES[i], total.hist[i]);
        System.out.println();
    }
}
