package nn;

import com.hfq.holdem.engine.Action;
import com.hfq.holdem.engine.GameEngine;

/**
 * 离散动作空间：fold / check / call / 16 档加注尺度 / all-in，共 {@link #N}=20。
 *
 * <p>目标是尽量对齐 BotBrain 的原生动作空间：HARD 的加注尺度是连续的
 * （底池比例 frac ∈ [0.42, 1.2]+、翻前 3bb open 对应 frac≈2.0、3bet 更高），
 * 固定 1-2 档会系统性错配。这里用 16 档线性覆盖 frac ∈ [0.33, 3.0]，
 * 正反推共用同一公式：<pre>
 *     raiseTo = currentBet + round(frac × (pot + toCall))   // 再 bb 取整 + clamp
 * </pre>
 * 反推（fromEngine）和执行（toEngine）对称，BC 标签与执行语义一致。
 */
public final class Actions {
    /** 动作总数：3（fold/check/call） + 16（加注桶） + 1（all-in）。 */
    public static final int N = 20;

    public static final int FOLD = 0;
    public static final int CHECK = 1;
    public static final int CALL = 2;
    /** 第 i 档加注的动作编号 = RAISE_BASE + i。 */
    public static final int RAISE_BASE = 3;
    public static final int RAISE_BUCKETS = 16;
    public static final int ALL_IN = RAISE_BASE + RAISE_BUCKETS;

    /** 加注桶的下限 / 上限（相对「跟注后底池」的倍数）。 */
    public static final double FRAC_MIN = 0.33, FRAC_MAX = 3.0;
    public static final double FRAC_STEP = (FRAC_MAX - FRAC_MIN) / (RAISE_BUCKETS - 1);

    public static final String[] NAMES = buildNames();

    private static String[] buildNames() {
        String[] names = new String[N];
        names[FOLD] = "fold";
        names[CHECK] = "check";
        names[CALL] = "call";
        for (int i = 0; i < RAISE_BUCKETS; i++) {
            names[RAISE_BASE + i] = String.format("raise_%.2f", fracOf(i));
        }
        names[ALL_IN] = "all_in";
        return names;
    }

    private Actions() {}

    /** 第 i 档加注的 frac。 */
    public static double fracOf(int bucket) {
        return FRAC_MIN + bucket * FRAC_STEP;
    }

    /** frac → 最近桶。 */
    public static int bucketOf(double frac) {
        int b = (int) Math.round((frac - FRAC_MIN) / FRAC_STEP);
        return Math.max(0, Math.min(RAISE_BUCKETS - 1, b));
    }

    /** 按桶 frac 计算加注目标（与 BotBrain.raiseTarget 同一取整 + clamp 方式）。 */
    private static int raiseTo(GameEngine e, int seat, double frac) {
        var p = e.getPlayers().get(seat);
        int bb = e.getBigBlind();
        int toCall = Math.max(0, e.getCurrentBet() - p.getStreetBet());
        int pot = e.getPot();
        int minTo = e.minRaiseToFor(seat);
        int maxTo = e.maxRaiseToFor(seat);
        int raw = e.getCurrentBet() + Math.max(bb, (int) Math.round(frac * (pot + toCall)));
        int target = ((raw + bb / 2) / bb) * bb;
        if (target <= e.getCurrentBet()) target = minTo;
        // 与 BotBrain.raiseTarget 相同：必须 clamp 进 [minTo, maxTo]，否则 Raise 非法。
        int lo = Math.min(minTo, maxTo);
        if (target < lo) target = lo;
        if (target > maxTo) target = maxTo;
        return target;
    }

    /** 把网络输出的动作索引应用到引擎；非法时自动降级为最保守的合法动作。 */
    public static Action toEngine(GameEngine e, int seat, int action) {
        var p = e.getPlayers().get(seat);
        int toCall = Math.max(0, e.getCurrentBet() - p.getStreetBet());
        int maxTo = e.maxRaiseToFor(seat);
        if (action == FOLD) return Action.Fold.INSTANCE;
        if (action == CHECK) return toCall == 0 ? Action.Check.INSTANCE : Action.Call.INSTANCE;
        if (action == CALL) return Action.Call.INSTANCE;
        if (action == ALL_IN) {
            if (maxTo <= e.getCurrentBet()) return toCall > 0 ? Action.Call.INSTANCE : Action.Check.INSTANCE;
            return new Action.Raise(maxTo);
        }
        if (action >= RAISE_BASE && action < RAISE_BASE + RAISE_BUCKETS) {
            if (maxTo <= e.getCurrentBet()) return toCall > 0 ? Action.Call.INSTANCE : Action.Check.INSTANCE;
            int target = raiseTo(e, seat, fracOf(action - RAISE_BASE));
            // 桶 frac 算出的目标若等于 all-in（低 SPR），语义一致，无需特殊处理
            return new Action.Raise(target);
        }
        return toCall > 0 ? Action.Call.INSTANCE : Action.Check.INSTANCE;
    }

    /** 把 BotBrain 的真实动作离散化成监督标签（raise 反推最近桶）。 */
    public static int fromEngine(GameEngine e, int seat, Action action) {
        var p = e.getPlayers().get(seat);
        int maxTo = e.maxRaiseToFor(seat);
        if (action instanceof Action.Raise) {
            int to = ((Action.Raise) action).getTo();
            if (to >= maxTo) return ALL_IN;
            int toCall = Math.max(0, e.getCurrentBet() - p.getStreetBet());
            int potAfterCall = e.getPot() + toCall;
            double frac = (to - e.getCurrentBet()) / (double) Math.max(1, potAfterCall);
            return RAISE_BASE + bucketOf(frac);
        }
        if (action == Action.Fold.INSTANCE) return FOLD;
        int toCall = Math.max(0, e.getCurrentBet() - p.getStreetBet());
        if (toCall == 0 && action == Action.Check.INSTANCE) return CHECK;
        return CALL;
    }
}
