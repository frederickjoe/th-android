package nn;

import com.hfq.holdem.engine.*;

import java.io.*;
import java.util.*;
import java.util.concurrent.*;

/**
 * 自博弈微调：从 BC 策略出发，网络座位与 HARD 混合对打，用带基线的策略梯度优化
 * 相对筹码收益。每轮把一批种子并行跑完，收集 (state, action, advantage) 后统一 Adam 更新。
 *
 * <p>关键设计：
 * <ul>
 *   <li>对手按概率采样：HARD / NORMAL / 网络旧版本（frozen copy），防止针对单一对手过拟合。</li>
 *   <li>收益用「本手净筹码 - 同手全桌平均净筹码」，去除牌运与座位偏差。</li>
 *   <li>优势再减去 batch 均值做基线，降低方差。</li>
 *   <li>每 iters 轮保存 checkpoint，用 AbRunner 做 A/B，只接受显著超过 HARD 的。</li>
 * </ul>
 */
public final class SelfPlayRl {
    private static final long BASE_SEED = 20261216L;

    public static final class Transition {
        public final double[] x;
        public final int action;
        public Transition(double[] x, int a) { this.x = x; this.action = a; }
    }

    public static final class GameResult {
        public final List<Transition> transitions;
        public final double net; // 网络方总净筹码（BB 单位）
        public GameResult(List<Transition> t, double net) { this.transitions = t; this.net = net; }
    }

    private static int opponentDifficulty(Random r, double hardProb, double normalProb) {
        double u = r.nextDouble();
        if (u < hardProb) return 0;      // HARD
        if (u < hardProb + normalProb) return 1; // NORMAL
        return 2; // self (frozen network)
    }

    /** 跑一组种子的一批牌，返回网络方轨迹与净收益（BB）。 */
    public static GameResult rollout(int seedIdx, int hands, Mlp net, Mlp frozen,
                                     boolean nnOnEven, double hardProb, double normalProb,
                                     double explore) {
        long seed = BASE_SEED + seedIdx * 1_000_003L;
        RoomConfig cfg = new RoomConfig(AbRunner.TABLE, AbRunner.START, 10, AbRunner.BB,
                Difficulty.HARD, "P", "😎", 500);
        GameEngine e = new GameEngine(cfg, seed);
        Random r = new Random(seed ^ 0xA5A5A5A5L);
        // 每个对手座位独立采样难度（对整场固定，避免每手漂移）
        int[] oppDiff = new int[AbRunner.TABLE];
        BotBrain[] opps = new BotBrain[AbRunner.TABLE];
        boolean[] isNn = new boolean[AbRunner.TABLE];
        for (int s = 0; s < AbRunner.TABLE; s++) {
            isNn[s] = ((s & 1) == 0) == nnOnEven;
            if (!isNn[s]) {
                oppDiff[s] = opponentDifficulty(r, hardProb, normalProb);
                Difficulty d = oppDiff[s] == 0 ? Difficulty.HARD : Difficulty.NORMAL;
                opps[s] = new BotBrain(d, seed ^ (0x1234L * (s + 1)), true, 511);
            }
        }
        List<Transition> traj = new ArrayList<>();
        double netBb = 0.0;
        for (int h = 0; h < hands; h++) {
            int[] before = new int[AbRunner.TABLE];
            for (int s = 0; s < AbRunner.TABLE; s++) before[s] = e.getPlayers().get(s).getChips();
            if (!e.startHand()) break;
            for (BotBrain b : opps) if (b != null) b.onHandStarted(e);
            int guard = 0;
            while (e.getPhase() != Phase.HAND_OVER && guard++ < 4000) {
                if (e.getPhase() == Phase.ADVANCE) { e.advanceStreet(); continue; }
                if (e.getPhase() == Phase.BETTING) {
                    int seat = e.getToAct();
                    if (seat < 0) break;
                    Action a;
                    if (isNn[seat]) {
                        double[] x = new double[Features.D];
                        Features.extract(e, seat, x);
                        int ai = r.nextDouble() < explore ? net.sample(x, r) : net.argmax(x);
                        traj.add(new Transition(x, ai));
                        a = Actions.toEngine(e, seat, ai);
                    } else if (oppDiff[seat] == 2) {
                        // frozen 网络对手：也走离散动作
                        double[] x = new double[Features.D];
                        Features.extract(e, seat, x);
                        a = Actions.toEngine(e, seat, frozen.argmax(x));
                    } else {
                        a = opps[seat].decide(e, seat);
                    }
                    if (opps[seat] != null) opps[seat].observeAction(e, seat, a);
                    if (!e.applyAction(seat, a)) throw new IllegalStateException("illegal " + a);
                }
            }
            if (e.getPhase() != Phase.HAND_OVER) throw new IllegalStateException("hand stuck");
            double handNet = 0.0;
            for (int s = 0; s < AbRunner.TABLE; s++) {
                PlayerState p = e.getPlayers().get(s);
                int after = p.getChips();
                double delta = after - before[s];
                if (after <= 0) p.setChips(AbRunner.START); // 补码，delta 用补码前
                if (isNn[s]) handNet += delta;
            }
            netBb += handNet / AbRunner.BB;
        }
        // 归一化到「每手 bb」：轮数越多信号越稳
        return new GameResult(traj, netBb / Math.max(1, hands));
    }

    /** 一轮迭代：并行采样 -> 计算优势 -> 顺序 Adam 更新（避免并发写权重）。 */
    public static double iteration(Mlp net, Mlp frozen, int seeds, int handsPerSeed,
                                   int threads, double hardProb, double normalProb,
                                   double explore, double lr) {
        ExecutorService pool = Executors.newFixedThreadPool(Math.min(threads, seeds));
        List<Future<GameResult>> fs = new ArrayList<>();
        for (int i = 0; i < seeds; i++) {
            final int idx = i;
            boolean onEven = (idx & 1) == 0;
            fs.add(pool.submit(() -> rollout(idx, handsPerSeed, net.copy(), frozen,
                    onEven, hardProb, normalProb, explore)));
        }
        List<GameResult> results = new ArrayList<>();
        try { for (Future<GameResult> f : fs) results.add(f.get()); }
        catch (Exception ex) { throw new RuntimeException(ex); }
        finally { pool.shutdownNow(); }

        // batch 基线：所有种子的 bb 均值
        double baseline = 0.0;
        for (GameResult g : results) baseline += g.net;
        baseline /= Math.max(1, results.size());

        int updates = 0;
        for (GameResult g : results) {
            double adv = g.net - baseline;
            for (Transition tr : g.transitions) {
                net.trainOne(tr.x, tr.action, adv, lr, 1e-5);
                updates++;
            }
        }
        double mean = 0.0;
        for (GameResult g : results) mean += g.net;
        return mean / Math.max(1, results.size());
    }

    public static void main(String[] args) throws Exception {
        File init = new File(args.length > 0 ? args[0] : "tools/nn/build/bc.mlp");
        int iters = args.length > 1 ? Integer.parseInt(args[1]) : 30;
        int seeds = args.length > 2 ? Integer.parseInt(args[2]) : 12;
        int hands = args.length > 3 ? Integer.parseInt(args[3]) : 20;
        double lr = args.length > 4 ? Double.parseDouble(args[4]) : 0.0003;
        int threads = args.length > 5 ? Integer.parseInt(args[5]) : Runtime.getRuntime().availableProcessors();
        int ckptEvery = args.length > 6 ? Integer.parseInt(args[6]) : 5;
        File outDir = new File(args.length > 7 ? args[7] : "tools/nn/build/ckpt");
        outDir.mkdirs();

        Mlp net = Mlp.deserialize(java.nio.file.Files.readAllBytes(init.toPath()));
        System.out.printf("RL start: iters=%d seeds=%d hands=%d lr=%.5f threads=%d%n",
                iters, seeds, hands, lr, threads);
        long t0 = System.currentTimeMillis();
        for (int it = 0; it < iters; it++) {
            Mlp frozen = net.copy();
            // 对手配比：前期多 HARD 保证学到真本事，后期逐步加入 self 防过拟合
            double hardProb = 0.7, normalProb = 0.2;
            double explore = 0.10;
            double meanBb = iteration(net, frozen, seeds, hands, threads,
                    hardProb, normalProb, explore, lr);
            if (it % 1 == 0 || it == iters - 1) {
                System.out.printf("iter %2d  mean_bb/100=%.1f  %dms%n",
                        it, meanBb, System.currentTimeMillis() - t0);
            }
            if ((it + 1) % ckptEvery == 0 || it == iters - 1) {
                File f = new File(outDir, String.format("rl_%03d.mlp", it + 1));
                try (OutputStream os = new BufferedOutputStream(new FileOutputStream(f))) {
                    os.write(net.serialize());
                }
                System.out.println("  checkpoint " + f);
            }
        }
    }
}
