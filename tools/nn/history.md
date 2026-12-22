# AI 模型与难度演进历史

本文件保存从 AGENTS.md 移出的历史实验记录、旧模型复现命令与已否决策略。现行模型与当前操作规程见 AGENTS.md，
现行 `ppo_v7` 的完整说明见 [`ppo_v7.md`](ppo_v7.md)。

## BotBrain 难度与早期 NN 迭代

**标准档已升级为旧高手配置**（2026-12-17）：sims 600→1400、noise 0.055→0.010，BotBrain 内
范围建模（floors ×0.5→完整）、对手利用（exploitFor）、高级策略（读牌/SPR/多路/分街道）、
VPIP 校准、callMargin 全部按「非轻松档」放开——标准档 ≡ 旧高手引擎，与轻松档拉开差距：
标准 vs 轻松 30 种子×200 手实测 **+223.3 ± 81.7 bb/100**（旧标准 +167.1 ± 84.6）；
标准(新) vs 标准(新) 自检 +23.5 ± 53.6（≈0，符合预期）。与高手的差距由 NN 承担（NN vs 旧高手 +203）。

**v3 联盟自博弈尝试未胜出**（2026-12-17，ppo_v2 保持冠军）：122 维特征 + bc_v5（256×128，
光 BC 即 +40）+ 400 轮 PPO（联盟对手池 HARD/冠军/标准=40/40/20，champion=ppo_v2 固定）。
4 个候选多族盲测（25G/35G/45G，96×200/格）均未超过 v2 同族重测：best(iter30) 三族
-17.8 / +420.8 / +214.5（均值 +206，25G 族≈0）、iter330 均值 +173、iter220 均值 -58；
v2 为 +193.6 / +337.3 / +211.5（均值 +247.5，三族全正最稳）。教训：
① 跟踪 best（5G +390）与盲测脱节的教训再次验证；② 联盟池把 40% 采样分给固定冠军、
20% 给标准后，对 HARD 的专门火力被稀释——跟踪值从 iter30 的 +390 一路跌到中段 +100~+200，
best 停留在 iter30 说明 iter30 之后的 PPO 更新在打联盟池的意义上是「变好」、对 HARD 是「变差」；
③ 标准档升级后 BotBrain(NORMAL)≡BotBrain(HARD)，评估的「vs NORMAL」轴与「vs HARD」逐位相同，
不再提供独立信息，将来评估泛化需另找锚点（如 EASY 或外部引擎）。
122 维特征与联盟模式基建保留（append-only，旧模型只读前 84 维，行为不变），供后续训练尝试。

**v3b（配比修正）换代成功**（2026-12-17）：从 v3a 的 best（iter30）续训 400 轮，池改 **HARD 60% /
冠军 20% / 标准 20%**——v3a 的中段阴跌消失（跟踪值稳定 +150~+377）。4 候选盲测后 iter340/iter360
领先，但确认轮（全新族 55G/65G/75G）推翻 iter360（65G 族 **-577 ± 117** 崩溃，第一轮领先是选择噪声）；
iter340 逐种子配对（同种子同牌局同对手，AbRunner dump + 配对 t）初测 t=1.25 不显著，扩样到
12 族 1152 对后 **+47.4（t=4.61）** 过线，正式换代为 `ppo_v3`。方法沉淀：多族盲测 + 逐种子配对检验
（同种子=同牌局同对手，差值即纯策略差）是把「跟踪峰值」和「真实差距」分开的可靠工具。

**v4 纯续训自迭代尝试（未换代）**（2026-12-17）：从 ppo_v3 续训共 465 轮（池 HARD 60%/冠军 ppo_v3 20%/标准 20%，lr 5e-5），
跟踪值从 ~+400 一路滑到 -25；最有希望的两个 checkpoint 逐种子配对 vs ppo_v3 均显著为负
（≈iter85：6 族 -54.0，t=-3.15；≈iter185：-48.1，t=-2.80；65G/75G 族崩 150~250）。
结论：静态对手池的信息在 ppo_v3 已耗尽，对池继续训练只会向池特化漂移、丢掉对真实对手的稳健性。
**ppo_v3 封版**；进一步提升需换信息源——更深网络、CFR 族、新特征维度（结构级改动），属新项目。

**ppo_v4 特征升级换代成功**（2026-12-17）：特征从 122 维扩到 **153 维**（append-only，前 122 维逐位不变）：
122-129 较大/较小底牌花色 one-hot；130-133 公共牌四种花色张数/5；134-138 牌面纹理
paired/monotone/twoTone/connected/wetness；139-152 `HandAnalyzer.read` 的 topPair/overpair/strongMade/
relativeStrength/flushDraw/nutFlushDraw/openEnded/gutshot/straightDraw/comboDraw/overcards/outs/
blockerScore/vulnerable。`NnFeatures.kt`、`tools/nn/src/nn/Features.java`、`ReferenceFeatures.java` 三端一致。

- 全量 PPO 尝试（扩展初始化 ppo_v3 权重 + 新行置零，320 轮 lr 5e-5）：新增 31 行权重范数只从 0 长到 ~0.94
  （旧行范数 44.8 伴随漂移），选 ckpt 80 在 12 族（96×200）vs ppo_v3 仅 +16.2±25.3（t=1.26），不显著；
  153 维从零 BC 更差（6 族均值 vs ppo_v3 -376.2），均放弃。
- 差分学习率（成功路线）：冻结旧 122 行；新增 31 行 lr `2e-4`、其余层/偏置 lr `2e-5`；对手池 **HARD 60% /
  冠军 ppo_v3 20% / 标准 20%**，64 种子×60 手/轮，共 120 轮，`PPO_DIFF_LR=1 PPO_NEW_LR=0.0002
  PPO_BASE_LR=0.00002`。选 iter70（新行范数 ~1.10），开发 12 族（320G-540G）+95.2±22.0（t=8.48，胜率 61.4%），
  全新确认 12 族（560G-780G）+89.9±21.0（t=8.39，胜率 60.9%），合计均值 +92.6 bb/100，正式换代为 `ppo_v4`。
- 旧 `ppo_v3.mlp` 仍留在 assets 作兼容回归；`MlpPolicy.forward` 接受 `x.size >= inDim`，旧模型只读前 122 维。

**ppo_v5 全下疯子专项微调（2026-12-17）**：实测发现 `ppo_v4` 面对每手翻前 all-in 的玩家时，
6 人桌 97.0% / 9 人桌 96.0% 弃牌（人类白拿盲注），因为原联盟池只有 HARD/冠军/NORMAL，没有这类分布外对手。
解决方式不是推理端硬编码规则，而是训练时加入示例：

- `tools/nn/src/nn/RlRollout.java` 新增 `args[11]`（对应 `rl_loop3.sh` 环境变量 `MANIAC_PROB`）：
  以该概率在非 NN 座位中轮换选一个，变成“能加注就全下、否则跟注/过牌”的 maniac 对手，其余对手仍为共享 HARD；
  `maniacProb=0` 时不消耗随机数，旧轨迹逐位不变。
- 从 ppo_v4 以 lr 3e-5、64 种子×60 手/轮继续训练：先 80 轮 `MANIAC_PROB=0.25`，再从 iter80 续 110 轮
  `MANIAC_PROB=0.4`（冠军固定 ppo_v4，HARD/冠军/标准=60/20/20，余量给 maniac），选定 runB iter110 为 `ppo_v5`。
  选型教训：runB iter120 的 maniac 更激进，但正常 9 人桌配对 vs ppo_v4 掉到 -126.3±59.8（t=-4.14），故弃用。
- 专项评估工具 `tools/nn/src/nn/ManiacEval.java`（128 种子×30 手，人类每手全下，其余座位都是 NN）：
  - 6 人桌：ppo_v4 弃牌 97.0% / 跟注 2.8% / 人类净赢 +187.7 bb/100 / 破产 13/128
    → ppo_v5 弃牌 78.6% / 跟注 17.9% / 人类净输 -258.2 bb/100 / 破产 120/128。
  - 9 人桌：ppo_v4 弃牌 96.0% / 跟注 3.8% / 人类净赢 +255.8 bb/100 / 破产 32/128
    → ppo_v5 弃牌 56.1% / 跟注 38.5% / 人类净输 -83.4 bb/100 / 破产 116/128。
- 正常局回归（同种子配对 vs ppo_v4）：6 人桌 12 族 / 768 种子 **+2.5±28.3 bb/100（t=0.17）**；
  9 人桌 6 族 / 384 种子 **-10.3±59.6 bb/100（t=-0.34）**，均无显著退化（9 人桌绝对强度仍为 +420.2±53.8 vs HARD）。
  旧 `ppo_v4.mlp` 已由 `ppo_v5.mlp` 替换，历史权重在 git 记录中；`NnManiacResponseTest` 做端上专项回归。

## 多桌型/单挑/GTO 专项历史

### 4.2.1 CFR/GTO 参赛选手（工具侧）

`tools/nn` 自博弈框架新增 GTO 参赛对手 `nn.GtoBrain`（只在训练/评估工具里，不进入 APK，不影响端上对局）：

- **单挑短码**（有效筹码 ≤40bb）：`nn.PushFoldCfr` 用 CFR+ 求解 169 手牌类的推/弃纳什均衡；169×169 单挑胜率矩阵
  `tools/nn/data/eq169.bin` 由 `nn.Eq169` 生成并入库（4000 采样/对，8 线程约 3 秒）。这是目前最接近 GTO 的部分。
- **深码单挑/多人池翻前**：按 `PreflopRanges` 百分位 + 位置做开池/3bet/跟注/弃牌，不做对手建模。
- **翻后**：`MonteCarlo` 420 sims 胜率 + 底池赔率 + 固定频率混合价值/诈唬下注，不做读牌/对手统计。
- **联盟池接入**：`RlRollout` 新增 `args[12]=gtoProb`（缺省 0；0 时不消耗额外随机数，旧轨迹逐位不变），
  `oppKind=3` 时非 NN 座位全桌共享一个 `GtoBrain`；`rl_loop3.sh` 新增环境变量 `GTO_PROB` 透传该参数。
  回归验证：16 种子×60 手、`gtoProb=0` 时新旧轨迹 MD5 完全相同（`ac344814ef3c83c66f4387420d38f617`）。
  实验配比通常为 HARD 60% / 冠军 20% / GTO 20%（把原来的 NORMAL 20% 换成 GTO），余量归 NORMAL。
- **对照实验种子**：`rl_loop3.sh` 支持环境变量 `SALT_BASE` 固定发牌 salt（默认仍随机落在 900M+ 未用区域）。
- **评估工具**：
  - `nn.H2HRunner`：2 人单挑，报告 GTO 的 bb/100；对手可为 `HARD`/`NORMAL`/`EASY`/`GTO` 或 `nn:<model>`。
  - `nn.GtoTableRunner`：6 人桌 3 GTO vs 3 对手（或 3 NN vs 3 对手），模式 `GTO_VS_HARD` /
    `GTO_VS_NORMAL` / `GTO_VS_EASY` / `GTO_VS_GTO` / `NN_VS_GTO <model>` / `NN_VS_HARD <model>`。
- **发牌步长注意**：`H2HRunner`/`GtoTableRunner` 的种子步长用 `104_729L`。早先用 `1_000_003L` 时
  `CHECK_VS_CHECK` 出现 -5.6±0.6 bb/100 的固定座位偏利，换成 `104_729L` 后回到 -1.8±2.4；不要改回去。
  `RlRollout` 保留旧 `1_000_003L` 以兼容已有训练轨迹与评估口径（对照实验两边同种子，差值仍有效）。

复现（仓库根目录，先设置 `JAVA_HOME`、`GRADLE`：`CP="$(tools/nn/build_cp.sh)"`；无需 /tmp 文件）：

```bash
# 生成胜率矩阵（入库文件已生成，一般不用重跑）
$JAVA_HOME/bin/java -cp "tools/nn/build:$CP" nn.Eq169 tools/nn/data/eq169.bin 4000 8
# 编译工具
$JAVA_HOME/bin/javac -cp "tools/nn/build:$CP" -d tools/nn/build tools/nn/src/nn/*.java
# 单挑、6 人桌评估
$JAVA_HOME/bin/java -cp "tools/nn/build:$CP" nn.H2HRunner HARD 64 300 8 2000
$JAVA_HOME/bin/java -cp "tools/nn/build:$CP" nn.H2HRunner nn:app/src/main/assets/nn/ppo_v5.mlp 64 200 8 2000
$JAVA_HOME/bin/java -cp "tools/nn/build:$CP" nn.GtoTableRunner GTO_VS_HARD 32 200 8
# 20% GTO 联盟池 rollout（gtoProb 为 args[12]）
$JAVA_HOME/bin/java -cp "tools/nn/build:$CP" nn.RlRollout \
  app/src/main/assets/nn/ppo_v5.mlp 512 100 16 1.0 0.5 20261220 /tmp/league_gto.dat \
  app/src/main/assets/nn/ppo_v5.mlp 0.6 0.2 0.0 0.2
```

实测（2026-12-20；`H2HRunner` 报告 GTO 侧，`GtoTableRunner` 报告命令中 hero 侧，正数=报告方净赢；t 为均值/标准误）：

- 单挑 100bb vs HARD：**-30.8 ± 35.4（t=-1.70，64×300）**，约持平；50bb **+6.7 ± 23.8**；20bb **+8.0 ± 16.2**；
  GTO 自对弈 **+2.2 ± 30.4**（自洽）。
- 单挑 100bb vs NN(ppo_v5)：**+447.9 ± 104.8（t=8.38，64×200）**——`ppo_v5` 只在 6/9 人桌分布训练，
  单挑是分布外；GTO 的单挑范围与翻后策略在该分布外对手上优势明显。
- 6 人桌 3v3：GTO vs HARD **-20.5 ± 41.8（t=-0.96，32×200）**；vs EASY **+144.1 ± 46.6**；
  GTO 自对弈 **+20.4 ± 25.2**；NN(ppo_v5) vs GTO **+20.2 ± 34.4**。
- 20% 联盟池（固定 ppo_v5、512 种子×100 手、同 salt 配对，仅 20% 档由 NORMAL 换成 GTO）：
  learner 平均 `mean_bb` 从 **2.020** 降到 **1.624**，配对差 **-0.396 ± 0.168 bb/hand（t=-4.63）**；
  受影响 105 个种子差 **-1.932 ± 0.751 bb/hand（t=-5.04）**——GTO 在 20% 档比 NORMAL 更难打。
- 40 轮 PPO 对照（`SALT_BASE=9123456789`，64 种子×60 手/轮，lr 3e-5；control 为 HARD/冠军/NORMAL=60/20/20，
  GTO 组把 NORMAL 换成 GTO）：两边都在第 2 轮取得最高跟踪值（control +180.8、GTO +198.7）。
  独立盲测 128×200 vs HARD：base **+276.4 ± 53.9**，control best **+289.3 ± 41.9**（配对 vs base +12.8±49.6，
  t=0.51），GTO best **+323.7 ± 39.0**（vs base +47.3±53.1，t=1.74；vs control +34.4±44.3，t=1.52）——均未达
  95% 显著。6 人桌 64×200 对 GTO：base **-4.6 ± 23.3**、control best **+13.0 ± 19.8**、GTO best **+17.0 ± 21.3**
  （GTO best-base 配对 +21.6±21.9，t=1.94），但对 HARD 的配对差 -13.9±29.7，呈轻微向 GTO 特化趋势。
  40 轮 current 在独立盲测严重退化（control **-450.8 ± 170.8**、GTO **-587.1 ± 173.3**），因此本轮不换冠军。
  结论：GTO 可稳定接入并增加分布/压力，但当前训练配置没有证明能提升 NN；后续若续训需先解决小样本过拟合/退化。

### 4.2.2 单挑专项权重 ppo_v5_hu（2026-12-20）

背景：`ppo_v5` 只在 6/9 人桌分布训练，直接打 2 人单挑会在特征分布外严重变形（几乎 100% 开池/加注、
翻后只加注或弃牌）：`HuRunner` 100BB 对 HARD **-308.3 ± 74.8**、对 GTO **-316.4 ± 89.2 bb/100**。
因为 2 人桌也是大厅可选桌型，单挑专项权重从此独立维护：

- **直接继续 PPO 微调 ppo_v5 不奏效（已试并放弃）**：
  - 50% 种子改单挑（`RlRollout args[13]=huProb`，80 轮 lr 3e-5）：单挑最好仅 -229，6 人桌跟踪值一路退化；
  - 100% 单挑（40 轮）：单挑最好 -191（t≈2.9 但只对同一评估族），6 人桌同步崩；
  - 单模型混合监督（6 人桌自蒸馏 + 单挑 BC）：单挑 -16.5，但 6 人桌 +66.5（ppo_v5 +276.4）。
    结论：不要再用 6/9 人桌权重硬塞单挑梯度，按桌型分权重。
- **最终方案（BC/SFT，行为画像对齐 HARD）**：
  - `BcCollector` 增加桌人数参数（`main` 第 5 参 `players=2`；单挑模式破产自动补码 2000 以打满手数），
    采集单挑 HARD 自博弈样本：128 种子×800 手 / 418,197 样本（baseSeed 987654321）。
  - `tools/nn/train_sft.py` 从 ppo_v5 权重初始化做监督微调（15 epochs、lr 3e-4 cosine、batch 8192、
    acc=0.840），产物与 `tools/nn/models/ppo_v5_hu.mlp` 逐位一致
    （MD5 `3a6b12cf4aa47edf2be213e6db16ce1e`，599216 bytes）。
  - DAgger 工具 `nn.BcDagger`（NN 自己打单挑、在 NN 落点向 HARD 教师查标签）也试过：
    vs HARD +51.5 / vs GTO +63.1（100BB），但 50BB/20BB 更弱（+31.6/+36.8、+23.7/+16.3），未选入。
- **实测**（`nn.HuRunner`，64 种子×200 手，两族种子偏移 5e9/6e9，报告 NN 侧 bb/100；t 为均值/标准误）：

  | 起始筹码 | 对手 | 种子族 5e9 | 种子族 6e9 |
  |---|---|---|---|
  | 2000 (100bb) | HARD | **+46.4 ± 38.7** (t=2.35) | **+53.8 ± 35.6** (t=2.96) |
  | 2000 (100bb) | GTO | **+63.3 ± 30.1** (t=4.12) | **+54.6 ± 32.9** (t=3.25) |
  | 1000 (50bb) | HARD | **+50.8 ± 22.5** (t=4.43) | — |
  | 1000 (50bb) | GTO | **+49.7 ± 18.1** (t=5.39) | — |
  | 400 (20bb) | HARD | **+31.0 ± 11.8** (t=5.13) | — |
  | 400 (20bb) | GTO | **+25.3 ± 9.3** (t=5.34) | — |

  对比 ppo_v5 在 100bb 5e9 对 HARD/GTO 的 -308.3/-316.4，单挑提升约 **+355~+380 bb/100**。
  行为诊断（16×200 手）：SB 首动 fold/call/raise 37.6/28.1/34.3%（HARD 40.4/21.8/37.8），
  BB 面对加注 fold/call/raise 45.4/47.0/7.7%（HARD 47.7/45.9/6.3），翻后面对下注 fold/call/raise
  18.0/47.8/34.2%（HARD 21.0/43.9/35.1）——风格接近 HARD 但略更粘。
- **淘汰/缩桌不切换权重（2026-12-20 实测）**：权重选择以开局总座位数 `config.playerCount` 为准（只有 2 人桌用
  `ppo_v5_hu`），不按存活人数（`chips > 0`）动态切换。特征编码也固定按总座位数 n：5 个对手槽按相对座位
  `(seat+k+1)%n` 排列，淘汰座位 `active` 门控=0、**不会把剩余玩家压缩到前几个槽**；`opponents`、`folded`、
  `actorsAfter/n` 等仍按 n=6/9 计算，只有汇总类特征与 MC equity 按在局人数统计。
  实测 6 人桌仅剩 2 个有筹码座位（其余 `chips=0`；`HuRunner` 第 9 参 `tableSize=6`，64×200，种子族 5e9/6e9）：
  `ppo_v5` vs HARD **+76.1±53.1 / +47.8±47.8**，自对弈 **+15.9±38.5 / -12.5±48.2**；
  `ppo_v5_hu` vs `ppo_v5` **-365.8±169.8 / -582.2±147.6**、vs HARD **-728.0±129.8 / -910.5±108.9**。
  `ppo_v5_hu` 只在 n=2 的特征编码下训练，缩桌 6 人桌仍是 6 座编码（如 `opponents=5/5`），直接切换严重分布外。
  若要增强残局，需单独训练“总座位数固定、部分座位已淘汰（chips=0）”分布的模型，不能复用 `ppo_v5_hu`。
- **端上接入（历史，已并入 ppo_v7）**：本专项权重已作为 2 人桌教师蒸馏进单一桌型门控权重 `ppo_v7`
  （见 4.2.4）；`ppo_v5_hu.mlp` 保留在 `tools/nn/models/` 作复现/对照输入，不再单独路由。
- **复现**（仓库根目录，先设置 `JAVA_HOME` 与 `CP`）：

```bash
$JAVA_HOME/bin/java -cp "$CP" nn.BcCollector 128 800 16 tools/nn/build/hu_bc.dat 2 987654321
.venv/bin/python tools/nn/train_sft.py tools/nn/build/hu_bc.dat tools/nn/build/ppo_v5_hu.mlp 15 0.0003 \
  app/src/main/assets/nn/ppo_v5.mlp 8192
$JAVA_HOME/bin/java -cp "$CP" nn.HuRunner tools/nn/models/ppo_v5_hu.mlp HARD 64 200 16 2000 5000000000
$JAVA_HOME/bin/java -cp "$CP" nn.HuRunner tools/nn/models/ppo_v5_hu.mlp GTO 64 200 16 2000 5000000000
# 6 人桌淘汰到 2 人（tableSize 第 9 参）：对比 ppo_v5 / ppo_v5_hu
$JAVA_HOME/bin/java -cp "$CP" nn.HuRunner tools/nn/models/ppo_v5_hu.mlp \
  nn:app/src/main/assets/nn/ppo_v5.mlp 64 200 16 2000 5000000000 nodump 6
$JAVA_HOME/bin/java -cp "$CP" nn.HuFixtureDump tools/nn/models/ppo_v5_hu.mlp 8 100
# 可选 DAgger 采集：nn.BcDagger <nn.mlp> <seeds> <hands> <threads> <out.dat> [baseSeed]
```

### 4.2.3 多桌/淘汰缩桌权重 ppo_v6 + ppo_v6_3max（2026-12-20）

背景：线上 `ppo_v5` 只在 6/9 人桌分布训练，3/3 对规则 HARD 为 -60~-164 bb/100；缩桌/死座虽多数为正但
5e9 种子族 9/8 -38、部分多桌缩桌不稳。新增 `tools/nn/MultiRlRollout` / `MultiBcCollector` / `MultiRunner` /
`ElimRunner` / `MultiFixtureDump` 统一在「固定总座位 table、存活 live 2..table、死座 chips=0 不压缩对手槽」
分布上训练和评估（与端上 `Features` 编码完全一致），总座位 3~9、破产不补码直到剩 1 人再开新局。

- **通用权重 `ppo_v6.mlp`**（MD5 `27f745e53e21114894816ec406584503`，599216 bytes）：
  从 `ppo_v5` 以 `MultiRlRollout` 低学习率 5e-6 继续 PPO 50 轮（64 种子×60 手/轮，tables=3..9，lateProb=0.5，
  联盟池 HARD 60% / 冠军 ppo_v5 20% / NORMAL 20%），选跟踪稳定的 iter10；lr 3e-5 会严重遗忘已否决。
- **3 人桌专项 `ppo_v6_3max.mlp`**（MD5 `687c319fd16850542b7dcf0763f79a5d`，599216 bytes）：
  从通用 iter10 初始化，用 `tools/nn/train_mix.py` 1 epoch、lr 1e-5、batch 4096、hard_weight 0.5：
  3 人桌满员 BC 硬标签（`MultiBcCollector` 256 种子×200 手，242,297 样本，table=3 late=0）+
  回放蒸馏（通用 iter10 在 4~9 人桌 82,949 步 + 3 人桌缩 2 人 25,343 步）。
- **评估口径**：`MultiRunner`/`ElimRunner` 的 `HARD` 是规则标准难度 `BotBrain(HARD)`（≠ ppo_v5）。
  - `MultiRunner` 64 种子×200 手、种子族 8e9 全 35 个 `table/live` 配置：通用 `ppo_v6` 除 3/3 外 34/34 为正，
    配置均值 +80.1 vs `ppo_v5` +45.4，配对差 +34.7±11.3（config-t=6.00）；`ppo_v6_3max` 在 3/3 五个独立种子族
    （5/6/7/8/10e9）均正：+36.1/+26.4/+32.4/+41.1/+30.5，对 ppo_v5 配对提升 +101~+156（t=4.0~5.4）；
    3/2 五族均正：+97.4/+109.6/+75.2/+116.8/+88.3。按路由组合后 35/35 配置对 HARD 全部为正。
  - `ElimRunner` 真实自然淘汰 64 种子×300 手、种子族 9e9、table=3..9：每个桌子及每个存活人数桶全部为正
    （3 人桌整体 +55.0，4/5/6/7/8/9 人桌 +64.6/+60.3/+66.0/+107.6/+98.3/+57.3），整体 +72.7 vs ppo_v5 +69.1
    （配对差 +3.7±16.3，t=0.44，持平）。
  - 起始筹码 500/1000（25/50BB）抽测 3/3、6/6、9/9、6/2、9/2 均为正；250BB 深码 3/3、4/4 仍为负
    （属超出 100BB 训练分布的已知边界；3/3 仍较 ppo_v5 +440）。
- **端上路由（历史，已合并为 ppo_v7）**：本版曾按开局总座位数静态选择 2→ppo_v5_hu、3→ppo_v6_3max、
  4~9→ppo_v6，不按存活人数中途切换；`ElimRunner` 已覆盖固定总座位编码下的自然淘汰缩桌，不改变存档格式。
  2026-12-20 三套权重蒸馏为单一 161 维桌型门控权重 `ppo_v7`（见 4.2.4），`ppo_v6`/`ppo_v6_3max` 移入
  `tools/nn/models/` 仅作教师/复现输入。
- **复现**（仓库根目录，先设置 `JAVA_HOME`、`GRADLE`：`CP="$(tools/nn/build_cp.sh)"`；训练种子/盐按实际路径替换）：

```bash
# 通用权重：从 ppo_v5 低学习率多桌 PPO（每轮 rollout + train_ppo，共 50 轮选 iter10）
$JAVA_HOME/bin/java -cp "tools/nn/build:$CP" nn.MultiRlRollout <current.mlp> 64 60 16 1.0 <salt> \
  tools/nn/build/traj.dat app/src/main/assets/nn/ppo_v5.mlp 0.6 0.2 0.0 0.5 3,4,5,6,7,8,9
.venv/bin/python tools/nn/train_ppo.py <current.mlp> tools/nn/build/traj.dat <next.mlp> 0.000005 0.001 tools/nn/build/critic.pt
# 3 人桌专项：BC 采集 + 回放蒸馏 + train_mix 1 epoch
$JAVA_HOME/bin/java -cp "tools/nn/build:$CP" nn.MultiBcCollector tools/nn/build/bc_t3.dat 256 200 12 0.0 3 20261216
$JAVA_HOME/bin/java -cp "tools/nn/build:$CP" nn.MultiRlRollout tools/nn/build/iter_010.mlp 256 100 12 0.0 15100000000 \
  tools/nn/build/distill_46.dat tools/nn/build/iter_010.mlp 0.6 0.2 0.0 0.5 4,5,6,7,8,9
$JAVA_HOME/bin/java -cp "tools/nn/build:$CP" nn.MultiRlRollout tools/nn/build/iter_010.mlp 128 100 12 0.0 15200000000 \
  tools/nn/build/distill_t3late.dat tools/nn/build/iter_010.mlp 0.6 0.2 0.0 1.0 3
.venv/bin/python tools/nn/train_mix.py tools/nn/build/iter_010.mlp tools/nn/build/iter_010.mlp \
  tools/nn/build/distill_46.dat,tools/nn/build/distill_t3late.dat tools/nn/build/bc_t3.dat tools/nn/build/ppo_v6_3max 1 0.00001 4096 0.5 1.0
# 评估路由组合（3 人桌用 ppo_v6_3max，其余用 ppo_v6）
$JAVA_HOME/bin/java -cp "tools/nn/build:$CP" nn.MultiRunner tools/nn/models/ppo_v6.mlp HARD 64 200 16 2000 8000000000 6 2
$JAVA_HOME/bin/java -cp "tools/nn/build:$CP" nn.MultiRunner tools/nn/models/ppo_v6_3max.mlp HARD 64 200 16 2000 8000000000 3 3
$JAVA_HOME/bin/java -cp "tools/nn/build:$CP" nn.ElimRunner tools/nn/models/ppo_v6.mlp HARD 64 300 16 2000 9000000000 6
$JAVA_HOME/bin/java -cp "tools/nn/build:$CP" nn.MultiFixtureDump tools/nn/models/ppo_v6.mlp 4 50 6 2 0 2000
```

## BotBrain 读牌策略自博弈回归与已否决尝试

自博弈回归（6 人桌、100BB、并行基准，500 组种子 × 300 手）：相对加入本轮策略前的高手 AI 为 **+112.7 ± 26.6 bb/100（t=8.29）**，对标准 AI 为 **+278.9 ± 28.9（t=18.93）**。**曾经试过的 c-bet、强牌过牌埋伏、翻前挤压/4bet 诈唬会显著变弱（-51.7 ± 36.6，t=-2.77）；按对手弃牌率调整翻前偷盲/3bet 尺度也会拖后腿，均已移除，不要重新加回。**

## 三档互打历史基准（2026-11）

历史参考（2026-11，仅作参考，改动后应重跑）：

| 难度 | 新 AI bb/100 | 旧 AI bb/100 | 差值 | t |
|---|---:|---:|---:|---:|
| 轻松 | -81.4 | +81.4 | -81.4 ± 160.9 | -0.99 |
| 标准 | +144.1 | -144.1 | +144.1 ± 148.1 | 1.91 |
| 高手 | +291.8 | -291.8 | +291.8 ± 129.0 | 4.43 |

三档互打：

- 标准 vs 轻松：+167.1 ± 84.6（t=3.87）
- 高手 vs 标准：+109.3 ± 70.2（t=3.05）；换一组种子为 +59.3 ± 63.3（t=1.84）

## ppo_v9 大注防守门控（RL + 启发式，2026-12-22）

接续 `ppo_v8`：`ProbeEval` 发现 ppo_v8 对 1.0~2.0 池的超池 probe 过度弃牌（1.5 池弃牌 87%，探针甚至盈利
+35 bb/100），而 ppo_v8 抓鸡门控只覆盖 ≤下注前底池的小注。新增 491 维 `probeDefenseGate` 门控适配器
（追加 1 指示 + 161 复制 + 3 末次下注者统计），冻结 ppo_v8 只训练 165×512 行：先用 HARD 规则教师
（`BigProbeCollector`）+ ppo_v8 常规保留（`BigGateNormalCollector`）CE 预训练，再用 `MultiRlRollout ... gate`
采多桌真实牌局门控状态做 PPO 微调 + 教师锚定。最终 ppo_v9 将 1.5/2.0 池 probe 探针净赢压到 -646/-687 bb/100，
128 种子×200 手 5 配置对 HARD +0.8±4.0、GTO +0.0±0.6（合计 +0.4±2.0，整体持平）。只照搬 HARD 启发式标签
不做常规保留时整体回归 -8.7±5.6，验证了「启发式先验 + normal 保留 + RL 筛选」的必要性。
权重：`app/src/main/assets/nn/ppo_v9.mlp`（MD5 `da2a9315b4e202dfacf88ae31e3abceb`），ppo_v8 移至
`tools/nn/models/ppo_v8.mlp` 作冻结基座；复现 `tools/nn/ppo_v9_train.sh`，详见 [`ppo_v9.md`](ppo_v9.md)。


## ppo_v10 check-raise 门控（RL + 启发式，2026-12-22）

`ppo_v9` 对 GTO check-raise 加注率仅 0.7%（对 HARD 2.1%），根因是引擎重置 `hasActed` 后特征
无法识别「自己本街已过牌」。新增 `PlayerState.checkedThisStreet` 与 656 维 execute-only 门控
（1 指示 + 161 复制 + 3 统计），冻结 `ppo_v9` 只训练 165×512 行。迭代结论：
- setup + 完整 HARD 标签整体 **-6.3±5.2**（t=-2.39，128×200 5 配置）；
- execute-only + 完整 HARD 标签 **-8.9±5.1**（t=-3.40），额外跟注拖累；
- 最终 execute-only + 只学 HARD 加注动作（非加注用 ppo_v9 标签）+ RL PPO 微调：check-raise 加注率
  对 HARD 2.1%→3.0%、对 GTO 0.7%→1.6%，弃牌/跟注比例基本不变；128×200 offset 49e9 整体配对差
  **-1.6±3.8 bb/100（t=-0.82）**（HARD -1.1±6.5、GTO -2.1±3.9）无显著退化；大注 probe 防守保持。
  权重 `app/src/main/assets/nn/ppo_v10.mlp`（MD5 `b26ea1255336db5ea2b8794487837d55`），
  `ppo_v9` 移入 `tools/nn/models/ppo_v9.mlp`；复现 `tools/nn/ppo_v10_train.sh`，详见 [`ppo_v10.md`](ppo_v10.md)。
