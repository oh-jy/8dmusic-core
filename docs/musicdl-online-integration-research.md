# musicdl 上游接入调研（D:\temp\tools\8dmusic-kt）

> 上游：`https://github.com/CharlesPikachu/musicdl`，commit `e204b2e2c3592d577b8e8443a407a2819dc07882`，PyPI `2.14.2`。
> 本地只读源码副本：`C:\Users\oh_jy\AppData\Local\Temp\musicdl-research-20261211\musicdl-master`。
> 结论基于源码静态核对，非实测。只记录公开链路；不使用/复制仓库内置 Key、Cookie、固定凭据。

## 结论摘要

- 目标“免登录、多平台、可选标准/高码率/无损/Hi-Res 试听与下载”不能直接由 musicdl 完整提供。它有较完整的多平台与质量枚举，但很多高档位依赖第三方解析接口或凭据，且结果通常按“首个有效音频”停止。
- 上游是纯 Python 桌面/CLI 库，不是可直接给 App 用的远程聚合 API；`mcp/server_local.py` 只是本地 MCP/stdio 封装，examples 里 Flask 是本地代理后端。
- 许可为 `PolyForm Noncommercial 1.0.0`，明确商业禁止；项目主程序同样是非商用，直接复制上游代码/内置凭据不可取。只可参考公开端点/协议思路。
- 免登录可优先实测的官方匿名候选：Netease（内置默认 Cookies 需剥离，只测真正无 Cookie）、Kuwo、Migu、5SING、波点、Bilibili、Audius；质量验证必须看真实码率/采样率/文件，不能看 FLAC 扩展。

## 上游能力与依赖

- 许可/版本：`musicdl/__init__.py:8,14`。
- 运行依赖重：requests、cryptodome/crypto、AV、mutagen、tinytag、curl-cffi、m3u8、pywidevine、ytmusicapi、nodejs-wheel 等；`requirements.txt`、`requirements-optional.txt`、`setup.py:30`。
- CLI 依赖：FFmpeg（Apple/MOOV/SoundCloud/StreetVoice/TIDAL）、Node.js（YouTube）、N_m3u8DL-RE（Apple/MOOV/SoundCloud/TIDAL）。`README.md:186-238`。
- 本地 MCP：`mcp/server_local.py:20-51`。示例 Flask 后端：`examples/claudeai-modern-web-music-player/app.py:321-482`，支持 SSE 搜索、Range 音频代理、下载进度；无远程安全多租户 API。

## 源/质量链路（固定行号）

### 聚合网关
- GDStudio：`MUSIC_QUALITIES=[999,740,320,192,128]`，`musicdl/modules/common/gdstudio.py:29`；签名仅用 server time/host/version，`gdstudio.py:81-96`；搜索/解析 `_getsongurl` `gdstudio.py:93-96`；但搜索固定请求最高 `br=999`，`gdstudio.py:145`，只按返回的 `url/size/br` 有效判断，`gdstudio.py:146-149`；源列表 `gdstudio.py:30`。
- TuneHub：`['flac24bit','flac','320k','128k']`，`common/tunehub.py:24`；内置 Base64 API Key，`tunehub.py:26-32`；按档位循环请求 `POST /api/v1/parse`，`tunehub.py:104-106`；网易分支改走 Meting 代理 400/380/320/128，`tunehub.py:60,89-101`。不能用其内置 Key。

### 国内平台
- Netease：官方档位 `['jymaster','jyeffect','sky','hires','lossless','dolby','exhigh','standard']`，`musicdl/modules/utils/neteaseutils.py:23`。匿名时上游会注入内置 `MUSIC_U` 默认 Cookie，`neteaseutils.py:23`、`sources/netease.py:43-45`；实际走 eapi，`netease.py:657-658`；未见 `freeTrialInfo` 显式降级标记处理。
- QQ：第三方链路大量携带内置 REQUEST_KEYS，例如 `sources/qq.py:66,92,113,135,155`；官方链路从 `qq.py:404` 起。Hi-Res 主要来自第三方，不是稳定匿名官方能力。
- Kugou：官方优先级包含 `hires/lossless/exhigh`，`sources/kugou.py:62`；但第三方也带内置 Key，`kugou.py:67-68,160,179`；官方方法 `kugou.py:306`。
- Kuwo：匿名官方质量 `(22000,'flac')` 与 `(320,'mp3')`，`sources/kuwo.py:34`；加密 2000k/4000k 属 mgg，`kuwo.py:35`；官方转换 URL `kuwo.py:225-226`。第三方带内置 Key，`kuwo.py:82,135,156`。
- Migu：官方档位映射 `LQ/PQ/HQ/SQ/ZQ/Z3D/ZQ24/ZQ32`，`sources/migu.py:31`；官方方法 `migu.py:68`。
- 5SING：`sq/hq/lq`，`sources/fivesing.py:26`；官方方法 `fivesing.py:48`。
- 波点：匿名公开约 `2000k FLAC`；更高被注释为 DRM，`sources/bodian.py:38`；官方方法 `bodian.py:137`。
- 汽水：区分 `_parsewithofficialnonvipapiv1` 和 `_parsewithofficialvipapiv1`，`sources/soda.py:147,166`；另有第三方 Meting/官方分支。
- Bilibili：官方方法 `sources/bilibili.py:54`。
- Audius：公开 `stream?app_name=musicdl`，`sources/audius.py:53`，无登录。

### 国际 Hi-Res
- Qobuz：官方最高质量链路从 `sources/qobuz.py:288` 起；无用户 auth 时才允许第三方，`qobuz.py:279`。
- TIDAL：非 VIP 会 `apply_thirdpart_apis=True`，`sources/tidal.py:99`；高采样率识别逻辑 `utils/tidalutils.py:970-975`。
- Deezer：官方需要 license_token/track_token，`sources/deezer.py:230`；部分第三方解析在 `deezer.py:103-190`。
- Apple：需 CLI + 下载工具；README 也提示需要授权渠道，`README.md:186-238`。

## 质量判断缺口

- `AudioLinkTester` 主要用 HEAD/GET Content-Type、Content-Disposition、URL 后缀、filetype/puremagic 判定扩展，不解析 bit_depth/sample_rate；`musicdl/modules/utils/misc.py:295-325,339-368`。
- 上游在少数官方链路保存 `quality`，如 Netease raw_data，但没有对实际文件复核 24bit/采样率。不能把 `flac` 或 `hires` 请求词当作实际 Hi-Res。
- 仓库存在 `zarz.py` 解析 bit_depth/sample_rate 的能力，但属特定 Quark 网盘第三方链路，`utils/zarz.py:180-181,323`；不适合直接用于官方源质量证明。

## 接入/合规要点

- 不复制上游实现，不内置上游的 Key/Cookie/设备凭据；只做公开无凭据端点适配和用户自有 Cookie 能力。
- 对试听/下载返回必须显式带 `source`、`requestedQuality`、`actualQuality`（依据实际码率/采样率/大小）、`authRequired`、`drm/preview` 状态；被拒绝或试听片段不应冒充完整档位。
- GDStudio 属第三方网关，不应作为主链路；如仅做可选开关，也需用户确认稳定性与合规风险。
- 上游维护频繁（v2.14.0/v2.14.1/v2.14.2，2026-09~10），端点易变化，接入应按平台独立适配，避免一次性整体搬运。
- App/Provider 当前不应把 musicdl 当成“新增一个 musicdl 源”；更合理做法是复用现有 Provider 架构，按候选源/质量策略逐个接入。

## 本地现状与差距（2026-12-11，App mainV3 96bb530，Provider main c46de81，双仓库均无本次改动）

### 结论

推荐方案不是引入一个“musicdl Provider”，而是分阶段增强现有多插件聚合：

1. 协议和 UI 增加显式音质档位，而不是假定返回最高音质。
2. 逐个平台把能匿名访问的官方解析接口加进 Provider；每档要验证实际文件，不能只信 `br=999` 或 `.flac`。
3. 第三方网关（GDStudio/TuneHub）不进默认链路；若要支持，只做用户显式开启的可选源，并至少验证返回 `br/size` 与真实音频头。

### 本地协议与链路差距

- App 可配置 Provider 和插件运行在独立进程，`search`、`catalog`、`resolve`、`resolveMv` 等都走 `PlatformSupport.invoke`（`D:/temp/tools/8dmusic-provider/provider-project/shared/org/eightdmusic/platform/PlatformSupport.java:12-27`）；`resolve` 返回单个 `url`（`app/src/main/kotlin/j5i/provider/ProviderTrackRef.kt:99-123`），协议中没有 requested/actual quality。
- 插件曲目只保留 `duration` 和 `mvUrl`（`app/src/main/kotlin/j5i/provider/ProviderTrackRef.kt:12-16`）。Provider 有 `vip`/`mediaType`（`provider-project/shared/org/eightdmusic/platform/DomesticProviderSupport.java:11-18`），但宿主不展示或传递该状态。
- App 端缓存/下载使用单一入口 `ProviderAudioCache.cache`（`app/src/main/kotlin/j5i/provider/ProviderAudioCache.kt:37-94`），固定按 `.m4a` 命名，`MediaStore` MIME 也固定 `audio/mp4`（`app/src/main/kotlin/j5i/provider/ProviderAudioCache.kt:130-146`）；只验证存在音轨（`:68-74`），不支持 HLS 保存与真实位深/采样率校验。
- 在线试听有匿名 MV 回退（`app/src/main/kotlin/j5i/feature/playback/MainActivityPlayback.kt:228-267`），但没有音质选择器。聚合搜索是已有的 6 线程/40 秒机制（`app/src/main/kotlin/j5i/feature/source/MainActivityProviders.kt:1047-1104`），不应重复实现另一套聚合。
- App 当前把波点、咪咕、酷我、汽水视为不可播放并禁用/卸载：`playableProviders` 只允许 B站/网易/QQ/酷狗/5SING（`app/src/main/kotlin/j5i/feature/source/MainActivityProviders.kt:413-415`）；一次性迁移还会删除这些插件和凭据（`app/src/main/kotlin/j5i/provider/ProviderMigration.kt:9-17,48-70`）。任何新增/重新开放都要同步这两个入口，否则只发 JAR 看不到源。
- QQ 解析固定请求 `M500...mp3` 和 `C400...m4a`（`provider-project/qq/src/org/eightdmusic/platform/QqProvider.java:348-369`），没有请求无损或 Hi-Res 文件名。网易解析先 `level=standard`，失败再 `br=320000`（`provider-project/netease/src/org/eightdmusic/platform/NeteaseProvider.java:135-146`），且遇到试听片段直接失败。酷狗移动端 playInfo 只取当前匿名链返回的 URL（`provider-project/kugou/src/org/eightdmusic/platform/KugouProvider.java:186-198`）。
- 播放器解码 PCM 后统一为 16-bit 立体声 `AudioTrack`（`app/src/main/kotlin/j5i/audio/SpatialPlayer.kt:380-385,473`）。即使拿到 Hi-Res 文件，宿主当前也不能完整还原位深/高采样率。

### 平台候选与验收边界

### 2026-12-11 匿名探针与实现更新

- 网易无 Cookie 普通接口 `enhance/player/url/v1`：免费歌请求 `standard/exhigh/lossless` 均可用，实际为 128k/320k MP3；`lossless/hires` 会回落到 `exhigh`，不能标为 Hi-Res。VIP 返回 `code=-110`，试听返回 `freeTrialInfo`，均不作为完整歌曲。
- 酷我公开 `mobi.kuwo.cn/mobi.s` 已改为 `convert_url_with_sign`，无需上游 DES 加密/内置密钥：`flac` 请求可能回落为 128k MP3，部分歌曲返回 44.1k/16bit FLAC，另一首回落为 100k OGG；320k MP3 实测可用。Provider 只信任返回的 `format/bitrate/type/rid`，OGG 回落会被跳过并尝试 MP3。
- 5SING `sq/hq/lq` 实测 320/192/128k MP3，接口按档位返回 `ext/size`；实现使用请求档位优先并在请求档位不可用时逐级回退，不凭 URL 猜码率。
- 咪咕多档仍回落 128k，酷狗官方接口返回风控 `errcode=20028`；本轮不接入。
- Provider `resolve` 协议保持兼容：可选 `quality`，并返回 `requestedQuality/actualQuality/format/bitrate/size/qualitySource`；宿主记录质量来源并拒绝 `preview/drm`。
- 酷我插件仅在新 JAR 声明 `resolve` 能力时放开；旧版酷我插件不会被误启用，迁移逻辑不再卸载酷我。缓存/下载扩展名与 MIME 改为按真实音频容器识别，记录 `FLAC/OGG/MP3 · 采样率 · 码率`，播放器输出仍是 16-bit PCM。

按上游静态证据与本地链路，优先验证官方匿名档位；每档用 `ffprobe` 验证流码率/采样率/位深，并抽样播放验证时长和完整性。任何平台返回试听、DRM 或访问控制时，必须显式标记，不能静默降级成“可用”。

| 平台 | 本地状态 | 候选官方匿名能力 | 风险/限制 |
| --- | --- | --- | --- |
| 网易 | 已可搜索/解析，标准/320 优先 | `standard/exhigh/lossless/hires/jyeffect/sky/dolby/jymaster` | 高档多为账号权益；匿名测试必须剥离仓库默认 Cookie；`freeTrialInfo` 要显式处理。 |
| QQ | 已登录解析 MP3/M4A | 匿名搜索稳定；高档文件名/接口需专门探针 | 高音质通常与会员/登录绑定，不宜承诺免登录。 |
| 酷狗 | 已搜索/匿名 playInfo | 上游官方优先 `hires/lossless/exhigh` | playInfo 当前只给一个 URL；需要额外签名或逐档接口验证。 |
| 酷我 | 本地迁移删除中 | 上游官方匿名可选 22000k FLAC / 320k MP3 | 当前 Provider 只有搜索；需验证公开 `api/.../play` 或等价接口并判断 DRM。 |
| 咪咕 | 本地迁移删除中 | 上游官方 `LQ/PQ/HQ/SQ/ZQ/Z3D/ZQ24/ZQ32` | 此前签名链路未打通；需最新公开接口探针。 |
| 5SING | 已可搜索/解析 | `sq/hq/lq` | 现实现未暴露档位选择。 |
| 波点 | 本地迁移删除中 | 上游注释匿名约 2000k FLAC；更高 DRM | 只做有证据的公开 FLAC，绝不接受加密 DRM 输出。 |
| 汽水 | 本地迁移删除中 | 上游区分匿名/VIP 链 | 设备校验与接口变动大；先只探匿名档。 |
| Audius | 未接入 | 公开 stream | 新源需新增插件、域名白名单、App 允许列表；定位为补充而非国内聚合。 |
| StreetVoice | 未接入 | 上游 song API + HLS | Android 无 ffmpeg 下载链；若试听，需要 HLS/ExoPlayer 或临时流式方案；下载暂不可承诺。 |

### 最小落地顺序（需用户确认后再改代码）

1. `Provider` 音质协议：`search` 继续向后兼容，新增可选 `qualities`；`resolve` 支持 `quality`，返回 `requestedQuality`、`actualQuality`、`preview`、`drm`。先做网易/5SING/酷狗/酷我/咪咕小样本探针。
2. 宿主策略同步：`playableProviders`、`ProviderMigration.unplayableProviders`、域名白名单与测试一起更新；不要一次性启用无验证平台。
3. 试听 UI：在线结果详情显示实际音质/试听/受限状态；可选档位列表只来自 Provider。
4. 下载：`.m4a` 命名改为 Provider 返回的真实扩展名；`MediaStore` MIME/格式和音质校验同步；暂不做 DRM、加密、服务端代理或第三方解析兜底。
5. 播放器：若确认有真实 24-bit/高采样文件，再评估 `ENCODING_PCM_FLOAT` 与采样率路径；否则缓存档位只证明保存能力，不宣称 Hi-Res 体验。

### 成功标准

- 无登录样本里每个平台至少一档真实音频能解析/播放；验证字段包含实际码率、采样率、扩展名、时长，而不是接口请求档位。
- 试听片段、会员限制、DRM、匿名不可用都必须以 Provider 字段/宿主 UI 显式呈现。
- 不使用 musicdl 的内置 Key/Cookie、设备签名材料或第三方解析站；用户自有登录仍作为可选增强，不是默认条件。

## 免登录质量探针（2026-12-11，样本 `Adele Rolling in the Deep`）

探针脚本：`docs/probe-musicdl-quality.py`。方法：只用官方公开端点与上游公开算法；不使用内置 Key/Cookie/第三方解析；只下载约 2 MB，用 `ffprobe` 验证真实流。该结果只代表样本和当次接口状态。

| 平台 | 结果 | 实测质量 | 结论 |
| --- | --- | --- | --- |
| 酷我 | FLAC/MP3 均成功 | FLAC 44.1kHz 16bit，约 2000k；MP3 128k | 当前最值得优先接入的官方匿名多档来源；FLAC 是真实无损，不是 Hi-Res。 |
| 5SING | sq/hq/lq 均成功 | MP3 320k/192k/128k，44.1kHz | 可直接为现有 Provider 增加显式音质档位。 |
| 咪咕 | LQ/PQ/HQ/SQ 可解析，PQ/HQ/SQ 实测同一 128k MP3；LQ 文件头无效 | 匿名降级到 128k | 不适合承诺高音质；只能标记 actualQuality，避免假档位。 |
| 网易 | VIP 样本全档 `code=-110 fee=1 payed=0`，无 URL；`fee=0` 免费样本匿名可用 | 免费：standard 128k；其他请求档实际均 320k MP3；sky 404 | VIP 歌匿名不可用；免费歌匿名可听，但请求 `hires` 不代表真实升档，必须按 actualQuality 呈现。 |
| 酷狗 | 官方 v5 全档 `errcode=20028`，提示需要验证 | 无 | 设备注册仍被风控；不做第三方解析兜底，暂不接高档。 |

### 探针后的推荐接入顺序

1. 酷我：把 `flac/320/mp3` 档位接进 `KuwoProvider.resolve`，并重新启用酷我插件。
2. 5SING：`getSongUrl` 已返回 `sq/hq/lq`，给现有 Provider 加档位参数。
3. 咪咕：只接入 PQ 匿名 128k，UI 明确显示实际音质；不接 Z3D 加密档。
4. 网易/酷狗：不要把 VIP 歌样本的失败推广到全部歌曲。网易免费歌已确认匿名 320k 可用，可接入 standard/exhigh/lossless 三档并返回实际码率；酷狗仍需另抽样。
5. 波点、汽水、QQ、Hi-Res 仍在待验证；不做第三方解析或 DRM 绕过。
