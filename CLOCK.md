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
| `/director clock auto` | 默认模式。私人集成服务器锁定游戏时间，多人及开放局域网时仅固定摄影机时间 |
| `/director clock fixed` | 要求私人单人世界。连接远程服务器、已开放局域网或有其他玩家时拒绝开始 |
| `/director clock camera` | 保持游戏时间原样，仅按帧号采样运镜，适合外部模拟器已经控制世界的场景 |

回放场景优先使用回放时间轴。拍摄期间保留原始单人世界，按输出帧时间从回放中读取场景。多种时钟都不会在结束时回滚已经发生的游戏事件。普通预览使用实时播放，切换录制时间只影响下一次导出。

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
| `track hull 42` | 采用兼容 IA 火箭的模型局部坐标 | 同时跟随船体的俯仰、偏航和横滚 |

`ride` 和 `hull` 都把镜头的局部位置与方向转换到世界坐标。前者适合骑手、车头或头盔机位，后者用于能提供 `renderLocalToWorld(Vec3,float)` 的 IA RocketEntity 与 HvRocketEntity。只有绑定此模式时才查询已加载实体的公共接口，无需给 Director 安装 IA 前置。对不支持的载具使用 `ride` 或 `lock`。

例如 C-20 的舱内镜头可以放进 `config/director/shots/c20_panel.json`。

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

## 调试

- `sequence.txt` 中的 `clock=fixed-20tps`、`clock=camera-only`、`clock=replay` 分别对应固定步长、仅机位与回放时钟。
- 固定步长录制结束时会校验 `serverTicks` 与 `clientTicks`。两者应均为 `1 + floor((frames - 1) × 20 / fps)`。例如 30 FPS、300 帧时，两侧各执行 200 刻。
- `tests/FrameClockTest.java` 验证 1 至 60 FPS 共 216000 个采样点、两线程握手、重复请求、未完成提交和非法帧率。
- `tests/TrackingTest.java` 在映射后的游戏客户端类路径上运行，无需打开游戏窗口，覆盖五种跟踪模式、垂直方向、航向环绕和船体横滚。
