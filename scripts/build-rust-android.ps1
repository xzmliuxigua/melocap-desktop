#Requires -Version 5.1
<#
.SYNOPSIS
    Builds Android dual-ABI libmelocap_core.so (arm64-v8a, armeabi-v7a) and UniFFI Kotlin bindings.
    By default writes only to rust\dist\android\; pass -SyncToMobile to copy into E:\AI\record.
#>
[CmdletBinding()]
param(
    [switch]$SyncToMobile,
    [string]$MobileRepo = "E:\AI\record"
)

$ErrorActionPreference = "Stop"

$RepoRoot = (Resolve-Path (Join-Path $PSScriptRoot "..")).Path
$ManifestPath = Join-Path $RepoRoot "rust\Cargo.toml"
$DistRoot = Join-Path $RepoRoot "rust\dist\android"
$JniLibsRoot = Join-Path $DistRoot "jniLibs"
$KotlinOutDir = Join-Path $DistRoot "kotlin"

$ToolchainRoot = "E:\AI\toolchain"
$NdkVersion = "28.2.13676358"
$NdkDir = "$ToolchainRoot\android-sdk\ndk\$NdkVersion"
$LlvmBin = "$NdkDir\toolchains\llvm\prebuilt\windows-x86_64\bin"

$env:RUSTUP_HOME = "$ToolchainRoot\rustup"
$env:CARGO_HOME = "$ToolchainRoot\cargo"
$env:CARGO_TARGET_DIR = "$ToolchainRoot\_melocap_rust_target"
$env:ANDROID_HOME = "$ToolchainRoot\android-sdk"
$env:PATH = "$env:CARGO_HOME\bin;$env:PATH"

$MingwBin = "$ToolchainRoot\mingw64\bin"
$CargoExe = Join-Path "$env:CARGO_HOME\bin" "cargo.exe"
if (-not (Test-Path $CargoExe)) {
    throw "cargo.exe not found at $CargoExe. Run scripts\setup-rust-toolchain.ps1 first."
}
if (Test-Path $MingwBin) {
    $env:PATH = "$MingwBin;$env:CARGO_HOME\bin;$env:PATH"
}
if (-not (Test-Path "$LlvmBin\clang.exe")) {
    throw "Android NDK clang.exe not found under $LlvmBin. Run scripts\setup-rust-toolchain.ps1 first."
}

# Cross-compile configuration for Android minSdk = 24 (16 KB page alignment for arm64)
$env:CARGO_TARGET_AARCH64_LINUX_ANDROID_LINKER = "$LlvmBin\aarch64-linux-android24-clang.cmd"
$env:CC_aarch64_linux_android = "$LlvmBin\aarch64-linux-android24-clang.cmd"
$env:AR_aarch64_linux_android = "$LlvmBin\llvm-ar.exe"
$env:CARGO_TARGET_AARCH64_LINUX_ANDROID_RUSTFLAGS = "-C link-arg=-Wl,-z,max-page-size=16384"

$env:CARGO_TARGET_ARMV7_LINUX_ANDROIDEABI_LINKER = "$LlvmBin\armv7a-linux-androideabi24-clang.cmd"
$env:CC_armv7_linux_androideabi = "$LlvmBin\armv7a-linux-androideabi24-clang.cmd"
$env:AR_armv7_linux_androideabi = "$LlvmBin\llvm-ar.exe"

$Targets = @(
    @{ Triple = "aarch64-linux-android"; Abi = "arm64-v8a" },
    @{ Triple = "armv7-linux-androideabi"; Abi = "armeabi-v7a" }
)

foreach ($Item in $Targets) {
    $Triple = $Item.Triple
    $Abi = $Item.Abi
    Write-Host "Building melocap-ffi ($Triple -> $Abi, release) ..."
    & $CargoExe build --manifest-path $ManifestPath -p melocap-ffi --release --target $Triple
    if ($LASTEXITCODE -ne 0) {
        throw "cargo build failed for melocap-ffi ($Triple, exit code: $LASTEXITCODE)"
    }

    $BuiltSo = Join-Path $env:CARGO_TARGET_DIR "$Triple\release\libmelocap_core.so"
    if (-not (Test-Path $BuiltSo)) {
        throw "Expected shared library not found: $BuiltSo"
    }

    $AbiDir = Join-Path $JniLibsRoot $Abi
    New-Item -ItemType Directory -Path $AbiDir -Force | Out-Null
    Copy-Item -Path $BuiltSo -Destination (Join-Path $AbiDir "libmelocap_core.so") -Force
}

Write-Host "Generating UniFFI Kotlin bindings ..."
if (Test-Path $KotlinOutDir) {
    Remove-Item -Path $KotlinOutDir -Recurse -Force
}
New-Item -ItemType Directory -Path $KotlinOutDir -Force | Out-Null

$Arm64So = Join-Path $JniLibsRoot "arm64-v8a\libmelocap_core.so"
& $CargoExe run --manifest-path $ManifestPath -p uniffi-bindgen -- generate --library $Arm64So --language kotlin --out-dir $KotlinOutDir
if ($LASTEXITCODE -ne 0) {
    throw "uniffi-bindgen failed (exit code: $LASTEXITCODE)"
}

Write-Host ""
Write-Host "Android artifacts built successfully:"
foreach ($Item in $Targets) {
    $SoPath = Join-Path $JniLibsRoot "$($Item.Abi)\libmelocap_core.so"
    $Bytes = [System.IO.File]::ReadAllBytes($SoPath)
    $IsElf = ($Bytes.Length -ge 4 -and $Bytes[0] -eq 0x7F -and $Bytes[1] -eq 0x45 -and $Bytes[2] -eq 0x4C -and $Bytes[3] -eq 0x46)
    Write-Host "  [$($Item.Abi)] $SoPath ($([math]::Round($Bytes.Length / 1MB, 2)) MB, ELF=$IsElf)"
    if (-not $IsElf) {
        throw "Invalid ELF header in $SoPath"
    }
}

$KtFiles = Get-ChildItem -Path $KotlinOutDir -Recurse -Filter "*.kt"
foreach ($Kt in $KtFiles) {
    Write-Host "  [Kotlin] $($Kt.FullName) ($($Kt.Length) bytes)"
}

if ($SyncToMobile) {
    if (-not (Test-Path $MobileRepo)) {
        throw "Mobile repo not found: $MobileRepo"
    }
    Write-Host "Syncing artifacts to $MobileRepo ..."
    foreach ($Item in $Targets) {
        $DestAbiDir = Join-Path $MobileRepo "app\src\main\jniLibs\$($Item.Abi)"
        New-Item -ItemType Directory -Path $DestAbiDir -Force | Out-Null
        Copy-Item -Path (Join-Path $JniLibsRoot "$($Item.Abi)\libmelocap_core.so") -Destination (Join-Path $DestAbiDir "libmelocap_core.so") -Force
    }
    $DestKtRoot = Join-Path $MobileRepo "app\src\main\java"
    Copy-Item -Path (Join-Path $KotlinOutDir "*") -Destination $DestKtRoot -Recurse -Force
    Write-Host "Sync complete."
}
