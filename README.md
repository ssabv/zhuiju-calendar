# 追剧日历

一个以 Jetpack Compose 构建的 Android 追剧与播出日历应用。使用 TMDB 查找影视资料，在本地管理订阅、观看进度与播出安排。

## 功能

- 浏览 TMDB 热门剧集与电影，并搜索中英文片名。
- 订阅剧集、记录单集观看进度，按订阅、看完或弃剧筛选个人片库。
- 查看未来一周的更新与月历播出安排；可将已知剧集档期同步到 Android 系统日历。
- 追踪连续剧集播出日期，并显示设备本地时区下的预计时间。
- 通过 Android DataStore 在设备本地保存片库与观看进度。

Android 系统备份仅包含 DataStore 文件（片库内容、观看进度和上次刷新时间），不包含其他应用文件或系统日历事件。

## 截图

| 首页 | 发现 | 日历 | 我的 |
|---|---|---|---|
| <img src="docs/screenshots/home.jpg" alt="首页" width="180"> | <img src="docs/screenshots/discover.jpg" alt="发现" width="180"> | <img src="docs/screenshots/calendar.jpg" alt="日历" width="180"> | <img src="docs/screenshots/library.jpg" alt="我的" width="180"> |

## 构建

需要 Java 17 和 Android SDK（Android 35）。在项目根目录运行：

```bash
bash ./gradlew testDebugUnitTest assembleRelease
```

APK 输出位置：`app/build/outputs/apk/release/app-release.apk`。

Release 构建需要固定的签名 keystore。GitHub Actions 使用仓库 Secrets `RELEASE_KEYSTORE_BASE64`（keystore 文件的 Base64 内容）、`RELEASE_KEYSTORE_PASSWORD`、`RELEASE_KEY_ALIAS` 和 `RELEASE_KEY_PASSWORD`，并仅在 runner 临时目录中还原 keystore。缺少任一项时 release 构建会明确失败；debug 构建无需这些 Secrets。不要将 keystore 提交到仓库。

应用使用内置 TMDB API key 优先直连，直连失败时回退到 relay。TVDB 播出日程由 relay 获取，TVDB 登录和凭据由 relay Worker 处理。为兼容旧版客户端，`/tvdb/login` 返回占位 token。Worker Secrets 名称为 `TVDB_API_KEY` 和 `TMDB_API_READ_ACCESS_TOKEN`。开发者可用 `TMDB_DIRECT_API_KEY` 覆盖直连 key，或用 `TMDB_BASE_URL` 和 `TMDB_ACCESS_TOKEN` 配置后备端点。客户端使用的 TMDB key 会随 APK 分发。

`worker/proxy.js` 是 relay Worker 源码，本次修改不会部署它或更改现有 Cloudflare Pages 工作流。发布不再携带客户端 TVDB token 的新 APK 前，必须先或同时将此 Worker 部署到现有 relay 域名并配置路由和 Secrets；否则 TVDB 日程增强会失败。

## GitHub Actions

`.github/workflows/build.yml` 仅通过 `workflow_dispatch` 手动触发，运行单元测试并构建 release APK。只有在 `v*` 标签上手动运行并勾选 `publish` 输入时，才会创建 GitHub Release、生成 `latest.json` 并部署 Cloudflare Pages；推送分支或标签不会自动触发发布。`.github/workflows/deploy-pages.yml` 也仅手动触发，用于单独部署 Pages。

## 第三方数据与免责声明

本项目是非官方、非商业的独立应用，与 TMDB、TVDB、豆瓣、AniList、Bangumi、FlixPatrol、动画疯（AniGamer）或任何影视发行方均无关联，也未获其认可或认证。应用只展示影视资料、榜单和播出日程，不提供影视播放、下载或盗版内容。数据可用性、准确性及第三方服务条款由相应服务方决定，榜单和档期可能延迟或变更，请以官方公布为准。

影视资料及海报由 [The Movie Database (TMDB)](https://www.themoviedb.org/) 提供。本产品使用 TMDB API，但并未获得 TMDB 认可或认证（“This product uses the TMDB API but is not endorsed or certified by TMDB.”）。播出日程可能使用 [TVDB](https://thetvdb.com/) 数据。发现页榜单数据来自公开榜单源（包括豆瓣、AniList 待播番剧、Bangumi、FlixPatrol、动画疯等，经 MakkaPakka518/List 等公开仓库整理），仅作信息展示；其内容、海报与商标受各自权利人及服务条款约束，如有侵权请联系删除。

## 许可

本项目代码以 [MIT License](LICENSE) 发布。MIT 许可不涵盖 TMDB、TVDB、豆瓣、AniList、Bangumi、FlixPatrol、动画疯或其他第三方拥有的资料、图片、商标及服务。
## 发布与部署

在 GitHub Actions 手动运行 `Android release build` workflow，并选择 `v*` 标签（标签须与应用 `versionName` 一致，如 `v0.1.29`）；只有勾选 `publish` 才会创建或更新 GitHub Release、生成 `site/latest.json` 并部署 Cloudflare Pages。普通推送不会触发构建或发布。

仓库 Secrets 需配置 `CLOUDFLARE_API_TOKEN`、`CLOUDFLARE_ACCOUNT_ID`；可选仓库变量 `CLOUDFLARE_PAGES_PROJECT`（默认 `zjcal`）。
