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

## 存档与 SharedPreferences

`holdem_lobby` 偏好键：

- `saved_game_v1`：整局 JSON
- `nickname`、`avatar`
- `room_player_count`、`room_starting_chips`、`room_big_blind`、`room_difficulty`：大厅桌设置，点「开始牌局」时落盘，重进大厅恢复（牌局内以 `saved_game_v1` 为准）
- `llm_base_url`、`llm_api_key`、`llm_model`、`llm_thinking_enabled`、`llm_thinking_mode`、`llm_trash_talk`
- `show_win_rate`、`time_machine_enabled`
- `app_language`：界面语言（`system` / `en` / `zh`）

存档 `saved_game_v1` 里新增字段必须提供默认值，保证旧存档可读。

## 时光机

- 开关：`time_machine_enabled`，默认关闭。
- 每手牌堆：`Random(gameSeed + handNumber * 1_000_003L)`。
- 快照保存完整 engine JSON（含 deck/deckIndex），回退后发牌保持一致。
- 快照只存在内存里，进程重启后从恢复时刻重新记录。
- 回退会截断旧时间线、日志、发言、手牌历史。
- 回退前必须 `cancelAndJoin` 机器人决策协程，避免并发读写。
