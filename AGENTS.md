# 项目工作规则

## 发布版本

- `versionCode` 在发布构建时按本机时间 `yyMMddHH` 加当小时发布序号生成，例如 `261104101`，同小时依次累计 1、2、3；序号保存在本机 `build/signing/version-code.properties`，九位数始终在 Android 32 位整数范围内。
- 每一轮并行修复完成后将 `versionName` 的 patch 加 1；patch 满 10 时进位到 minor，并将 patch 归零，例如 `1.0.9 -> 1.1.0`。
- 每次发布 GitHub Release 必须同时附带主 APK（默认不含 ASR）、全量 FM 配置 `all-fm-base64.txt` 和聚合 Provider `all-platforms-provider.jar`；即使 FM 或 Provider 没有变更也必须附带。发布后核对三个附件均已上传且校验值与本地一致。

## 排查证据

- 排查优先查看日志和代码，辅以参数断言及可重复的逻辑检查；非必要不截图，截图不能作为唯一验收证据。
- 未经用户明确允许，禁止截图，包括 `adb exec-out screencap` 等直接抓屏操作。

## 界面主题

- 新增或调整界面时复用当前应用主题和现有组件，适配深色、浅色及主题配色，避免使用不跟随应用主题的默认控件样式。
- 修改现有界面时，同步统一所涉及的历史界面中不符合当前主题的样式，并检查文字、控件和状态的可读性与一致性。
