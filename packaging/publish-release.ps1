#requires -Version 5.1
# 本文件必须保存为 UTF-8 with BOM，供 Windows PowerShell 5.1 正确读取中文。
[CmdletBinding()]
param(
    [string]$Version = "",
    [string]$Repo = "xzmliuxigua/melocap-desktop",
    [string]$NotesFile = "",
    [string]$JavaHome = "E:\AI\toolchain\jdk",
    [switch]$SkipTests,
    [switch]$SkipBuild,
    [switch]$DryRun,
    [switch]$AllowDirty
)

Set-StrictMode -Version Latest
$ErrorActionPreference = "Stop"

$ProjectRoot = Split-Path -Parent $PSScriptRoot
$DistDir = Join-Path $ProjectRoot "dist"
$BuildInstallerScript = Join-Path $PSScriptRoot "build-installer.ps1"

function Assert-FileExists {
    param([string]$Path, [string]$Label)
    if (-not (Test-Path -LiteralPath $Path -PathType Leaf)) {
        throw ("缺少{0}：{1}" -f $Label, $Path)
    }
}

function Get-AppVersionInfo {
    param([string]$Root)
    $AppVersionFile = Join-Path $Root "app\src\main\kotlin\com\liverec\desktop\core\AppVersion.kt"
    $GradleFile = Join-Path $Root "app\build.gradle.kts"
    Assert-FileExists -Path $AppVersionFile -Label "AppVersion.kt"
    Assert-FileExists -Path $GradleFile -Label "app/build.gradle.kts"

    $AppVersionContent = [System.IO.File]::ReadAllText($AppVersionFile, [System.Text.Encoding]::UTF8)
    $AppMatch = [regex]::Match($AppVersionContent, 'const\s+val\s+NAME\s*=\s*"([^"]+)"')
    if (-not $AppMatch.Success) {
        throw "无法从 AppVersion.kt 解析 const val NAME：$AppVersionFile"
    }

    $GradleContent = [System.IO.File]::ReadAllText($GradleFile, [System.Text.Encoding]::UTF8)
    $GradleMatch = [regex]::Match($GradleContent, '\bpackageVersion\s*=\s*"([^"]+)"')
    if (-not $GradleMatch.Success) {
        throw "无法从 app/build.gradle.kts 解析 packageVersion：$GradleFile"
    }

    return [pscustomobject]@{
        AppVersionName = $AppMatch.Groups[1].Value.Trim()
        GradleVersion  = $GradleMatch.Groups[1].Value.Trim()
    }
}

function Get-GitOutput {
    param([string[]]$Arguments)
    $Lines = @(& git -C $ProjectRoot @Arguments)
    if ($LASTEXITCODE -ne 0) {
        throw ("Git 命令执行失败（退出码：{0}）：git {1}" -f $LASTEXITCODE, ($Arguments -join " "))
    }
    return ($Lines -join "`n").Trim()
}

try {
    $VersionInfo = Get-AppVersionInfo -Root $ProjectRoot
    if ([string]::IsNullOrWhiteSpace($Version)) {
        $Version = $VersionInfo.AppVersionName
    }
    if ($Version -notmatch '\A[0-9]{1,5}\.[0-9]{1,5}(\.[0-9]{1,5})?\z') {
        throw "Version 必须是两段或三段数字版本号，每段不超过 65535，例如 2.0 或 2.0.1。"
    }
    foreach ($Part in $Version.Split('.')) {
        if ([int]$Part -gt 65535) {
            throw "Version 必须是两段或三段数字版本号，每段不超过 65535，例如 2.0 或 2.0.1。"
        }
    }
    if ($Version -ne $VersionInfo.AppVersionName -or $Version -ne $VersionInfo.GradleVersion) {
        throw ("版本号不一致！目标版本={0}，AppVersion.NAME={1}，app/build.gradle.kts packageVersion={2}。" -f $Version, $VersionInfo.AppVersionName, $VersionInfo.GradleVersion)
    }

    $Tag = "v$Version"
    $ReleaseTitle = "MeloCap $Tag (Windows x64)"
    $InstallerName = "MeloCap-Setup-$Version-x64.exe"
    $InstallerPath = Join-Path $DistDir $InstallerName
    $ChecksumPath = $InstallerPath + ".sha256"

    if (-not $AllowDirty) {
        $TrackedStatus = Get-GitOutput -Arguments @("status", "--porcelain", "--untracked-files=no")
        if (-not [string]::IsNullOrWhiteSpace($TrackedStatus)) {
            throw ("检测到未提交的已跟踪文件改动，请先提交或传入 -AllowDirty：`n{0}" -f $TrackedStatus)
        }
    }

    if (-not $SkipTests) {
        $PreviousJavaHome = $env:JAVA_HOME
        $PreviousToolOpts = $env:JAVA_TOOL_OPTIONS
        Push-Location -LiteralPath $ProjectRoot
        try {
            $env:JAVA_HOME = $JavaHome
            $env:JAVA_TOOL_OPTIONS = ""
            Write-Host "正在运行桌面端单元测试（:app:test）……"
            & .\gradlew.bat :app:test --console=plain
            if ($LASTEXITCODE -ne 0) {
                throw ("单元测试失败（退出码：{0}）。" -f $LASTEXITCODE)
            }
        }
        finally {
            $env:JAVA_HOME = $PreviousJavaHome
            $env:JAVA_TOOL_OPTIONS = $PreviousToolOpts
            Pop-Location
        }
    }

    if (-not $SkipBuild) {
        Assert-FileExists -Path $BuildInstallerScript -Label "打包脚本"
        Write-Host "正在调用 build-installer.ps1 构建 Windows 安装包……"
        & $BuildInstallerScript -Version $Version -JavaHome $JavaHome
        if ($LASTEXITCODE -ne 0) {
            throw ("安装包构建失败（退出码：{0}）。" -f $LASTEXITCODE)
        }
    }

    $HasInstaller = Test-Path -LiteralPath $InstallerPath -PathType Leaf
    $HasChecksum = Test-Path -LiteralPath $ChecksumPath -PathType Leaf
    if (-not $HasInstaller -or -not $HasChecksum) {
        if ($DryRun -and $SkipBuild) {
            Write-Warning ("预演模式：未找到现成安装包或校验文件，将使用占位符生成发布说明预览（{0}）。" -f $InstallerPath)
            $SizeLabel = "<待构建>"
            $ShaLabel = "<待计算>"
        }
        else {
            throw ("未找到待发布产物：{0} 或 {1}" -f $InstallerPath, $ChecksumPath)
        }
    }
    else {
        $SizeMb = (Get-Item -LiteralPath $InstallerPath).Length / 1MB
        $SizeLabel = ("{0:N2} MB" -f $SizeMb)
        $ShaLabel = (Get-FileHash -LiteralPath $InstallerPath -Algorithm SHA256).Hash.ToLowerInvariant()
    }

    [void][System.IO.Directory]::CreateDirectory($DistDir)
    $Utf8NoBom = New-Object System.Text.UTF8Encoding($false)
    if ([string]::IsNullOrWhiteSpace($NotesFile)) {
        $NotesFile = Join-Path $DistDir ("release-notes-{0}.md" -f $Tag)
        $PrevTag = ""
        $TagsRaw = @(& git -C $ProjectRoot tag --sort=-creatordate)
        if ($LASTEXITCODE -eq 0) {
            foreach ($CandidateTag in $TagsRaw) {
                $TrimmedTag = $CandidateTag.Trim()
                if (-not [string]::IsNullOrWhiteSpace($TrimmedTag) -and $TrimmedTag -ne $Tag) {
                    $PrevTag = $TrimmedTag
                    break
                }
            }
        }
        $LogArgs = if ($PrevTag) {
            @("log", "--pretty=format:- %s (%h)", "$PrevTag..HEAD", "-n", "30")
        }
        else {
            @("log", "--pretty=format:- %s (%h)", "-n", "20")
        }
        $CommitLines = @(& git -C $ProjectRoot @LogArgs)
        $ChangesBlock = if ($LASTEXITCODE -eq 0 -and $CommitLines.Count -gt 0) {
            ($CommitLines -join "`r`n")
        }
        else {
            "- （暂无提交记录摘要）"
        }
        $NotesContent = @"
## 西瓜录制 MeloCap $Tag（Windows x64）

### 下载与校验
- 安装包：``$InstallerName``（**$SizeLabel**）
- 内置 **Java 21 运行时** 与 **FFmpeg / ffprobe**，免装环境开箱即用，支持安装时自选目录。
- SHA-256：``$ShaLabel``

### 主要更新
$ChangesBlock
"@
        [System.IO.File]::WriteAllText($NotesFile, ($NotesContent.TrimEnd() + "`r`n"), $Utf8NoBom)
    }
    else {
        Assert-FileExists -Path $NotesFile -Label "发布说明文件"
    }

    if ($DryRun) {
        Write-Host "=== [DryRun] 发布预演信息 ==="
        Write-Host ("仓库：{0}" -f $Repo)
        Write-Host ("标签：{0}" -f $Tag)
        Write-Host ("标题：{0}" -f $ReleaseTitle)
        Write-Host ("安装包：{0}（{1}）" -f $InstallerPath, $SizeLabel)
        Write-Host ("校验文件：{0}" -f $ChecksumPath)
        Write-Host ("发布说明：{0}" -f $NotesFile)
        Write-Host ("预期命令：gh release create/upload {0} --repo {1} ""{2}"" ""{3}"" --notes-file ""{4}""" -f $Tag, $Repo, $InstallerPath, $ChecksumPath, $NotesFile)
        Write-Host "--- 发布说明预览 ---"
        Write-Host ([System.IO.File]::ReadAllText($NotesFile, [System.Text.Encoding]::UTF8))
        exit 0
    }

    Write-Host "正在检查 GitHub CLI 登录状态……"
    & gh auth status | Out-Null
    if ($LASTEXITCODE -ne 0) {
        throw "GitHub CLI 未登录，请先执行 gh auth login。"
    }

    $ReleaseExists = $false
    & gh release view $Tag --repo $Repo *> $null
    if ($LASTEXITCODE -eq 0) {
        $ReleaseExists = $true
    }

    if ($ReleaseExists) {
        Write-Host ("检测到 Release {0} 已存在，正在覆盖上传产物并更新说明……" -f $Tag)
        & gh release upload $Tag $InstallerPath $ChecksumPath --repo $Repo --clobber
        if ($LASTEXITCODE -ne 0) {
            throw ("上传发布产物失败（退出码：{0}）。" -f $LASTEXITCODE)
        }
        & gh release edit $Tag --repo $Repo --title $ReleaseTitle --notes-file $NotesFile
        if ($LASTEXITCODE -ne 0) {
            throw ("更新 Release 说明失败（退出码：{0}）。" -f $LASTEXITCODE)
        }
    }
    else {
        Write-Host ("正在创建 Release {0} 并上传产物……" -f $Tag)
        & gh release create $Tag $InstallerPath $ChecksumPath --repo $Repo --title $ReleaseTitle --notes-file $NotesFile
        if ($LASTEXITCODE -ne 0) {
            throw ("创建 Release 失败（退出码：{0}）。" -f $LASTEXITCODE)
        }
    }

    Write-Host "正在核对远端 Release 资产……"
    & gh release view $Tag --repo $Repo --json tagName,url,assets
    Write-Host ("发布完成：{0}" -f $Tag)
}
catch {
    [Console]::Error.WriteLine(("发布失败：{0}" -f $_.Exception.Message))
    exit 1
}
