package nn;

import com.hfq.holdem.engine.Action;
import com.hfq.holdem.engine.GameEngine;
import com.hfq.holdem.engine.MonteCarlo;
import com.hfq.holdem.engine.PlayerState;
import com.hfq.holdem.engine.PreflopRanges;
import com.hfq.holdem.engine.Street;

import java.util.ArrayList;
import java.util.List;
import java.util.Random;

/**
 * CFR/GTO 风格参赛选手（工具侧，供自博弈联盟池与单挑评估使用）。
 *
 * <p>策略分三层：
 * <ul>
 *   <li><b>单挑短码（≤ {@link PushFoldCfr#MAX_BB}bb）</b>：直接用 CFR+ 求出的推/弃纳什均衡
 *       （{@link PushFoldCfr}），这是本机器人最「GTO」的部分；</li>
 *   <li><b>翻前深码/多人池</b>：按 {@link PreflopRanges} 的 169 手牌百分位 + 位置做
 *       开池/3bet/跟注/弃牌，频率固定、不针对对手（unexploitative 思路）；</li>
 *   <li><b>翻后</b>：蒙特卡洛胜率 + 底池赔率 + 按牌面/底池的混合频率下注（价值/诈唬），
 *       不做对手建模。</li>
 * </ul>
 *
 * <p>和 BotBrain 的区别：不读取对手 VPIP/弃牌率，也不做读牌 exploit；目标是一个
 * 平衡、可重复、有明确 GTO 来源的对手，用来给 NN 联盟池增加「不可剥削」压力。
 *
 * <p>确定性：所有随机决策用构造时种子派生的 {@link Random}，同一牌局序列逐位可复现；
 * 翻后胜率按局面哈希定种，同一局面永远同一估计。
 */
public final class GtoBrain {
    /** 翻后蒙特卡洛次数。 */
    private static final int MC_SIMS = 420;

    private final Random rng;
    private int trackedHand = -1;
    private Street trackedStreet = null;
    private int raisesThisStreet = 0;

    public GtoBrain(long seed) {
        this.rng = new Random(seed);
    }

    public void onHandStarted(GameEngine e) {
        trackedHand = e.getHandNumber();
        trackedStreet = e.getStreet();
        raisesThisStreet = 0;
    }

    public void observeAction(GameEngine e, int seat, Action action) {
        if (e.getHandNumber() != trackedHand || e.getStreet() != trackedStreet) {
            trackedHand = e.getHandNumber();
            trackedStreet = e.getStreet();
            raisesThisStreet = 0;
        }
        if (action instanceof Action.Raise) raisesThisStreet++;
    }

    public Action decide(GameEngine e, int seat) {
        PlayerState p = e.getPlayers().get(seat);
        if (!p.getInHand() || p.getFolded() || p.getAllIn()) return Action.Fold.INSTANCE;
        if (e.getStreet() == Street.PREFLOP) {
            List<PlayerState> opps = liveOpponents(e, seat);
            if (opps.size() == 1) return headsUpPreflop(e, seat, p, opps.get(0));
            return multiwayPreflop(e, seat, p, opps);
        }
        return postflop(e, seat, p);
    }

    // ------------------------------------------------------------- 翻前

    private Action headsUpPreflop(GameEngine e, int seat, PlayerState p, PlayerState opp) {
        int bb = e.getBigBlind();
        int toCall = Math.max(0, e.getCurrentBet() - p.getStreetBet());
        int maxTo = e.maxRaiseToFor(seat);
        boolean canRaise = maxTo > e.getCurrentBet();
        double pct = PreflopRanges.INSTANCE.percentile(p.getHole());
        int cls = PreflopRanges.INSTANCE.classIndex(p.getHole());
        double effBb = Math.min(p.getChips() + p.getStreetBet(),
                opp.getChips() + opp.getStreetBet()) / (double) bb;
        boolean heroSb = p.getSeat() == sbSeat(e);

        // 单挑短码：CFR 推/弃均衡。
        if (effBb <= PushFoldCfr.MAX_BB + 0.5) {
            int depth = (int) Math.round(effBb);
            if (heroSb && e.getCurrentBet() == bb && toCall > 0) {
                double push = PushFoldCfr.sbPushFreq(depth, cls);
                if (canRaise && rng.nextDouble() < push) return new Action.Raise(maxTo);
                return Action.Fold.INSTANCE;
            }
            if (!heroSb) {
                boolean facingPush = opp.getAllIn() && e.getCurrentBet() > bb;
                if (facingPush) {
                    double call = PushFoldCfr.bbCallFreq(depth, cls);
                    if (rng.nextDouble() < call) return Action.Call.INSTANCE;
                    return Action.Fold.INSTANCE;
                }
                if (toCall <= 0) return Action.Check.INSTANCE; // SB 溜入
            }
        }

        // 深码单挑：宽开池 + 3bet/4bet 分层。
        if (heroSb) {
            if (e.getCurrentBet() == bb && toCall > 0) {
                if (canRaise && pct >= 0.25) return openRaise(e, seat, 2.5);
                return Action.Fold.INSTANCE;
            }
            // 面对 BB 的 3bet。
            if (canRaise && pct >= 0.90 && rng.nextDouble() < 0.55) return threeBet(e, seat, 2.2);
            if (pct >= 0.60) return Action.Call.INSTANCE;
            return Action.Fold.INSTANCE;
        }
        // BB。
        if (toCall <= 0) {
            if (canRaise && pct >= 0.60 && rng.nextDouble() < 0.45) return openRaise(e, seat, 3.0);
            return Action.Check.INSTANCE;
        }
        if (canRaise && pct >= 0.86 && rng.nextDouble() < 0.60) return threeBet(e, seat, 3.0);
        if (pct >= 0.45) return Action.Call.INSTANCE;
        return Action.Fold.INSTANCE;
    }

    private Action multiwayPreflop(GameEngine e, int seat, PlayerState p, List<PlayerState> opps) {
        int bb = e.getBigBlind();
        int toCall = Math.max(0, e.getCurrentBet() - p.getStreetBet());
        int maxTo = e.maxRaiseToFor(seat);
        boolean canRaise = maxTo > e.getCurrentBet();
        double pct = PreflopRanges.INSTANCE.percentile(p.getHole());
        int opponents = opps.size();
        double effBb = (p.getChips() + p.getStreetBet()) / (double) bb;

        // 短码推/弃（多人池收紧阈值）。
        if (effBb <= 10.0) {
            double pushPct = opponents <= 1 ? 0.42 : opponents == 2 ? 0.60
                    : opponents == 3 ? 0.70 : 0.78;
            if (canRaise && pct >= pushPct) return new Action.Raise(maxTo);
            if (toCall <= 0) return Action.Check.INSTANCE;
            if (pct >= pushPct - 0.15 && toCall <= p.getChips() * 0.35) return Action.Call.INSTANCE;
            return Action.Fold.INSTANCE;
        }

        int raises = Math.max(raisesThisStreet, e.getCurrentBet() > bb ? 1 : 0);
        boolean isBb = p.getSeat() == bbSeat(e);
        boolean isSb = p.getSeat() == sbSeat(e);
        int actorsAfter = preflopActorsAfter(e, seat);
        boolean inPosition = isSb || isBb; // 粗略：盲注位翻后通常先行动，这里只用于范围微调

        if (raises == 0) {
            if (isBb && toCall <= 0) {
                if (canRaise && pct >= 0.85 && rng.nextDouble() < 0.45) return openRaise(e, seat, 3.0);
                return Action.Check.INSTANCE;
            }
            double openPct = PreflopRanges.INSTANCE.openThreshold(actorsAfter);
            if (canRaise && pct >= openPct && rng.nextDouble() < 0.90) return openRaise(e, seat, 3.0);
            if (toCall <= 0) return Action.Check.INSTANCE;
            return Action.Fold.INSTANCE;
        }

        if (raises == 1) {
            double threeBetPct = PreflopRanges.INSTANCE.threeBetThreshold(0.55);
            double callPct = PreflopRanges.INSTANCE.callThreshold(
                    actorsAfter, isSb, isBb, inPosition);
            if (canRaise && pct >= threeBetPct && rng.nextDouble() < 0.80) return threeBet(e, seat, 3.0);
            if (pct >= callPct) return Action.Call.INSTANCE;
            if (isBb && toCall <= bb * 2 && pct >= 0.42) return Action.Call.INSTANCE;
            return Action.Fold.INSTANCE;
        }

        if (canRaise && pct >= PreflopRanges.INSTANCE.fourBetThreshold()
                && rng.nextDouble() < 0.55) return threeBet(e, seat, 2.2);
        if (pct >= 0.93) return Action.Call.INSTANCE;
        if (toCall <= p.getChips() / 8 && pct >= 0.78) return Action.Call.INSTANCE;
        return Action.Fold.INSTANCE;
    }

    // ------------------------------------------------------------- 翻后

    private Action postflop(GameEngine e, int seat, PlayerState p) {
        int pot = e.getPot();
        int toCall = Math.max(0, e.getCurrentBet() - p.getStreetBet());
        int maxTo = e.maxRaiseToFor(seat);
        boolean canRaise = maxTo > e.getCurrentBet();
        int opponents = liveOpponents(e, seat).size();
        double equity = equity(e, seat, p, opponents);
        double potOdds = toCall > 0 ? toCall / (double) (pot + toCall) : 0.0;
        double fair = 1.0 / (opponents + 1);
        double strong = opponents <= 1 ? 0.66 : Math.max(0.56, fair * 2.4);
        double medium = fair * 1.25;
        double weak = fair * 0.85;

        if (toCall > 0) {
            // 有位置/赔率支持就跟；强牌按频率加注。
            double margin = 0.20 + 0.06 * Math.max(0, opponents - 1);
            if (equity >= potOdds + margin) {
                if (canRaise && equity >= Math.max(strong, 0.70) && rng.nextDouble() < 0.55) {
                    return raiseBy(e, seat, 0.75);
                }
                return Action.Call.INSTANCE;
            }
            // 接近赔率的抓诈唬，小频率（多人池更低）。
            if (equity >= potOdds - 0.02 && rng.nextDouble() < 0.12 / opponents) {
                return Action.Call.INSTANCE;
            }
            return Action.Fold.INSTANCE;
        }

        // 无人下注：价值/诈唬混合（频率随对手数衰减）。
        if (equity >= strong) {
            if (canRaise && rng.nextDouble() < 0.70) return raiseBy(e, seat, 0.65);
            return Action.Check.INSTANCE;
        }
        if (equity <= weak) {
            if (canRaise && rng.nextDouble() < 0.06 / opponents) return raiseBy(e, seat, 0.60);
            return Action.Check.INSTANCE;
        }
        if (equity >= medium && canRaise && rng.nextDouble() < 0.25 / opponents) {
            return raiseBy(e, seat, 0.55);
        }
        if (canRaise && rng.nextDouble() < 0.06 / opponents) return raiseBy(e, seat, 0.55);
        return Action.Check.INSTANCE;
    }

    private double equity(GameEngine e, int seat, PlayerState p, int opponents) {
        if (opponents <= 0) return 1.0;
        int h = 7777;
        for (int c : p.getHole()) h = h * 31 + c;
        for (int c : e.getBoard()) h = h * 31 + c;
        int toCall = Math.max(0, e.getCurrentBet() - p.getStreetBet());
        h ^= (toCall * 31) ^ (e.getCurrentBet() * 17) ^ (e.getHandNumber() * 131) ^ (seat * 17);
        kotlin.random.Random kr = kotlin.random.RandomKt.Random(h);
        return new MonteCarlo(kr).equity(p.getHole(), e.getBoard(), opponents, MC_SIMS, null);
    }

    // ------------------------------------------------------------- 工具

    private List<PlayerState> liveOpponents(GameEngine e, int seat) {
        List<PlayerState> out = new ArrayList<>();
        for (PlayerState q : e.getPlayers()) {
            if (q.getSeat() != seat && q.getInHand() && !q.getFolded()) out.add(q);
        }
        return out;
    }

    /** 翻前身后还要行动的玩家数（粗略：从英雄下一位数到 BB，跳过已弃牌/全下）。 */
    private int preflopActorsAfter(GameEngine e, int seat) {
        List<PlayerState> ps = e.getPlayers();
        int n = ps.size();
        int count = 0;
        for (int k = 1; k < n; k++) {
            PlayerState q = ps.get((seat + k) % n);
            if (!q.getInHand() || q.getFolded() || q.getAllIn()) continue;
            if (q.getSeat() == bbSeat(e)) break; // 到 BB 为止
            count++;
        }
        return count;
    }

    private int sbSeat(GameEngine e) {
        List<PlayerState> ps = e.getPlayers();
        int alive = 0;
        for (PlayerState q : ps) if (q.getInHand()) alive++;
        if (alive == 2) return e.getDealerSeat();
        return nextInHand(e, e.getDealerSeat());
    }

    private int bbSeat(GameEngine e) {
        return nextInHand(e, sbSeat(e));
    }

    private int nextInHand(GameEngine e, int from) {
        List<PlayerState> ps = e.getPlayers();
        int n = ps.size();
        for (int k = 1; k <= n; k++) {
            PlayerState q = ps.get((from + k) % n);
            if (q.getInHand()) return q.getSeat();
        }
        return -1;
    }

    /** 翻前开池：目标为 bbMult 个大盲。 */
    private Action openRaise(GameEngine e, int seat, double bbMult) {
        return raiseToChips(e, seat, (int) Math.round(bbMult * e.getBigBlind()));
    }

    /** 翻前再加注：目标为当前注的 mult 倍。 */
    private Action threeBet(GameEngine e, int seat, double mult) {
        return raiseToChips(e, seat, (int) Math.round(e.getCurrentBet() * mult));
    }

    private Action raiseToChips(GameEngine e, int seat, int target) {
        PlayerState p = e.getPlayers().get(seat);
        int bb = e.getBigBlind();
        int minTo = e.minRaiseToFor(seat);
        int maxTo = e.maxRaiseToFor(seat);
        int rounded = ((target + bb / 2) / bb) * bb;
        rounded = Math.max(minTo, Math.min(maxTo, rounded));
        if (rounded <= e.getCurrentBet()) {
            int toCall = Math.max(0, e.getCurrentBet() - p.getStreetBet());
            return toCall > 0 ? Action.Call.INSTANCE : Action.Check.INSTANCE;
        }
        return new Action.Raise(rounded);
    }

    /** 翻后按「跟注后底池」的比例加注；自动 clamp 到合法范围。 */
    private Action raiseBy(GameEngine e, int seat, double frac) {
        PlayerState p = e.getPlayers().get(seat);
        int bb = e.getBigBlind();
        int pot = e.getPot();
        int toCall = Math.max(0, e.getCurrentBet() - p.getStreetBet());
        int minTo = e.minRaiseToFor(seat);
        int maxTo = e.maxRaiseToFor(seat);
        int raw = e.getCurrentBet() + Math.max(bb, (int) Math.round(frac * (pot + toCall)));
        int target = ((raw + bb / 2) / bb) * bb;
        if (target <= e.getCurrentBet()) target = minTo;
        target = Math.max(minTo, Math.min(maxTo, target));
        if (target <= e.getCurrentBet()) {
            return toCall > 0 ? Action.Call.INSTANCE : Action.Check.INSTANCE;
        }
        return new Action.Raise(target);
    }
}
