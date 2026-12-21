# 导演 · Director 0.2.0

[扩展路线图与实机验收](ROADMAP.md) · [MIT 许可证](LICENSE)

本分支在 0.2.0 基础上加入了长镜头输出、JSON 自动刷新、回放快照插值修复和通用载具机位接口。请使用本分支构建的 JAR 体验这些改动。

客户端摄影模组。站在拍摄对象旁边按 **F8**，点「播放」，按 **Esc** 收起面板，就可以预览一条环绕镜头。按 **F9** 停止并恢复玩家视角。建议先在单人创造模式里找一片开阔地。

## 录制与重拍

- [固定时钟和实体跟拍](CLOCK.md) 可以按输出帧率推进单人世界，也能绑定移动的飞船。
- [离线回放](REPLAY.md) 记录周围区块与实体变化，支持倒退、定位和换机位重拍。
- [四轨相机剪辑台](EDITOR.md) 从 F8 进入，支持拖放、剪裁、变速、过渡及保存工程。
- [GPU 录制与画质设置](GPU.md) 介绍 Apple、AMD、Intel、NVIDIA 的编码选择，跨平台超采样与显存直编。

## 安装

| 游戏版本 | 选择的文件 | 开发实测环境 |
| --- | --- | --- |
| Minecraft 1.20.1 | `director-forge-1.20.1-0.2.0.jar` | Forge 47.4.29，Java 17 |
| Minecraft 1.21.1 | `director-neoforge-1.21.1-0.2.0.jar` | NeoForge 21.1.262，Java 21 |

只把对应版本的一个 JAR 放进客户端的 `mods/`。无需安装 IA、GT、ReplayMod 或 KubeJS。F8、F9 和「记录当前机位」可以在按键设置的「导演」分类下重新分配。指令只在客户端运行，不要求 OP。

## 拍一条镜头

1. 准星指向建筑中心的方块，输入 `/director anchor look dock`。也可以站在中心用 `/director anchor set dock` 记录脚下的位置。
2. 在 `/director preview reveal dock` 和 `/director preview canopy dock` 中任选一条。第一条适合近距离看建筑，第二条适合从高处环绕。每条 10 秒。
3. 按 F8。用左右按钮选镜头，空格播放或暂停，拖动时间轴定位，方向键左右各移动 0.05 秒。金色刻度代表关键帧。
4. 收起面板后相机继续运动。F9 停止。若需要反复调整，先输入 `/director loop on`。
5. 输入 `/director export canopy 24`，拍摄 240 张 PNG。输出期间保持窗口尺寸不变。打开菜单会暂停采集，F9 会中断并保留已写入的帧。

未指定锚点时使用最近选择的锚点，首次预览可直接以玩家为中心。锚点只在当前世界会话内有效。镜头使用相对坐标，能在其他世界重新选定原点使用。切换世界前请保存草稿。

### 自己录机位

用创造飞行或旁观模式飞到起点，面向目标。每到一个位置，打开 F8 点「机位」再收起。首帧为 0 秒，之后每次增加 2 秒。至少两个机位后点「保存」，自动取名 `take_1`、`take_2` 等。「撤销」移除草稿最后一帧。

也可以精确指定时间。

```text
/director anchor set gate
/director mark 0
```

移动到另一处再输入下面的指令。

```text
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

## 只监听 JSON 镜头

输入 `/director watch data`，或在 F8 面板按住 Shift 单击「重读」。开启时先读取一次，随后只监听 `config/director/shots/` 直属的 `.json` 文件。保存后约 300 毫秒刷新，重名、格式错误或剪辑引用失效时保留上次成功的镜头。修复文件并再次保存即可重试。

数据监听无需 KubeJS，已加载的脚本镜头会保留，脚本本身不会重跑。输入 `/director watch` 查看模式，`/director watch off` 关闭。与下方脚本监听互斥，切换模式会取消旧监听。导出期间的修改会等本次输出结束后再应用，退出世界自动关闭监听。

## KubeJS 热重载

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

MP4 会预留 512 MiB 磁盘余量，并按每秒输出时长复查；实际文件大小取决于内容和编码器。建议使用 1920 × 1080 等偶数尺寸。录制时请保持窗口尺寸不变。按 F9 可中止，只有正常完成才会出现 `complete`。如遇黑帧，可加 JVM 参数 `-Ddirector.syncRead=true` 排查异步回读兼容性。

| 模式 | 用途 |
| --- | --- |
| `auto` 或省略 | 按平台和渲染设备尝试显存直编，初始化失败后用 FFmpeg 选取可用编码器 |
| `gpu` | 强制显存直编 H.264，按渲染设备选择 NVIDIA、Apple 或 AMD |
| `metal`、`amf_gpu` | 实验性直编：macOS Metal + VideoToolbox、Windows D3D11 / Linux Vulkan + AMF |
| `hdr` | NVIDIA 显存直编 10 位 HEVC PQ |
| `preview` | 输出宽度最多 1280 的低成本样片，游戏仍按窗口尺寸渲染 |
| `nvenc`、`qsv`、`amf`、`vaapi`、`videotoolbox` | 分别指定 NVIDIA、Intel、AMD AMF、Linux VA-API 和 Apple VideoToolbox 硬编。指定模式失败会报错 |
| `cpu` | 使用 libx264 |

在兼容回读路径中，渲染线程通过 [OpenGL 像素缓冲区](https://wikis.khronos.org/opengl/Pixel_Buffer_Objects) 延后读取颜色附件，后台线程把 RGBA 画面交给 [FFmpeg rawvideo](https://ffmpeg.org/ffmpeg-formats.html#rawvideo) 管道。翻转、色彩转换和编码直接衔接，不会先落盘数千张 PNG。显存到内存的回读仍然存在。编码跟不上时等待空闲缓冲，避免无限积压。使用 [NVENC](https://docs.nvidia.com/video-technologies/video-codec-sdk/13.1/ffmpeg-with-nvidia-gpu/) 时还要检查 FFmpeg 和显卡驱动支持的接口版本。

原生路径的统计见 [GPU 说明](GPU.md)。兼容回读路径的 `video.mp4.stats` 记录编码器、帧数、采集耗时和每帧平均时间。看 `queueWaitMs` 判断是否在等编码线程释放内存，看 `mapCopyMs` 判断回读压力。`writerMs` 是后台管道写入耗时，与渲染重叠。游戏启动和场景加载不计入采集耗时。

## 导出 PNG 后合成 MP4

需要无损逐帧修图时，用 `/director export canopy 24` 写入实例的 `director/frames/<镜头名>-<时间>/`。PNG 从 `000000.png` 开始，`sequence.txt` 记录分辨率、帧率和帧数。有 `complete` 标记表示完成。开始前按 `4 × 宽 × 高 × 帧数` 字节加 512 MiB 估算空间。后台队列与正在编码的图像合计最多 4 张，像素预算 64 MiB。写盘较慢时会等待。

安装 FFmpeg 后，用 PowerShell 在工具包目录执行：

```powershell
./tools/encode.ps1 -Sequence 'D:\Minecraft\director\frames\canopy-实际时间'
```

脚本会检查完整性，以 H.264 编码，在序列同级生成 MP4，已有文件不会覆盖。

**未开放局域网的单人世界默认使用固定时钟。** 多人实况仅固定相机时间，游戏中的生物和机器保持原来的速度。需要倒退时请先录制离线回放。视频不含声音，其他模组的叠层也可能进入截图。拍摄范围受客户端已加载区块限制，镜头会穿过沿途方块。拍摄前请预走路径。相机不移动角色，实况下玩家仍可能受到伤害。

## 指令速查

| 目的 | 指令 |
| --- | --- |
| 面板、帮助、列表 | `/director`、`/director help`、`/director list` |
| 锚点 | `/director anchor set <name>`、`/director anchor look <name>` |
| 预览与定位 | `/director preview <id> [anchor]`、`/director seek <秒>` |
| 控制 | `/director pause`、`/director resume`、`/director stop` |
| 预览速度与循环 | `/director speed <0.05 到 8>`、`/director loop on|off` |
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

`check` 在各加载器的映射类路径上跑十组无窗口回归，包含载具跟踪、当前平台的 JNI 超采样与编码器选择。仅测试独立逻辑时可用 `./tests/verify.ps1 -Gson <gson-2.10.1.jar 的绝对路径>`。另有可选的长视频测试，需要 FFmpeg 和 ffprobe，输出目录每次使用新名称：

```powershell
javac --release 17 -encoding UTF-8 -d build/tests/long-export common/src/main/java/director/capture/ExportPlan.java common/src/main/java/director/capture/VideoPipe.java tests/LongVideoTest.java
java -Xmx32m -cp build/tests/long-export director.capture.LongVideoTest build/tests/long-export/movie
```

执行 `python tools/release.py` 可检查两端 JAR 的许可、原生库及资源，并生成发行包、源码包和校验清单。早期实验见 [RESEARCH.md](RESEARCH.md)。

## 许可

Director 采用 [MIT 许可证](LICENSE)。[NVIDIA 编码头文件](native/include/encoder_api.h)、[AMD AMF](native/amd/LICENSE-AMF.txt) 和 Gradle Wrapper 保留各自的版权与许可声明。
