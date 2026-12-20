# LLM 垃圾话规则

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

## OpenCode 网关配置

- 走 **OpenCode Go 订阅**：Base URL 填 `https://opencode.ai/inference/go/openai/v1`
  （模型 ID 如 `deepseek-v4.1-flash`）。应用会对 `opencode.ai` 自动附带稳定的
  `x-opencode-session` 请求头；缺少它 Go 网关会返回 HTTP 400 `MissingSessionID`。
- `https://opencode.ai/inference/openai/v1` 是 **Console 按量计费**端点，使用账户余额
  （不是 Go 订阅）；余额为空返回 HTTP 402；免费模型（`*-free`）另受免费额度限制（HTTP 429）。

### OpenCode 思考开关

- 默认思考是**开启**的（响应里可能带 `reasoning_content` 与 `reasoning_tokens`）。
- 关闭思考：请求体加 `thinking: {"type":"disabled"}`（或 `reasoning_effort: "none"`）。
- 开启思考：`thinking: {"type":"enabled"}`；也可用 `reasoning_effort: "low" | "high" | "max"`
  控制 DeepSeek V4.1 Flash 的思考档位（模型元数据里 `capabilities.reasoning.toggle=true`）。
- 实测 `enable_thinking: false` 被 OpenCode 忽略，关不掉思考。
- App 的「开启思考」开关对 `opencode.ai` + `deepseek*` 模型会自动发 `thinking.type`，关掉后不再产生思考 token。
