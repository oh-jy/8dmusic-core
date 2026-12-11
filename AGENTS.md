# 项目工作规则

## 发布版本

- `versionCode` 在发布构建时按本机时间 `yyMMddHH` 加当小时发布序号生成，例如 `261104101`，同小时依次累计 1、2、3；序号保存在本机 `build/signing/version-code.properties`，九位数始终在 Android 32 位整数范围内。
- 每一轮并行修复完成后将 `versionName` 的 patch 加 1；patch 满 10 时进位到 minor，并将 patch 归零，例如 `1.0.9 -> 1.1.0`。
- 每次发布 GitHub Release 必须同时附带主 APK `app-release-no-asr.apk`、全量 FM 配置 `all-fm-base64.txt`、聚合 Provider `all-platforms-provider.jar`、分离模型 `separation-model.zip` 和 ASR 模型 `asr-model.zip`。主 APK 包含推理引擎，模型权重由独立资源包提供。即使 FM、Provider 或模型没有变更也必须附带。发布后核对五个附件均已上传且校验值与本地一致。

## 设备安装与更新

- 通过 USB、Wi-Fi、文件管理器或其他方式传到设备的 APK 和 JAR，文件名必须包含生成/传输时的本机日期时间，格式为 `yyyyMMdd-HHmmss`，例如 `app-release-20261203-103015.apk`、`all-platforms-provider-20261203-103015.jar`。
- 只给设备传输副本增加日期时间，不重命名或覆盖构建产物；设备安装、导入和校验时使用带时间戳的实际文件名，并记录对应的本地来源与校验值。

## 排查证据

- 排查优先查看日志和代码，辅以参数断言及可重复的逻辑检查；非必要不截图，截图不能作为唯一验收证据。
- 未经用户明确允许，禁止截图，包括 `adb exec-out screencap` 等直接抓屏操作。

## 界面主题

- 新增或调整界面时复用当前应用主题和现有组件，适配深色、浅色及主题配色，避免使用不跟随应用主题的默认控件样式。
- 修改现有界面时，同步统一所涉及的历史界面中不符合当前主题的样式，并检查文字、控件和状态的可读性与一致性。
