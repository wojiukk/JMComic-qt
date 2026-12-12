# JMComic Android

这是 JMComic-qt 的 Android 精简客户端，仅用于个人使用。

## 已实现

- 使用 JMComic 账号登录；登录 token 与 API cookies 通过 Android Keystore 的 AES-GCM 密钥加密后保存在应用私有 SharedPreferences 中，可查看登录状态并退出。
- 首页通过上游 `/promote` 接口展示真实推荐分区和漫画封面；搜索结果也显示封面缩略图。
- 调用上游实际使用的 API 完成搜索、漫画详情（作者、标签）与章节列表加载。
- 加载章节图片并按上游规则还原分割图片，支持纵向阅读、图片重试及章节/图片翻页。
- 将当前章节图片保存至应用私有缓存目录，之后可离线重复打开最近一次缓存的章节。
- 网络连接与读写超时、有限重试，以及图片请求的 Referer/User-Agent headers。

客户端使用 `src/server/req.py`、`src/tools/tool.py`、`src/server/user_handler.py` 与 `src/config/global_config.py` 中的 API 域名、签名、Bearer token、响应解密、章节和图片流程。来源项目及依赖的相关版权和许可仍适用。

## 构建

在此目录运行 `./gradlew :app:assembleDebug`。Debug APK 输出在 `app/build/outputs/apk/debug/app-debug.apk`。

## 使用限制与隐私

仅供个人使用；请遵守 JMComic 服务条款、所在地法律及作品版权要求。账号凭据不会保存在本客户端；会话 token/cookies 仅在本机应用私有存储中以 Android Keystore 密钥加密。章节图片缓存同样位于应用私有目录，清除应用数据会删除它们。客户端不集成广告、统计、网页嵌入或桌面端功能。

本仓库依照 LGPL-3.0 发布；上游来源为 [tonquer/JMComic-qt](https://github.com/tonquer/JMComic-qt)。请保留仓库中的 `LICENSE` 和本来源说明。
