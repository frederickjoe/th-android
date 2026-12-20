# AI 难度与模型接入（现行）

现行 `ppo_v7` 的结构、训练、复现与评估数据见 [`../tools/nn/ppo_v7.md`](../tools/nn/ppo_v7.md)；
历史实验、旧模型与 GTO/CFR 工具见 [`../tools/nn/history.md`](../tools/nn/history.md)。

**高手档由单一桌型门控 NN 融合权重 `ppo_v7.mlp` 驱动**（2026-12-20 起）：
`GameViewModel.createBrain` 在 HARD 档创建 `nn.NnPlayer`，所有桌型（2~9 人）统一加载
`app/src/main/assets/nn/ppo_v7.mlp`（161 维输入 = 153 基础特征 + 8 维本桌总座位数 2~9 one-hot 门控，
512×256 网络；由原 2/3/4~9 人三套教师权重蒸馏而来）。`assetForPlayerCount(2..9)` 统一返回该权重；
权重缺失/损坏时回退 `BotBrain(HARD)`；接口与存档 `opponentStats` 兼容。旧 `ppo_v5.mlp`/`ppo_v3.mlp`
留在 assets 作回归对照，三套教师权重移入 `tools/nn/models/`（仅作复现/对照输入，不入 APK）。
端上等价性由 `NnPolicyGameTest`（ppo_v5 旧权重 + ppo_v7 在 2/2、3/3、3/2、6/6、6/2、9/2 逐种子定盘）
与 `NnFeaturesTest`（153 基础维逐位一致 + 161 维门控）守护；详细训练/评估/复现见 `tools/nn/ppo_v7.md`。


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

高级策略由 `BotBrain.advancedStrategies` 与 `advancedFeatures` 位掩码控制，默认全开且**所有非轻松档**（标准/高手）生效。这两个开关是自博弈 A/B 回归用的内部参数，不要在 UI 暴露。

调整 AI 后必须跑单元测试，并做一次 AI 自博弈回归（见 [`testing.md`](testing.md) 5.8）；已否决策略与历史回归数据见
[`tools/nn/history.md`](tools/nn/history.md)，不要重新加回。历史模型、GTO/CFR 工具与复现命令也在该文档；
现行 `ppo_v7` 的结构、训练/复现与评估见 [`tools/nn/ppo_v7.md`](tools/nn/ppo_v7.md)。

### 4.2.1 桌型门控融合权重 ppo_v7（2026-12-20）

三套专项权重（2 人 `ppo_v5_hu`、3 人 `ppo_v6_3max`、4~9 人 `ppo_v6`）蒸馏为单一 161 维输入
（153 基础特征 + 8 维本桌总座位数 2~9 one-hot 门控）的 `161→512→256→20` 网络
`app/src/main/assets/nn/ppo_v7.mlp`（1,755,312 bytes，MD5 `fa4b9bcb01dc59731b3f991245ea5937`）。
教师权重在 `tools/nn/models/`；详细训练、评估与端上对接见 [`tools/nn/ppo_v7.md`](tools/nn/ppo_v7.md)。
一条命令复现（同机逐位得到相同 MD5）：

```bash
export JAVA_HOME=<JDK17> GRADLE=<gradle-8.9>
tools/nn/fuse_table_gate.sh
```
