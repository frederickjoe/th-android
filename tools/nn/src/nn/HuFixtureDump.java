package nn;

import com.hfq.holdem.engine.*;

import java.io.File;

/**
 * 单挑端上链路定盘器：与 HuRunner.one 完全同构（2 人桌 100BB、NN 坐席按种子在
 * SB/BB 轮换、共享 HARD brain 观察全桌、NN 自带 OpponentModel、argmax、补码前净筹码），
 * 输出每种子 NN 方净筹码，供 Kotlin NnPolicyGameTest 逐种子对照，
 * 证明端上单挑专项权重（ppo_v5_hu.mlp）的特征/前向/动作链路与训练评估一致。
 */
public final class HuFixtureDump {
    private static final long BASE_SEED = 20261216L;
    public static final int START = 2000;
    public static final int BB = 20;

    private HuFixtureDump() {}

    public static long nnChips(int seedIdx, int hands, Mlp net) {
        long seed = BASE_SEED + seedIdx * 104_729L;
        RoomConfig cfg = new RoomConfig(2, START, 10, BB, Difficulty.HARD, "P", "😎", 500);
        GameEngine e = new GameEngine(cfg, seed);
        int nnSeat = (seedIdx & 1) == 0 ? 0 : 1;
        OpponentModel featsModel = new OpponentModel(false);
        BotBrain opp = new BotBrain(Difficulty.HARD, seed ^ 0x5DEECE66DL, true, 511);
        long nnNet = 0;
        for (int h = 0; h < hands; h++) {
            int[] before = new int[2];
            for (int s = 0; s < 2; s++) before[s] = e.getPlayers().get(s).getChips();
            if (!e.startHand()) break;
            BcCollector.feedHandStarted(featsModel, e);
            opp.onHandStarted(e);
            int guard = 0;
            while (e.getPhase() != Phase.HAND_OVER && guard++ < 4000) {
                if (e.getPhase() == Phase.ADVANCE) { e.advanceStreet(); continue; }
                if (e.getPhase() == Phase.BETTING) {
                    int seat = e.getToAct();
                    if (seat < 0) break;
                    Action a;
                    if (seat == nnSeat) {
                        double[] x = new double[Features.D];
                        Features.extract(e, seat, featsModel, x);
                        a = Actions.toEngine(e, seat, net.argmax(x));
                    } else {
                        a = opp.decide(e, seat);
                    }
                    BcCollector.recordAction(featsModel, e, seat, a);
                    opp.observeAction(e, seat, a);
                    if (!e.applyAction(seat, a)) throw new IllegalStateException("illegal " + a);
                }
            }
            if (e.getPhase() != Phase.HAND_OVER) throw new IllegalStateException("hand stuck");
            for (int s = 0; s < 2; s++) {
                PlayerState p = e.getPlayers().get(s);
                int after = p.getChips();
                int delta = after - before[s];
                if (after <= 0) p.setChips(START);
                if (s == nnSeat) nnNet += delta;
            }
        }
        return nnNet;
    }

    public static void main(String[] args) throws Exception {
        File model = new File(args.length > 0 ? args[0] : "app/src/main/assets/nn/ppo_v5_hu.mlp");
        int seeds = args.length > 1 ? Integer.parseInt(args[1]) : 8;
        int hands = args.length > 2 ? Integer.parseInt(args[2]) : 100;
        Mlp net = Mlp.deserialize(java.nio.file.Files.readAllBytes(model.toPath()));
        long total = 0;
        for (int i = 0; i < seeds; i++) {
            long c = nnChips(i, hands, net);
            total += c;
            System.out.println(i + " " + c);
        }
        System.out.printf("avg bb/100 = %.1f%n", total / (double) BB * 100.0 / (seeds * hands));
    }
}
