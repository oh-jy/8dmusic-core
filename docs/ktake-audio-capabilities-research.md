# KTake 音频能力借鉴评估

调查日期：2026-12-11。KTake 快照为 `48356a85780197a9dfc2d19fc47701a0bbcd84ea`。下文保留实施前的源码调查快照，表中行号和“当前”行为均对应修改前；后续已独立实现统一变调、立体声空间链路修复、外置模型离线分离和 A–B 普通循环。使用说明、验证与限制见 [音频练习功能](audio-practice.md)。

## 先说结论

最值得先做的是统一高质量升降调，其次是可选离线伴奏分离和歌曲 A–B 练习循环。录唱、耳返、补录、自动修音属于后续录唱工作区，需要独立的采集时间轴和干声工程，不能只在播放器上加几个开关。

KTake 公开的只有 macOS v0.12.0 参考源码；README 中 Android 的 QNN NPU、AAudio 和速度数据本次无法从源码核验。其原创代码为专有 Source-Available，禁止未授权商用与免费或收费的二次分发。本项目可借鉴交互与设计，独立实现；Signalsmith Stretch 本身是 MIT 库，可从独立上游引入，保留许可。不能复制 KTake 的业务代码或桥接实现再发行。

- [公开范围](https://github.com/rifflelin/ktake/blob/48356a85780197a9dfc2d19fc47701a0bbcd84ea/README.md#L18)
- [KTake 许可](https://github.com/rifflelin/ktake/blob/48356a85780197a9dfc2d19fc47701a0bbcd84ea/LICENSE#L11)
- [Stretch 上游与 MIT 许可](https://github.com/Signalsmith-Audio/signalsmith-stretch)

## 本项目已有基础与缺口

| 领域 | 当前代码事实 | 对借鉴的影响 |
| --- | --- | --- |
| 实时变速变调 | `SpatialPlayer.kt:395` 使用系统 `AudioTrack.PlaybackParams`；`RadioPlayer.kt:584` 也用系统 pitch | 已有功能入口，但算法与质量由系统实现决定 |
| 离线变调 | `SpatialPlayer.kt:778` 调用 `NativePreprocess`；`NativePreprocess.cpp:57` 先按声道平均成 mono，再重采样和 WSOLA | 播放与导出算法不同；变调导出先丢失原立体声信息，原声预设也无法恢复 |
| 播放录音 | `SpatialPlayer.kt:483` 将送给 AudioTrack 的 PCM 保存 | 截流在系统变速变调之前，不能凭现有注释认定文件与变调后的耳机声音一致 |
| 麦克风录音 | `MainActivityAudioFeatures.kt:302` 开始录音时先暂停播放器；`MicWavRecorder.java:32` 用 MIC，当前调用为 44.1kHz mono 16-bit | 目前不是边播伴奏边录唱，也没有麦克风到耳机的实时监听链路 |
| 音效 | 已有软件 EQ、空间声和混响 | 可复用参数/UI/DSP 经验，但人声轨与伴奏轨应分别处理 |
| 双曲模式 | `core/.../DualAudio.kt:98` 把两首歌曲分置左右声道，并有互换/平衡 | 这是双曲播放，不是干声与立体声伴奏的合唱总线 |
| 离线 AI | sherpa-onnx 仅为可选 ASR，默认无 ASR 包走 compileOnly | 不能视为已经具备通用音乐分离运行时或模型 |

上述为代码路径判断，尚未用实际输出文件复现差异。本项目目前有磁盘 PCM/有界块处理能力，应延用这些能力；不要把源码旧注释中的“全部内存”当作当前存储事实。

## 逐项评估

### 1. 高质量升降调：优先级最高

KTake 的 Mac 播放通过 MTAudioProcessingTap 实时调用 C++ Signalsmith Stretch，范围 ±6 半音；离线预处理用于回听/导出，包含前滚、尾部处理、算法延迟补偿及内容 SHA256+半音缓存。独立上游库提供输入/输出延迟接口。

建议本项目从独立上游 MIT 库做小范围实验：立体声变调放在空间渲染之前，播放、导出与播放录音统一处理结果，避免再次经过系统 pitch。保留当前 ±12 半音功能，先重点评价常用 ±1～±6，不因为上游 UI 范围而直接砍掉现有范围。8D 模式可按既有空间模型需要下混；原声模式应保留立体声。

需要处理 seek、暂停恢复、变速、磁带模式及算法延迟映射，尤其歌词/进度/录音同步。不要把变调引擎直接放进麦克风低延迟监听必经链路。音高变换不是数学意义上的无损，是否更自然必须听测。

- [实时 tap](https://github.com/rifflelin/ktake/blob/48356a85780197a9dfc2d19fc47701a0bbcd84ea/Sources/KTVPro/LivePitchAudioTap.swift#L24)
- [离线缓存](https://github.com/rifflelin/ktake/blob/48356a85780197a9dfc2d19fc47701a0bbcd84ea/Sources/KTVPro/PitchRenderer.swift#L20)
- [上游延迟、seek/flush 说明](https://github.com/Signalsmith-Audio/signalsmith-stretch/blob/main/README.md)

其代码注释的“0ms”不代表算法零延迟；实时路径未显式消费桥暴露的总延迟进行时间补偿。该点应独立设计，不直接照搬。

### 2. 离线伴奏提取：价值高，先验证一个模型

KTake Mac 实现为 CoreML CPU/GPU + Accelerate STFT，模型包括 Mini-BS-RoFormer V2.5、BS-RoFormer Inst Resurrection、Mel-Band RoFormer Karaoke。普通模型约 5.11 秒窗口/25% 重叠，快速模型 8 秒/10%；固定张量、FFT、掩码和输出含义都依模型而定。不能把任意 ONNX 权重套进同一前后处理。移动端 README 另声称 Mini-BS-RoFormer 与 UVR-MDX-NET-Inst_HQ_4 双模型及高通 QNN 回退 CPU，公开代码无法核验。

最值得借鉴的是一次输出时间对齐的伴奏与参考人声。后者可供原伴唱切换、音准引导和后期修音复用，不能只保存伴奏。AI 分离会残留人声、伤乐器或尾音，不能保证任意歌曲都提取干净；L−R 消中置也不是等价替代。

建议先选一个来源与权重许可清楚、Android arm64 能跑通的模型，用 ONNX Runtime 等正式移动运行时评估 CPU 基线，再按实际收益考虑硬件加速。QNN 只适用于兼容设备；不能从芯片含 NPU 推断模型可用。先做可选模型包/导入与大小提示，准备好模型后可断网处理，首期不默认把数百 MB 模型塞入主 APK。型号尚未完成独立许可/速度/质量验证，不在本报告指定为最终选型。

计算放后台，限制线程与峰值内存，分块写盘，处理重叠归一、模型延迟、首尾补齐、取消、磁盘不足和失败恢复。缓存键至少含源内容 hash、模型 hash/version 和处理参数。已有歌曲导入与 WAV 导出可复用；FM 直播不作为完整歌曲分离入口。

- [模型和分块配置](https://github.com/rifflelin/ktake/blob/48356a85780197a9dfc2d19fc47701a0bbcd84ea/Sources/KTVPro/AccompanimentExtractor.swift#L28)
- [伴奏与参考人声保存](https://github.com/rifflelin/ktake/blob/48356a85780197a9dfc2d19fc47701a0bbcd84ea/Sources/KTVPro/AccompanimentExtractor.swift#L117)
- [实际 CPU/GPU 配置](https://github.com/rifflelin/ktake/blob/48356a85780197a9dfc2d19fc47701a0bbcd84ea/Sources/KTVPro/AccompanimentExtractor.swift#L219)
- [ONNX Runtime Mobile](https://onnxruntime.ai/docs/tutorials/mobile/)

KTake 桌面路径同时保留全曲原曲/伴奏/人声数组。仅 5 分钟、44.1kHz、双声道 Float32，一份 PCM 约 101MiB，三份约 303MiB，尚未计张量和模型。Android 不应照搬这种内存布局。KTake 自身许可、推理库许可、各模型权重许可是不同事项。

### 3. 低延迟耳返与人声效果：有用，但属于新的录唱链路

Mac 用 AVAudioEngine 与 HAL 输入，干声写盘和湿声监听分开；监听包含低切/EQ、门限、压缩、混响、延迟。低延迟档使用零前瞻动态处理替换较高延迟处理器。界面延迟为估算，本次没有设备回环实测；Android AAudio 声明也未核验实现。

建议先实现伴奏播放中录入独立干声，并保存输入首帧时间与伴奏输出时钟映射，再做监听。现有 AudioRecord 读循环中直接写文件不适合作低延迟全双工核心。若开展此方向，新增范围受限的 Oboe 全双工录唱引擎，按实际路由协商采样率/缓冲，适配当前 minSdk 24，优先有线/USB，同一采集分为干声存盘与湿声监听。回调不做磁盘写入、模型推理、分配和锁等待；伴奏保留立体声，人声居中，8D 作为可选效果。

蓝牙路由的输入输出延迟及模式切换另测，不承诺同等低延迟；拔耳机/切输出后关闭监听，防止外放反馈。前台麦克风权限、后台录制、音频焦点、中断和断连恢复需要一起处理。产品首期可只称人声效果，不能仅靠门限/EQ/压缩就称广播级。

- [Mac 效果链](https://github.com/rifflelin/ktake/blob/48356a85780197a9dfc2d19fc47701a0bbcd84ea/Sources/KTVPro/AudioEngine.swift#L144)
- [干声保存](https://github.com/rifflelin/ktake/blob/48356a85780197a9dfc2d19fc47701a0bbcd84ea/Sources/KTVPro/RecordingWriter.swift#L4)
- [Android 官方低延迟建议](https://developer.android.com/games/sdk/oboe/low-latency-audio)
- [Oboe 回调约束](https://github.com/google/oboe/blob/main/docs/FullGuide.md)

### 4. 自动修音：先离线、可撤销

KTake 是离线单人声后处理：YIN CMNDF 基频分析、连续发声段分组、参考人声音高匹配、保共振峰变调、平滑曲线和相关性拼接。修音点可视化，允许单点取消/恢复。不是直接给混合歌曲开一个自动修音开关，也不是已证明的实时耳返修音。

建议排在干声录唱和参考人声之后。先做音准提示，再做有限度可撤销修音；保存干声、修音曲线与启用点位。设置置信度门槛，保留颤音/滑音，拒绝在无声/噪声/多声部上强行吸附最近半音。共振峰保持是需要单独配置和验证的能力，不能因换用 Stretch 自动认为所有设置已就绪。

- [分析与修正](https://github.com/rifflelin/ktake/blob/48356a85780197a9dfc2d19fc47701a0bbcd84ea/Sources/KTVPro/VocalPitchCorrection.swift#L24)
- [音岛与边界](https://github.com/rifflelin/ktake/blob/48356a85780197a9dfc2d19fc47701a0bbcd84ea/Sources/KTVPro/VocalPitchCorrection.swift#L626)
- [单点撤销](https://github.com/rifflelin/ktake/blob/48356a85780197a9dfc2d19fc47701a0bbcd84ea/Sources/KTVPro/AutomaticTakeMix.swift#L73)

### 5. 自动混音与母带：先解决人声/伴奏平衡

KTake 有清理、修音、压缩/EQ/轻饱和/去齿音、混响、参考响度平衡、约 2 秒乐句音量跟随，最后两遍渲染限幅。峰值估算采用三次插值，限幅有约 4ms 前瞻。未找到 BS.1770 标准 LUFS/LRA 或 dBTP 合规验证，不能凭宣传认定广播级母带质量。

本项目可先做干声与伴奏独立增益、轻压缩/去齿音、峰值保护、等响度旁路比较及对齐分轨 WAV 导出。需要正式母带目标时，再明确输出用途与响度/真峰值规范，使用标准计量并验收，不把一个固定 LUFS 当所有平台标准。现有 8D limiter 是安全保护，不等同于完成母带。

- [混音主流程](https://github.com/rifflelin/ktake/blob/48356a85780197a9dfc2d19fc47701a0bbcd84ea/Sources/KTVPro/AutomaticTakeMix.swift#L208)
- [master 输出](https://github.com/rifflelin/ktake/blob/48356a85780197a9dfc2d19fc47701a0bbcd84ea/Sources/KTVPro/AutomaticTakeMix.swift#L763)
- [ITU BS.1770 响度与真峰值计量](https://www.itu.int/rec/R-REC-BS.1770/en)

### 6. A–B：循环练习先做，补录后做

A–B 循环可独立服务当前播放器：设起终点、按歌词句子定位、每曲保存调号/歌词偏移/循环范围，切换原伴唱保持位置。这比补录更小，也能直接改善练习体验。但现有 seek 可能重启解码或重建轨道，不能直接用 UI 定时轮询不断 seek 宣称无缝循环；可先做普通循环，低缝循环需要边界 PCM 预缓冲和交接。

补录依赖录唱时间轴。KTake 采用父录音/子补录文件、绑定原伴奏和调号、输入首样本 host time 对齐、只替换选区与实际捕获交集、边界约 12ms crossfade，原版保留。B 点停止在 0.1 秒观察器检查，主要通过后续合成裁切控制选区，不能理解为采样级停止。

建议先建立歌曲时间到输入/输出帧的映射、设备延迟校准及持续时钟漂移处理，再加预滚、A/B 多版本试听和可撤销补录。进度条毫秒显示不代表录音已有相同精度。

- [补录准备与版本](https://github.com/rifflelin/ktake/blob/48356a85780197a9dfc2d19fc47701a0bbcd84ea/Sources/KTVPro/SessionModel.swift#L2433)
- [输入时间对齐](https://github.com/rifflelin/ktake/blob/48356a85780197a9dfc2d19fc47701a0bbcd84ea/Sources/KTVPro/SessionModel.swift#L2170)
- [选区替换与淡化](https://github.com/rifflelin/ktake/blob/48356a85780197a9dfc2d19fc47701a0bbcd84ea/Sources/KTVPro/TakeMix.swift#L130)
- [100ms 观察器](https://github.com/rifflelin/ktake/blob/48356a85780197a9dfc2d19fc47701a0bbcd84ea/Sources/KTVPro/SessionModel.swift#L381)

## 推荐落地顺序与验收

1. 高质量立体声变调 + 播放/录音/导出统一：验证声道隔离、音高比、变速后时长、算法首尾延迟、seek/切参及等响度试听。保留不处理时的旁路。
2. 单模型离线分离实验 + 原伴唱切换；A–B 普通练习循环可独立开发：在 OPPO/Huawei 实机断网验证完整歌曲，记录耗时、峰值内存、存储、发热和失败恢复；先不承诺 NPU 秒级处理。
3. 伴奏同步干声录音 + 对齐分轨 WAV + 基础离线混音：做输入输出回环校准，确认起点和长时间漂移；文件可复现、可重混。
4. 可选有线/USB 低延迟耳返与人声效果：硬件回环测往返延迟分布、欠载、路由切换及持续录音稳定性。
5. 非破坏性补录、参考音准引导、可撤销离线修音和标准化输出：以完整录唱样本验收边界拼接、错音误修、导出与回听一致。

本报告的调研阶段没有执行上述验收。后续实现没有加入录音合成、耳返、自动修音、母带或精准补录。构建成功、源码中有算法或 README 的速度数字，都不能替代真实 Android 设备的声音与性能验收。
