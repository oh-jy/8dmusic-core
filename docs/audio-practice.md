# 变调、A–B 循环与离线分离

本轮范围为播放与导出共用变调引擎、普通 A–B 循环和离线两轨分离。未加入录音合成、实时耳返、自动修音、母带或精准补录。

## 变调与空间音质

现有升降调与变速控件直接使用新的 Signalsmith Stretch 立体声处理器，本地播放、FM 播放及音频导出共用同一实现。支持 ±12 半音和 0.5–2 倍速；正常速度、零变调时直接旁路，避免不必要的处理。磁带模式保留速度与音高联动的行为。切换参数需要重置处理状态，不能视为无缝自动化控制。

变调在空间处理之前执行。标准空间模式此前将输入下混为单声道，会丢失左右声道之间的差信号，反相的伴奏成分甚至相消。本轮保留 mid/side 信息并重建立体声，同时修正原声路径的左右声道顺序。空间模式本身仍包含方向滤波、延迟与混响，其听感与原声有差异；高质量变调不能替代空间链路的音质修复。

## A–B 循环

播放器详情页的“更多”中打开“A–B 循环”，用当前位置标记 A、B，或输入秒数、`mm:ss`、`hh:mm:ss`，然后启用。区间至少 0.25 秒，B 不超过歌曲时长。播放到 B 后跳回 A；清除按钮解除循环。

仅支持可定位的本地正向单路音频，不支持直播、FM 回听、双轨及倒放。换歌、停止或手动定位到区间外会清除循环。此功能使用普通播放定位，循环点可能有短暂间隙，不保证采样级衔接。

## 离线分离

1. 在播放器详情页“更多”打开“伴奏分离”。在线歌曲先下载为本地文件。
2. 选择“从 Release 下载模型”或本地导入符合下述格式的 ZIP。应用验证清单、SHA-256 和 ONNX 输入输出，验证成功后启用模型。
3. 对当前本地歌曲开始分离。完成后可播放伴奏、人声，两份 WAV 同时加入歌曲库。可在处理期间取消。

设置页也提供分离模型管理入口。模型管理提供“高质量模型”“HQ5 模型”和“速度优先模型”：高质量模型保留 UVR MDX NET Inst HQ 4，HQ5 模型使用同架构的 UVR MDX NET Inst HQ 5，速度优先模型使用更小的 UVR MDX NET Inst Main，质量略低但推理更快。点击“下载全部模型”会同时下载并安装三套权重；也可分别本地导入。实际点击“分离当前本地歌曲”时再选择本次使用哪个模型，配置侧不固定默认模型。停用会保留所有已安装模型和已有分离结果，重新启用即可继续处理。模型权重使用独立资源包，当前支持 MDX STFT 接口。

高质量模型远端附件名为 `separation-model.zip`，HQ5 模型远端附件名为 `separation-model-hq5.zip`，速度优先模型远端附件名为 `separation-model-fast.zip`，均随正式 GitHub Release 发布。下载从最新 Release 读取附件和 SHA-256，支持 GitHub 与现有镜像回退，校验通过后原子替换对应模型。网络中断、取消或错误包会保留之前的模型。首次下载模型时会同时获取共用的推理运行时 `inference-runtime.zip`；也可在“推理运行时”管理中单独下载或本地导入。

分离在设备 CPU 上运行，通常使用两个并行任务和 ONNX Runtime 的 4 个推理线程；小于 4 核的设备会降为单任务。速度、内存和温升取决于设备及模型。相邻片段并行计算，再按原顺序加权重叠合并，因此并行不会改变输出时间轴。每段只读取并重采样一次，原始音轨直接从同一段输入中取得，避免重复 I/O。结果按解码内容与模型清单缓存，临时文件在作业退出时清理。结果和模型保存在应用私有目录，卸载会清除。关闭面板后任务继续，但当前未接入前台服务，系统结束应用进程会中断任务。模型导入会实际加载模型，低内存设备仍可能受系统内存限制。

分离界面把模型配置与当前任务分开：主面板显示模型状态、当前歌曲、阶段、百分比、已用时间和结果；模型下载、导入及启停位于“分离模型管理”。设置页也可直接进入模型管理。

## 模型 ZIP 格式

ZIP 根目录恰好包含 `manifest.json`、`model.onnx`、`LICENSE.txt` 三个普通文件，不允许目录、重复项或其他路径。模型最大 256 MiB，清单与许可证分别最大 64 KiB。

Release 的高质量分离包使用 UVR-MDX-NET-Inst_HQ_4 原始权重。参数来自 UVR 对权重末尾 10000 KiB 的 MD5 `0f2a6bc5b49d87d64728ee40e23bceb1` 对应配置，见 `docs/models/separation-config.json`。HQ5 分离包使用 UVR-MDX-NET-Inst_HQ_5 原始权重，末尾 MD5 `cb790d0c913647ced70fc6b38f5bea1a` 对应配置见 `docs/models/separation-hq5-config.json`。许可依据和署名保存在 `docs/models/separation-LICENSE.txt`。以下示例说明通用格式。

```json
{
  "format": "mdx-stft-v1",
  "name": "供应方确认的模型名称",
  "sha256": "由打包工具填写模型文件的64位SHA-256",
  "sampleRate": 44100,
  "fftSize": 5120,
  "hopLength": 1024,
  "bins": 2560,
  "timeFrames": 256,
  "target": "instrumental",
  "compensation": 1.0
}
```

输入和输出均须为 float32 `[1, 4, bins, timeFrames]`，只有一个输入和一个输出；动态维度允许 `-1`。通道顺序为左声道实部、左声道虚部、右声道实部、右声道虚部。使用周期 Hann 窗、居中反射填充、未归一化正向 FFT 和归一化逆变换。输出须为估计声部的复数谱，不接受掩码或时域输出。`target` 是模型实际预测的 `vocals` 或 `instrumental`；另一轨由原音减去该输出获得。不得根据模型文件名猜测声部。

`sampleRate` 为 16000–48000；`fftSize` 支持 1024、2048、3072、4096、5120、6144、7680、8192；`hopLength` 为 128 至 FFT 长度一半；`bins` 至多 FFT 长度一半加一；`timeFrames` 为 32–256。每段有效帧数 `hopLength × (timeFrames−1) − fftSize` 至少为一个 FFT 长度，单个输入不超过 4194304 个 float。`compensation` 为 0.1–2，默认 1，应使用模型提供方确认的补偿值。推理去除两端上下文，对相邻有效区间做 50% 加权重叠相加。

将不含 `sha256` 的配置保存为 JSON，准备模型提供方的真实许可证后，可使用 Python 3.11 或更新版本打包：

```powershell
python tools/package-separation-model.py --model path/to/model.onnx --config path/to/config.json --license path/to/LICENSE.txt --output path/to/model-pack.zip
```

工具自动计算 SHA-256 并拒绝覆盖现有输出。应用导入时仍会检查参数、哈希及实际 ONNX 接口。

## ASR 模型管理

设置页和 FM 详情页“更多”中的“ASR 离线字幕”支持从 Release 下载、从本地导入、启用、停用和取消下载。启用后在播放 FM 直播时识别中文语音，停用会释放识别器并保留模型。更换模型前先停用。

远端附件名为 `asr-model.zip`，ZIP 根目录包含 `model.int8.onnx`、`tokens.txt`、`bbpe.model` 和 `LICENSE.txt`。当前支持 `sherpa-onnx-streaming-zipformer-small-ctc-zh-int8-2025-04-01`，导入时核对三个文件的固定 SHA-256，防止不兼容模型进入 JNI。ASR 的 `libsherpa-onnx-jni.so` 与分离使用的 `libonnxruntime.so` 从主 APK 移出，统一由 `inference-runtime.zip` 提供并在运行时校验、动态加载；首次下载模型时会自动获取。停用状态和模型选择会持久保存。

`inference-runtime.zip` 根目录包含 `libsherpa-onnx-jni.so`、`libonnxruntime.so` 和 `LICENSE.txt`。两个库在导入时按固定 SHA-256 校验，缺失或校验失败时不会调用 JNI，而是提示先安装运行时。主 APK 保留 `libonnxruntime4j_jni.so` 作为 Java 桥接库，它依赖外置的 `libonnxruntime.so`。

模型的 checkpoint、授权和转换来源见 `docs/models/asr-NOTICE.txt`。准备对应的官方模型目录后，使用同一工具打包。

```powershell
python tools/package-separation-model.py --kind asr --model path/to/sherpa-model-directory --license docs/models/asr-NOTICE.txt --output build/deliveries/asr-model.zip
python tools/package-separation-model.py --model path/to/UVR-MDX-NET-Inst_HQ_4.onnx --config docs/models/separation-config.json --license docs/models/separation-LICENSE.txt --output build/deliveries/separation-model.zip
python tools/package-separation-model.py --model path/to/UVR-MDX-NET-Inst_HQ_5.onnx --config docs/models/separation-hq5-config.json --license docs/models/separation-LICENSE.txt --output build/deliveries/separation-model-hq5.zip
python tools/package-separation-model.py --model path/to/UVR-MDX-NET-Inst_Main.onnx --config docs/models/separation-fast-config.json --license docs/models/separation-LICENSE.txt --output build/deliveries/separation-model-fast.zip
python tools/package-inference-runtime.py --output build/deliveries/inference-runtime.zip
```

ASR 打包工具会附上完整 Apache-2.0 许可。两种资源包均可从 Release 手动下载后在应用中本地导入，启用后的推理可离线使用。

## 验证范围

`native/audio-quality-test.cpp` 覆盖零变调旁路、变速长度、升调频率、声道隔离、STFT 往返误差和标准空间模式的差信号保留；`NativeSpatialStreamTest.cpp` 覆盖流式空间处理一致性；JVM 测试覆盖 A–B 区间与模型包校验。

`native/check-separation.py` 配合 `native/separation-stft-tool.cpp`，已使用真实 ONNX 模型和合成双声道信号对比 NumPy/ONNX Runtime 参考：谱最大误差约 `1.53e-5`，波形误差约 `5.86e-8`，两轨相加误差约 `4.66e-10`。这些是桌面数值和模型接口验证，不代表手机处理速度或真实歌曲分离质量。空间模式清晰度、手机上的连续变调、分离完整流程和实际听感仍需实机验收。

在 PKB110 上使用 24 秒合成双声道测试音频跑完整分离任务，耗时约 64.5 秒，其中解码约 15.5 秒；两轨各 4,233,644 字节。该数字只代表当时设备与温度状态，真实歌曲、存储速度和热降频会造成差异。

同一设备改用 12 秒测试音频对比：2 个任务 + 2 个推理线程时完整任务约 42.5 秒，2 个任务 + 4 个推理线程约 27.5～39 秒；6/8 线程、XNNPACK 和 NNAPI 均未更快或出现运行失败，因此默认采用 2 任务 + 4 线程。
