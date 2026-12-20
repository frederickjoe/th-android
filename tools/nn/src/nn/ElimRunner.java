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
import java.util.Map;
import java.util.TreeMap;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;

/**
 * 真实淘汰流程评估：从 N 人满员 startChips 开始，破产玩家保持 chips=0 退出（不补码），
 * 直到只剩 1 人后再开下一局，整段共打 hands 手；按手开始时的存活人数分桶统计 NN 每座位 bb/100。
 * 与端上 6/9 人桌淘汰缩桌（无补码、固定总座位特征编码）完全一致。
 *
 * <p>用法：
 * <pre>
 *   java -cp ... nn.ElimRunner &lt;model&gt; &lt;opp&gt; &lt;seeds&gt; &lt;hands&gt; &lt;threads&gt; \
 *       &lt;startChips&gt; &lt;seedOffset&gt; &lt;table&gt; [dump]
 * </pre>
 */
public final class ElimRunner {
    public static final int BB = 20;
    private static final long BASE_SEED = 20261216L;

    private ElimRunner() {}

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

    private static final class Res {
        double rateBb100; // 该种子总体每座位 bb/100
        long[] bucketHands;
        double[] bucketBb;
        Res(int table) { bucketHands = new long[table + 1]; bucketBb = new double[table + 1]; }
    }

    private static Res one(int seedIdx, int hands, Mlp heroNet, Policy opp,
                           int startChips, long seedOffset, int table) {
        long seed = BASE_SEED + seedOffset + seedIdx * 104_729L;
        RoomConfig cfg = new RoomConfig(table, startChips, 10, BB, Difficulty.HARD, "P", "😎", 500);
        GameEngine e = new GameEngine(cfg, seed);
        NnPolicy hero = new NnPolicy(heroNet.copy());
        Res res = new Res(table);
        int played = 0, gameIdx = 0;
        double totalBb = 0;
        long totalCount = 0;
        double[] bucketBb = res.bucketBb;
        // 每局重新满员开局；NN 座位按种子与局号奇偶轮换，避免座位不对称。
        while (played < hands) {
            int alive = 0;
            for (PlayerState p : e.getPlayers()) if (p.getChips() > 0) alive++;
            if (alive < 2) {
                for (PlayerState p : e.getPlayers()) p.setChips(startChips);
                // 交替角色奇偶：seedIdx + 当前局号。
                boolean heroOnEven = ((seedIdx + gameIdx) & 1) == 0;
                // 保存到引擎外？角色按当前局号计算。
            }
            boolean heroOnEven = ((seedIdx + gameIdx) & 1) == 0;
            boolean[] heroSeat = new boolean[table];
            for (int s = 0; s < table; s++) heroSeat[s] = ((s & 1) == 0) == heroOnEven;

            int[] before = new int[table];
            for (int s = 0; s < table; s++) before[s] = e.getPlayers().get(s).getChips();
            if (!e.startHand()) { gameIdx++; continue; }
            int liveAtStart = 0, heroInHand = 0;
            for (PlayerState p : e.getPlayers()) {
                if (p.getInHand()) liveAtStart++;
                if (p.getInHand() && heroSeat[p.getSeat()]) heroInHand++;
            }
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
            double heroNetChips = 0;
            int newAlive = 0;
            for (int s = 0; s < table; s++) {
                PlayerState p = e.getPlayers().get(s);
                int after = p.getChips();
                if (heroSeat[s]) heroNetChips += after - before[s];
                if (after > 0) newAlive++;
            }
            if (heroInHand > 0) {
                double perSeatBb = heroNetChips / heroInHand / BB;
                totalBb += perSeatBb;
                totalCount++;
                res.bucketHands[liveAtStart]++;
                bucketBb[liveAtStart] += perSeatBb;
            }
            played++;
            if (newAlive < 2) gameIdx++;
        }
        res.rateBb100 = totalCount > 0 ? totalBb * 100.0 / totalCount : 0.0;
        return res;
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
        boolean dump = args.length > 8 && args[8].equals("dump");
        if (table < 3 || table > 9) throw new IllegalArgumentException("table must be 3..9: " + table);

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

        double[] vals = new double[seeds];
        long[][] bh = new long[seeds][table + 1];
        double[][] bb = new double[seeds][table + 1];
        ExecutorService pool = Executors.newFixedThreadPool(Math.min(threads, seeds));
        List<Future<Res>> fs = new ArrayList<>();
        for (int i = 0; i < seeds; i++) {
            final int idx = i;
            fs.add(pool.submit(() -> {
                long seed = BASE_SEED + seedOffset + idx * 104_729L;
                Policy opp;
                if (on != null) opp = new NnPolicy(on.copy());
                else if (gto) opp = new GtoPolicy(seed ^ 0xC2B2AE3D27D4EB4FL);
                else opp = new BotPolicy(diff, seed ^ 0x5DEECE66DL);
                return one(idx, hands, hero, opp, startChips, seedOffset, table);
            }));
        }
        double sum = 0;
        try {
            for (int i = 0; i < seeds; i++) {
                Res r = fs.get(i).get();
                vals[i] = r.rateBb100;
                sum += vals[i];
                bh[i] = r.bucketHands;
                bb[i] = r.bucketBb;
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
        System.out.printf("NN vs %-18s %+8.1f ± %6.1f bb/100 (t=%5.2f)  seeds=%d hands=%d start=%d table=%d elim%n",
                oppName, mean, 1.96 * se, se > 0 ? mean / se : 0, seeds, hands, startChips, table);
        // 按手开始存活人数分桶（仅作为诊断，表头里 live=k 表示手开始时有 k 人未弃牌/在局）。
        for (int k = table; k >= 2; k--) {
            long cnt = 0;
            double total = 0;
            // 所有种子的该桶手数合计与每座位每手净值合计
            for (int i = 0; i < seeds; i++) {
                cnt += bh[i][k];
                total += bb[i][k];
            }
            if (cnt > 0) {
                System.out.printf("  live=%d hands=%d avg_per_hand=%.3f bb (=%+.1f bb/100)%n",
                        k, cnt, total / cnt, total / cnt * 100.0);
            }
        }
        if (dump) {
            for (int i = 0; i < seeds; i++) System.out.printf("seed %d: %.1f%n", i, vals[i]);
        }
    }
}
