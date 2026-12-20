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
import java.util.Collections;
import java.util.List;
import java.util.Random;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;

/**
 * 通用多座位/缩桌评估：总座位数 table（3..9），存活座位数 live（2..table），
 * 淘汰座位 chips=0 但保留在总座位特征编码里（与端上缩桌完全同构）。
 *
 * <p>存活座位由种子确定性抽取；NN 与对手按交替座位分配（人数为奇数时按种子轮换哪边多占 1 席），
 * 每手结束破产存活座位补码回 startChips，净输赢按补码前计算。报告 NN 每座位 bb/100。
 * 对手支持 HARD/NORMAL/EASY/GTO 或 nn:&lt;model&gt;。
 *
 * <p>用法：
 * <pre>
 *   java -cp ... nn.MultiRunner &lt;model&gt; &lt;opp&gt; &lt;seeds&gt; &lt;hands&gt; &lt;threads&gt; \
 *       &lt;startChips&gt; &lt;seedOffset&gt; &lt;table&gt; &lt;live&gt; [dump]
 * </pre>
 */
public final class MultiRunner {
    public static final int BB = 20;
    private static final long BASE_SEED = 20261216L;

    private MultiRunner() {}

    private interface Policy {
        void onHandStarted(GameEngine e);
        void observeAction(GameEngine e, int seat, Action a);
        Action decide(GameEngine e, int seat);
    }

    private static final class NnPolicy implements Policy {
        final Mlp net;
        final int xdim;
        final OpponentModel model = new OpponentModel(false);
        NnPolicy(Mlp net) { this.net = net; this.xdim = net.in > Features.D ? Features.GATED_D : Features.D; }
        public void onHandStarted(GameEngine e) { BcCollector.feedHandStarted(model, e); }
        public void observeAction(GameEngine e, int seat, Action a) {
            BcCollector.recordAction(model, e, seat, a);
        }
        public Action decide(GameEngine e, int seat) {
            double[] x = new double[xdim];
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

    /** 每一手：返回该种子 NN 每座位 bb/100（补码前净筹码）。 */
    private static double one(int seedIdx, int hands, Mlp heroNet, Policy opp,
                              int startChips, long seedOffset, int table, int live) {
        long seed = BASE_SEED + seedOffset + seedIdx * 104_729L;
        RoomConfig cfg = new RoomConfig(table, startChips, 10, BB, Difficulty.HARD, "P", "😎", 500);
        GameEngine e = new GameEngine(cfg, seed);
        // 存活座位：按 (seedIdx, table, live) 确定性抽签，保证跨模型配对一致。
        List<Integer> seats = new ArrayList<>();
        for (int s = 0; s < table; s++) seats.add(s);
        Random pick = new Random(0x9E3779B97F4A7C15L ^ (seedIdx * 0x100000001B3L)
                ^ (table * 73856093L) ^ (live * 19349663L));
        Collections.shuffle(seats, pick);
        List<Integer> liveSeats = new ArrayList<>(seats.subList(0, live));
        Collections.sort(liveSeats);
        boolean[] heroSeat = new boolean[table];
        int heroCount = 0;
        for (int i = 0; i < liveSeats.size(); i++) {
            boolean hero = ((i & 1) == 0) == ((seedIdx & 1) == 0);
            if (hero) {
                heroSeat[liveSeats.get(i)] = true;
                heroCount++;
            }
        }
        for (int s = 0; s < table; s++) {
            if (!liveSeats.contains(s)) e.getPlayers().get(s).setChips(0);
        }
        NnPolicy hero = new NnPolicy(heroNet.copy());
        double heroNetChips = 0;
        for (int h = 0; h < hands; h++) {
            int[] before = new int[table];
            for (int s = 0; s < table; s++) before[s] = e.getPlayers().get(s).getChips();
            if (!e.startHand()) throw new IllegalStateException("startHand failed");
            hero.onHandStarted(e);
            opp.onHandStarted(e);
            int guard = 0;
            while (e.getPhase() != Phase.HAND_OVER && guard++ < 4000) {
                if (e.getPhase() == Phase.ADVANCE) { e.advanceStreet(); continue; }
                if (e.getPhase() == Phase.BETTING) {
                    int seat = e.getToAct();
                    if (seat < 0) break;
                    Action a = heroSeat[seat] ? hero.decide(e, seat) : opp.decide(e, seat);
                    hero.observeAction(e, seat, a);
                    opp.observeAction(e, seat, a);
                    if (!e.applyAction(seat, a)) throw new IllegalStateException("illegal " + a);
                }
            }
            if (e.getPhase() != Phase.HAND_OVER) throw new IllegalStateException("hand stuck");
            for (int s = 0; s < table; s++) {
                PlayerState p = e.getPlayers().get(s);
                int after = p.getChips();
                int delta = after - before[s];
                if (heroSeat[s]) heroNetChips += delta;
                // 存活座位破产补码（保持固定 live 场景）；淘汰座位一直 0。
                if (liveSeats.contains(s) && after <= 0) p.setChips(startChips);
            }
        }
        return heroNetChips / Math.max(1, heroCount) / BB * 100.0 / Math.max(1, hands);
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
        int table = args.length > 7 ? Integer.parseInt(args[7]) : 6;
        int live = args.length > 8 ? Integer.parseInt(args[8]) : table;
        boolean dump = args.length > 9 && args[9].equals("dump");
        if (table < 2 || table > 9) throw new IllegalArgumentException("table must be 2..9: " + table);
        if (live < 2 || live > table) throw new IllegalArgumentException("live must be 2..table: " + table);

        Mlp hero = Mlp.deserialize(java.nio.file.Files.readAllBytes(new File(modelPath).toPath()));
        Mlp oppNet = null;
        Difficulty botDiff = null;
        boolean oppGto = false;
        String oppName = oppArg;
        if (oppArg.startsWith("nn:")) {
            String p = oppArg.substring(3);
            oppNet = Mlp.deserialize(java.nio.file.Files.readAllBytes(new File(p).toPath()));
            oppName = "NN(" + new File(p).getName() + ")";
        } else if (oppArg.equals("GTO")) {
            oppGto = true;
        } else {
            botDiff = Difficulty.valueOf(oppArg);
        }

        final Mlp on = oppNet;
        final Difficulty diff = botDiff;
        final boolean gto = oppGto;
        final int t = table, k = live;
        double[] vals = new double[seeds];
        ExecutorService pool = Executors.newFixedThreadPool(Math.min(threads, seeds));
        List<Future<Double>> fs = new ArrayList<>();
        for (int i = 0; i < seeds; i++) {
            final int idx = i;
            fs.add(pool.submit(() -> {
                long seed = BASE_SEED + seedOffset + idx * 104_729L;
                Policy opp;
                if (on != null) opp = new NnPolicy(on.copy());
                else if (gto) opp = new GtoPolicy(seed ^ 0xC2B2AE3D27D4EB4FL);
                else opp = new BotPolicy(diff, seed ^ 0x5DEECE66DL);
                return one(idx, hands, hero, opp, startChips, seedOffset, t, k);
            }));
        }
        double sum = 0;
        try {
            for (int i = 0; i < seeds; i++) {
                vals[i] = fs.get(i).get();
                sum += vals[i];
            }
        } catch (Exception ex) {
            throw new RuntimeException(ex);
        } finally {
            pool.shutdownNow();
        }
        double mean = sum / seeds;
        double var = 0;
        for (double v : vals) var += (v - mean) * (v - mean);
        double sd = seeds > 1 ? Math.sqrt(var / (seeds - 1)) : 0;
        double se = sd / Math.sqrt(seeds);
        double ci = 1.96 * se;
        double tstat = se > 0 ? mean / se : 0;
        System.out.printf("NN vs %-18s %+8.1f ± %6.1f bb/100 (t=%5.2f)  seeds=%d hands=%d start=%d table=%d live=%d%n",
                oppName, mean, ci, tstat, seeds, hands, startChips, table, live);
        if (dump) {
            for (int i = 0; i < seeds; i++) System.out.printf("seed %d: %.1f%n", i, vals[i]);
        }
    }
}
