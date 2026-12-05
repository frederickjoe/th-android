# 筹码实体升级：精确分摊、增量对账、退款找零

> 背景：网页版 `texas-holdem-web` 已经先做了一轮筹码账目升级，核心改动在
> `app/static/js/app.js` 的 `extractChips` / `reconcilePile` / `takeFromPot`。
> 本文把同样的规则落到 Android 版，供 Kotlin 侧按步骤改造。
>
> 目标不是改变玩法，而是让「桌面上的每一枚筹码」更接近真实筹码：
> 能复用就复用，只有实在凑不出来时才兑换，而且只兑换必要的那几枚。

---

## 0. 一句话结论

三处要改：

1. **下注取筹码**：凑不出精确面额时，不要把所有取出的筹码销毁重造；保留最大可复用子集，只销毁/重铸补齐差额的那几枚，找零也只补差额。
2. **对账**：`pile.sum != player.chips` 时不要 `buildPile` 整堆 `spread`；缺钱就补差额，多钱就精确取掉差额，只有取不出来时才兑换。
3. **退款**：`takeIndices(pot, amount)` 取出的金额必须**恰好等于** `amount`；底池没有精确组合时，把一枚较大筹码在池内拆开，剩余部分留在底池。

最终验收标准：任意一手牌从下注、跟注、弃牌退款、全下到摊牌结算，
每次飞行落定后 `pile.sum == player.chips`；对账函数在账目正常时不做任何事。

---

## 1. 现状与问题

### 1.1 下注兑换会整组重铸

位置：`app/src/main/java/com/hfq/holdem/ui/ChipTable.kt` → `takeChips(...)`

现在的逻辑：

```kotlin
val indices = ChipAllocator.takeIndices(pile.map { it.denom }, amount)
val taken = indices.map { pile[it] }
val takenSum = taken.sumOf { it.denom }
// 从堆里移除 taken
if (takenSum == amount) {
    taken.forEach { it.side = false }
    return taken                 // 精确时复用
}
// 不精确时：
// 1) 把 taken 全部丢掉
// 2) 按 decompose(takenSum - amount) 造找零
// 3) 按 decompose(amount) 全新造飞出去的筹码
```

问题：`taken` 里的原筹码（往往是一枚 100 或 500）被直接丢弃，
飞出去的筹码又是重新生成的。桌面上真实的筹码身份没有延续，
牌堆会「凭空换了一批钱」。

### 1.2 退款不保证精确

位置：`ChipTable.startRefund(...)` + `ChipAllocator.takeIndices(...)`

`takeIndices` 在凑不出精确组合时是「从大到小尽量取够」，
返回的金额可能 **大于** `amount`（也可能在底池不足时小于 `amount`）。
多出来的部分跟着退款飞回玩家，玩家面前的 `pile.sum` 就比
`player.chips` 多，随后 `reconcile` 又整堆重建一次。

### 1.3 对账整堆重建

位置：`ChipTable.reconcile(...)`

```kotlin
if (pile == null || pile.sumOf { it.denom } != player.chips) {
    buildPile(player.seat, player.chips, layout, density)
}
```

`buildPile` 会先清空整堆，再按 `ChipDenominations.spread(...)` 重新分配面额。
哪怕只差 10 块钱，也会把玩家面前几十枚筹码的价值全部重排一遍。
`startHand` 里也有类似的整堆重建（区别是它用 `stackBeforeBets` 处理盲注动画的两种状态）。

### 1.4 已有设计要继续保留

Android 版有一个网页版没有的账本：引擎侧的 `potChipStack`。
不要动它的语义：

- `potChipStack` 是底池筹码的「真实来源」；
- `reconcile` 在底池账目对不上时仍然优先用它 `seedPot`；
- `UncalledBetRefundTest.foldWin_potLedgerKeepsAccumulatedChips` 依赖底池筹码原样保留。

本次升级只改 **座位堆和底池实体如何取用/补差**，不改账本。

---

## 2. 改造设计

### 2.1 在 `ChipAllocator.kt` 增加纯函数规划器

原则：所有「该复用哪几枚、该销毁哪几枚、该补造多少」都放在
`ChipAllocator` 里，`ChipTable` 只负责执行（移动/删除/新建实体）。
这样可以直接用 JVM 单测覆盖全部金钱逻辑，不需要 Compose 环境。

#### 2.1.1 精确子集与最大子集

新增两个 0/1 背包函数：

```kotlin
private const val DP_LIMIT = 100_000

/** 0/1 背包建表：reach[s] 是凑出和 s 的最后一枚筹码下标，prev[s] 是前一个和。 */
private fun buildReach(stack: List<Int>, target: Int): Pair<IntArray, IntArray>? {
    if (target <= 0 || target > DP_LIMIT) return null
    val reach = IntArray(target + 1) { -1 }
    val prev = IntArray(target + 1) { -1 }
    reach[0] = -2
    for (i in stack.indices) {
        val v = stack[i]
        if (v <= 0 || v > target) continue
        for (s in target downTo v) {
            if (reach[s] == -1 && reach[s - v] != -1) {
                reach[s] = i
                prev[s] = s - v
            }
        }
    }
    return reach to prev
}

private fun reconstruct(reach: IntArray, prev: IntArray, sum: Int): List<Int> {
    val out = mutableListOf<Int>()
    var s = sum
    while (s > 0) {
        out += reach[s]
        s = prev[s]
    }
    return out
}

/** 面额和恰好等于 target 的下标集合；无解返回 null。 */
fun exactSubsetIndices(stack: List<Int>, target: Int): List<Int>? {
    if (target <= 0) return emptyList()
    val (reach, prev) = buildReach(stack, target) ?: return null
    return if (reach[target] == -1) null else reconstruct(reach, prev, target)
}

/** 面额和不超过 target 的最大可达子集，返回 (和, 下标集合)。 */
fun bestSubsetIndices(stack: List<Int>, target: Int): Pair<Int, List<Int>> {
    if (target <= 0) return 0 to emptyList()
    val (reach, prev) = buildReach(stack, target) ?: return 0 to emptyList()
    var s = target
    while (s > 0 && reach[s] == -1) s--
    return s to reconstruct(reach, prev, s)
}
```

要点：

- `DP_LIMIT` 是防止极端金额分配巨大 `IntArray`。超过上限时不做 DP，
  `planExchange` 会退化为「拿小筹码凑够 + 找零」的保守路径，金额仍然守恒。
- 重建路径时，对重复面额也是每个下标只用一次（降序更新保证了这一点）。

#### 2.1.2 统一的取筹码计划

```kotlin
/**
 * 从 stack 里取出 amount 的完整计划。
 *
 * 金额守恒（amount <= stack.sum 时）：
 *   stack[reuse].sum + shortfall == amount
 *   stack[destroy].sum - total(change) == shortfall
 *
 * reuse / destroy 下标互不重叠，且都不包含在 change 里。
 */
data class TakePlan(
    /** 直接复用的原筹码下标（下注/退款时飞走；对账减仓时就地销毁） */
    val reuse: List<Int> = emptyList(),
    /** 需要销毁的原筹码下标（兑换掉的多余筹码） */
    val destroy: List<Int> = emptyList(),
    /** 源容器补回的新筹码：面额 -> 枚数（找零） */
    val change: Map<Int, Int> = emptyMap(),
    /** 还差多少金额需要用「新造筹码」补上（飞走或销毁） */
    val shortfall: Int = 0,
)

fun planExchange(stack: List<Int>, amount: Int): TakePlan {
    if (amount <= 0) return TakePlan()

    // 1) 贪心面额精确命中：最理想，原样复用
    val want = ChipDenominations.decompose(amount)
    val used = BooleanArray(stack.size)
    var exact = true
    for ((denom, count) in want) {
        var need = count
        for (i in stack.indices) {
            if (need == 0) break
            if (!used[i] && stack[i] == denom) {
                used[i] = true
                need--
            }
        }
        if (need > 0) {
            exact = false
            break
        }
    }
    if (exact) return TakePlan(reuse = stack.indices.filter { used[it] })

    // 2) 任意组合精确命中（例如 20+20+20 凑 60，
    //    而 decompose(60)=50+10 在手里不存在）
    exactSubsetIndices(stack, amount)?.let { return TakePlan(reuse = it) }

    // 3) 复用最大子集，只兑换不够的差额
    val (bestSum, bestIndices) = bestSubsetIndices(stack, amount)
    val shortfall = amount - bestSum
    val reuseSet = bestIndices.toSet()
    val candidates = stack.indices
        .filter { it !in reuseSet }
        .sortedBy { stack[it] }          // 先拿小筹码，尽量少拆大额
    var extraSum = 0
    val destroy = mutableListOf<Int>()
    for (i in candidates) {
        if (extraSum >= shortfall) break
        destroy += i
        extraSum += stack[i]
    }
    val changeAmount = (extraSum - shortfall).coerceAtLeast(0)
    return TakePlan(
        reuse = bestIndices,
        destroy = destroy,
        change = ChipDenominations.decompose(changeAmount),
        shortfall = shortfall,
    )
}
```

> 注：现有引擎的下注/退款金额都是 5 的倍数（盲注从 `blindBig / 2` 来，
> 加注按 `bigBlind` 取整），所以 `shortfall` / `changeAmount` 也能被
> `ChipDenominations.decompose` 拆尽。若以后允许任意金额，
> 需要像网页版那样补一枚 1 元灰色兜底筹码，否则差额会丢失。

#### 2.1.3 退款与下注共用同一个计划

`planExchange` 对「座位堆 → 下注」「底池 → 退款」都适用：

- **座位堆下注**：`reuse` 飞走，`destroy` 销毁，`change` 回座位堆，`shortfall` 新造成正面筹码飞走。
- **底池退款**：`reuse` 飞回玩家，`destroy` 销毁，`change` 留在底池，`shortfall` 新造成正面筹码飞回玩家。

这样退款金额天然精确，不再需要事后 `reconcile` 修账。

迁移完成后，`ChipAllocator.takeIndices` 可以由 `planExchange` 取代；
如果暂时保留，务必让 `startRefund` 改用 `planExchange` —— 继续调用
`takeIndices` 会重新引入「退款金额不精确」。

摊牌分配 `ChipAllocator.allocateIndices` 保持不变。它可能因为
筹码不可分割让某个赢家多拿或少拿一点，这部分偏差由新的增量对账
补/取差额，不再整堆重建。

### 2.2 改写 `ChipTable.takeChips`

改造后的执行步骤：

```kotlin
private fun takeChips(
    seat: Int,
    pile: MutableList<Chip>,
    amount: Int,
    layout: ChipLayout,
    density: Density,
): List<Chip> {
    if (amount <= 0) return emptyList()
    val plan = ChipAllocator.planExchange(pile.map { it.denom }, amount)
    if (plan.reuse.isEmpty() && plan.shortfall <= 0) return emptyList()

    val anchor = layout.seatAnchors[seat] ?: Offset.Zero

    // 1) 只移除 reuse + destroy，其余筹码原样留在堆里
    val remove = (plan.reuse + plan.destroy).toSet()
    val kept = pile.filterIndexed { i, _ -> i !in remove }
    val reused = plan.reuse.map { pile[it] }
    pile.clear()
    pile += kept

    // 2) 找零只补差额，不重铸整组
    plan.change.forEach { (denom, count) ->
        repeat(count) { pile += newChip(denom, 0f, 0f, side = true, density) }
    }

    // 3) 复用的原实体翻成正视图飞走
    reused.forEach { it.side = false }

    // 4) 只有 shortfall 需要新造筹码
    val flying = reused.toMutableList()
    ChipDenominations.decompose(plan.shortfall).forEach { (denom, count) ->
        repeat(count) {
            val chip = newChip(denom, 0f, 0f, side = false, density)
            val p = scatterAround(chip.id, anchor, 20f * density.density, 8f * density.density)
            chip.x = p.x
            chip.y = p.y
            flying += chip
        }
    }

    layoutPile(seat, layout, density)
    return flying
}
```

和旧版的区别：

| | 旧版 | 新版 |
|---|---|---|
| 精确组合 | 复用 | 复用 |
| 非精确组合 | 丢弃全部 `taken`，按 `amount` 重造 | 复用最大子集，只销毁 `destroy` |
| 找零 | 按 `takenSum - amount` 重造 | 只按 `extraSum - shortfall` 补差 |
| 飞出的筹码 | 全部是新实体 | 大部分是原实体，只有 `shortfall` 是新实体 |

### 2.3 改写 `ChipTable.startRefund`

```kotlin
private fun startRefund(flight: ChipFlight, layout: ChipLayout, density: Density) {
    val amount = flight.amount
    if (amount <= 0) return
    val anchor = layout.seatAnchors[flight.seat] ?: return
    val pile = piles.getOrPut(flight.seat) { mutableListOf() }

    val plan = ChipAllocator.planExchange(pot.map { it.denom }, amount)
    if (plan.reuse.isEmpty() && plan.shortfall <= 0) return

    val remove = (plan.reuse + plan.destroy).toSet()
    val reused = plan.reuse.map { pot[it] }
    val destroyed = plan.destroy.map { pot[it] }
    val left = pot.filterIndexed { i, _ -> i !in remove }
    pot.clear()
    pot += left

    // 找零留在底池：位置贴着被拆掉的那枚，避免视觉上跳走
    val split = destroyed.firstOrNull()
    plan.change.forEach { (denom, count) ->
        repeat(count) {
            val c = newChip(denom, split?.x ?: 0f, split?.y ?: 0f, side = false, density)
            pot += c
        }
    }

    // 复用实体 + shortfall 新造筹码，一起飞回玩家
    val flyingChips = reused.toMutableList()
    ChipDenominations.decompose(plan.shortfall).forEach { (denom, count) ->
        repeat(count) {
            val chip = newChip(denom, split?.x ?: 0f, split?.y ?: 0f, side = false, density)
            flyingChips += chip
        }
    }

    val now = System.nanoTime()
    val stagger = ChipFlightTiming.betStaggerMs(flyingChips.size)
    flyingChips.forEachIndexed { index, chip ->
        chip.side = false
        flying += chip
        val land = scatterAround(chip.id, anchor, 26f * density.density, 11f * density.density)
        val arc = arcHeight(hypot(land.x - chip.x, land.y - chip.y), density) * arcSign(chip.id)
        anims += Flight(
            chip = chip,
            startNanos = now,
            delayNanos = index * stagger * 1_000_000L,
            durationNanos = ChipFlightTiming.BET_FLY_MS * 1_000_000L,
            fromX = chip.x,
            fromY = chip.y,
            toX = land.x,
            toY = land.y,
            arc = arc,
        ) { done ->
            flying.remove(done)
            done.side = true
            pile += done
            layoutPile(flight.seat, layout, density)
            finishFlight()
        }
        pending++
    }
    active = true
}
```

重点：`planExchange` 保证 `reused.sum + shortfall == amount`。
退款飞走的金额严格等于 `flight.amount`，底池剩下的金额也严格
等于 `pot.sum - amount`。

### 2.4 `ChipTable.reconcile` 改为增量对账

```kotlin
fun reconcile(ui: GameUi, layout: ChipLayout, density: Density) {
    if (pending > 0 || winFlying) return
    if (ui.chipFlights.any { it.id > lastFlightId }) return

    minChip = ChipDenominations.minChipFor(ui.config.smallBlind)
    val seats = ui.players.map { it.seat }.toSet()
    piles.keys.retainAll(seats)

    ui.players.forEach { player ->
        val pile = piles[player.seat]
        if (pile == null) {
            buildPile(player.seat, player.chips, layout, density)   // 新座位/刷新才整堆建
        } else {
            reconcilePile(player.seat, player, layout, density)
        }
    }

    // 底池账本对不上时仍以 potChipStack 为准（保持不变）
    val potSum = pot.sumOf { it.denom }
    when {
        ui.pot > 0 && potSum != ui.pot -> {
            val stack = ui.potChipStack.ifEmpty {
                ChipDenominations.decompose(ui.pot).flatMap { (denom, count) ->
                    List(count) { denom }
                }
            }
            seedPot(stack, layout, density)
        }
        ui.pot == 0 && pot.isNotEmpty() -> pot.clear()
    }
    tick++
}

private fun reconcilePile(
    seat: Int,
    player: PlayerUi,
    layout: ChipLayout,
    density: Density,
) {
    val pile = piles[seat] ?: return
    val diff = player.chips - pile.sumOf { it.denom }
    when {
        diff > 0 -> {
            // 缺钱：只补差额，现有筹码一枚不动
            ChipDenominations.decomposeMin(diff, minChip).forEach { (denom, count) ->
                repeat(count) { pile += newChip(denom, 0f, 0f, side = true, density) }
            }
            layoutPile(seat, layout, density)
        }
        diff < 0 -> {
            // 多钱：精确取掉差额；取不出来时才兑换
            val plan = ChipAllocator.planExchange(pile.map { it.denom }, -diff)
            val remove = (plan.reuse + plan.destroy).toSet()
            val kept = pile.filterIndexed { i, _ -> i !in remove }
            pile.clear()
            pile += kept
            plan.change.forEach { (denom, count) ->
                repeat(count) { pile += newChip(denom, 0f, 0f, side = true, density) }
            }
            layoutPile(seat, layout, density)
        }
    }
}
```

注意：

- `diff < 0` 时 `plan.shortfall` 不再需要落地——它表示
  「本来要新造多少筹码才能凑够 `-diff`」。对账减仓时把这部分
  连同 `reuse` 一起视为「已移除」即可，金额仍然守恒：
  `reuse.sum + destroy.sum - change.sum == -diff`。
- `decomposeMin(diff, minChip)` 保持「小盲 10 不出现 5」的现有规则；
  拆不尽时它内部会退回完整 `decompose`。
- `colorUp` **保留**：它是超过 `MAX_PILE_CHIPS`（4 摞 × 10 枚）时的
  主动整理，属于有意的压缩，不属于对账。不要为了「绝不重铸」
  把这个上限去掉，否则小筹码会越摆越宽。

### 2.5 `startHand` 可以顺手改成增量对账（可选）

`startHand` 里目前是：

```kotlin
if (pile == null || (sum != want && sum != player.chips)) {
    buildPile(player.seat, want, layout, density)
}
```

在 `pile != null` 的情况下，可以改成 `reconcilePileTo(seat, want, ...)`
（把上面的 `reconcilePile` 抽出 target 参数），进一步避免跨手重建。
`pile == null`、或者存档恢复时仍然整堆建。
盲注动画的「`sum == chips` 或 `sum == want` 两种都保留」判断不要动，
它防的是同一笔盲注被扣两次。

### 2.6 `seedPot` 暂不强制改

`seedPot` 只在「底池实体缺失/底池账本对不上」时调用，
它是恢复存档、时光机回退、客人端合帧快照的兜底。
保持现状即可；如果以后想进一步减少重铸，也可以按
`planExchange` 的思路给底池做增量补差，但优先级低。

---

## 3. 必须成立的不变量

改造后，任意时刻（`pending == 0 && !winFlying`）应满足：

1. **座位守恒**：每个 `piles[seat].sumOf { it.denom } == player.chips`。
2. **底池守恒**：`pot.sumOf { it.denom } == ui.pot`（有账本时以账本为准）。
3. **飞行守恒**：`flying.sumOf { it.denom }` 等于当前所有未落定飞行的金额之和。
4. **总守恒**：`Σ piles + pot + flying` 在整手牌内只随引擎的输赢变化，不因兑换凭空增减。
5. **退款精确**：`startRefund` 飞走的金额 == `ChipFlight.amount`。
6. **对账幂等**：账目已经正确时，`reconcile` 不新建、不删除任何筹码。
7. **实体优先**：金额允许时，`planExchange.reuse` 尽量大；
   `destroy + change` 只覆盖凑不出精确组合的差额。

---

## 4. 测试计划

### 4.1 `ChipAllocatorTest.kt` 新增（纯 JVM，必须）

| 测试名（建议） | 输入 | 断言 |
|---|---|---|
| `plan exact denomination reuses entities` | stack `[500,100,50,20,5]`, 150 | `reuse` 为 100+50 两枚；`destroy/change` 为空；`shortfall == 0` |
| `plan finds arbitrary exact combination` | stack `[50,20,20,20]`, 60 | `reuse` 为 3×20；其余为空 |
| `plan exchanges only the shortfall` | stack `[100,20,20,20]`, 70 | `reuse` 3×20；`destroy` 1×100；`shortfall == 10`；`change == {50:1,20:2}`；不变式成立 |
| `plan keeps money for random stacks` | 固定 seed 随机 200 组面额与 `amount <= sum` | 每个 case 校验第 3 节的金额守恒不变式 |
| `plan handles zero and empty stack` | 0 / 空堆 | 返回空计划，不抛异常 |
| `plan falls back above dp limit` | `amount > DP_LIMIT` | 不分配巨大数组，仍能返回可用计划（允许退化） |

### 4.2 退款测试

| 测试名（建议） | 输入 | 断言 |
|---|---|---|
| `refund takes exact subset from pot` | pot `[50,20,20]`, 40 | 取走 2×20；池剩 50 |
| `refund splits one chip and keeps change in pot` | pot `[100]`, 60 | 销毁 100；池内补 40；飞走 60 |
| `refund preserves pot total for random cases` | 固定 seed 随机 pot/amount | 飞走金额 == amount；池剩余 == 原池 - amount |
| `refund never needs reconcile afterwards` | 应用计划后计算 `pile.sum` | `pile.sum` 增加量 == amount |

### 4.3 对账测试

把 `reconcilePile` 的金钱部分也抽成纯函数（例如
`ChipAllocator.planReconcile(stack, target)`），或者直接在测试里
复用 `planExchange`，覆盖：

| 场景 | 断言 |
|---|---|
| 加钱：`[100] → 130` | 原 100 实体仍在；新增 30；总 130 |
| 减钱且能精确取：`[50,20,10] → 60` | 只移除 20；剩余 50+10；原实体全部保留 |
| 减钱必须拆：`[100] → 60` | 100 被销毁；补回 50+10；总 60 |
| 幂等：对结果再对账 | 计划为空，实体 id 不变 |

### 4.4 牌桌联动测试（建议）

如果可以接受在 JVM 里构造 `ChipTableState`（`internal`，测试可见），
建议加一个「一手牌收支」测试：

1. `startHand` 建堆；
2. 记录初始 `sum`；
3. 依次 `consume` BET / REFUND / WIN 飞行，手动 `step(nowNanos)` 推进动画；
4. 每次 `pending == 0` 后检查 `piles[seat].sum == player.chips`；
5. 统计 `buildPile` 调用次数：首次建堆之后，正常对局中应为 0。
   可以把 `buildPile` 的调用计数做成 `@VisibleForTesting` 的字段，
   或用一个包内可读的 `rebuildCount`。

如果 Compose 环境不方便，至少保留 4.1–4.3 的纯函数测试，
并在真机/模拟器上手工验证一次「下注 → 弃牌退款」和「全下摊牌」。

### 4.5 回归

- `ChipAllocatorTest` 现有用例全部保留；
- `UncalledBetRefundTest.foldWin_potLedgerKeepsAccumulatedChips`
  必须继续通过（底池账本不得被本次改造影响）；
- `ChipDenominationsTest` 不变。

---

## 5. 性能与边界

- DP 复杂度 `O(target × stack.size)`；牌桌金额通常 ≤ 几千，
  可以忽略。`DP_LIMIT = 100_000` 只是兜底，超过后走旧的大到小贪心。
- `planExchange` 只在**面额凑不出精确组合**时才建表；
  精确命中的常见路径是 `O(stack.size)`。
- 所有面额都是 5 的倍数；`shortfall`、`changeAmount` 也是 5 的倍数。
- `amount <= 0`、空堆、`amount > stack.sum` 都要有明确行为：
  - 前两者返回空计划；
  - `amount > stack.sum` 属于调用方 bug（下注前用
    `min(amount, pile.sum)` 兜底），计划允许 `shortfall > 0`，
    但调用方不应依赖它。
- 找零筹码可能让筹码枚数增加；`colorUp` 仍然负责超过 4 摞时的整理。

---

## 6. 验收清单

- [ ] `ChipAllocator` 提供 `planExchange` / `exactSubsetIndices` / `bestSubsetIndices`，纯函数、有单测。
- [ ] `ChipTable.takeChips` 不再「丢弃全部 taken 后按 amount 重造」，改为复用最大子集 + 只补差额。
- [ ] `ChipTable.startRefund` 飞走的金额严格等于 `flight.amount`；底池内自动找零。
- [ ] `ChipTable.reconcile` 不再因金额小差异整堆 `buildPile`；缺钱补差、多钱精确取差。
- [ ] `startHand` 的盲注双扣保护保持不变；`pile == null` / 存档恢复仍可整堆重建。
- [ ] `colorUp` 和 `potChipStack` 的语义不变。
- [ ] 新增 4.1–4.3 测试，现有测试全绿。
- [ ] 真机验证：连续多手（含弃牌退款、全下摊牌）后，每个玩家 `pile.sum == chips`，且飞行落定后没有肉眼可见的筹码「换了一批」。

---

## 7. 附：改动文件清单

| 文件 | 改动 |
|---|---|
| `app/src/main/java/com/hfq/holdem/engine/ChipAllocator.kt` | 新增精确子集/最大子集/`TakePlan`/`planExchange` |
| `app/src/main/java/com/hfq/holdem/ui/ChipTable.kt` | 改写 `takeChips`、`startRefund`、`reconcile`；新增 `reconcilePile` |
| `app/src/test/java/com/hfq/holdem/ChipAllocatorTest.kt` | 新增计划与退款用例 |
| （可选）`app/src/test/java/com/hfq/holdem/ChipReconcileTest.kt` | 对账增减、幂等、随机守恒 |
