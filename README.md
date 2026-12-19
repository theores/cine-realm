<p align="center"><img src="app/src/main/res/drawable/brand_logo.webp" width="96" alt="映界"></p>

<h1 align="center">映界 · Cine Realm</h1>

<p align="center">面向自部署 EcoHub 的第三方 Android 客户端</p>

<p align="center">
  <a href="https://github.com/theores/cine-realm/releases/latest">下载 APK</a> ·
  <a href="docs/configuration.md">连接服务器</a> ·
  <a href="https://github.com/theores/EcoHub/tree/cine-realm#readme">定制客户端</a> ·
  <a href="README_EN.md">English</a>
</p>

映界将点播片库、直播频道与个人观看记录放在同一个客户端中。手机、平板和 Android TV 使用同一份安装包，界面根据屏幕方向和输入设备调整，支持触控与遥控器操作。

客户端独立开发，与 EcoHub 官方无隶属关系。标准版不内置站点、账号或节目源。使用前请准备可访问的 [EcoHub 服务端](https://github.com/theores/EcoHub)，仅访问你有权使用的内容。

## 安装与连接

1. 从 [Releases](https://github.com/theores/cine-realm/releases/latest) 下载 `cine-realm-版本号.apk`，在设备上打开并按系统提示安装。
2. 输入服务器地址，例如 `https://media.example.org`。电视端可用同一局域网的手机扫描登录二维码。
3. 登录站点账号。公开站点可使用游客访问。注册、邀请和设备数量由站点管理员设置。

| 运行环境 | 要求 |
| --- | --- |
| 系统 | Android 5.0（API 21）及以上 |
| 架构 | armeabi-v7a、arm64-v8a |
| 操作 | 触屏、方向键、确认键与返回键 |

旧系统的证书库、硬件解码能力和厂商安装策略会影响可用功能。详见[连接与故障排查](docs/configuration.md)。

## 功能

- **片库**　浏览推荐、分类筛选和剧集详情，通过搜索记录、收藏与历史继续观看。横屏支持 T9 输入。
- **播放**　支持多线路、倍速、画面比例、弹幕、跳过片头片尾与自动连播。可选进度缩略图，取帧不可用时仍显示时间。
- **直播**　按分组浏览站点频道，查看节目单，使用遥控器切台。线路与节目数据取决于站点。
- **投屏**　手机和平板可向局域网 DLNA 设备发送媒体，并控制播放和音量。可用操作取决于接收端。
- **账号**　支持登录、个人资料、密码及登录设备管理。站点公告支持 Markdown。
- **版本更新**　从「我的 → 检查更新」查看发布说明，下载并校验 APK，由系统完成安装。

## 界面预览

<p><img src="docs/screenshots/setup.png" width="21%" alt="手机连接服务器"> <img src="docs/screenshots/search.png" width="75%" alt="横屏 T9 搜索"></p>

## 自行构建

安装 JDK 17、Android SDK 35 和 Build Tools 35.0.0 后执行以下命令。

```sh
./gradlew :app:assembleDebug
```

- [构建、签名与发布](docs/building.md)
- [通过 EcoHub 管理定制客户端](docs/customization.md)
- [更新日志](CHANGELOG.md) · [参与开发](CONTRIBUTING.md) · [隐私与权限](docs/privacy.md)

## 许可

项目采用 [GPL-3.0-only](LICENSE)。随附的第三方组件保留各自的许可证，详见[第三方声明](THIRD_PARTY_NOTICES.md)。
