# AI 难度与模型接入（现行）

现行 `ppo_v10`（`ppo_v9` + execute-only check-raise 门控，RL + HARD 启发式训练）的结构、训练、复现与评估见
[`../tools/nn/ppo_v10.md`](../tools/nn/ppo_v10.md)；`ppo_v9`（ppo_v8 + 大注防守门控）基座见
[`../tools/nn/ppo_v9.md`](../tools/nn/ppo_v9.md)；`ppo_v8`（ppo_v7 + 抓鸡门控）基座见
[`../tools/nn/ppo_v8.md`](../tools/nn/ppo_v8.md)；`ppo_v7` 桌型融合基座见
[`../tools/nn/ppo_v7.md`](../tools/nn/ppo_v7.md)；历史实验、旧模型与 GTO/CFR 工具见
[`../tools/nn/history.md`](../tools/nn/history.md)。

**高手档由单一 NN 融合权重 `ppo_v10.mlp` 驱动**：
`GameViewModel.createBrain` 在 HARD 档创建 `nn.NnPlayer`，所有桌型（2~9 人）统一加载
`app/src/main/assets/nn/ppo_v10.mlp`（656 维输入 = `ppo_v9` 491 维 + 165 维 execute-only check-raise
门控适配特征；512×256 网络；冻结 `ppo_v9` 全部旧权重，用 HARD 规则教师加注标签 + 常规保留 + RL PPO
微调新增行；门控在本街已过牌后面对首个下注时激活，否则输出与 `ppo_v9` 一致）。
`assetForPlayerCount(2..9)` 统一返回该权重；权重缺失/损坏时回退 `BotBrain(HARD)`；接口与存档
`opponentStats` 兼容。旧 `ppo_v5.mlp`/`ppo_v3.mlp` 留在 assets 作回归对照，`ppo_v8`/`ppo_v7`/
`ppo_v6`/`ppo_v6_3max`/`ppo_v5_hu` 在 `tools/nn/models/` 作基座/教师/复现输入（不入 APK）。
端上等价性由 `NnPolicyGameTest`（ppo_v5 旧权重 + ppo_v10 在 2/2、3/3、3/2、6/6、6/2、9/2 逐种子定盘）
与 `NnFeaturesTest`（153 基础维、161 桌型门控、326 抓鸡门控、491 大注防守门控、656 check-raise 门控与 Reference 逐位一致）守护。


| 难度 | 决策引擎 | 范围建模 | 对手利用 | sims | noise | 犯错 |
|---|---|---|---|---|---|---|
| EASY | BotBrain | 否（随机牌） | 否 | 320 | 0.090 | 2.5% 多跟/乱开一枪 |
| NORMAL | BotBrain（=旧高手配置） | 完整 | 完整 | 1400 | 0.010 | 无 |
| HARD | **NnPlayer**（回退：BotBrain） | 完整（MC equity 300 sims 进特征） | 完整（exploitFor 乘数进特征） | 1400* | 0.010* | 无 |

*标注：HARD 行的 sims/noise/犯错描述的是回退引擎 BotBrain；NN 精英为纯前向推理，无采样噪声。

高手难度额外启用一组读牌策略（`engine/HandAnalyzer.kt`）：

- 按牌面干湿选择下注尺度：干燥面小球、湿润面大注保护；河牌坚果对跟注站可以超池。
- 8 张以上强听加注、河牌阻断牌诈唬、对跟注站做薄价值下注。
- 对被动玩家少抓诈唬、对激进玩家多抓。
- 对手本手范围下限按对手 VPIP 校准，不再一律按固定阈值收紧。
- 对手翻后弃牌率按 flop/turn/river 分街道统计（`OpponentModel.foldToBetOn`，样本少时向整体收缩），弃牌率估算和对手风格乘数都按当前街道取值；翻前弃牌不再混进翻后弃牌率。
- 多路底池把所有对手的弃牌概率连乘，估计「全部弃牌」的概率。
- 低 SPR（筹码底池比）时降低强牌阈值并加大下注；剩余筹码不超过约 1.25 倍底池时按 equity 阈值推满。

支持**自定义混合难度**：大厅逐个机器人选择 轻松/标准/高手，`RoomConfig.botDifficulties` 按座位保存；
`GameViewModel` 为每个出现的难度各建一个 brain（同难度共享），所有 brain 喂同一份全桌动作流，
各座位 `PlayerState.difficulty` 随快照恢复。牌桌机器人头像右下角以纯图形徽章区分难度等级
（绿 1 点 / 蓝 2 点 / 橙红 3 点，无文字），单人档位默认行为不变。

高级策略由 `BotBrain.advancedStrategies` 与 `advancedFeatures` 位掩码控制，默认全开且**所有非轻松档**（标准/高手）生效。这两个开关是自博弈 A/B 回归用的内部参数，不要在 UI 暴露。

调整 AI 后必须跑单元测试，并做一次 AI 自博弈回归（见 [`testing.md`](testing.md) 5.8）；已否决策略与历史回归数据见
[`tools/nn/history.md`](tools/nn/history.md)，不要重新加回。历史模型、GTO/CFR 工具与复现命令也在该文档；现行 `ppo_v10` 的 check-raise 门控与
RL+启发式训练细节见 [`tools/nn/ppo_v10.md`](tools/nn/ppo_v10.md)。

### 4.2.1 ppo_v8（ppo_v7 + 抓鸡门控，2026-12-20；ppo_v9 基座）

- `ppo_v7` 基座：161 维输入（153 基础 + 8 维本桌人数 one-hot）的 `161→512→256→20` 网络
  `tools/nn/models/ppo_v7.mlp`（MD5 `fa4b9bcb01dc59731b3f991245ea5937`），由 2/3/4~9 人三套专项
  权重蒸馏；两套训练均可逐位复现（`tools/nn/fuse_table_gate.sh` / `tools/nn/ppo_v7.md`）。
- `ppo_v8` 现行：冻结 ppo_v7 权重，只训练 326 维输入中的 165×512 抓鸡门控适配行
  （165 维中 1 维场景指示 + 161 维场景特征复制 + 3 维末次下注者统计）；
  `smallFirstBetContext && opponent.probeRate(lastAggressor) >= 0.6` 时激活。
  对 HARD 15 配置 64×200：ppo_v7 +96.4 vs ppo_v8 +94.0（配对差 2.4±2.6）；对 GTO 持平
  （+0.3±2.0）；探针偷池者 1/3~1/2 池盈利从 +78/+96 压到 -356/-441。详细数据与复现见
  [`tools/nn/ppo_v8.md`](tools/nn/ppo_v8.md)。

### 4.2.2 ppo_v9（ppo_v8 + 大注防守门控，RL + 启发式，2026-12-22；ppo_v10 基座）

- 权重 `tools/nn/models/ppo_v9.mlp`（491→512→256→20，3,106,992 bytes，MD5
  `da2a9315b4e202dfacf88ae31e3abceb`），冻结 `ppo_v8` 旧 326 行及隐藏/输出层，只训练新增 165×512 行。
- 追加 165 维「大注防守」门控：1 维场景指示（翻后首次下注且下注额超过下注前底池）+ 161 维基础/桌型特征复制
  + 3 维末次下注者统计；门控未激活时与 `ppo_v8` 逐位一致。
- 两阶段「RL + 启发式」：`BigProbeCollector` 采超池 probe 的 HARD 规则教师标签 + `BigGateNormalCollector`
  采常规 `ppo_v8` 标签做 CE 预训练；`MultiRlRollout ... gate` 采真实牌局门控状态做 PPO 微调并保留教师锚定。
- 效果：`ProbeEval` 1.5/2.0 池 probe 探针净赢从 ppo_v8 的 +35/-15 压到 -646/-687 bb/100，弃牌率
  87%→57%/61%；128 种子×200 手 5 配置配对 vs ppo_v8：对 HARD +0.8±4.0、对 GTO +0.0±0.6，
  合计 +0.4±2.0（t=0.40），整体强度持平。详细数据、复现脚本 `tools/nn/ppo_v9_train.sh` 见
  [`tools/nn/ppo_v9.md`](tools/nn/ppo_v9.md)。


### 4.2.3 现行权重 ppo_v10（ppo_v9 + execute-only check-raise 门控，RL + 启发式，2026-12-22）

- 权重 `app/src/main/assets/nn/ppo_v10.mlp`（656→512→256→20，3,782,832 bytes，MD5
  `b26ea1255336db5ea2b8794487837d55`），冻结 `ppo_v9` 全部旧权重，只训练新增 165×512 行。
- 追加 165 维 execute-only check-raise 门控：1 维场景指示（翻后 1~2 人底池、自己本街
  `checkedThisStreet` 且面对首个下注）+ 161 维基础/桌型复制 + 3 维末次下注者统计；未激活与 `ppo_v9` 一致。
- 引擎新增 `PlayerState.checkedThisStreet`（随快照/时光机序列化）；用 `CheckRaiseCollector` 的
  raise-only HARD 教师标签（HARD 非加注保留 ppo_v9 动作）+ ppo_v9 常规保留预训练，再 RL PPO 微调。
- 效果：check-raise 加注率对 HARD 2.1%→**3.0%**、对 GTO 0.7%→**1.6%**，弃牌/跟注结构基本不变；
  128 种子×200 手 5 配置配对 vs ppo_v9：HARD -1.1±6.5、GTO -2.1±3.9、合计 -1.6±3.8（t=-0.82），
  无统计显著退化；大注 probe 防守继续保持（1.5/2.0 池探针净赢 -807/-835 vs ppo_v9 -646/-687）。
  早期 setup+完整教师、execute+完整教师分别整体退化 -6.3/-8.9，已否决。详细见 [`tools/nn/ppo_v10.md`](tools/nn/ppo_v10.md)。
