package nn;

import com.hfq.holdem.engine.*;

import java.io.*;
import java.util.*;
import java.util.concurrent.*;

/**
 * RL 轨迹采集：网络策略 vs HARD/NORMAL 混合对手，导出 (state, action, reward) 给 Python 训练。
 *
 * <p>NN 座位自带 OpponentModel（喂全桌动作流），特征里带对手建模摘要 + MC equity，
 * 让 NN 能像 HARD 一样做针对性调整。
 *
 * <p>联盟模式（main 可选 args[8]=冠军模型路径，args[9]/[10]=HARD/冠军占比，默认 40/40）：每种子
 * 从对手池抽一种类型，余量归共享 NORMAL。冠军座位用 argmax 前向（无状态可跨线程共享，
 * 特征与 learner 共享同一 featsModel），让策略在「打自己」中持续进化，而不是只会剥削 HARD
 * 的固定习惯。
 *
 * <p>可选 args[11]=maniac 场景概率：以该概率让一个对手座位变成「能加注就全下」的疯子玩家，
 * 其余对手仍为共享 HARD；用于教 NN 利用对手建模识别高 VPIP/PFR 的全下型对手。
 * champion 缺省（或为 "-"）且 maniacProb=0 时为 legacy 纯对手模式，随机流与旧版逐位一致。
 *
 * <p>输出二进制（按手结算，信用分配到单手粒度）：
 * <pre>
 * int(trajs)
 * 每 traj:
 *   int(nHands)
 *   每手:
 *     int(nSteps)
 *     nSteps × (Features.D*double state + int action)
 *     double rewardBb   // 该手 NN 方相对收益（bb，已 clamp ±40）
 * </pre>
 *
 * <p>reward = NN 方净筹码 − 桌上人均 × 3，再换算成 bb；补码前计算，
 * 破产补码不计入盈亏。单手截断防止 all-in 极端回报主导梯度。
 */
public final class RlRollout {
    private static final long BASE_SEED = 20261216L;
    /** 联盟对手池默认配比（champion 非空时启用）：HARD / 冠军 NN 的抽取概率，余下归 NORMAL。 */
    public static final double LEAGUE_HARD = 0.4;
    public static final double LEAGUE_CHAMPION = 0.4;
    /** 单手回报截断（bb）。理论边界 ±300（3 座位 × 100bb）；设 40/100 会制造「送栈比稳健更优」的假目标——
     * 送栈策略的大额亏损被截断抬高、小 pots 照收，PPO 会忠实爬向疯子策略（实测坍缩到 -110bb/手）。 */
    public static final double REWARD_CLIP = 300.0;

    /** 单手段：该手的决策序列与收益。 */
    public static final class HandSeg {
        public final List<double[]> states = new ArrayList<>();
        public final List<Integer> actions = new ArrayList<>();
        public double rewardBb;    // 截断后（训练用，写进二进制）
        public double rewardRawBb; // 未截断（监控用）
    }

    public static final class Traj {
        public final List<HandSeg> hands = new ArrayList<>();
    }

    /** 疯子对手：能加注就全下，否则跟注/过牌。用于人类每手 all-in 的对抗样本。 */
    private static Action maniacAction(GameEngine e, int seat) {
        PlayerState p = e.getPlayers().get(seat);
        int maxTo = e.maxRaiseToFor(seat);
        if (maxTo > e.getCurrentBet()) return new Action.Raise(maxTo);
        int toCall = Math.max(0, e.getCurrentBet() - p.getStreetBet());
        return toCall > 0 ? Action.Call.INSTANCE : Action.Check.INSTANCE;
    }

    /** 单挑训练对手配比（champion 非空时）：HARD 50% / 冠军 25% / GTO 25%。 */
    public static final double HU_HARD = 0.50, HU_CHAMPION = 0.25, HU_GTO = 0.25;
    /** 单挑训练默认起始筹码（100BB）。 */
    public static final int HU_START = 2000;

    public static Traj one(int seedIdx, int hands, Mlp net, boolean nnOnEven,
                           double hardProb, double normalProb, double explore, long seedSalt,
                           Mlp champion, double leagueHard, double leagueChampion,
                           double maniacProb) {
        return one(seedIdx, hands, net, nnOnEven, hardProb, normalProb, explore, seedSalt,
                champion, leagueHard, leagueChampion, maniacProb, 0.0);
    }

    /**
     * @param gtoProb 联盟池里 CFR/GTO 对手的抽取概率（余量归 NORMAL）。0 时随机流与旧版逐位一致。
     */
    public static Traj one(int seedIdx, int hands, Mlp net, boolean nnOnEven,
                           double hardProb, double normalProb, double explore, long seedSalt,
                           Mlp champion, double leagueHard, double leagueChampion,
                           double maniacProb, double gtoProb) {
        return one(seedIdx, hands, net, nnOnEven, hardProb, normalProb, explore, seedSalt,
                champion, leagueHard, leagueChampion, maniacProb, gtoProb, 0.0, HU_START);
    }

    /**
     * @param huProb 每个种子以该概率改成 2 人单挑训练（只放 1 个 NN 座位）；0 时随机流与旧版逐位一致。
     * @param huStart 单挑起始筹码（默认 2000 = 100bb）。
     *
     * <p>单挑对手池固定为 HARD 50% / 冠军 25% / GTO 25%（余量 NORMAL）；这样既练对 HARD
     * 的稳健性，也练对冠军和 GTO 的针对性。6 人桌仍按 leagueHard/leagueChampion/gtoProb 抽。
     */
    public static Traj one(int seedIdx, int hands, Mlp net, boolean nnOnEven,
                           double hardProb, double normalProb, double explore, long seedSalt,
                           Mlp champion, double leagueHard, double leagueChampion,
                           double maniacProb, double gtoProb, double huProb, int huStart) {
        long seed = BASE_SEED + seedIdx * 1_000_003L + seedSalt;
        Random r = new Random(seed ^ 0xA5A5A5A5L);
        // huProb=0 时不消耗随机数，旧轨迹逐位不变。
        boolean headsUp = huProb > 0 && r.nextDouble() < huProb;
        int table = headsUp ? 2 : AbRunner.TABLE;
        int start = headsUp ? huStart : AbRunner.START;
        RoomConfig cfg = new RoomConfig(table, start, 10, AbRunner.BB,
                Difficulty.HARD, "P", "😎", 500);
        GameEngine e = new GameEngine(cfg, seed);
        // maniac 场景只用于 6 人桌；单挑不叠加 maniac，避免对手池过窄。
        boolean maniacScene = !headsUp && maniacProb > 0 && r.nextDouble() < maniacProb;
        // 联盟模式（champion 非空）：6 人桌每种子抽一次全桌统一对手类型；
        // 单挑只抽一个对手。0=HARD / 1=冠军 NN / 3=GTO / 2=NORMAL。
        boolean league = champion != null;
        int oppKind = 0;
        int huKind = 0;
        if (headsUp) {
            if (league) {
                double u = r.nextDouble();
                if (u < HU_HARD) huKind = 0;
                else if (u < HU_HARD + HU_CHAMPION) huKind = 1;
                else if (u < HU_HARD + HU_CHAMPION + HU_GTO) huKind = 3;
                else huKind = 2;
            }
        } else if (!maniacScene && league) {
            double u = r.nextDouble();
            if (u < leagueHard) oppKind = 0;
            else if (u < leagueHard + leagueChampion) oppKind = 1;
            else if (u < leagueHard + leagueChampion + gtoProb) oppKind = 3;
            else oppKind = 2;
        }
        // 座位：6 人桌 3 个 NN；单挑 1 个 NN（按种子轮换 SB/BB）。
        boolean[] isNn = new boolean[table];
        if (headsUp) {
            isNn[0] = nnOnEven;
            isNn[1] = !nnOnEven;
        } else {
            for (int s = 0; s < table; s++) isNn[s] = ((s & 1) == 0) == nnOnEven;
        }
        // maniac 场景：在非 NN 座位中按 seedIdx 轮换选一个，其余对手用共享 HARD。
        int maniacSeat = -1;
        if (maniacScene) {
            int k = Math.floorMod(seedIdx, table / 2);
            maniacSeat = nnOnEven ? (k * 2 + 1) : (k * 2);
        }
        // legacy 语义：hardProb >= 0.999 → 单一共享 HARD brain 服务所有对手座位（与 AbRunner
        // 评估口径一致，共享 brain 观察全桌动作并对 NN 建模，比独立 brain 难对付）；
        // 否则按座位混合 HARD/NORMAL 独立 brain（训练多样性用）。
        boolean sharedBrain = headsUp
                ? (huKind == 0 || huKind == 2)
                : (maniacScene || league || hardProb >= 0.999);
        BotBrain[] opps = new BotBrain[table];
        BotBrain shared;
        if (headsUp) {
            shared = sharedBrain
                    ? new BotBrain(huKind == 0 ? Difficulty.HARD : Difficulty.NORMAL,
                            seed ^ 0x5DEECE66DL, true, 511) : null;
        } else if (maniacScene) {
            shared = new BotBrain(Difficulty.HARD, seed ^ 0x5DEECE66DL, true, 511);
        } else if (league) {
            shared = (oppKind == 1 || oppKind == 3) ? null
                    : new BotBrain(oppKind == 0 ? Difficulty.HARD : Difficulty.NORMAL,
                            seed ^ 0x5DEECE66DL, true, 511);
        } else {
            shared = sharedBrain
                    ? new BotBrain(Difficulty.HARD, seed ^ 0x5DEECE66DL, true, 511) : null;
        }
        // GTO 对手：无状态（不做对手建模），全桌共享一个实例即可；种子由牌局种子派生。
        int kind = headsUp ? huKind : oppKind;
        GtoBrain gto = kind == 3 ? new GtoBrain(seed ^ 0x9E3779B97F4A7C15L) : null;
        // 6 人桌的独立 brain；单挑只有一个对手，由 shared/冠军/GTO 分支覆盖，不再建 opps。
        if (!headsUp) {
            for (int s = 0; s < table; s++) {
                if (!isNn[s] && !sharedBrain) {
                    double u = r.nextDouble();
                    Difficulty d = u < hardProb ? Difficulty.HARD : Difficulty.NORMAL;
                    opps[s] = new BotBrain(d, seed ^ (0x1234L * (s + 1)), true, 511);
                }
            }
        }
        // NN 视角的对手建模：喂全桌动作流，供特征提取。
        OpponentModel featsModel = new OpponentModel(false);
        Traj traj = new Traj();
        for (int h = 0; h < hands; h++) {
            int[] before = new int[table];
            for (int s = 0; s < table; s++) before[s] = e.getPlayers().get(s).getChips();
            if (!e.startHand()) break;
            if (shared != null) shared.onHandStarted(e);
            if (gto != null) gto.onHandStarted(e);
            for (BotBrain b : opps) if (b != null) b.onHandStarted(e);
            BcCollector.feedHandStarted(featsModel, e);
            HandSeg seg = new HandSeg();
            int guard = 0;
            while (e.getPhase() != Phase.HAND_OVER && guard++ < 4000) {
                if (e.getPhase() == Phase.ADVANCE) { e.advanceStreet(); continue; }
                if (e.getPhase() == Phase.BETTING) {
                    int seat = e.getToAct();
                    if (seat < 0) break;
                    Action a;
                    if (seat == maniacSeat) {
                        a = maniacAction(e, seat);
                    } else if (isNn[seat]) {
                        double[] x = new double[Features.D];
                        Features.extract(e, seat, featsModel, x);
                        int ai = r.nextDouble() < explore ? net.sample(x, r) : net.argmax(x);
                        seg.states.add(x); seg.actions.add(ai);
                        a = Actions.toEngine(e, seat, ai);
                    } else if (shared != null) {
                        a = shared.decide(e, seat);
                    } else if (gto != null) {
                        a = gto.decide(e, seat);
                    } else if (opps[seat] != null) {
                        a = opps[seat].decide(e, seat);
                    } else {
                        // 联盟冠军 NN 座位：argmax 无探索，与 learner 共享 featsModel。
                        double[] cx = new double[Features.D];
                        Features.extract(e, seat, featsModel, cx);
                        a = Actions.toEngine(e, seat, champion.argmax(cx));
                    }
                    // 对手 brain 观察全桌动作（含 NN）。共享 brain 每动作只记一次；
                    // 独立 brain 各记一次（与 AbRunner 单 brain 观察全桌同信息量）；
                    // 冠军座位（shared 与 opps 全空）无状态不观察，信息由 featsModel 承载。
                    if (shared != null) {
                        shared.observeAction(e, seat, a);
                    } else if (gto != null) {
                        gto.observeAction(e, seat, a);
                    } else {
                        for (BotBrain b : opps) if (b != null) b.observeAction(e, seat, a);
                    }
                    BcCollector.recordAction(featsModel, e, seat, a);
                    if (!e.applyAction(seat, a)) throw new IllegalStateException("illegal " + a);
                }
            }
            if (e.getPhase() != Phase.HAND_OVER) throw new IllegalStateException("hand stuck");
            double handNet = 0.0, tableNet = 0.0;
            for (int s = 0; s < table; s++) {
                PlayerState p = e.getPlayers().get(s);
                int after = p.getChips();
                double delta = after - before[s];
                if (after <= 0) p.setChips(start);
                tableNet += delta;
                if (isNn[s]) handNet += delta;
            }
            // 相对收益：网络方净筹码 − 桌上人均 × NN 座位数；补码前计算。
            double nnSeats = headsUp ? 1.0 : 3.0;
            double adv = handNet - tableNet * nnSeats / table;
            seg.rewardRawBb = adv / AbRunner.BB;
            seg.rewardBb = Math.max(-REWARD_CLIP, Math.min(REWARD_CLIP, seg.rewardRawBb));
            if (!seg.states.isEmpty()) traj.hands.add(seg);
        }
        return traj;
    }

    public static void main(String[] args) throws Exception {
        File model = new File(args[0]);
        int seeds = Integer.parseInt(args[1]);
        int hands = Integer.parseInt(args[2]);
        int threads = Integer.parseInt(args[3]);
        double hardProb = Double.parseDouble(args[4]);
        double explore = Double.parseDouble(args[5]);
        long salt = Long.parseLong(args[6]);
        File out = new File(args[7]);
        // 可选 args[8]：联盟冠军模型路径（空或 "-" 表示不启用联盟）。
        // 可选 args[9]/args[10]：联盟 HARD / 冠军占比（余量归标准）。占比和 > 1 视为配置错误。
        // 可选 args[11]：maniac 场景概率（一个对手座位每手 all-in）。
        // 可选 args[12]：GTO 对手占比（联盟池新增的一类）。
        // 可选 args[13]/args[14]：单挑训练占比（每个种子改 2 人桌）与单挑起始筹码。
        String champPath = args.length > 8 ? args[8] : "";
        Mlp champion = champPath.isEmpty() || champPath.equals("-")
                ? null
                : Mlp.deserialize(java.nio.file.Files.readAllBytes(new File(champPath).toPath()));
        double leagueHard = args.length > 9 ? Double.parseDouble(args[9]) : LEAGUE_HARD;
        double leagueChamp = args.length > 10 ? Double.parseDouble(args[10]) : LEAGUE_CHAMPION;
        double maniacProb = args.length > 11 ? Double.parseDouble(args[11]) : 0.0;
        double gtoProb = args.length > 12 ? Double.parseDouble(args[12]) : 0.0;
        double huProb = args.length > 13 ? Double.parseDouble(args[13]) : 0.0;
        int huStart = args.length > 14 ? Integer.parseInt(args[14]) : HU_START;
        if (huProb < 0.0 || huProb > 1.0) {
            throw new IllegalArgumentException("huProb out of range: " + huProb);
        }
        if (champion != null && leagueHard + leagueChamp + gtoProb > 1.0) {
            throw new IllegalArgumentException(
                    "league probs sum > 1: " + leagueHard + "+" + leagueChamp + "+" + gtoProb);
        }

        Mlp net = Mlp.deserialize(java.nio.file.Files.readAllBytes(model.toPath()));
        ExecutorService pool = Executors.newFixedThreadPool(Math.min(threads, seeds));
        List<Future<Traj>> fs = new ArrayList<>();
        for (int i = 0; i < seeds; i++) {
            final int idx = i;
            boolean onEven = (idx & 1) == 0;
            fs.add(pool.submit(() -> one(idx, hands, net.copy(), onEven, hardProb, 0.15, explore, salt,
                    champion, leagueHard, leagueChamp, maniacProb, gtoProb, huProb, huStart)));
        }
        List<Traj> trajs = new ArrayList<>();
        try { for (Future<Traj> f : fs) trajs.add(f.get()); }
        catch (Exception ex) { throw new RuntimeException(ex); }
        finally { pool.shutdownNow(); }

        int totalSteps = 0, totalHands = 0;
        double bbSum = 0.0, rawSum = 0.0;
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
        System.out.printf("rollout: seeds=%d hands=%d mean_bb=%.3f raw_bb=%.3f (clip ±%.0f) steps=%d league=%s(%.2f/%.2f/%.2f) hu=%.2f/%dbb maniac=%.2f -> %s%n",
                seeds, totalHands, totalHands > 0 ? bbSum / totalHands : 0.0,
                totalHands > 0 ? rawSum / totalHands : 0.0, REWARD_CLIP, totalSteps,
                champion != null, leagueHard, leagueChamp, gtoProb, huProb, huStart, maniacProb, out);
    }
}
