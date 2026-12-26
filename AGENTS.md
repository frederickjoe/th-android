# AGENTS.md

写给在本仓库工作的开发者 / AI Agent：**改代码后稳定构建、跑测试、在真机验证并安全发布**。

## 1. 项目速览

- 纯离线 Android 德州扑克：1 名真人 + 1~8 个机器人；支持 WiFi Direct 面对面联机（局域网，无需互联网）。
- Kotlin + Jetpack Compose + Material3，单 Activity，竖屏；包名 `com.hfq.holdem`。
- 版本 `versionCode = 2` / `versionName = 2.0`；`minSdk 24`、`targetSdk 35`、`compileSdk 35`。
- 入口 `com.hfq.holdem/.MainActivity`（`launchMode=singleTask`）；只有垃圾话功能访问 LLM，牌局本身离线。

核心不变量：

1. 输光筹码不弹模态框；桌上仍有至少两个机器人时，底部显示「返回大厅 / 继续观战 / 再借初始筹码」，观战每手结束都会再次询问。
2. 每手结束必须手动点「开始下一手」。
3. 主动「离桌」才回大厅并清存档；进程被杀后重开必须恢复整局。
4. 时光机回退后，当前手和后续手牌的**发牌顺序必须不变**。
5. 垃圾话上下文不能包含未摊牌的底牌。
6. 三档 AI 必须有明显强弱梯度，不要调成三档一样。

## 2. 环境与路径

按当前机器设置（不要写死到文档）：

```bash
export JAVA_HOME=<JDK 17 安装目录>
export ANDROID_HOME=<Android SDK 目录>
export GRADLE=<Gradle 8.9 可执行文件路径>
export BUILD_TOOLS=$ANDROID_HOME/build-tools/35.0.0
```

项目没有 `gradlew` wrapper，使用本机 Gradle 8.9。设备屏幕/密度以 `adb shell wm size`、`adb shell wm density` 为准，不要硬编码坐标。

## 3. 构建与测试

### 3.1 单元测试

```bash
$GRADLE -p . testDebugUnitTest --console=plain
```

当前共 **197 个单元测试**（1 个完整自博弈回归默认跳过）；覆盖清单与测试说明见 [`docs/testing.md`](docs/testing.md)。
只跑某一类：`$GRADLE -p . testDebugUnitTest --tests "com.hfq.holdem.OpponentModelTest" --console=plain`。

### 3.2 Debug 构建

```bash
JAVA_HOME=$JAVA_HOME ANDROID_HOME=$ANDROID_HOME $GRADLE -p . assembleDebug --console=plain
```

产物：`app/build/outputs/apk/debug/app-debug.apk`。

### 3.3 Release 构建 + 签名

```bash
JAVA_HOME=$JAVA_HOME ANDROID_HOME=$ANDROID_HOME $GRADLE -p . assembleRelease --console=plain
cd app/build/outputs/apk/release
$BUILD_TOOLS/zipalign -f -p 4 app-release-unsigned.apk app-release-aligned.apk
$BUILD_TOOLS/apksigner sign --ks ~/.android/debug.keystore --ks-key-alias androiddebugkey \
  --ks-pass pass:android --key-pass pass:android --out TexasHoldem-2.0.apk app-release-aligned.apk
$BUILD_TOOLS/apksigner verify --verbose TexasHoldem-2.0.apk | head -3
md5sum TexasHoldem-2.0.apk
```

预期：`Verified using v1 scheme (JAR signing): false`、`Verified using v2 scheme (APK Signature Scheme v2): true`。
这是本机 debug keystore 签名的侧载 release 包，不是上架签名。

注意：**不要** `gradle ... | tail` 吞退出码，构建失败不要继续签名/安装；`local.properties` 已被忽略，不要提交。

## 4. 文档与关键规则索引

- 代码地图、存档偏好键（`holdem_lobby`）、时光机实现约定：[`docs/architecture.md`](docs/architecture.md)。
- 现行 AI 难度与 `ppo_v10`（ppo_v9 + check-raise 门控，RL+启发式）接入：[`docs/ai.md`](docs/ai.md)、[`tools/nn/ppo_v10.md`](tools/nn/ppo_v10.md)；
  `ppo_v9`/`ppo_v8`/`ppo_v7` 基座：[`tools/nn/ppo_v9.md`](tools/nn/ppo_v9.md)、[`tools/nn/ppo_v8.md`](tools/nn/ppo_v8.md)、[`tools/nn/ppo_v7.md`](tools/nn/ppo_v7.md)；旧模型、GTO/CFR 与历史：[`tools/nn/history.md`](tools/nn/history.md)。
- LLM 垃圾话规则：[`docs/llm_trash_talk.md`](docs/llm_trash_talk.md)。
- 国际化：[`i18n.md`](i18n.md)。
- 模拟器/真机测试、必测清单、存档恢复、日志排查：[`docs/testing.md`](docs/testing.md)。

开发硬规则：

- 存档 `saved_game_v1` 新增字段必须带默认值，保证旧存档可读。
- 调整 AI 后必须跑单元测试并做 AI 自博弈回归（见 [`docs/testing.md`](docs/testing.md)）；已否决的 BotBrain 策略不要加回（见 [`tools/nn/history.md`](tools/nn/history.md)）。
- 新增用户文案走 `R.string`（`values/strings.xml` 英文 + `values-zh/strings.xml` 中文），改中文资源后运行 `python3 tools/gen_fallback_texts.py`；细节见 [`i18n.md`](i18n.md)。
- 不要把 API Key、`local.properties`、`build/`、`.gradle/`、`.kotlin/`、`.idea/`、APK 提交入库。

## 5. Git 约定

- 提交信息用中文，一句话说明改动。
- 提交前：`git status --short` 且全量 `testDebugUnitTest` 全绿；后台构建/同步完成后再 commit。

## 6. 完成定义（DoD）

- [ ] `testDebugUnitTest` 全绿（当前 197 个，完整自博弈回归默认跳过）
- [ ] Release 构建成功，v2 签名验证通过
- [ ] 真机覆盖安装成功，旧存档能恢复；大厅 → 开始 → 至少 1 手 → 下一手 → 发言/吐槽 → 日志
- [ ] 杀进程重开牌局恢复；离桌回大厅存档清除；`logcat` 无 FATAL / ANR
- [ ] 已提交到分支，工作区干净
