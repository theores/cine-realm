param([switch]$SkipNative)
$ErrorActionPreference = 'Stop'
$root = [IO.Path]::GetFullPath((Join-Path $PSScriptRoot '..\..'))
$work = Join-Path $root '.tools\audio-decoder-build'
$jdk = Join-Path $root '.tools\jdk\jdk-17.0.21.1+2'
$sdk = Join-Path $root '.tools\android-sdk'
$cache = Join-Path $root '.tools\gradle-home\caches\modules-2\files-2.1'
$bash = Join-Path $env:ProgramFiles 'Git\usr\bin\bash.exe'
foreach ($folder in @($work, "$work\upstream", "$work\make", "$work\classes", "$work\classpath", "$work\aar")) {
    New-Item -ItemType Directory -Force -Path $folder | Out-Null
}
foreach ($source in (Get-Content (Join-Path $PSScriptRoot 'sources.json') -Raw | ConvertFrom-Json)) {
    $file = if ($source.file -match '\.(java|cc)$|^proguard.txt$|^CMakeLists.txt$|^build_ffmpeg.sh$|^LICENSE-') {
        Join-Path "$work\upstream" $source.file
    } else { Join-Path $work $source.file }
    if (!(Test-Path $file)) {
        & curl.exe -fL --connect-timeout 15 --max-time 180 -sS $source.url -o $file
        if ($LASTEXITCODE -ne 0) { throw "下载失败：$($source.file)" }
    }
    if ((Get-FileHash $file -Algorithm SHA256).Hash -ine $source.sha256) { throw "散列不符：$($source.file)" }
}
if (!(Test-Path "$sdk\ndk\26.1.10909125")) {
    $env:JAVA_HOME = $jdk
    & "$sdk\cmdline-tools\latest\bin\sdkmanager.bat" "--sdk_root=$sdk" 'ndk;26.1.10909125'
    if ($LASTEXITCODE -ne 0) { throw 'NDK 安装失败' }
}
if (!(Test-Path "$work\ffmpeg-6.0.1\configure")) {
    & tar.exe -xf "$work\ffmpeg-6.0.1.tar.xz" -C $work
    if ($LASTEXITCODE -ne 0) { throw 'FFmpeg 解压失败' }
}
if (!(Test-Path "$work\make\usr\bin\make.exe")) {
    & tar.exe -xf "$work\make.pkg.tar.zst" -C "$work\make"
    if ($LASTEXITCODE -ne 0) { throw 'make 解压失败' }
}
if (!$SkipNative) {
    $env:WATCHTV_ROOT = $root
    & $bash -lc 'root="$(cygpath -u "$WATCHTV_ROOT")"; bash "$root/tools/audio-decoder/build-native.sh"'
    if ($LASTEXITCODE -ne 0) { throw '音频原生库构建失败，请检查各架构构建日志' }
}
Add-Type -AssemblyName System.IO.Compression.FileSystem
$cp = @("$sdk\platforms\android-35\android.jar")
foreach ($module in @('media3-common', 'media3-decoder', 'media3-exoplayer', 'annotation-experimental')) {
    $group = if ($module -eq 'annotation-experimental') { 'androidx.annotation' } else { 'androidx.media3' }
    $folder = if ($group -eq 'androidx.media3') { "$cache\$group\$module\1.6.1" } else { "$cache\$group\$module" }
    $aar = Get-ChildItem $folder -Recurse -Filter '*.aar' | Select-Object -First 1
    if (!$aar) { throw "请先恢复项目现有依赖：$module" }
    $zip = [IO.Compression.ZipFile]::OpenRead($aar.FullName)
    try {
        $jar = "$work\classpath\$module.jar"
        [IO.Compression.ZipFileExtensions]::ExtractToFile($zip.GetEntry('classes.jar'), $jar, $true)
        $cp += $jar
    } finally { $zip.Dispose() }
}
foreach ($group in @('androidx.annotation', 'org.checkerframework', 'com.google.guava', 'com.google.errorprone', 'org.jetbrains.kotlin\kotlin-stdlib')) {
    $cp += @(Get-ChildItem "$cache\$group" -Recurse -Filter '*.jar' -ErrorAction SilentlyContinue | Select-Object -ExpandProperty FullName)
}
& "$jdk\bin\javac.exe" -source 8 -target 8 -encoding UTF-8 -classpath ($cp -join ';') -d "$work\classes" (Get-ChildItem "$work\upstream\*.java" | Select-Object -ExpandProperty FullName)
if ($LASTEXITCODE -ne 0) { throw '官方 Java 音频封装编译失败' }
& "$jdk\bin\jar.exe" --create --file "$work\aar\classes.jar" -C "$work\classes" .
if ($LASTEXITCODE -ne 0) { throw 'Java 封装打包失败' }
Copy-Item "$work\upstream\proguard.txt" "$work\aar\proguard.txt" -Force
Set-Content "$work\aar\AndroidManifest.xml" '<manifest xmlns:android="http://schemas.android.com/apk/res/android" package="androidx.media3.decoder.ffmpeg"><uses-sdk android:minSdkVersion="21" /></manifest>' -Encoding utf8
Set-Content "$work\aar\R.txt" '' -Encoding utf8
foreach ($abi in @('armeabi-v7a', 'arm64-v8a', 'x86', 'x86_64')) {
    $library = "$work\aar\jni\$abi\libffmpegJNI.so"
    if (!(Test-Path $library) -or (Get-Item $library).Length -lt 100000) { throw "缺少有效原生解码库：$abi" }
    $inspection = & "$sdk\ndk\26.1.10909125\toolchains\llvm\prebuilt\windows-x86_64\bin\llvm-readobj.exe" --elf-output-style=JSON --notes $library | ConvertFrom-Json
    if ($LASTEXITCODE -ne 0) { throw "无法检查原生解码库：$abi" }
    $note = ($inspection.Notes.NoteSection | Where-Object Name -eq '.note.android.ident').Note
    [byte[]]$description = $note.'Description data'.Bytes
    if ($description.Length -lt 4 -or [BitConverter]::ToUInt32($description, 0) -ne 21) {
        throw "原生解码库不是 API 21 产物：$abi，请不要跳过原生重编"
    }
}
$licenses = Join-Path $root 'app\src\main\assets\licenses'
New-Item -ItemType Directory -Force -Path $licenses, "$root\app\libs" | Out-Null
Copy-Item "$work\upstream\LICENSE-APACHE-2.0.txt" "$licenses\Media3-FFmpeg-APACHE-2.0.txt" -Force
Copy-Item "$work\ffmpeg-6.0.1\COPYING.LGPLv2.1" "$licenses\FFmpeg-LGPL-2.1.txt" -Force
Copy-Item "$sdk\ndk\26.1.10909125\NOTICE.toolchain" "$licenses\Android-NDK-TOOLCHAIN-NOTICE.txt" -Force
# 保留对应源码与重建材料，Gradle 将其汇总为 APK 外的同版本配套源码包。
Copy-Item "$work\ffmpeg-6.0.1.tar.xz" "$licenses\ffmpeg-6.0.1-source.tar.xz" -Force
Copy-Item (Join-Path $PSScriptRoot 'build-native.sh'), (Join-Path $PSScriptRoot 'sources.json'), $PSCommandPath $licenses -Force
$sourceZip = "$licenses\media3-ffmpeg-1.6.1-source.zip"
if (Test-Path $sourceZip) { Remove-Item $sourceZip }
[IO.Compression.ZipFile]::CreateFromDirectory("$work\upstream", $sourceZip)
$target = "$root\app\libs\media3-decoder-ffmpeg-1.6.1.aar"
if (Test-Path $target) { Remove-Item $target }
[IO.Compression.ZipFile]::CreateFromDirectory("$work\aar", $target)
Get-Item $target | Select-Object FullName, Length
