# CUT-Tree

[![Minecraft](https://img.shields.io/badge/Minecraft-1.21.1-62B47A?style=flat-square)](https://www.minecraft.net/)
[![NeoForge](https://img.shields.io/badge/NeoForge-21.1.244-orange?style=flat-square)](https://neoforged.net/)
[![FTB Ultimine](https://img.shields.io/badge/Requires-FTB%20Ultimine-purple?style=flat-square)](https://www.curseforge.com/minecraft/mc-mods/ftb-ultimine-forge)
[![Java](https://img.shields.io/badge/Java-21-blue?style=flat-square)](https://adoptium.net/)
[![License](https://img.shields.io/badge/License-MIT-yellow?style=flat-square)](LICENSE)

专为 **Minecraft 1.21.1 (NeoForge)** 打造的轻量级 **FTB Ultimine** 扩展模组：**零 Mixin**，通过 FTB Ultimine 官方 `BlockBreakHandler` API 接入；当你使用斧头连锁砍伐原木时，智能识别并清理失去支撑的树叶簇（包括下界巨型菌类的疣块与菌光体）。

---

## 核心特性

- **官方 API 零侵入接入**：仅注册一次 `RegisterBlockBreakHandlerEvent` / `BlockBreakHandler`，不修改原版或 FTB Ultimine 字节码；兼容领地保护与工具碎裂边界条件（仅对真正被破坏的原木触发清叶）。
- **两阶段局部 BFS + Voronoi 距离归属算法 (`LeafClusterFinder`)**
  - **阶段一**：从所有被砍原木出发，在空间切比雪夫半径 `leafSearchRadius` 与安全路径深度 `leafSearchRadius * 3` 内收集连通树叶并记录 `distToBroken`。
  - **阶段二**：扫描候选树叶外围仍存活的邻接原木，在候选集内部反向计算 `distToAlive`；仅当 `distToAlive <= distToBroken` 时予以保留，避免森林树冠相连时邻近树木过度保护或误砍他树树冠。
  - **菌盖与扩展树叶友好**：普通 `LeavesBlock` 保持严格 6 邻接；下界疣块（`nether_wart_block`、`warped_wart_block`）与菌光体（`shroomlight`）等非 `LeavesBlock` 树叶启用 26 邻接，彻底消除中空菌盖与对角垂挂残留。
- **双通道性能优化 (`LeafBreakExecutor`)**
  - **小树冠（`<= syncBreakThreshold`，默认 `128`）**：在 `postBreak` 内同步清除，直接复用 FTB Ultimine 掉落物收集与合并机制。
  - **巨型树冠（`> syncBreakThreshold`）**：自动进入分 Tick 异步队列，每 Tick 最多破坏 `asyncBreaksPerTick` 个树叶（默认 `64`）并限制全局待处理队列上限，合并堆叠后的掉落物统一生成于起砍原木处，同时仅对边界树叶刷新邻域更新，避免 TPS/MSPT 卡顿。
- **人工树叶保护 & 工具附魔保留**
  - 默认校验 `LeavesBlock.PERSISTENT` 状态，不破坏玩家手动放置的装饰树叶。
  - 默认将主手斧头的附魔（如时运、精准采集）应用于树叶掉落，且额外清叶**不额外消耗斧头耐久**。

---

## 依赖要求

- **Minecraft**：`1.21.1`
- **NeoForge**：`21.1.244` 或更高版本
- **FTB Ultimine**：`2101.1+`（及其前置 **FTB Library**、**Architectury**）
- **Java**：`21`

---

## 配置说明

配置文件位于 `config/cut_tree-common.toml`（支持运行时热重载自动刷新缓存）：

| 配置键 | 类型 | 默认值 | 说明 |
| :--- | :---: | :---: | :--- |
| `enabled` | Boolean | `true` | 总开关：是否在斧头连锁砍树时自动清叶 |
| `leafSearchRadius` | Int (`1..16`) | `6` | 从被砍原木向周围搜索连通树叶的切比雪夫半径 |
| `maxLeavesPerCut` | Int (`1..4096`) | `1024` | 单次连锁砍树最多收集并清理的树叶数量上限 |
| `syncBreakThreshold` | Int (`1..4096`) | `128` | 小于等于该数量时同步清理，超出后转入分 Tick 队列 |
| `asyncBreaksPerTick` | Int (`1..512`) | `64` | 分 Tick 队列模式下每 Tick 最多破坏的树叶数量 |
| `maxPendingAsyncLeaves` | Int (`256..65536`) | `4096` | 分 Tick 全局队列总上限，防止极端情况内存/Tick 过载 |
| `allowPersistentLeaves` | Boolean | `false` | 是否允许清理玩家手动放置的树叶（`PERSISTENT = true`） |
| `applyToolEnchantments` | Boolean | `true` | 是否将主手斧头附魔（时运/精准采集等）作用于树叶掉落 |
| `matchLeavesBlockClass` | Boolean | `true` | 是否将继承 `LeavesBlock` 的方块自动识别为树叶 |
| `extraAxeTags` | List\<String\> | `[]` | 额外识别为斧头的物品标签 |
| `extraAxeItems` | List\<String\> | `[]` | 额外识别为斧头的物品 ID |
| `extraLogTags` | List\<String\> | `[]` | 额外识别为原木的方块标签 |
| `extraLogBlocks` | List\<String\> | `[]` | 额外识别为原木的方块 ID |
| `extraLeafTags` | List\<String\> | `[]` | 额外识别为树叶的方块标签 |
| `extraLeafBlocks` | List\<String\> | `["minecraft:nether_wart_block", "minecraft:warped_wart_block", "minecraft:shroomlight"]` | 额外识别为树叶的方块 ID |
| `blacklistedBlocks` | List\<String\> | `[]` | 永不被视为原木或树叶的黑名单方块 ID |

---

## 开发与构建

```bash
# 编译并打包模组 JAR（输出位于 build/libs/）
./gradlew build

# 启动开发环境客户端测试
./gradlew runClient

# 启动独立服务端测试
./gradlew runServer
```

---

## 贡献者 (Contributors)

- **JuGeLiZizzz** — 项目发起、功能需求设计、游戏内测试与平衡性调优
- **Gemini** — 模组架构设计与代码实现

---

## 开源协议

本项目基于 **[MIT License](LICENSE)** 开源协议发布。  
NeoForge ModDevGradle 模板骨架文件保留原有许可声明，详见 [TEMPLATE_LICENSE.txt](TEMPLATE_LICENSE.txt)。
