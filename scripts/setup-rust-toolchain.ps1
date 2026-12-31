#Requires -Version 5.1
<#
.SYNOPSIS
    Sets up a portable Rust + Android NDK toolchain under E:\AI\toolchain.
    Does not touch the registry, system PATH, or C: drive caches. Idempotent.
#>
[CmdletBinding()]
param()

$ErrorActionPreference = "Stop"

$ToolchainRoot = "E:\AI\toolchain"
$RustupHome = "$ToolchainRoot\rustup"
$CargoHome = "$ToolchainRoot\cargo"
$JdkHome = "$ToolchainRoot\jdk"
$AndroidSdk = "$ToolchainRoot\android-sdk"
$NdkVersion = "28.2.13676358"
$RustupInitUrl = "https://static.rust-lang.org/rustup/dist/x86_64-pc-windows-gnu/rustup-init.exe"
$RustupInitExe = "$ToolchainRoot\rustup-init.exe"
$MingwDir = "$ToolchainRoot\mingw64"
$MingwBin = "$MingwDir\bin"
$MingwUrl = "https://github.com/brechtsanders/winlibs_mingw/releases/download/16.2.0posix-23.1.3-14.0.0-msvcrt-r3/winlibs-x86_64-posix-seh-gcc-16.2.0-mingw-w64msvcrt-14.0.0-r3.zip"
$MingwZip = "$ToolchainRoot\winlibs-mingw64.zip"

if (-not (Test-Path $ToolchainRoot)) {
    New-Item -ItemType Directory -Path $ToolchainRoot -Force | Out-Null
}

$env:RUSTUP_HOME = $RustupHome
$env:CARGO_HOME = $CargoHome
$env:JAVA_HOME = $JdkHome
$env:ANDROID_HOME = $AndroidSdk
$env:PATH = "$CargoHome\bin;$env:PATH"

$CargoExe = Join-Path "$CargoHome\bin" "cargo.exe"
$RustcExe = Join-Path "$CargoHome\bin" "rustc.exe"
$RustupExe = Join-Path "$CargoHome\bin" "rustup.exe"

# [1/4] Portable Rust toolchain (x86_64-pc-windows-gnu, no MSVC needed)
if (-not (Test-Path $CargoExe) -or -not (Test-Path $RustcExe)) {
    Write-Host "[1/4] Downloading rustup-init.exe (x86_64-pc-windows-gnu) ..."
    & curl.exe -L --fail --retry 3 --silent --show-error -o $RustupInitExe $RustupInitUrl
    if ($LASTEXITCODE -ne 0) {
        throw "Failed to download rustup-init.exe (exit code: $LASTEXITCODE)"
    }

    Write-Host "      Installing stable-x86_64-pc-windows-gnu into $RustupHome / $CargoHome ..."
    & $RustupInitExe -y --no-modify-path --default-host x86_64-pc-windows-gnu --default-toolchain stable --profile minimal
    if ($LASTEXITCODE -ne 0) {
        throw "rustup-init.exe failed (exit code: $LASTEXITCODE)"
    }

    if (Test-Path $RustupInitExe) {
        Remove-Item -Path $RustupInitExe -Force
    }
} else {
    Write-Host "[1/4] Rust toolchain already installed, skipping."
}

# [2/4] Portable WinLibs MinGW-w64 MSVCRT (provides complete dlltool/as/gcc/ld/ar)
if ((-not (Test-Path "$MingwBin\dlltool.exe")) -or (-not (Test-Path "$MingwBin\as.exe")) -or (-not (Test-Path "$MingwBin\gcc.exe"))) {
    Write-Host "[2/4] Downloading WinLibs MinGW-w64 MSVCRT portable zip (~264 MB) ..."
    & curl.exe -L --fail --retry 3 --silent --show-error -o $MingwZip $MingwUrl
    if ($LASTEXITCODE -ne 0) {
        throw "Failed to download WinLibs MinGW-w64 (exit code: $LASTEXITCODE)"
    }

    Write-Host "      Extracting into $ToolchainRoot ..."
    & tar.exe -xf $MingwZip -C $ToolchainRoot
    if ($LASTEXITCODE -ne 0) {
        throw "Failed to extract $MingwZip (exit code: $LASTEXITCODE)"
    }

    if (Test-Path $MingwZip) {
        Remove-Item -Path $MingwZip -Force
    }

    foreach ($tool in @("dlltool.exe", "as.exe", "gcc.exe")) {
        $toolPath = Join-Path $MingwBin $tool
        if (-not (Test-Path $toolPath)) {
            throw "Expected tool not found after extracting WinLibs: $toolPath"
        }
    }
} else {
    Write-Host "[2/4] WinLibs MinGW-w64 already installed, skipping."
}

# [3/4] Desktop and Android compilation targets
Write-Host "[3/4] Ensuring targets installed (x86_64-pc-windows-gnu / aarch64-linux-android / armv7-linux-androideabi) ..."
& $RustupExe target add x86_64-pc-windows-gnu aarch64-linux-android armv7-linux-androideabi
if ($LASTEXITCODE -ne 0) {
    throw "rustup target add failed (exit code: $LASTEXITCODE)"
}

# [4/4] Android NDK side-by-side via existing cmdline-tools
$SdkManager = "$AndroidSdk\cmdline-tools\latest\bin\sdkmanager.bat"
$NdkDir = "$AndroidSdk\ndk\$NdkVersion"
$NdkClang = "$NdkDir\toolchains\llvm\prebuilt\windows-x86_64\bin\clang.exe"

if (-not (Test-Path $NdkClang)) {
    if (-not (Test-Path $SdkManager)) {
        throw "sdkmanager.bat not found: $SdkManager"
    }

    Write-Host "[4/4] Accepting Android SDK licenses and installing ndk;$NdkVersion ..."
    $yesLines = 1..40 | ForEach-Object { "y" }
    $yesLines | & $SdkManager --sdk_root="$AndroidSdk" --licenses | Out-Null

    & $SdkManager --sdk_root="$AndroidSdk" "ndk;$NdkVersion"
    if ($LASTEXITCODE -ne 0) {
        throw "Failed to install ndk;$NdkVersion (exit code: $LASTEXITCODE)"
    }

    if (-not (Test-Path $NdkClang)) {
        throw "clang.exe not found after NDK installation: $NdkClang"
    }
} else {
    Write-Host "[4/4] Android NDK $NdkVersion already installed, skipping."
}

Write-Host ""
Write-Host "===================== Toolchain Status ====================="
Write-Host "RUSTUP_HOME = $RustupHome"
Write-Host "CARGO_HOME  = $CargoHome"
Write-Host "MINGW_BIN   = $MingwBin"
Write-Host "ANDROID_SDK = $AndroidSdk"
Write-Host "NDK_DIR     = $NdkDir"
Write-Host -NoNewline "rustc       = "; & $RustcExe --version
Write-Host -NoNewline "cargo       = "; & $CargoExe --version
$GccFirstLine = (& "$MingwBin\gcc.exe" --version | Select-Object -First 1)
Write-Host "gcc         = $GccFirstLine"
Write-Host "Installed targets:"
& $RustupExe target list --installed | ForEach-Object { Write-Host "  - $_" }
Write-Host "============================================================"
