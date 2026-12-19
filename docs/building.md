# 构建与发布

## 环境

使用 JDK 17、Android SDK Platform 35、Build Tools 35.0.0 和仓库自带的 Gradle Wrapper。设置 `ANDROID_HOME` 或在本机 `local.properties` 指定 SDK 路径。Windows 将以下命令的 `./gradlew` 换成 `gradlew.bat`。

```sh
./gradlew :app:testDebugUnitTest :app:lintDebug :app:assembleDebug
```

调试包位于 `app/build/outputs/apk/debug/`。标准应用 ID 为 `com.cinerealm.app`。源码命名空间与原生 JNI 接口保持一致，独立于安装包 ID。APK 包含 ARMv7 和 ARM64，最低 API 为 21。

## 签名

每个发行者使用自己的长期密钥。以下命令在工作树外创建 PKCS12 密钥库。设置强密码并离线备份密钥库和密码。

```sh
keytool -genkeypair -storetype PKCS12 -keystore "$HOME/cine-realm.p12" \
  -alias cinerealm -keyalg RSA -keysize 3072 -validity 18000
```

本地构建时设置环境变量 `CR_STORE` 为密钥库绝对路径，`CR_PASSWORD` 为密码。使用密钥管理器注入密码，避免写入命令历史。未提供密钥库时 Release 构建输出未签名包。

```sh
./gradlew :app:assembleRelease :app:audioDecoderSources
```

GitHub 仓库的 Settings → Secrets and variables → Actions 中添加两个 Repository secrets。

| 名称 | 值 |
| --- | --- |
| CR_KEYSTORE | PKCS12 文件的单行 Base64 编码 |
| CR_PASSWORD | 密钥库密码，与别名 cinerealm 的私钥密码相同 |

可使用 `base64 < "$HOME/cine-realm.p12" | tr -d '\n' | gh secret set CR_KEYSTORE`，再执行 `gh secret set CR_PASSWORD` 按提示录入。只在自己控制的仓库中设置密钥，检查工作流后再授权执行。

## 正式发布

1. 在 CHANGELOG.md 添加形如 `## 1.2.3` 的独立标题和非空发行说明，提交并通过 CI。
2. 为该提交创建标签并推送。

```sh
git tag v1.2.3
git push origin v1.2.3
```

标签决定该次构建的版本号，无需机器人回写分支。版本代码为 `major × 1000000 + minor × 1000 + patch`，主版本上限 2099，次版本和修订号各为 0–999。后续更新必须递增。工作流上传一个签名 APK、解码器源码和 SHA256SUMS。客户端读取最新稳定 Release 的说明及 APK 摘要，请勿上传多个 APK。

## 原生解码器

普通构建使用仓库中的 AAR 和原生库。重建前先检查 [构建脚本](../tools/audio-decoder/) 内的 NDK、工具链与校验值。FFmpeg 和 Media3 的对应源码保存在 `app/src/main/assets/licenses`，由 `audioDecoderSources` 单独发布。修改电视登录网页脚本时见 [lan-login](../tools/lan-login/README.md)。
