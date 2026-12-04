# 德州扑克（离线单机）

一款纯离线 Android 德州扑克游戏：1 名真人 + 1~8 个机器人，支持 2~9 人桌、竖屏、Jetpack Compose + Material3。

包名：`com.hfq.holdem`

## 功能

- 完整的德州扑克牌局流程：翻前、翻牌、转牌、河牌、摊牌与结算。
- 三档机器人难度（轻松 / 标准 / 高手），强弱有明显梯度。
- 牌局完全离线；只有可选的「垃圾话」功能会访问 LLM 服务。
- 玩家风格画像：VPIP、PFR、面对下注弃牌率、激进度，按桌人数校准。
- 时光机器：回退到之前轮到自己行动的时刻，后续发牌顺序保持一致。
- 自动存档：进程被系统杀掉后重开可恢复整局；主动离桌才清除存档。
- 破产不弹模态框：可返回大厅、继续观战或再借初始筹码。
- 垃圾话风格预设、发言弹窗、事件时间线提示词与串行吐槽队列。

## 截图

<p align="center">
  <img src="docs/screenshots/lobby.png" width="240" alt="大厅">
  <img src="docs/screenshots/table-flop.png" width="240" alt="牌桌翻牌阶段">
</p>

<p align="center">
  <img src="docs/screenshots/hand-result.png" width="240" alt="本手结束">
  <img src="docs/screenshots/settings.png" width="240" alt="高级设置">
</p>

## 环境要求

- JDK 17
- Android SDK（`compileSdk` / `targetSdk` 为 35）
- Gradle 8.9（项目**没有** `gradlew` wrapper）

按本机实际路径设置：

```bash
export JAVA_HOME=<JDK 17 安装目录>
export ANDROID_HOME=<Android SDK 目录>
export GRADLE=<Gradle 8.9 可执行文件路径>
export BUILD_TOOLS=$ANDROID_HOME/build-tools/35.0.0
```

## 构建与测试

```bash
cd <项目根目录>

# 单元测试
$GRADLE -p . testDebugUnitTest --console=plain

# Debug APK
$GRADLE -p . assembleDebug --console=plain

# Release APK（未签名）
$GRADLE -p . assembleRelease --console=plain
```

产物：

```text
app/build/outputs/apk/debug/app-debug.apk
app/build/outputs/apk/release/app-release-unsigned.apk
```

发布用的 release APK 需要先对齐再用调试 keystore 签名（仅适合侧载分享，不是上架签名）：

```bash
cd app/build/outputs/apk/release
$BUILD_TOOLS/zipalign -f -p 4 app-release-unsigned.apk app-release-aligned.apk
$BUILD_TOOLS/apksigner sign \
  --ks ~/.android/debug.keystore \
  --ks-key-alias androiddebugkey \
  --ks-pass pass:android \
  --key-pass pass:android \
  --out TexasHoldem-2.0.apk \
  app-release-aligned.apk
$BUILD_TOOLS/apksigner verify --verbose TexasHoldem-2.0.apk
```

## 配置

大厅里可设置昵称、头像、牌桌人数、起始筹码、盲注和机器人难度，选择会持久化。

高级设置里可开启：

- 显示胜率
- 时光机器
- 启用垃圾话与垃圾话风格
- 模型思考（DeepSeek 默认关闭）
- OpenAI 兼容的 LLM 服务地址、API Key、模型名

API Key 只保存在设备本地，不应写入代码、日志或仓库。

## 存档

整局状态保存在 `saved_game_v1`，包含牌局、日志、发言和时间线。只有主动「离桌」会清除它。

## 许可

见 [LICENSE](LICENSE)。
