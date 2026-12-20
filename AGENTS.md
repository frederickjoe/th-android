# AGENTS.md

本文件写给在本仓库工作的开发者 / AI Agent。目标是：**改代码后能稳定构建、跑测试、在真机上验证、并安全发布**。

---

## 1. 项目速览

- 纯离线 Android 德州扑克：1 名真人 + 1~8 个机器人；另支持 WiFi Direct 面对面联机（局域网内，无需互联网）。
- Kotlin + Jetpack Compose + Material3，单 Activity，竖屏。
- 包名：`com.hfq.holdem`
- 版本：`versionCode = 2`，`versionName = 2.0`
- `minSdk = 24`，`targetSdk = 35`，`compileSdk = 35`
- 入口：`com.hfq.holdem/.MainActivity`（`launchMode=singleTask`，全局只保留一个实例/任务，避免从旧任务退回时看到残留牌局）
- 仅“垃圾话”功能会访问 LLM 服务；牌局本身完全离线。

核心不变量：

1. 输光筹码不弹模态框；桌上仍有至少两个机器人时，底部显示「返回大厅 / 继续观战 / 再借初始筹码」，观战每手结束都会再次询问。
2. 每手结束必须手动点「开始下一手」。
3. 主动「离桌」才回大厅并清存档；进程被系统杀掉后重开必须恢复整局。
4. 时光机器回退后，当前手和后续手牌的**发牌顺序必须不变**。
5. 垃圾话上下文不能包含未摊牌的底牌。
6. 三档 AI 必须有明显强弱梯度，不要调成三档一样。

---

## 2. 环境与路径

按当前机器的实际情况设置下列变量，不要在文档里写死本机路径：

```bash
export JAVA_HOME=<JDK 17 安装目录>
export ANDROID_HOME=<Android SDK 目录>
export GRADLE=<Gradle 8.9 可执行文件路径>
export BUILD_TOOLS=$ANDROID_HOME/build-tools/35.0.0
```

项目**没有** `gradlew` wrapper，使用本机安装的 Gradle 8.9。

测试设备（真机或模拟器，按实际环境选择）每次先确认：

```bash
adb devices -l
adb shell wm size
adb shell wm density
```

屏幕尺寸和密度以设备实际返回为准，不要硬编码点击坐标。模拟器用法见 5.0。

---

## 3. 构建与测试

先设置环境变量（后续命令都假设已设置）：

```bash
export JAVA_HOME=<JDK 17 安装目录>
export ANDROID_HOME=<Android SDK 目录>
export GRADLE=<Gradle 8.9 可执行文件路径>
export BUILD_TOOLS=$ANDROID_HOME/build-tools/35.0.0
```

### 3.1 单元测试（不需要真机）

```bash
cd <项目根目录>
$GRADLE -p . testDebugUnitTest --console=plain
```

当前共 **175 个单元测试**（其中 1 个完整自博弈回归默认跳过，见 5.8），覆盖：

- 牌型评估、蒙特卡洛胜率
- NN 153 维特征（花色/听牌/牌面纹理）逐位一致性、旧 122 维 ppo_v3 前缀兼容、ppo_v5/ppo_v6/ppo_v6_3max 端上全链路逐种子定盘（含满员与死座缩桌）、按开局桌型权重路由、全下疯子专项响应回归
- 多人底池份额：观战胜率按在局玩家计算且相加恒为 100%，整数百分比用最大余数法取整
- 牌局状态序列化 / 恢复
- 固定种子发牌（时光机一致性）
- 发牌日志；摊牌时按玩家写出底牌和牌型，并列出所有赢家结果
- 筹码面额拆分、同额一致性、底池筹码组成与收支；弃牌结束时赢家收走整池（大盲 walk 显示 30 而非退回后的 20，短码全下只退回赢家吃不到的部分）
- 筹码侧视图花纹投影：正面花纹宽度、边缘细条、跨 2π 与背面不可见
- 翻前范围百分位
- 高手读牌：牌面纹理、成牌相对强度、听牌/补张、阻断牌
- 高手按对手 VPIP 校准本手范围下限（仅 HARD 生效）
- 对手分街道（flop/turn/river）弃牌率、收缩与序列化，以及按街道的对手利用乘数
- 对手建模统计与序列化
- 风格判定全部分支、优先级与 2/3/4/6/7/9 人桌阈值
- 提示词时间线窗口：30 条吐槽 + 90 条动作、顺序与穿插
- 中英文资源：每个 `R.string` 都有非空兜底文案
- 默认昵称按语言随机生成，并把旧版「你 / You」占位名迁移掉
- 发言文本 `名字说：` 格式与旧存档兼容
- 自己的底牌插入时间线：本手开始之后或本手首条事件之前
- 垃圾话提示词不提真人/机器人身份、要求优先接最后一句发言的话茬；可针对当前最新局面自由发挥（可嘲讽、骂人、发泄等，不限制只提一个玩家），要简短犀利有节目效果
- 思考参数模式：自动识别 DeepSeek/通义/OpenAI o 系列，手动模式与不发送
- AI 合法性模拟
- 座位布局调试

只跑某一类：

```bash
$GRADLE -p . testDebugUnitTest --tests "com.hfq.holdem.OpponentModelTest" --console=plain
```

### 3.2 Debug 构建

```bash
JAVA_HOME=$JAVA_HOME ANDROID_HOME=$ANDROID_HOME \
  $GRADLE -p . assembleDebug --console=plain
```

产物：`app/build/outputs/apk/debug/app-debug.apk`

### 3.3 Release 构建 + 签名

```bash
JAVA_HOME=$JAVA_HOME ANDROID_HOME=$ANDROID_HOME \
  $GRADLE -p . assembleRelease --console=plain

cd app/build/outputs/apk/release
$BUILD_TOOLS/zipalign -f -p 4 app-release-unsigned.apk app-release-aligned.apk

$BUILD_TOOLS/apksigner sign \
  --ks ~/.android/debug.keystore \
  --ks-key-alias androiddebugkey \
  --ks-pass pass:android \
  --key-pass pass:android \
  --out TexasHoldem-2.0.apk \
  app-release-aligned.apk

$BUILD_TOOLS/apksigner verify --verbose TexasHoldem-2.0.apk | head -3
md5sum TexasHoldem-2.0.apk
```

预期签名结果：

```text
Verified using v1 scheme (JAR signing): false
Verified using v2 scheme (APK Signature Scheme v2): true
```

说明：这是**用本机 debug keystore 签名的 release APK**，用于侧载分享，不是上架签名。

### 3.4 构建坑

- `gradle ... | tail` 会吞掉 Gradle 的退出码。**不要**在构建失败后继续签名/安装。
  推荐：

  ```bash
  $GRADLE ... > /tmp/build.log 2>&1
  tail -3 /tmp/build.log
  grep -q "BUILD SUCCESSFUL" /tmp/build.log && echo OK || echo FAILED
  ```

- 如果没有设置 `JAVA_HOME`，Gradle 可能直接报 `java: 未找到命令`。
- `local.properties` 包含本机 SDK 路径，已被 `.gitignore` 忽略，不要提交。

---

## 4. 代码地图与关键逻辑

| 文件 | 职责 |
|---|---|
| `engine/GameEngine.kt` | 牌局状态机、下注轮、发牌、摊牌、`toJson/restoreFrom` |
| `engine/BotBrain.kt` | AI 决策、翻前范围、翻后 EV、对手建模接入 |
| `engine/HandAnalyzer.kt` | 高手难度读牌：牌面纹理、成牌相对强度、听牌/补张、阻断牌 |
| `engine/MonteCarlo.kt` | 范围化胜率模拟 |
| `engine/PreflopRanges.kt` | 169 手牌类百分位、位置开池/跟注阈值 |
| `engine/OpponentModel.kt` | VPIP/PFR/弃牌率/激进度统计、按桌人数校准的风格标签 |
| `engine/HandEvaluator.kt` | 牌型比较与描述 |
| `GameViewModel.kt` | 游戏驱动、LLM 上下文、气泡、日志、时光机、自动存档 |
| `GameStateStore.kt` | `saved_game_v1` 存档读写 |
| `TimeMachinePoint.kt` | 内存中的时光机快照结构 |
| `ui/TableScreen.kt` | 牌桌、座位、气泡、日志、吐槽、时光机、发言弹窗 |
| `ui/ChipTable.kt` | 筹码实体层：座位筹码堆、下注取钱找零、底池散落、结算逐枚飞向赢家 |
| `ui/LobbyScreen.kt` | 大厅、昵称/头像、高级设置 |
| `ui/LlmSettingsDialog.kt` | 显示胜率/时光机/垃圾话/LLM 配置 |
| `ui/MultiplayerScreens.kt` | 联机创建/加入房间、等待室 |
| `engine/ChipDenominations.kt` | 面额拆分；初始筹码堆按面额分散分配（`spread`） |
| `engine/ChipAllocator.kt` | 底池筹码分配与从筹码堆取钱（纯函数，单测覆盖） |
| `llm/LlmService.kt` | OpenAI 兼容请求；按思考模式添加 `thinking.type` / `enable_thinking` / `reasoning_effort` |
| `net/` | WiFi Direct 联机：协议、房主服务器、客人客户端、快照脱敏、座位旋转 |

### 4.1 存档与 SharedPreferences

`holdem_lobby` 偏好键：

- `saved_game_v1`：整局 JSON
- `nickname`、`avatar`
- `room_player_count`、`room_starting_chips`、`room_big_blind`、`room_difficulty`：大厅桌设置，点「开始牌局」时落盘，重进大厅恢复（牌局内以 `saved_game_v1` 为准）
- `llm_base_url`、`llm_api_key`、`llm_model`、`llm_thinking_enabled`、`llm_thinking_mode`、`llm_trash_talk`
- `show_win_rate`、`time_machine_enabled`
- `app_language`：界面语言（`system` / `en` / `zh`）

存档 `saved_game_v1` 里新增字段必须提供默认值，保证旧存档可读。

### 4.2 AI 难度

**高手档由 NN 精英策略驱动**（2026-12-20 起按开局桌型静态路由三套权重）：
`GameViewModel.createBrain` 在 HARD 档按 `playerCount` 调 `NnPlayer.assetForPlayerCount()`：
- **4~9 人桌**：通用权重 `app/src/main/assets/nn/ppo_v6.mlp`（586KB，153 维特征 256×128 网络；ppo_v5 在多桌/
  淘汰/缩桌分布上低学习率继续 PPO，选 iter10）；
- **3 人桌**：专项权重 `app/src/main/assets/nn/ppo_v6_3max.mlp`（修复 ppo_v5 3/3 打不过标准难点，并覆盖 3 人桌缩 2 人）；
- **2 人桌**：单挑专项 `app/src/main/assets/nn/ppo_v5_hu.mlp`（见 4.2.2）。
权重缺失/损坏时先回退通用 `ppo_v6`，再回退 `BotBrain(HARD)`。三套权重共用 `PlayerBrain`/`OpponentModel` 接口，
对手统计、风格画像、存档 `opponentStats` 无缝共用。旧 `ppo_v5.mlp`/`ppo_v3.mlp` 保留作回归对照。
`PlayerBrain` 接口统一实现，详见 4.2.3。
ppo_v4 在 ppo_v3 的 122 维特征后 append-only 追加 31 维花色/听牌/牌面纹理（见 4.2 下文）；24 个独立种子族 /
2304 种子逐种子配对 vs ppo_v3 均值 **+92.6 bb/100**（开发 12 族 +95.2±22.0，t=8.48，胜率 61.4%；
全新确认 12 族 +89.9±21.0，t=8.39，胜率 60.9%）。ppo_v5 在 ppo_v4 基础上加入全下疯子对手样本微调，
修复了人类每手 all-in 时 NN 过度弃牌的问题（详见下文）；正常 6/9 人桌对 HARD 相对 ppo_v4 无显著回退。
端上等价性由 `NnPolicyGameTest`（ppo_v5 旧权重 + 现行 ppo_v6 / ppo_v6_3max 满员与死座缩桌逐种子净筹码
与训练管线精确相等；另断言 `assetForPlayerCount` 路由）与 `NnFeaturesTest`（153 维 bit 级一致）守护；
`MlpPolicyTest` 保留旧 122 维 ppo_v3 前缀兼容检查，`NnManiacResponseTest` 守住 ppo_v5 与现行默认权重的全下疯子响应。
训练管线与历史见 `tools/nn/`。

| 难度 | 决策引擎 | 范围建模 | 对手利用 | sims | noise | 犯错 |
|---|---|---|---|---|---|---|
| EASY | BotBrain | 否（随机牌） | 否 | 320 | 0.090 | 2.5% 多跟/乱开一枪 |
| NORMAL | BotBrain（=旧高手配置） | 完整 | 完整 | 1400 | 0.010 | 无 |
| HARD | **NnPlayer**（回退：BotBrain） | 完整（MC equity 300 sims 进特征） | 完整（exploitFor 乘数进特征） | 1400* | 0.010* | 无 |

*标注：HARD 行的 sims/noise/犯错描述的是回退引擎 BotBrain；NN 精英为纯前向推理，无采样噪声。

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

高手难度额外启用一组读牌策略（`engine/HandAnalyzer.kt`）：

- 按牌面干湿选择下注尺度：干燥面小球、湿润面大注保护；河牌坚果对跟注站可以超池。
- 8 张以上强听加注、河牌阻断牌诈唬、对跟注站做薄价值下注。
- 对被动玩家少抓诈唬、对激进玩家多抓。
- 对手本手范围下限按对手 VPIP 校准，不再一律按固定阈值收紧。
- 对手翻后弃牌率按 flop/turn/river 分街道统计（`OpponentModel.foldToBetOn`，样本少时向整体收缩），弃牌率估算和对手风格乘数都按当前街道取值；翻前弃牌不再混进翻后弃牌率。
- 多路底池把所有对手的弃牌概率连乘，估计「全部弃牌」的概率。
- 低 SPR（筹码底池比）时降低强牌阈值并加大下注；剩余筹码不超过约 1.25 倍底池时按 equity 阈值推满。

高级策略由 `BotBrain.advancedStrategies` 与 `advancedFeatures` 位掩码控制，默认全开且**所有非轻松档**（标准/高手）生效。这两个开关是自博弈 A/B 回归用的内部参数，不要在 UI 暴露。

自博弈回归（6 人桌、100BB、并行基准，500 组种子 × 300 手）：相对加入本轮策略前的高手 AI 为 **+112.7 ± 26.6 bb/100（t=8.29）**，对标准 AI 为 **+278.9 ± 28.9（t=18.93）**。**曾经试过的 c-bet、强牌过牌埋伏、翻前挤压/4bet 诈唬会显著变弱（-51.7 ± 36.6，t=-2.77）；按对手弃牌率调整翻前偷盲/3bet 尺度也会拖后腿，均已移除，不要重新加回。**

调整 AI 后必须跑单元测试，并做一次 AI 自博弈回归（见 5.8）。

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

复现（仓库根目录，`CP=$(cat /tmp/thbench/cp.txt)`，先设置 `JAVA_HOME`）：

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
    acc=0.840），产物与 `app/src/main/assets/nn/ppo_v5_hu.mlp` 逐位一致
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
- **端上接入**：`NnPlayer.HU_MODEL_ASSET`；`GameViewModel.createBrain(difficulty, playerCount)` 在
  `playerCount <= 2` 选单挑权重，3 人桌选 `ppo_v6_3max`，4~9 人桌选 `ppo_v6`（见 4.2.3）；
  `HuFixtureDump` 生成 8×100 手逐种子净筹码，
  `NnPolicyGameTest.huPlayerReproducesTrainingPipeline` 断言端上与训练管线逐种子完全一致。
- **复现**（仓库根目录，先设置 `JAVA_HOME` 与 `CP`）：

```bash
$JAVA_HOME/bin/java -cp "tools/nn/build:$CP" nn.BcCollector 128 800 16 /tmp/hu_bc.dat 2 987654321
.venv/bin/python tools/nn/train_sft.py /tmp/hu_bc.dat /tmp/ppo_v5_hu.mlp 15 0.0003 \
  app/src/main/assets/nn/ppo_v5.mlp 8192
$JAVA_HOME/bin/java -cp "tools/nn/build:$CP" nn.HuRunner app/src/main/assets/nn/ppo_v5_hu.mlp HARD 64 200 16 2000 5000000000
$JAVA_HOME/bin/java -cp "tools/nn/build:$CP" nn.HuRunner app/src/main/assets/nn/ppo_v5_hu.mlp GTO 64 200 16 2000 5000000000
# 6 人桌淘汰到 2 人（tableSize 第 9 参）：对比 ppo_v5 / ppo_v5_hu
$JAVA_HOME/bin/java -cp "tools/nn/build:$CP" nn.HuRunner app/src/main/assets/nn/ppo_v5_hu.mlp \
  nn:app/src/main/assets/nn/ppo_v5.mlp 64 200 16 2000 5000000000 nodump 6
$JAVA_HOME/bin/java -cp "tools/nn/build:$CP" nn.HuFixtureDump app/src/main/assets/nn/ppo_v5_hu.mlp 8 100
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
- **端上路由**：只按开局总座位数 `config.playerCount` 静态选择（2→ppo_v5_hu，3→ppo_v6_3max，4~9→ppo_v6），
  不按存活人数中途切换；`ElimRunner` 已覆盖固定总座位编码下的自然淘汰缩桌，不改变存档格式。
  `NnPolicyGameTest.generalModelReproducesTrainingPipeline` / `smallTableModelReproducesTrainingPipeline`
  用 `MultiFixtureDump` 的 4 种子×50 手定盘值守护满员与死座缩桌端上等价性。
- **复现**（仓库根目录，先设置 `JAVA_HOME` 与 `CP`；训练种子/盐按实际路径替换）：

```bash
# 通用权重：从 ppo_v5 低学习率多桌 PPO（每轮 rollout + train_ppo，共 50 轮选 iter10）
$JAVA_HOME/bin/java -cp "tools/nn/build:$CP" nn.MultiRlRollout <current.mlp> 64 60 16 1.0 <salt> \
  /tmp/traj.dat app/src/main/assets/nn/ppo_v5.mlp 0.6 0.2 0.0 0.5 3,4,5,6,7,8,9
.venv/bin/python tools/nn/train_ppo.py <current.mlp> /tmp/traj.dat <next.mlp> 0.000005 0.001 /tmp/critic.pt
# 3 人桌专项：BC 采集 + 回放蒸馏 + train_mix 1 epoch
$JAVA_HOME/bin/java -cp "tools/nn/build:$CP" nn.MultiBcCollector /tmp/bc_t3.dat 256 200 12 0.0 3 20261216
$JAVA_HOME/bin/java -cp "tools/nn/build:$CP" nn.MultiRlRollout /tmp/iter_010.mlp 256 100 12 0.0 15100000000 \
  /tmp/distill_46.dat /tmp/iter_010.mlp 0.6 0.2 0.0 0.5 4,5,6,7,8,9
$JAVA_HOME/bin/java -cp "tools/nn/build:$CP" nn.MultiRlRollout /tmp/iter_010.mlp 128 100 12 0.0 15200000000 \
  /tmp/distill_t3late.dat /tmp/iter_010.mlp 0.6 0.2 0.0 1.0 3
.venv/bin/python tools/nn/train_mix.py /tmp/iter_010.mlp /tmp/iter_010.mlp \
  /tmp/distill_46.dat,/tmp/distill_t3late.dat /tmp/bc_t3.dat /tmp/ppo_v6_3max 1 0.00001 4096 0.5 1.0
# 评估路由组合（3 人桌用 ppo_v6_3max，其余用 ppo_v6）
$JAVA_HOME/bin/java -cp "tools/nn/build:$CP" nn.MultiRunner app/src/main/assets/nn/ppo_v6.mlp HARD 64 200 16 2000 8000000000 6 2
$JAVA_HOME/bin/java -cp "tools/nn/build:$CP" nn.MultiRunner app/src/main/assets/nn/ppo_v6_3max.mlp HARD 64 200 16 2000 8000000000 3 3
$JAVA_HOME/bin/java -cp "tools/nn/build:$CP" nn.ElimRunner app/src/main/assets/nn/ppo_v6.mlp HARD 64 300 16 2000 9000000000 6
$JAVA_HOME/bin/java -cp "tools/nn/build:$CP" nn.MultiFixtureDump app/src/main/assets/nn/ppo_v6.mlp 4 50 6 2 0 2000
```

### 4.3 时光机

- 开关：`time_machine_enabled`，默认关闭。
- 每手牌堆：`Random(gameSeed + handNumber * 1_000_003L)`。
- 快照保存完整 engine JSON（含 deck/deckIndex），回退后发牌保持一致。
- 快照只存在内存里，进程重启后从恢复时刻重新记录。
- 回退会截断旧时间线、日志、发言、手牌历史。
- 回退前必须 `cancelAndJoin` 机器人决策协程，避免并发读写。

### 4.4 LLM 垃圾话

- 只有 `llm_trash_talk` 开启且配置了 baseUrl/model 才可用。
- 请求参数：`temperature=0.9`、`max_tokens=1000`。思考参数按模式添加：`自动` 按 baseUrl/model 识别 DeepSeek/智谱/Moonshot 用 `thinking.type`，通义/DashScope 用 `enable_thinking`，OpenAI o 系列用 `reasoning_effort`；也可手动指定模式或 `不发送`。
- 提示词不允许猜未摊牌底牌，不允许“锅/背锅/甩锅”，不允许歧视性言论。
- 上下文以单个按时间排序的事件时间线组织：玩家动作、发牌/摊牌、结算和牌桌发言穿插出现，不再按“玩家状态 / 历史 / 发言”分块；发言统一写成「头像 名字说：内容」，旧存档会自动补「说」。
- 提示词时间线最多带最近 30 条吐槽和 90 条动作/牌局事件，按发生时间穿插；界面吐槽列表保留全部，不截断。
- 会过滤未摊牌的底牌日志；机器人自己的底牌同时出现在快照和时间线里（插在本手开始那条之后），用「你的底牌」标注；其他人的底牌只在摊牌后可见。
- 针对当前最新局面自由发挥，可嘲讽、骂人、发泄、挑衅、得意等，不限制只提一个玩家；提示词里**不标注真人/机器人身份**：玩家动作快照和对象列表只写名字。接话茬优先级最高：有时间线发言时优先接最后一句发言的话茬（回应或反驳说话的人），不要照抄、不要无视它；也可以结合最新局面展开，要简短犀利有节目效果。
- 连续点击多个机器人会排队处理：上一个请求完成并把发言写入时间线后，才用最新上下文开始下一个；最多排队 3 个。
- 返回内容会去掉引号/“垃圾话：”前缀，不截断长度。
- **不要把 API Key 写进代码、日志、提交或 AGENTS.md。**

### 4.5 国际化（中英）

新增语言、翻译规范、日志标记和回归清单见 [`i18n.md`](i18n.md)。

- 所有面向用户的文案走 `res/values/strings.xml`（英文，默认兜底）与 `res/values-zh/strings.xml`（中文）；不要在 Kotlin 里再写死中文/英文字面量。
- Compose 里用 `stringResource(R.string.xxx)`；引擎、ViewModel、联机、LLM 等非 Compose 代码用 `i18n/tr(R.string.xxx, args...)`。
- `tr` 通过 `TextStore` 取当前 `Resources`：`MainActivity.attachBaseContext` 先用 `AppLocale.wrap` 包一层 locale，再 `TextStore.install`。
- 纯 JVM 单测没有 Android `Resources`，走 `i18n/FallbackTexts.kt`（由 `values-zh/strings.xml` 生成，测试会检查每个 `R.string` 都有非空兜底）。改中文资源后重新生成：
  `python3 tools/gen_fallback_texts.py`
- 语言偏好键 `app_language`：`system`（默认，跟随系统）/ `en` / `zh`；高级设置里切换后 `Activity.recreate()` 立即生效。
- 枚举文案存 `@StringRes`（`Street`、`Difficulty`、`PlayerStyle`、`ThinkingMode`），不要在枚举里存翻译后的字符串。
- 引擎日志会写进存档，切换语言后旧日志保持原语言，属预期行为；机器人名字在开局时写入存档，也不随语言切换。
- 日志高亮、底牌过滤、垃圾话时间线插入点依赖本地化标记（`log_marker_*`、`talk_hand_start_marker`），改这些文案时要保持标记仍能匹配对应日志格式。

---

## 5. 真机测试（重点）

### 5.0 模拟器测试（没有真机时）

只有需要模拟器时按本机 SDK 安装；需要硬件虚拟化（Linux 上 `/dev/kvm` 应对当前用户可读写）。下面的 `AVD_NAME` 换成实际 AVD 名称。

首次安装模拟器与镜像：

```bash
SDK=$ANDROID_HOME
yes | $SDK/cmdline-tools/latest/bin/sdkmanager --sdk_root=$SDK \
  "emulator" "system-images;android-35;google_apis;x86_64" "platform-tools"
echo no | $SDK/cmdline-tools/latest/bin/avdmanager create avd \
  -n "$AVD_NAME" -k "system-images;android-35;google_apis;x86_64" --device pixel_7
$SDK/emulator/emulator -list-avds
```

启动（二选一）：

```bash
SDK=$ANDROID_HOME

# headless：后台跑，无窗口，适合纯 adb 自动化
$SDK/emulator/emulator -avd "$AVD_NAME" -no-snapshot -no-audio \
  -no-window -gpu swiftshader_indirect -partition-size 2048 > /tmp/emu.log 2>&1 &

# 带窗口：去掉 -no-window，并指定当前桌面 DISPLAY
DISPLAY=$DISPLAY $SDK/emulator/emulator -avd "$AVD_NAME" -no-snapshot -no-audio \
  -gpu swiftshader_indirect -partition-size 2048 > /tmp/emu-window.log 2>&1 &
```

启动后等设备就绪，设备号按 adb 实际列出为准（通常是 `emulator-5554`）：

```bash
ADB=$ANDROID_HOME/platform-tools/adb
$ADB -s emulator-5554 wait-for-device
# 轮询直到 sys.boot_completed = 1（通常需要 20~60 秒）
$ADB -s emulator-5554 getprop sys.boot_completed
```

之后 5.1~5.8 的 adb 命令按实际情况加 `-s <设备号>`，流程原样复用。`wm size/density` 以模拟器实际返回为准，不要照抄示例坐标。

注意：

- 模拟器是干净环境，没有真机上的 LLM 配置和存档；垃圾话测试要重新配置 baseUrl / Key / model。
- `run-as` 只对可调试包有效：release 包会报 `package not debuggable`，需要读 `shared_prefs` 时先装 debug APK；模拟器上不要为了读配置去清数据。
- 停止模拟器用 `$ADB -s <设备号> emu kill`，不要直接 `kill -9` qemu 进程。
- 某些 Linux 桌面环境下 `xwininfo -root -tree | grep 'Android Emulator'` 能确认窗口存在，但抓 X11 root 可能得到黑屏；看画面直接看桌面，或用 `adb exec-out screencap -p` 截模拟器内容。

### 5.1 连接检查

```bash
adb devices -l
adb shell getprop ro.product.model
adb shell wm size
adb shell wm density
```

没有设备时：

```bash
adb kill-server
adb start-server
adb devices -l
```

仍无设备：检查 USB 线、开发者选项、USB 调试授权；如果真机不在手边，直接按 5.0 启动模拟器。

### 5.2 安装、覆盖、启动

```bash
# Debug
adb install -r -g app/build/outputs/apk/debug/app-debug.apk

# Release（已签名）
adb install -r -g app/build/outputs/apk/release/TexasHoldem-2.0.apk
```

规则：

- `-r` 覆盖安装并**保留数据**；`-g` 授予运行时权限。
- **不要**随意 `adb uninstall` 或 `pm clear`，会清掉牌局、LLM 配置和昵称。
- 如果签名不一致，安装会失败；必须使用同一个 debug keystore，而不是卸载重装。
- 安装后：

```bash
adb shell am force-stop com.hfq.holdem
adb shell am start -n com.hfq.holdem/.MainActivity
```

### 5.3 安全地读屏与点击

不要凭旧截图硬编码坐标。每次先 dump 当前界面：

```bash
adb shell uiautomator dump /sdcard/ui.xml >/dev/null
adb pull /sdcard/ui.xml /tmp/ui.xml >/dev/null
```

用 Python 按文本找可点击区域中心：

```bash
python3 - <<'PY'
import re
s = open('/tmp/ui.xml').read()
want = '开始下一手'   # 改成目标文本
for t, x1, y1, x2, y2 in re.findall(
    r'text="([^"]*)"[^>]*bounds="\[(\d+),(\d+)\]\[(\d+),(\d+)\]"', s
):
    if want in t:
        print((int(x1) + int(x2)) // 2, (int(y1) + int(y2)) // 2, t)
PY
```

然后：

```bash
adb shell input tap <x> <y>
```

注意：

- `input tap` 用的是**屏幕像素**，不是 dp。
- 优先点 `clickable="true"` 节点的中心；Compose 有时会把语义合并到父节点。
- 点击后等待：普通动画 0.6~1.2s；机器人思考有 420~940ms 人工延迟，HARD 决策再留 2~5s。
- 不要连续盲点；每一步之后重新 dump 确认状态。之前就因为坐标错误点到了别处。
- 中文不要用 `adb shell input text`（不可靠）；测试输入用英文/数字，或手动输入。

截图：

```bash
adb exec-out screencap -p > /tmp/screen.png
```

需要滚动时：

```bash
adb shell input swipe 540 1800 540 1000 300
```

### 5.4 真机必测清单

每次改动后至少跑一遍：

**大厅**

- 昵称、emoji 头像选择、2~9 人桌、起始筹码、盲注、三档难度；大厅桌设置退出重进后仍在。
- 高级设置：显示胜率、时光机器、垃圾话、开启思考、LLM 配置；退出重进后配置仍在。
- 开始牌局。

**牌桌基础**

- 自己的座位、左右镜像头像、Dealer 徽章、手牌、公共牌。
- 点击自己的头像打开「我的风格画像」：显示风格标签、样本手数、VPIP、PFR、面对下注弃牌率、激进度；行动后数值更新；不足 8 手时提示样本不足。风格判定按桌人数校准，2/6/9 人桌对同一 VPIP 的结论应不同。
- 顶部信息显示手数、人数、盲注和当前机器人难度（轻松/标准/高手）。
- 分别用 4/6/8 人桌检查座位、公共牌间距、顶部座位与左上角吐槽框不重叠。
- 加注滑杆：手柄两侧无黑色空隙；最小/½池/满池/全下。
- 轮到自己时显示胜率，颜色正确。
- 日志面板：收起时显示「📜 日志 第 N 手」+ 箭头；展开后包含整局动作、发牌信息、玩家头像，可滚动到最新。
- 底部动作日志：非自己行动时显示最近 4 行并垂直居中；有「筹码不足」提示时 3 行 + 提示。
- 左上角吐槽：收起时只显示「💬 吐槽 N 条 + 箭头」，不重复内容；展开显示列表；箭头是图标；列表保留整局全部吐槽，不截断。
- 点击 bot 头像：生成吐槽，头像旁气泡 5 秒后消失；快速连续点击两个 bot，两条吐槽依次出现，第二条能接上前一条。
- 发言弹窗：圆形叉号关闭；输入框和发送按钮同高；发送后列表增加。
- 右侧/顶部/底部玩家气泡位置正确；出局玩家头像不居中。

**牌局流程**

- 每手结束只显示「开始下一手」，不自动开始。
- 输光筹码且桌上仍有至少两个机器人：底部显示「返回大厅 / 继续观战 / 再借初始筹码」，不弹模态框；点「继续观战」后机器人继续打一手，每手结束再次出现三个选项。
- 观战时能看到所有未弃牌玩家的底牌，弃牌时手牌飞向桌心并消失，不在座位上残留；每位在局玩家手牌正下方显示底池份额，所有显示的百分比相加必须正好 100%，弃牌/出局玩家不显示。
- 只剩一个机器人时无法观战：底部显示「返回大厅 / 再借初始筹码」。
- 借钱次数不限，借钱后真人重新入局。
- 主动「离桌」：确认后回大厅，`saved_game_v1` 被清除。
- 赢下所有 bot，或破产且只剩一个 bot：结束文案正确。
- 牌局结束（胜利或破产）后，机器人头像仍可点击吐槽，真人仍可点「发言」。

**存档/恢复**

- 在牌局中按 HOME，然后杀进程，重开必须恢复同一手、同一街道、筹码、日志、发言、时光机开关。
- 观战中途杀进程重开，仍保持观战状态且机器人能继续行动。
- 恢复后机器人能继续行动，不卡死。

**时光机**

- 高级设置开启后，右下角出现入口。
- 回退到之前轮到自己行动的时刻；手牌、公共牌、底池、筹码一致。
- 回退后继续打，后续发牌与回退前一致（可对照日志/牌面）。
- 摊牌后/破产后也能回退。
- 回退后旧时间线之后的记录消失。

### 5.5 存档/恢复测试命令

```bash
adb shell input keyevent HOME
sleep 2
adb shell am kill com.hfq.holdem
sleep 1
adb shell am start -n com.hfq.holdem/.MainActivity
```

检查存档：

```bash
adb shell run-as com.hfq.holdem cat shared_prefs/holdem_lobby.xml
```

可以看：

- `saved_game_v1` 是否存在
- `handNumber` / `street` / `phase` / `toAct`
- `opponentStats` 是否有统计
- `llm_*` / `show_win_rate` / `time_machine_enabled`

如果 `run-as` 不可用，安装 debug APK 再查。

离桌清档验证：

```bash
adb shell run-as com.hfq.holdem cat shared_prefs/holdem_lobby.xml | grep saved_game_v1
# 应该没有输出
```

### 5.6 日志与崩溃

```bash
adb logcat -d -t 300 | grep -E "FATAL EXCEPTION|AndroidRuntime|ANR"
```

机器人决策在 `Dispatchers.Default`，如果 HARD 明显卡顿，检查是否在主线程做了模拟。

### 5.7 LLM 垃圾话测试

前置：大厅「高级设置」配置 baseUrl / API Key / model，并开启垃圾话。

步骤：

1. 轮到自己行动，或本手刚结束。
2. 点击 bot 头像。
3. 等待请求返回：头像旁出现气泡，5 秒后消失；吐槽列表数量 +1。
4. 展开吐槽列表，确认内容存在。
5. 检查上下文使用按时间排序的单一事件时间线，聊天和玩家动作穿插出现；提示词里不出现「真人/机器人」身份字样，但吐槽会接时间线里最后一句发言的话茬（回应或反驳），而不是自顾自说别的；不包含玩家风格标签和未摊牌底牌（可在 debug 构建里临时打印 prompt，或从吐槽内容观察；不要把 Key 写进日志）。
6. 未配置 LLM 时点击头像，应显示“请先配置 LLM 服务”之类的提示，不应崩溃。

注意：LLM 只影响吐槽，不应影响出牌决策。

### 5.8 AI 行为回归

不要用一两手牌判断 AI 强弱。仓库已带自博弈基准 `HardStrategyBenchmarkTest`：

- 日常 `testDebugUnitTest` 只跑 2 组种子 × 8 手的冒烟用例；完整回归默认 `Assume` 跳过。
- 完整基准：6 人桌，3 个新 AI 对 3 个旧 AI，100BB（2000 筹码），盲注 10/20，左右座位按种子轮换，破产补码但净输赢扣除补码，统计每座位 bb/100 + 95% 置信区间。
- 并行方式：按 (变体 × 种子) 用 `availableProcessors` 线程并行，每场自建引擎/牌堆/随机种子，互不共享；结果可复现。
- 运行完整基准：

```bash
HOLDEM_BENCH=1 BENCH_SEEDS=500 BENCH_HANDS=300 \
  $GRADLE -p . testDebugUnitTest \
  --tests "com.hfq.holdem.HardStrategyBenchmarkTest" --rerun-tasks --console=plain
```

- 可用 `BENCH_THREADS` 控制线程数。基准会对比「默认高手 vs 加本轮策略前的高手」和「默认高手 vs 标准 AI」，`diff` 应显著为正；2026-12-17 标准档升级为旧高手配置后，all-vs-normal 实为「全特征 vs 旧掩码 31」，量级 ≈ +110（与 all-vs-previous-hard 同源），历史 +278.9 ± 28.9 是对旧标准档的记录。记录结果到 4.2，避免把已经证明会变弱的策略重新加回来。
- 只跑冒烟：`--tests "com.hfq.holdem.HardStrategyBenchmarkTest.selfPlayHarnessFinishesHands"`（不要设 `HOLDEM_BENCH`）。

当前基线（2026-12，默认高手相对加街道/多路/SPR 策略前的高手）：**+112.7 ± 26.6 bb/100（t=8.29）**，对标准 AI **+278.9 ± 28.9（t=18.93）**。

历史参考（2026-11，仅作参考，改动后应重跑）：

| 难度 | 新 AI bb/100 | 旧 AI bb/100 | 差值 | t |
|---|---:|---:|---:|---:|
| 轻松 | -81.4 | +81.4 | -81.4 ± 160.9 | -0.99 |
| 标准 | +144.1 | -144.1 | +144.1 ± 148.1 | 1.91 |
| 高手 | +291.8 | -291.8 | +291.8 ± 129.0 | 4.43 |

三档互打：

- 标准 vs 轻松：+167.1 ± 84.6（t=3.87）
- 高手 vs 标准：+109.3 ± 70.2（t=3.05）；换一组种子为 +59.3 ± 63.3（t=1.84）

设计目标：轻松不吊打旧版、标准略强、高手明显更强；**不要为了“三档都赢旧版”把梯度抹平**。

---

## 6. Git 约定

- 提交信息用中文，一句话说明改动。
- 提交前：

```bash
git status --short
JAVA_HOME=$JAVA_HOME ANDROID_HOME=$ANDROID_HOME \
  $GRADLE -p . testDebugUnitTest --console=plain
```

- 不要提交：`local.properties`、`build/`、`.gradle/`、`.kotlin/`、`.idea/`、APK、API Key。
- 如果命令在后台跑（构建/同步），等完成后再 commit，避免把中间状态提交进去。

---

## 7. 故障排查

| 现象 | 排查 |
|---|---|
| `adb: no devices` | `adb kill-server && adb start-server`，重插 USB，确认授权；没真机就按 5.0 启动模拟器 |
| 安装报签名冲突 | 用同一个 debug keystore；不要直接卸载（会清数据），先确认是否需要保留 |
| `uiautomator dump` 空/旧 | 等动画结束，重试；确认 app 在前台 |
| 点击没反应 | 获取 `clickable=true` 节点中心；确认不是点在文字边缘或状态栏 |
| Compose 弹窗点不到 | 点击弹窗外/返回键关闭；检查是否被透明层拦截 |
| Gradle 构建“成功”但 APK 没变 | 检查是否用了 `| tail` 吞掉失败；看 `BUILD SUCCESSFUL` 和 MD5 |
| 恢复后机器人不动 | 检查 `toAct`、`phase`、`drive()`；看 `logcat` |
| LLM 报错 | 检查 baseUrl 是否含 `/v1`、Key、模型名；UI 会显示友好错误 |
| 模拟器窗口看不到 | 某些桌面环境下用 `xwininfo -root -tree \| grep 'Android Emulator'` 确认；`x11grab` 抓 root 是黑屏属正常，用 `adb exec-out screencap -p` |
| `run-as: package not debuggable` | 当前装的是 release 包；先装 debug APK 再读 `shared_prefs` |

---

## 8. 完成定义（DoD）

一次改动完成，至少满足：

- [ ] `testDebugUnitTest` 全绿（当前 170 个，完整自博弈回归默认跳过）
- [ ] Release 构建成功，v2 签名验证通过
- [ ] 真机覆盖安装成功，旧存档能恢复
- [ ] 大厅 → 开始 → 至少打 1 手 → 开始下一手 → 发言/吐槽 → 日志
- [ ] 杀进程重开，牌局恢复
- [ ] 离桌回大厅，存档清除
- [ ] `logcat` 无 FATAL / ANR
- [ ] Git 提交，工作区干净
