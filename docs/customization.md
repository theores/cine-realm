# 定制客户端

[打开定制页面](https://theores.github.io/cine-realm/) · [Fork 仓库](https://github.com/theores/cine-realm/fork)

定制器使用 GitHub Pages 提供静态页面，使用自己 Fork 中的 GitHub Actions 构建。无需另行部署打包服务器。播放服务仍由你的 EcoHub 实例提供。

## 创建第一个定制包

1. Fork 到个人账号，保留 `main` 分支。进入 Actions，按提示启用工作流。
2. 按[签名说明](building.md#签名)配置自己仓库的 `CR_KEYSTORE` 和 `CR_PASSWORD`。请勿提交密钥文件。
3. 在定制页面填写品牌与站点参数。下载 JSON 作为后续构建的配置备份。
4. 选择下面的任一方式触发构建。完成后从 Actions 运行详情页的 Artifacts 下载压缩包，解压后安装 APK。

### 手动构建

在自己的 Fork 打开 Actions → Cine Realm → Run workflow。选择 main，将 JSON 文件内容粘贴到 config，填写版本号并运行。此方式无需向定制页面提供令牌。

### 从网页直接构建

创建仅限目标 Fork 的 GitHub fine-grained personal access token，授予 Actions 读写权限，设置较短的有效期。在页面填写 `用户名/仓库名`、版本和临时令牌，点击「开始构建」。令牌只用于本次 GitHub API 请求，用后可撤销。请核对站点域名及 Fork 的工作流代码。

## 配置字段

| 字段 | 用途 |
| --- | --- |
| name、id | 显示名称和应用 ID。省略 ID 时按仓库全名生成，仓库改名时请显式沿用旧 ID。 |
| icon、banner | 图片的 Base64 内容。网页裁剪为正方形图标和 16∶9 横幅，并生成启动图。 |
| server、locked | 默认 EcoHub 地址和锁定开关。公开站点首次连接尝试游客访问，私有站点仍需登录。 |
| live | 可选的 M3U 或 TXT 地址，配置后替代站点直播列表。 |
| accent | 六位十六进制强调色，如 #58B6FF。 |
| autoplay、next | 详情自动播放和自动连播的初始值，用户偏好优先。 |
| decoder | AUTO、SYSTEM 或 SOFTWARE。 |

```json
{"name":"家庭影院","id":"org.example.cinema","server":"https://media.example.org","locked":true,"autoplay":true,"next":true,"decoder":"AUTO"}
```

## 维护更新

手动构建只生成临时产物。要向用户发布更新，请将完整 JSON 放入 Fork 的 Actions **变量** `CR_CONFIG`，再按[正式发布](building.md#正式发布)推送递增标签。客户端从构建所在仓库读取公开稳定版本。保持仓库、应用 ID 及签名一致。私有仓库的 Release 无法匿名查询。

配置内容可能出现在工作流和 APK 中，切勿携带访问令牌、密码、私有播放密钥。公开分发时请提供对应版本源代码、构建配置和许可声明。官方工作流不接受面向官方签名的定制请求。
