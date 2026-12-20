# ppo_v7：桌型门控单模型融合（2026-12-20）

将原来按开局桌型静态路由的三套 NN 权重
（2 人桌 `ppo_v5_hu.mlp`、3 人桌 `ppo_v6_3max.mlp`、4~9 人桌 `ppo_v6.mlp`）
蒸馏进**一个** 161 维输入的 MLP：新增「本桌总座位数」门控 one-hot 维度，端上不再按桌型切换权重文件。

- 权重：`app/src/main/assets/nn/ppo_v7.mlp`
  - 1,755,312 bytes，219,412 参数，网络 `161 -> 512 -> 256 -> 20`
  - MD5 `fa4b9bcb01dc59731b3f991245ea5937`
- 教师/复现输入：`tools/nn/models/`
  - `ppo_v5_hu.mlp`（MD5 `3a6b12cf4aa47edf2be213e6db16ce1e`）——2 人桌
  - `ppo_v6_3max.mlp`（MD5 `687c319fd16850542b7dcf0763f79a5d`）——3 人桌（含 3/2 死座）
  - `ppo_v6.mlp`（MD5 `27f745e53e21114894816ec406584503`）——4~9 人桌（含缩桌/淘汰死座）
  - 三套教师权重不再打进 APK，只保留在仓库作为训练/复现/对照输入。

## 1. 特征门控

- 原 153 维基础特征逐位不变。
- 追加 8 维「本桌总座位数 2~9」one-hot，位于 dim `153+（桌数-2）`，共 `GATED_D=161`：
  - 训练侧：`tools/nn/src/nn/Features.java` 的 `GATED_D = 161`
  - 端上：`app/src/main/java/com/hfq/holdem/nn/NnFeatures.kt` 的 `GATED_D = 161`，`NnPlayer.decide`
    在 `policy.inDim > NnFeatures.D` 时分配 161 维
- 桌数取 `e.players.size`（开局总座位数）；淘汰后死座 `chips=0` 仍占原座位，不压缩对手槽，也不改变门控桌数。
- 传给旧 153 维模型的输出数组长度仍为 153，不会写门控位，完全兼容旧权重（ppo_v5 / ppo_v3）。
- 各工具（`MultiRunner` / `ElimRunner` / `MultiFixtureDump` / `MultiRlRollout` / `ManiacEval`）
  在 `net.in > Features.D` 时自动按 161 维提特征；`tools/nn/src/android/util/Log.java` 是纯 JVM
  训练工具的最小日志桩，不影响 APK。

## 2. 初始化与蒸馏训练

- 初始化：从 `ppo_v6.mlp`（153→256→128→20）扩展到 `161→512→256→20`。旧权重复制到左上角，
  新增输入行、隐藏单元、输出列全部置零——训练前函数与 ppo_v6 完全一致（4~9 人桌起点零退化）。
- 教师轨迹由 `nn.MultiRlRollout`（explore=0，对手规则 HARD，确定性）采集，命令见第 3 节：

| 组 | 教师 | 采集参数 | 步数 | 文件 MD5 |
|---|---|---|---|---|
| 2 人桌 | `ppo_v5_hu.mlp` | 512×150，salt 17100000001，tables=[2]，late=0 | 138,716 | `affeab811ee4b12077a474f2f810357f` |
| 3 人桌 | `ppo_v6_3max.mlp` | 512×150，salt 17100000002，tables=[3]，late=0.5 | 166,634 | `181bffad1d45f56c0d898b2b031a95e8` |
| 4~9 人桌 | `ppo_v6.mlp` | 512×150，salt 17100000003，tables=[4..9]，late=0.5 | 230,065 | `55c8916478365db6cb35dd79152fb6d1` |
- 4~9 人桌轨迹按 `round(x[8]*5+1)` 拆成 4、5、6、7、8、9 六个桌型组，与 2、3 共 8 组。
- 90/10 按轨迹切验证集。
- 训练目标：8 组等权，每组 batch 512、每 epoch 400 steps；
  `loss = 0.5 * KL(T=1.5 教师 softmax) + 0.5 * CE(教师 argmax)`；
  AdamW lr 3e-4 cosine 40 epoch，weight_decay 1e-5，梯度裁剪 5.0，`torch.manual_seed(12345)`，
  `TORCH_THREADS=8`。
- 40 epoch 验证集 argmax 一致率：2 人桌 97.66%、3 人桌 95.31%、4~9 人桌 95.15%~96.71%。
- 产物与 `app/src/main/assets/nn/ppo_v7.mlp` **逐位一致**（同机同 PyTorch 版本重新训练，MD5 相同）。
- 另试过 DAgger：用融合模型自己打 384×150 手采 161 维状态、按桌型教师回标、50% 混合微调 12 epoch；
  与纯蒸馏版 8 配置配对差 +0.8±8.5 bb/100（不显著），最终未采用。

## 3. 可复现训练

仓库根目录，环境：JDK17、Gradle 8.9、`.venv` 内 PyTorch（无 /tmp 依赖）：

```bash
export JAVA_HOME=<JDK17 安装目录>
export GRADLE=<Gradle 8.9 可执行文件路径>

# 一条命令完成：编译引擎与工具 -> 采集三份教师轨迹（已存在则跳过）-> 40 epoch 蒸馏 -> 打印 md5
tools/nn/fuse_table_gate.sh
```

- 默认工作目录 `tools/nn/build/fuse`（可传自定义目录作为第一个参数）。
- 预期输出：

  ```text
  fa4b9bcb01dc59731b3f991245ea5937  tools/nn/build/fuse/ppo_v7.mlp
  fa4b9bcb01dc59731b3f991245ea5937  app/src/main/assets/nn/ppo_v7.mlp
  ```

- 可选环境变量：
  - `FORCE_COLLECT=1` 强制重采轨迹；
  - `INSTALL=1` 训练后覆盖 `app/src/main/assets/nn/ppo_v7.mlp`；
  - `THREADS` Java 采集线程数（不影响轨迹内容）；
  - `TORCH_THREADS=8` 训练线程数（生成 ppo_v7 的口径，逐位复现需保持）；
  - `EPOCHS=40 LR=0.0003 STEPS=400 GROUP_BATCH=512 TEMP=1.5 HARD_W=0.5 HIDDEN=512,256 SEED=12345 WEIGHT_DECAY=1e-5 VAL_FRAC=0.1`
    可覆盖 `tools/nn/train_fuse.py` 的训练超参。
- 底层步骤等价于：

  ```bash
  CP="$(tools/nn/build_cp.sh)"   # 编译 app debug Kotlin 类与 tools/nn Java 工具，输出 classpath
  # 采集（与 fuse_table_gate.sh 相同的三条命令）
  $JAVA_HOME/bin/java -cp "$CP" nn.MultiRlRollout tools/nn/models/ppo_v5_hu.mlp \
    512 150 16 0.0 17100000001 tools/nn/build/fuse/hu_teacher.dat - 0.6 0.2 0.0 0.0 2
  $JAVA_HOME/bin/java -cp "$CP" nn.MultiRlRollout tools/nn/models/ppo_v6_3max.mlp \
    512 150 16 0.0 17100000002 tools/nn/build/fuse/t3_teacher.dat - 0.6 0.2 0.0 0.5 3
  $JAVA_HOME/bin/java -cp "$CP" nn.MultiRlRollout tools/nn/models/ppo_v6.mlp \
    512 150 16 0.0 17100000003 tools/nn/build/fuse/general.dat - 0.6 0.2 0.0 0.5 4,5,6,7,8,9
  # 训练
  TORCH_THREADS=8 .venv/bin/python tools/nn/train_fuse.py \
    tools/nn/build/fuse/hu_teacher.dat tools/nn/build/fuse/t3_teacher.dat \
    tools/nn/build/fuse/general.dat tools/nn/build/fuse/checkpoints/ppo_v7 \
    tools/nn/models/ppo_v6.mlp
  ```

## 4. 评估

配对评估工具：`tools/nn/eval_fuse.py <fused.mlp> [seeds] [hands] [offset] [opp] [configs]`
（`WITH_V5=1` 同时跑线上旧高手 `ppo_v5`；底层为 `nn.MultiRunner`，同种子同对手配对）。

```bash
CP="$(tools/nn/build_cp.sh)"
$JAVA_HOME/bin/java -cp "$CP" nn.MultiRunner app/src/main/assets/nn/ppo_v7.mlp HARD 64 200 16 2000 19000000000 6 6
python3 tools/nn/eval_fuse.py app/src/main/assets/nn/ppo_v7.mlp 64 200 19000000000
python3 tools/nn/eval_fuse.py app/src/main/assets/nn/ppo_v7.mlp 64 200 18000000000
```

口径：`nn.MultiRunner` / `nn.ElimRunner` 的 `HARD` 是规则标准难度 `BotBrain(Difficulty.HARD)`；
「教师」= 按桌型路由的 `ppo_v5_hu`（2 人）/ `ppo_v6_3max`（3 人）/ `ppo_v6`（4~9 人）；
15 个配置：2/2、3/3、3/2、4~9 人桌各取满员 `N/N` 与缩 2 人 `N/2`。

### 4.1 固定桌型/缩桌矩阵（64 种子×200 手）

**种子族 18e9**（ppo_v7 均值 +84.5，教师均值 +77.4；差值 = ppo_v7 − 教师）：

| 配置 | 教师 | ppo_v7 | 差值 |
|---|---:|---:|---:|
| 2/2 | +30.1 | +53.2 | +23.0±41.3 |
| 3/3 | +33.4 | +33.6 | +0.2±27.2 |
| 3/2 | +110.7 | +96.9 | -13.8±23.6 (t=-1.15) |
| 4/4 | +11.5 | +67.5 | +56.0±27.7 (t=3.96) |
| 4/2 | +119.0 | +112.2 | -6.8±31.9 |
| 5/5 | +66.3 | +95.0 | +28.7±26.8 (t=2.09) |
| 5/2 | +96.7 | +103.9 | +7.2±36.0 |
| 6/6 | +76.8 | +77.5 | +0.6±25.0 |
| 6/2 | +106.7 | +96.8 | -9.8±34.9 |
| 7/7 | +83.5 | +87.9 | +4.3±25.7 |
| 7/2 | +96.9 | +81.3 | -15.6±35.2 |
| 8/8 | +93.7 | +96.9 | +3.2±24.4 |
| 8/2 | +81.6 | +93.2 | +11.6±31.8 |
| 9/9 | +76.0 | +75.7 | -0.3±22.1 |
| 9/2 | +77.9 | +96.6 | +18.6±40.0 |

15/15 配置对 HARD 为正；明显负配置均在噪声内（3/2、7/2、6/2）。

**新种子族 19e9**（64×200）：教师均值 +62.2，ppo_v7 均值 **+76.7**；
逐种子配对差 **+14.4 ± 8.6 bb/100（seed-t=3.29）**，配置层配对 +14.4 ± 10.4（config-t=2.72）；
15 配置中仅 9/2 明显为负：-34.7±36.4（t=-1.87），其余显著项如 2/2 +42.4、3/2 +32.1、4/4 +47.7、7/7 +30.4。

**同 18e9 的旧线上权重 ppo_v5**：15 配置均值 +27.1±13.6（2/2 -291.2、3/3 -119.0、3/2 +70.2、
4/4 +27.2、6/6 +84.6、9/9 +34.7、9/2 +73.7 等）；ppo_v7 各配置对 HARD 均显著为正且均值更高，
仅 6/6 低 7.1（噪声内）。

### 4.2 自然淘汰（`nn.ElimRunner`，64 种子×300 手，offset 9e9）

| 桌型 | 教师 | ppo_v7 | 配对差 |
|---|---:|---:|---:|
| 3 人桌（教师 ppo_v6_3max） | +55.0±18.3 | +55.7±19.4 | +0.7±21.7 |
| 6 人桌（教师 ppo_v6） | +66.0±31.4 | +72.8±27.4 | +6.8±38.9 |
| 9 人桌（教师 ppo_v6） | +57.3±32.7 | +47.7±31.8 | -9.7±45.9 |

### 4.3 全下疯子响应（`nn.ManiacEval`，4 种子×20 手）

| 桌型 | ppo_v7 folds | calls | busts |
|---|---:|---:|---:|
| 6 人桌 | 84.1% | 13.0% | 4/4 |
| 9 人桌 | 84.5% | 13.8% | 4/4 |

`NnManiacResponseTest` 阈值（calls≥12%、busts≥3）通过；旧 ppo_v5 回归（calls=22.2%、busts=4/4）同时保留。

## 5. 端上接入与测试

- `NnPlayer.MODEL_ASSET = "nn/ppo_v7.mlp"`；
  `NnPlayer.assetForPlayerCount(2..9)` 统一返回 `MODEL_ASSET`（保留旧接口签名）。
- `NnFeaturesTest`：`GATED_D=161` 与 2~9 桌型 one-hot 逐位校验、与 ReferenceFeatures 161 维逐位一致。
- `NnPolicyGameTest`：
  - ppo_v5 旧 153 维权重全链路定盘保留；
  - `fusedModelReproducesTrainingPipeline` 用 `MultiFixtureDump` 4 种子×50 手定盘值校验
    ppo_v7 在 2/2、3/3、3/2、6/6、6/2、9/2 的端上逐种子净筹码完全一致；
  - `singleFusedModelAssetCoversAllTableSizes` 断言 2~9 桌型统一返回单一权重。
- `NnManiacResponseTest`：ppo_v7 默认权重与 ppo_v5 旧权重疯子响应均通过。
- 定盘值复现（示例）：`nn.MultiFixtureDump app/src/main/assets/nn/ppo_v7.mlp 4 50 6 2 0 2000`。
