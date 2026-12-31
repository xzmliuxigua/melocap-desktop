#requires -Version 5.1
# 本文件必须保存为 UTF-8 with BOM，供 Windows PowerShell 5.1 正确读取中文。
[CmdletBinding()]
param(
    [string]$Version = "",
    [string]$JavaHome = "E:\AI\toolchain\jdk",
    [string]$InnoCompiler = "E:\AI\toolchain\inno-setup\ISCC.exe",
    [string]$FfmpegSourceDir = "",
    [string]$LibMpvSourceDir = "",
    [string]$SherpaOnnxSourceDir = "",
    [switch]$SkipGradleBuild,
    [switch]$SkipVersionCheck,
    [string]$WorkDir = "E:\AI\toolchain\_melocap_build"
)

Set-StrictMode -Version Latest
$ErrorActionPreference = "Stop"

$ProjectRoot = Split-Path -Parent $PSScriptRoot
$DistDir = Join-Path $ProjectRoot "dist"
$InstallerScript = Join-Path $PSScriptRoot "MeloCap.iss"
$IconPath = Join-Path $PSScriptRoot "melocap.ico"
$LicensePath = Join-Path $PSScriptRoot "FFmpeg-LICENSE.txt"

function Assert-RequiredFile {
    param([string]$Path, [string]$Label)
    if (-not (Test-Path -LiteralPath $Path -PathType Leaf)) {
        throw ("缺少{0}：{1}" -f $Label, $Path)
    }
}

function Test-PathWithinDirectory {
    param([string]$Path, [string]$Directory)
    $Prefix = $Directory.TrimEnd('\') + '\'
    return ($Path.TrimEnd('\') + '\').StartsWith($Prefix, [System.StringComparison]::OrdinalIgnoreCase)
}

function Assert-PlainDirectoryPath {
    param([string]$Path, [string]$Label)
    for ($Current = $Path; $Current; $Current = [System.IO.Path]::GetDirectoryName($Current)) {
        try {
            $Item = Get-Item -LiteralPath $Current -Force -ErrorAction Stop
        }
        catch [System.Management.Automation.ItemNotFoundException] {
            # 尚未创建的目录是允许的，但仍需检查其上级目录。
            continue
        }
        if (-not $Item.PSIsContainer -or ($Item.Attributes -band [System.IO.FileAttributes]::ReparsePoint)) {
            throw ("{0}必须使用普通目录，不能使用文件、目录联接或符号链接：{1}" -f $Label, $Current)
        }
    }
}

function Get-GitValue {
    param([string[]]$Arguments)
    $Lines = @(& $GitExe -C $ProjectRoot @Arguments)
    if ($LASTEXITCODE -ne 0) {
        throw ("读取 Git 信息失败（退出码：{0}，命令：git {1}）。" -f $LASTEXITCODE, ($Arguments -join " "))
    }
    return ($Lines -join "`n").Trim()
}

function Get-AppVersionInfo {
    param([string]$Root)
    $AppVersionFile = Join-Path $Root "app\src\main\kotlin\com\liverec\desktop\core\AppVersion.kt"
    $GradleFile = Join-Path $Root "app\build.gradle.kts"
    Assert-RequiredFile -Path $AppVersionFile -Label "AppVersion.kt"
    Assert-RequiredFile -Path $GradleFile -Label "app/build.gradle.kts"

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

function Remove-WorkDirectorySafe {
    param([string]$Path)
    if (-not (Test-Path -LiteralPath $Path -PathType Container)) {
        return
    }
    $RootInfo = New-Object System.IO.DirectoryInfo($Path)
    if ($RootInfo.Attributes -band [System.IO.FileAttributes]::ReparsePoint) {
        throw "待清理目录本身不能是符号链接或目录联接：$Path"
    }

    $ClearMask = [System.IO.FileAttributes]::ReadOnly -bor [System.IO.FileAttributes]::Hidden -bor [System.IO.FileAttributes]::System
    $Stack = New-Object 'System.Collections.Generic.Stack[System.IO.DirectoryInfo]'
    $Stack.Push($RootInfo)
    while ($Stack.Count -gt 0) {
        $DirInfo = $Stack.Pop()
        if ($DirInfo.Attributes -band [System.IO.FileAttributes]::ReparsePoint) {
            throw "待清理目录内发现符号链接或目录联接，已中止删除：$($DirInfo.FullName)"
        }
        $NewDirAttrs = $DirInfo.Attributes -band (-bnot $ClearMask)
        if ($NewDirAttrs -ne $DirInfo.Attributes) {
            $DirInfo.Attributes = $NewDirAttrs
        }
        foreach ($FileInfo in $DirInfo.EnumerateFiles()) {
            if ($FileInfo.Attributes -band [System.IO.FileAttributes]::ReparsePoint) {
                throw "待清理目录内发现文件符号链接，已中止删除：$($FileInfo.FullName)"
            }
            if ($FileInfo.Attributes -band $ClearMask) {
                [System.IO.File]::SetAttributes($FileInfo.FullName, [System.IO.FileAttributes]::Normal)
            }
        }
        foreach ($SubDir in $DirInfo.EnumerateDirectories()) {
            if ($SubDir.Attributes -band [System.IO.FileAttributes]::ReparsePoint) {
                throw "待清理目录内发现符号链接或目录联接，已中止删除：$($SubDir.FullName)"
            }
            $Stack.Push($SubDir)
        }
    }
    [System.IO.Directory]::Delete($Path, $true)
}

try {
    $VersionInfo = Get-AppVersionInfo -Root $ProjectRoot
    if ([string]::IsNullOrWhiteSpace($Version)) {
        $Version = $VersionInfo.AppVersionName
    }
    # Inno Setup 的四段数字版本中，每段都必须在 0..65535 范围内。
    $VersionError = "Version 必须是两段或三段数字版本号，每段不超过 65535，例如 2.0 或 2.0.0。"
    if ($Version -notmatch '\A[0-9]{1,5}\.[0-9]{1,5}(\.[0-9]{1,5})?\z') {
        throw $VersionError
    }
    foreach ($Part in $Version.Split('.')) {
        if ([int]$Part -gt 65535) {
            throw $VersionError
        }
    }
    $VersionParts = $Version.Split('.')
    $WinVersion = if ($VersionParts.Count -eq 2) { "$Version.0.0" } else { "$Version.0" }
    if (-not $SkipVersionCheck) {
        if ($Version -ne $VersionInfo.AppVersionName -or $Version -ne $VersionInfo.GradleVersion) {
            throw ("版本号不一致！目标版本={0}，AppVersion.NAME={1}，app/build.gradle.kts packageVersion={2}。请先统一版本号，或传入 -SkipVersionCheck。" -f $Version, $VersionInfo.AppVersionName, $VersionInfo.GradleVersion)
        }
    }
    $InstallerName = "MeloCap-Setup-$Version-x64.exe"
    $InstallerPath = Join-Path $DistDir $InstallerName
    $JarName = "MeloCap-windows-x64-$Version.jar"
    $UberJarPath = Join-Path $ProjectRoot "app\build\compose\jars\$JarName"

    if ([string]::IsNullOrWhiteSpace($WorkDir) -or $WorkDir -match '[^\x20-\x7E]') {
        throw "WorkDir 必须是非空的纯 ASCII 路径，不得包含中文、全角字符或控制字符：$WorkDir"
    }
    $WorkDir = [System.IO.Path]::GetFullPath($ExecutionContext.SessionState.Path.GetUnresolvedProviderPathFromPSPath($WorkDir)).TrimEnd('\')
    if ($WorkDir -match '[^\x20-\x7E]') {
        throw "WorkDir 解析后不是纯 ASCII 路径，请指定独立的英文工作目录：$WorkDir"
    }
    if ($WorkDir -notmatch '\A[A-Za-z]:\\' -or (Test-PathWithinDirectory -Path $ProjectRoot -Directory $WorkDir)) {
        throw "WorkDir 必须是独立的本地工作目录，不能是盘符根目录或包含项目根目录：$WorkDir"
    }

    $InputDir = Join-Path $WorkDir "input"
    $RuntimeDir = Join-Path $WorkDir "runtime"
    $AppImageRoot = Join-Path $WorkDir "app-image"
    $AppImageDir = Join-Path $AppImageRoot "MeloCap"
    $StageDir = Join-Path $WorkDir "stage\MeloCap"
    $InnoDir = Join-Path $WorkDir "inno"
    $OutDir = Join-Path $WorkDir "out"
    $WorkSubdirs = @($InputDir, $RuntimeDir, $AppImageRoot, $StageDir, $InnoDir, $OutDir)
    $InputJar = Join-Path $InputDir $JarName
    $WorkIcon = Join-Path $InnoDir "melocap.ico"
    $WorkInstallerScript = Join-Path $InnoDir "MeloCap.iss"
    $WorkInstallerPath = Join-Path $OutDir $InstallerName

    Assert-RequiredFile -Path (Join-Path $JavaHome "bin\java.exe") -Label "Java 运行程序"
    Assert-RequiredFile -Path (Join-Path $JavaHome "bin\jlink.exe") -Label "jlink 工具"
    Assert-RequiredFile -Path (Join-Path $JavaHome "bin\jpackage.exe") -Label "jpackage 工具"
    Assert-RequiredFile -Path $InnoCompiler -Label "Inno Setup 编译器"
    Assert-RequiredFile -Path $IconPath -Label "安装程序图标"
    Assert-RequiredFile -Path $LicensePath -Label "FFmpeg 许可证"
    Assert-RequiredFile -Path $InstallerScript -Label "Inno Setup 脚本"
    $JavaHome = (Resolve-Path -LiteralPath $JavaHome).ProviderPath
    $InnoCompiler = (Resolve-Path -LiteralPath $InnoCompiler).ProviderPath

    if ([string]::IsNullOrWhiteSpace($FfmpegSourceDir)) {
        $Candidates = @(
            (Join-Path $ProjectRoot "packaging\ffmpeg"),
            (Join-Path $ProjectRoot "LiveRecDesktop-1.0.0-windows-x64-20261120-fonts-exe-portable"),
            "C:\ffmpeg\ffmpeg-8.1.2-essentials_build\bin",
            "C:\ffmpeg\bin"
        )
        foreach ($Candidate in $Candidates) {
            $HasFfmpeg = Test-Path -LiteralPath (Join-Path $Candidate "ffmpeg.exe") -PathType Leaf
            $HasFfprobe = Test-Path -LiteralPath (Join-Path $Candidate "ffprobe.exe") -PathType Leaf
            if ($HasFfmpeg -and $HasFfprobe) {
                $FfmpegSourceDir = $Candidate
                break
            }
        }
        if ([string]::IsNullOrWhiteSpace($FfmpegSourceDir)) {
            throw ("找不到同时包含 ffmpeg.exe 和 ffprobe.exe 的目录。已依次检查：{0}。请使用 -FfmpegSourceDir 指定完整目录。" -f ($Candidates -join "；"))
        }
    }
    elseif (-not [System.IO.Path]::IsPathRooted($FfmpegSourceDir)) {
        $FfmpegSourceDir = Join-Path $ProjectRoot $FfmpegSourceDir
    }

    $FfmpegSourceDir = [System.IO.Path]::GetFullPath((Resolve-Path -LiteralPath $FfmpegSourceDir).ProviderPath)
    if (Test-PathWithinDirectory -Path $FfmpegSourceDir -Directory $WorkDir) {
        throw "FFmpeg 来源目录不能等于 WorkDir 或位于其下，请使用 -FfmpegSourceDir 指定独立的来源目录：$FfmpegSourceDir"
    }
    # 不允许通过目录联接或符号链接间接引用即将清理的文件。
    Assert-PlainDirectoryPath -Path $FfmpegSourceDir -Label "FFmpeg 来源目录"
    foreach ($Name in @("ffmpeg.exe", "ffprobe.exe")) {
        $SourceFile = Join-Path $FfmpegSourceDir $Name
        Assert-RequiredFile -Path $SourceFile -Label $Name
        if ((Get-Item -LiteralPath $SourceFile -Force).Attributes -band [System.IO.FileAttributes]::ReparsePoint) {
            throw "FFmpeg 来源必须使用实际文件，不能使用符号链接：$SourceFile"
        }
    }

    # 可选捆绑 libmpv-2.dll（监控室进程内流畅播放核心，自动探测未找到时回退 FFmpeg；显式传入时缺失直接报错）
    $ExplicitLibMpv = -not [string]::IsNullOrWhiteSpace($LibMpvSourceDir)
    $LibMpvDllPath = ""
    $LibMpvLicensePath = ""
    if (-not $ExplicitLibMpv) {
        $MpvCandidates = @(
            (Join-Path $ProjectRoot "packaging\libmpv"),
            "E:\AI\toolchain\libmpv"
        )
        foreach ($Candidate in $MpvCandidates) {
            $DllCandidate = Join-Path $Candidate "libmpv-2.dll"
            if (Test-Path -LiteralPath $DllCandidate -PathType Leaf) {
                $LibMpvSourceDir = $Candidate
                break
            }
        }
    }
    elseif (-not [System.IO.Path]::IsPathRooted($LibMpvSourceDir)) {
        $LibMpvSourceDir = Join-Path $ProjectRoot $LibMpvSourceDir
    }
    if (-not [string]::IsNullOrWhiteSpace($LibMpvSourceDir)) {
        $LibMpvSourceDir = [System.IO.Path]::GetFullPath((Resolve-Path -LiteralPath $LibMpvSourceDir).ProviderPath)
        if (Test-PathWithinDirectory -Path $LibMpvSourceDir -Directory $WorkDir) {
            throw "libmpv 来源目录不能等于 WorkDir 或位于其下，请使用 -LibMpvSourceDir 指定独立的来源目录：$LibMpvSourceDir"
        }
        Assert-PlainDirectoryPath -Path $LibMpvSourceDir -Label "libmpv 来源目录"
        $DllCandidate = Join-Path $LibMpvSourceDir "libmpv-2.dll"
        if (-not (Test-Path -LiteralPath $DllCandidate -PathType Leaf)) {
            if ($ExplicitLibMpv) {
                throw "指定的 -LibMpvSourceDir 中缺少 libmpv-2.dll：$DllCandidate"
            }
        }
        else {
            if ((Get-Item -LiteralPath $DllCandidate -Force).Attributes -band [System.IO.FileAttributes]::ReparsePoint) {
                throw "libmpv-2.dll 必须使用实际文件，不能使用符号链接：$DllCandidate"
            }
            $LibMpvDllPath = $DllCandidate
            foreach ($LicName in @("libmpv-LICENSE.txt", "LICENSE.LGPL", "extracted\LICENSE.LGPL")) {
                $LicCandidate = Join-Path $LibMpvSourceDir $LicName
                if (Test-Path -LiteralPath $LicCandidate -PathType Leaf) {
                    if ((Get-Item -LiteralPath $LicCandidate -Force).Attributes -band [System.IO.FileAttributes]::ReparsePoint) {
                        throw "libmpv 许可证必须使用实际文件，不能使用符号链接：$LicCandidate"
                    }
                    $LibMpvLicensePath = $LicCandidate
                    break
                }
            }
        }
    }

    # 可选捆绑 sherpa-onnx-offline.exe 及配套 DLL（离线语音字幕运行引擎，严格不预装模型权重）
    $ExplicitSherpa = -not [string]::IsNullOrWhiteSpace($SherpaOnnxSourceDir)
    $SherpaExePath = ""
    $SherpaResolvedDir = ""
    if (-not $ExplicitSherpa) {
        $SherpaCandidates = @(
            (Join-Path $ProjectRoot "packaging\sherpa-onnx"),
            "E:\AI\toolchain\sherpa-onnx"
        )
        foreach ($Candidate in $SherpaCandidates) {
            if (Test-Path -LiteralPath $Candidate -PathType Container) {
                $ExeHit = Get-ChildItem -LiteralPath $Candidate -Recurse -Depth 3 -Filter "sherpa-onnx-offline.exe" -File -ErrorAction SilentlyContinue | Select-Object -First 1
                if ($null -ne $ExeHit) {
                    $SherpaOnnxSourceDir = $Candidate
                    break
                }
            }
        }
    }
    elseif (-not [System.IO.Path]::IsPathRooted($SherpaOnnxSourceDir)) {
        $SherpaOnnxSourceDir = Join-Path $ProjectRoot $SherpaOnnxSourceDir
    }
    if (-not [string]::IsNullOrWhiteSpace($SherpaOnnxSourceDir)) {
        $SherpaOnnxSourceDir = [System.IO.Path]::GetFullPath((Resolve-Path -LiteralPath $SherpaOnnxSourceDir).ProviderPath)
        if (Test-PathWithinDirectory -Path $SherpaOnnxSourceDir -Directory $WorkDir) {
            throw "sherpa-onnx 来源目录不能等于 WorkDir 或位于其下，请使用 -SherpaOnnxSourceDir 指定独立目录：$SherpaOnnxSourceDir"
        }
        Assert-PlainDirectoryPath -Path $SherpaOnnxSourceDir -Label "sherpa-onnx 来源目录"
        $ExeHit = Get-ChildItem -LiteralPath $SherpaOnnxSourceDir -Recurse -Depth 3 -Filter "sherpa-onnx-offline.exe" -File -ErrorAction SilentlyContinue | Select-Object -First 1
        if ($null -eq $ExeHit) {
            if ($ExplicitSherpa) {
                throw "指定的 -SherpaOnnxSourceDir 中缺少 sherpa-onnx-offline.exe：$SherpaOnnxSourceDir"
            }
        }
        else {
            if ($ExeHit.Attributes -band [System.IO.FileAttributes]::ReparsePoint) {
                throw "sherpa-onnx-offline.exe 必须使用实际文件，不能使用符号链接：$($ExeHit.FullName)"
            }
            $SherpaExePath = $ExeHit.FullName
            $SherpaResolvedDir = $ExeHit.DirectoryName
            Assert-PlainDirectoryPath -Path $SherpaResolvedDir -Label "sherpa-onnx 运行目录"
        }
    }

    foreach ($Dir in $WorkSubdirs) {
        Assert-PlainDirectoryPath -Path $Dir -Label "打包工作目录"
        if ((Test-PathWithinDirectory -Path $JavaHome -Directory $Dir) -or
            (Test-PathWithinDirectory -Path $InnoCompiler -Directory $Dir)) {
            throw "待清理的打包目录不能包含 JDK 或 Inno Setup 编译器：$Dir"
        }
    }

    if (-not $SkipGradleBuild) {
        Assert-RequiredFile -Path (Join-Path $ProjectRoot "gradlew.bat") -Label "Gradle 启动脚本"
        $PreviousJavaHome = $env:JAVA_HOME
        $PreviousJavaToolOptions = $env:JAVA_TOOL_OPTIONS
        Push-Location -LiteralPath $ProjectRoot
        try {
            $env:JAVA_HOME = $JavaHome
            $env:JAVA_TOOL_OPTIONS = ""
            Write-Host "正在构建 MeloCap UberJar……"
            & .\gradlew.bat :app:packageUberJarForCurrentOS :daemon-headless:daemonFatJar :daemon-headless:buildDaemonRuntime --console=plain
            if ($LASTEXITCODE -ne 0) {
                throw ("Gradle 构建失败（退出码：{0}）。" -f $LASTEXITCODE)
            }
        }
        finally {
            $env:JAVA_HOME = $PreviousJavaHome
            $env:JAVA_TOOL_OPTIONS = $PreviousJavaToolOptions
            Pop-Location
        }
    }

    Assert-RequiredFile -Path $UberJarPath -Label "UberJar（请先构建，或取消 -SkipGradleBuild）"
    $GitExe = (Get-Command git -CommandType Application -ErrorAction Stop).Source
    $GitBranch = Get-GitValue -Arguments @("rev-parse", "--abbrev-ref", "HEAD")
    $GitHead = Get-GitValue -Arguments @("rev-parse", "HEAD")
    $GitStatus = Get-GitValue -Arguments @("status", "--porcelain")

    # 仅清理列出的子目录；先移除只读/隐藏/系统属性并拒绝任何重解析点。
    Write-Host ("正在重建打包工作目录：{0}" -f $WorkDir)
    foreach ($Dir in $WorkSubdirs) {
        if (Test-Path -LiteralPath $Dir -PathType Container) {
            Remove-WorkDirectorySafe -Path $Dir
        }
        # jlink 要求 --output 不存在，由它自行创建 runtime。
        if ($Dir -ne $RuntimeDir) {
            [void][System.IO.Directory]::CreateDirectory($Dir)
        }
    }
    Copy-Item -LiteralPath $UberJarPath -Destination $InputJar -Force
    Copy-Item -LiteralPath $IconPath -Destination $WorkIcon -Force
    Copy-Item -LiteralPath $InstallerScript -Destination $WorkInstallerScript -Force

    $RuntimeModules = @(
        "java.base", "java.desktop", "java.instrument", "java.logging", "java.management",
        "java.naming", "java.net.http", "java.sql", "java.xml", "jdk.charsets", "jdk.crypto.ec",
        "jdk.crypto.mscapi", "jdk.localedata", "jdk.unsupported", "jdk.zipfs"
    )
    $JlinkArgs = @(
        "--add-modules", ($RuntimeModules -join ',')
        "--strip-debug", "--no-header-files", "--no-man-pages", "--strip-native-commands"
        "--output", $RuntimeDir
    )
    $JpackageArgs = @(
        "--type", "app-image", "--name", "MeloCap", "--app-version", $Version
        "--vendor", "MeloCap", "--description", "MeloCap Desktop"
        "--input", $InputDir, "--main-jar", $JarName, "--main-class", "com.liverec.desktop.MainKt"
        "--runtime-image", $RuntimeDir, "--icon", $WorkIcon
        "--java-options", "-Dfile.encoding=UTF-8"
        "--java-options", "-XX:+IgnoreUnrecognizedVMOptions"
        "--java-options", "-XX:+UseZGC"
        "--java-options", "-XX:+ZGenerational"
        "--java-options", "-Xms64m"
        "--java-options", "-Xmx768m"
        "--java-options", "-XX:SoftMaxHeapSize=256m"
        "--java-options", "-XX:ZUncommitDelay=15"
        "--java-options", "-XX:MaxDirectMemorySize=1024m"
        "--java-options", "-Dcompose.application.configure.swing.globals=true"
        "--dest", $AppImageRoot
    )

    # 直接传参；原生打包工具的工作目录和文件参数均使用 ASCII 路径。
    $PreviousToolOptsPack = $env:JAVA_TOOL_OPTIONS
    Push-Location -LiteralPath $WorkDir
    try {
        $env:JAVA_TOOL_OPTIONS = ""
        Write-Host "正在生成 Java 运行时……"
        & "$JavaHome\bin\jlink.exe" @JlinkArgs
        if ($LASTEXITCODE -ne 0) {
            throw ("jlink 生成运行时失败（退出码：{0}）。" -f $LASTEXITCODE)
        }

        Write-Host "正在生成 MeloCap 应用镜像……"
        & "$JavaHome\bin\jpackage.exe" @JpackageArgs
        if ($LASTEXITCODE -ne 0) {
            throw ("jpackage 生成应用镜像失败（退出码：{0}）。" -f $LASTEXITCODE)
        }
        Assert-RequiredFile -Path (Join-Path $AppImageDir "MeloCap.exe") -Label "应用镜像启动程序"

        Write-Host ("正在准备安装文件：{0}" -f $StageDir)
        foreach ($Item in (Get-ChildItem -LiteralPath $AppImageDir -Force)) {
            Copy-Item -LiteralPath $Item.FullName -Destination $StageDir -Recurse -Force
        }
        Copy-Item -LiteralPath (Join-Path $FfmpegSourceDir "ffmpeg.exe") -Destination $StageDir -Force
        Copy-Item -LiteralPath (Join-Path $FfmpegSourceDir "ffprobe.exe") -Destination $StageDir -Force
        Copy-Item -LiteralPath $LicensePath -Destination (Join-Path $StageDir "FFmpeg-LICENSE.txt") -Force
        $LibMpvSha256 = $null
        if (-not [string]::IsNullOrWhiteSpace($LibMpvDllPath)) {
            $StageMpvDll = Join-Path $StageDir "libmpv-2.dll"
            Copy-Item -LiteralPath $LibMpvDllPath -Destination $StageMpvDll -Force
            $LibMpvSha256 = (Get-FileHash -LiteralPath $StageMpvDll -Algorithm SHA256).Hash.ToLowerInvariant()
            if (-not [string]::IsNullOrWhiteSpace($LibMpvLicensePath)) {
                Copy-Item -LiteralPath $LibMpvLicensePath -Destination (Join-Path $StageDir "libmpv-LICENSE.txt") -Force
            }
        }
        $SherpaOnnxSha256 = $null
        if (-not [string]::IsNullOrWhiteSpace($SherpaExePath) -and -not [string]::IsNullOrWhiteSpace($SherpaResolvedDir)) {
            $StageSherpaDir = Join-Path $StageDir "bin\sherpa-onnx"
            [void][System.IO.Directory]::CreateDirectory($StageSherpaDir)
            Copy-Item -LiteralPath $SherpaExePath -Destination $StageSherpaDir -Force
            Get-ChildItem -LiteralPath $SherpaResolvedDir -Filter "*.dll" -File -ErrorAction SilentlyContinue | ForEach-Object {
                if (-not ($_.Attributes -band [System.IO.FileAttributes]::ReparsePoint)) {
                    Copy-Item -LiteralPath $_.FullName -Destination $StageSherpaDir -Force
                }
            }
            $LicCopied = $false
            foreach ($LicName in @("LICENSE", "LICENSE.txt", "sherpa-onnx-LICENSE.txt")) {
                if ($LicCopied) { break }
                foreach ($LicBase in @($SherpaResolvedDir, $SherpaOnnxSourceDir)) {
                    $LicCandidate = Join-Path $LicBase $LicName
                    if (Test-Path -LiteralPath $LicCandidate -PathType Leaf) {
                        if ((Get-Item -LiteralPath $LicCandidate -Force).Attributes -band [System.IO.FileAttributes]::ReparsePoint) {
                            throw "sherpa-onnx 许可证必须使用实际文件，不能使用符号链接：$LicCandidate"
                        }
                        Copy-Item -LiteralPath $LicCandidate -Destination (Join-Path $StageSherpaDir "sherpa-onnx-LICENSE.txt") -Force
                        $LicCopied = $true
                        break
                    }
                }
            }
            $SherpaOnnxSha256 = (Get-FileHash -LiteralPath (Join-Path $StageSherpaDir "sherpa-onnx-offline.exe") -Algorithm SHA256).Hash.ToLowerInvariant()
        }
        $DaemonJarSrc = Join-Path $ProjectRoot "daemon-headless\build\dist\melocap-daemon.jar"
        $DaemonRtSrc = Join-Path $ProjectRoot "daemon-headless\build\daemon-runtime"
        if ((Test-Path -LiteralPath $DaemonJarSrc -PathType Leaf) -and (Test-Path -LiteralPath $DaemonRtSrc -PathType Container)) {
            $StageDaemonDir = Join-Path $StageDir "daemon"
            [void][System.IO.Directory]::CreateDirectory($StageDaemonDir)
            Copy-Item -LiteralPath $DaemonJarSrc -Destination (Join-Path $StageDaemonDir "melocap-daemon.jar") -Force
            Copy-Item -LiteralPath $DaemonRtSrc -Destination (Join-Path $StageDaemonDir "runtime") -Recurse -Force
        }
        $StageJar = Join-Path $StageDir "app\$JarName"
        Assert-RequiredFile -Path $StageJar -Label "待打包的 UberJar"

        $BuildInfo = [ordered]@{
            product = "MeloCap"
            version = $Version
            built_at = [DateTimeOffset]::UtcNow.ToString("o")
            git_branch = $GitBranch
            git_head = $GitHead
            dirty = -not [string]::IsNullOrWhiteSpace($GitStatus)
            exe_sha256 = (Get-FileHash -LiteralPath (Join-Path $StageDir "MeloCap.exe") -Algorithm SHA256).Hash.ToLowerInvariant()
            jar_sha256 = (Get-FileHash -LiteralPath $StageJar -Algorithm SHA256).Hash.ToLowerInvariant()
            ffmpeg_sha256 = (Get-FileHash -LiteralPath (Join-Path $StageDir "ffmpeg.exe") -Algorithm SHA256).Hash.ToLowerInvariant()
            ffprobe_sha256 = (Get-FileHash -LiteralPath (Join-Path $StageDir "ffprobe.exe") -Algorithm SHA256).Hash.ToLowerInvariant()
            libmpv_sha256 = $LibMpvSha256
            sherpa_onnx_sha256 = $SherpaOnnxSha256
            runtime_modules = $RuntimeModules
        }
        $Utf8WithoutBom = New-Object System.Text.UTF8Encoding($false)
        $BuildInfoJson = ($BuildInfo | ConvertTo-Json -Depth 3) + "`r`n"
        [System.IO.File]::WriteAllText((Join-Path $StageDir "build-info.json"), $BuildInfoJson, $Utf8WithoutBom)

        Write-Host "正在生成中文单文件安装包……"
        & $InnoCompiler "/DAppVersion=$Version" "/DWinVersion=$WinVersion" "/DStageDir=$StageDir" "/DOutDir=$OutDir" $WorkInstallerScript
        if ($LASTEXITCODE -ne 0) {
            throw ("Inno Setup 编译失败（退出码：{0}）。" -f $LASTEXITCODE)
        }
        Assert-RequiredFile -Path $WorkInstallerPath -Label "安装包输出文件"
    }
    finally {
        $env:JAVA_TOOL_OPTIONS = $PreviousToolOptsPack
        Pop-Location
    }

    [void][System.IO.Directory]::CreateDirectory($DistDir)
    Copy-Item -LiteralPath $WorkInstallerPath -Destination $InstallerPath -Force
    $InstallerHash = (Get-FileHash -LiteralPath $InstallerPath -Algorithm SHA256).Hash.ToLowerInvariant()
    $ChecksumPath = $InstallerPath + ".sha256"
    $ChecksumText = "{0}  {1}`r`n" -f $InstallerHash, $InstallerName
    [System.IO.File]::WriteAllText($ChecksumPath, $ChecksumText, [System.Text.Encoding]::ASCII)
    $InstallerSize = (Get-Item -LiteralPath $InstallerPath).Length / 1MB

    Write-Host "安装包打包完成。"
    Write-Host ("完整路径：{0}" -f $InstallerPath)
    Write-Host ("体积：{0:N2} MB" -f $InstallerSize)
    Write-Host ("SHA-256：{0}" -f $InstallerHash)
    Write-Host ("校验文件：{0}" -f $ChecksumPath)
}
catch {
    [Console]::Error.WriteLine(("安装包打包失败：{0}" -f $_.Exception.Message))
    exit 1
}
