# 测试与验收指南

## 1. 单元测试覆盖

当前共 **205 个单元测试**（其中 1 个完整自博弈回归默认跳过，见 5.8），覆盖：

- 牌型评估、蒙特卡洛胜率
- NN 153 维基础特征 + 8 维本桌人数门控（161 维）+ 165 维抓鸡门控（326 维）+ 165 维大注防守门控（491 维）+ 165 维 check-raise 门控（656 维）逐位一致性、check-raise 过牌标记/快照/门控激活测试、抓鸡/大注防守门控激活与未激活测试、旧 122 维 ppo_v3 前缀兼容、ppo_v5 旧权重与 ppo_v10 融合权重端上全链路逐种子定盘（含 2/3/6/9 人桌满员与死座缩桌）、单一融合权重路由、全下疯子专项响应回归
- 多人底池份额：观战胜率按在局玩家计算且相加恒为 100%，整数百分比用最大余数法取整
- 牌局状态序列化 / 恢复，包括混合机器人难度逐座位写入/恢复（真人座位 null、旧快照回退房间配置）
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
- 生涯战绩与成就：输赢计数/连胜、摊牌与非摊牌区分、累计胜场/摊牌/偷池阈值（5/10/10）、全下必须摊牌获胜、40BB 大底池阈值、空城计需累计 3 次且两张点数 ≤10 的非对子底牌、强牌累计 5 次、各牌型成就精确解锁、单次全下胜利不会顺带解锁一串成就、累计里程碑（100/300 手、50 胜、25 摊牌、30 偷池、10 连胜、50 手单局）、40/100BB 底池、背水一战、梭哈威慑、三连偷、口袋对子/同花底牌/双 A/一穿三、时光机回退去重、称号档位、JSON 编解码与损坏回退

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
- 战绩与成就入口：显示当前称号与成就进度；打开弹窗可查看生涯战绩与 30 枚成就徽章（未解锁显示锁与说明）；中英文无溢出。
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
- 使用时光机前对话框有「本局不计战绩与成就」警告；回退后牌桌顶栏标题旁出现 ⚠ 小图标，点击弹出说明，不再显示大横条。
- 回退后继续打完本手/下一手，`career_stats_v1` 不变化；杀进程重开提示仍在；离桌新开一局后提示消失，战绩恢复累计。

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

- 可用 `BENCH_THREADS` 控制线程数。基准会对比「默认高手 vs 加本轮策略前的高手」和「默认高手 vs 标准 AI」，`diff` 应显著为正；2026-12-17 标准档升级为旧高手配置后，all-vs-normal 实为「全特征 vs 旧掩码 31」，量级 ≈ +110（与 all-vs-previous-hard 同源），历史 +278.9 ± 28.9 是对旧标准档的记录。记录结果到 `tools/nn/history.md`，避免把已经证明会变弱的策略重新加回来。
- 只跑冒烟：`--tests "com.hfq.holdem.HardStrategyBenchmarkTest.selfPlayHarnessFinishesHands"`（不要设 `HOLDEM_BENCH`）。

当前基线（2026-12，默认高手相对加街道/多路/SPR 策略前的高手）：**+112.7 ± 26.6 bb/100（t=8.29）**，对标准 AI **+278.9 ± 28.9（t=18.93）**。

历史三档基准（2026-11）见 [`tools/nn/history.md`](tools/nn/history.md)。

设计目标：轻松不吊打旧版、标准略强、高手明显更强；**不要为了“三档都赢旧版”把梯度抹平**。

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
