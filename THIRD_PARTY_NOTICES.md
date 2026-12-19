# 第三方组件

| 组件 | 许可及来源 |
| --- | --- |
| AndroidX、Compose、Media3 | [Apache-2.0](https://github.com/androidx/media) |
| FFmpeg 6.0.1 | [LGPL-2.1-or-later](app/src/main/assets/licenses/FFmpeg-LGPL-2.1.txt) |
| Kotlin、kotlinx.coroutines | [Apache-2.0](https://github.com/Kotlin/kotlinx.coroutines) |
| OkHttp、Coil | [OkHttp](https://github.com/square/okhttp) 与 [Coil](https://github.com/coil-kt/coil) 均采用 Apache-2.0 |
| ZXing 与 ZXing Android Embedded | [ZXing](https://github.com/zxing/zxing) 与 [JourneyApps](https://github.com/journeyapps/zxing-android-embedded) 均采用 Apache-2.0 |
| NanoHTTPD | [BSD-3-Clause](https://github.com/NanoHttpd/nanohttpd) |
| commonmark-java | [BSD-2-Clause](https://github.com/commonmark/commonmark-java) |

依赖版本见 [app/build.gradle.kts](app/build.gradle.kts)。[随附声明](app/src/main/assets/licenses/) 包含原生工具链说明、解码器相关许可证、设备同步组件声明和 FFmpeg、Media3 扩展源码。版本发布附带解码器源码压缩包。原生库的构建脚本和源码校验值位于 [tools/audio-decoder](tools/audio-decoder/)。

本项目的 GPL 授权不改变第三方组件的原有授权。再分发时请保留对应声明及源码。
