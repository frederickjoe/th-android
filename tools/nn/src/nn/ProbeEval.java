package nn;

import com.hfq.holdem.engine.*;

import java.io.File;
import java.util.*;
import java.util.concurrent.*;

/**
 * 「全桌过牌后小额下注偷池」专项评估：
 * 0 号座位是探针玩家（翻前不弃牌；翻后若前面所有人过牌且轮到自己，则最小加注偷池；
 * 面对下注一律弃牌），其余座位用指定策略（NN 模型或规则 BotBrain）。
 * 统计探针下注后对手的 fold / call / raise 次数，以及「全部弃牌直接拿池」比例。
 *
 * <p>用法：nn.ProbeEval &lt;model|HARD|NORMAL|EASY&gt; &lt;table&gt; &lt;seeds&gt; &lt;hands&gt; &lt;threads&gt; [seedOffset]
 */
public final class ProbeEval {
    private static final int BB = 20, START = 2000;
    private static final long BASE_SEED = 20261216L;

    public static final class Stat {
        long probes, oppActions, folds, calls, raises, allFold, probesWithCallOrRaise;
        long probesNoShowdown; // 探针后所有人弃牌
        double heroNetChips;
        long[] stProbes = new long[3], stActions = new long[3], stFolds = new long[3], stCalls = new long[3], stRaises = new long[3], stAllFold = new long[3];
        public String summary(String name) {
            long faced = oppActions;
            return String.format(
                "probe-eval %-22s probes=%d oppActions=%d folds=%.1f%% calls=%.1f%% raises=%.1f%% allFold=%.1f%% heroNetBb100=%+.1f",
                name, probes, faced,
                100.0 * folds / Math.max(1, faced),
                100.0 * calls / Math.max(1, faced),
                100.0 * raises / Math.max(1, faced),
                100.0 * allFold / Math.max(1, probes),
                heroNetChips / BB * 100.0 / 1.0); // 由 main 按手数归一，这里仅占位
        }
    }

    private interface Pol {
        void onHandStarted(GameEngine e);
        void observe(GameEngine e, int seat, Action a);
        Action decide(GameEngine e, int seat);
    }

    private static final class NnPol implements Pol {
        final Mlp net;
        final OpponentModel model = new OpponentModel(false);
        final int xdim;
        NnPol(Mlp net) {
            this.net = net;
            this.xdim = Features.featureDimFor(net.in);
        }
        public void onHandStarted(GameEngine e) { BcCollector.feedHandStarted(model, e); }
        public void observe(GameEngine e, int seat, Action a) { BcCollector.recordAction(model, e, seat, a); }
        public Action decide(GameEngine e, int seat) {
            double[] x = new double[xdim];
            Features.extract(e, seat, model, x);
            return Actions.toEngine(e, seat, net.argmax(x));
        }
    }

    private static final class BotPol implements Pol {
        final BotBrain brain;
        BotPol(Difficulty d, long seed) { brain = new BotBrain(d, seed, true, 511); }
        public void onHandStarted(GameEngine e) { brain.onHandStarted(e); }
        public void observe(GameEngine e, int seat, Action a) { brain.observeAction(e, seat, a); }
        public Action decide(GameEngine e, int seat) { return brain.decide(e, seat); }
    }

    private static int streetIdx(Street st) {
        return st == Street.FLOP ? 0 : (st == Street.TURN ? 1 : 2);
    }

    private static Action heroAction(GameEngine e, int seat, double betFrac, boolean heroActive) {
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
                int target = minTo;
                if (betFrac > 0) {
                    int bb = e.getBigBlind();
                    int raw = e.getCurrentBet() + (int) Math.round(betFrac * (e.getPot() + toCall));
                    target = ((raw + bb / 2) / bb) * bb;
                    if (target < minTo) target = minTo;
                    if (target > maxTo) target = maxTo;
                }
                return new Action.Raise(target);
            }
            return Action.Check.INSTANCE;
        }
        return Action.Fold.INSTANCE;
    }

    public static Stat one(int seedIdx, int hands, int table, Pol opp, long seedOffset, double betFrac, double looseProb) {
        long seed = BASE_SEED + seedOffset + seedIdx * 104_729L;
        RoomConfig cfg = new RoomConfig(table, START, 10, BB, Difficulty.HARD, "P", "😎", 500);
        GameEngine e = new GameEngine(cfg, seed);
        Random rr = new Random(seed ^ 0x55AA55AAL);
        Stat st = new Stat();
        int hero = 0;
        for (int h = 0; h < hands; h++) {
            boolean heroActive = looseProb >= 1.0 || rr.nextDouble() < looseProb;
            int[] before = new int[table];
            for (int s = 0; s < table; s++) before[s] = e.getPlayers().get(s).getChips();
            if (!e.startHand()) break;
            opp.onHandStarted(e);
            boolean probeActive = false;
            boolean probeAnyFaced = false;
            boolean probeCalledOrRaised = false;
            int probeSt = 0;
            int guard = 0;
            while (e.getPhase() != Phase.HAND_OVER && guard++ < 5000) {
                if (e.getPhase() == Phase.ADVANCE) {
                    if (probeActive) {
                        if (!probeCalledOrRaised && probeAnyFaced) { st.allFold++; st.stAllFold[probeSt]++; }
                        probeActive = false;
                    }
                    e.advanceStreet();
                    continue;
                }
                if (e.getPhase() != Phase.BETTING) break;
                int seat = e.getToAct();
                if (seat < 0) break;
                if (probeActive && seat == hero) {
                    // 行动回到探针玩家：说明前面有人跟注（未加注/无全下结束）
                    if (!probeCalledOrRaised && probeAnyFaced) { st.allFold++; st.stAllFold[probeSt]++; }
                    probeActive = false;
                }
                Action a;
                if (seat == hero) {
                    if (probeActive) {
                        if (!probeCalledOrRaised && probeAnyFaced) { st.allFold++; st.stAllFold[probeSt]++; }
                        probeActive = false;
                    }
                    a = heroAction(e, seat, betFrac, heroActive);
                    if (a instanceof Action.Raise && e.getStreet() != Street.PREFLOP && e.getCurrentBet() == 0) {
                        st.probes++;
                        probeSt = streetIdx(e.getStreet());
                        st.stProbes[probeSt]++;
                        probeActive = true;
                        probeAnyFaced = false;
                        probeCalledOrRaised = false;
                    }
                } else {
                    a = opp.decide(e, seat);
                    if (probeActive) {
                        probeAnyFaced = true;
                        st.oppActions++;
                        st.stActions[probeSt]++;
                        if (a == Action.Fold.INSTANCE) { st.folds++; st.stFolds[probeSt]++; }
                        else if (a instanceof Action.Raise) { st.raises++; st.stRaises[probeSt]++; probeCalledOrRaised = true; }
                        else { st.calls++; st.stCalls[probeSt]++; probeCalledOrRaised = true; }
                    }
                }
                opp.observe(e, seat, a);
                if (!e.applyAction(seat, a)) throw new IllegalStateException("illegal " + a);
            }
            if (probeActive) {
                if (!probeCalledOrRaised && probeAnyFaced) { st.allFold++; st.stAllFold[probeSt]++; }
                probeActive = false;
            }
            if (e.getPhase() != Phase.HAND_OVER) throw new IllegalStateException("hand stuck");
            st.heroNetChips += e.getPlayers().get(hero).getChips() - before[hero];
            // 保持满桌继续采样：破产座位补码
            for (int s = 0; s < table; s++) {
                PlayerState p = e.getPlayers().get(s);
                if (p.getChips() <= 0) p.setChips(START);
            }
        }
        return st;
    }

    public static void main(String[] args) throws Exception {
        String arg = args[0];
        int table = Integer.parseInt(args[1]);
        int seeds = Integer.parseInt(args[2]);
        int hands = Integer.parseInt(args[3]);
        int threads = Integer.parseInt(args[4]);
        long offset = args.length > 5 ? Long.parseLong(args[5]) : 0L;
        double betFrac = args.length > 6 ? Double.parseDouble(args[6]) : 0.0;
        double looseProb = args.length > 7 ? Double.parseDouble(args[7]) : 1.0;
        final Mlp net = arg.equals("HARD") || arg.equals("NORMAL") || arg.equals("EASY")
                ? null : Mlp.deserialize(java.nio.file.Files.readAllBytes(new File(arg).toPath()));
        ExecutorService pool = Executors.newFixedThreadPool(Math.min(threads, seeds));
        List<Future<Stat>> fs = new ArrayList<>();
        for (int i = 0; i < seeds; i++) {
            final int idx = i;
            fs.add(pool.submit(() -> {
                long seed = BASE_SEED + offset + idx * 104_729L;
                Pol opp = net != null ? new NnPol(net.copy())
                        : new BotPol(Difficulty.valueOf(arg), seed ^ 0x5DEECE66DL);
                return one(idx, hands, table, opp, offset, betFrac, looseProb);
            }));
        }
        Stat total = new Stat();
        try {
            for (Future<Stat> f : fs) {
                Stat s = f.get();
                total.probes += s.probes; total.oppActions += s.oppActions;
                total.folds += s.folds; total.calls += s.calls; total.raises += s.raises;
                total.allFold += s.allFold; total.heroNetChips += s.heroNetChips;
                for (int j = 0; j < 3; j++) {
                    total.stProbes[j] += s.stProbes[j]; total.stActions[j] += s.stActions[j];
                    total.stFolds[j] += s.stFolds[j]; total.stCalls[j] += s.stCalls[j];
                    total.stRaises[j] += s.stRaises[j]; total.stAllFold[j] += s.stAllFold[j];
                }
            }
        } finally { pool.shutdownNow(); }
        long totalProbes = Math.max(1, total.probes);
        long faced = Math.max(1, total.oppActions);
        String name = new File(arg).getName();
        System.out.printf(
            "probe-eval %-24s T=%d seeds=%d hands=%d probes=%d oppActions=%d folds=%.1f%% calls=%.1f%% raises=%.1f%% allFold=%.1f%% heroNetBb100=%+.1f%n",
            name, table, seeds, hands, total.probes, total.oppActions,
            100.0 * total.folds / faced, 100.0 * total.calls / faced, 100.0 * total.raises / faced,
            100.0 * total.allFold / totalProbes,
            total.heroNetChips / BB * 100.0 / (seeds * hands));
        String[] stn = {"flop", "turn", "river"};
        for (int j = 0; j < 3; j++) {
            if (total.stProbes[j] == 0) continue;
            long fa = Math.max(1, total.stActions[j]);
            System.out.printf("  %-5s probes=%d fold=%.1f%% call=%.1f%% raise=%.1f%% allFold=%.1f%%%n",
                stn[j], total.stProbes[j], 100.0 * total.stFolds[j] / fa,
                100.0 * total.stCalls[j] / fa, 100.0 * total.stRaises[j] / fa,
                100.0 * total.stAllFold[j] / total.stProbes[j]);
        }
    }
}
