# Build-only. Never installs on a device.
param([string]$Cache = (Join-Path $PSScriptRoot "../.cache"))
$ErrorActionPreference = "Stop"
$PSNativeCommandUseErrorActionPreference = $true
$Cache = (Resolve-Path $Cache).Path
$api = Join-Path $Cache 'android.jar'
$bt = Join-Path $env:ANDROID_HOME 'build-tools/36.0.0'
$out = Join-Path $Cache 'instrumentation'
New-Item -ItemType Directory -Force "$out/classes","$out/dex" | Out-Null
Push-Location $PSScriptRoot
try {
    & javac -source 8 -target 8 -Xlint:-options -encoding UTF-8 -bootclasspath $api -cp "$Cache/out/app.jar" -d "$out/classes" ReaderChecks.java AccountCheck.java PictureCheck.java MarkupCheck.java
    & jar cf "$out/tests.jar" -C "$out/classes" .
    & java -cp "$bt/lib/d8.jar" com.android.tools.r8.D8 --release --lib $api --classpath "$Cache/out/app.jar" --min-api 10 --output "$out/dex" "$out/tests.jar"
    & "$bt/aapt.exe" package -f -M AndroidManifest.xml -I $api -F "$out/base.apk" "$out/dex"
    & "$bt/zipalign.exe" -f 4 "$out/base.apk" "$out/aligned.apk"
    & "$bt/apksigner.bat" sign --ks (Join-Path $HOME '.android/debug.keystore') --ks-key-alias androiddebugkey --ks-pass pass:android --key-pass pass:android --min-sdk-version 10 --v1-signing-enabled true --v4-signing-enabled false --out "$out/tests.apk" "$out/aligned.apk"
    & "$bt/apksigner.bat" verify --min-sdk-version 10 "$out/tests.apk"
} finally { Pop-Location }
