# 导演 · 初期技术研究

本文件保留最初的研究方案。当前版本的使用说明见 [项目首页](README.md)。目标是让作者在游戏中布置机位，用 KubeJS 修改镜头与节奏，再用相同的时间轴完成实拍、回放和离线输出。项目名为「导演」，暂用 `director` 作为开发命名空间。发布前需复核模组 ID 与命令重名。

研究时只有脚本热重载的**离线实验**和两版 KubeJS 适配源码。下文的指令、自动监听、渲染和回放属于当时的设计方案。

- [12 秒环绕镜头脚本](research/kubejs/client_scripts/director/orbit.js)
- [镜头数据和重载事务](research/common/director/ShotBank.java)
- [Forge 1.20.1 适配](research/forge/director/DirectorPlugin.java) · [NeoForge 1.21.1 适配](research/neo/director/DirectorPlugin.java)
- [实验复现](#复现实验) · [源码调研](#源码调研) · [开发次序](#开发次序)

## 第一条镜头

在世界里标一个锚点，让相机围绕它移动四分之一圈。起点离锚点 32 格，高 4 格。12 秒后上升到 12 格，视场角从 62° 收到 46°，始终看向锚点上方 2 格。这个例子可以拍一座城堡、一辆列车或一艘飞船。

剪辑时停在第 6 秒，改半径为 48 格。重载成功后仍在第 6 秒，按新轨迹计算机位。已经导出的前 6 秒不能和新轨迹混用，因此正式导出会固定整个任务使用的镜头版本。保留播放时间也不保证空间上的连续。预览时可用短暂的相机过渡，逐帧导出时严格采样。

### 计划中的操作

| 指令 | 作用 |
|---|---|
| `/director anchor set dock` | 记录当前世界与局部坐标原点 |
| `/director reload` | 手动调用客户端 KubeJS 的脚本重载流程，打印成功版本或失败原因 |
| `/director preview orbit dock` | 将镜头绑定到场景锚点并预览 |
| `/director seek 6s` | 定位剪辑时间，实况模式仅移动相机 |
| `/director watch on` | 在启用独立隔离加载后，自动监听当前项目脚本 |
| `/director stop` | 停止并恢复原相机、视场角、输入、HUD |
| `/director export 1080p 60` | 从已录制素材离线生成 60 fps 帧序列 |

命令只作用于本地摄影机。自动发射、生成演员、改天气等会改动世界的操作另走可选服务端插件，默认拒绝。服务器独立核对权限、对象归属和操作范围。客户端脚本没有代替管理员执行指令的能力。

## 脚本怎么热重载

推荐将 Java 摄影机、时间轴、文件格式与 KubeJS 脚本桥分离。导演本体不依赖 IA、GT、ReplayMod、Flashback 或其他内容包。无 KubeJS 时仍可编辑和播放数据镜头，安装对应 KubeJS 桥后可用 JS 编排。脚本桥仅在客户端加载。

作者在 `kubejs/client_scripts/director/` 写脚本。使用顶层声明，循环和函数负责生成关键帧。脚本通过 `Director.submit(JSON.stringify(...))` 一次提交纯数据。每个镜头有稳定的 id，时间单位为秒，位置是局部偏移，FOV 使用度。脚本中不保存实例跨重载的 Java 对象，不在每个渲染帧回调 Rhino。

```js
Director.submit(JSON.stringify({
  id: 'push_in',
  keys: [
    { t: 0, position: [0, 5, 28], target: [0, 3, 0], fov: 60 },
    { t: 4, position: [0, 4, 12], target: [0, 3, 0], fov: 48 }
  ]
}))
```

### 已核对的两版差别

| 项目 | Forge 1.20.1 | NeoForge 1.21.1 |
|---|---|---|
| 本机 KubeJS | 2001.6.5-build.16 | 2101.7.2-build.382 |
| Rhino 实验版本 | 2001.2.3-build.10 | 2101.2.7-build.85 |
| 原生脚本重载 | `/kubejs reload client_scripts` | `/kubejs reload client-scripts` |
| 注册桥 | 继承 KubeJSPlugin，接收 BindingsEvent | 实现 KubeJSPlugin，接收 BindingRegistry |
| 客户端过滤 | `getType()` | `type()` |
| 编译目标 | Java 17 | Java 21 |

两版都提供 `KubeJSClient.reloadClientScripts()`，适配器直接调用该方法，避免模拟聊天输入。命令拼写以本地两份 JAR 的注册字节码为准。也可对照 [KubeJS 客户端脚本文档](https://kubejs.com/wiki/folder-structure/client-scripts)和[上游客户端指令源码](https://github.com/KubeJS-Mods/KubeJS/blob/a72f666f2917039b35a9c0e37446558ba835b9e0/src/main/java/dev/latvian/mods/kubejs/command/KubeJSClientCommands.java)。

**作用范围很重要。** 这两个原生命令会触发整组客户端脚本重载。F3+T 还会重载资源。导演桥只在自身开启的事务中收集数据。当前原型需要由宿主显式调用 `reloadFromClientThread()`，原生命令或 F3+T 本身不会为实验代码开启事务。游戏中的命令、按键和首载仍待接入。

### 一次手动重载

1. 在客户端安全边界上冻结当前剪辑时间。保留旧镜头集合，创建本次加载专用的暂存区。
2. 调用 KubeJS。每次注册的脚本对象带有本轮编号，旧回调无法写入新版本。
3. 收集并检查完整数据。拒绝空集合、重复 ID、无效数字、时间倒序、无效 FOV、机位与目标重合。当前镜头被删除或缩短到游标之前时，要求先停止或回退。
4. 同时检查 KubeJS 控制台错误。即使脚本先提交数据再报错，也不应发布半成品。新集合验证成功后一次交换，保留游标。旧快照可以被导出任务持有。
5. 出错时保留上次可用的镜头，提示作者修复。仅镜头数据有回滚保证，无法撤销其他 KubeJS 脚本已产生的外部副作用。

### 保存后自动刷新

全局脚本重载默认只允许手动触发。自动模式应使用独立项目目录 `config/director/projects/<project>/shots/`，目录放在 KubeJS 自动扫描范围之外，防止同一脚本跑两次。由 KubeJS 桥提供的专用 Rhino 会话只暴露镜头数据 API。此模式支持相同的声明式脚本，无法承诺兼容任意 KubeJS 全局变量、事件或其他扩展。

- 监听新建、覆盖、重命名与删除，合并编辑器的临时文件操作。默认静默 300 毫秒后检查内容哈希，再以整组脚本构建候选版本。监听溢出时重新扫描。
- 文件线程只读文本和计算哈希。游戏 API 在客户端线程访问。若保存时再次修改，较早一轮的结果作废。导出期间新版本只供下次预览。
- 只运行作者显式信任的本地项目。回放、服务器和下载素材只携带数据，禁止自动执行随附 JS。独立会话也不能直接当作安全沙箱。
- 将正式导出依赖的脚本结果固化为包含版本号、坐标系和帧率的只读数据。重新打开工程时可直接使用，无需恢复旧的 Rhino 对象。

## 源码调研

| 项目 | 看过的实现 | 导演拟采用的做法 |
|---|---|---|
| ReplayMod | [网络记录](https://github.com/ReplayMod/ReplayMod/blob/13ca34329be20fd3f3d2b2ccb4512c7d3f028871/src/main/java/com/replaymod/recording/packet/PacketListener.java)、[同步与异步回放](https://github.com/ReplayMod/ReplayMod/blob/13ca34329be20fd3f3d2b2ccb4512c7d3f028871/src/main/java/com/replaymod/replay/ReplaySender.java)、[输出时钟](https://github.com/ReplayMod/ReplayMod/blob/13ca34329be20fd3f3d2b2ccb4512c7d3f028871/src/main/java/com/replaymod/render/rendering/VideoRenderer.java) | 把游戏素材时间、相机时间、输出帧号分别保存。同一段素材能换机位、慢放和多次输出 |
| Flashback | [跳转与快照](https://github.com/Moulberry/Flashback/blob/d89ce9957ed4dfbeabadb3f192b0e37266475075/src/main/java/com/moulberry/flashback/playback/ReplayServer.java)、[轨道插值](https://github.com/Moulberry/Flashback/blob/d89ce9957ed4dfbeabadb3f192b0e37266475075/src/main/java/com/moulberry/flashback/state/KeyframeTrack.java)、[异步写入](https://github.com/Moulberry/Flashback/blob/d89ce9957ed4dfbeabadb3f192b0e37266475075/src/main/java/com/moulberry/flashback/io/AsyncReplaySaver.java) | 长素材按区间建立检查点，定位时从最近一个重建。输出队列设置内存上限，编码跟不上时离线渲染等待 |
| Aperture | [运行器](https://github.com/mchorse/aperture/blob/d8d627f928e7e676837205b9fd7ac72513e92f3c/src/main/java/mchorse/aperture/camera/CameraRunner.java)、[路径镜头](https://github.com/mchorse/aperture/blob/d8d627f928e7e676837205b9fd7ac72513e92f3c/src/main/java/mchorse/aperture/camera/fixtures/PathFixture.java) | 将路径、方向、速度曲线和修饰效果分开。镜头可从固定、推进、环绕、跟随等模版开始，再叠加缓动和抖动 |

只参考公开实现的思路。ReplayMod 标明 GPL-3.0，Flashback 使用[自定义许可](https://github.com/Moulberry/Flashback/blob/d89ce9957ed4dfbeabadb3f192b0e37266475075/LICENSE.md)。本实验未引入以上项目代码、素材或运行依赖。

## 摄影机与回放边界

**实况拍摄**只控制本地视角，不改变真实玩家坐标，不自动获得未同步区块。多人拍摄超出视距时，使用经授权的摄影账号或服务端协作。普通镜头先在当前客户端已有场景内工作。

**离线回放**才支持倒放、反复定位和低帧率机器上的逐帧输出。第一版先记录可重建的局部场景、镜头及实体轨迹。仅凭相机轨迹无法还原粒子、机器内部状态和自定义网络包。完整世界录制需要加入区块、实体、方块实体、维度切换与自定义数据通道。

- 时间轴使用整数帧号和有理帧率。第 n 帧直接取 n / fps 秒，避免连续累加时间造成漂移。20 TPS 素材在 60 fps 输出时，每个正常 tick 对应 3 个采样位置。提高输出帧率不会凭空补足丢失的游戏状态。
- 位置使用局部双精度坐标，移动主体使用实体 UUID、维度及局部挂点。旋转用四元数插值，单独处理滚转和目标正上方的奇点。跨站坐标跳变时切换参考系，禁止把中间数万格当成飞行路径。
- 预览可以丢弃过期画面，离线输出必须保序。1080p RGBA8 单帧约 7.9 MiB，8 帧约 63 MiB。初期用有界队列和 PNG 序列，确认音画同步后再支持 FFmpeg 管道。光影包的历史帧、粒子时钟与曝光要分别验证。
- 摄影机退出、崩溃恢复、切换世界、目标卸载均要恢复玩家视角。实况拖动时间轴不会重放发射、爆炸或扣料。离线世界不得向原服务器发送操作。

### 可选兼容

导演核心定义通用锚点、目标姿态、事件标记与素材通道。针对 Immersive Astra 可另做一个桥，输出船身、舷窗、对接点、发射倒计时、夹具与星历等数据。禁用该桥时，纯原版加导演应仍可拍摄。Linker 和 Blender 优先通过相机及对象轨迹文件交换数据。

## 开发次序

| 阶段 | 先交付什么 | 通过条件 |
|---|---|---|
| P0 | 独立双端构建、客户端相机、局部锚点、手动 KubeJS 重载 | 无 IA 可启动。无 KubeJS 能播放数据镜头。有 KubeJS 时实机修改半径，失败能回退，退出还原视角 |
| P1 | 文件监听、关键帧面板、跟随和环绕、镜头拼接 | 连续保存 100 次无旧回调残留，编辑器原子替换不会短暂清空镜头 |
| P2 | 局部轨迹记录、回放定位、逐帧输出 | 同一素材可重复定位，12 秒 60 fps 输出恰好 720 帧，离线回放不改真实存档 |
| P3 | 世界快照、扩展通道、跨维度与可选模组桥 | 比对实录和回放，检查实体、方块实体、区块、光照、粒子及内存占用 |

## 复现实验

使用 JDK 21 和本地依赖。下列变量各自指向对应 JAR。编译时包含真实 KubeJS API，运行时只启动对应 Rhino 与测试程序。两个版本的输出分别保存在 build/forge 和 build/neo。

```powershell
./research/verify.ps1 -Loader forge -KubeJS $kube6 -Rhino $rhino6 -Gson $gson -Lang3 $commonsLang
./research/verify.ps1 -Loader neo -KubeJS $kube7 -Rhino $rhino7 -Gson $gson -Lang3 $commonsLang
```

实验使用 Gson 2.10.1、Commons Lang 3.14.0。两套引擎都运行同一份脚本。覆盖 9 个关键帧的起点、中点、终点，半径 32 → 48 → 32，第 6 秒游标、旧版本持有、过期绑定隔离以及 9 类失败后恢复。详见[测试源码](research/test/ReloadTest.java)。

尚未验证游戏内插件发现、脚本作用域重建、实际错误收集顺序、相机接管、保存监听与光影。离线脚本使用显式圆周率和循环内 let，规避本次测试中遇到的非有限坐标和角度重复。
