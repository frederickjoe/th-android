# ppo_v9：ppo_v8 + 大注防守门控（RL + 启发式，2026-12-22）

> 后续 `ppo_v10` 在 `ppo_v9` 上追加 execute-only check-raise 门控（RL + HARD 启发式）并成为现行；
> [`ppo_v10.md`](ppo_v10.md)。`ppo_v9` 移至 `tools/nn/models/ppo_v9.mlp` 作冻结基座/复现输入。

在 `ppo_v8` 的 326 维输入后追加 165 维「大注防守」场景门控，修复 NN 面对**翻后超池/超
底池首次下注**（check-around 后的 probe/偷池）过度弃牌的漏洞，同时保持 `ppo_v8` 的常规强度。

- 权重：`tools/nn/models/ppo_v9.mlp`（2026-12-22 起为 ppo_v10 基座）
  - `491 → 512 → 256 → 20`，388,372 参数，3,106,992 bytes
  - MD5 `da2a9315b4e202dfacf88ae31e3abceb`
- 冻结基座：`tools/nn/models/ppo_v8.mlp`（MD5 `7eed169315075f2533c643431cbeafc8`）
- 特征实现：`tools/nn/src/nn/Features.java`、`app/src/main/java/com/hfq/holdem/nn/NnFeatures.kt`、
  `app/src/test/java/com/hfq/holdem/testing/ReferenceFeatures.java`（三端逐位一致）。

## 1. 漏洞

`ppo_v8` 的抓鸡门控只覆盖「跟注额 `2*toCall <= pot`（行动后底池口径，即下注额 ≤ 下注前底池）
且末次下注者 probeRate≥0.6」的小注场景。对更大的超池下注，基础策略过度弃牌。
`nn.ProbeEval`（T=6，64 种子×200 手，offset 21e9，0 号位每手 probe、其余座位为待测 NN）：

| probe 尺度 | ppo_v8 弃牌% / 全弃% / 探针净赢 bb/100 | ppo_v9 弃牌% / 全弃% / 探针净赢 bb/100 | 规则 HARD 弃牌% |
|---|---|---|---|
| 0.33 池 | 25.4 / 18.9 / -397.8 | 25.3 / 19.3 / -405.8 | — |
| 0.75 池 | 41.0 / 35.1 / -548.9 | 40.8 / 34.9 / -544.1 | 36.0 |
| 1.0 池 | 65.5 / 60.6 / -293.7 | **49.3 / 42.9 / -649.9** | 39.4 |
| 1.5 池 | 87.1 / 84.3 / **+35.1** | **56.9 / 51.9 / -645.6** | 46.5 |
| 2.0 池 | 87.6 / 85.3 / **-15.3** | **61.2 / 56.5 / -686.8** | — |

`探针净赢 bb/100` 为负表示偷池者被惩罚；`ppo_v9` 把 1.5/2.0 池 probe 从「接近打平/盈利」
压到每 100 手 -646/-687 bb，且 0.33/0.75 池常规防守保持不变。完整输出还包含 calls/raises：
1.5 池 ppo_v8 folds 87.1% → ppo_v9 56.9%（calls 4.0→15.6%，raises 8.9→27.5%）。

## 2. 特征与门控

491 维（`GATED_V3_D`，前 326 维与 `ppo_v8` 逐位相同）：

| 维度 | 内容 |
|---|---|
| 0..325 | `ppo_v8` 原特征（153 基础 + 8 桌型 + 165 抓鸡门控） |
| 326 | 大注防守场景指示：`probeDefenseGate == true` 时 1，否则 0 |
| 327..487 | 场景内 161 维基础/桌型特征复制（0..160） |
| 488..490 | 本次下注者（lastAggressor）的 `probeRate` / `pfr` / `aggression` |

门控条件 `probeDefenseGate(e, seat)` = `largeFirstBetContext`：

1. 翻后（非 PREFLOP）、面对下注（`toCall > 0`）；
2. 下注额超过下注前底池：引擎 `pot` 已包含本次下注，条件为 `2 * toCall > pot`；
3. 本街首次下注：`hasActed && isRaiseAct(lastAction)` 的玩家数 `<= 1`（含过牌后反打）。

场景未激活时新增 165 维全部为 0，网络输出与 `ppo_v8` 逐位一致；新增行以外的旧权重全部冻结。

## 3. RL + 启发式训练

### 3.1 数据采集

| 文件 | 采集器与参数 | 样本数 | 标签 |
|---|---|---:|---|
| `big_loose.dat` | `nn.BigProbeCollector` 512×100，salt `41000000001`，2~9 人桌、起始 1000/2000/3000/5000，loose=1.0 | 31,720 | HARD 规则教师动作桶 |
| `big_tight.dat` | 同上，salt `41000000002`，loose=0.3 | 8,873 | HARD 规则教师动作桶 |
| `big_normal.dat` | `nn.BigGateNormalCollector` 2048×100，salt `43000000002`，2~9 人桌 | 2,895 | `ppo_v8` 当前动作桶 |

- `BigProbeCollector` 的 0 号位在翻后前面全过牌时按 `{0.75, 1.0, 1.25, 1.5, 1.75}` 池下注，
  其余座位用 `ppo_v8` 行动；只在 `probeDefenseGate` 激活的对手决策点记录 491 维状态 + HARD 标签。
- `BigGateNormalCollector` 用 `ppo_v8` 对 HARD 正常打局，记录门控激活的常规状态 + `ppo_v8` 标签，
  防止新适配器在正常超池下注中改掉 `ppo_v8` 的既有优势。

### 3.2 两阶段训练（`train_hybrid_gate.py`）

1. **启发式预训练**：冻结 `ppo_v8`，只训练 165×512 新输入行；
   `EPOCHS=15 LR=1e-3 BATCH=2048 WD=1e-4 NORMAL_W=16 SEED=12345 TORCH_THREADS=16`。
   验证集 guide 61.70%、normal 90.34%、normal_fold 75.86%。
2. **RL PPO 微调**：`MultiRlRollout` 以预训练模型在 512×120 手（salt `44000000002`，explore=0.4，
   逐座对手池 HARD/冠军 ppo_v8/GTO/EASY/mania 抽替 = 50/20/20/5/5%，2~9 人桌、4 档起始筹码、
   lateProb=0.5）采真实牌局；`gate` 过滤只导出 699 个门控决策步 / 673 手有门控状态。
   `train_hybrid_gate.py` 用 PPO（4 epoch、lr 3e-4、batch 256、clip 0.2、ent 0.01）+ 启发式 CE 锚定
   （ANCHOR_W=1、NORMAL_W=16）继续只更新 165 行新权重；选第 3 epoch 为 `ppo_v9`。

关键教训：**只用 HARD 启发式标签、不加常规保留时**，在人工 probe 上防守极强，但正常局
（HARD 超池下注范围更紧）整体配对回归 -8.7±5.6 bb/100（64×200，seed offset 42e9，t=-3.02）。
加入 normal 保留 + RL 微调后恢复到与 ppo_v8 持平，说明启发式策略不能直接照搬，需由保留约束/RL
按对手统计与真实回报筛选。

## 4. 整体回归

`nn.MultiRunner` 配对（同种子同对手，64×200 手；配置 = 3/3、6/6、9/9、6/2、9/2，对手 HARD 与 GTO）：

- 种子族 **45e9**（128 种子×200 手）：HARD **+0.8±4.0**（t=0.38），GTO **+0.0±0.6**（t=0.17），
  合计 **+0.4±2.0 bb/100（t=0.40）**；逐配置配对差 -4.8 ~ +11.6，全部在噪声内。
- 种子族 **42e9**（64 种子×200 手）：合计 **-0.8±2.3（t=-0.69）**，同样无显著退化。

单元测试 **185 个全绿**（1 个完整自博弈基准默认跳过），新增：
`full491FeaturesBitIdenticalWithReference`、`probeDefenseGateActivatesOnOverbetAndKeepsBaseFeatures`，
并更新 `NnPolicyGameTest` 的 ppo_v9 端上逐种子定盘、`NnManiacResponseTest` 默认权重。

## 5. 复现与扩展

仓库根目录，需 JDK17 / Gradle 8.9 / `.venv` PyTorch：

```bash
export JAVA_HOME=<JDK17 安装目录>
export GRADLE=<Gradle 8.9 路径>
tools/nn/ppo_v9_train.sh [work_dir]
```

约 2 分钟（16 核）完成编译 → 采集三份数据 → 启发式预训练 → RL PPO 微调 → 打印 MD5。
默认工作目录 `tools/nn/build/ppo9`，不依赖 `/tmp`。预期：

```text
da2a9315b4e202dfacf88ae31e3abceb  tools/nn/build/ppo9/ppo_v9.mlp
da2a9315b4e202dfacf88ae31e3abceb  tools/nn/models/ppo_v9.mlp
```

评估命令：

```bash
CP="$(tools/nn/build_cp.sh)"
$JAVA_HOME/bin/java -cp "$CP" nn.ProbeEval tools/nn/models/ppo_v9.mlp 6 64 200 16 21000000000 1.5 1.0
python3 tools/nn/eval_fuse.py tools/nn/models/ppo_v9.mlp 64 200 45000000000 HARD
```

后续要加更多启发式策略（如新场景门控），沿用同一模式：在特征尾部追加「场景指示 + 基础特征复制 +
对手统计」新块并保持旧维不变，写对应采集器（启发式 + normal 保留），再用 `train_hybrid_gate.py`
做 CE 预训练与 `MultiRlRollout ... gate` + PPO 的门控 RL，最后用专项 probe + 全配置配对回归验收。
启发式只负责给出策略先验，是否保留由 normal 约束与真实牌局回报决定。
