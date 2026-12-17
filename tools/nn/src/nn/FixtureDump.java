package nn;

import com.hfq.holdem.engine.*;

import java.io.File;

/**
 * 端上链路定盘器：与 AbRunner.one 完全相同的回合逻辑（种子推导、共享 HARD brain、
 * featsModel、argmax、补码、净筹码统计），输出每种子 NN 方净筹码，供 Kotlin
 * NnPolicyGameTest 嵌入后逐字节对照——证明 Kotlin 特征/前向/动作全链路与训练管线一致。
 */
public final class FixtureDump {
    private static final long BASE_SEED = 20261216L;

    public static long[] oneChips(int seedIdx, int hands, Mlp net, boolean nnOnEven) {
        long seed = BASE_SEED + seedIdx * 1_000_003L;
        RoomConfig cfg = new RoomConfig(AbRunner.TABLE, AbRunner.START, 10, AbRunner.BB,
                Difficulty.HARD, "P", "😎", 500);
        GameEngine e = new GameEngine(cfg, seed);
        BotBrain hard = new BotBrain(Difficulty.HARD, seed ^ 0x5DEECE66DL, true, 511);
        OpponentModel featsModel = new OpponentModel(false);
        boolean[] isNn = new boolean[AbRunner.TABLE];
        for (int s = 0; s < AbRunner.TABLE; s++) isNn[s] = ((s & 1) == 0) == nnOnEven;
        long[] netChips = new long[AbRunner.TABLE];
        for (int h = 0; h < hands; h++) {
            int[] before = new int[AbRunner.TABLE];
            for (int s = 0; s < AbRunner.TABLE; s++) before[s] = e.getPlayers().get(s).getChips();
            if (!e.startHand()) break;
            hard.onHandStarted(e);
            BcCollector.feedHandStarted(featsModel, e);
            int guard = 0;
            while (e.getPhase() != Phase.HAND_OVER && guard++ < 4000) {
                if (e.getPhase() == Phase.ADVANCE) { e.advanceStreet(); continue; }
                if (e.getPhase() == Phase.BETTING) {
                    int seat = e.getToAct();
                    if (seat < 0) break;
                    Action a;
                    if (isNn[seat]) {
                        double[] x = new double[Features.D];
                        Features.extract(e, seat, featsModel, x);
                        a = Actions.toEngine(e, seat, net.argmax(x));
                    } else {
                        a = hard.decide(e, seat);
                    }
                    hard.observeAction(e, seat, a);
                    BcCollector.recordAction(featsModel, e, seat, a);
                    if (!e.applyAction(seat, a)) throw new IllegalStateException("illegal " + a);
                }
            }
            if (e.getPhase() != Phase.HAND_OVER) throw new IllegalStateException("hand stuck");
            for (int s = 0; s < AbRunner.TABLE; s++) {
                PlayerState p = e.getPlayers().get(s);
                int after = p.getChips();
                if (after <= 0) p.setChips(AbRunner.START);
                netChips[s] += after - before[s];
            }
        }
        return netChips;
    }

    public static void main(String[] args) throws Exception {
        File model = new File(args.length > 0 ? args[0] : "tools/nn/build/ppo_v2.mlp");
        int seeds = args.length > 1 ? Integer.parseInt(args[1]) : 8;
        int hands = args.length > 2 ? Integer.parseInt(args[2]) : 100;
        Mlp net = Mlp.deserialize(java.nio.file.Files.readAllBytes(model.toPath()));
        for (int i = 0; i < seeds; i++) {
            long[] chips = oneChips(i, hands, net, (i & 1) == 0);
            long nn = 0;
            for (int s = 0; s < AbRunner.TABLE; s++) if ((s & 1) == 0 == ((i & 1) == 0)) nn += chips[s];
            System.out.println(i + " " + nn);
        }
    }
}
