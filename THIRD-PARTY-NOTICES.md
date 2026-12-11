# 第三方依赖与许可证

## 运行时构建依赖

| 组件 | 用途 | 许可证/来源 |
|---|---|---|
| AndroidX Core KTX 1.13.1 | Android 基础能力 | Apache-2.0，Google / Android Open Source Project |
| AndroidX AppCompat 1.7.0 | Activity 与兼容 UI | Apache-2.0，Google / Android Open Source Project |
| Kotlin 2.2.0 / Kotlin Stdlib | Kotlin 编译与运行时 | Apache-2.0，JetBrains |
| Android SDK / NDK | 平台 API、MediaCodec、AudioTrack、原生构建 | Android SDK 许可，Google |
| ICU / Android `Transliterator` | 歌词繁简转换 | ICU License，Unicode / ICU 项目 |
| Signalsmith Stretch 1.3.2 | 立体声变速、升降调 | MIT；上游 `88061fd4eda56a2353c5d65c74aa3f4ccf76f9da`，见 `native/signalsmith-stretch/LICENSE.txt` |
| Signalsmith Linear | FFT / STFT | MIT；上游 `7bb1c8f36794d6980080ce817c91f8da8fe56a66`，见 `native/signalsmith-linear/LICENSE.txt` |
| ONNX Runtime Android 1.20.0 | 外置 MDX 模型离线推理 | MIT，Microsoft |
| sherpa-onnx v1.13.8，静态链接 ONNX Runtime 1.28.2 | 外置中文 ASR 模型流式推理 | Apache-2.0，k2-fsa；内含 ORT 为 MIT；见 APK `res/raw/audio_licenses.txt` |

AndroidX/Kotlin 的完整许可证可由对应官方仓库和 Maven 包获取。公开二进制分发时应将本文件及必要的依赖许可文本加入“关于/开源许可”页面或随包声明。

上述音频组件的许可文本随 APK 保存为 `res/raw/audio_licenses.txt`。源码来源分别为 https://github.com/Signalsmith-Audio/signalsmith-stretch 、https://github.com/Signalsmith-Audio/linear 、https://github.com/microsoft/onnxruntime 和 https://github.com/k2-fsa/sherpa-onnx 。KTake 用于设计研究。模型权重通过独立 ZIP 分发，每包保留自身的 `LICENSE.txt`。

Sherpa 使用上游静态链接发布件 `sherpa-onnx-static-link-onnxruntime-1.13.8.aar`，SHA-256 为 `b22c3fc1b6a45666d28892bb2f7694beeb77a8362d7ebd77c1a5431ec9435471`。其内部 ORT 符号隐藏，避免与分离引擎的 Java JNI 动态库发生版本化符号冲突。下载来源为 https://github.com/k2-fsa/sherpa-onnx/releases/tag/v1.13.8 。

## 独立模型资源

- `separation-model.zip` 使用未修改的 UVR-MDX-NET-Inst_HQ_4 权重。UVR README 明确模型使用遵循 MIT 并署名 UVR 开发者，许可文本与来源记录在 `docs/models/separation-LICENSE.txt`。
- `asr-model.zip` 使用 k2-fsa 发布的中文小型 Zipformer CTC int8 模型。对应 icefall checkpoint 的模型卡声明 Apache-2.0。来源记录在 `docs/models/asr-NOTICE.txt`，打包工具将该声明和完整 Apache-2.0 文本写入 ZIP。

## 测试依赖

- Kotlin Test / JUnit 5：Apache-2.0（JUnit 使用 EPL-2.0 的部分按其原始许可保留）。
- 测试依赖不随正式 APK 作为独立第三方库发布。

## MP3 编码组件

本仓库包含 LAME、MPGLIB 及 MP3 编码导出相关组件；对外分发前必须逐项核对实际链接方式、LGPL/GPL 义务、对应源码、修改和重新链接要求。

未完成上述核对前，不要将相关二进制或源码对外发布。

## 内容与商标

各音乐平台、歌词服务、电台及其他第三方名称、直播和歌词不属于本项目的 Apache-2.0 授权范围，详见 `THIRD-PARTY-SOURCES.md` 和 `TERMS.md`。
