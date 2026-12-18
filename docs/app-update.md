# 应用更新发布约定

稳定版从 `https://api.github.com/repos/oh-jy/8dmusic-core/releases/latest` 读取 GitHub Latest Release，发布时须将对应 Release 标记为 Latest，而不是仅创建标签。测试版从 `https://api.github.com/repos/oh-jy/8dmusic-core/releases/tags/beta-latest` 读取固定标签的预发布 Release；更新测试版时维护该 Release 和资产，标题以 `v主版本.次版本.修订号` 结尾，例如 `测试版 v2.19.0`，并保持预发布状态，不替换稳定版 Latest。

- 标签以 `v主版本.次版本.修订号-<versionCode>` 结尾，例如 `mainv2-v2.19.0-261216101`；`versionName` 仅用于展示，`versionCode` 用于新旧判断。
- Release 正文填写本次更新说明，应用原样展示。
- 主包统一使用 `app-release-no-asr.apk` 兼容现有更新协议。分离与 ASR 推理运行时通过 Release 独立附件 `inference-runtime.zip` 下载或本地导入，模型通过 `separation-model.zip`、`separation-model-hq5.zip`、`separation-model-fast.zip`、`asr-model.zip` 分发，启用状态在应用内管理。
- GitHub 资产须提供 `sha256:` 摘要；应用下载后校验摘要，交由系统安装器校验包名、版本代码和签名。升级 APK 必须使用与已安装版本相同的签名，且 `versionCode` 更大。
- 尚未发布对应包时，应用显示版本和更新说明，但不会提供其他变体的安装包。
- 应用前台时自动检查；在已验证 Wi-Fi 下预下载，下载过程中绑定该网络，网络切换后停止；下载和摘要校验完成后才提示用户确认安装。其他网络只在发现更新时提示，下载需用户确认。已下载的同一安装包按 SHA-256 校验后复用，损坏或不匹配时重新下载。
- APK 下载依次尝试 GitHub、第三方 ghfast.top 和 gh-proxy.com，失败后短暂退避并切换；镜像只转发公开 APK 地址，不提供可信元信息。每个源下载后均校验 GitHub API 提供的 SHA-256，系统安装器继续校验签名。第三方服务可能失效、缓存过期或记录访问，不保证国内可用；GitHub API 不可用时不能通过这些镜像完成版本检查。
