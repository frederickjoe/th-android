package nn;

import com.hfq.holdem.engine.CardUtil;
import com.hfq.holdem.engine.ExploitProfile;
import com.hfq.holdem.engine.BoardTexture;
import com.hfq.holdem.engine.GameEngine;
import com.hfq.holdem.engine.HandAnalyzer;
import com.hfq.holdem.engine.HandEvaluator;
import com.hfq.holdem.engine.HandRead;
import com.hfq.holdem.engine.MonteCarlo;
import com.hfq.holdem.engine.OpponentModel;
import com.hfq.holdem.engine.Phase;
import com.hfq.holdem.engine.PlayerState;
import com.hfq.holdem.engine.PreflopRanges;
import com.hfq.holdem.engine.Street;

import java.util.List;

/**
 * 把引擎局面编码成定长向量。纯查表/整数运算，不跑蒙特卡洛，训练时足够快；
 * 端上推理用 Kotlin 复刻同一套编码。
 *
 * <p>维度固定为 {@link #D}=153：前 64 维是牌局本体，64-79 是对手建模摘要
 * （HARD 决策依赖 OpponentModel 的读牌，特征里没有这些量 NN 永远学不到针对性），
 * 80-83 是蒙特卡洛 equity（HARD 翻后决策的核心信号，静态牌力学不出听牌/半诈唬）。
 * 122-152 是 v4 追加的花色/听牌/牌面纹理特征（append-only，前 122 维逐位不变）。
 * 改动维度必须同步端上实现与权重第一维。
 */
public final class Features {
    public static final int D = 153;
    /** 桌型门控模型：153 维基础特征 + 8 维本桌总座位数 one-hot（2..9），共 161 维。 */
    public static final int GATED_D = 161;
    /** 过牌后小注抓鸡门控模型：161 + 1 维场景指示 + 161 维复制特征 + 3 维末次下注者统计 = 326 维。 */
    public static final int GATED_V2_D = 326;
    /** 大注防守门控模型：326 + 1 维场景指示 + 161 维复制特征 + 3 维末次下注者统计 = 491 维。 */
    public static final int GATED_V3_D = 491;
    /** check-raise 门控模型：491 + 1 门控指示（已过牌后面对首次下注）+ 161 复制特征 + 3 统计 = 656 维。 */
    public static final int GATED_V4_D = 656;
    /** 抓鸡门控触发阈值：末次下注者的翻后过牌后偷池频率（收缩后）>= 该值才激活 326 维适配器。 */
    public static final double CATCH_GATE_MIN_RATE = 0.6;
    /** 牌局本体维度（对手特征从这开始）。 */
    public static final int CORE = 64;
    /** MC 模拟次数：采样/推理都要跑，300 次估计标准差约 ±2.8%。 */
    public static final int MC_SIMS = 300;

    /**
     * v2 特征（2026-12-17）：在 v1 的 84 维之后追加 38 维（84-121），前 84 维逐位不变——
     * 旧模型（ppo_v2 等 84 维网络）读新向量时只取前 84 维，行为完全不变（append-only 演进）。
     * - 84-113：逐座位对手块，5 槽 × 6 维（相对座位序 (seat+k+1)%n，超出人数的槽全 0，
     *   槽首为 active 门控位）：active / vpip / pfr / 分街道弃牌率 / 激进度 / 手数
     * - 114-121：本街道动作历史：加注数 / 跟注数 / 弃牌数 / 对手最大街注(bb) /
     *   上次加注者在局 / 在局全下数 / 我已行动 / 街注占底池比
     *
     * <p>v4 特征（花色与听牌）：在 122 维之后追加 31 维（122-152），前 122 维逐位不变。
     * - 122-125：较大底牌花色 one-hot（黑桃/红桃/方块/梅花）
     * - 126-129：较小底牌花色 one-hot
     * - 130-133：公共牌四种花色张数 /5
     * - 134-138：牌面纹理 paired / monotone / twoTone / connected / wetness
     * - 139-152：HandAnalyzer 读牌（topPair / overpair / strongMade / relativeStrength /
     *   flushDraw / nutFlushDraw / openEnded / gutshot / straightDraw / comboDraw /
     *   overcards / outs / blockerScore / vulnerable）
     */
    public static final String[] FEATURE_NAMES = {
        "bias", "pot_bb", "tocall_bb", "stack_bb", "pot_odds", "spr",
        "curbet_bb", "minraise_bb", "opponents", "active_frac",
        "preflop_pct", "hole_hi", "hole_lo", "hole_gap", "suited",
        "board_size", "board_hi", "board_pairs", "made_cat", "made_strength",
        "pos_after", "is_sb", "is_bb", "in_position", "flop", "turn", "river",
        "tocall_ge_halfstack", "pot_ge_stack", "lastagg_self", "lastagg_bb",
        "folded_frac", "allin_frac", "acted_frac", "my_committed_frac",
        "pot_commit_ratio", "board0", "board1", "board2", "board3", "board4",
        "rank2", "rank3", "rank4", "rank5", "rank6", "rank7", "rank8",
        "rank9", "rankT", "rankJ", "rankQ", "rankK", "rankA",
        "max_opp_stack_bb", "min_opp_stack_bb", "avg_opp_committed_bb",
        "opp_raised", "limpers", "one", "half", "tocall_per_stack",
        "raise_avail", "sqrt_pot_bb",
        // ---- 对手建模摘要（64-79）----
        "opp_avg_vpip", "opp_max_vpip", "opp_min_vpip", "opp_avg_pfr",
        "opp_avg_fold_street", "opp_avg_fold_overall", "opp_avg_aggression",
        "exploit_fold", "exploit_bluff", "exploit_value", "exploit_call",
        "opp_avg_hands", "opp_frac_loose", "opp_frac_tight",
        "last_raiser_vpip", "my_vpip",
        "mc_equity", "mc_equity_minus_odds", "mc_equity_hu", "mc_valid",
        // ---- 逐座位对手块（84-113，5 槽 × 6 维）----
        "opp0_active", "opp0_vpip", "opp0_pfr", "opp0_fold_street", "opp0_aggr", "opp0_hands",
        "opp1_active", "opp1_vpip", "opp1_pfr", "opp1_fold_street", "opp1_aggr", "opp1_hands",
        "opp2_active", "opp2_vpip", "opp2_pfr", "opp2_fold_street", "opp2_aggr", "opp2_hands",
        "opp3_active", "opp3_vpip", "opp3_pfr", "opp3_fold_street", "opp3_aggr", "opp3_hands",
        "opp4_active", "opp4_vpip", "opp4_pfr", "opp4_fold_street", "opp4_aggr", "opp4_hands",
        // ---- 本街道动作历史（114-121）----
        "street_raises", "street_calls", "street_folds", "max_opp_streetbet_bb",
        "last_aggr_active", "active_allin", "me_has_acted", "street_pot_frac",
        // ---- 花色 / 听牌 / 牌面纹理（122-152，v4 追加）----
        "hole_hi_suit_s", "hole_hi_suit_h", "hole_hi_suit_d", "hole_hi_suit_c",
        "hole_lo_suit_s", "hole_lo_suit_h", "hole_lo_suit_d", "hole_lo_suit_c",
        "board_suit_s", "board_suit_h", "board_suit_d", "board_suit_c",
        "board_paired", "board_monotone", "board_two_tone", "board_connected", "board_wetness",
        "top_pair", "overpair", "strong_made", "relative_strength",
        "flush_draw", "nut_flush_draw", "open_ended", "gutshot", "straight_draw", "combo_draw",
        "overcards", "outs", "blocker_score", "vulnerable",
    };

    static {
        if (FEATURE_NAMES.length != D) {
            throw new IllegalStateException("feature names != D");
        }
    }

    private Features() {}

    /**
     * @param e 引擎（必须处于 BETTING 且 toAct==seat）
     * @param seat 决策座位
     * @param model 决策座位视角的对手建模；null 时用中性先验
     * @param out 长度 >= D 的输出数组
     */
    /** 按模型输入维度选择特征分配长度：153 / 161 / 326 / 491。 */
    public static int featureDimFor(int netIn) {
        if (netIn > GATED_V3_D) return GATED_V4_D;
        if (netIn > GATED_V2_D) return GATED_V3_D;
        if (netIn > GATED_D) return GATED_V2_D;
        if (netIn > D) return GATED_D;
        return D;
    }

    public static void extract(GameEngine e, int seat, OpponentModel model, double[] out) {
        extractCore(e, seat, out);
        extractOpponents(e, seat, model, out);
        extractHandStructure(e, seat, out);
        if (out.length >= GATED_D) {
            for (int i = D; i < GATED_D; i++) out[i] = 0.0;
            int table = e.getPlayers().size();
            out[D + Math.max(0, Math.min(7, table - 2))] = 1.0;
        }
        if (out.length >= GATED_V2_D) {
            for (int i = GATED_D; i < GATED_V2_D; i++) out[i] = 0.0;
            if (catchGate(e, seat, model)) {
                out[GATED_D] = 1.0;
                for (int i = 0; i < GATED_D; i++) out[GATED_D + 1 + i] = out[i];
                int la = e.getLastAggressor();
                if (la >= 0) {
                    out[GATED_D + 1 + GATED_D] = model != null ? model.probeRate(la) : 0.33;
                    out[GATED_D + 2 + GATED_D] = model != null ? model.pfr(la) : 0.10;
                    out[GATED_D + 3 + GATED_D] = model != null ? model.aggression(la) : 0.35;
                }
            }
        }
        if (out.length >= GATED_V3_D) {
            for (int i = GATED_V2_D; i < GATED_V3_D; i++) out[i] = 0.0;
            if (probeDefenseGate(e, seat)) {
                out[GATED_V2_D] = 1.0;
                for (int i = 0; i < GATED_D; i++) out[GATED_V2_D + 1 + i] = out[i];
                int la = e.getLastAggressor();
                if (la >= 0) {
                    out[GATED_V2_D + 1 + GATED_D] = model != null ? model.probeRate(la) : 0.33;
                    out[GATED_V2_D + 2 + GATED_D] = model != null ? model.pfr(la) : 0.10;
                    out[GATED_V2_D + 3 + GATED_D] = model != null ? model.aggression(la) : 0.35;
                }
            }
        }
        if (out.length >= GATED_V4_D) {
            for (int i = GATED_V3_D; i < GATED_V4_D; i++) out[i] = 0.0;
            if (checkRaiseGate(e, seat)) {
                out[GATED_V3_D] = 1.0;
                for (int i = 0; i < GATED_D; i++) out[GATED_V3_D + 1 + i] = out[i];
                int la = e.getLastAggressor();
                if (la >= 0) {
                    out[GATED_V3_D + 1 + GATED_D] = model != null ? model.probeRate(la) : 0.33;
                    out[GATED_V3_D + 2 + GATED_D] = model != null ? model.pfr(la) : 0.10;
                    out[GATED_V3_D + 3 + GATED_D] = model != null ? model.aggression(la) : 0.35;
                }
            }
        }
    }

    public static boolean checkRaiseGate(GameEngine e, int seat) {
        return checkRaiseExecuteContext(e, seat);
    }

    public static boolean checkRaiseExecuteContext(GameEngine e, int seat) {
        if (e.getStreet() == Street.PREFLOP) return false;
        PlayerState p = e.getPlayers().get(seat);
        if (!p.getInHand() || p.getFolded() || p.getAllIn()) return false;
        if (!p.getCheckedThisStreet() || p.getStreetBet() != 0) return false;
        if (e.getCurrentBet() <= 0 || Math.max(0, e.getCurrentBet() - p.getStreetBet()) <= 0) return false;
        int active = 0, raises = 0;
        for (PlayerState q : e.getPlayers()) {
            if (q.getSeat() != seat && q.getInHand() && !q.getFolded()) active++;
            if (q.getHasActed() && isRaiseAct(q.getLastAction())) raises++;
        }
        return active >= 1 && active <= 2 && raises <= 1;
    }

    /** 大注防守门控：翻后面对本街首个下注（含过牌后反打），下注额超过下注前底池（即跟注额 > 行动后底池的一半）。 */
    public static boolean probeDefenseGate(GameEngine e, int seat) {
        return largeFirstBetContext(e, seat);
    }

    public static boolean largeFirstBetContext(GameEngine e, int seat) {
        if (e.getStreet() == Street.PREFLOP) return false;
        PlayerState p = e.getPlayers().get(seat);
        int toCall = Math.max(0, e.getCurrentBet() - p.getStreetBet());
        if (toCall <= 0) return false;
        int pot = e.getPot();
        if (pot <= 0) return false;
        if ((long) toCall * 2L <= (long) pot) return false;
        int raises = 0;
        for (PlayerState q : e.getPlayers()) {
            if (q.getHasActed() && isRaiseAct(q.getLastAction())) raises++;
        }
        return raises <= 1;
    }

    /** 抓鸡门控：小注首次下注 + 末次下注者历史过牌后偷池频率高（识别爱偷鸡/松凶对手）。 */
    public static boolean catchGate(GameEngine e, int seat, OpponentModel model) {
        if (!smallFirstBetContext(e, seat)) return false;
        int la = e.getLastAggressor();
        if (la < 0) return false;
        if (model == null) return true;
        return model.probeRate(la) >= CATCH_GATE_MIN_RATE;
    }

    /** 翻后面对本街首个下注且跟注不超过底池一半（小注/约 1/3~满池）时为 true。 */
    public static boolean smallFirstBetContext(GameEngine e, int seat) {
        if (e.getStreet() == Street.PREFLOP) return false;
        PlayerState p = e.getPlayers().get(seat);
        int toCall = Math.max(0, e.getCurrentBet() - p.getStreetBet());
        if (toCall <= 0) return false;
        int pot = e.getPot();
        if (pot <= 0 || (long) toCall * 2L > (long) pot) return false;
        int raises = 0;
        for (PlayerState q : e.getPlayers()) {
            if (q.getHasActed() && isRaiseAct(q.getLastAction())) raises++;
        }
        return raises <= 1;
    }

    /** 兼容旧签名：无对手建模，对手特征全用中性先验。 */
    public static void extract(GameEngine e, int seat, double[] out) {
        extract(e, seat, null, out);
    }

    private static void extractCore(GameEngine e, int seat, double[] out) {
        java.util.Arrays.fill(out, 0, CORE, 0.0);
        PlayerState p = e.getPlayers().get(seat);
        int bb = e.getBigBlind();
        int pot = e.getPot();
        int toCall = Math.max(0, e.getCurrentBet() - p.getStreetBet());
        int stack = p.getChips();
        int minTo = e.minRaiseToFor(seat);
        int maxTo = e.maxRaiseToFor(seat);

        out[0] = 1.0;
        out[1] = pot / (double) bb;
        out[2] = toCall / (double) bb;
        out[3] = stack / (double) bb;
        out[4] = toCall / (double) (pot + toCall + 1);
        out[5] = pot > 0 ? Math.min(8.0, stack / (double) pot) : 8.0; // SPR capped
        out[6] = e.getCurrentBet() / (double) bb;
        out[7] = (minTo - p.getStreetBet()) / (double) bb;
        out[27] = toCall >= stack * 0.5 && stack > 0 ? 1.0 : 0.0;
        out[28] = pot >= Math.max(1, stack) ? 1.0 : 0.0;
        out[61] = stack > 0 ? Math.min(1.0, toCall / (double) stack) : 1.0;
        out[62] = maxTo > e.getCurrentBet() ? 1.0 : 0.0;
        out[63] = Math.sqrt(pot / (double) bb);

        int opponents = 0, active = 0, folded = 0, allin = 0, acted = 0;
        int maxOppStack = 0, minOppStack = Integer.MAX_VALUE, committedSum = 0;
        int oppRaised = 0, limpers = 0;
        for (PlayerState q : e.getPlayers()) {
            if (q.getSeat() == seat) continue;
            opponents++;
            maxOppStack = Math.max(maxOppStack, q.getChips());
            minOppStack = Math.min(minOppStack, q.getChips());
            committedSum += q.getTotalCommitted();
            if (q.getInHand() && !q.getFolded()) active++;
            if (q.getFolded()) folded++;
            if (q.getAllIn()) allin++;
            if (q.getHasActed()) acted++;
            String act = q.getLastAction();
            if (isRaiseAct(act)) oppRaised++;
            if (q.getInHand() && !q.getFolded() && q.getHasActed() && q.getStreetBet() == bb) limpers++;
        }
        out[8] = opponents / 5.0;
        out[9] = active / 5.0;
        out[31] = folded / 5.0;
        out[32] = allin / 5.0;
        out[33] = acted / 5.0;
        out[54] = maxOppStack / (double) bb;
        out[55] = minOppStack == Integer.MAX_VALUE ? 0.0 : minOppStack / (double) bb;
        out[56] = committedSum / (double) (bb * Math.max(1, opponents));
        out[57] = oppRaised / 5.0;
        out[58] = limpers / 5.0;
        out[59] = 1.0;
        out[60] = 0.5;

        int[] hole = p.getHole();
        double pct = 0.0;
        if (hole.length == 2) {
            int r0 = CardUtil.INSTANCE.rank(hole[0]), r1 = CardUtil.INSTANCE.rank(hole[1]);
            int hi = Math.max(r0, r1), lo = Math.min(r0, r1);
            pct = PreflopRanges.INSTANCE.percentile(hole);
            out[10] = pct;
            out[11] = (hi - 2) / 12.0;
            out[12] = (lo - 2) / 12.0;
            out[13] = (hi - lo) / 12.0;
            out[14] = CardUtil.INSTANCE.suit(hole[0]) == CardUtil.INSTANCE.suit(hole[1]) ? 1.0 : 0.0;
            out[41 + (r0 - 2)] += 0.5;
            out[41 + (r1 - 2)] += 0.5;
            out[34] = p.getTotalCommitted() / (double) Math.max(1, p.getTotalCommitted() + stack);
        }
        out[35] = pot / (double) Math.max(1, pot + p.getTotalCommitted());

        java.util.List<Integer> board = e.getBoard();
        out[15] = board.size() / 5.0;
        int boardHi = 0;
        int[] rankCount = new int[13];
        for (int i = 0; i < board.size() && i < 5; i++) {
            int r = CardUtil.INSTANCE.rank(board.get(i));
            out[36 + i] = (r - 2) / 12.0;
            boardHi = Math.max(boardHi, r);
            rankCount[r - 2]++;
            out[41 + (r - 2)] += 0.3;
        }
        out[16] = boardHi == 0 ? 0.0 : (boardHi - 2) / 12.0;
        int pairs = 0;
        for (int c : rankCount) if (c >= 2) pairs++;
        out[17] = pairs / 3.0;

        if (hole.length == 2 && !board.isEmpty()) {
            int[] cards = new int[hole.length + board.size()];
            System.arraycopy(hole, 0, cards, 0, hole.length);
            for (int i = 0; i < board.size(); i++) cards[hole.length + i] = board.get(i);
            int score = HandEvaluator.INSTANCE.score(cards);
            out[18] = HandEvaluator.INSTANCE.category(score) / 8.0;
            out[19] = Math.min(1.0, (score & 0xFFFFF) / 140000.0);
        } else {
            out[18] = 0.0;
            out[19] = pct;
        }

        int n = e.getPlayers().size();
        int dealer = e.getDealerSeat();
        int[] blinds = blindSeats(e, n, dealer);
        int sb = blinds[0], bbSeat = blinds[1];
        int actorsAfter = ((dealer - seat) % n + n) % n;
        out[20] = actorsAfter / (double) n;
        out[21] = seat == sb ? 1.0 : 0.0;
        out[22] = seat == bbSeat ? 1.0 : 0.0;
        out[23] = actorsAfter <= 1 ? 1.0 : 0.0;
        Street st = e.getStreet();
        out[24] = st == Street.FLOP ? 1.0 : 0.0;
        out[25] = st == Street.TURN ? 1.0 : 0.0;
        out[26] = st == Street.RIVER ? 1.0 : 0.0;
        out[29] = e.getLastAggressor() == seat ? 1.0 : 0.0;
        out[30] = e.getLastAggressor() == bbSeat ? 1.0 : 0.0;
    }

    /** 对手建模摘要（64-79）：HARD 读牌依赖的核心统计与利用乘数。 */
    private static void extractOpponents(GameEngine e, int seat, OpponentModel model, double[] out) {
        // 中性先验（与 OpponentModel 查询函数的缺省收缩值一致）
        double avgVpip = 0.33, maxVpip = 0.33, minVpip = 0.33, avgPfr = 0.10;
        double avgFoldStreet = 0.45, avgFoldOverall = 0.45, avgAgg = 0.35;
        double exFold = 0.45, exBluff = 1.0, exValue = 1.0, exCall = 1.0;
        double avgHands = 0.0, fracLoose = 0.0, fracTight = 0.0;
        double lastRaiserVpip = 0.33, myVpip = 0.33;

        if (model != null) {
            List<PlayerState> players = e.getPlayers();
            List<Integer> activeSeats = new java.util.ArrayList<>();
            for (PlayerState q : players) {
                if (q.getSeat() != seat && q.getInHand() && !q.getFolded()) activeSeats.add(q.getSeat());
            }
            Street st = e.getStreet();
            if (!activeSeats.isEmpty()) {
                double sVpip = 0, sPfr = 0, sFoldS = 0, sFoldO = 0, sAgg = 0, sHands = 0;
                maxVpip = 0.0; minVpip = 1.0;
                int loose = 0, tight = 0;
                for (int s : activeSeats) {
                    double v = model.vpip(s);
                    sVpip += v;
                    if (v > maxVpip) maxVpip = v;
                    if (v < minVpip) minVpip = v;
                    if (v > 0.42) loose++;
                    if (v < 0.22) tight++;
                    sPfr += model.pfr(s);
                    sFoldS += model.foldToBetOn(s, st);
                    sFoldO += model.foldToBet(s);
                    sAgg += model.aggression(s);
                    sHands += model.handsSeen(s);
                }
                int k = activeSeats.size();
                avgVpip = sVpip / k; maxVpip = Math.max(0.0, maxVpip); minVpip = Math.min(1.0, minVpip);
                avgPfr = sPfr / k; avgFoldStreet = sFoldS / k; avgFoldOverall = sFoldO / k;
                avgAgg = sAgg / k; avgHands = sHands / (double) k / 30.0;
                fracLoose = (double) loose / k; fracTight = (double) tight / k;
            }
            // HARD 决策直接依赖的利用乘数（同 exploitFor 聚合口径）
            ExploitProfile ep = model.exploitFor(activeSeats, e.getStreet());
            exFold = ep.getFoldToBet();
            exBluff = ep.getBluffMultiplier();
            exValue = ep.getValueMultiplier();
            exCall = ep.getCallMultiplier();
            int la = e.getLastAggressor();
            if (la >= 0 && la != seat) lastRaiserVpip = model.vpip(la);
            myVpip = model.vpip(seat);
        }

        out[64] = avgVpip;
        out[65] = maxVpip;
        out[66] = minVpip;
        out[67] = avgPfr;
        out[68] = avgFoldStreet;
        out[69] = avgFoldOverall;
        out[70] = avgAgg;
        out[71] = exFold;
        out[72] = exBluff;
        out[73] = exValue;
        out[74] = exCall;
        out[75] = Math.min(1.0, avgHands);
        out[76] = fracLoose;
        out[77] = fracTight;
        out[78] = lastRaiserVpip;
        out[79] = myVpip;

        // ---- 蒙特卡洛 equity（80-83）：HARD 翻后决策的核心信号 ----
        int[] hole = e.getPlayers().get(seat).getHole();
        int toCall = Math.max(0, e.getCurrentBet() - e.getPlayers().get(seat).getStreetBet());
        int pot = e.getPot();
        int opponents = 0;
        for (PlayerState q : e.getPlayers()) {
            if (q.getSeat() != seat && q.getInHand() && !q.getFolded()) opponents++;
        }
        boolean valid = hole.length == 2 && opponents > 0;
        if (valid) {
            // 按状态哈希固定种子：同一局面永远得到同一估计（BC/部署确定性）。
            int h = 7777;
            for (int c : hole) h = h * 31 + c;
            for (int c : e.getBoard()) h = h * 31 + c;
            h ^= (toCall * 31) ^ (e.getCurrentBet() * 17);
            kotlin.random.Random kr = kotlin.random.RandomKt.Random(h);
            kotlin.random.Random kr2 = kotlin.random.RandomKt.Random(h + 1);
            double eq = new MonteCarlo(kr)
                    .equity(hole, e.getBoard(), opponents, MC_SIMS, null);
            double eqHu = opponents == 1 ? eq : new MonteCarlo(kr2)
                    .equity(hole, e.getBoard(), 1, MC_SIMS, null);
            out[80] = eq;
            out[81] = eq - (toCall / (double) (pot + toCall + 1));
            out[82] = eqHu;
            out[83] = 1.0;
        } else {
            out[80] = 0.0;
            out[81] = 0.0;
            out[82] = 0.0;
            out[83] = 0.0;
        }

        // ---- 逐座位对手块（84-113）：5 槽 × 6 维，相对座位序 (seat+k+1)%n ----
        List<PlayerState> players = e.getPlayers();
        int n = players.size();
        for (int k = 0; k < 5; k++) {
            int base = 84 + k * 6;
            if (k + 1 >= n) {
                for (int j = 0; j < 6; j++) out[base + j] = 0.0;
                continue;
            }
            int s = (seat + k + 1) % n;
            PlayerState q = players.get(s);
            boolean act = q.getInHand() && !q.getFolded();
            out[base] = act ? 1.0 : 0.0;
            if (act && model != null) {
                out[base + 1] = model.vpip(s);
                out[base + 2] = model.pfr(s);
                out[base + 3] = model.foldToBetOn(s, e.getStreet());
                out[base + 4] = model.aggression(s);
                out[base + 5] = Math.min(1.0, model.handsSeen(s) / 30.0);
            } else {
                for (int j = 1; j < 6; j++) out[base + j] = 0.0;
            }
        }

        // ---- 本街道动作历史（114-121）----
        int raises = 0, calls = 0, folds = 0, allinActive = 0;
        int maxOppStreetBet = 0, streetBetSum = 0;
        for (PlayerState q : players) {
            if (q.getHasActed()) {
                String actStr = q.getLastAction();
                if (isRaiseAct(actStr)) raises++;
                else if (isCallAct(actStr)) calls++;
                else if (isFoldAct(actStr)) folds++;
            }
            streetBetSum += q.getStreetBet();
            if (q.getSeat() != seat) maxOppStreetBet = Math.max(maxOppStreetBet, q.getStreetBet());
            if (q.getInHand() && !q.getFolded() && q.getAllIn()) allinActive++;
        }
        int la = e.getLastAggressor();
        boolean laActive = la >= 0 && la != seat && players.get(la).getInHand()
                && !players.get(la).getFolded();
        out[114] = raises / 3.0;
        out[115] = calls / 5.0;
        out[116] = folds / 5.0;
        out[117] = maxOppStreetBet / (double) e.getBigBlind();
        out[118] = laActive ? 1.0 : 0.0;
        out[119] = allinActive / 3.0;
        out[120] = players.get(seat).getHasActed() ? 1.0 : 0.0;
        out[121] = streetBetSum / (double) (pot + 1);
    }

    /**
     * 花色与听牌/牌面纹理（122-152）：v4 追加，前 122 维行为不变。
     */
    private static void extractHandStructure(GameEngine e, int seat, double[] out) {
        for (int i = 122; i < D; i++) out[i] = 0.0;
        PlayerState p = e.getPlayers().get(seat);
        int[] hole = p.getHole();
        if (hole.length >= 2) {
            int r0 = CardUtil.INSTANCE.rank(hole[0]);
            int r1 = CardUtil.INSTANCE.rank(hole[1]);
            int hi = r0 >= r1 ? hole[0] : hole[1];
            int lo = r0 >= r1 ? hole[1] : hole[0];
            out[122 + CardUtil.INSTANCE.suit(hi)] = 1.0;
            out[126 + CardUtil.INSTANCE.suit(lo)] = 1.0;
        }
        List<Integer> board = e.getBoard();
        int[] boardSuits = new int[4];
        for (int c : board) boardSuits[CardUtil.INSTANCE.suit(c)]++;
        for (int suit = 0; suit < 4; suit++) out[130 + suit] = boardSuits[suit] / 5.0;
        if (hole.length < 2) return;
        HandRead read = HandAnalyzer.INSTANCE.read(hole, board);
        BoardTexture texture = read.getTexture();
        out[134] = texture.getPaired() ? 1.0 : 0.0;
        out[135] = texture.getMonotone() ? 1.0 : 0.0;
        out[136] = texture.getTwoTone() ? 1.0 : 0.0;
        out[137] = texture.getConnected() ? 1.0 : 0.0;
        out[138] = texture.getWetness();
        out[139] = read.getTopPair() ? 1.0 : 0.0;
        out[140] = read.getOverpair() ? 1.0 : 0.0;
        out[141] = read.getStrongMade() ? 1.0 : 0.0;
        out[142] = read.getRelativeStrength();
        out[143] = read.getFlushDraw() ? 1.0 : 0.0;
        out[144] = read.getNutFlushDraw() ? 1.0 : 0.0;
        out[145] = read.getOpenEnded() ? 1.0 : 0.0;
        out[146] = read.getGutshot() ? 1.0 : 0.0;
        out[147] = read.getStraightDraw() ? 1.0 : 0.0;
        out[148] = read.getComboDraw() ? 1.0 : 0.0;
        out[149] = read.getOvercards() / 2.0;
        out[150] = read.getOuts() / 20.0;
        out[151] = read.getBlockerScore();
        out[152] = read.getVulnerable() ? 1.0 : 0.0;
    }

    /** 动作文案关键词（中英双语；英文先 lowercase 再匹配——"Raise to" 首字母大写）。 */
    private static boolean isRaiseAct(String act) {
        if (act == null) return false;
        String low = act.toLowerCase();
        return low.contains("raise") || low.contains("bet") || act.contains("加注") || act.contains("下注");
    }

    private static boolean isCallAct(String act) {
        if (act == null) return false;
        String low = act.toLowerCase();
        return low.contains("call") || act.contains("跟注");
    }

    private static boolean isFoldAct(String act) {
        if (act == null) return false;
        String low = act.toLowerCase();
        return low.contains("fold") || act.contains("弃牌");
    }

    private static int[] blindSeats(GameEngine e, int n, int dealer) {
        int inHand = 0;
        for (PlayerState q : e.getPlayers()) if (q.getInHand()) inHand++;
        int sb, bb;
        if (inHand == 2) {
            sb = dealer;
            bb = nextInHand(e, dealer, n);
        } else {
            sb = nextInHand(e, dealer, n);
            bb = nextInHand(e, sb, n);
        }
        return new int[] {sb, bb};
    }

    private static int nextInHand(GameEngine e, int from, int n) {
        for (int i = 1; i <= n; i++) {
            int s = ((from + i) % n + n) % n;
            if (e.getPlayers().get(s).getInHand()) return s;
        }
        return from;
    }
}
