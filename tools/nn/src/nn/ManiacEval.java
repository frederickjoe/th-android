package nn;

import com.hfq.holdem.engine.*;
import java.io.File;
import java.util.*;
import java.util.concurrent.*;

/**
 * 全下疯子专项评估：0 号座位（人类）每次能加注就 all-in，其余座位用 NN 策略。
 * 与端上 NnPlayer 同链路（Features.extract + 共享 OpponentModel + Actions.toEngine），
 * 统计机器人面对全下的跟注/弃牌率、人类玩家净收益与破产次数。
 *
 * <p>用法：ManiacEval <model> <table> <seeds> <hands> <threads> [seedOffset] [summary|dump]
 */
public final class ManiacEval {
    private static final int BB = 20, START = 2000, BASE_SEED = 20261216;

    public static final class Result {
        public double humanNet;
        public int shoves, oppActions, folds, calls, uncontested, showdown, busts;
    }

    private static Action maniacAction(GameEngine e, int seat) {
        PlayerState p = e.getPlayers().get(seat);
        int maxTo = e.maxRaiseToFor(seat);
        if (maxTo > e.getCurrentBet()) return new Action.Raise(maxTo);
        int toCall = Math.max(0, e.getCurrentBet() - p.getStreetBet());
        return toCall > 0 ? Action.Call.INSTANCE : Action.Check.INSTANCE;
    }

    public static Result one(int table, int seedIdx, int hands, Mlp net, long seedOffset) {
        Result res = new Result();
        long seed = BASE_SEED + seedOffset + seedIdx * 1_000_003L;
        RoomConfig cfg = new RoomConfig(table, START, 10, BB, Difficulty.HARD, "P", "😎", 500);
        GameEngine e = new GameEngine(cfg, seed);
        OpponentModel featsModel = new OpponentModel(false);
        for (int h = 0; h < hands; h++) {
            if (!e.startHand()) break;
            BcCollector.feedHandStarted(featsModel, e);
            int beforeHuman = e.getPlayers().get(0).getChips();
            boolean humanShoved = false;
            boolean called = false;
            int guard = 0;
            while (e.getPhase() != Phase.HAND_OVER && guard++ < 4000) {
                if (e.getPhase() == Phase.ADVANCE) { e.advanceStreet(); continue; }
                if (e.getPhase() == Phase.BETTING) {
                    int seat = e.getToAct();
                    if (seat < 0) break;
                    Action a;
                    if (seat == 0) {
                        a = maniacAction(e, 0);
                        if (a instanceof Action.Raise) humanShoved = true;
                    } else {
                        double[] x = new double[net.in > Features.D ? Features.GATED_D : Features.D];
                        Features.extract(e, seat, featsModel, x);
                        a = Actions.toEngine(e, seat, net.argmax(x));
                    }
                    if (seat != 0 && humanShoved) {
                        res.oppActions++;
                        if (a == Action.Fold.INSTANCE) res.folds++;
                        else if (a == Action.Call.INSTANCE) { res.calls++; called = true; }
                    }
                    BcCollector.recordAction(featsModel, e, seat, a);
                    if (!e.applyAction(seat, a)) throw new IllegalStateException("illegal " + a);
                }
            }
            if (e.getPhase() != Phase.HAND_OVER) throw new IllegalStateException("hand stuck");
            if (humanShoved) {
                res.shoves++;
                if (called) res.showdown++; else res.uncontested++;
            }
            int afterHuman = e.getPlayers().get(0).getChips();
            res.humanNet += afterHuman - beforeHuman;
            if (afterHuman <= 0) { res.busts++; break; }
        }
        return res;
    }

    public static void main(String[] args) throws Exception {
        File model = new File(args[0]);
        int table = Integer.parseInt(args[1]);
        int seeds = Integer.parseInt(args[2]);
        int hands = Integer.parseInt(args[3]);
        int threads = Integer.parseInt(args[4]);
        long seedOffset = args.length > 5 ? Long.parseLong(args[5]) : 0L;
        boolean dump = args.length > 6 && args[6].equals("dump");
        Mlp net = Mlp.deserialize(java.nio.file.Files.readAllBytes(model.toPath()));
        ExecutorService pool = Executors.newFixedThreadPool(Math.min(threads, seeds));
        List<Future<Result>> fs = new ArrayList<>();
        for (int i = 0; i < seeds; i++) {
            final int idx = i;
            fs.add(pool.submit(() -> one(table, idx, hands, net.copy(), seedOffset)));
        }
        Result total = new Result();
        double[] perSeedNet = new double[seeds];
        try {
            for (int i = 0; i < seeds; i++) {
                Result r = fs.get(i).get();
                perSeedNet[i] = r.humanNet;
                total.humanNet += r.humanNet;
                total.shoves += r.shoves;
                total.oppActions += r.oppActions;
                total.folds += r.folds;
                total.calls += r.calls;
                total.uncontested += r.uncontested;
                total.showdown += r.showdown;
                total.busts += r.busts;
            }
        } finally { pool.shutdownNow(); }
        double humanBb100 = total.humanNet / BB * 100.0 / Math.max(1, seeds * hands);
        System.out.printf("maniac-eval %-22s T=%d seeds=%d hands=%d shoves=%d oppActions=%d folds=%.1f%% calls=%.1f%% uncontested=%.1f%% showdown=%d humanNetBb100=%+.1f busts=%d%n",
                model.getName(), table, seeds, hands, total.shoves, total.oppActions,
                100.0 * total.folds / Math.max(1, total.oppActions),
                100.0 * total.calls / Math.max(1, total.oppActions),
                100.0 * total.uncontested / Math.max(1, total.shoves),
                total.showdown, humanBb100, total.busts);
        if (dump) {
            for (int i = 0; i < seeds; i++) {
                System.out.printf("seed %d: %.1f%n", i, perSeedNet[i] / BB * 100.0 / Math.max(1, hands));
            }
        }
    }
}
