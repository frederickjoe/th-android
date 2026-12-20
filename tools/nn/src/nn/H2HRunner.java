package nn;

import com.hfq.holdem.engine.Action;
import com.hfq.holdem.engine.Difficulty;
import com.hfq.holdem.engine.GameEngine;
import com.hfq.holdem.engine.OpponentModel;
import com.hfq.holdem.engine.Phase;
import com.hfq.holdem.engine.PlayerState;
import com.hfq.holdem.engine.RoomConfig;

import java.io.File;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;

/**
 * 单挑（heads-up）评估：GTO 机器人 vs {NN 冠军 / HARD / NORMAL / 另一个 GTO}。
 *
 * <p>2 人桌，100BB（默认 2000 筹码，盲注 10/20），座位按种子轮换，破产补码但
 * 净输赢用补码前筹码。统计 GTO 的 bb/100 与 95% 置信区间。
 *
 * <p>用法：
 * <pre>
 *   java -cp ... nn.H2HRunner nn:app/src/main/assets/nn/ppo_v5.mlp 64 200 8 2000
 *   java -cp ... nn.H2HRunner HARD 64 200 8 2000
 *   java -cp ... nn.H2HRunner GTO  64 200 8 2000
 * </pre>
 */
public final class H2HRunner {
    public static final int BB = 20;
    private static final long BASE_SEED = 20261216L;

    private H2HRunner() {}

    /** 单挑对手的统一接口。 */
    private interface Policy {
        void onHandStarted(GameEngine e);
        void observeAction(GameEngine e, int seat, Action a);
        Action decide(GameEngine e, int seat);
    }

    private static final class GtoPolicy implements Policy {
        final GtoBrain brain;
        GtoPolicy(long seed) { brain = new GtoBrain(seed); }
        public void onHandStarted(GameEngine e) { brain.onHandStarted(e); }
        public void observeAction(GameEngine e, int seat, Action a) { brain.observeAction(e, seat, a); }
        public Action decide(GameEngine e, int seat) { return brain.decide(e, seat); }
    }

    private static final class BotPolicy implements Policy {
        final com.hfq.holdem.engine.BotBrain brain;
        BotPolicy(Difficulty d, long seed) {
            brain = new com.hfq.holdem.engine.BotBrain(d, seed, true, 511);
        }
        public void onHandStarted(GameEngine e) { brain.onHandStarted(e); }
        public void observeAction(GameEngine e, int seat, Action a) { brain.observeAction(e, seat, a); }
        public Action decide(GameEngine e, int seat) { return brain.decide(e, seat); }
    }

    private static final class NnPolicy implements Policy {
        final Mlp net;
        final OpponentModel model = new OpponentModel(false);
        NnPolicy(Mlp net) { this.net = net; }
        public void onHandStarted(GameEngine e) { BcCollector.feedHandStarted(model, e); }
        public void observeAction(GameEngine e, int seat, Action a) {
            BcCollector.recordAction(model, e, seat, a);
        }
        public Action decide(GameEngine e, int seat) {
            double[] x = new double[Features.D];
            Features.extract(e, seat, model, x);
            return Actions.toEngine(e, seat, net.argmax(x));
        }
    }

    /** 跑一局：返回 {gtoBb, oppBb}。 */
    private static double[] one(int seedIdx, int hands, Policy gto, Policy opp,
                                boolean gtoOnEven, int startChips, long seedOffset) {
        long seed = BASE_SEED + seedOffset + seedIdx * 104_729L;
        RoomConfig cfg = new RoomConfig(2, startChips, 10, BB, Difficulty.HARD, "P", "😎", 500);
        GameEngine e = new GameEngine(cfg, seed);
        double gtoNet = 0, oppNet = 0;
        int gtoSeat = gtoOnEven ? 0 : 1;
        for (int h = 0; h < hands; h++) {
            int[] before = new int[2];
            for (int s = 0; s < 2; s++) before[s] = e.getPlayers().get(s).getChips();
            if (!e.startHand()) break;
            gto.onHandStarted(e);
            opp.onHandStarted(e);
            int guard = 0;
            while (e.getPhase() != Phase.HAND_OVER && guard++ < 4000) {
                if (e.getPhase() == Phase.ADVANCE) { e.advanceStreet(); continue; }
                if (e.getPhase() == Phase.BETTING) {
                    int seat = e.getToAct();
                    if (seat < 0) break;
                    Action a = seat == gtoSeat ? gto.decide(e, seat) : opp.decide(e, seat);
                    // 两边都观察全桌动作（与 AbRunner/RlRollout 口径一致）。
                    gto.observeAction(e, seat, a);
                    opp.observeAction(e, seat, a);
                    if (!e.applyAction(seat, a)) throw new IllegalStateException("illegal " + a);
                }
            }
            if (e.getPhase() != Phase.HAND_OVER) throw new IllegalStateException("hand stuck");
            for (int s = 0; s < 2; s++) {
                PlayerState p = e.getPlayers().get(s);
                int after = p.getChips();
                int delta = after - before[s];
                if (after <= 0) p.setChips(startChips);
                if (s == gtoSeat) gtoNet += delta; else oppNet += delta;
            }
        }
        return new double[]{gtoNet / BB * 100.0 / Math.max(1, hands),
                oppNet / BB * 100.0 / Math.max(1, hands)};
    }

    public static void main(String[] args) throws Exception {
        String oppArg = args.length > 0 ? args[0] : "HARD";
        int seeds = args.length > 1 ? Integer.parseInt(args[1]) : 64;
        int hands = args.length > 2 ? Integer.parseInt(args[2]) : 200;
        int threads = args.length > 3 ? Integer.parseInt(args[3])
                : Runtime.getRuntime().availableProcessors();
        int startChips = args.length > 4 ? Integer.parseInt(args[4]) : 2000;
        long seedOffset = args.length > 5 ? Long.parseLong(args[5]) : 0L;

        Mlp nn = null;
        Difficulty botDiff = null;
        boolean oppIsGto = false;
        String oppName;
        if (oppArg.startsWith("nn:")) {
            nn = Mlp.deserialize(java.nio.file.Files.readAllBytes(
                    new File(oppArg.substring(3)).toPath()));
            oppName = "NN(" + new File(oppArg.substring(3)).getName() + ")";
        } else if (oppArg.equals("GTO")) {
            oppIsGto = true;
            oppName = "GTO";
        } else {
            botDiff = Difficulty.valueOf(oppArg);
            oppName = oppArg;
        }

        double[] bb = new double[seeds];
        ExecutorService pool = Executors.newFixedThreadPool(Math.min(threads, seeds));
        List<Future<double[]>> fs = new ArrayList<>();
        for (int i = 0; i < seeds; i++) {
            final int idx = i;
            final boolean gtoOnEven = (idx & 1) == 0;
            final Mlp net = nn;
            final Difficulty diff = botDiff;
            final boolean oppGto = oppIsGto;
            fs.add(pool.submit(() -> {
                Policy gto = new GtoPolicy((BASE_SEED + seedOffset + idx * 104_729L) ^ 0x9E3779B97F4A7C15L);
                Policy opp;
                if (net != null) opp = new NnPolicy(net.copy());
                else if (oppGto) opp = new GtoPolicy((BASE_SEED + seedOffset + idx * 104_729L) ^ 0xC2B2AE3D27D4EB4FL);
                else opp = new BotPolicy(diff, (BASE_SEED + seedOffset + idx * 104_729L) ^ 0x5DEECE66DL);
                return one(idx, hands, gto, opp, gtoOnEven, startChips, seedOffset);
            }));
        }
        double sum = 0;
        try {
            for (int i = 0; i < seeds; i++) {
                bb[i] = fs.get(i).get()[0];
                sum += bb[i];
            }
        } catch (Exception ex) {
            throw new RuntimeException(ex);
        } finally {
            pool.shutdownNow();
        }
        double mean = sum / seeds;
        double var = 0;
        for (double v : bb) var += (v - mean) * (v - mean);
        double sd = seeds > 1 ? Math.sqrt(var / (seeds - 1)) : 0;
        double se = sd / Math.sqrt(seeds);
        double ci = 1.96 * se;
        double t = se > 0 ? mean / se : 0;
        System.out.printf("GTO vs %-18s %+8.1f ± %6.1f bb/100 (t=%5.2f)  seeds=%d hands=%d start=%d%n",
                oppName, mean, ci, t, seeds, hands, startChips);
        if (args.length > 6 && args[6].equals("dump")) {
            for (int i = 0; i < seeds; i++) System.out.printf("seed %d: %.1f%n", i, bb[i]);
        }
    }
}
