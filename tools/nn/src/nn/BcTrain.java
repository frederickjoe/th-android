package nn;

import java.io.*;
import java.util.*;

/** BC 训练：交叉熵拟合 HARD 的动作分布，多轮 Adam，打印准确率。 */
public final class BcTrain {
    public static void main(String[] args) throws Exception {
        File data = new File(args.length > 0 ? args[0] : "tools/nn/build/bc.dat");
        File modelOut = new File(args.length > 1 ? args[1] : "tools/nn/build/bc.mlp");
        int epochs = args.length > 2 ? Integer.parseInt(args[2]) : 40;
        double lr = args.length > 3 ? Double.parseDouble(args[3]) : 0.002;

        List<BcCollector.Sample> samples = BcCollector.load(data);
        System.out.println("samples=" + samples.size());
        Random shuffler = new Random(12345L);
        Mlp net = new Mlp(Features.D, 48, 32, Actions.N, 777L);

        for (int ep = 0; ep < epochs; ep++) {
            // 每轮打乱顺序
            List<BcCollector.Sample> order = new ArrayList<>(samples);
            Collections.shuffle(order, shuffler);
            double loss = 0.0;
            int correct = 0;
            for (BcCollector.Sample s : order) {
                double[] p = net.probs(s.x);
                loss += -Math.log(Math.max(1e-9, p[s.y]));
                if (net.argmax(s.x) == s.y) correct++;
                net.trainOne(s.x, s.y, 1.0, lr, 1e-5);
            }
            if (ep % 5 == 0 || ep == epochs - 1) {
                System.out.printf("epoch %2d loss=%.4f acc=%.3f%n",
                        ep, loss / samples.size(), correct / (double) samples.size());
            }
        }
        modelOut.getParentFile().mkdirs();
        try (OutputStream os = new BufferedOutputStream(new FileOutputStream(modelOut))) {
            os.write(net.serialize());
        }
        System.out.println("saved " + modelOut);
    }
}
