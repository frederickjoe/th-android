package nn;

import com.hfq.holdem.engine.*;

import java.io.*;
import java.util.*;
import java.util.concurrent.*;

/**
 * 常规对局门控状态采集：NN 座位对 HARD 规则 BotBrain，记录所有满足
 * Features.smallFirstBetContext（翻后面对本街首次下注且跟注<=半池）的 NN 决策状态
 * （326 维门控特征）与 ppo_v7 base 动作标签，用于让抓鸡门控适配器在常规局面保持不变。
 *
 * 用法：nn.GateNormalCollector <out.dat> <seeds> <hands> <threads> <offset> <nnModel>
 */
public final class GateNormalCollector {
    private static final int BB = 20;
    private static final long BASE_SEED = 20261216L;

    public static final class Result {
        final List<double[]> xs = new ArrayList<>();
        final List<Integer> ys = new ArrayList<>();
        final long[] hist = new long[Actions.N];
    }

    private static Result one(int seedIdx, int hands, int table, int startChips,
                              Mlp net, long offset) {
        long seed = BASE_SEED + offset + seedIdx * 104_729L;
        Random pick = new Random(seed ^ 0x9E3779B97F4A7C15L);
        RoomConfig cfg = new RoomConfig(table, startChips, 10, BB, Difficulty.HARD, "P", "😎", 500);
        GameEngine e = new GameEngine(cfg, seed);
        BotBrain hard = new BotBrain(Difficulty.HARD, seed ^ 0x5DEECE66DL, true, 511);
        OpponentModel featsModel = new OpponentModel(false);
        boolean[] isNn = new boolean[table];
        for (int s = 0; s < table; s++) isNn[s] = ((s & 1) == 0) == ((seedIdx & 1) == 0);
        Result res = new Result();
        int guardAll = 0;
        for (int h = 0; h < hands && guardAll++ < hands * 4L + 100; h++) {
            if (!e.startHand()) break;
            hard.onHandStarted(e);
            BcCollector.feedHandStarted(featsModel, e);
            int guard = 0;
            while (e.getPhase() != Phase.HAND_OVER && guard++ < 5000) {
                if (e.getPhase() == Phase.ADVANCE) { e.advanceStreet(); continue; }
                if (e.getPhase() != Phase.BETTING) break;
                int seat = e.getToAct();
                if (seat < 0) break;
                Action a;
                if (isNn[seat]) {
                    double[] x = new double[Features.GATED_V2_D];
                    Features.extract(e, seat, featsModel, x);
                    int ai = net.argmax(x);
                    if (Features.catchGate(e, seat, featsModel)) {
                        res.xs.add(x);
                        res.ys.add(ai);
                        res.hist[ai]++;
                    }
                    a = Actions.toEngine(e, seat, ai);
                } else {
                    a = hard.decide(e, seat);
                }
                hard.observeAction(e, seat, a);
                BcCollector.recordAction(featsModel, e, seat, a);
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

    public static void main(String[] args) throws Exception {
        File out = new File(args[0]);
        int seeds = Integer.parseInt(args[1]);
        int hands = Integer.parseInt(args[2]);
        int threads = Integer.parseInt(args[3]);
        long offset = Long.parseLong(args[4]);
        Mlp net = Mlp.deserialize(java.nio.file.Files.readAllBytes(new File(args[5]).toPath()));
        int[] tables = {2,3,4,5,6,7,8,9};
        int[] starts = {1000,2000,3000,5000};
        ExecutorService pool = Executors.newFixedThreadPool(Math.min(threads, seeds));
        List<Future<Result>> fs = new ArrayList<>();
        for (int i = 0; i < seeds; i++) {
            final int idx = i;
            fs.add(pool.submit(() -> {
                long seed = BASE_SEED + offset + idx * 104_729L;
                Random pick = new Random(seed ^ 0x9E3779B97F4A7C15L);
                int table = tables[pick.nextInt(tables.length)];
                int start = starts[pick.nextInt(starts.length)];
                return one(idx, hands, table, start, net.copy(), offset);
            }));
        }
        int total = 0;
        long[] hist = new long[Actions.N];
        out.getParentFile().mkdirs();
        try (DataOutputStream dos = new DataOutputStream(new BufferedOutputStream(new FileOutputStream(out)))) {
            // 先汇总再写，保持与其他 BC 文件一致的 count 头
            List<Result> all = new ArrayList<>();
            for (Future<Result> f : fs) all.add(f.get());
            for (Result r : all) { total += r.xs.size(); for (int i=0;i<Actions.N;i++) hist[i]+=r.hist[i]; }
            dos.writeInt(total);
            for (Result r : all) {
                for (int i=0;i<r.xs.size();i++) {
                    dos.writeInt(r.ys.get(i));
                    for (double v : r.xs.get(i)) dos.writeDouble(v);
                }
            }
        } finally { pool.shutdownNow(); }
        System.out.printf("normal gate collected: samples=%d seeds=%d hands=%d -> %s%n", total, seeds, hands, out);
        System.out.print("hist: ");
        for (int i=0;i<Actions.N;i++) if (hist[i]>0) System.out.printf("%s=%d ", Actions.NAMES[i], hist[i]);
        System.out.println();
    }
}
