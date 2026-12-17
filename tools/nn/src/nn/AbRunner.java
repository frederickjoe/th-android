package nn;

import com.hfq.holdem.engine.*;

import java.io.File;
import java.util.*;
import java.util.concurrent.*;

/**
 * A/B 评估：神经网络策略 vs BotBrain(HARD)，6 人桌 3v3。
 * 与 SelfPlayBenchmark 同口径：100BB、盲注 10/20、座位轮换、破产补码、
 * 净输赢用补码前筹码、统计 bb/100 + 95% CI + t。
 *
 * <p>网络推理是纯前向 + argmax（确定性），与端上部署一致。
 */
public final class AbRunner {
    public static final int BB = 20, START = 2000, TABLE = 6;
    private static final long BASE_SEED = 20261216L;

    public static final class Series {
        public final double[] nnBb;
        public final double meanNn, ciNn, tNn, meanHard;
        public final int hands;
        public Series(double[] nnBb, int hands) {
            this.nnBb = nnBb; this.hands = hands;
            double sum = 0;
            for (double v : nnBb) sum += v;
            meanNn = nnBb.length == 0 ? 0 : sum / nnBb.length;
            double var = 0;
            for (double v : nnBb) var += (v - meanNn) * (v - meanNn);
            double sd = nnBb.length > 1 ? Math.sqrt(var / (nnBb.length - 1)) : 0;
            double se = nnBb.length > 0 ? sd / Math.sqrt(nnBb.length) : 0;
            ciNn = 1.96 * se;
            tNn = se > 0 ? meanNn / se : 0;
            meanHard = -meanNn;
        }
        public String report(String name) {
            return String.format("%-22s NN %+8.1f ± %6.1f bb/100 (t=%5.2f)  HARD %+8.1f  hands=%d",
                    name, meanNn, ciNn, tNn, meanHard, hands);
        }
    }

    /** 跑一组种子：网络占偶数座（seedIdx 偶）或奇数座（奇），其余 HARD。 */
    public static double[] one(int seedIdx, int hands, Mlp net, boolean nnOnEven) {
        return one(seedIdx, hands, net, nnOnEven, 0L);
    }

    /** seedOffset：换一批发牌做盲测，避免与训练/选型用的种子重叠。 */
    public static double[] one(int seedIdx, int hands, Mlp net, boolean nnOnEven, long seedOffset) {
        return one(seedIdx, hands, net, nnOnEven, seedOffset, Difficulty.HARD);
    }

    /** oppDifficulty：NN 的对手难度（HARD=训练目标，NORMAL/EASY=看泛化）。 */
    public static double[] one(int seedIdx, int hands, Mlp net, boolean nnOnEven, long seedOffset,
                               Difficulty oppDifficulty) {
        long seed = BASE_SEED + seedOffset + seedIdx * 1_000_003L;
        RoomConfig cfg = new RoomConfig(TABLE, START, 10, BB, oppDifficulty, "P", "😎", 500);
        GameEngine e = new GameEngine(cfg, seed);
        BotBrain hard = new BotBrain(oppDifficulty, seed ^ 0x5DEECE66DL, true, 511);
        // NN 视角的对手建模：喂全桌动作流，评估与训练/部署同口径。
        OpponentModel featsModel = new OpponentModel(false);
        boolean[] isNn = new boolean[TABLE];
        for (int s = 0; s < TABLE; s++) isNn[s] = ((s & 1) == 0) == nnOnEven;
        double[] netChips = new double[TABLE];
        for (int h = 0; h < hands; h++) {
            int[] before = new int[TABLE];
            for (int s = 0; s < TABLE; s++) before[s] = e.getPlayers().get(s).getChips();
            if (!e.startHand()) break;
            hard.onHandStarted(e);
            BcCollector.feedHandStarted(featsModel, e);
            int guard = 0;
            while (e.getPhase() != Phase.HAND_OVER && guard++ < 4000) {
                if (e.getPhase() == Phase.ADVANCE) { e.advanceStreet(); continue; }
                if (e.getPhase() == Phase.BETTING) {
                    int seat = e.getToAct();
                    if (seat < 0) break;
                    Action a;
                    if (isNn[seat]) {
                        double[] x = new double[Features.D];
                        Features.extract(e, seat, featsModel, x);
                        a = Actions.toEngine(e, seat, net.argmax(x));
                    } else {
                        a = hard.decide(e, seat);
                    }
                    hard.observeAction(e, seat, a);
                    BcCollector.recordAction(featsModel, e, seat, a);
                    if (!e.applyAction(seat, a)) throw new IllegalStateException("illegal " + a);
                }
            }
            if (e.getPhase() != Phase.HAND_OVER) throw new IllegalStateException("hand stuck");
            for (int s = 0; s < TABLE; s++) {
                PlayerState p = e.getPlayers().get(s);
                int after = p.getChips();
                if (after <= 0) p.setChips(START); // 补码，净输赢用补码前
                netChips[s] += after - before[s];
            }
        }
        double nn = 0;
        for (int s = 0; s < TABLE; s++) if (isNn[s]) nn += netChips[s];
        return new double[] {nn / BB * 100.0 / Math.max(1, hands)};
    }

    public static Series run(Mlp net, int seeds, int hands, int threads) {
        return run(net, seeds, hands, threads, 0L);
    }

    public static Series run(Mlp net, int seeds, int hands, int threads, long seedOffset) {
        return run(net, seeds, hands, threads, seedOffset, Difficulty.HARD);
    }

    public static Series run(Mlp net, int seeds, int hands, int threads, long seedOffset,
                             Difficulty oppDifficulty) {
        double[] bb = new double[seeds];
        if (threads <= 1 || seeds <= 1) {
            for (int i = 0; i < seeds; i++) {
                bb[i] = one(i, hands, net, (i & 1) == 0, seedOffset, oppDifficulty)[0];
            }
        } else {
            ExecutorService pool = Executors.newFixedThreadPool(Math.min(threads, seeds));
            List<Future<double[]>> fs = new ArrayList<>();
            for (int i = 0; i < seeds; i++) {
                final int idx = i;
                boolean onEven = (idx & 1) == 0;
                fs.add(pool.submit(() -> one(idx, hands, net, onEven, seedOffset, oppDifficulty)));
            }
            try { for (int i = 0; i < seeds; i++) bb[i] = fs.get(i).get()[0]; }
            catch (Exception ex) { throw new RuntimeException(ex); }
            finally { pool.shutdownNow(); }
        }
        return new Series(bb, seeds * hands);
    }

    public static void main(String[] args) throws Exception {
        File model = new File(args.length > 0 ? args[0] : "tools/nn/build/bc.mlp");
        int seeds = args.length > 1 ? Integer.parseInt(args[1]) : 12;
        int hands = args.length > 2 ? Integer.parseInt(args[2]) : 100;
        int threads = args.length > 3 ? Integer.parseInt(args[3]) : Runtime.getRuntime().availableProcessors();
        long seedOffset = args.length > 4 ? Long.parseLong(args[4]) : 0L;
        Difficulty oppDifficulty = args.length > 5 ? Difficulty.valueOf(args[5]) : Difficulty.HARD;
        byte[] bytes = java.nio.file.Files.readAllBytes(model.toPath());
        Mlp net = Mlp.deserialize(bytes);
        Series s = run(net, seeds, hands, threads, seedOffset, oppDifficulty);
        System.out.println(s.report(model.getName() + (oppDifficulty == Difficulty.HARD ? "" : " vs " + oppDifficulty)));
        if (args.length > 5 && args[5].equals("dump")) {
            for (int i = 0; i < s.nnBb.length; i++) {
                System.out.printf("seed %d: %.1f%n", i, s.nnBb[i]);
            }
        }
    }
}
