# 用 KubeJS 给虚拟玩家和生物排戏

在**未开放局域网的私人单人存档**里安装 Director、对应版本的 KubeJS 和它的前置。运行 `/director mode` 确认当前模式。表演由本机集成服务器按逻辑刻推进，演员使用独立身份，客户端负责外观和动作。多人、局域网和正在播放的离线回放都不能开演。

## 第一场戏：走到机器旁，换工具，伸手操作

把 [workshop.js](examples/actors/workshop.js) 放进实例的 `kubejs/client_scripts/director/`。示例用绝对世界坐标：地板顶面 Y=64，打粉机位于 (8,64,8)，前方有一条过道，拉杆位于 (11,64,8)。换到自己的工厂时先改坐标、玩家名和道具。只想试一个角色，可以直接用下列脚本替代示例：

```js
const scene = Director.scene("shift")
const tech = scene.player("worker", "Steve", 4.5, 64, 11.5)
tech.slot(0, "minecraft:iron_pickaxe", 1)
    .slot(1, "minecraft:golden_pickaxe", 1)
    .select(0).switchAt(16, 1)
    .offhand("minecraft:torch")
    .walkNear(8, 64, 8, 3.5)
    .lookAt(8.5, 64.5, 8.5).waitTicks(12)
    .sneak(true).rightClick(8, 64, 8).waitTicks(12).sneak(false)
```

```mcfunction
/director reload
/director actors list
/director actors play shift
/director actors
```

使用完整示例时，场景名为 `workshop`，主角名为 `operator`。想用镜头跟拍，等角色出现后执行 `/director actors track operator`、`/director preview reveal`。结束时分别用 `/director stop` 停止镜头、`/director track off` 解除跟踪、`/director actors stop` 撤去演员。

- 每个场景有一条独立时间轴，角色同时开演，各自按声明顺序执行动作。正常 20 TPS 下 20 刻是 1 秒。`waitTicks` 从上一步完成开始等；`at` 等到场景的绝对刻数，错过就立即继续。`switchAt` 独立于行走或等待队列，在指定刻开始时切换。
- `/director actors pause` 与 `/director actors resume` 控制表演。队列结束后演员保留在最后的位置，直到 `/director actors stop`。换维度、离开世界、开放局域网、目标卸载或执行失败会结束表演。
- `/director reload` 会重载全部客户端脚本。脚本只登记场景，重载本身不会开演。开演时固定该版动作，修改后需停演再开演。只提交演员场景也可重载，无须另交镜头。脚本内可用普通 JS 变量、循环和函数生成多名演员的动作。

## 右键：表演与真实交互

**默认只表演。** `rightClick` 让演员转向目标并挥手，机器和拉杆都不会收到实际使用请求。只有在脚本里对这个场景显式调用 `enableInteractions()`，并用命令开演，才会使用独立的 Forge / NeoForge FakePlayer 执行右键。

```js
const power = Director.scene("power").enableInteractions()
power.player("tech", "Steve", 11.5, 64, 10.5)
     .waitTicks(10).rightClick(11, 64, 8)
     .waitTicks(15).gesture(8, 64, 8)
```

上例会真的拨动可达的拉杆，随后仅表演一次指向机器的动作。`gesture` 始终不点击。真实右键会核验私人单人状态、世界边界、已加载区块、视线与触及距离（方块命中点最多 4.5 格）。动作结果可通过 `/director actors` 查看。目标模组可以拒绝假玩家；机器接受点击不代表有人能看见或操作它的 GUI，虚拟玩家打开的菜单会关闭。道具来自脚本，不从本地玩家背包扣除。真实交互造成的方块、物品和机器变化会保存在存档中，停演不回滚。

## 场景和角色接口

| 方法 | 用途 |
|---|---|
| `Director.scene(id)` | 建立场景。场景、角色名为 1–48 个小写字母、数字、下划线或短横线。 |
| `scene.player(role, name, x, y, z)` | 用玩家名创建虚拟演员；坐标为脚的位置。 |
| `scene.mob(role, entityId)` | 绑定已加载的真实生物，可从 `/director track targets` 查 ID。不能绑定真人。 |
| `scene.nearestMob(role, type, x, y, z, radius)` | 在指定点周围按注册名选择最近的生物，例如 `minecraft:villager`；半径最大 32 格。 |
| `scene.enableInteractions()` | 仅该场景的虚拟玩家可以真实使用物品、方块或与生物交互。 |

真实生物和虚拟玩家要分清：`mob` 与 `nearestMob` 会直接改变现有生物的走位、朝向和装备，停演后不会复原；原有 AI 仍有可能影响走位。需要纯表演时用 `player`。同一场景最多 16 个角色，单角色最多 1024 个顺序动作，每刻最多 64 个连续动作，长序列用 `waitTicks` 分段。

| 角色方法 | 用途 |
|---|---|
| `walkTo(x,y,z,speed)`、`walkNear(x,y,z,speed)` | 走到脚坐标，或在目标方块附近找能看到它的站位。速度为 0.1–12 格/秒。 |
| `teleport(x,y,z)` | 切到已加载位置，不寻路。 |
| `lookAt(x,y,z)`、`face(role)`、`turn(yaw,pitch)` | 看向坐标、另一名角色或固定角度。朝向在执行该动作时计算。 |
| `sneak(on)`、`sprint(on)` | 切换潜行或疾跑姿态，走速由行走指令指定。 |
| `hold(item)`、`offhand(item)`、`equip(slot,item)` | 放入主手、副手或指定装备槽。槽名为 mainhand、offhand、head、chest、legs、feet。用 `minecraft:air` 清空。 |
| `slot(index,item,count)`、`select(index)`、`switchAt(tick,index)` | 虚拟玩家的 0–8 号快捷栏、即时选择和定时切换。 |
| `waitTicks(n)`、`at(tick)` | 相对等待与绝对时间，场景从第 0 刻开始，最大 72000。 |
| `swing()`、`swingOffhand()`、`gesture(x,y,z)` | 主手、副手挥动，或转向方块挥手。 |
| `rightClick(x,y,z)`、`rightClickOffhand(x,y,z)` | 虚拟玩家主手、副手对方块右键。 |
| `useItem()`、`interactWith(role)` | 虚拟玩家使用一次主手物品，或与 3 格内可见的已绑定生物交互。 |

地面寻路只检查已加载的方块和碰撞形状，单次目标最远 96 格、搜索预算 1536 个节点，支持绕障和一格台阶。不会自动开门、游泳或为角色加载远处区块。出现障碍时可拆成多个短路段。

## 皮肤、披风和重拍

第二个参数填写 1–16 位字母、数字或下划线组成的玩家名。角色保留独立 UUID，优先使用当前连接中同名玩家的外观，否则通过 Minecraft 的玩家档案和皮肤加载流程异步获取。模型、皮肤和披风取决于当前实例能解析出的资源，失败时显示游戏默认外观。无需在脚本中写 URL、令牌或皮肤文件；不同皮肤模组与认证注入的具体效果需在对应实例确认。

想多次重拍，在开演前执行 `/director replay record take 3`，结束后依次 `/director actors stop` 和 `/director replay stop`。按 [回放指南](REPLAY.md) 进入旁观模式，播放并定位。回放保存的是动作和可见装备，不会重跑脚本或第二次操作机器。只想录下当前玩家看到的画面，用 [实况录制](LIVE.md)。
