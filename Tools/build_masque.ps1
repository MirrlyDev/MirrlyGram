param(
    [string]$SingleTarget = ""
)

$ErrorActionPreference = "Stop"

$scriptDir = Split-Path -Parent $MyInvocation.MyCommand.Path
$projectRoot = (Resolve-Path (Join-Path $scriptDir "..")).Path
$crateDir = Join-Path $projectRoot "mirrlymasque"
$outJniLibs = Join-Path $projectRoot "TMessagesProj\src\main\jniLibs"
$apiLevel = 24

if (-not (Test-Path (Join-Path $crateDir "Cargo.toml"))) {
    throw "mirrlymasque Cargo.toml not found at $crateDir"
}

$candidateNdks = @(
    $env:ANDROID_NDK_HOME,
    $env:ANDROID_NDK_ROOT,
    $env:NDK_HOME
)
if ($env:ANDROID_SDK_ROOT) {
    $candidateNdks += (Join-Path $env:ANDROID_SDK_ROOT "ndk\29.0.14206865")
    $candidateNdks += (Get-ChildItem -Path (Join-Path $env:ANDROID_SDK_ROOT "ndk\*") -Directory -ErrorAction SilentlyContinue | Select-Object -ExpandProperty FullName)
}
if ($env:ANDROID_HOME) {
    $candidateNdks += (Join-Path $env:ANDROID_HOME "ndk\29.0.14206865")
    $candidateNdks += (Get-ChildItem -Path (Join-Path $env:ANDROID_HOME "ndk\*") -Directory -ErrorAction SilentlyContinue | Select-Object -ExpandProperty FullName)
}
if ($env:LOCALAPPDATA) {
    $localSdk = Join-Path $env:LOCALAPPDATA "Android\Sdk"
    $candidateNdks += (Join-Path $localSdk "ndk\29.0.14206865")
    $candidateNdks += (Get-ChildItem -Path (Join-Path $localSdk "ndk\*") -Directory -ErrorAction SilentlyContinue | Select-Object -ExpandProperty FullName)
}

$ndkDir = $candidateNdks |
    Where-Object { $_ -and (Test-Path (Join-Path $_ "toolchains\llvm\prebuilt")) } |
    Sort-Object -Descending |
    Select-Object -First 1

if (-not $ndkDir) {
    throw "Android NDK not found. Set ANDROID_NDK_HOME or install NDK 29 in Android SDK."
}
$ndkDir = (Resolve-Path $ndkDir).Path
$env:ANDROID_NDK_HOME = $ndkDir
$env:ANDROID_NDK_ROOT = $ndkDir
$env:NDK_HOME = $ndkDir
$env:CARGO_INCREMENTAL = "0"

$isWin = $IsWindows -or $env:OS -like "*Windows*"
$clangExt = if ($isWin) { ".cmd" } else { "" }
$exeExt = if ($isWin) { ".exe" } else { "" }

$ndkBinDir = Get-ChildItem -Path (Join-Path $ndkDir "toolchains\llvm\prebuilt\*\bin") -Directory -ErrorAction SilentlyContinue |
    Select-Object -First 1 -ExpandProperty FullName
if (-not $ndkBinDir -or -not (Test-Path $ndkBinDir)) {
    throw "Android NDK LLVM bin directory not found under $ndkDir"
}

$env:LIBCLANG_PATH = $ndkBinDir
if ($env:PATH -notlike "*$ndkBinDir*") {
    $env:PATH = "$ndkBinDir;$env:PATH"
}

$sdkRoot = Split-Path -Parent (Split-Path -Parent $ndkDir)
$cmakeRoot = Join-Path $sdkRoot "cmake"
if (Test-Path $cmakeRoot) {
    $cmakeBin = Get-ChildItem -Path $cmakeRoot -Directory -ErrorAction SilentlyContinue |
        Sort-Object Name -Descending |
        ForEach-Object { Join-Path $_.FullName "bin" } |
        Where-Object { (Test-Path (Join-Path $_ "cmake$exeExt")) -and (Test-Path (Join-Path $_ "ninja$exeExt")) } |
        Select-Object -First 1
    if ($cmakeBin) {
        if ($env:PATH -notlike "*$cmakeBin*") {
            $env:PATH = "$cmakeBin;$env:PATH"
        }
        $env:CMAKE = Join-Path $cmakeBin "cmake$exeExt"
        $env:CMAKE_GENERATOR = "Ninja"
        $env:CMAKE_MAKE_PROGRAM = Join-Path $cmakeBin "ninja$exeExt"
    }
}

if ($isWin) {
    $vswherePath = "${env:ProgramFiles(x86)}\Microsoft Visual Studio\Installer\vswhere.exe"
    if (Test-Path $vswherePath) {
        $vsInstall = & $vswherePath -latest -products * -requires Microsoft.VisualStudio.Component.VC.Tools.x86.x64 -property installationPath 2>$null
        if ($vsInstall -and (Test-Path "$vsInstall\VC\Tools\MSVC")) {
            $msvcVer = (Get-ChildItem "$vsInstall\VC\Tools\MSVC" | Sort-Object Name -Descending | Select-Object -First 1).Name
            $kitBase = "${env:ProgramFiles(x86)}\Windows Kits\10\Lib"
            $kitVer = $null
            if (Test-Path $kitBase) {
                $kitVer = (Get-ChildItem $kitBase | Where-Object { Test-Path (Join-Path $_.FullName "ucrt\x64\ucrt.lib") } | Sort-Object Name -Descending | Select-Object -First 1).Name
            }
            if ($msvcVer -and $kitVer) {
                $msvcLib = "$vsInstall\VC\Tools\MSVC\$msvcVer\lib\x64"
                $ucrtLib = "$kitBase\$kitVer\ucrt\x64"
                $umLib   = "$kitBase\$kitVer\um\x64"
                $msvcBin = "$vsInstall\VC\Tools\MSVC\$msvcVer\bin\Hostx64\x64"
                if (-not $env:LIB -or ($env:LIB -notlike "*$msvcLib*")) {
                    $env:LIB = "$msvcLib;$ucrtLib;$umLib" + ($(if ($env:LIB) { ";$env:LIB" } else { "" }))
                }
                if ($env:PATH -notlike "*$msvcBin*") {
                    $env:PATH = "$msvcBin;$env:PATH"
                }
            }
        }
    }
}

Remove-Item Env:RUSTFLAGS -ErrorAction SilentlyContinue
Remove-Item Env:CARGO_ENCODED_RUSTFLAGS -ErrorAction SilentlyContinue

$allTargets = @(
    @{ rust = "aarch64-linux-android";   abi = "arm64-v8a";   clangPrefix = "aarch64-linux-android";    envLower = "aarch64_linux_android";   envUpper = "AARCH64_LINUX_ANDROID" },
    @{ rust = "armv7-linux-androideabi"; abi = "armeabi-v7a"; clangPrefix = "armv7a-linux-androideabi"; envLower = "armv7_linux_androideabi"; envUpper = "ARMV7_LINUX_ANDROIDEABI" }
)

$effectiveSingle = if ($SingleTarget) { $SingleTarget } elseif ($env:MIRRLY_SINGLE_ABI) { $env:MIRRLY_SINGLE_ABI } else { "" }
$targetsToBuild = if ($effectiveSingle) {
    $matched = @($allTargets | Where-Object { $_.rust -eq $effectiveSingle -or $_.abi -eq $effectiveSingle })
    if ($matched.Count -eq 0) {
        throw "Unsupported ABI '$effectiveSingle'. Expected: arm64-v8a or armeabi-v7a."
    }
    $matched
} else {
    $allTargets
}

$arTool = Join-Path $ndkBinDir "llvm-ar$exeExt"
$ranlibTool = Join-Path $ndkBinDir "llvm-ranlib$exeExt"
$stripTool = Join-Path $ndkBinDir "llvm-strip$exeExt"
$readelfTool = Join-Path $ndkBinDir "llvm-readelf$exeExt"

foreach ($t in $targetsToBuild) {
    $ccTool = Join-Path $ndkBinDir "$($t.clangPrefix)$apiLevel-clang$clangExt"
    $cxxTool = Join-Path $ndkBinDir "$($t.clangPrefix)$apiLevel-clang++$clangExt"
    if (-not (Test-Path $ccTool)) {
        throw "NDK compiler not found: $ccTool"
    }
    Set-Item -Path "Env:CC_$($t.envLower)" -Value $ccTool
    Set-Item -Path "Env:CXX_$($t.envLower)" -Value $cxxTool
    Set-Item -Path "Env:AR_$($t.envLower)" -Value $arTool
    Set-Item -Path "Env:RANLIB_$($t.envLower)" -Value $ranlibTool
    Set-Item -Path "Env:CARGO_TARGET_$($t.envUpper)_LINKER" -Value $ccTool
    Set-Item -Path "Env:CARGO_TARGET_$($t.envUpper)_AR" -Value $arTool
}

Push-Location $crateDir
try {
    foreach ($t in $targetsToBuild) {
        Write-Host "Building libmirrlymasque.so [$($t.abi) / $($t.rust)] (API $apiLevel)..." -ForegroundColor Cyan
        & cargo build --release --lib --target $t.rust
        if ($LASTEXITCODE -ne 0) {
            throw "cargo build failed for $($t.rust) with exit code $LASTEXITCODE"
        }

        $builtSo = Join-Path $crateDir "target\$($t.rust)\release\libmirrlymasque.so"
        if (-not (Test-Path $builtSo)) {
            throw "Built shared library not found: $builtSo"
        }

        $abiOutDir = Join-Path $outJniLibs $t.abi
        if (-not (Test-Path $abiOutDir)) {
            New-Item -ItemType Directory -Path $abiOutDir -Force | Out-Null
        }
        $destSo = Join-Path $abiOutDir "libmirrlymasque.so"
        Copy-Item -Path $builtSo -Destination $destSo -Force

        if (Test-Path $stripTool) {
            & $stripTool --strip-all --remove-section=.comment --remove-section=.note.GNU-stack "$destSo"
        }

        if ($t.abi -eq "arm64-v8a" -and (Test-Path $readelfTool)) {
            $loadAligns = & $readelfTool -lW "$destSo" | Select-String "LOAD" | ForEach-Object { ($_ -split '\s+')[-1] } | Sort-Object -Unique
            Write-Host "  ELF LOAD alignment ($($t.abi)): $($loadAligns -join ', ')" -ForegroundColor DarkCyan
            if ($loadAligns -notcontains "0x4000") {
                throw "16 KiB ELF alignment check failed for $destSo (found: $($loadAligns -join ', '))"
            }
        }

        $size = (Get-Item $destSo).Length
        Write-Host "  -> $($t.abi)/libmirrlymasque.so ($size bytes)" -ForegroundColor Green
    }
} finally {
    Pop-Location
}
