# 固定步长拍摄与实体跟踪

在私人单人世界的聊天框里执行以下命令，先用一个内置镜头拍摄附近的动物或矿车。找到列表中目标的编号，示例中的 42 需要换成实际数字。

```mcfunction
/director clock auto
/director track targets
/director track lock 42
/director preview canopy
/director stop
/director movie canopy 30 auto
```

完成后在实例目录的 `director/movies/<镜头编号>-<时间>/sequence.txt` 查看时钟、采样频率和跟踪对象。目录出现 `complete` 才表示正常完成。PNG 输出使用相同的时间规则。执行 `/director track off` 可以恢复原来的锚点运镜。

## 录制时间

| 命令 | 行为 |
| --- | --- |
| `/director clock` | 查看当前偏好 |
| `/director clock auto` | 默认模式。私人集成服务器锁定游戏时间，多人或开放局域网时按[实时画面](LIVE.md)录制 |
| `/director clock fixed` | 要求私人单人世界。连接远程服务器、已开放局域网或有其他玩家时拒绝开始 |
| `/director clock camera` | 私人单人中仅按帧号采样运镜，适合外部模拟器已经控制世界的场景；多人及开放局域网时仍按实时画面录制 |

回放场景优先使用回放时间轴。拍摄期间保留原始单人世界，按输出帧时间从回放中读取场景。普通预览使用实时播放，切换录制偏好只影响下一次镜头导出。拍摄中开放局域网会释放固定时钟并中断原任务，重新开始时按新的世界类型选择时钟。

只想录下自己看到的游戏画面，用 [`/director live`](LIVE.md)，无需选择镜头。它按实际游戏渲染帧采集，无帧率上限。多人镜头导出则把指令中的 fps 作为上限，按经过的实际时间运镜，掉帧时保留帧间隔。两者都不会控制服务器时间。下列固定步长规则只适用于私人单人世界的固定时钟。

1. 对正常 20 TPS 世界，第 `i` 帧时间为 `i / fps` 秒。由整数商计算需要推进到的逻辑刻，由余数计算 `partialTick`。首帧先推进一刻，使前后两个位置都可供插值。
2. 集成服务器与客户端一次只交接一刻。服务器完成后客户端才处理对应的游戏更新。当服务器繁忙时，客户端继续处理事件，等待期间不输出重复画面。没有改变服务器线程的调度频率。
3. 60 FPS 的一个刻区间输出三个采样。低于 20 FPS 时，客户端分步执行多个逻辑刻，达到目标时才导出下一帧。每个渲染循环最多消费一刻，避开客户端积压超过十刻时的裁剪。
4. 进入菜单或出现资源重载界面时暂停采集。已放行的一刻可能在这期间结束，恢复后按原计划消费。可以用 `/director pause`、`/director resume` 暂停和继续。F9 或 `/director stop` 会中断任务并恢复时间。切换世界、退出、目标消失、编码失败和渲染尺寸异常也会清理状态。
5. 固定步长约束游戏刻和镜头。自行读取系统时间的光影动画、其他模组的后台线程和网络到包顺序仍可能变化。请保持默认 20 TPS，避免同时启用其他改写游戏时间的功能。长时间无响应时会释放对集成服务器的限制。

## 实体机位

`/director track` 查看当前绑定。可省略目标并在准星直接指向实体时执行，也可以使用 `self` 或实体的数字 ID。列表里编号前的 `#` 不需要输入。每次录制固定一个跟踪模式。使用同一镜头前后切换跟踪模式可以安排多个独立机位。

| 命令 | 摄影机位置 | 观察方向 |
| --- | --- | --- |
| `track look 42` | 保持镜头原来的世界锚点 | 追踪目标的高度中点 |
| `track follow 42` | 镜头偏移加到实体原点 | 沿用关键帧 |
| `track lock 42` | 随实体平移 | 持续注视目标的高度中点 |
| `track ride 42` | 以眼睛为原点，随视线旋转 | 相对实体的视线 |
| `track hull 42` | 采用载具提供的模型局部坐标 | 同时跟随船体的俯仰、偏航和横滚 |

`ride` 和 `hull` 都把镜头的局部位置与方向转换到世界坐标。前者适合骑手、车头或头盔机位，后者使用下文的 `VehicleCamera` 接口或适配器。没有适配器时可使用 `ride` 或 `lock`。

Director 无需安装 Immersive Astra（IA）。只有绑定 `hull` 时才查询已加载的 IA 实体的公共方法：

- Forge 1.20.1：`RocketEntity` 和 `HvRocketEntity` 使用 IA 的 `renderLocalToWorld(Vec3, float)`。
- NeoForge 1.21.1：`RocketEntity` 按渲染器的方式将 `attitude()` 旋转叠加到插值后的实体原点，只跟随船体，不跟随舱门等独立动画。普通 `FlightRocket` 的模型原点受资源包中的部件清单、分级以及发射台高度影响，未提供对应的公共变换，暂不内置适配。

例如 Forge IA C-20 的舱内镜头可以放进 `config/director/shots/c20_panel.json`。

```json
{
  "id": "c20_panel",
  "curve": "smooth",
  "keys": [
    {"t": 0, "position": [0, 2.58, -0.4], "target": [0, 2.05, 1.30], "fov": 61},
    {"t": 3, "position": [0, 2.58, -0.4], "target": [0, 2.16, 1.30], "fov": 61}
  ]
}
```

使用 `/director data` 重读文件，选定 C-20 后执行 `/director track hull 42` 和 `/director preview c20_panel`。此示例按当前 IA C-20 模型布置。其他载具需要调整相对位置。绑定同时检查 ID 和 UUID，目标卸载后停止拍摄。实体跟踪不会主动请求远处区块或转移玩家，穿越维度后需重新选定目标。

## Java 载具接入

使用对应加载器和游戏版本的 Director 开发依赖。下例是随偏航转动的简化载具基类，适合已经依赖 Director 的模组。实际接入请使用自己渲染器的旋转、插值和模型原点。

```java
import director.VehicleCamera;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.level.Level;
import net.minecraft.world.phys.Vec3;

abstract class CameraVehicle extends Entity implements VehicleCamera {
    protected CameraVehicle(EntityType<?> type, Level level) {
        super(type, level);
    }

    @Override
    public Vec3 renderLocalToWorld(Vec3 local, float partialTick) {
        Vec3 origin = tickCount == 0 ? position()
                : new Vec3(xOld, yOld, zOld).lerp(position(), partialTick);
        float yaw = (float) Math.toRadians(getViewYRot(partialTick));
        return origin.add(local.yRot(-yaw));
    }
}
```

若 Director 是可选依赖，把注册放进单独的客户端兼容类，确认 Director 和载具模组都已加载后再调用。下面以矿车为例，演示只跟随平移的机位；要跟随轨道倾斜和摇摆，需换成对应的模型变换。

```java
import director.VehicleCamera;
import net.minecraft.world.entity.vehicle.Minecart;

final class CartIntegration {
    static VehicleCamera.Registration install() {
        return VehicleCamera.register(Minecart.class,
                (cart, local, partialTick) -> cart.getPosition(partialTick).add(local));
    }
}
```

- 在客户端初始化时注册一次，跨世界和资源重载有效。直接实现接口优先，其次是当前类或最近父类的注册，最后才是内置 IA 适配。重复注册同一类会抛出 `IllegalStateException`。
- 需要卸载时，对 `install()` 返回的句柄调用 `close()`。注册和注销从下次绑定起生效；要立即切换，请先 `/director track off` 再重新绑定。回调只使用传入的实体，不要捕获玩家、世界或某次加载的实体。
- 局部坐标以方块为单位，+Y 向上，零偏航和零俯仰时朝 +Z。返回绝对世界坐标。每次采样会在客户端线程用同一 `partialTick` 转换原点、镜头位置、前方和上方四个点。对四个点使用相同的刚体变换，不要在回调中推进动画。回调异常、无效坐标或方向退化会解除绑定并停止拍摄。

## 调试

- `sequence.txt` 中的 `clock=fixed-20tps`、`clock=camera-only`、`clock=replay`、`clock=live` 分别对应固定步长、仅机位、回放时钟与实时录制。
- 固定步长录制结束时会校验 `serverTicks` 与 `clientTicks`。两者应均为 `1 + floor((frames - 1) × 20 / fps)`。例如 30 FPS、300 帧时，两侧各执行 200 刻。
- `tests/FrameClockTest.java` 覆盖 1 至 60 FPS 下每种帧率的最长输出、两线程握手、重复请求、未完成提交和非法帧率。
- `tests/TrackingTest.java` 在映射后的游戏客户端类路径上运行，无需打开游戏窗口，覆盖五种跟踪模式、垂直方向、航向环绕、船体横滚、适配器注册与注销及无效坐标。实际载具模型对齐需在安装对应模组的客户端中验证。
## Cross-dimension live handoff

`/director live` preserves its frame sequence during a client dimension change and updates the render world in place. Entity tracking also rebinds by UUID when a vehicle is recreated with a new numeric ID. Use live capture for a one-take flight; a JSON shot remains bound to one client level.
