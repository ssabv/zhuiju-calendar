# 追剧 · ZhuijuNative

一个以 Jetpack Compose 构建的 Android 追剧与播出日历应用。使用 TMDB 查找影视资料，在本地管理订阅、观看进度与播出安排。

## 功能

- 浏览 TMDB 热门剧集与电影，并搜索中英文片名。
- 订阅剧集、记录单集观看进度，按订阅、看完或弃剧筛选个人片库。
- 查看未来一周的更新与月历播出安排；可将已知剧集档期同步到 Android 系统日历。
- 追踪连续剧集播出日期，并显示设备本地时区下的预计时间。
- 通过 Android DataStore 在设备本地保存片库与观看进度。

## 截图

| 首页 | 日历 | 我的 |
|---|---|---|
| ![首页](docs/screenshots/home.jpg) | ![日历](docs/screenshots/calendar.jpg) | ![我的](docs/screenshots/library.jpg) |

## 构建

需要 Java 17 和 Android SDK（Android 35）。在项目根目录运行：

```bash
bash ./gradlew testDebugUnitTest assembleRelease
```

APK 输出位置：`app/build/outputs/apk/release/app-release.apk`。

应用构建不要求仓库中包含 API 凭据。需要使用在线影视资料时，请自行从 [TMDB](https://www.themoviedb.org/settings/api) 获取 API Read Access Token，并在本地构建前设置环境变量：

```bash
export TMDB_ACCESS_TOKEN="你的 TMDB Read Access Token"
```

若需使用 TVDB 播出日程增强功能，还需自行取得 TVDB API key 并设置：

```bash
export TVDB_API_KEY="你的 TVDB API key"
```

可选的 `TMDB_BASE_URL` 和 `TVDB_BASE_URL` 环境变量可用于指定 API 地址；默认分别为 TMDB 与 TVDB 官方 API。不要将密钥、签名文件或包含个人凭据的构建产物提交到仓库。注入构建的凭据会进入 APK，切勿分发含有个人 API 凭据的 APK。

## GitHub Actions

`.github/workflows/build.yml` 在推送分支或标签时运行单元测试并构建 debug APK。每次运行都会上传 APK artifact；推送标签时还会创建 GitHub Release 并附上 APK。工作流不需要或配置任何 TMDB/TVDB 凭据。

## 第三方数据与免责声明

本项目是非官方、非商业的独立应用，与 TMDB、TVDB 或任何影视发行方均无关联，也未获其认可或认证。应用只展示影视资料和播出日程，不提供影视播放、下载或盗版内容。数据可用性、准确性及第三方服务条款由相应服务方决定。

影视资料及海报由 [The Movie Database (TMDB)](https://www.themoviedb.org/) 提供。本产品使用 TMDB API，但并未获得 TMDB 认可或认证（“This product uses the TMDB API but is not endorsed or certified by TMDB.”）。播出日程可能使用 [TVDB](https://thetvdb.com/) 数据；其内容与商标受各自权利人及服务条款约束。

## 许可

本项目代码以 [MIT License](LICENSE) 发布。MIT 许可不涵盖 TMDB、TVDB 或其他第三方拥有的资料、图片、商标及服务。
## 自动发布

推送 `v*` 标签（标签须与应用 `versionName` 一致，如 `v0.1.29`）后，GitHub Actions 会构建 release APK、创建或更新 GitHub Release、生成 `site/latest.json` 并部署 Cloudflare Pages。普通 `main` 推送只构建，不发布正式版。

仓库 Secrets 需配置 `CLOUDFLARE_API_TOKEN`、`CLOUDFLARE_ACCOUNT_ID`；可选仓库变量 `CLOUDFLARE_PAGES_PROJECT`（默认 `zhuiju-calendar`）。
