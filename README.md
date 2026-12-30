<p align="center"><img src="app/src/main/res/drawable/brand_logo.webp" width="84" alt="Cine Realm"></p>

<h1 align="center">映界 · Cine Realm</h1>

<p align="center">在手机、平板、电视和投影仪上观看你的 EcoHub 片库与直播。</p>
<p align="center"><a href="https://github.com/theores/cine-realm/releases/latest"><b>下载 Android 客户端</b></a>　·　<a href="CHANGELOG.md">更新日志</a>　·　<a href="docs/configuration.md">连接帮助</a>　·　<a href="README_EN.md">English</a></p>

![电视首页，遥控器焦点位于轮播缩略图](docs/screenshots/k4-home.png)

映界是独立开发的第三方 [EcoHub](https://github.com/theores/EcoHub) 客户端。手机上收藏影片，回到客厅打开电视，登录同一站点的账号就能继续看。家里习惯开机看电视，也可以跳过点播首页，直接进入上次收看的频道。

## 第一次使用

| 你从哪里安装 | 打开后怎么做 |
| --- | --- |
| [GitHub 正式版](https://github.com/theores/cine-realm/releases/latest) | 下载发行页中的 `cine-realm-版本号.apk`。首次打开输入完整站点地址，例如 `https://media.example.org`。 |
| 站点的「客户端下载」 | 安装包已绑定这个站点，打开即可登录。要连接其他站点，请使用标准版。 |

支持 **Android 5.0 及以上**的 ARM 设备（32 位和 64 位）。电视可通过 U 盘或厂商提供的应用安装工具安装同一份 APK。标准版不提供账号、片源或节目数据，请先确认自己有权访问目标站点。

**在电视上登录**　可用账号密码。登录页显示站点二维码时，用手机扫码，在浏览器内登录并确认设备。若页面提示局域网同步，则按提示让两台设备接入同一网络。允许游客访问的站点也可以直接浏览。

## 用遥控器看什么

| 片库 | 直播 |
| --- | --- |
| [![片库分类和海报](docs/screenshots/k4-library.png)](docs/screenshots/k4-library.png) | [![频道和当前节目](docs/screenshots/k4-live.png)](docs/screenshots/k4-live.png) |
| 按类型、地区、年代筛选，用方向键浏览海报。切回片库恢复默认筛选，从详情返回保留原位置。 | 选分组、切台、查看当前节目和节目单。站点提供节目数据时，无需另填 EPG 地址。 |

以上均为 K4 投影仪实机截图，Android 5.0，1280 × 720，映界 v1.0.26。图片中的影片和频道来自连接的站点。点击图片可查看原图。

- **找片**　左侧菜单用上下键移动焦点，按确认键切页，按右键进入内容区。横屏搜索支持 T9。
- **追剧**　在详情页选择线路和集数。播放时可调倍速、画面比例、弹幕和片头片尾跳过时间，也可开启自动连播。
- **直接看直播**　在「我的 → 应用设置」开启「启动直达直播」。上次的频道不可用时从第一个可用频道开始。电视上按返回键，可回到映界首页或退出到桌面。

## 更新与排障

进入「我的 → 检查更新」查看新版本说明。下载可在后台继续，安装前会校验安装包和签名，最后由 Android 确认安装。渠道版用户请从原站点或应用内更新，以保留站点绑定。

遇到连接失败、无法安装或个别影片没有声音，先查看[连接与故障排查](docs/configuration.md)。[反馈问题](https://github.com/theores/cine-realm/issues)时请附设备型号、Android 版本、映界版本和复现步骤。请遮挡账号、登录二维码和带令牌的地址。

## 开发与许可

使用 JDK 17、Android SDK 35 和 Build Tools 35.0.0。在仓库根目录执行 `./gradlew :app:assembleDebug`，Windows 使用 `.\gradlew.bat :app:assembleDebug`。

[构建与签名](docs/building.md) · [参与开发](CONTRIBUTING.md) · [隐私与权限](docs/privacy.md) · [GPL-3.0-only](LICENSE) · [第三方声明](THIRD_PARTY_NOTICES.md)
