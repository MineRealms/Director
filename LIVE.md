# 实时录制玩家画面

## Cross-dimension live capture

Live capture keeps the same frame sequence when the player changes dimensions. The render world is handed off to the new client level, so a single `/director live` recording can include a launch, a natural dimension transfer, an orbital approach, and an interior move. Static shot playback still requires one client level per shot.

输入 `/director live` 开始，按 **F9** 或输入 `/director stop` 保存。无需镜头、锚点或脚本。录制过程中照常操作玩家和切换视角。默认使用 `auto` 输出无声 MP4，需要本机 FFmpeg。也可以指定[视频编码模式](README.md#直接录制-mp4)，例如 `/director live cpu`。没有 FFmpeg 时可用 `/director live png` 先存无损图片。

| 场景 | 选择 | 时间和帧数 |
| --- | --- | --- |
| 直接录玩家画面，单人、多人或局域网 | `/director live` | 每次有效渲染保存一帧，无采样帧率上限。最长 30 分钟或 999999 帧，以先到者为准 |
| 多人或开放局域网，按脚本运镜 | `/director clock auto` 后用 `/director movie canopy 60 auto` 或 `/director export canopy 60` | 实时运镜，60 是采样上限。延迟后直接取当前时刻，不补历史帧 |
| 私人单人世界，按脚本运镜 | `/director clock auto` 后用同一组镜头指令 | 使用[固定步长](CLOCK.md)，10 秒 × 60 fps 输出 600 帧；离线回放按回放时间轴采样 |

例如，实时录制 10 秒，客户端平均只渲染出 15 FPS，即约 150 帧。成片仍长 10 秒；一次 200 毫秒的卡顿表现为画面保持约 200 毫秒。帧间隔来自每次渲染开始时的单调时钟。录制和编码本身可能降低游戏帧率，遇到瓶颈可降低分辨率或改用显卡编码。各编码路径使用有容量限制的队列，满时等候编码器。

## 暂停、结束和限制

- `/director pause` 暂停，`/director resume` 继续。聊天框、菜单、资源重载界面及游戏暂停期间不取帧，暂停时间从片长扣除。联网世界仍会前进，恢复时可能出现位置跳变。
- 实时录制已有至少一帧时，F9 或 `/director stop` 会完成已录部分。首帧前停止、编码失败、尺寸变化或异常中断不会生成 `complete`。私人单人固定步长导出中，F9 的含义仍是中止。
- 多人及开放局域网的镜头导出只允许实时录制；`clock camera` 同样按实时运行。若上次选了 `clock fixed`，先切回 `clock auto`。显式 `live` 独立于镜头时钟偏好，使用前请退出离线回放。
- 实时录制只保存渲染出的画面。多人和开放局域网不提供演员控制、世界场景录制或回放。需要重新运镜的离线素材请在私人单人世界使用[回放功能](REPLAY.md)。

## 文件与转码

直接录制的文件在实例目录 `director/movies/live-<时间>/video.mp4` 或 `director/frames/live-<时间>/`；脚本运镜按镜头 ID 命名。看到同目录的 `complete` 后再取用。

- `sequence.txt`：`clock=live`，`frames` 为实际帧数，`maxFrames` 为预算，`durationUs` 为总微秒数。玩家画面标记 `uncapped=true`，其中 `fps=60` 只是初始化编码器的标称值。脚本运镜时 `fps` 则是采样上限。
- `timestamps-us.txt`：前 N 行是 N 张画面相对于首帧的显示时间，首行是 0；末行是片尾时间。相邻行之差是该帧的显示时长，单位微秒。最后一行不对应额外图片。
- MP4：编码器按提交顺序输出，结束时按时间表重写单视频轨的样本时长和片长，不重新编码。若检测到帧数不符、帧重排或不兼容索引，则终止封装。

PNG 逐帧修图后保留文件名、帧数和时间表。用带 `libx264` 和 `setts` 的 FFmpeg 转码，脚本会保留可变帧间隔与尾帧时长。普通固定帧率序列仍按原来的 fps 合成。

```powershell
./tools/encode.ps1 -Sequence 'D:\Minecraft\director\frames\live-20261221-120000-000'
ffprobe -v error -show_entries packet=pts_time,duration_time -of csv=p=0 'D:\Minecraft\director\frames\live-20261221-120000-000.mp4'
```

## 验证

下面的独立测试需要 Java 17、FFmpeg、ffprobe 和 PowerShell。最后一行每次使用新目录；它检查 CPU 管道、H.264 码流封装及 PNG 转码，逐包对照单帧、不均匀帧间隔和约 120 FPS 三组样本，并实际解码。

```powershell
$src = 'common/src/main/java/director'
javac --release 17 -encoding UTF-8 -d build/tests/live-classes "$src/clock/LiveClock.java" "$src/capture/LiveMp4.java" "$src/capture/VideoPipe.java" "$src/capture/AnnexBMuxer.java" tests/LiveClockTest.java tests/LiveMovieProbe.java
java -cp build/tests/live-classes director.clock.LiveClockTest
java -cp build/tests/live-classes director.capture.LiveMovieProbe build/tests/live-run-01 tools/encode.ps1
```

游戏内还需分别在私人单人、开放局域网和远程服务器检查：录制中改变渲染帧率，暂停数秒再恢复并提前结束；对照 `frames`、逐包时间戳和去掉暂停后的时长。多人尝试 `clock fixed` 应被拒绝，私人世界固定步长录制中开放局域网应释放服务器时钟。独立测试不验证游戏事件、显卡驱动或具体服务端环境。
