# 德州扑克（离线单机 + WiFi 直连联机）

一款 Android 德州扑克游戏：1 名真人 + 1~8 个机器人，支持 2~9 人桌、竖屏、Jetpack Compose + Material3 + OpenGL ES 3.0 3D 牌桌；同一间屋里还可以用 WiFi Direct 面对面联机（不需要路由器或互联网）。

包名：`com.hfq.holdem`

## 功能

- 完整的德州扑克牌局流程：翻前、翻牌、转牌、河牌、摊牌与结算，支持边池。
- 三档机器人难度（轻松 / 标准 / 高手），强弱有明显梯度。
- **3D 牌桌**：OpenGL ES 3.0 立体椭圆牌桌、立体筹码和扑克牌；支持单指拖动旋转、双指缩放（可放大到桌面特写）、双击复位；点击自己的手牌或公共牌可放大查看；3D 场景全屏显示。采用 PBR 金属度/粗糙度光照、程序化摄影棚环境反射、2048 阴影贴图 16 点软阴影、屏幕空间凹凸法线、ACES 电影级色调映射与高分辨率材质（牌面 1792×2198、筹码 1024、绒面 1024×1638、皮革/木纹 2048×512），并带 MSAA 抗锯齿。
- **真实筹码建模**：每枚筹码都是独立 3D 实体，玩家面前有真实的筹码堆，下注从堆里取钱、找零，底池筹码落地后会按圆柱碰撞与重力物理堆叠、散落，结算时逐枚飞向赢家。
- **WiFi Direct 面对面联机**：一台手机创建房间，其他人搜索加入，最多 9 人，可混合机器人；房主跑牌局，客人同步脱敏快照。
- 牌局完全离线；只有可选的「垃圾话」功能会访问 LLM 服务。
- 玩家风格画像：VPIP、PFR、面对下注弃牌率、激进度，按桌人数校准。
- **生涯战绩与成就**：跨牌局统计手数、胜率、连胜、最大底池、最佳牌型等，内置 30 枚趣味成就徽章与称号（初来乍到 → 一代赌神）；牌桌内解锁时弹出带彩带的成就卡片，大厅顶部可随时查看战绩墙。
- 时光机器：回退到之前轮到自己行动的时刻，后续发牌顺序保持一致。
- 自动存档：进程被系统杀掉后重开可恢复整局；主动离桌才清除存档。
- 破产不弹模态框：可返回大厅、继续观战或再借初始筹码。
- 发言弹窗、事件时间线提示词与串行吐槽队列。
- 中英双语：默认跟随系统，缺省回退英文；高级设置里可手动切换，切换后立即生效。

## 截图

<p align="center">
  <img src="docs/screenshots/lobby.png" width="240" alt="大厅">
  <img src="docs/screenshots/table.png" width="240" alt="3D 牌桌">
</p>

<p align="center">
  <img src="docs/screenshots/hand-result.png" width="240" alt="本手结束">
  <img src="docs/screenshots/settings.png" width="240" alt="高级设置">
</p>

<p align="center">
  <img src="docs/screenshots/chips.png" width="560" alt="筹码细节：底池散落筹码与座位筹码堆">
</p>

联机：

<p align="center">
  <img src="docs/screenshots/multiplayer-home.png" width="240" alt="联机对战">
  <img src="docs/screenshots/multiplayer-waiting.png" width="240" alt="等待朋友加入">
</p>

## 筹码建模

筹码不是按金额画出来的图案，而是逐枚建模：

- 每枚筹码是一个 3D 立体实体，有面额、独立贴图、厚度和边缘花纹；底池只通过「下注飞行」累积，不会按底池总额重新生成。
- 每个座位旁都有真实筹码堆：整堆筹码先按面额从大到小统一排序，再按每摞 12 枚依次累加；1~2 摞并排、3 摞摆成三角形、4 摞摆成正方形紧凑排列，手牌紧贴在筹码堆朝桌心的一侧。
- 底池筹码落在桌面上后带重力、弹性、摩擦和圆柱碰撞，会自然散落、互相推开并堆叠，不会穿模。
- 下注从自己的堆里取钱：优先用精确面额，凑不出来时先用大筹码、把找零放回堆里，飞进底池的金额永远正好等于下注额。
- 结算时底池筹码先停一下亮出来，再逐枚沿弧线飞向赢家；多个赢家按赢额分配，没人跟注的超额下注会从底池飞回下注者。
- 面额与颜色固定：5 深灰、10 黑、20 蓝、50 绿、100 红、500 黄、1000 紫，筹码尺寸统一。
- 每局的最大面额按「赢光全桌也要压进 3 摞」反推：取 ≥（人数 × 初始筹码 / 30）的最小标准面额，标准面额不够时封顶到 1000；小桌不会出现和筹码量不匹配的大筹码。
- 初始筹码会按面额分散分配（例如小盲 10 时，1,000 拆成 500 + 4×100 + 50 + 2×20 + 10），且不会出现比小盲更小的筹码；小盲 25 没有对应面额，仍保留 5/10/20 来凑数。
- 联机客人端用同一套快照字段（底池筹码栈、每人投入和赢额）做差量动画，表现和房主一致。

## 联机（WiFi Direct）

- 不需要路由器或互联网：两台手机打开 WLAN，同一间屋里即可互相发现。Android 13+ 需要「附近设备」权限，加入房间还需要定位权限（系统要求）。
- 一台手机「创建房间」，设置座位数、机器人数量、起始筹码、盲注和难度；其他人「加入房间」搜索并进入等待室。
- 房主跑牌局引擎，客人只收到脱敏快照：牌堆和未摊牌底牌不会下发，客人界面会把自己旋转到正下方。
- 客人可以行动、开始下一手、发言，也可以戳机器人要垃圾话（LLM 请求由房主发起）。所有屏幕看到的是同一副牌。
- 房主离开会解散房间；客人中途离开后无法重新加入，已投入的筹码会被弃掉。联机对局不落盘，退出即回大厅。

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

大厅里可设置昵称、头像、牌桌人数、起始筹码、盲注和机器人难度，选择会持久化。首次进入会按当前界面语言随机分配一个昵称，之后可以随时改。

高级设置里可设置：

- 语言：跟随系统 / English / 简体中文
- 显示胜率
- 时光机器
- 启用垃圾话
- 模型思考（DeepSeek 默认关闭）
- OpenAI 兼容的 LLM 服务地址、API Key、模型名

API Key 只保存在设备本地，不应写入代码、日志或仓库。

新增语言、翻译规范和回归清单见 [`i18n.md`](i18n.md)。

## 存档

单机牌局的状态保存在 `saved_game_v1`，包含牌局、日志、发言和时间线。只有主动「离桌」会清除它；联机对局不落盘。

## 许可

见 [LICENSE](LICENSE)。
