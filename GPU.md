# 从 OpenGL 直接录制视频

用 `/director movie canopy 30 gpu` 试录 10 秒。在游戏目录的 `director/movies/` 中打开最新的 canopy 目录。成功时 `video.mp4.stats` 的第一行应为 `encoder=cuda-gl-nvenc-h264`，目录中应有 `complete`。显卡与驱动不支持时该命令会明确报错。使用 `auto` 可在启动失败时回退到 PBO，原因会写入 `video.mp4.fallback.txt`。

## 选择输出模式

| 模式 | 游戏帧如何交给编码器 | 输出 |
| --- | --- | --- |
| gpu | GL 计算着色器 → CUDA 互操作 → NVENC | H.264、8 位、BT.709 |
| hdr | 同一条显存路径，转换为 P010 | HEVC Main 10、BT.2020、PQ |
| auto | 优先尝试 gpu，初始化失败则用 FFmpeg 试编码选择后端 | H.264 |
| nvenc、qsv、amf、videotoolbox | 异步 PBO 取回 RGBA，经系统内存送给 FFmpeg 硬编 | H.264 |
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
- `optics ssaa 4x` 每轴渲染两倍分辨率，在计算着色器内以 32×16 输出像素为一组，在近似线性光空间合并每像素 4 个样本。`optics ssaa off` 关闭。4K 输出会请求完整 8K 渲染目标，非分片重绘世界，光影包的多个附件也会变大。显存紧张时优先选择 1080p 加 4x，或直接 4K。
- `optics reset` 恢复默认窗口、无超采样、无景深和快门。高级光学选项需要 GPU 路径，若不可用会要求显式重置，以免悄悄丢失效果。
- `hdr` 以 203 nit 为漫反射白。普通 Minecraft 最终输出通常已经是 8 位 SDR，写入 PQ 文件时保留原有动态范围，无法恢复光影已经裁掉的亮部。若集成方直接调用 MovieRecorder.capture 并传入线性 Rec.709 RGBA16F/32F 纹理，可保留高于 1.0 的亮部。未写入显示器特定的 HDR10 静态母版元数据。

## 数据传递和开销

三块 OpenGL SSBO 轮换使用，计算着色器直接将底朝上的 RGB 转为行对齐的 NV12 或 P010。每个工作线程处理 4×2 个输出像素。渲染线程插入 GL 同步栅栏，发出命令后继续绘制下一帧。独立编码线程使用与主窗口共享的 OpenGL 上下文，等待栅栏就绪，在该上下文对应的 CUDA 设备上映射缓冲，取出当次有效的设备指针并注册给 NVENC。锁定已编码码流后才解除输入注册和映射。退场时释放缓冲、编码会话和自身持有的 CUDA 上下文引用。

这里的零拷贝限定为**原始视频帧不回到主存**。仍有 GPU 内部的纹理读取、转换和输出缓冲写入，已压缩的访问单元经 JNI 传回 Java，由 FFmpeg 封装为 MP4。`rawReadbackBytes` 依据代码路径记录，不能用作 PCIe 硬件计数器。`compressedBytes` 为实际收到的码流字节数，`submitMs` 记录计算任务提交，`encodeMuxMs` 包含等待 GPU、映射、编码和写入管道的时间。编码器锁定在后台等待，和渲染重叠。渲染线程仅在三槽都忙或收尾时等待队列，耗时计入 `queueWaitMs`。

## 兼容与构建

原生桥面向 Windows / Linux x86-64 的 NVIDIA GPU，需要支持 OpenGL 4.3、CUDA 图形互操作和 NVENC API 13.0 的驱动。混合显卡笔记本需确保运行 Minecraft 的 javaw.exe 使用 NVIDIA。其他硬件与 macOS 继续使用便携管道。JVM 参数 `-Ddirector.disableInterop=true` 可关闭自动互操作探测。

使用 JDK 17 或 21，设置 JAVA_HOME。原生库生成后再构建模组。编译时不需要完整 CUDA Toolkit。

```powershell
./native/build-win.cmd
./native/build-linux.ps1 -Zig C:/tools/zig/zig.exe
./gradlew.bat -p forge assemble
./gradlew.bat -p neo assemble
```

Linux 本机构建也可在 Director 根目录执行以下命令。

```sh
cmake -S native -B build/native-linux -DCMAKE_BUILD_TYPE=Release
cmake --build build/native-linux
cmake --install build/native-linux --prefix common/src/main/resources
```

原生桥采用 [NVIDIA NVENC 编程指南](https://docs.nvidia.com/video-technologies/video-codec-sdk/13.0/nvenc-video-encoder-api-prog-guide/index.html) 和 [CUDA 图形互操作](https://docs.nvidia.com/cuda/cuda-driver-api/group__CUDA__GRAPHICS.html) 的资源注册、映射和释放顺序。`native/include/encoder_api.h` 来自 [nv-codec-headers n13.0.19.0](https://github.com/FFmpeg/nv-codec-headers/blob/n13.0.19.0/include/ffnvcodec/nvEncodeAPI.h)，保留了原始版权和许可。
