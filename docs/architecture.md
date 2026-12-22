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
