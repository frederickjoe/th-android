# ppo_v10：ppo_v9 + check-raise 门控（RL + 启发式，2026-12-22）

针对 `ppo_v9` 不会 check-raise 的短板：新增「本街自己已过牌、面对首个下注」场景的 656 维门控适配器，
用 HARD 规则教师 + ppo_v9 常规保留做监督预训练，再用多桌 RL 轨迹做 PPO 微调。

- 权重：`app/src/main/assets/nn/ppo_v10.mlp`
  - `656 → 512 → 256 → 20`，472,852 参数，3,782,832 bytes，MD5 `b26ea1255336db5ea2b8794487837d55`
- 冻结基座：`tools/nn/models/ppo_v9.mlp`（MD5 `da2a9315b4e202dfacf88ae31e3abceb`）；
  `ppo_v9` 的旧 491 行输入权重、隐藏层和输出层全部冻结，只训练新增 165×512 行。
- 三端特征：`NnFeatures.kt` / `Features.java` / `ReferenceFeatures.java` 同步，
  `NnFeaturesTest` 对 656 维与 Reference 逐位对比。

## 1. 为什么需要改引擎/特征

此前 `ppo_v9` 对 HARD 的 check-raise 机会（自己本街过牌后面对下注）加注率仅 2.1%，对 GTO 仅 0.7%：
对手下注时引擎会把其他玩家 `hasActed` 重置为 `false`，旧特征无法知道「我本街已经过牌」。

- `PlayerState.checkedThisStreet`（默认 false）：过牌置 true；再行动（Fold/Call/Raise）、换街、开新局清零；
- 随 `GameEngine.toJson/restoreFrom` 序列化，时光机/进程恢复后一致；旧存档缺字段默认 false。
- `NnFeatures.checkRaiseGate` 条件（execute-only）：翻后、1~2 个在局对手、自己 `checkedThisStreet==true`、
  `streetBet==0`、面对下注、且本街加注计数 `<=1`（面对首个下注，不是再加注战）。

## 2. 656 维输入布局

| 维度 | 内容 |
|---|---|
| 0..490 | `ppo_v9` 原特征（含 326 抓鸡门控、491 大注防守门控） |
| 491 | check-raise 场景指示（`checkRaiseGate`） |
| 492..652 | 场景内 161 维基础/桌型特征复制（0..160） |
| 653..655 | 末次下注者 `probeRate` / `pfr` / `aggression` |

显存/权重上等价于在原 491 维后追加 165 维；门控未激活时新输入全 0，输出与 `ppo_v9` 逐位一致。

## 3. 训练迭代与教训

`CheckRaiseCollector`（NN 对 HARD，2~9 人桌、起始 1000/2000/3000/5000，固定 512 种子×100 手）：

- 尝试过 setup（主动过牌布局）+ 完整 HARD 标签：评估 128 种子×200 手 5 配置配对整体
  **-6.3±5.2 bb/100（t=-2.39）**，因为会改成过多过牌/跟注，否决；
- execute-only + 完整 HARD 标签：整体 **-8.9±5.1（t=-3.40）**，额外跟注代价大，否决；
- 最终方案：**execute-only + 只学 HARD 加注动作**（`mode=raise`：HARD 非加注时标签仍用 `ppo_v9`
  原动作，避免把弃牌改成跟注），并配 `mode=base` 常规保留。

采集（salt `47300000001`）：

| 文件 | 标签 | 样本（execute） |
|---|---|---:|
| `cr_raise.dat` | HARD 教师仅提供加注；其余保留 ppo_v9 动作 | 4,207 / 4,207 |
| `cr_base.dat` | ppo_v9 argmax 常规保留 | 4,270 / 4,270 |

训练（`train_hybrid_gate.py`，`BASE_DIM=491 IN_DIM=656`）：

1. **启发式预训练**：`EPOCHS=15 LR=1e-3 BATCH=2048 WD=1e-4 GUIDE_W=1 NORMAL_W=1 SEED=12345`；
   验证 guide_acc 80.29%、normal_acc 95.32%、normal_fold 84.07%。
2. **RL PPO 微调**：`MultiRlRollout`（当前模型 128 种子×120 手，explore 0.5，salt `48000000003`，
   逐座对手池 HARD/冠军 ppo_v9/GTO/EASY/mania=50/20/20/5/5%，2~9 人桌、4 档起始筹码、late=0.5，
   `gate` 过滤只导出 870 个 check-raise 门控步）；`train_hybrid_gate.py` PPO 4 epoch、lr 1e-4、
   batch 512、clip 0.2、ent 0.01、教师 CE 锚定 `ANCHOR_W=1 NORMAL_W=1`；取第 4 epoch 产出最终权重。

## 4. 效果

### check-raise 行为（`nn.StrategyStats`，6 人桌，64 种子×200 手，T6）

| 模型 | 对手 | check-raise 机会/手 | 加注率 | 跟注率 | 弃牌率 |
|---|---|---:|---:|---:|---:|
| `ppo_v9` | HARD | 2.45% | 2.1% | 6.8% | 91.1% |
| `ppo_v10` | HARD | 2.40% | **3.0%** | 4.9% | 92.1% |
| `ppo_v9` | GTO | 2.46% | 0.7% | 5.3% | 94.0% |
| `ppo_v10` | GTO | 2.52% | **1.6%** | 4.6% | 93.9% |

不再是无脑加注：弃牌率基本不变，主要把一部分过牌后面对下注的弃牌机会改成 check-raise，
同时保留常规跟注；对 GTO 的加注率约 2.3 倍。

### 大注防守未回退（`nn.ProbeEval`，T6，64×200，offset `21e9`）

| probe 尺度 | ppo_v9 弃牌 / 探针净赢 | ppo_v10 弃牌 / 探针净赢 |
|---|---|---|
| 1.5 池 | 56.9% / -645.6 | **50.2% / -807.2** |
| 2.0 池 | 61.2% / -686.8 | **55.2% / -835.2** |

### 整体强度（`nn.MultiRunner`，128 种子×200 手，offset `49e9`，5 配置=3/3、6/6、9/9、6/2、9/2）

| 对手 | 配对差（ppo_v10 − ppo_v9） | t |
|---|---:|---:|
| HARD | **-1.1 ± 6.5 bb/100** | -0.33 |
| GTO | **-2.1 ± 3.9 bb/100** | -1.03 |
| 合计 | **-1.6 ± 3.8 bb/100** | -0.82 |

差异不显著；`ppo_v10` 在常规局面基本保留 `ppo_v9` 强度，并学会在过牌后选择性 check-raise。
（早先 64×200 offset `45e9` 的初筛略正，但 128 种子确认以偏负但非显著为主，故如实采用确认口径。）

## 5. 复现

```bash
export JAVA_HOME=<JDK17 安装目录>
export GRADLE=<Gradle 8.9 路径>
tools/nn/ppo_v10_train.sh [work_dir]
```

约 1 分钟（16 核）完成编译 → 两套 656 维数据采集 → CE 预训练 → RL PPO → MD5：

```text
b26ea1255336db5ea2b8794487837d55  tools/nn/build/ppo10/ppo_v10.mlp
b26ea1255336db5ea2b8794487837d55  app/src/main/assets/nn/ppo_v10.mlp
```

评估：

```bash
CP="$(tools/nn/build_cp.sh)"
$JAVA_HOME/bin/java -cp "$CP" nn.StrategyStats app/src/main/assets/nn/ppo_v10.mlp HARD 64 200 16
$JAVA_HOME/bin/java -cp "$CP" nn.MultiRunner app/src/main/assets/nn/ppo_v10.mlp GTO 128 200 16 2000 49000000000 6 6
```

后续扩展策略门控沿用同一办法：追加独立场景特征块（旧维不变）→ 建采集器（启发式只提供高置信动作 + base 保留）
→ `train_hybrid_gate.py` 预训练 → `MultiRlRollout ... gate` PPO 微调 → 专项行为探针 + 128 种子确认回归。
