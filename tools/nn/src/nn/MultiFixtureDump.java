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
import java.util.Collections;
import java.util.List;
import java.util.Random;

/**
 * 多桌/缩桌端上链路定盘器：与 MultiRunner 的 fixed table/live 评估完全同构
 * （同种子、同存活座位抽签、同 NN 角色轮换、同 HARD 对手、同补码口径），
 * 输出每种子 NN 方合计净筹码（补码前），供 Kotlin 端上等价性测试逐种子对照。
 *
 * <p>用法：
 * <pre>
 *   java -cp ... nn.MultiFixtureDump &lt;model&gt; &lt;seeds&gt; &lt;hands&gt; &lt;table&gt; &lt;live&gt; [seedOffset]
 * </pre>
 */
public final class MultiFixtureDump {
    private static final long BASE_SEED = 20261216L;
    private static final int BB = 20;

    private MultiFixtureDump() {}

    /** 返回本种子所有 NN 座位合计净筹码（补码前，与 MultiRunner.one 口径一致）。 */
    public static long heroNetChips(int seedIdx, int hands, Mlp net, int table, int live,
                                    long seedOffset, int startChips) {
        long seed = BASE_SEED + seedOffset + seedIdx * 104_729L;
        RoomConfig cfg = new RoomConfig(table, startChips, 10, BB, Difficulty.HARD, "P", "😎", 500);
        GameEngine e = new GameEngine(cfg, seed);
        List<Integer> seats = new ArrayList<>();
        for (int s = 0; s < table; s++) seats.add(s);
        Random pick = new Random(0x9E3779B97F4A7C15L ^ (seedIdx * 0x100000001B3L)
                ^ (table * 73856093L) ^ (live * 19349663L));
        Collections.shuffle(seats, pick);
        List<Integer> liveSeats = new ArrayList<>(seats.subList(0, live));
        Collections.sort(liveSeats);
        boolean[] heroSeat = new boolean[table];
        for (int i = 0; i < liveSeats.size(); i++) {
            heroSeat[liveSeats.get(i)] = ((i & 1) == 0) == ((seedIdx & 1) == 0);
        }
        for (int s = 0; s < table; s++) {
            if (!liveSeats.contains(s)) e.getPlayers().get(s).setChips(0);
        }
        OpponentModel heroModel = new OpponentModel(false);
        BotBrain opp = new BotBrain(Difficulty.HARD, seed ^ 0x5DEECE66DL, true, 511);
        long heroNetChips = 0;
        for (int h = 0; h < hands; h++) {
            int[] before = new int[table];
            for (int s = 0; s < table; s++) before[s] = e.getPlayers().get(s).getChips();
            if (!e.startHand()) throw new IllegalStateException("startHand failed");
            BcCollector.feedHandStarted(heroModel, e);
            opp.onHandStarted(e);
            int guard = 0;
            while (e.getPhase() != Phase.HAND_OVER && guard++ < 4000) {
                if (e.getPhase() == Phase.ADVANCE) { e.advanceStreet(); continue; }
                if (e.getPhase() == Phase.BETTING) {
                    int seat = e.getToAct();
                    if (seat < 0) break;
                    Action a;
                    if (heroSeat[seat]) {
                        double[] x = new double[net.in > Features.D ? Features.GATED_D : Features.D];
                        Features.extract(e, seat, heroModel, x);
                        a = Actions.toEngine(e, seat, net.argmax(x));
                    } else {
                        a = opp.decide(e, seat);
                    }
                    BcCollector.recordAction(heroModel, e, seat, a);
                    opp.observeAction(e, seat, a);
                    if (!e.applyAction(seat, a)) throw new IllegalStateException("illegal " + a);
                }
            }
            if (e.getPhase() != Phase.HAND_OVER) throw new IllegalStateException("hand stuck");
            for (int s = 0; s < table; s++) {
                PlayerState p = e.getPlayers().get(s);
                int after = p.getChips();
                if (heroSeat[s]) heroNetChips += after - before[s];
                if (liveSeats.contains(s) && after <= 0) p.setChips(startChips);
            }
        }
        return heroNetChips;
    }

    public static void main(String[] args) throws Exception {
        String modelPath = args.length > 0 ? args[0] : "app/src/main/assets/nn/ppo_v5.mlp";
        int seeds = args.length > 1 ? Integer.parseInt(args[1]) : 8;
        int hands = args.length > 2 ? Integer.parseInt(args[2]) : 100;
        int table = args.length > 3 ? Integer.parseInt(args[3]) : 6;
        int live = args.length > 4 ? Integer.parseInt(args[4]) : table;
        long offset = args.length > 5 ? Long.parseLong(args[5]) : 0L;
        int startChips = args.length > 6 ? Integer.parseInt(args[6]) : 2000;
        Mlp net = Mlp.deserialize(java.nio.file.Files.readAllBytes(new File(modelPath).toPath()));
        for (int i = 0; i < seeds; i++) {
            long c = heroNetChips(i, hands, net, table, live, offset, startChips);
            System.out.println(i + " " + c);
        }
    }
}
