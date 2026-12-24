# GUI 叠加与关键帧标注

## 先看六秒示例

在开阔处进入世界，运行 `/director preview overlay_demo`。镜头朝南，背包从侧面转入，金色圆圈和箭头指向合成结果栏，右侧说明牌跟随相机朝向，底部字幕固定在屏幕上。按 **F8** 暂停并拖动时间轴，**Esc** 收起面板，**F9** 停止。这个示例随模组提供，单装 Director 即可。

- [完整镜头 JSON](common/src/main/resources/assets/director/shots/overlay_demo.json) 可以复制到游戏实例的 `config/director/shots/`。先把副本里的 `id` 改成 `my_overlay`，执行 `/director data` 和 `/director preview my_overlay`。
- 在安装了 KubeJS 的客户端，把 [overlay.js](examples/overlays/overlay.js) 放进 `kubejs/client_scripts/director/`。执行 `/director reload` 再预览 `overlay_demo`，第 1.2 秒起右上角会出现脚本添加的标注。此命令会重跑全部客户端脚本。需要自动更新时使用 `/director watch on`，结束用 `/director watch off`。
- 用 `/director export overlay_demo 24` 输出 144 张 PNG。配置 FFmpeg 后也可以用 `/director movie overlay_demo 24 cpu` 直接输出 MP4。F8 面板、聊天和实际打开的菜单会暂停逐帧输出，拍摄画布不会。

## 拍自己的 GUI

### 先把已有菜单拍进画面

1. 输入 `/director gui grab console`，然后正常右键机器，打开要展示的菜单。程序会把下一个有效界面单独绘制一次。等聊天提示已抓取，关闭菜单。
2. 把下面的文件存为 `config/director/shots/machine.json`。执行 `/director data`，再执行 `/director preview machine`。
3. 调整 `at`、`rotation` 和 `width`。抓取画面保持原宽高比，在画布中等比居中。要标出某个准确槽位，建议把 `canvas` 设为抓取时的 GUI 逻辑尺寸，或设为等比例的缩小尺寸。

```json
{
  "id": "machine",
  "keys": [
    {"t":0, "position":[0,1.6,0], "yaw":0, "pitch":0, "fov":60},
    {"t":5, "position":[0.5,1.7,0.4], "yaw":6, "pitch":0, "fov":52}
  ],
  "overlays": [{
    "gui":"grab:console", "space":"anchor", "at":[0,1.9,5],
    "canvas":[480,270], "width":7, "rotation":[-24,4,2],
    "duration":5, "fadeIn":0.3, "fadeOut":0.4,
    "motion":[{"t":0,"scale":0.65},{"t":0.8,"scale":1}],
    "draw":[
      {"type":"arrow","from":[385,45],"to":[285,110],"stroke":2,"color":"#FFD166","delay":1,"reveal":0.5},
      {"type":"text","at":[385,25],"align":"center","text":"输出槽","shadow":true,"delay":1.5}
    ]
  }]
}
```

抓取结果是本次世界会话中的静态图，适合需要真实容器或服务端同步的菜单。再次使用同名抓取即可替换。用 `/director gui list` 查名称，`/director gui clear` 取消待抓取并清空图片。离开世界或切换维度后要重新抓取。只抓取准备公开展示的界面。只绘制 Screen 本体，鼠标悬浮提示和其他模组单独绘制的 HUD 可能不会出现。

### 让脚本创建会更新的界面

在 KubeJS 客户端脚本中注册返回新 `Screen` 的工厂。以下片段可单独使用，和示例脚本二选一，避免重复注册 `gear`。

```js
Director.registerGui('gear', () => {
  const Inventory = Java.loadClass('net.minecraft.client.gui.screens.inventory.InventoryScreen')
  return new Inventory(Client.player)
})

Director.overlay('reveal', 0, JSON.stringify({
  gui: 'gear', space: 'screen', at: [1450, 480],
  width: 770, canvas: [256, 192], rotation: [-28, 5, 0],
  perspective: 1050, duration: 3, fadeIn: 0.3, fadeOut: 0.3
}))
```

执行 `/director reload` 后，`/director gui open gear` 会打开可操作的正常菜单。执行 `/director preview reveal` 会把同一工厂创建的另一个界面放到画面右边。也可以直接用内置的 `"gui":"inventory"` 展示背包。创造模式下，拍摄画布显示生存背包，正常打开时仍遵循原版的创造栏逻辑。

从已有的 KubeJS 客户端事件回调调用 `Director.openGui('gear')`。例如下面的可选脚本在玩家手持望远镜时打开一次内置背包，切换到其他物品再切回来可再次触发。

```js
let holdingSpyglass = false
ClientEvents.tick(event => {
  const player = Client.player
  const held = !!player && player.mainHandItem.id === 'minecraft:spyglass'
  if (held && !holdingSpyglass && !Client.screen) Director.openGui('inventory')
  holdingSpyglass = held
})
```

Java 客户端事件可以调用 `director.Studio.openGui("inventory")`。实际交互界面在客户端线程打开，录制期间禁止打开。请勿在脚本重载的顶层直接调用 `openGui`。

离屏工厂应只创建客户端视图。Director 调用 `init` 和 `render`，不会切换当前菜单、模拟点击、发送容器操作、调用 `tick` 或执行容器的关闭流程。画布离开画面后实例可能被释放，工厂应允许重复创建。使用自带帧缓冲、强制切屏或依赖真实菜单生命周期的界面优先尝试抓取。动态界面可以读取当前玩家数据，其内部动画与数据不会随镜头倒带。需要完全一致的内容时使用抓取图。

## 在指定关键帧画标注

`Director.overlay(镜头编号, 关键帧下标, JSON字符串)` 可追加到内置、文件或 `Director.submit` 提交的原始镜头。下标从 **0** 开始。可以重复调用，后添加的层盖在前面。脚本注册在重载时完成，显示时机由时间轴决定。

```js
Director.overlay('overlay_demo', 1, JSON.stringify({
  duration: 3, fadeOut: 0.4,
  draw: [
    {type:'text', at:[240,25], text:'二级发动机点火', size:15,
     align:'center', color:'#FFFFFF', shadow:true, reveal:0.7},
    {type:'path', points:[[240,45],[280,45],[305,89]], stroke:1.5,
     color:'#78FFE0', delay:0.5, reveal:0.6},
    {type:'circle', at:[306,104], radius:14, stroke:2,
     color:'#FFCA55', delay:1.1, reveal:0.4}
  ]
}))
```

也可以把同一个对象放进镜头根部的 `overlays` 数组，或任意 `keys[i].overlays` 数组。根部的 `start` 从镜头开头算，关键帧内和脚本追加的 `start` 从该关键帧算。绘制顺序依次为根部、各关键帧、脚本追加。每层先画 GUI，再按 `draw` 顺序画标注。最后一个镜头关键帧通常是导出区间的右端点，要让标注出现在成片里，请给它预留显示时间。

### 坐标、比例和透视

| 字段 | 用法 |
|---|---|
| `space: "screen"` | 默认。以 1920 × 1080 为设计区域，左上角为原点，X 向右、Y 向下。`at` 是中心，默认 `[960,540]`。宽屏或窄屏下整体等比居中。 |
| `space: "anchor"` | `at: [x,y,z]` 是相对当前镜头锚点的偏移，单位为格。未指定锚点时使用开拍时的玩家位置。 |
| `space: "world"` | `at: [x,y,z]` 是绝对世界坐标。两种世界模式都跟随实际导演相机的视野、位置和横滚。它们是前景标注，会透过方块显示。 |
| `rotation` | `[yaw,pitch,roll]`，单位为度，绕画布中心旋转。世界模式默认正面朝北，相机朝南时能正读。背面会镜像。可设 `billboard:true` 先面向相机，再叠加局部旋转。 |
| `width`、`scale` | 宽度按画布比例决定高度。屏幕模式单位为设计像素，默认画布宽的 4 倍。世界模式单位为格，默认 4 格。`scale` 是额外等比倍率，默认 1。 |
| `perspective` | 屏幕模式的虚拟镜头距离，默认 1600。数值越小，倾斜时近大远小越明显。世界模式直接用相机 FOV 和距离。 |
| `canvas` | 局部逻辑宽高，默认 `[480,270]`，各 16 到 1024。文字、线段和 GUI 共用这个坐标系。画布左上角为 `[0,0]`，中心为宽高的一半。 |
| `resolution` | 离屏像素倍率，可选 1 到 4，默认随输出高度自动选取。提高它可改善放大后的细节，不改变字体布局。单层最多 8,388,608 像素。 |

例如，屏幕画布宽 480、显示宽 1920、文字 `size:12`，在 1080p 画面中对应约 48 像素行高。改变游戏 GUI 缩放不会改变这个比例。中文字形沿用当前游戏字体和资源包。原版背包建议至少用 `[256,192]`，避免裁掉槽位。

### 时间与动画

全部时间单位为秒。`start` 默认 0，`duration` 默认持续到镜头结束，结束时刻不再显示。`fadeIn` 和 `fadeOut` 控制淡入淡出，使用淡出需显式指定时长。`opacity` 为 0 到 1。

`motion` 是按 `t` 递增的动画关键帧数组，时间从叠加层开始算。支持 `offset`、`rotation`、`scale`、`opacity` 和 `ease`。偏移相对初始中心，屏幕用两个数，世界用三个数。旋转和缩放是当前值，省略字段沿用前一个值。前一帧的 `ease` 决定到下一帧的插值，可用 `smooth`、`linear` 或 `hold`。角度可从 0 连续写到 360。剪辑工程会按素材时间取样，支持暂停、跳转、倒放、速度曲线和轨道过渡。

### 绘制指令

所有指令支持 `color`（`#RRGGBB` 或 `#AARRGGBB`）、`delay`（出现延时）、`reveal`（逐步绘制时长）。非文字图形支持 `stroke`，默认 1。

| type | 必需参数 | 可选效果 |
|---|---|---|
| `text` | `at`、`text` | `size` 默认 12，`align` 可用 left、center、right，`shadow` 加阴影。支持换行和逐字显示。 |
| `line`、`arrow` | `from`、`to` | 沿线绘制，箭头跟随前端。 |
| `path` | `points`，2 至 256 个二维点 | 按实际路径长度逐段展开。 |
| `rect` | `from`、`to` 两个对角 | 默认描边，`fill:true` 填充，可做背景或进度条。 |
| `circle` | `at`、`radius` | 从圆顶顺时针画圈。 |

每个原始镜头最多 256 层，同一时刻最多 64 层，每层最多 128 条绘制指令和 128 个动画关键帧。抓取缓存上限为 8 张、合计约 1200 万像素。发生超限时优先缩小画布或降低倍率。错误的字段、时间、颜色或关键帧下标会在重载时拒绝整批镜头，保留原版本。缺失的抓取图和无法创建的 GUI 会在实际显示时报告。
