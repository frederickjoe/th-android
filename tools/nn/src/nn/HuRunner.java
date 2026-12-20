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
 * 单挑（heads-up）评估：NN 冠军 vs {HARD / NORMAL / EASY / GTO / 另一个 NN}。
 *
 * <p>2 人桌，默认 100BB（2000 筹码，盲注 10/20），NN 座位按种子在 SB/BB 轮换，
 * 破产补码但净输赢用补码前筹码。报告 NN 的 bb/100 与 95% 置信区间。
 *
 * <p>可选 {@code tableSize}（第 9 参，默认 2）：模拟 N 人桌淘汰到只剩 2 名有筹码玩家
 * （其余座位筹码置 0，存活座位对按种子轮换）——验证单挑专项权重在缩桌局面下的表现。
 *
 * <p>用法：
 * <pre>
 *   java -cp ... nn.HuRunner app/src/main/assets/nn/ppo_v5.mlp HARD 64 200 8 2000
 *   java -cp ... nn.HuRunner app/src/main/assets/nn/ppo_v5.mlp GTO  64 200 8 2000
 *   java -cp ... nn.HuRunner app/src/main/assets/nn/ppo_v5.mlp nn:path/to/other.mlp 64 200 8 2000
 *   java -cp ... nn.HuRunner app/src/main/assets/nn/ppo_v5_hu.mlp HARD 64 200 8 2000 0 dump 6
 * </pre>
 */
public final class HuRunner {
    public static final int BB = 20;
    private static final long BASE_SEED = 20261216L;

    private HuRunner() {}

    private interface Policy {
        void onHandStarted(GameEngine e);
        void observeAction(GameEngine e, int seat, Action a);
        Action decide(GameEngine e, int seat);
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

    private static final class BotPolicy implements Policy {
        final BotBrain brain;
        BotPolicy(Difficulty d, long seed) { brain = new BotBrain(d, seed, true, 511); }
        public void onHandStarted(GameEngine e) { brain.onHandStarted(e); }
        public void observeAction(GameEngine e, int seat, Action a) { brain.observeAction(e, seat, a); }
        public Action decide(GameEngine e, int seat) { return brain.decide(e, seat); }
    }

    private static final class GtoPolicy implements Policy {
        final GtoBrain brain;
        GtoPolicy(long seed) { brain = new GtoBrain(seed); }
        public void onHandStarted(GameEngine e) { brain.onHandStarted(e); }
        public void observeAction(GameEngine e, int seat, Action a) { brain.observeAction(e, seat, a); }
        public Action decide(GameEngine e, int seat) { return brain.decide(e, seat); }
    }

    /**
     * 跑一个种子，返回 NN 的 bb/100。
     *
     * @param nnOnEven true 时 NN 坐 0 号位（SB），false 时坐 1 号位（BB）。
     */
    private static double one(int seedIdx, int hands, Mlp net, boolean nnOnEven,
                              int startChips, long seedOffset, Policy opp, int tableSize) {
        long seed = BASE_SEED + seedOffset + seedIdx * 104_729L;
        RoomConfig cfg = new RoomConfig(tableSize, startChips, 10, BB, Difficulty.HARD, "P", "😎", 500);
        GameEngine e = new GameEngine(cfg, seed);
        int nnSeat, liveA, liveB;
        if (tableSize == 2) {
            nnSeat = nnOnEven ? 0 : 1;
            liveA = 0;
            liveB = 1;
        } else {
            liveA = Math.floorMod(seedIdx, tableSize);
            int off = 1 + Math.floorMod(seedIdx / tableSize, tableSize - 1);
            liveB = (liveA + off) % tableSize;
            nnSeat = nnOnEven ? liveA : liveB;
            for (int s = 0; s < tableSize; s++) {
                if (s != liveA && s != liveB) e.getPlayers().get(s).setChips(0);
            }
        }
        Policy nn = new NnPolicy(net.copy());
        double nnNet = 0;
        for (int h = 0; h < hands; h++) {
            int[] before = new int[tableSize];
            for (int s = 0; s < tableSize; s++) before[s] = e.getPlayers().get(s).getChips();
            if (!e.startHand()) break;
            nn.onHandStarted(e);
            opp.onHandStarted(e);
            int guard = 0;
            while (e.getPhase() != Phase.HAND_OVER && guard++ < 4000) {
                if (e.getPhase() == Phase.ADVANCE) { e.advanceStreet(); continue; }
                if (e.getPhase() == Phase.BETTING) {
                    int seat = e.getToAct();
                    if (seat < 0) break;
                    Action a = seat == nnSeat ? nn.decide(e, seat) : opp.decide(e, seat);
                    nn.observeAction(e, seat, a);
                    opp.observeAction(e, seat, a);
                    if (!e.applyAction(seat, a)) throw new IllegalStateException("illegal " + a);
                }
            }
            if (e.getPhase() != Phase.HAND_OVER) throw new IllegalStateException("hand stuck");
            for (int s = 0; s < tableSize; s++) {
                PlayerState p = e.getPlayers().get(s);
                int after = p.getChips();
                int delta = after - before[s];
                if (after <= 0 && (s == liveA || s == liveB)) p.setChips(startChips);
                if (s == nnSeat) nnNet += delta;
            }
        }
        return nnNet / BB * 100.0 / Math.max(1, hands);
    }

    public static void main(String[] args) throws Exception {
        String modelPath = args.length > 0 ? args[0] : "app/src/main/assets/nn/ppo_v5.mlp";
        String oppArg = args.length > 1 ? args[1] : "HARD";
        int seeds = args.length > 2 ? Integer.parseInt(args[2]) : 64;
        int hands = args.length > 3 ? Integer.parseInt(args[3]) : 200;
        int threads = args.length > 4 ? Integer.parseInt(args[4])
                : Runtime.getRuntime().availableProcessors();
        int startChips = args.length > 5 ? Integer.parseInt(args[5]) : 2000;
        long seedOffset = args.length > 6 ? Long.parseLong(args[6]) : 0L;
        boolean dump = args.length > 7 && args[7].equals("dump");
        int tableSize = args.length > 8 ? Integer.parseInt(args[8]) : 2;
        if (tableSize < 2 || tableSize > 9) {
            throw new IllegalArgumentException("tableSize must be 2..9: " + tableSize);
        }

        Mlp hero = Mlp.deserialize(java.nio.file.Files.readAllBytes(new File(modelPath).toPath()));
        Mlp oppNet = null;
        Difficulty botDiff = null;
        boolean oppIsGto = false;
        String oppName;
        if (oppArg.startsWith("nn:")) {
            oppNet = Mlp.deserialize(java.nio.file.Files.readAllBytes(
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
        List<Future<Double>> fs = new ArrayList<>();
        for (int i = 0; i < seeds; i++) {
            final int idx = i;
            final boolean nnOnEven = (idx & 1) == 0;
            final Mlp on = oppNet;
            final Difficulty diff = botDiff;
            final boolean oppGto = oppIsGto;
            final int ts = tableSize;
            fs.add(pool.submit(() -> {
                long seed = BASE_SEED + seedOffset + idx * 104_729L;
                Policy opp;
                if (on != null) opp = new NnPolicy(on.copy());
                else if (oppGto) opp = new GtoPolicy(seed ^ 0xC2B2AE3D27D4EB4FL);
                else opp = new BotPolicy(diff, seed ^ 0x5DEECE66DL);
                return one(idx, hands, hero, nnOnEven, startChips, seedOffset, opp, ts);
            }));
        }
        double sum = 0;
        try {
            for (int i = 0; i < seeds; i++) {
                bb[i] = fs.get(i).get();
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
        System.out.printf("NN vs %-18s %+8.1f ± %6.1f bb/100 (t=%5.2f)  seeds=%d hands=%d start=%d table=%d%n",
                oppName, mean, ci, t, seeds, hands, startChips, tableSize);
        if (dump) {
            for (int i = 0; i < seeds; i++) System.out.printf("seed %d: %.1f%n", i, bb[i]);
        }
    }
}
