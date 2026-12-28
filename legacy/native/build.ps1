# Rebuild the small, scalar decoder with Zig 0.13.0 and the public libwebp source.
param([string]$Cache, [string]$Zig="zig")
$ErrorActionPreference='Stop'
$PSNativeCommandUseErrorActionPreference=$true
$Cache=(Resolve-Path $Cache).Path
$source="$Cache/libwebp-1.6.0"
if (!(Test-Path "$Cache/libwebp.tar.gz")) {
    curl -fsSL "https://storage.googleapis.com/downloads.webmproject.org/releases/webp/libwebp-1.6.0.tar.gz" -o "$Cache/libwebp.tar.gz"
}
if ((Get-FileHash "$Cache/libwebp.tar.gz").Hash -ne 'E4AB7009BF0629FD11982D4C2AA83964CF244CFFBA7347ECD39019A9E38C4564') {throw 'Wrong source digest'}
tar -xf "$Cache/libwebp.tar.gz" -C $Cache
$files=(Get-ChildItem "$source/src/dec/*.c").FullName
foreach($dir in 'dsp','utils'){
    foreach($line in Get-Content "$source/src/$dir/Makefile.am"){
        if ($line -match '^COMMON_SOURCES \+= (\w+\.c)$') { $files+="$source/src/$dir/$($Matches[1])" }
    }
}
New-Item -ItemType Directory -Force "$source/src/webp" | Out-Null
Set-Content "$source/src/webp/config.h" "#define HAVE_MALLOC_H 1"
$targets=@{'armeabi'=@('arm-linux-musleabi','arm926ej_s');'x86'=@('x86-linux-musl','pentium4');'arm64-v8a'=@('aarch64-linux-musl','generic');'x86_64'=@('x86_64-linux-musl','x86_64')}
foreach($abi in 'armeabi','x86','arm64-v8a','x86_64'){
    $dest="$PSScriptRoot/package/lib/$abi"
    New-Item -ItemType Directory -Force $dest | Out-Null
    $triple,$cpu=$targets[$abi]
    $inc=(Split-Path (Get-Command $Zig).Source) + '/lib/libc/include'
    $arch=$triple.Split('-')[0]
    # Link against the device libc by SONAME. The import stub is never packaged.
    $stub="$Cache/libimports.so"
    & $Zig cc -target $triple "-mcpu=$cpu" -fPIC -shared -nostdlib -Os -s '-Wl,-soname,libc.so' "$PSScriptRoot/imports.c" -o $stub
    $runtime=@()
    if ($abi -eq 'armeabi') {
        Set-Content "$Cache/rt.c" '/* compiler builtins */'
        & $Zig build-lib -target $triple "-mcpu=$cpu" -O ReleaseSmall -fPIC -fcompiler-rt "-femit-bin=$Cache/rt.a" "$Cache/rt.c"
        $runtime=@("-Wl,--whole-archive","$Cache/rt.a","-Wl,--no-whole-archive")
    }
    & $Zig cc -target $triple "-mcpu=$cpu" -Os -DNDEBUG -DHAVE_CONFIG_H -DWEBP_MAX_ALLOCABLE_MEMORY=16777216 -fno-stack-protector -fvisibility=hidden -ffunction-sections -fdata-sections -fPIC -shared -nostdlib "-Wl,--version-script=$PSScriptRoot/export.map" -isystem "$inc/$arch-linux-musl" -isystem "$inc/generic-musl" '-Wl,--gc-sections' '-Wl,--hash-style=both' '-Wl,-z,max-page-size=16384' -s "-I$source" "-I$PSScriptRoot" "-I$env:JAVA_HOME/include" "$PSScriptRoot/webp.c" @files @runtime $stub -o "$dest/libsmallwebp.so"
}
Copy-Item "$source/COPYING","$source/PATENTS" $PSScriptRoot -Force
