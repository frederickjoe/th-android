# 代码地图与关键实现约定

## 代码地图

| 文件 | 职责 |
|---|---|
| `engine/GameEngine.kt` | 牌局状态机、下注轮、发牌、摊牌、`toJson/restoreFrom` |
| `engine/BotBrain.kt` | AI 决策、翻前范围、翻后 EV、对手建模接入 |
| `engine/HandAnalyzer.kt` | 高手难度读牌：牌面纹理、成牌相对强度、听牌/补张、阻断牌 |
| `engine/MonteCarlo.kt` | 范围化胜率模拟 |
| `engine/PreflopRanges.kt` | 169 手牌类百分位、位置开池/跟注阈值 |
| `engine/OpponentModel.kt` | VPIP/PFR/弃牌率/激进度统计、按桌人数校准的风格标签 |
| `engine/HandEvaluator.kt` | 牌型比较与描述 |
| `GameViewModel.kt` | 游戏驱动、按座位难度分派 brain、LLM 上下文、气泡、日志、时光机、自动存档 |
| `GameStateStore.kt` | `saved_game_v1` 存档读写 |
| `career/CareerStats.kt` | 生涯战绩、成就与解锁条件纯逻辑（`CareerProgress.apply`）、JSON 编解码 |
| `career/CareerStore.kt` | `career_stats_v1` 读写（跨牌局累计） |
| `ui/CareerDialog.kt` | 大厅战绩与成就弹窗 |
| `ui/AchievementUnlockOverlay.kt` | 牌桌内成就解锁提示与彩带庆祝 |
| `TimeMachinePoint.kt` | 内存中的时光机快照结构 |
| `ui/TableScreen.kt` | 牌桌、座位、气泡、日志、吐槽、时光机、发言弹窗 |
| `ui/DifficultyBadge.kt` | 机器人难度纯图形徽章（1/2/3 圆点 + 分档配色，无文字），牌桌头像与大厅选择器共用 |
| `ui/ChipTable.kt` | 筹码实体层：座位筹码堆、下注取钱找零、底池散落、结算逐枚飞向赢家 |
| `ui/LobbyScreen.kt` | 大厅、昵称/头像、高级设置 |
| `ui/LlmSettingsDialog.kt` | 显示胜率/时光机/垃圾话/LLM 配置 |
| `ui/MultiplayerScreens.kt` | 联机创建/加入房间、等待室 |
| `engine/ChipDenominations.kt` | 面额拆分；初始筹码堆按面额分散分配（`spread`） |
| `engine/ChipAllocator.kt` | 底池筹码分配与从筹码堆取钱（纯函数，单测覆盖） |
| `llm/LlmService.kt` | OpenAI 兼容请求；按思考模式添加 `thinking.type` / `enable_thinking` / `reasoning_effort` |
| `net/` | WiFi Direct 联机：协议、房主服务器、客人客户端、快照脱敏、座位旋转 |

## 存档与 SharedPreferences

`holdem_lobby` 偏好键：

- `saved_game_v1`：整局 JSON
- `nickname`、`avatar`
- `room_player_count`、`room_starting_chips`、`room_big_blind`、`room_difficulty`：大厅桌设置，点「开始牌局」时落盘，重进大厅恢复（牌局内以 `saved_game_v1` 为准）
- `room_difficulty_custom`、`room_bot_difficulties`：大厅自定义逐机器人难度开关与逗号分隔难度名列表（座位 1..N-1）
- `llm_base_url`、`llm_api_key`、`llm_model`、`llm_thinking_enabled`、`llm_thinking_mode`、`llm_trash_talk`
- `show_win_rate`、`time_machine_enabled`
- `app_language`：界面语言（`system` / `en` / `zh`）
- `career_stats_v1`：生涯战绩与已解锁成就 JSON（独立于整局存档，离桌不清）

存档 `saved_game_v1` 里新增字段必须提供默认值，保证旧存档可读。

## 混合机器人难度

- `RoomConfig.botDifficulties`（座位 1..N-1 依次对应）为空表示全部沿用 `difficulty`（旧存档/联机默认）；
  `botDifficultyAt(seat)` 取单座难度，`hasMixedBotDifficulties()` 判断是否出现多档混桌，牌桌顶栏混桌显示「自定义」。
- 大厅「机器人难度」有 轻松/标准/高手/自定义 四档；自定义时逐个机器人选择，选项按钮用与牌桌一致的图形徽章 + 难度名。
- `PlayerState.difficulty`（`null` = 真人或联机远程真人）随引擎快照/时光机序列化；旧快照缺字段时非真人座位回退到 `RoomConfig`。
- `GameViewModel` 为本局实际出现的每个难度各建一个 `PlayerBrain`（同难度共享实例，保留单难度行为），
  所有 brain 都喂同一份 `onHandStarted`/`observeAction` 动作流，存档与时光机共用一份 `opponentStats`。
- 牌桌每个机器人头像右下角叠加 `DifficultyBadge`：轻松绿 1 点、标准蓝 2 点、高手橙红 3 点，纯图形无文字；
  真人座位与联机远程真人不显示徽章。
- `PlayerState.checkedThisStreet`（过牌置 true、再行动/换街清零）随引擎快照/时光机序列化，供 `ppo_v10` 的 656 维 execute-only check-raise 门控使用。

## 时光机

- 开关：`time_machine_enabled`，默认关闭。
- 每手牌堆：`Random(gameSeed + handNumber * 1_000_003L)`。
- 快照保存完整 engine JSON（含 deck/deckIndex），回退后发牌保持一致。
- 快照只存在内存里，进程重启后从恢复时刻重新记录。
- 回退会截断旧时间线、日志、发言、手牌历史。
- 回退前必须 `cancelAndJoin` 机器人决策协程，避免并发读写。

## 生涯战绩与成就

- 只统计单机模式里真人实际参与发牌的手牌；观战手和联机对局不计入，弃牌/输牌会中断当前连胜。
- 每手结束在 `GameViewModel.recordHandIfNeeded` 里收集 `HandOutcome` 并调用纯函数 `CareerProgress.apply`；
  以 `(gameSeed, handNumber)` 去重，避免重复计数或重复解锁。
- 时光机视为作弊：一旦使用回退，本局 `careerDisabled` 置 true（随 `saved_game_v1` 持久化，查杀进程恢复后仍生效），
  本局后续手牌不再计入战绩/解锁成就；牌桌顶栏标题旁显示一个 ⚠ 小图标，点击弹出说明，直到主动离桌或新开一局才恢复。
  使用前的 `TimeMachineDialog` 也会明确警告。
- 30 枚成就定义在 `Achievement` 枚举，分成累计里程碑、牌型/底牌技巧与特殊局面：
  - 基础累计：5 胜、10 次摊牌胜、10 次偷池、3/5 连胜、100 手；
  - 更高里程碑：50 胜、25 次摊牌胜、30 次偷池、10 连胜、300 手、单局 50 手；
  - 底池与全下：单手净赢 ≥ 40BB / ≥ 100BB、全下摊牌获胜、全下后对手全弃（梭哈威慑）、≤5BB 起始筹码获胜（背水一战）；
  - 特殊打法：累计 3 次空城计（两张点数 ≤ 10 的非对子底牌偷池）、连续 3 手偷池、累计 5 次摊牌三条及以上、以顺子/同花/葫芦/四条/同花顺/皇家同花顺摊牌获胜；
  - 底牌与多路：口袋对子摊牌获胜、同花底牌摊牌获胜、双 A 底牌获胜、摊牌同时击败 ≥ 3 名对手。
- 基础/累计型成就都带阈值，单次事件最多只顺带解锁少数专属成就；新增累计计数 `bluffWins` / `strongHandWins` / `foldStreak`
  在 `CareerStats` 与 `career_stats_v1` JSON 中带默认值，旧数据可读；`HandOutcome` 额外记录起始筹码与摊牌对手数。
- 成就按数量解锁称号（初来乍到 → 牌桌新秀 → 牌桌常客 → 牌桌高手 → 牌桌传奇 → 一代赌神），
  30 枚成就下档位约为 1 / 6 / 12 / 21 / 30 枚。
- 牌桌内多枚成就同手解锁时由 `GameViewModel` 队列逐条展示（每条约 4.2 秒），
  `AchievementUnlockOverlay` 显示卡片与彩带且不拦截触摸；大厅顶部入口打开 `CareerDialog` 查看战绩墙。

## 3D 渲染管线

- `Table3DRenderer.kt`：GLES 3.0 双 pass（2048 方向光阴影 pass + 主 pass）；
  主 pass 使用 GGX PBR（漫反射 + 高光）、Fresnel 环境镜面反射、程序化摄影棚环境光、半球环境漫反射与布料 sheen；
  阴影区保留部分主光并抬高环境/补光比例，整体保持柔和中间调而非强反差；
  阴影采用 16 点 Vogel 圆盘 PCF 加每像素旋转，配合小深度偏置与 4mm 顶点法线偏移，让单层底池筹码也能投出清晰软阴影；另在桌面叠加紧凑的接触阴影贴片（筹码/扑克牌底部环境遮蔽），仅比物体略大一点，避免悬浮感与大黑圈；片元着色器用屏幕空间导数给绒面、皮革、木纹和纸牌做凹凸法线扰动（无需额外法线贴图），牌背花纹额外衰减凹凸并启用牌面 mipmap 抑制细纹闪烁；凹凸扰动按屏幕贴图密度（texel/pixel）自动淡出，设备支持时开启 8x 各向异性过滤，绒面/皮革颗粒改为低对比柔化纹理减少斜视锯齿；
  最终 ACES 拟合色调映射 + sRGB 输出；背景 shader 增加台灯暖光晕、绿色环境反射、暗角与抖动。
- `Table3DMeshes.kt`：护栏剖面 19 点圆润马鞍皮造型、192 段圆周；筹码 64 段圆柱与倒角；扑克牌 8 段圆角。
- `Table3DTextures.kt`：全程序化贴图；牌面图集 `224×314/格`（1792×2198）带纸浆纤维与压印油墨；
  筹码图集 1024（厚度 0.032、哑光黏土、低对比微粒与柔和色斑、中央嵌片几何下凹约 0.0048、靠近外沿的 8 块嵌片与定向压模高光、压印面额、侧面嵌块；每枚筹码实例有轻微明暗色差；关闭筹码凹凸扰动避免噪点闪烁）；
  绒面 1024×1638（2.6 万根纤维、边缘压暗、压印金线）；皮革护栏/木质桌身 2048×512（荔枝纹、横向木纹；去掉会像虚线伪影的黄色缝线与黄铜嵌线；木壁顶部与护栏底边 -0.17 精确对齐，消除共面接缝闪烁）。
