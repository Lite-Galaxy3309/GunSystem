# GunSystem 交接文档

> 本文件是项目状态快照。功能介绍与配置说明以 [README.md](README.md) 为准。

## 1. 项目概况

- 项目：Paper 1.20.1 枪械插件 `GunSystem`
- 项目目录：`C:\Users\minec\Documents\Minecraft-Work\GunSystem`
- Java：JDK 17/21 均可，当前构建脚本使用 JDK 21
- 构建方式：Maven
- 第三方依赖：`paper-api`（scope `provided`）；`ProtocolLib 5.1.0`（scope `system`，
  从工作区根目录的 `ProtocolLib.jar` 解析，**可选软依赖，不会打进产物 jar**）
- 主类：`com.yourname.gunsystem.GunSystem`
- 构建产物：`target\GunSystem-1.0.0.jar`
- 源码文件数：24 个 Java 文件

## 2. 已完成功能

- 手枪、冲锋枪、步枪、机关枪、狙击枪、榴弹枪**六种**枪械
- PDC 保存枪械类型、弹药数量和子弹类型
- CustomModelData 外观数据
- `/gun give`、`/gun ammo`、`/gun shield`、`/gun smoke`、`/gun reload`
- 枪械配方和**五种**自定义子弹配方（共 13 条配方）
- **榴弹枪**：发射真正的 TNT 投射物，弹药是**原版 TNT**（无 PDC/CMD，可正常堆叠）
  - 配方：中间弩、四角钻石、上火药、下铁锭、左右铜锭
  - 没有对应的自定义子弹配方
- 冲锋枪材料位（上下左右四格）为**铜锭**；冲锋弹四格边中位也全是铜锭
- 机关枪材料位**上下为下界合金锭、左右为钻石**；机关枪弹同样
  上下下界合金锭、左右钻石（**不含铜锭**，是唯一例外）
- 子弹配方四角使用火药，中心使用箭；其余位置按上面各枪的规则
- 子弹配方产出数量可在 `settings.default-bullet-amount` 统一设置，
  也可用 `recipes.<子弹>.result-amount` 单独覆盖（单堆上限 64）
- 子弹合成数量为 16
- 对空气右键不会触发原版弩行为，对方块点击才会开火
- 枪械弹匣、备用弹药、换弹进度条和 ActionBar 信息
- 射击音效、命中音效、粒子和枪口火焰
- 射线检测、射程衰减、穿透和穿透伤害衰减
- 狙击枪基础伤害 95（配合狙击弹 +5 = 100 实际伤害），最远处 100 格衰减后单发 80
- 可配置地缩短生物受击无敌帧（默认窗口减半）
- 视角后坐力：只修改玩家视角，不传送玩家，不改变玩家位置
- 后坐力随连续射击递增，并通过每 tick 恢复模拟压枪
- 手枪、步枪后坐力已削弱，狙击枪只做小幅削弱
- 潜行 + F 瞄准模式（缓慢效果、后坐力减弱、射程提升）
- **真实 FOV 变焦**（需 ProtocolLib）：瞄准时真正拉近视野，倍率每把枪独立
  （手枪 1.25× / 冲锋枪 1.3× / 步枪 1.5× / 机关枪 1.5× / 狙击枪 4.0×），
  可在 `weapons.<枪>.zoom` 修改
- **开火镜头抖动**：强度 = `camera.fire-shake.intensity` × `weapons.<枪>.shake-multiplier`
- **受击屏幕反馈**：被子弹打中时屏幕抖动 + 音效，仅对真正掉血的命中触发
- ProtocolLib 为**软依赖**：未安装时插件照常启动，只有 FOV 变焦失效
- **战术盾牌**：1 盾牌 + 8 钻石合成，副手装备、主手拿枪时生效
  - 左键循环 收盾 → 举盾 → 架盾；潜行 + 左键 盾击
  - 正面扇形减伤（默认张角 100°，**绕到侧面/背后无减伤**）
  - 举盾 60% / 架盾 95%，两者移速分别为 55% / 0%
  - 独立耐久（PDC 存储，默认 300），挡伤害会损耗，可用同一配方花 8 钻石修复
  - 爆炸单独一套减伤；持盾射击降低后坐力；盾击带击退与原版冷却动画
  - 同一配方兼顾"新造"与"修复"，满耐久时不产出以免浪费材料
- **烟雾弹**：右键投掷的消耗品，落地生成烟雾云，**范围内玩家持续回血**
  - 配方：四角火药 + 上下左右木炭 + 中心雪球 → 一次产出 2 个
  - 材质是雪球（天然"右键投掷"），靠 PDC 标记 `smoke_grenade` 与真雪球区分
  - 默认半径 6 格、持续 12 秒、每秒回 2 点血
  - 回血对敌我双方都生效，可配置是否奶投掷者 / 是否奶非玩家生物

## 3. 战术盾牌实现要点

- 分层：`shield/ShieldState.java`（枚举）+ `shield/ShieldManager.java`（状态/耐久/盾击）
  + `listener/ShieldListener.java`（按键与减伤事件）。
- **原版举盾必须屏蔽**：盾牌材质是 `SHIELD`，原版举盾是正面 100% 免疫，
  会完全盖过我们的"方向性减伤 + 耐久消耗"。`ShieldListener.onInteract` 会取消
  副手盾牌的举盾交互，`onDamageMonitor` 兜底发现它被举起来就 `clearActiveItem()`。
  后续如果改这块，务必保留这两道防线。
- **移速用 `AttributeModifier`（`MULTIPLY_SCALAR_1`）而不是缓慢药水**：
  瞄准已经在用 `PotionEffectType.SLOW`，两边同时 add/remove 会互相覆盖。
  修饰符名固定为 `gunsystem_shield_slow`，移除时按 `getName()` 匹配，
  不会动到其它插件的修饰符。
- **方向判定**：`Vector#angle()` 返回的是**弧度**，必须 `Math.toDegrees` 再和
  配置的角度比较。这是很容易写错的地方。
- **盾击重入**：盾击用 `LivingEntity#damage` 打伤害，会再次触发
  `EntityDamageByEntityEvent`，而监听器又会把"潜行 + 左键打实体"改成盾击 →
  会把盾击自己的伤害取消掉。所以 `ShieldManager` 用 `bashing` 集合做重入保护，
  `ShieldListener.onAttackEntity` 通过 `isBashing()` 放过这次伤害。
- 耐久用 -1 当"不是战术盾牌"的哨兵值（0 是合法的"已损毁"）。
- 玩家退出 / 跨世界 / 插件禁用 / `/gun reload` 都必须 `clearPlayer` / `clearAll`，
  否则移速修饰符会残留。

## 4. 爆炸投射物（榴弹枪）实现要点

- `explosive/ExplosiveManager.java` 是唯一负责"发射 TNT"的类。
- 用 `TNTPrimed` 实体而不是 `World#createExplosion`：玩家能看到飞行过程与抛物线。
- **撞击引爆**：原版 TNT 只有引信倒计时，撞墙不会提前炸。本类用每 tick 的任务
  检查所在方块 + 脚下一格是否可穿过，不可穿过就把引信设为 0。
  出生后的前 `explosive.impact-grace-ticks` 个 tick 不检测，
  否则贴墙开枪会当场炸死自己。
- **投射物识别**：用 `Map<UUID, 记录>` 标记自己发射的 TNT，玩家的原版 TNT 不受影响。
  记录**不能**在 `EntityExplodeEvent` 里立刻删除——爆炸事件之后才会产生伤害事件，
  删早了伤害阶段就认不出这是不是我们的投射物。改用"发射时间 + 10 秒超时清理"。
- 爆炸控制：`break-blocks`（**默认 false**，防止拆家）、`set-fire`、`power`、
  `damage-shooter`。注意清空 `blockList()` 只影响方块，不影响对实体的伤害。
- `Gun` 现在支持两种弹药来源：`bulletType`（自定义子弹）或 `ammoItem`（原版物品），
  两者二选一；`GunType.GRENADE_LAUNCHER` 的 `defaultBulletType` 是 **null**，
  所以 `ConfigManager.loadGun` 里必须防 NPE。

## 5. 烟雾弹实现要点

- `smoke/SmokeManager.java` 一个类同时承担三件事：物品构建、右键拦截、烟雾云维护。
  它自己就是 `Listener`，所以在 `GunSystem.onEnable` 里直接
  `registerEvents(smokeManager, this)`。
- **默认瞬爆**（`smoke.throw.instant: true`）：右键时用 `World#rayTraceBlocks`
  沿视线求落点（最远 `throw.range`），命中方块就把落点贴到被撞面外侧半格，
  **立刻**起烟，没有飞行过程。设成 false 才走"投雪球 + 落地起烟"的老路子。
- **为什么用雪球当材质**：`Material.SNOWBALL` 天然是"右键投掷"，
  对绝大多数实体无伤害。只要手里是烟雾弹就无条件 `setCancelled(true)`，
  否则原版会额外吐出一个真雪球。
- **⚠ 回血判定必须用圆柱体，不能用球体。** 早先用
  `躯干中心.distanceSquared(云心) <= 半径²`，结果出现
  "**只有把烟雾弹扔在自己脚下才回血**"的怪现象：球体对高度差同样敏感，
  玩家与烟雾落点差几格（站坡上/台阶上、烟落在地上而人在上方）时，
  水平方向明明在烟里，3D 距离却超了半径。现在改为
  水平 `dx²+dz² <= 半径²` 且 垂直 `|Δy| <= 半径`。
- **⚠ 粒子发射不能和回血抢同一个 try 块。** Bukkit 的调度器在任务抛异常时会
  **永久取消该任务**且不再报第二次错。早先进程是"先粒子、后回血"，
  粒子那一步一旦抛异常整个任务当场死掉 —— 表现就是
  **"烟还在飘（前几帧已发出），但回血永远不触发"**。
  现在的顺序与保护是：
  1. **回血放最前面**执行；
  2. 回血与粒子各自 `try/catch(Throwable)`，互不牵连；
  3. 异常只打印一次，粒子异常时退化成一个点撒一把主粒子。
- **回血模型**：配置语义是"每秒回多少血"，实际分批结算，
  单次量 = `amount-per-second × interval-ticks ÷ 20`（见
  `ConfigManager#getSmokeHealPerInterval`）。改间隔不改变总回复量。
- **玩家回血直接遍历 `world.getPlayers()`**，不依赖附近实体查询的边界计算；
  非玩家生物才走 `getNearbyEntities`。
- **不要给已倒地的生物 setHealth**：`getHealth() <= 0` 时必须跳过，
  否则等于把它"奶活"或直接杀死。
- **兜底与限额**：投掷模式 `PROJECTILE_EXPIRY_TICKS = 200` 超时会补一团烟；
  实体被外部清掉则只丢记录**不补烟**。烟雾云上限 `MAX_CLOUDS = 32`。
- **冷却挂在 `Material` 上**（`player.setCooldown(SNOWBALL, ticks)`），
  所以冷却期间普通雪球也扔不出去——这是刻意的。

## 6. ProtocolLib 软依赖实现要点

- `plugin.yml` 声明 `softdepend: [ProtocolLib]`，保证它先于本插件启用。
- 分层设计：
  - `compat/ZoomProvider.java` —— 接口，**不引用任何 ProtocolLib 类型**
  - `compat/ProtocolZoom.java` —— 唯一 import ProtocolLib 的类
  - `compat/ProtocolBridge.java` —— 不 import ProtocolLib；检测插件是否存在，
    存在才在 `try { new ProtocolZoom(...) } catch (Throwable)` 里触发类加载
- JVM 惰性加载类，所以 ProtocolLib 缺失时 `ProtocolZoom` 永远不会被解析，
  不会抛 `NoClassDefFoundError`。必须用 `catch (Throwable)` 而非
  `catch (Exception)`：类加载失败抛的是 `NoClassDefFoundError` /
  `ExceptionInInitializerError`，都是 `Error` 的子类。
- 变焦原理：改写发给客户端的 `Abilities` 数据包里的 `walkSpeed`。
  1.20.1 客户端计算视野系数为 `(移动速度属性 / walkSpeed + 1) / 2`，
  而该字段在多人客户端上**除了影响视野没有其它用途**。
  反解得 `walkSpeed = 移动速度 / (2 / 倍率 - 1)`；
  倍率 > 2.0 时结果为负值，这是正常的（客户端只拦 `0 / NaN / Infinite`）。
- 状态安全：拦截 `ABILITIES` 包时**先缓存原始值再改写**，服务端始终认为
  玩家是原版状态；退出瞄准 / 跨世界 / 插件卸载时重新下发缓存的原值还原。
  用 `sendServerPacket(player, packet, false)` 发送，避免触发自己的监听器
  污染缓存。
- 若 `Abilities` 包结构与预期不符（boolean < 4 或 float < 2），
  只打印一次警告并停用变焦，绝不写出错误的包破坏玩家的飞行/创造模式状态。

## 7. 视角所有权约定（重要）

**`RecoilManager` 是玩家 yaw / pitch 的唯一所有者。** 后坐力、开火抖动、
受击抖动都会写视角，必须集中在一处，否则互相覆盖且"玩家主动压枪"的检测会失效。

内部模型：`实际角度 = 真实角度 + 抖动偏移`。每 tick 先从当前角度扣掉抖动偏移
得到真实角度 → 在真实角度上做后坐力恢复 → 重新掷抖动偏移 → 写回。
`lastAppliedPitch` 记录的是**未叠加抖动**的真实角度，用于判断玩家是否在手动压枪。

## 8. 无敌帧处理要点

- 配置项 `settings.invulnerability-reduction`（默认 `0.5`）：
  - `0.0` = 完全原版，不做处理
  - `0.5` = 免疫窗口 10 tick → 5 tick（默认）
  - `1.0` = 完全没有无敌帧（旧行为，偏超模）
- 原版判定要求 `invulnerableTime <= 10` 才生效，所以免疫窗口是 10 tick。
- 实现：受击后 `setNoDamageTicks(threshold + windowTicks)`，其中
  `threshold = maximumNoDamageTicks / 2`，`windowTicks = round(threshold × (1 - reduction))`。
  结果永远不会超过原版 `maximumNoDamageTicks`，只会更早解除免疫。
- **不动** `maximumNoDamageTicks`，因此其它伤害来源（摔落、其它生物、其它插件）
  的无敌帧行为不受影响。
- 兼容旧配置：`settings.ignore-invulnerability: true` 等价于 `reduction = 1.0`。

## 9. 关键文件

| 文件 | 职责 |
|---|---|
| `GunSystem.java` | 主类：初始化顺序、监听器注册、重载、周期任务（状态维护 + ActionBar） |
| `config/ConfigManager.java` | 配置解析与兜底 |
| `compat/ZoomProvider.java` | 变焦接口（不含 ProtocolLib 类型） |
| `compat/ProtocolZoom.java` | 真实 FOV 变焦实现（唯一引用 ProtocolLib） |
| `compat/ProtocolBridge.java` | 软依赖检测与降级 |
| `weapon/GunType.java` | 枪械类型枚举与默认值（含默认变焦/抖动倍率） |
| `weapon/Gun.java` | 枪械数据：伤害/衰减/穿透/换弹/变焦/Lore/**弹药来源** |
| `weapon/GunManager.java` | 物品构建、弹匣 PDC、冷却与换弹状态 |
| `weapon/RecoilManager.java` | **视角唯一所有者**：后坐力、压枪、开火抖动、受击反馈 |
| `weapon/AimManager.java` | 瞄准状态、FOV 变焦调用、缓慢效果 |
| `shield/ShieldState.java` | 盾牌状态枚举：收盾 / 举盾 / 架盾 |
| `shield/ShieldManager.java` | **盾牌核心**：物品、耐久、方向判定、移速修饰符、盾击 |
| `explosive/ExplosiveManager.java` | **榴弹枪**：TNT 投射物、撞击引爆、爆炸控制 |
| `smoke/SmokeManager.java` | **烟雾弹**：物品构建、右键投掷拦截、烟雾云粒子与范围内回血 |
| `bullet/BulletManager.java` | 子弹构建与统计（含原版物品弹药统计/扣除） |
| `listener/ShootListener.java` | 开火、F 键、状态清理、爆炸投射物分支 |
| `listener/ReloadListener.java` | 换弹流程与进度条（兼容原版物品弹药） |
| `listener/CraftListener.java` | 配方注册、盾牌"新造/修复"产物判定、烟雾弹产出 |
| `listener/ShieldListener.java` | 盾牌按键、方向性减伤、原版举盾屏蔽、清理 |
| `task/FireTask.java` | 射线检测、伤害、命中反馈、触发开火抖动 |
| `command/GunCommand.java` | `/gun` 命令与 Tab 补全 |
| `util/ItemUtil.java` | 物品 PDC 读写（含盾牌耐久、烟雾弹标记） |
| `util/MessageUtil.java` | 颜色代码与占位符替换 |
| `util/TextUtil.java` | 字符串 → Adventure Component |
| `resources/config.yml` | 全部可配置项（十一段） |
| `resources/plugin.yml` | 命令、权限、softdepend 声明 |

## 10. 构建命令

```powershell
$env:JAVA_HOME="C:\Program Files\Java\jdk-21.0.12.1"
& "C:\Users\minec\Documents\Minecraft-Work\scripts\build-gunsystem.cmd"
```

等价于手工执行（工作区重构后的新路径）：

```powershell
& "C:\Users\minec\Documents\Minecraft-Work\tools\maven\apache-maven-3.10.0\bin\mvn.cmd" -B -ntp `
  "-Dmaven.repo.local=C:\Users\minec\Documents\Minecraft-Work\tools\repos\m2repo" `
  "-Dfile.encoding=UTF-8" `
  -f "C:\Users\minec\Documents\Minecraft-Work\plugins\GunSystem\pom.xml" clean package
```

> `pom.xml` 里 ProtocolLib 的 `systemPath` 指向
> `${project.basedir}/../../server/ProtocolLib.jar`（即 `server/ProtocolLib.jar`）。
> 工作区移动过目录结构，这个路径如果对不上会直接 **BUILD FAILURE**，
> 报错是 `Could not find artifact com.comphenix.protocol:ProtocolLib`。

## 11. 注意事项

- 用户明确表示不需要助手进行游戏内测试，只需构建通过。
- **不要加入 NBT-API、NMS 或反射。** ProtocolLib 现在是**可选软依赖**，
  仅用于 FOV 变焦；新增对它的任何调用都必须走 `ProtocolBridge`，
  绝不能从其它类直接 import ProtocolLib，否则没有 ProtocolLib 的服务器会崩。
- 不要通过传送实现后坐力；后坐力只能修改玩家视角。
- **所有视角修改必须走 `RecoilManager`**，不要在别处直接 `setRotation`。
- **所有调试输出必须走 `GunSystem.debug(String)`**，不要直接
  `getLogger().info("[Debug] ...")`。`debug()` 是唯一的出口，它同时负责
  控制台 + 仅发给 `gunsystem.admin` 玩家；直接调 `getLogger` 会绕过权限过滤。
- **换弹计时必须用服务器 tick，不能用 `System.currentTimeMillis()`。**
  换弹的执行者是 `ReloadListener.ReloadTask`，它每 tick 累加一次 `elapsed`。
  如果 `GunManager` 的截止时间用墙钟毫秒，两者在 TPS < 20 时就会脱节
  （16 TPS 时 1 tick = 62.5ms）：墙钟先到期 → 任务被误判成"已被外部取消"而中止
  → **换弹白做**。这个坑已经踩过一次（TPS 16~19 时换弹大概率无效）。
  现在用 `reloadUntilTick`（tick 截止）+ 任务以 `elapsed` 为准，并给截止时间留 1 tick 余量。
  后续新增任何"计时类"状态，务必与它的执行者使用同一种时间源。
- **`/gun reload` 里必须用 `stop()` 而不是 `clearAll()` 去重启动周期任务。**
  `RecoilManager` / `ExplosiveManager` / `SmokeManager` 的 `start()` 都有
  「`task != null` 就直接 return」的防重复启动判断，而
  `BukkitScheduler#cancelTasks()` 只是取消了定时器，**不会**把 manager 内部的
  `task` 字段置空。所以「`clearAll()` + `start()`」会让 `start()` 直接返回，
  重载之后压枪 / 榴弹撞击检测 / 烟雾云全部**静默失效**（不报错、不提示）。
  正确写法是 `stop()` + `start()`，因为 `stop()` 会把 `task` 置空并顺带清理状态。
  这个坑是加重烟雾弹时发现并修掉的，之前一直存在。
- **烟雾弹相关**：投掷必须无条件 `setCancelled(true)`（否则原版会多吐一个真雪球）；
  回血不要作用在 `getHealth() <= 0` 的生物上；粒子按层批量发送，不要逐粒子调用。
- **不要移除 `ShieldListener` 里的两道"屏蔽原版举盾"防线**，否则战术盾牌会退化成
  原版的正面 100% 免疫，方向性减伤与耐久机制全部失效。
- **盾牌改移速只能用 `AttributeModifier`**，不要改用缓慢药水效果（会和瞄准打架）。
- 附魔系统已按用户要求**整体移除**（相关三个类与铁砧监听器均已删除），
  不要再重新引入。
- `ConfigManager` 使用 `copyDefaults(true)`，只补充缺失键、不覆盖已有值。
  服务器上装了旧版本时，需要删除 `plugins/GunSystem/config.yml` 后重启，
  或手动把新增的 `zoom` / `camera` / `shield` 段、`recipes.tactical_shield`
  与各枪的 `zoom` / `shake-multiplier` 粘进去。
- `pom.xml` 里 ProtocolLib 用 `system` scope（不能用 `provided` + `systemPath`，
  Maven 会直接报错），因此构建时会打印两条 deprecation 警告，属预期。
- 变焦倍率 > 2.0 会使用**负的 walkSpeed**，这是 1.20.1 客户端的正常机制，
  不要"修正"成正值（正值在数学上无法实现 2 倍以上的变焦）。
- 用户偏好：中文说明 + 表格、如实说明哪些部分**没有**经过实机验证、
  由用户自行测试。
