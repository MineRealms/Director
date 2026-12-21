# 跨平台视频录制与显存直编

先运行 `/director movie canopy 30 auto`。打开游戏目录下最新的 `director/movies/canopy-*/`，确认有 `complete`，再看 `video.mp4.stats` 的 `encoder`。想确认某一种硬件能否使用，可指定下表里的模式；显式指定失败会直接报错。

| 平台 | 指定编码器的命令 | 实际路径 |
|---|---|---|
| macOS / Apple M 系列、Intel Mac | `/director movie canopy 30 metal` | IOSurface → Metal → VideoToolbox；回读模式 `videotoolbox`（剪辑台 VT） |
| Windows / AMD Radeon | `/director movie canopy 30 amf_gpu` | OpenGL → D3D11 → AMF；回读模式 `amf` |
| Linux / AMD Radeon | `/director movie canopy 30 amf_gpu` | OpenGL → Vulkan → AMF；回读模式 `vaapi` 或 `amf` |
| Windows、Linux / NVIDIA | `/director movie canopy 30 gpu` | CUDA / NVENC 显存直编，兼容路径为 `nvenc` |
| Windows、Linux / Intel | `/director movie canopy 30 qsv` | FFmpeg 调用 Quick Sync |

上表列出软件提供的路径。JVM 架构决定加载哪个原生库；硬编能否工作还取决于显卡、系统驱动和本机 FFmpeg。Apple 和 AMD 的新直编后端目前是实验性功能。初次使用建议先导出一条短镜头，检查颜色、方向和帧数。

### 选择设备与排错

- `gpu` 按运行游戏的渲染设备选择一种直编后端，初始化失败时报错。`auto` 同样先尝试直编，若驱动、原生库或共享纹理初始化失败，会写入 `video.mp4.fallback.txt` 后尝试兼容回读。添加 JVM 参数 `-Ddirector.disableInterop=true` 可让 `auto` 直接使用回读。
- 剪辑台按 G 可轮换编码模式，`METAL` 和「AMF直」对应原生直编，`VT` 和 `AMF` 对应 FFmpeg 回读硬编。显式指定某个后端时不会悄悄换用软件编码。

- `auto` 和 `preview` 的回读路径按系统和 OpenGL 渲染器排序，试编码两帧，检测过程中使用正式输出的滤镜、尺寸和色彩转换。macOS 先试 VideoToolbox；Windows Radeon 先试 AMF；Linux Radeon 先试 VA-API，再试 AMF。硬编均不可用时再尝试 libx264。查看 `video.mp4.probe.log` 可定位失败的后端，实际录制日志为 `video.mp4.log`。
- Linux 的 VA-API 默认查找有读写权限的 `/dev/dri/renderD*`，优先使用标识为 AMD 的设备。多卡时可以在启动器的 JVM 参数中指定 `-Ddirector.vaapiDevice=/dev/dri/renderD129`，按本机实际节点替换。
- macOS 上游戏进程若找不到 FFmpeg，可在终端运行 `command -v ffmpeg`，用输出的绝对路径设置 JVM 参数 `-Ddirector.ffmpeg=...`。只列出编码器不保证驱动能创建会话。

### 检查实际后端

用 `/director movie canopy 30 gpu` 试录 10 秒。打开最新的 canopy 目录，确认 `complete`、`frames=300` 和 `rawReadbackBytes=0`。检查 `video.mp4.stats` 中的 `encoder`：

| 标识 | 条件 |
|---|---|
| `metal-videotoolbox-h264` | macOS 11 及以上，当前 CGL 上下文、可用于 FBO 的 IOSurface、Metal 和 VideoToolbox 硬件 H.264 |
| `d3d11-amf-h264` | Windows x86-64，游戏使用 AMD GPU，驱动提供 AMF、D3D11 和 GL 共享纹理；依次尝试 NT 键控互斥、KMT 或 WGL 互操作 |
| `vulkan-amf-h264` | Linux x86-64，AMF 运行库、Vulkan 1.3、OpenGL 外部内存与信号量 FD 扩展。GL 与 Vulkan 必须报告匹配的设备和驱动 UUID |
| `cuda-gl-nvenc-h264` | Windows x86-64 或 Linux x86-64 / ARM64，支持 CUDA 图形互操作和 NVENC 的 NVIDIA GPU |

## 选择输出模式

| 模式 | 游戏帧如何交给编码器 | 输出 |
| --- | --- | --- |
| gpu | 按平台选择 NVIDIA、Metal 或 AMF 直编 | H.264、8 位、BT.709 |
| metal、amf_gpu | 指定 Metal 或 AMF 直编，GPU 完成色彩转换 | H.264、8 位、BT.709 |
| hdr | NVIDIA 显存路径，转换为 P010 | HEVC Main 10、BT.2020、PQ |
| auto | 优先尝试 gpu，初始化失败则用 FFmpeg 试编码选择后端 | H.264 |
| nvenc、qsv、amf、vaapi、videotoolbox | 异步 PBO 取回 RGBA，经系统内存送给 FFmpeg 硬编 | H.264 |
| cpu、preview | PBO 回读。cpu 强制 x264，preview 自动选编码器并将宽度限制到 1280 | H.264 |

所有视频输出都需要本机 FFmpeg。直编模式中 FFmpeg 仅封装已压缩的码流，不要求 FFmpeg 自带对应的硬件编码器。影片中途出错会停止并留下未完成的片段，不会在同一文件中切换后端。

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
- `optics ssaa 4x` 每轴渲染两倍分辨率。Metal / AMF 直编在共享纹理传递时使用 OpenGL 双线性缩小，NVIDIA 计算着色器和 CPU 回读路径则按近似线性光合并样本，明暗交界的效果会有差别。回读模式的统计文件会显示 `ssaa=native-4x` 和原始回读字节数。4K 输出会请求完整 8K 渲染目标，光影附件、显存和回读压力都会增加。先从 1080p 加 4x 试起。PNG 导出前需 `/director optics ssaa off`。
- `optics reset` 恢复默认窗口、无超采样、无景深和快门。景深、快门与 HDR 仍需要 NVIDIA 显存路径，若不可用会要求显式重置。
- `hdr` 以 203 nit 为漫反射白。普通 Minecraft 最终输出通常已经是 8 位 SDR，写入 PQ 文件时保留原有动态范围，无法恢复光影已经裁掉的亮部。若集成方直接调用 MovieRecorder.capture 并传入线性 Rec.709 RGBA16F/32F 纹理，可保留高于 1.0 的亮部。未写入显示器特定的 HDR10 静态母版元数据。

## 数据传递和开销

### Apple 和 AMD

Java 在渲染线程上把画面上下翻转到共享纹理，恢复游戏的帧缓冲、裁剪和 sRGB 状态，再由原生编码器消费该纹理。同步时会等待 GL 完成，不能把减少回读等同于保证实时帧率。这里的「直编」指 Director 不把原始像素搬进 CPU 缓冲区；GPU 之间仍有转换、拷贝和等待。

- **Apple**：CGL 和 Metal 共享 BGRA IOSurface，Metal 计算内核按 BT.709 转为视频范围 NV12，直接写入 VideoToolbox 分配的像素缓冲池。要求硬件 AVC，关闭帧重排。
- **Windows AMD**：与 GL 设备匹配的 D3D11 设备复制共享图像到 AMF 自有纹理，AMF 在 DX11 上转换 NV12 并提交 AVC 编码。
- **Linux AMD**：导出设备本地 Vulkan 图像，GL 通过文件描述符导入，以双向信号量交接；Vulkan 再复制到 AMF 持有的图像中。只有 VA-API 的驱动仍可用 `vaapi` 录制。

JNI 仅向 Java 返回压缩后的 H.264 字节，允许延迟输出。结束时排空编码器，并用 FFmpeg 的 `video.mp4.progress` 比对封装帧数；不匹配则不发布 `video.mp4`。中断后以目录里的 `complete` 为准。

### NVIDIA

三块 OpenGL SSBO 轮换使用，计算着色器直接将底朝上的 RGB 转为行对齐的 NV12 或 P010。每个工作线程处理 4×2 个输出像素。渲染线程插入 GL 同步栅栏，发出命令后继续绘制下一帧。独立编码线程使用与主窗口共享的 OpenGL 上下文，等待栅栏就绪，在该上下文对应的 CUDA 设备上映射缓冲，取出当次有效的设备指针并注册给 NVENC。锁定已编码码流后才解除输入注册和映射。退场时释放缓冲、编码会话和自身持有的 CUDA 上下文引用。

这里的零拷贝限定为**原始视频帧不回到主存**。仍有 GPU 内部的纹理读取、转换和输出缓冲写入，已压缩的访问单元经 JNI 传回 Java，由 FFmpeg 封装为 MP4。`rawReadbackBytes` 依据代码路径记录，不能用作 PCIe 硬件计数器。`compressedBytes` 为实际收到的码流字节数，`submitMs` 记录计算任务提交，`encodeMuxMs` 包含等待 GPU、映射、编码和写入管道的时间。编码器锁定在后台等待，和渲染重叠。渲染线程仅在三槽都忙或收尾时等待队列，耗时计入 `queueWaitMs`。

## 兼容与构建

| 随 JAR 分发的 JNI 库 | Windows | Linux | macOS |
|---|---|---|---|
| `director_resolve`：回读 4× 超采样 | x86-64、ARM64 | x86-64、ARM64 | x86-64、ARM64 |
| `director_nv`：CUDA / NVENC | x86-64 | x86-64、ARM64 | 无 |
| `director_metal`：Metal / VideoToolbox | 无 | 无 | x86-64、ARM64 |
| `director_amf`：D3D11 或 Vulkan / AMF | x86-64 | x86-64 | 无 |

原生库按运行游戏的 JVM 架构加载，ARM64 对应 `aarch64`。交叉编译 Linux ARM64 的 NVENC 库不代表所有 ARM 开发板都能直编；必须同时提供 OpenGL 4.3、CUDA 图形互操作、NVENC API 13.0 以及相应驱动库。混合显卡笔记本需确保运行 Minecraft 的 javaw.exe 使用 NVIDIA。JVM 参数 `-Ddirector.disableInterop=true` 可关闭自动互操作探测。

仓库已包含二进制文件。重建时设置 JDK 17 或 21 的 JAVA_HOME。下例使用 Python 3、Zig 0.13.0 和 Windows 的 MSVC，编译时不需要 CUDA Toolkit。第一行跨编译六个通用库，可用 `--os macos --arch aarch64` 等参数单独选择。Linux NVENC 默认编译两种架构，也可使用 `-Arch aarch64`。

```powershell
python native/build-resolve.py --zig C:/tools/zig/zig.exe
./native/build-win.cmd
./native/build-linux.ps1 -Zig C:/tools/zig/zig.exe
python native/amd/fetch-sdk.py
./native/amd/windows/build.cmd
python native/amd/linux/build.py --zig C:/tools/zig/zig.exe
python native/apple/cross.py --zig C:/tools/zig/zig.exe --sdk C:/SDKs/MacOSX.sdk
./gradlew.bat -p forge check assemble
./gradlew.bat -p neo check assemble
python tools/release.py
```

AMF 构建脚本依赖 Git，使用固定版本的 [AMD AMF 1.5.3](https://github.com/GPUOpen-LibrariesAndSDKs/AMF/tree/57ee0cfb0e1a08d9041f77435653794c1b012be0) 头文件，Linux 还会获取 Vulkan-Headers 1.3.290。运行时从系统驱动加载 AMF，不分发驱动。Apple 交叉编译需要本地 macOS SDK，也可以在 Mac 上执行 `bash native/apple/build.sh` 生成两份库并签名。

原有 CMake 入口用于本机的通用缩小库和适用的 NVIDIA 桥。以下为 Linux 示例。

```sh
cmake -S native -B build/native-linux -DCMAKE_BUILD_TYPE=Release
cmake --build build/native-linux
cmake --install build/native-linux --prefix common/src/main/resources
```

### 验证范围

`check` 在当前 JVM 上调用超采样库并对照浮点参考图，另检查各系统的后端选择。`tools/release.py` 检查两个 JAR 中的 13 个库、二进制架构与 JNI 名称。

使用含 Director、LWJGL 3（OpenGL、GLFW）及本机运行库的类路径编译运行 `tests/ReadbackProbe.java`。参数为新输出目录、指定模式和可选的期望后端。macOS 使用 `-XstartOnFirstThread`。例如 `director.capture.ReadbackProbe build/probe-mac metal` 或 `director.capture.ReadbackProbe build/probe-radeon amf_gpu`。测试先检查取消行为，再录制 12 帧，解码检查移动色条、方向和帧数。也可运行 `SharedSurfaceProbe` 独立检查纹理传递，或 `AnnexBMuxerProbe <新目录>` 检查完整、截断和取消三种结果。

开发机验证：Windows x86-64、RTX 4060，普通 2D 和矩形纹理的翻转、缩放与 GL 状态恢复通过。已验证 Windows AMF 拒绝不匹配的 GPU 后，同一上下文仍可正常录制。Linux AMD 库仅检查了加载和异常路径。Apple M、AMD 和 Linux ARM64 的实际硬编、游戏内光影组合仍需对应设备验证。

原生桥采用 [NVIDIA NVENC 编程指南](https://docs.nvidia.com/video-technologies/video-codec-sdk/13.0/nvenc-video-encoder-api-prog-guide/index.html) 和 [CUDA 图形互操作](https://docs.nvidia.com/cuda/cuda-driver-api/group__CUDA__GRAPHICS.html) 的资源注册、映射和释放顺序。`native/include/encoder_api.h` 来自 [nv-codec-headers n13.0.19.0](https://github.com/FFmpeg/nv-codec-headers/blob/n13.0.19.0/include/ffnvcodec/nvEncodeAPI.h)，保留了原始版权和许可。
