# 跨平台视频录制与 NVIDIA 显存直编

先运行 `/director movie canopy 30 auto`。打开游戏目录下最新的 `director/movies/canopy-*/`，确认有 `complete`，再看 `video.mp4.stats` 的 `encoder`。想确认某一种硬件能否使用，可指定下表里的模式；显式指定失败会直接报错。

| 平台 | 指定编码器的命令 | 实际路径 |
|---|---|---|
| macOS / Apple M 系列、Intel Mac | `/director movie canopy 30 videotoolbox` | FFmpeg 调用 VideoToolbox，要求硬件编码。剪辑台按 G 可选 VT |
| Windows / AMD Radeon | `/director movie canopy 30 amf` | FFmpeg 调用 AMD AMF |
| Linux / AMD Radeon | `/director movie canopy 30 vaapi` | NV12 上传至 VA-API 设备；也可尝试 `amf` |
| Windows、Linux / NVIDIA | `/director movie canopy 30 gpu` | CUDA / NVENC 显存直编，兼容路径为 `nvenc` |
| Windows、Linux / Intel | `/director movie canopy 30 qsv` | FFmpeg 调用 Quick Sync |

上表列出软件提供的路径。JVM 架构决定加载哪个原生库；硬编能否工作还取决于显卡、系统驱动和本机 FFmpeg。Apple 与 AMD 的硬编都经过 OpenGL 回读，不是 CUDA 显存直编。

### 选择设备与排错

- `auto` 和 `preview` 的回读路径按系统和 OpenGL 渲染器排序，试编码两帧，检测过程中使用正式输出的滤镜、尺寸和色彩转换。macOS 先试 VideoToolbox；Windows Radeon 先试 AMF；Linux Radeon 先试 VA-API，再试 AMF。硬编均不可用时再尝试 libx264。查看 `video.mp4.probe.log` 可定位失败的后端，实际录制日志为 `video.mp4.log`。
- Linux 的 VA-API 默认查找有读写权限的 `/dev/dri/renderD*`，优先使用标识为 AMD 的设备。多卡时可以在启动器的 JVM 参数中指定 `-Ddirector.vaapiDevice=/dev/dri/renderD129`，按本机实际节点替换。
- macOS 上游戏进程若找不到 FFmpeg，可在终端运行 `command -v ffmpeg`，用输出的绝对路径设置 JVM 参数 `-Ddirector.ffmpeg=...`。只列出编码器不保证驱动能创建会话。

### NVIDIA 直编

用 `/director movie canopy 30 gpu` 试录 10 秒。在游戏目录的 `director/movies/` 中打开最新的 canopy 目录。成功时 `video.mp4.stats` 的第一行应为 `encoder=cuda-gl-nvenc-h264`，目录中应有 `complete`。显卡与驱动不支持时该命令会明确报错。使用 `auto` 可在启动失败时回退到 PBO，原因会写入 `video.mp4.fallback.txt`。

## 选择输出模式

| 模式 | 游戏帧如何交给编码器 | 输出 |
| --- | --- | --- |
| gpu | GL 计算着色器 → CUDA 互操作 → NVENC | H.264、8 位、BT.709 |
| hdr | 同一条显存路径，转换为 P010 | HEVC Main 10、BT.2020、PQ |
| auto | 优先尝试 gpu，初始化失败则用 FFmpeg 试编码选择后端 | H.264 |
| nvenc、qsv、amf、vaapi、videotoolbox | 异步 PBO 取回 RGBA，经系统内存送给 FFmpeg 硬编 | H.264 |
| cpu、preview | PBO 回读。cpu 强制 x264，preview 自动选编码器并将宽度限制到 1280 | H.264 |

需要本机 FFmpeg 进行封装。`gpu` 和 `hdr` 只让 FFmpeg 复制压缩码流，因此不会调用 FFmpeg 自带的 NVENC 实现。即使 FFmpeg 依赖的 NVIDIA 编码 API 比驱动更新，也可以先试 `gpu`。影片中途出错会停止并留下未完成的片段，不会在同一文件中切换后端。

## 画幅、景深和快门

```mcfunction
/director optics 4k
/director optics focus 12 4
/director optics shutter 120
/director movie canopy 30 gpu
```

- `optics window` 使用当前窗口尺寸。预设还有 `720p`、`1080p`、`1440p`、`4k`。录制时修改游戏渲染缓冲尺寸，结束后按 GLFW 的实际窗口尺寸恢复。
- `optics focus 12 4` 将 12 格设为清晰平面，散焦半径最大 4 输出像素。第二个参数设为 0 可关闭。使用主渲染目标的深度纹理和近远裁剪面估算距离，透明物体或改写深度的光影可能无法正确对焦。
- `optics shutter 120` 模拟 120° 快门。根据前后两个相机矩阵和当前像素深度重投影，剪辑点和大幅跳变会丢弃历史。只反映机位运动，静止机位下独立运动的物体没有逐物体速度矢量。
- `optics ssaa 4x` 每轴渲染两倍分辨率，在近似线性光空间合并每像素 4 个样本。NVIDIA 直编在计算着色器中完成合并；回读路径由原生 CPU 模块处理底朝上的 RGBA，再交给 FFmpeg。后者的统计文件会显示 `ssaa=native-4x` 和原始回读字节数。4K 输出会请求完整 8K 渲染目标，光影附件、显存和回读压力都会增加。先从 1080p 加 4x 试起。PNG 导出前需 `/director optics ssaa off`。
- `optics reset` 恢复默认窗口、无超采样、无景深和快门。景深、快门与 HDR 仍需要 NVIDIA 显存路径，若不可用会要求显式重置。
- `hdr` 以 203 nit 为漫反射白。普通 Minecraft 最终输出通常已经是 8 位 SDR，写入 PQ 文件时保留原有动态范围，无法恢复光影已经裁掉的亮部。若集成方直接调用 MovieRecorder.capture 并传入线性 Rec.709 RGBA16F/32F 纹理，可保留高于 1.0 的亮部。未写入显示器特定的 HDR10 静态母版元数据。

## 数据传递和开销

三块 OpenGL SSBO 轮换使用，计算着色器直接将底朝上的 RGB 转为行对齐的 NV12 或 P010。每个工作线程处理 4×2 个输出像素。渲染线程插入 GL 同步栅栏，发出命令后继续绘制下一帧。独立编码线程使用与主窗口共享的 OpenGL 上下文，等待栅栏就绪，在该上下文对应的 CUDA 设备上映射缓冲，取出当次有效的设备指针并注册给 NVENC。锁定已编码码流后才解除输入注册和映射。退场时释放缓冲、编码会话和自身持有的 CUDA 上下文引用。

这里的零拷贝限定为**原始视频帧不回到主存**。仍有 GPU 内部的纹理读取、转换和输出缓冲写入，已压缩的访问单元经 JNI 传回 Java，由 FFmpeg 封装为 MP4。`rawReadbackBytes` 依据代码路径记录，不能用作 PCIe 硬件计数器。`compressedBytes` 为实际收到的码流字节数，`submitMs` 记录计算任务提交，`encodeMuxMs` 包含等待 GPU、映射、编码和写入管道的时间。编码器锁定在后台等待，和渲染重叠。渲染线程仅在三槽都忙或收尾时等待队列，耗时计入 `queueWaitMs`。

## 兼容与构建

| 随 JAR 分发的 JNI 库 | Windows | Linux | macOS |
|---|---|---|---|
| `director_resolve`：回读 4× 超采样 | x86-64、ARM64 | x86-64、ARM64 | x86-64、ARM64 |
| `director_nv`：CUDA / NVENC | x86-64 | x86-64、ARM64 | 无 |

原生库按运行游戏的 JVM 架构加载，ARM64 对应 `aarch64`。交叉编译 Linux ARM64 的 NVENC 库不代表所有 ARM 开发板都能直编；必须同时提供 OpenGL 4.3、CUDA 图形互操作、NVENC API 13.0 以及相应驱动库。混合显卡笔记本需确保运行 Minecraft 的 javaw.exe 使用 NVIDIA。JVM 参数 `-Ddirector.disableInterop=true` 可关闭自动互操作探测。

仓库已包含二进制文件。重建时设置 JDK 17 或 21 的 JAVA_HOME。下例使用 Python 3、Zig 0.13.0 和 Windows 的 MSVC，编译时不需要 CUDA Toolkit。第一行跨编译六个通用库，可用 `--os macos --arch aarch64` 等参数单独选择。Linux NVENC 默认编译两种架构，也可使用 `-Arch aarch64`。

```powershell
python native/build-resolve.py --zig C:/tools/zig/zig.exe
./native/build-win.cmd
./native/build-linux.ps1 -Zig C:/tools/zig/zig.exe
./gradlew.bat -p forge check assemble
./gradlew.bat -p neo check assemble
python tools/release.py
```

也可以用 CMake 为本机生成对应库。以下为 Linux 示例。

```sh
cmake -S native -B build/native-linux -DCMAKE_BUILD_TYPE=Release
cmake --build build/native-linux
cmake --install build/native-linux --prefix common/src/main/resources
```

### 验证范围

`check` 在当前 JVM 上调用超采样库并对照浮点参考图，另检查各系统的后端选择。`tools/release.py` 检查两个 JAR 中的九个库、二进制架构与 JNI 名称。跨平台试机时，使用含 Director、LWJGL 3（OpenGL、GLFW）及本机运行库的类路径编译运行 `tests/ReadbackProbe.java`，参数为新输出目录和指定模式（例如 `videotoolbox`、`amf`、`vaapi` 或 `cpu`），macOS 使用 `-XstartOnFirstThread`。测试通过异步和同步两条路径分别输出 12 帧，解码检查运动条、方向和帧数。

开发机验证：Windows x86-64、RTX 4060，通用超采样加 CPU 编码、原生 H.264 与 HEVC PQ 均通过独立 OpenGL 测试。Apple M、AMD 和 Linux ARM64 的硬编及游戏内光影组合仍需对应设备验证。

原生桥采用 [NVIDIA NVENC 编程指南](https://docs.nvidia.com/video-technologies/video-codec-sdk/13.0/nvenc-video-encoder-api-prog-guide/index.html) 和 [CUDA 图形互操作](https://docs.nvidia.com/cuda/cuda-driver-api/group__CUDA__GRAPHICS.html) 的资源注册、映射和释放顺序。`native/include/encoder_api.h` 来自 [nv-codec-headers n13.0.19.0](https://github.com/FFmpeg/nv-codec-headers/blob/n13.0.19.0/include/ffnvcodec/nvEncodeAPI.h)，保留了原始版权和许可。
