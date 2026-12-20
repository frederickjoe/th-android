package nn;

import com.hfq.holdem.engine.Action;
import com.hfq.holdem.engine.BotBrain;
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
 * 6 人桌（3v3）评估：把 GTO 放上桌，测它在多人池的强度和它对 NN 的影响。
 *
 * <p>模式（args[0]）：
 * <ul>
 *   <li>{@code GTO_VS_HARD}：3 GTO vs 3 HARD，报告 GTO bb/100；</li>
 *   <li>{@code GTO_VS_NORMAL}：3 GTO vs 3 NORMAL；</li>
 *   <li>{@code GTO_VS_EASY}：3 GTO vs 3 EASY；</li>
 *   <li>{@code GTO_VS_GTO}：3 GTO vs 3 GTO，自洽性检查；</li>
 *   <li>{@code NN_VS_GTO <model>}：3 NN vs 3 GTO，报告 NN bb/100；</li>
 *   <li>{@code NN_VS_HARD <model>}：3 NN vs 3 HARD，报告 NN bb/100（与 AbRunner 同口径）。</li>
 * </ul>
 * 其余参数：seeds hands threads [seedOffset] [dump]。
 */
public final class GtoTableRunner {
    public static final int BB = 20, START = 2000, TABLE = 6;
    private static final long BASE_SEED = 20261216L;

    private GtoTableRunner() {}

    private interface Policy {
        void onHandStarted(GameEngine e);
        void observeAction(GameEngine e, int seat, Action a);
        Action decide(GameEngine e, int seat);
    }

    private static final class GtoPolicy implements Policy {
        final GtoBrain b;
        GtoPolicy(long seed) { b = new GtoBrain(seed); }
        public void onHandStarted(GameEngine e) { b.onHandStarted(e); }
        public void observeAction(GameEngine e, int seat, Action a) { b.observeAction(e, seat, a); }
        public Action decide(GameEngine e, int seat) { return b.decide(e, seat); }
    }

    private static final class BotPolicy implements Policy {
        final BotBrain b;
        BotPolicy(Difficulty d, long seed) { b = new BotBrain(d, seed, true, 511); }
        public void onHandStarted(GameEngine e) { b.onHandStarted(e); }
        public void observeAction(GameEngine e, int seat, Action a) { b.observeAction(e, seat, a); }
        public Action decide(GameEngine e, int seat) { return b.decide(e, seat); }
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

    private static double one(int seedIdx, int hands, Policy hero, Policy opp,
                              boolean heroOnEven, long seedOffset) {
        long seed = BASE_SEED + seedOffset + seedIdx * 104_729L;
        RoomConfig cfg = new RoomConfig(TABLE, START, 10, BB, Difficulty.HARD, "P", "😎", 500);
        GameEngine e = new GameEngine(cfg, seed);
        boolean[] isHero = new boolean[TABLE];
        for (int s = 0; s < TABLE; s++) isHero[s] = ((s & 1) == 0) == heroOnEven;
        double heroNet = 0;
        for (int h = 0; h < hands; h++) {
            int[] before = new int[TABLE];
            for (int s = 0; s < TABLE; s++) before[s] = e.getPlayers().get(s).getChips();
            if (!e.startHand()) break;
            hero.onHandStarted(e);
            opp.onHandStarted(e);
            int guard = 0;
            while (e.getPhase() != Phase.HAND_OVER && guard++ < 4000) {
                if (e.getPhase() == Phase.ADVANCE) { e.advanceStreet(); continue; }
                if (e.getPhase() == Phase.BETTING) {
                    int seat = e.getToAct();
                    if (seat < 0) break;
                    Action a = isHero[seat] ? hero.decide(e, seat) : opp.decide(e, seat);
                    hero.observeAction(e, seat, a);
                    opp.observeAction(e, seat, a);
                    if (!e.applyAction(seat, a)) throw new IllegalStateException("illegal " + a);
                }
            }
            if (e.getPhase() != Phase.HAND_OVER) throw new IllegalStateException("hand stuck");
            for (int s = 0; s < TABLE; s++) {
                PlayerState p = e.getPlayers().get(s);
                int after = p.getChips();
                int delta = after - before[s];
                if (after <= 0) p.setChips(START);
                if (isHero[s]) heroNet += delta;
            }
        }
        // 英雄方占 3 席；每席 bb/100 = (团队净筹码 / 3) / BB * 100 / hands。
        return heroNet / 3.0 / BB * 100.0 / Math.max(1, hands);
    }

    public static void main(String[] args) throws Exception {
        String mode = args.length > 0 ? args[0] : "GTO_VS_HARD";
        boolean heroIsNn = mode.startsWith("NN_");
        boolean needModel = mode.equals("NN_VS_GTO") || mode.equals("NN_VS_HARD");
        int base = needModel ? 2 : 1;
        Mlp net = null;
        if (needModel) {
            net = Mlp.deserialize(java.nio.file.Files.readAllBytes(
                    new File(args[1]).toPath()));
        }
        int seeds = args.length > base ? Integer.parseInt(args[base]) : 24;
        int hands = args.length > base + 1 ? Integer.parseInt(args[base + 1]) : 200;
        int threads = args.length > base + 2 ? Integer.parseInt(args[base + 2])
                : Runtime.getRuntime().availableProcessors();
        long offset = args.length > base + 3 ? Long.parseLong(args[base + 3]) : 0L;

        boolean oppIsGto = mode.equals("NN_VS_GTO") || mode.equals("GTO_VS_GTO");
        boolean oppIsNormal = mode.contains("NORMAL");
        boolean oppIsEasy = mode.contains("EASY");
        String heroName = heroIsNn ? "NN" : "GTO";
        String oppName = oppIsGto ? "GTO" : (oppIsEasy ? "EASY" : (oppIsNormal ? "NORMAL" : "HARD"));

        double[] bb = new double[seeds];
        ExecutorService pool = Executors.newFixedThreadPool(Math.min(threads, seeds));
        List<Future<Double>> fs = new ArrayList<>();
        for (int i = 0; i < seeds; i++) {
            final int idx = i;
            final boolean even = (idx & 1) == 0;
            final Mlp model = net;
            fs.add(pool.submit(() -> {
                long s = BASE_SEED + offset + idx * 104_729L;
                Policy hero = heroIsNn ? new NnPolicy(model.copy())
                        : new GtoPolicy(s ^ 0x9E3779B97F4A7C15L);
                Policy opp;
                if (oppIsGto) opp = new GtoPolicy(s ^ 0xC2B2AE3D27D4EB4FL);
                else opp = new BotPolicy(oppIsEasy ? Difficulty.EASY : (oppIsNormal ? Difficulty.NORMAL : Difficulty.HARD), s ^ 0x5DEECE66DL);
                return one(idx, hands, hero, opp, even, offset);
            }));
        }
        double sum = 0;
        try {
            for (int i = 0; i < seeds; i++) { bb[i] = fs.get(i).get(); sum += bb[i]; }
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
        System.out.printf("%-5s vs %-6s %+8.1f ± %6.1f bb/100 (t=%5.2f)  seeds=%d hands=%d%n",
                heroName, oppName, mean, 1.96 * se, se > 0 ? mean / se : 0, seeds, hands);
        if (args.length > base + 4 && args[base + 4].equals("dump")) {
            for (int i = 0; i < seeds; i++) System.out.printf("seed %d (%s): %.1f%n", i, (i & 1) == 0 ? "even" : "odd", bb[i]);
        }
    }
}
