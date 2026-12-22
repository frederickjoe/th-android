# ppo_v8：ppo_v7 + 抓鸡门控适配器（2026-12-20）

> 后续 `ppo_v9` 在 `ppo_v8` 上追加 165 维「大注防守」门控（RL + HARD 启发式训练），随后 `ppo_v10` 再加 check-raise 门控并成为现行；本版历史见
> [`ppo_v9.md`](ppo_v9.md)、[`ppo_v10.md`](ppo_v10.md)；`ppo_v8` 移至 `tools/nn/models/ppo_v8.mlp` 作基座/复现输入（MD5 不变）。

在 `ppo_v7`（桌型门控单模型，161 维输入）基础上加一个**场景门控适配器**，修复 NN 面对
「全桌过牌后小额下注偷池」过度弃牌（被人类用任意牌偷鸡）的漏洞，同时保持常规对局强度。

- 权重：`tools/nn/models/ppo_v8.mlp`（历史线上版本，ppo_v9 基座）
  - 326 → 512 → 256 → 20，总共 303,892 参数；其中新增 165×512 = 84,480 个门控适配参数
  - 2,431,152 bytes，MD5 `7eed169315075f2533c643431cbeafc8`
- 基座：`tools/nn/models/ppo_v7.mlp`（MD5 `fa4b9bcb01dc59731b3f991245ea5937`）
  以及 `ppo_v7` 的三套教师权重（仍保留在 `tools/nn/models/` 供复现）。
- 特征实现：`tools/nn/src/nn/Features.java`、`app/src/main/java/com/hfq/holdem/nn/NnFeatures.kt`、
  测试参考副本 `ReferenceFeatures.java`（三端逐位一致）。

## 1. 漏洞的量化

`nn.ProbeEval` 模拟偷池者（0 号位：翻后前面全过牌就按指定尺度下注，面对下注弃牌；
其余座位为目标策略），`T=6, 32 种子×100 手, offset 21e9`：

| 策略 | 偷池者 1/3 池下注：对手弃牌% / 全弃% / 偷池者净赢 bb/100 | 1/2 池下注：弃牌% / 全弃% / 净赢 |
|---|---|---|
| ppo_v7（修复前） | 61.3 / 53.9 / **+78.3** | 73.7 / 67.6 / **+96.4** |
| 规则 BotBrain(HARD) | 29.3 / 7.8 / -473.8 | 34.9 / 11.3 / -567.9 |
| **ppo_v8（修复后）** | **26.6 / 19.1 / -356.2** | **33.2 / 25.7 / -440.8** |

- 偷池者翻前只玩 30% 手牌（低 VPIP「紧手偷鸡」）时，T6 1/2 池：
  ppo_v7 弃牌 64.3% / 全弃 57.5% / 偷池者净赢 -60.8 → ppo_v8 弃牌 39.7% / 全弃 31.2% / 净赢 -125.0
  （规则 HARD：34.1% / 10.4% / -229.4）；松开翻前（VPIP≈100%）时 ppo_v8 把偷池者从盈利 +78/+96
  压到 -356/-441，接近规则 HARD。
- 单挑 T=2 / 1/3~1/2 池：ppo_v8 弃牌 18.8%~21.9%，与 HARD 的 19.6%~22.2% 基本一致（修复前 60%+）。
- 旧 `ppo_v5` / `ppo_v6` / `ppo_v5_hu` 同样存在该过度弃牌，不是 ppo_v7 独有。

## 2. 特征门控与模型结构

在 `ppo_v7` 的 161 维门控特征后追加 165 维（`GATED_V2_D = 326`）：

| 维度 | 内容 |
|---|---|
| 0..152 | 原 153 维基础特征（不变） |
| 153..160 | 本桌总座位数 2~9 one-hot（`GATED_D=161`，不变） |
| 161 | 场景指示：`catchGate == true` 时为 1，否则 0 |
| 162..322 | 场景内 161 维基础特征的复制（仅在门控激活时填充） |
| 323 | 末次下注者 `probeRate`（已收缩） |
| 324 | 末次下注者 `pfr` |
| 325 | 末次下注者 `aggression` |

门控条件 `catchGate(e, seat, model)`：

1. `smallFirstBetContext`：翻后（非翻前）、面对下注（`toCall > 0`）、
   `2 * toCall <= pot`（≤约满池下注）、本街只有 ≤1 个 raise（首次下注）；
2. `model.probeRate(lastAggressor) >= 0.6`。

`OpponentModel.probeRate(seat) = (probeBets + 1) / (probeOpps + 3)`：

- 翻后无人下注时（`facingBet == false`）首次行动：
  - 主动下注/加注（`Action.Raise`）：`probeBets++`、`probeOpps++`；
  - 过牌（`Action.Check`）：`probeOpps++`。
- 先验 0.33；连续偷池 1 次=0.50、2 次=0.60、3 次=0.67；HARD 常规对局平均约 0.37。
- 统计写入 `OpponentModel` JSON（缺省读 0）与现有存档兼容。

**结构不变性**：`ppo_v8` 的旧 161 行输入权重、隐藏层、输出层完全冻结为 `ppo_v7`，只训练新增
165 个输入行（165×512）。门控未激活时新增输入全为 0，输出与 `ppo_v7` 一致；只在检测到
「爱偷池的对手（probeRate≥0.6）」面对小注时启用适配行为。旧 153/161 维权重读取路径不变。

## 3. 训练数据与超参

采集器（均为纯 JVM 工具，在 `tools/nn/src/nn/`）：

- `nn.ProbeCollector`：0 号位为偷池者（随机下注尺度 `{min,0.33,0.5,0.75,1.0}` 池），
  其余座位为 `ppo_v7`；记录门控激活的决策状态（326 维），标签为 `BotBrain(HARD)` 的动作桶。
- `nn.GateNormalCollector`：`ppo_v7` NN 座位对 HARD BotBrain，全桌 2~9 人桌、起始筹码
  `{1000,2000,3000,5000}`，记录所有 `catchGate` 激活的常规状态，标签为 ppo_v7 原 argmax 动作
  （防止改变常规行为）。

确定性数据（脚本 `tools/nn/probe_gate_train.sh` 自动重采，结果逐字节一致）：

| 文件 | 采集参数 | 样本数 | MD5 |
|---|---|---:|---|
| `p8_loose.dat` | ProbeCollector，512×100，salt 31000000021，loose=1.0 | 45,513 | `fe888d700fb113535be8971f121a714b` |
| `p8_tight.dat` | ProbeCollector，512×100，salt 31000000022，loose=0.3 | 12,868 | `65b2efc3c3578942cc2c59b1f0a5ee36` |
| `n8_normal.dat` | GateNormalCollector，4096×100，offset 33000000002 | 8,213 | `bba6ed5b8e3fada7714ce9c985622d00` |

训练（`tools/nn/train_probe_gate.py`，冻结基座）：各 source 90/10 按样本序号分层验证；
probe 样本标签为 HARD，normal 样本标签为 ppo_v7 原动作并乘 `NORMAL_W=4`；
AdamW（lr 1e-3 cosine，wd 1e-4），15 epoch，batch 2048，seed 12345，16 线程。
最终验证：probe 动作一致率 64.4%、normal 门控状态保留率 85.5%（两者特征分布不同的
「高 probeRate 常规状态」占全部常规决策比例很低）；产物与 `ppo_v8.mlp` 逐位一致。

## 4. 修复后的整体强度验证

- **对 HARD**（`nn.MultiRunner`，15 配置 = 2/2、3/3、3/2、4~9 满员/缩 2 人，64 种子×200 手，offset 22e9）：
  ppo_v7 均值 **+96.4**，ppo_v8 均值 **+94.0**；逐种子配对 ppo_v7−ppo_v8 = **+2.4±2.6 bb/100**
  （seed-t=1.81；configΔ +2.4±3.3）。12 个配置基本不变，少量高 probeRate HARD 局面有约
  10~15 bb/100 波动；仍保持全部配置对 HARD 大幅正收益。
- **对 GTO**（同一 15 配置，64×200，offset 14e9）：ppo_v7 **+33.0** vs ppo_v8 **+32.7**，
  配对差 **+0.3±2.0**（seed-t=0.34）——持平。
- **跟踪集**（16 配置含深码，32×100，offset 21e9）：综合 +2.2±4.0；100bb -2.8±3.4；
  250bb +17.0±11.8。
- **单测**：185 个测试全过（1 个完整自博弈基准默认跳过）；新增 326 维与 Reference 逐位对比、
  抓鸡门控激活/未激活单元测试、ppo_v8 端上 2/2、3/3、3/2、6/6、6/2、9/2 定盘测试。

## 5. 复现

仓库根目录，需 JDK17 / Gradle 8.9 / `.venv` PyTorch：

```bash
export JAVA_HOME=<JDK17 安装目录>
export GRADLE=<Gradle 8.9 路径>

# 编译 -> 采集 3 份门控数据 -> 训练 15 epoch -> 打印 md5（与 ppo_v8.mlp 一致）
tools/nn/probe_gate_train.sh

# 评估抓鸡能力（可对比 ppo_v7 / ppo_v8 / HARD）
CP="$(tools/nn/build_cp.sh)"
$JAVA_HOME/bin/java -cp "$CP" nn.ProbeEval tools/nn/models/ppo_v8.mlp 6 32 100 4 21000000000 0.5 1.0
$JAVA_HOME/bin/java -cp "$CP" nn.ProbeEval tools/nn/models/ppo_v8.mlp 6 32 100 4 21000000000 0.33 0.3
python3 tools/nn/eval_fuse.py tools/nn/models/ppo_v8.mlp 64 200 22000000000
```

预期产物 MD5：

```text
7eed169315075f2533c643431cbeafc8  tools/nn/build/probe_gate/ppo_v8.mlp
7eed169315075f2533c643431cbeafc8  tools/nn/models/ppo_v8.mlp
```

参数文件：`tools/nn/models/ppo_v7.mlp`（基座），`tools/nn/src/nn/ProbeEval.java`、
`ProbeCollector.java`、`GateNormalCollector.java`，驱动脚本 `tools/nn/probe_gate_train.sh`。
原 `ppo_v7` 的桌型融合训练与结果保留在 [`ppo_v7.md`](ppo_v7.md)。
