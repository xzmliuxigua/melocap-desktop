#Requires -Version 5.1
<#
.SYNOPSIS
    Builds the Windows desktop Sidecar executable (melocap-core.exe) using the portable E-drive Rust toolchain.
#>
[CmdletBinding()]
param()

$ErrorActionPreference = "Stop"

$RepoRoot = (Resolve-Path (Join-Path $PSScriptRoot "..")).Path
$ManifestPath = Join-Path $RepoRoot "rust\Cargo.toml"
$DistDir = Join-Path $RepoRoot "rust\dist\desktop"
$ToolchainRoot = "E:\AI\toolchain"
$Target = "x86_64-pc-windows-gnu"

$env:RUSTUP_HOME = "$ToolchainRoot\rustup"
$env:CARGO_HOME = "$ToolchainRoot\cargo"
$env:CARGO_TARGET_DIR = "$ToolchainRoot\_melocap_rust_target"
$env:PATH = "$env:CARGO_HOME\bin;$env:PATH"

$MingwBin = "$ToolchainRoot\mingw64\bin"
$CargoExe = Join-Path "$env:CARGO_HOME\bin" "cargo.exe"
if (-not (Test-Path $CargoExe)) {
    throw "cargo.exe not found at $CargoExe. Run scripts\setup-rust-toolchain.ps1 first."
}
if ((-not (Test-Path "$MingwBin\dlltool.exe")) -or (-not (Test-Path "$MingwBin\as.exe"))) {
    throw "WinLibs MinGW-w64 tools missing under $MingwBin. Run scripts\setup-rust-toolchain.ps1 first."
}

$env:PATH = "$MingwBin;$env:CARGO_HOME\bin;$env:PATH"

Write-Host "Building melocap-daemon ($Target, release) ..."
& $CargoExe build --manifest-path $ManifestPath -p melocap-daemon --release --target $Target
if ($LASTEXITCODE -ne 0) {
    throw "cargo build failed for melocap-daemon (exit code: $LASTEXITCODE)"
}

$BuiltExe = Join-Path $env:CARGO_TARGET_DIR "$Target\release\melocap-core.exe"
if (-not (Test-Path $BuiltExe)) {
    throw "Expected binary not found: $BuiltExe"
}

New-Item -ItemType Directory -Path $DistDir -Force | Out-Null
$OutExe = Join-Path $DistDir "melocap-core.exe"
Copy-Item -Path $BuiltExe -Destination $OutExe -Force

$Info = Get-Item $OutExe
$Hash = (Get-FileHash -Path $OutExe -Algorithm SHA256).Hash.ToLowerInvariant()
Write-Host ""
Write-Host "Desktop Sidecar built successfully:"
Write-Host "  Path   : $OutExe"
Write-Host "  Size   : $([math]::Round($Info.Length / 1MB, 2)) MB ($($Info.Length) bytes)"
Write-Host "  SHA256 : $Hash"
