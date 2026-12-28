# Requires PowerShell 7, JDK 21, Android SDK build-tools 36.0.0.
param(
    [string]$Cache = (Join-Path $PSScriptRoot ".cache"),
    [int]$TestSocksPort = 0,
    [switch]$Live,
    [switch]$RebuildLibraries,
    [switch]$UnsignedRelease
)
$ErrorActionPreference = "Stop"
$PSNativeCommandUseErrorActionPreference = $true
Push-Location $PSScriptRoot
try {
    New-Item -ItemType Directory -Force $Cache | Out-Null
    $Cache = (Resolve-Path $Cache).Path
    $bt = Join-Path $env:ANDROID_HOME 'build-tools/36.0.0'
    $out = Join-Path $Cache 'out'
    $api = Join-Path $Cache 'android.jar'
    $tools = "$bt/lib/d8.jar"
    function Get-VerifiedFile([string]$URL,[string]$File,[string]$Digest) {
        if (!(Test-Path -LiteralPath $File)) {
            & curl -fsSL --retry 2 --max-time 300 $URL -o "$File.part"
            if ((Get-FileHash "$File.part").Hash -ne $Digest) { throw "Download mismatch $File" }
            Move-Item -LiteralPath "$File.part" -Destination $File
        }
        if ((Get-FileHash $File).Hash -ne $Digest) { throw "Cache mismatch $File" }
    }
    if (!(Test-Path $api)) {
        $temporaryArchive = !(Test-Path -LiteralPath "$Cache/clean.zip")
        Get-VerifiedFile "https://dl.google.com/android/repository/android-2.3.3_r02-linux.zip" "$Cache/clean.zip" "54BDB0F1CA06BA5747061DDEEA20F431AF72C448334FD4D3D7F84EA2CCD29FEA"
        $zip = [IO.Compression.ZipFile]::OpenRead("$Cache/clean.zip")
        try {
            [IO.Compression.ZipFileExtensions]::ExtractToFile($zip.GetEntry('android-2.3.3_r02-linux/android.jar'), $api)
        } finally { $zip.Dispose() }
        if ($temporaryArchive) { Remove-Item -LiteralPath "$Cache/clean.zip" }
    }
    if ((Get-FileHash $api).Hash -ne '0160896AAFD1DA1D3FDD9CF3A3DD0D6C9AB7AC98FFFEABA8EBF44CCDC2E37356') { throw 'API 10 SDK mismatch' }
    $bc = [ordered]@{
        bcprov = '0F1AE1E90ADBDF1804F53C5BD3B5E43085AE367C0BD82F1035911A810D9E796D'
        bctls = '2366FC66E2A6EE121CB903E6BB63FDD0546AA57C95A4B20066F05AC35C3C6CFB'
        bcutil = '103A4BD0665D328EAD3E52488F52E21A3AB01F0C0937C3C4FFDF8EEFB8C93DF3'
    }
    $jars = foreach ($lib in $bc.Keys) {
        $name = "$lib-jdk15to18"
        $file = "$Cache/$name-1.87.jar"
        Get-VerifiedFile "https://repo.maven.apache.org/maven2/org/bouncycastle/$name/1.87/$name-1.87.jar" $file $bc[$lib]
        $file
    }
    Get-VerifiedFile 'https://repo.maven.apache.org/maven2/org/json/json/20250517/json-20250517.jar' "$Cache/test-json.jar" '3EA61B2A06E31EDF1C91134FE9106B0EBB16628BE169F3DB75BC7A2B06B45796'
    New-Item -ItemType Directory -Force "$out/assets","$out/res/drawable-mdpi","$out/dex","$out/classes" | Out-Null
    if ((Get-FileHash tools/public-roots.bin).Hash -ne '9A01802E752B069BDB18F6B690DD39FD5FEF5B943B6F34913D60C465147279F0') { throw 'Root bundle mismatch' }
    if ($RebuildLibraries -or !(Test-Path "$out/relocated.jar")) { & java tools/Prepare.java $out @jars }
    else { & java tools/Prepare.java $out }
    & java -cp $jars[0] org.bouncycastle.LICENSE | Set-Content "$out/assets/BC-LICENSE.txt" -Encoding utf8
    Copy-Item ../app/src/main/res/mipmap-mdpi/ic_launcher.png "$out/res/drawable-mdpi/ic_launcher.png"
    Copy-Item ../LICENSE "$out/assets/Re-Dollars-LICENSE.txt"
    (Get-Content src/Transport.java -Raw).Replace('org.bouncycastle','org.legacycrypto') | Set-Content "$out/Transport.java" -Encoding utf8
    $classes = "$out/classes/mk/ry/redollars/legacy"
    if (Test-Path -LiteralPath $classes) {
        Get-ChildItem -LiteralPath $classes -Filter '*.class' -File | ForEach-Object { Remove-Item -LiteralPath $_.FullName }
    }
    $sources = (Get-ChildItem -LiteralPath src -File -Filter '*.java' | Where-Object Name -ne 'Transport.java').FullName
    & javac -source 8 -target 8 -Xlint:-options -encoding UTF-8 -bootclasspath $api -cp "$out/relocated.jar" -d "$out/classes" "$out/Transport.java" @sources
    & jar cf "$out/app.jar" -C "$out/classes" .
    & java -Xmx1536m -cp $tools com.android.tools.r8.R8 --classfile --release --lib $api --pg-conf rules.pro --output "$out/small.jar" "$out/app.jar" "$out/relocated.jar"
    & javac -encoding UTF-8 -cp "$out/classes$([IO.Path]::PathSeparator)$Cache/test-json.jar" -d "$out/tests" tools/Probe.java
    $testArgs = @("$out/assets/roots.bin")
    if ($TestSocksPort -gt 0) { $testArgs += "$TestSocksPort" } elseif ($Live) { $testArgs += 'direct' }
    & java -cp "$out/small.jar$([IO.Path]::PathSeparator)$out/tests$([IO.Path]::PathSeparator)$Cache/test-json.jar" mk.ry.redollars.legacy.Probe @testArgs
    & java -Xmx1536m -cp $tools com.android.tools.r8.D8 --release --lib $api --min-api 10 --output "$out/dex" "$out/small.jar"
    if ((Get-ChildItem "$out/dex" -Filter '*.dex').Count -ne 1) { throw "Single DEX required" }
    $manifest = [xml](Get-Content AndroidManifest.xml -Raw)
    if (!$UnsignedRelease) {
        $manifest.manifest.package += '.debug'
        $manifest.manifest.versionName += '-测试版-debug01'
        $manifest.manifest.application.label += ' 测试版'
        $manifest.manifest.application.debuggable = 'true'
    }
    $manifest.Save("$out/AndroidManifest.xml")
    Copy-Item native/COPYING "$out/assets/libwebp-COPYING.txt"
    Copy-Item native/PATENTS "$out/assets/libwebp-PATENTS.txt"
    & "$bt/aapt" package -f -M "$out/AndroidManifest.xml" -I $api -S "$out/res" -A "$out/assets" -F "$out/base.apk" "$out/dex" "native/package"
    & "$bt/zipalign" -f 4 "$out/base.apk" "$out/aligned.apk"
    if ($UnsignedRelease) {
        Copy-Item -LiteralPath "$out/aligned.apk" -Destination "$out/legacy-unsigned.apk"
        & "$bt/aapt" dump badging "$out/legacy-unsigned.apk"
        return
    }
    $key = Join-Path $HOME '.android/debug.keystore'
    if (!(Test-Path $key)) { throw 'Missing local Android debug keystore' }
    & "$bt/apksigner" sign --ks $key --ks-key-alias androiddebugkey --ks-pass pass:android --key-pass pass:android --min-sdk-version 10 --v1-signing-enabled true --v4-signing-enabled false --out "$out/legacy.apk" "$out/aligned.apk"
    & "$bt/apksigner" verify --min-sdk-version 10 --verbose --print-certs "$out/legacy.apk"
    & "$bt/aapt" dump badging "$out/legacy.apk" | Select-String 'package:|sdkVersion|targetSdkVersion|launchable-activity'
    $version = $manifest.manifest.versionName
    $name = "re-dollars-legacy-v$version.apk"
    Copy-Item -LiteralPath "$out/legacy.apk" -Destination "$out/$name"
    Get-FileHash -LiteralPath "$out/$name" | Format-List Hash,Path
} finally { Pop-Location }
