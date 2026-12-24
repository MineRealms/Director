# Director · 导演

**Director 是一个 Minecraft 客户端摄影模组。录一次现场，就能换机位反复拍。**

火箭只发射一次，你却想要三个机位：塔架旁仰拍点火，镜头锁住火箭跟拍升空，再从远处交代整个发射场。用 Director 录下附近的场景，回到倒计时结束的那一刻，换个角度再拍一遍。

在游戏里布置机位、跟拍载具、用四条相机轨道剪辑，再导出 **4K MP4 或无损 PNG 序列**。即使开光影后游戏跑不满 60 FPS，也能在私人单人世界逐帧拍出 60 fps 成片。

[安装与上手](#安装与上手) · [虚拟演员](ACTORS.md) · [实况录制](LIVE.md) · [性能实测](#性能实测) · [回放重拍](REPLAY.md) · [四轨剪辑](EDITOR.md) · [显卡与画质](GPU.md) · [指令速查](#指令速查) · [MIT 许可](LICENSE)

> **RTX 4060 实测** · 导出同一段 4K OpenGL 动态画面，180 帧从 **13.43 秒缩短至 3.06 秒**。两条路径都用 NVENC，区别在于原始画面需不需要先搬回系统内存。[查看测试条件](#性能实测)

## 能拍什么

输入 `/director preview overlay_demo` 可以直接预览六秒的背包特写。按 **F8** 拖动时间轴，检查合成栏上的圈线、跟随镜头的说明和字幕。用 [GUI 叠加与关键帧标注指南](OVERLAYS.md) 接入自己的模组界面，或用 [KubeJS 示例](examples/overlays/overlay.js) 给现有镜头加标注。

| 想拍的画面 | 在 Director 里怎么做 |
|---|---|
| 建筑、工厂和基地巡礼 | 准星选定中心，`reveal` 从近处绕拍，`canopy` 从高处掠过。换一个锚点，整套运镜可以复用。 |
| 追着矿车跑，或把相机装上飞船 | `track lock` 跟随并注视目标；支持 `hull` 的载具还能让机位跟随船体横滚。[五种跟拍模式](CLOCK.md) |
| 给同一场起飞补拍特写 | 记录附近的区块和实体，在回放里暂停、慢放、跳回起点。换个角度导出，无需重新启动机器。[回放范围](REPLAY.md) |
| 从全景切到舱内，再切回来 | F8 打开四轨剪辑台，把特写放到上层轨道，拖动、裁剪、变速或加过渡。四条轨道控制同一世界的相机，倒放镜头只改变运镜。[试剪示例](EDITOR.md) |
| 批量设计同一风格的镜头 | 用 JSON 定义关键帧，或用 KubeJS 循环生成轨迹。停在第 6 秒改半径，保存后直接看这个时刻的新构图。 |
| 给工厂安排操作员 | 在私人单人存档用 KubeJS 按玩家名创建演员，让他走到机器旁、定时切换工具、转头、潜行和挥手。[示例脚本](examples/actors/workshop.js) |

## 单人导演与多人实况

输入 `/director mode` 确认当前环境。**只录自己的画面**，直接用 `/director live`，按 F9 保存。每次有效渲染保存一帧，保留真实时间间隔；实际渲染 15 FPS 的 10 秒片段约有 150 帧，时长仍为 10 秒。

| 功能 | 私人单人存档 | 远程服务器或已开放局域网 |
|---|---|---|
| 玩家视角 `/director live [编码模式]` | 实时可变帧率 | 实时可变帧率 |
| 运镜、跟拍与画面导出 | 默认按固定步长采样 | 镜头按实际时间前进，指定 FPS 是采样上限 |
| 控制游戏刻、录制或播放 `.drp`、KubeJS 演员 | 支持；回放需旁观模式 | 不可用 |

只需客户端安装。进入多人环境时不会向远端发送导演操作。[实况录制与时间戳](LIVE.md) · [KubeJS 演员和生物接口](ACTORS.md)

## 性能实测

这组 4K 测试中，显存直编比回读后再用同一块显卡硬编**少花 77% 的时间**。按每秒处理的帧数算，直编吞吐量是回读硬编的 **4.38 倍**，是 CPU 编码的 **6.13 倍**。

| 输出规格 · 每条 3 秒，共 180 帧 | 显存直编 `gpu` | 回读后硬编 `nvenc` | 回读后软编 `cpu` |
|---|---:|---:|---:|
| 1920 × 1080 · 60 fps | **1.21 秒** | 3.88 秒 | 4.92 秒 |
| 3840 × 2160 · 60 fps | **3.06 秒** | 13.43 秒 | 18.76 秒 |

一帧 4K RGBA8 原图约 31.6 MiB，180 帧就是 **5.56 GiB**。普通 `nvenc` 路径需要把这些像素读回系统内存，再通过 FFmpeg 硬编。Director 的 NVIDIA 直编路径在显卡上完成翻转、颜色转换和编码，交给 FFmpeg 的只有压缩码流，**原始画面回读量为 0**。

> 测的是独立 OpenGL 动态场景的导出耗时，包含启动和封装。没有加载 Minecraft 世界或光影，不代表游戏 FPS。三种模式使用各自默认画质参数，不能把全部差距都归因于回读，也不能据此推算其他显卡的速度。

<details>
<summary>测试环境、三轮原始数据与复现方法</summary>

- Windows 11 · RTX 4060 8 GB（驱动 572.83）· Xeon E5-2697 v2 · Java 17.0.18 · LWJGL 3.3.3 · FFmpeg 7.1。使用 Forge 1.20.1 JAR 的 `MovieRecorder`，录制代码对应提交 `13824a9`。
- 用着色器生成分层移动的城市夜景，逐帧绘制相同的 RGBA8 纹理，关闭超采样、景深和快门。每种分辨率、每条路径先预热 30 帧，再轮换顺序各跑三轮。表格取中位数，倍数用未四舍五入的耗时计算。
- 从创建录制器之前计时，直到绘制、采集、编码、封装、关闭全部完成。18 个正式 MP4 均经 FFprobe 解码计数，分别核对分辨率、H.264、60 fps 和 180 帧。回读字节数来自录制路径的统计，不是硬件总线计数器。

| 分辨率 | 模式与编码参数 | 第 1 轮 | 第 2 轮 | 第 3 轮 |
|---|---|---:|---:|---:|
| 1080p | `gpu` · NVENC P5，固定 QP 15/18 | 1.215 s | 1.214 s | 1.277 s |
| 1080p | `nvenc` · FFmpeg NVENC P5，VBR CQ 16 | 3.940 s | 3.877 s | 3.807 s |
| 1080p | `cpu` · x264 veryfast，CRF 15，4 线程 | 5.256 s | 4.917 s | 4.874 s |
| 4K | `gpu` | 3.067 s | 3.049 s | 3.063 s |
| 4K | `nvenc` | 13.504 s | 13.377 s | 13.429 s |
| 4K | `cpu` | 18.925 s | 18.760 s | 18.650 s |

复现：在源码根目录准备 Director JAR、LWJGL 的 `lwjgl`、`lwjgl-glfw`、`lwjgl-opengl` 和本机原生依赖，把这些 JAR 放入 `build/bench-libs/`。需要支持原生 NVENC 直编的 NVIDIA 环境，且 PATH 中的 FFmpeg 可用 `h264_nvenc` 和 `libx264`。[测试源码](tests/CaptureBenchmark.java) 使用同一套录制代码。以下为 PowerShell 示例，每次指定新的输出目录：

```powershell
javac --release 17 -encoding UTF-8 -cp "build/bench-libs/*" -d build/bench-classes tests/CaptureBenchmark.java
java -cp "build/bench-classes;build/bench-libs/*" director.capture.CaptureBenchmark build/bench-run
ffprobe -v error -select_streams v:0 -count_frames -show_entries stream=codec_name,width,height,r_frame_rate,nb_read_frames build/bench-run/2160-gpu-1.mp4
```

`results.txt` 依次记录文件名、实际编码器、帧数、总秒数和每秒处理帧数。编号 0 是预热，1–3 是正式测试。

</details>

### 游戏跑 15 FPS，成片也能有 60 fps

在未开放局域网的单人世界中，Director 默认让游戏逻辑跟着输出帧号前进。以正常的 20 TPS 为例，导出 60 fps 时每个游戏刻间隔采样三次。渲染慢了，世界会等相机，不会为了追上现实时间跳过预定画面。

一条 10 秒镜头会得到 **600 帧**。如果每秒只能渲染 15 帧，光渲染就约需 40 秒。插值不会增加游戏逻辑刻；读取系统时间的光影动画仍可能不同步。多人实况只能采集实际画面。[时钟原理](CLOCK.md)

## 安装与上手

| 游戏版本 | 客户端文件 | 构建环境 |
|---|---|---|
| Minecraft 1.20.1 | `director-forge-1.20.1-0.3.0.jar` | Forge 47.4.29 · Java 17 |
| Minecraft 1.21.1 | `director-neoforge-1.21.1-0.3.0.jar` | NeoForge 21.1.262 · Java 21 |

登录 GitHub，在 [Actions](https://github.com/MineRealms/Director/actions/workflows/build.yml) 打开目标版本的成功构建，从 **Artifacts** 下载 `director-forge` 或 `director-neoforge`，解压后只把对应的一个 JAR 放进客户端的 `mods/`。也可以[从源码构建](#源码构建)。

无需服务端安装或 OP 权限。KubeJS 是可选扩展，无需安装 ReplayMod、IA 或 GT。**预览和 PNG 导出不需要 FFmpeg；导出 MP4 需要本机 FFmpeg。**

### 第一条片子：10 秒建筑环绕

1. 在单人创造世界找一处开阔建筑，等周围区块加载完。准星指向建筑中心，输入 `/director anchor look dock`。
2. 输入 `/director preview canopy dock` 预览。按 **F8** 打开面板，空格暂停，拖动时间轴检查构图。**Esc** 收起面板，**F9** 停止并恢复视角。
3. 按 F9 结束预览。安装好 FFmpeg 后，依次输入下面两条指令。第一条设置输出尺寸，第二条从镜头开头录制。

```mcfunction
/director optics 1080p
/director movie canopy 60 auto
```

在游戏实例目录打开 `director/movies/canopy-<时间>/video.mp4`。同目录出现 `complete` 表示正常完成。想先试无损帧序列，输入 `/director export canopy 24` 即可得到 240 张 PNG。想试 4K，把第一条指令换成 `/director optics 4k`。用 `/director optics reset` 恢复默认设置。

> **只想先看看效果？** 站到拍摄对象旁边，按 **F8 → 播放 → Esc**，用 **F9** 退出。未指定锚点时首次预览以玩家为中心。F8、F9 和「记录当前机位」都能在按键设置中修改。

### 跟拍一辆矿车

先输入 `/director track targets` 查看附近的实体编号，把下面的 `42` 换成实际编号。也可以直接用准星指向矿车并执行 `/director track lock`。

```mcfunction
/director track lock 42
/director preview reveal
```

按 F9 结束预览，再用 `/director track off` 解除绑定。相机不会移动角色、强制加载远处区块或自动避开墙壁。锚点只在当前世界会话内有效，切换世界前请保存草稿。

### 录一次，换机位重拍

在未开放局域网的私人单人世界输入 `/director replay record launch 3`，等动作结束后输入 `/director replay stop`。默认半径 3 个区块，最多覆盖已加载的 7 × 7 个区块。回放文件保存在 `director/replays/launch.drp`。

在同一客户端、相同模组环境与维度，进入未开放局域网的单人旁观模式。在录制区域内设好锚点，再执行：

```mcfunction
/director replay play launch
/director replay pause
/director replay seek 0
/director movie reveal 30 auto
```

成片完成后再次定位到 0 秒，把最后一条的 `reveal` 换成 `canopy`，就能得到同一段动作的第二个角度。最后输入 `/director replay stop` 返回原世界。

**当前导出为无声视频。** 回放只还原客户端记录到的场景，粒子、模组自定义网络包和跨维度过程可能无法重现。[查看回放限制](REPLAY.md#录下的内容)

## 自己设计镜头

用创造飞行或旁观模式飞到起点，面向目标。每到一个位置，打开 F8 点「机位」再收起。首帧为 0 秒，之后每次增加 2 秒。至少两个机位后点「保存」，自动取名 `take_1`、`take_2` 等。「撤销」移除草稿最后一帧。

也可以精确指定时间。

```mcfunction
/director anchor set gate
/director mark 0
```

移动到另一处再输入下面的指令。

```mcfunction
/director mark 5
/director save arrival
/director preview arrival gate
```

镜头保存在实例目录 `config/director/shots/`。手动修改 JSON 后执行 `/director data`。编号不可重复，不会覆盖同名文件。第一帧必须为 0 秒，后续时间严格递增。坐标为相对锚点的 X、Y、Z 偏移，每个镜头统一使用目标点或角度，FOV 与 roll 的单位均为度。

```json
{
  "id": "push_in",
  "curve": "smooth",
  "keys": [
    { "t": 0, "position": [0, 5, 28], "target": [0, 3, 0], "fov": 60 },
    { "t": 4, "position": [0, 4, 12], "target": [0, 3, 0], "fov": 48, "roll": 2 }
  ]
}
```

可把每个 `target` 换成同一帧的 `yaw` 和 `pitch`。支持 `smooth`、`linear` 和 `hold`。关键帧上的 `curve` 指定从这一帧到下一帧的过渡方式。每条镜头支持 2 至 4096 个关键帧。

### 保存 JSON 后自动刷新

输入 `/director watch data`，或在 F8 面板按住 Shift 单击「重读」。开启时先读取一次，随后只监听 `config/director/shots/` 直属的 `.json` 文件。保存后约 300 毫秒刷新，重名、格式错误或剪辑引用失效时保留上次成功的镜头。修复文件并再次保存即可重试。

数据监听无需 KubeJS，已加载的脚本镜头会保留，脚本本身不会重跑。输入 `/director watch` 查看模式，`/director watch off` 关闭。与下方脚本监听互斥，切换模式会取消旧监听。导出期间的修改会等本次输出结束后再应用，退出世界自动关闭监听。

### 用 KubeJS 生成镜头

若要编排角色而非镜头，查看 [演员脚本](ACTORS.md)。`Director.scene("shift").player("worker", "Steve", 4.5, 64, 11.5)` 声明一个虚拟玩家，重载后用 `/director actors play shift` 开演。**默认右键只做动作**，真实交互需要该场景在脚本中显式调用 `enableInteractions()`。

可选。两版分别用 KubeJS 2001.6.5-build.16 和 2101.7.2-build.382 验证。安装与版本匹配的 KubeJS 及其前置依赖后，按以下步骤操作。

1. 将示例 [orbit.js](research/kubejs/client_scripts/director/orbit.js) 放入 `kubejs/client_scripts/director/`。脚本示例使用 `Director.submit(JSON.stringify(...))` 提交镜头。
2. 进入世界执行 `/director reload`，用 `/director list` 确认出现 `orbit`。
3. 执行 `/director preview orbit`，再用 `/director pause` 和 `/director seek 6` 停在第 6 秒。
4. 输入 `/director watch on`，将脚本里的 `radius = 32` 改为 `radius = 24` 并保存。等待约 300 毫秒后，相机在同一时间点切到新的半径。
5. 用 `/director watch off` 停止监听。离开当前世界时监听也会关闭。

**重载会重新执行整套 KubeJS 客户端脚本。** 监听器仅由 `kubejs/client_scripts/director/` 下的 .js 内容变化触发，默认关闭。只使用可信脚本。不要在这类声明中写发放物品或修改世界的操作。以导演命令重载，原生 KubeJS 命令和 F3+T 不会为导演开启提交事务。

遇到语法错误、重复编号、空脚本集合、删除播放中的镜头，或将它缩短到当前游标之前时，保留上次成功的镜头。其他脚本的副作用无法撤销。要有意移除全部脚本镜头，可移走对应脚本后退出并重新进入世界。导出期间不会替换正在拍摄的镜头。

## 直接录制 MP4

安装 FFmpeg，兼容回读模式需要带 H.264 编码器的构建，确保启动游戏的进程能找到它。如果启动器不继承 PATH，在 JVM 参数中指定 `-Ddirector.ffmpeg=可执行文件的绝对路径`。先用预览检查运镜和构图，再录原尺寸。

```mcfunction
/director movie canopy 30 preview
/director movie canopy 30 auto
```

成片位于实例的 `director/movies/<镜头名>-<时间>/video.mp4`。普通镜头和剪辑工程导出 MP4、PNG 时采用同一上限：**2–60 fps 最长 30 分钟，1 fps 最长 60 分钟**。例如 60 fps 可输出 108000 帧。导出从第 0 帧开始，不重复采样结束点。回放素材提前结束时会停在末帧，选取片段前请检查剩余素材长度和播放速度。

MP4 会预留 512 MiB 磁盘余量，并按每秒输出时长复查；实际文件大小取决于内容和编码器。建议使用 1920 × 1080 等偶数尺寸。打开菜单会暂停采集，部分模组的叠层仍可能进入画面。录制时请保持窗口尺寸不变。按 F9 可中止，只有正常完成才会出现 `complete`。如遇黑帧，可加 JVM 参数 `-Ddirector.syncRead=true` 排查异步回读兼容性。

| 模式 | 用途 |
| --- | --- |
| `auto` 或省略 | 按平台和渲染设备尝试显存直编，初始化失败后用 FFmpeg 选取可用编码器 |
| `gpu` | 强制显存直编 H.264，按渲染设备选择 NVIDIA、Apple 或 AMD |
| `metal`、`amf_gpu` | 实验性直编：macOS Metal + VideoToolbox、Windows D3D11 / Linux Vulkan + AMF |
| `hdr` | NVIDIA 显存直编 10 位 HEVC PQ |
| `preview` | 输出宽度最多 1280 的低成本样片，游戏仍按窗口尺寸渲染 |
| `nvenc`、`qsv`、`amf`、`vaapi`、`videotoolbox` | 分别指定 NVIDIA、Intel、AMD AMF、Linux VA-API 和 Apple VideoToolbox 硬编。指定模式失败会报错 |
| `cpu` | 使用 libx264 |

建议先用 `auto`。查看 `video.mp4.stats` 的 `encoder` 确认实际后端。若要检查是否走了直编，看 `rawReadbackBytes` 是否为 0。Apple 和 AMD 的新直编后端已经编译，仍待对应硬件实机录制验证。[显卡要求、4× 超采样、景深与排错](GPU.md)

## 导出 PNG 后合成 MP4

需要无损逐帧修图时，用 `/director export canopy 24` 写入实例的 `director/frames/<镜头名>-<时间>/`。PNG 从 `000000.png` 开始，`sequence.txt` 记录分辨率、帧率和帧数。有 `complete` 标记表示完成。开始前按 `4 × 宽 × 高 × 帧数` 字节加 512 MiB 估算空间。后台队列与正在编码的图像合计最多 4 张，像素预算 64 MiB。写盘较慢时会等待。

安装 FFmpeg 后，用 PowerShell 在工具包目录执行：

```powershell
./tools/encode.ps1 -Sequence 'D:\Minecraft\director\frames\canopy-实际时间'
```

脚本会检查完整性，以 H.264 编码，在序列同级生成 MP4，已有文件不会覆盖。

## 指令速查

| 目的 | 指令 |
| --- | --- |
| 面板、帮助、列表 | `/director`、`/director help`、`/director list` |
| 环境与实况 | `/director mode`、`/director live [模式]`、`/director stop` |
| 演员 | `/director actors list`、`/director actors play <场景>`、`/director actors track <角色>`、`/director actors stop` |
| 锚点 | `/director anchor set <name>`、`/director anchor look <name>` |
| 预览与定位 | `/director preview <id> [anchor]`、`/director seek <秒>` |
| 控制 | `/director pause`、`/director resume`、`/director stop` |
| 预览速度与循环 | `/director speed <0.05 到 8>`、`/director loop on`、`/director loop off` |
| 实体跟拍 | `/director track targets`、`/director track lock <id>`、`/director track off` |
| 回放 | `/director replay record <名称>`、`/director replay play <名称>`、`/director replay seek <秒>`、`/director replay stop` |
| 剪辑 | `/director edit`、`/director project`、`/director project save` |
| 时间与画质 | `/director clock auto`、`/director optics 4k`、`/director optics ssaa 4x`、`/director optics reset` |
| 机位草稿 | `/director mark [秒]`、`/director undo`、`/director save <id>`、`/director reset confirm` |
| 本地 JSON、监听 | `/director data`、`/director watch`、`/director watch data`、`/director watch off` |
| 安装 KubeJS 后 | `/director reload`、`/director watch on` |
| 帧序列 | `/director export <id> <fps>` |
| MP4 直录 | `/director movie <id> <fps> [模式]` |

## 源码构建

使用随附的 Gradle Wrapper，在项目根目录执行。两个加载器共享 common，分别构建。准备 JDK 17 和 JDK 21，Gradle 可使用 JDK 21 启动。

```powershell
./gradlew.bat -p forge check assemble
./gradlew.bat -p neo check assemble
```

发行文件位于各自的 `build/libs/`。Forge 使用不带 `-unobfuscated` 后缀的 JAR。KubeJS 仅参与编译，可通过 `-PkubeJar=<本地 JAR 绝对路径>` 替换 Maven 坐标。用 `runClient` 启动开发环境，`-PdevMods=<目录>` 可以挂载开发用模组，Forge 需使用已经映射到开发命名的依赖。

`check` 在各加载器的映射类路径上跑十二组无窗口回归，包含实况时钟、地面寻路、演员脚本、载具跟踪、当前平台的 JNI 超采样与编码器选择。仅测试独立逻辑时可用 `./tests/verify.ps1 -Gson <gson-2.10.1.jar 的绝对路径>`。另有可选的长视频测试，需要 FFmpeg 和 ffprobe，输出目录每次使用新名称：

```powershell
javac --release 17 -encoding UTF-8 -d build/tests/long-export common/src/main/java/director/capture/ExportPlan.java common/src/main/java/director/capture/VideoPipe.java tests/LongVideoTest.java
java -Xmx32m -cp build/tests/long-export director.capture.LongVideoTest build/tests/long-export/movie
```

执行 `python tools/release.py` 可检查两端 JAR 的许可、原生库及资源，并生成发行包、源码包和校验清单。[开发路线与实机验收](ROADMAP.md) · [早期技术研究](RESEARCH.md)

## 许可

Director 采用 [MIT 许可证](LICENSE)。[NVIDIA 编码头文件](native/include/encoder_api.h)、[AMD AMF](native/amd/LICENSE-AMF.txt) 和 Gradle Wrapper 保留各自的版权与许可声明。
