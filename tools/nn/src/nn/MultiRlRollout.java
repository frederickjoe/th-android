package nn;

import com.hfq.holdem.engine.*;

import java.io.*;
import java.util.*;
import java.util.concurrent.*;

/**
 * 多桌型 / 淘汰缩桌 RL 轨迹采集（PPO 训练用），输出格式与 {@link RlRollout} 相同。
 *
 * <p>每个种子固定总座位数 table（默认 3..9 中按种子均匀抽样，覆盖大厅全部桌型）；
 * 每局开始时要么全员满员（全部 startChips），要么按 lateProb 进入「缩桌局面」：
 * 随机存活 2..table-1 个座位、把整桌总筹码按随机权重分给存活座位、其余座位 chips=0。
 * 对局中破产座位保持 chips=0（不再补码），直到只剩 1 人再开下一局——与端上淘汰流程一致。
 * 因此 6/9 人桌淘汰到 3 人、2 人以及 3/4/5/7/8 人桌都按真实总座位特征编码训练。
 *
 * <p>学习方占一半左右座位（按 seedIdx 奇偶轮换偶/奇座位），对手池与 {@link RlRollout} 一致：
 * champion 非空时按 leagueHard / leagueChamp / gtoProb / 余量 NORMAL 抽取整局对手；
 * 否则整局对手为共享 HARD。每手回报 = 学习方人均净筹码 / BB（截断 ±300），
 * 特征共享一个 OpponentModel（喂全桌动作流），与端上 NnPlayer 同构。
 *
 * <p>用法：
 * <pre>
 *   java -cp ... nn.MultiRlRollout &lt;model&gt; &lt;seeds&gt; &lt;hands&gt; &lt;threads&gt; &lt;explore&gt; &lt;salt&gt; \
 *       &lt;out.dat&gt; [champion|-] [leagueHard] [leagueChamp] [gtoProb] [lateProb] [tablesCsv] \
 *       [startChipsCsv] [oppMixCsv]
 * </pre>
 * 可选 startChipsCsv（如 500,1000,2000,4000,5000）：每个种子随机起始筹码；
 * 可选 oppMixCsv（hard,champ,gto,easy,maniac 5 个权重）：按座位逐座混合对手（每局重抽），
 * 缺省保持旧版整局统一对手池行为与随机流不变。
 * 可选 args[15]=gate：只把大注防守门控激活（x[326]>0.5）的决策步写入轨迹，
 * 供 ppo_v9 适配器 RL 微调使用；不影响对局随机流与完整轨迹格式。
 */
public final class MultiRlRollout {
    private static final long BASE_SEED = 20261216L;
    public static final int BB = 20;
    public static final int START = 2000;
    public static final double REWARD_CLIP = 300.0;
    private static final int[] DEFAULT_TABLES = {3, 4, 5, 6, 7, 8, 9};

    private MultiRlRollout() {}

    /** 单手段：与 RlRollout 相同。 */
    public static final class HandSeg {
        public final List<double[]> states = new ArrayList<>();
        public final List<Integer> actions = new ArrayList<>();
        public double rewardBb;
        public double rewardRawBb;
    }

    public static final class Traj {
        public final List<HandSeg> hands = new ArrayList<>();
    }

    public static Traj one(int seedIdx, int hands, Mlp net, Mlp champion,
                           double leagueHard, double leagueChamp, double gtoProb,
                           double lateProb, int[] tables, int[] startChoices, double[] oppMix,
                           boolean nnOnEven, double explore, long seedSalt) {
        return one(seedIdx, hands, net, champion, leagueHard, leagueChamp, gtoProb,
                lateProb, tables, startChoices, oppMix, nnOnEven, explore, seedSalt, false);
    }

    public static Traj one(int seedIdx, int hands, Mlp net, Mlp champion,
                           double leagueHard, double leagueChamp, double gtoProb,
                           double lateProb, int[] tables, int[] startChoices, double[] oppMix,
                           boolean nnOnEven, double explore, long seedSalt, boolean gateOnly) {
        long seed = BASE_SEED + seedIdx * 1_000_003L + seedSalt;
        Random r = new Random(seed ^ 0xA5A5A5A5L);
        int table = tables[r.nextInt(tables.length)];
        int startChips = startChoices.length > 1 ? startChoices[r.nextInt(startChoices.length)] : startChoices[0];

        RoomConfig cfg = new RoomConfig(table, startChips, 10, BB, Difficulty.HARD, "P", "😎", 500);
        GameEngine e = new GameEngine(cfg, seed);

        // 对手池：缺省（oppMix==null）整局统一对手类型；给定 oppMix 时按座位逐座混合、每局重抽。
        int oppKind = 0; // 0=HARD, 1=冠军 NN, 2=NORMAL, 3=GTO
        if (oppMix == null && champion != null) {
            double u = r.nextDouble();
            if (u < leagueHard) oppKind = 0;
            else if (u < leagueHard + leagueChamp) oppKind = 1;
            else if (u < leagueHard + leagueChamp + gtoProb) oppKind = 3;
            else oppKind = 2;
        }
        // 角色按当前存活座位交替分配（保证双方都有人）；缩桌或开新局时重排。
        boolean[] isNn = new boolean[table];
        for (int s = 0; s < table; s++) isNn[s] = ((s & 1) == 0) == nnOnEven;
        int[] seatKind = new int[table];
        if (oppMix != null) assignSeatKinds(r, seatKind, isNn, oppMix);

        BotBrain shared = null;
        BotBrain hardBrain = null, easyBrain = null;
        BotBrain[] opps = new BotBrain[table];
        GtoBrain gto = null;
        if (oppMix != null) {
            hardBrain = new BotBrain(Difficulty.HARD, seed ^ 0x5DEECE66DL, true, 511);
            easyBrain = new BotBrain(Difficulty.EASY, seed ^ 0x5DEECE66DL, true, 511);
            gto = new GtoBrain(seed ^ 0x9E3779B97F4A7C15L);
        } else if (champion == null) {
            shared = new BotBrain(Difficulty.HARD, seed ^ 0x5DEECE66DL, true, 511);
        } else if (oppKind == 1) {
            shared = null;
        } else if (oppKind == 3) {
            shared = null;
            gto = new GtoBrain(seed ^ 0x9E3779B97F4A7C15L);
        } else {
            shared = new BotBrain(oppKind == 0 ? Difficulty.HARD : Difficulty.NORMAL,
                    seed ^ 0x5DEECE66DL, true, 511);
        }
        OpponentModel featsModel = new OpponentModel(false);
        // 门控最高层指示位：ppo_v9(491) 在 326，ppo_v10(656) 在 491。
        int gateIdx = net.in > Features.GATED_V3_D ? Features.GATED_V3_D : Features.GATED_V2_D;
        Traj traj = new Traj();
        int played = 0;
        int episodes = 0;
        long guardAll = 0;
        while (played < hands && guardAll++ < hands * 4L + 100) {
            int alive = 0;
            for (PlayerState p : e.getPlayers()) if (p.getChips() > 0) alive++;
            if (alive < 2) {
                // 新一局：按 lateProb 选择满员或缩桌深码局面，总筹码 = table * START。
                episodes++;
                boolean late = table > 2 && lateProb > 0 && r.nextDouble() < lateProb;
                int liveCount = table;
                if (late) liveCount = 2 + r.nextInt(table - 2); // 2..table-1
                List<Integer> order = new ArrayList<>();
                for (int s = 0; s < table; s++) order.add(s);
                // Fisher-Yates 用种子 RNG，存活座位位置随种子变化。
                for (int i = table - 1; i > 0; i--) {
                    int j = r.nextInt(i + 1);
                    int tmp = order.get(i); order.set(i, order.get(j)); order.set(j, tmp);
                }
                boolean[] liveSeat = new boolean[table];
                for (int i = 0; i < liveCount; i++) liveSeat[order.get(i)] = true;
                if (liveCount == table) {
                    for (PlayerState p : e.getPlayers()) p.setChips(startChips);
                } else {
                    // 随机权重在存活座位间分整桌总筹码（深码/短码并存，贴近淘汰后分布）。
                    for (PlayerState p : e.getPlayers()) p.setChips(0);
                    double[] w = new double[liveCount];
                    double wsum = 0;
                    for (int i = 0; i < liveCount; i++) {
                        w[i] = 0.6 + r.nextDouble() * 1.4;
                        wsum += w[i];
                    }
                    int remaining = table * startChips;
                    double remainingW = wsum;
                    for (int i = 0; i < liveCount; i++) {
                        int chips;
                        if (i == liveCount - 1) {
                            chips = remaining;
                        } else {
                            chips = (int) Math.round(remaining * w[i] / remainingW);
                            int maxChips = remaining - BB * (liveCount - 1 - i);
                            if (maxChips < BB) maxChips = BB;
                            chips = Math.max(BB, Math.min(maxChips, chips));
                        }
                        remaining -= chips;
                        remainingW -= w[i];
                        e.getPlayers().get(order.get(i)).setChips(chips);
                    }
                }
                // 存活座位按排序后的座位交替分配 learner/对手角色，避免缩桌时学习方或对手缺席。
                Arrays.fill(isNn, false);
                int roleIdx = 0;
                for (int s = 0; s < table; s++) {
                    if (liveSeat[s]) {
                        isNn[s] = ((roleIdx & 1) == 0) == nnOnEven;
                        roleIdx++;
                    }
                }
                if (oppMix != null) assignSeatKinds(r, seatKind, isNn, oppMix);
            }

            int[] before = new int[table];
            for (int s = 0; s < table; s++) before[s] = e.getPlayers().get(s).getChips();
            if (!e.startHand()) break;
            if (oppMix != null) {
                hardBrain.onHandStarted(e);
                easyBrain.onHandStarted(e);
                gto.onHandStarted(e);
            } else {
                if (shared != null) shared.onHandStarted(e);
                if (gto != null) gto.onHandStarted(e);
                for (BotBrain b : opps) if (b != null) b.onHandStarted(e);
            }
            BcCollector.feedHandStarted(featsModel, e);
            HandSeg seg = new HandSeg();
            int guard = 0;
            while (e.getPhase() != Phase.HAND_OVER && guard++ < 4000) {
                if (e.getPhase() == Phase.ADVANCE) { e.advanceStreet(); continue; }
                if (e.getPhase() == Phase.BETTING) {
                    int seat = e.getToAct();
                    if (seat < 0) break;
                    Action a;
                    if (isNn[seat]) {
                        double[] x = new double[Math.max(Features.D, Features.featureDimFor(net.in))];
                        Features.extract(e, seat, featsModel, x);
                        int ai = r.nextDouble() < explore ? net.sample(x, r) : net.argmax(x);
                        if (!gateOnly || (x.length > gateIdx && x[gateIdx] > 0.5)) {
                            seg.states.add(x);
                            seg.actions.add(ai);
                        }
                        a = Actions.toEngine(e, seat, ai);
                    } else if (oppMix != null) {
                        int k = seatKind[seat];
                        if (k == 0) a = hardBrain.decide(e, seat);
                        else if (k == 3) a = easyBrain.decide(e, seat);
                        else if (k == 2) a = gto.decide(e, seat);
                        else if (k == 4) a = maniacAction(e, seat);
                        else if (champion == null) a = hardBrain.decide(e, seat);
                        else {
                            double[] cx = new double[Features.featureDimFor(champion.in)];
                            Features.extract(e, seat, featsModel, cx);
                            a = Actions.toEngine(e, seat, champion.argmax(cx));
                        }
                    } else if (shared != null) {
                        a = shared.decide(e, seat);
                    } else if (gto != null) {
                        a = gto.decide(e, seat);
                    } else if (opps[seat] != null) {
                        a = opps[seat].decide(e, seat);
                    } else {
                        // 冠军 NN 座位：argmax，无探索，与 learner 共享特征模型。
                        double[] cx = new double[Features.featureDimFor(champion.in)];
                        Features.extract(e, seat, featsModel, cx);
                        a = Actions.toEngine(e, seat, champion.argmax(cx));
                    }
                    if (oppMix != null) {
                        hardBrain.observeAction(e, seat, a);
                        easyBrain.observeAction(e, seat, a);
                        gto.observeAction(e, seat, a);
                    } else if (shared != null) shared.observeAction(e, seat, a);
                    else if (gto != null) gto.observeAction(e, seat, a);
                    else {
                        for (BotBrain b : opps) if (b != null) b.observeAction(e, seat, a);
                    }
                    BcCollector.recordAction(featsModel, e, seat, a);
                    if (!e.applyAction(seat, a)) throw new IllegalStateException("illegal " + a);
                }
            }
            if (e.getPhase() != Phase.HAND_OVER) throw new IllegalStateException("hand stuck");
            double learnerNet = 0.0, tableNet = 0.0;
            int learnerInHand = 0, activeInHand = 0;
            for (int s = 0; s < table; s++) {
                PlayerState p = e.getPlayers().get(s);
                int after = p.getChips();
                double delta = after - before[s];
                tableNet += delta;
                if (isNn[s]) learnerNet += delta;
                if (p.getInHand()) {
                    activeInHand++;
                    if (isNn[s]) learnerInHand++;
                }
                // 淘汰：破产座位保持 0，下一手不再参与（不再补码）。
            }
            if (!seg.states.isEmpty() && learnerInHand > 0) {
                double adv = (learnerNet - tableNet * learnerInHand / Math.max(1, activeInHand))
                        / learnerInHand / BB;
                seg.rewardRawBb = adv;
                seg.rewardBb = Math.max(-REWARD_CLIP, Math.min(REWARD_CLIP, adv));
                traj.hands.add(seg);
            }
            played++;
        }
        return traj;
    }

    private static Action maniacAction(GameEngine e, int seat) {
        PlayerState p = e.getPlayers().get(seat);
        int maxTo = e.maxRaiseToFor(seat);
        if (maxTo > e.getCurrentBet()) return new Action.Raise(maxTo);
        int toCall = Math.max(0, e.getCurrentBet() - p.getStreetBet());
        return toCall > 0 ? Action.Call.INSTANCE : Action.Check.INSTANCE;
    }

    /** 按 oppMix=[hard, champ, gto, easy, maniac] 给每个非 learner 座位抽对手类型。 */
    private static void assignSeatKinds(Random r, int[] seatKind, boolean[] isNn, double[] mix) {
        for (int s = 0; s < seatKind.length; s++) {
            if (isNn[s]) { seatKind[s] = -1; continue; }
            double u = r.nextDouble();
            double acc = 0.0;
            int k = mix.length - 1;
            for (int i = 0; i < mix.length; i++) {
                acc += mix[i];
                if (u < acc) { k = i; break; }
            }
            seatKind[s] = k;
        }
    }

    public static void main(String[] args) throws Exception {
        File model = new File(args[0]);
        int seeds = Integer.parseInt(args[1]);
        int hands = Integer.parseInt(args[2]);
        int threads = Integer.parseInt(args[3]);
        double explore = Double.parseDouble(args[4]);
        long salt = Long.parseLong(args[5]);
        File out = new File(args[6]);
        String champPath = args.length > 7 ? args[7] : "-";
        double leagueHard = args.length > 8 ? Double.parseDouble(args[8]) : 0.6;
        double leagueChamp = args.length > 9 ? Double.parseDouble(args[9]) : 0.2;
        double gtoProb = args.length > 10 ? Double.parseDouble(args[10]) : 0.0;
        double lateProb = args.length > 11 ? Double.parseDouble(args[11]) : 0.5;
        String tablesCsv = args.length > 12 ? args[12] : "";
        int[] tables;
        if (tablesCsv.isEmpty()) {
            tables = DEFAULT_TABLES;
        } else {
            String[] parts = tablesCsv.split(",");
            tables = new int[parts.length];
            for (int i = 0; i < parts.length; i++) tables[i] = Integer.parseInt(parts[i].trim());
        }
        String startsCsv = args.length > 13 ? args[13] : "";
        int[] startChoices;
        if (startsCsv.isEmpty()) {
            startChoices = new int[] {START};
        } else {
            String[] parts = startsCsv.split(",");
            startChoices = new int[parts.length];
            for (int i = 0; i < parts.length; i++) startChoices[i] = Integer.parseInt(parts[i].trim());
        }
        String mixCsv = args.length > 14 ? args[14] : "";
        boolean gateOnly = args.length > 15 && args[15].equals("gate");
        double[] oppMix = null;
        if (!mixCsv.isEmpty()) {
            String[] parts = mixCsv.split(",");
            if (parts.length != 5) throw new IllegalArgumentException("oppMix must be hard,champ,gto,easy,maniac");
            oppMix = new double[5];
            double sum = 0;
            for (int i = 0; i < 5; i++) {
                oppMix[i] = Double.parseDouble(parts[i].trim());
                if (oppMix[i] < 0) throw new IllegalArgumentException("negative oppMix");
                sum += oppMix[i];
            }
            if (sum <= 0) throw new IllegalArgumentException("oppMix sum must be > 0");
            for (int i = 0; i < 5; i++) oppMix[i] /= sum;
        }
        if (leagueHard + leagueChamp + gtoProb > 1.0 + 1e-9) {
            throw new IllegalArgumentException("league probs sum > 1");
        }
        Mlp net = Mlp.deserialize(java.nio.file.Files.readAllBytes(model.toPath()));
        Mlp champion = champPath.isEmpty() || champPath.equals("-")
                ? null
                : Mlp.deserialize(java.nio.file.Files.readAllBytes(new File(champPath).toPath()));
        final Mlp champ = champion;
        final double lh = leagueHard, lc = leagueChamp, gp = gtoProb, lp = lateProb;
        final int[] tbs = tables;
        final int[] starts = startChoices;
        final double[] mix = oppMix;
        ExecutorService pool = Executors.newFixedThreadPool(Math.min(threads, seeds));
        List<Future<Traj>> fs = new ArrayList<>();
        for (int i = 0; i < seeds; i++) {
            final int idx = i;
            final boolean onEven = (idx & 1) == 0;
            fs.add(pool.submit(() -> one(idx, hands, net.copy(), champ, lh, lc, gp, lp, tbs,
                    starts, mix, onEven, explore, salt, gateOnly)));
        }
        List<Traj> trajs = new ArrayList<>();
        try { for (Future<Traj> f : fs) trajs.add(f.get()); }
        catch (Exception ex) { throw new RuntimeException(ex); }
        finally { pool.shutdownNow(); }

        int totalSteps = 0, totalHands = 0;
        double bbSum = 0, rawSum = 0;
        Map<Integer, Integer> tableHands = new TreeMap<>();
        try (DataOutputStream dos = new DataOutputStream(new BufferedOutputStream(new FileOutputStream(out)))) {
            dos.writeInt(trajs.size());
            for (Traj t : trajs) {
                dos.writeInt(t.hands.size());
                for (HandSeg seg : t.hands) {
                    dos.writeInt(seg.states.size());
                    for (int i = 0; i < seg.states.size(); i++) {
                        for (double v : seg.states.get(i)) dos.writeDouble(v);
                        dos.writeInt(seg.actions.get(i));
                    }
                    dos.writeDouble(seg.rewardBb);
                    totalSteps += seg.states.size();
                    bbSum += seg.rewardBb;
                    rawSum += seg.rewardRawBb;
                    totalHands++;
                }
            }
        }
        System.out.printf("multi rollout: seeds=%d hands=%d mean_bb=%.3f raw_bb=%.3f steps=%d league=%s(%.2f/%.2f/%.2f) late=%.2f tables=%s -> %s%n",
                seeds, totalHands, totalHands > 0 ? bbSum / totalHands : 0.0,
                totalHands > 0 ? rawSum / totalHands : 0.0, totalSteps,
                champion != null, leagueHard, leagueChamp, gtoProb, lateProb,
                Arrays.toString(tables), out);
    }
}
