# 导出与下载流程

## 结论：本次慢在哪里

设备实测在线单曲导出：开始后约 31 秒显示 18%，约 99 秒显示 36%；当时尚无 `8DExport start` 日志。该百分比来自独立音源解码的 `AudioDecoder.decode` 进度，空间渲染的 `NativeSpatialExport.render` 还未开始。因而这次慢不在音频变换、空间风格、均衡器或伴奏混合，而在在线音源准备阶段：先命中/下载本地缓存，再由 `MediaExtractor`/`MediaCodec` 顺序解码整首 PCM。总耗时还包含缓存下载时间；当前日志没有把缓存和解码分别计时，暂时不能精确拆分两者占比。

在线单曲路径如下；下载缓存未命中时，`ProviderAudioCache.cache` 会先完整下载源文件，然后才进入独立解码。

```mermaid
flowchart TD
    A[用户发起 WAV/MP3 导出] --> B{是否双曲/伴奏双轨}
    B -- 是 --> D[双轨导出分支]
    B -- 否 --> C{播放 PCM 是否已完整解码}
    C -- 是 --> E[只读复用完整 PCM]
    C -- 否，本地曲目 --> F[独立 AudioDecoder 解码本地 URI]
    C -- 否，在线曲目 --> G{ProviderAudioCache 命中}
    G -- 否 --> H[下载在线源到缓存]
    G -- 是 --> I[读取已有缓存文件]
    H --> J[独立 AudioDecoder 顺序解码整曲]
    I --> J
    F --> K[等待完整 PCM]
    J --> K
    E --> L[NativePreprocess 可选：变速/变调/磁带效果]
    K --> L
    L --> M[NativeSpatialExport 并行分段渲染]
    M --> N[各段写入同一 WAV 输出缓冲/文件]
    N --> O{目标格式}
    O -- WAV --> P[复制到目标 URI 并完成发布]
    O -- MP3 --> Q[LAME 编码、写标签、复制到目标 URI]
    P --> R[完成/失败提示]
    Q --> R
    D --> R
```

## 音频导出：本地曲目

```mermaid
flowchart TD
    A[本地曲目] --> B{播放解码完成?}
    B -- 是 --> C[只读当前完整 PcmBuffer]
    B -- 否 --> D[MusicStore.readableUri]
    D --> E[独立 AudioDecoder 解码到磁盘支持的 PcmBuffer]
    C --> F[等完整 PCM]
    E --> F
    F --> G[快照导出参数]
    G --> H{音频变换已启用?}
    H -- 是 --> I[NativePreprocess]
    H -- 否 --> J[跳过预处理]
    I --> K[NativeSpatialExport：按时间切段，最多 4 个 worker 并行]
    J --> K
    K --> L[顺序合并/写入连续 WAV]
    L --> M{WAV 或 MP3}
    M -- WAV --> N[保存公共 Music/8D 或 SAF 文件]
    M -- MP3 --> O[LAME 编码 + ID3 元数据 + 保存]
    N --> P[完成/失败提示]
    O --> P
```

本地曲目如果尚未解码完成，也要等独立整曲解码完成后才能进入并行空间渲染；播放器当前只解到的 PCM 水位不能当作完整导出源。

## 在线下载

```mermaid
flowchart TD
    A[用户选择在线曲目和下载名] --> B{音频还是 MV}
    B -- 音频 --> C[ProviderAudioCache.cache：获取/下载在线原文件]
    B -- MV --> D[ProviderMvCache.cache：获取视频媒体文件]
    C --> E[AudioDecoder 顺序解码整曲]
    D --> F[视频源文件]
    E --> G[分块转换 PCM 为 16-bit 立体声 WAV]
    F --> G
    G --> H[LAME 编码 MP3]
    H --> I[写 ID3 标签并发布到 Download/8D]
    I --> J[完成/失败提示]
```

下载不是播放录音：它从在线源/缓存生成新文件，不读取播放器的实时输出，也不应用空间风格或音频变换。当前实现会顺序解码整首后再编码，因此在线首次下载或缓存未命中时，网络获取和解码均可能占用主要时间。

## 播放隔离边界

- 导出不调用播放器的暂停、seek、切歌或实时 DSP；导出参数取快照，空间渲染在独立工作线程执行。已完成的播放 PCM 只读；尚未解完时另建独立 `AudioDecoder`。双轨导出也为左右曲目分别建解码器。
- 下载独立使用在线缓存、临时 WAV/MP3 和 MediaStore 目标，不修改当前播放源或播放位置。
- 逻辑和状态彼此隔离不等于硬件资源隔离：CPU、磁盘 I/O 和网络仍由设备共享，重型任务可能造成可感知的播放/动画争用。
- 本次设备记录属于在线单曲、非双轨分支；耗时点在完整源 PCM 到达前，尚未进入音频变换和空间渲染。因此均衡/空间风格/伴奏不是此次分钟级导出的直接原因。

## 相关代码

- `app/src/main/kotlin/j5i/feature/playback/MainActivityAudioFeatures.kt`：选取导出音源、等待/展示进度、发布 WAV/MP3。
- `app/src/main/kotlin/j5i/audio/AudioDecoder.kt`：`MediaExtractor`/`MediaCodec` 解码进度。
- `app/src/main/kotlin/j5i/audio/SpatialPlayer.kt`：音频变换预处理、空间导出和 MP3 编码。
- `app/src/main/cpp/NativeSpatialExport.cpp`：最多 4 个时间片 worker 并行渲染，再写连续 WAV。
- `app/src/main/kotlin/j5i/audio/DualExport.kt`：双轨/伴奏混合导出。
- `app/src/main/kotlin/j5i/feature/source/OnlineDownloader.kt`：在线下载、解码、MP3 编码和发布。
- `app/src/main/kotlin/j5i/provider/ProviderAudioCache.kt`：在线原始音频缓存。
