#requires -Version 5.1
# 实测轻后台进程（jlink 极简 JRE + melocap-daemon.jar）在 3 路高清 FLV（~5 Mbps/路）+ 3 路高频弹幕并发下的 RSS 内存与断线挂机稳定性
param(
    [int]$LoadSeconds = 30,
    [int]$TargetBpsPerStream = 5000000
)

Set-StrictMode -Version Latest
$ErrorActionPreference = "Stop"

$ProjectRoot = Split-Path -Parent $PSScriptRoot
$DaemonJar = Join-Path $ProjectRoot "daemon-headless\build\dist\melocap-daemon.jar"
$DaemonJava = Join-Path $ProjectRoot "daemon-headless\build\daemon-runtime\bin\java.exe"

if (-not (Test-Path $DaemonJar) -or -not (Test-Path $DaemonJava)) {
    throw "请先运行 .\gradlew.bat :daemon-headless:daemonFatJar :daemon-headless:buildDaemonRuntime"
}

Add-Type -Language CSharp -TypeDefinition @'
using System;
using System.IO;
using System.Net;
using System.Net.Sockets;
using System.Text;
using System.Threading;
using System.Threading.Tasks;

public sealed class SyntheticFlvServer : IDisposable {
    private readonly TcpListener _listener;
    private readonly CancellationTokenSource _cts = new CancellationTokenSource();
    private readonly int _targetBytesPerSec;
    public int Port { get; private set; }
    public long TotalBytesSent;

    public SyntheticFlvServer(int targetBytesPerSec) {
        _targetBytesPerSec = targetBytesPerSec;
        _listener = new TcpListener(IPAddress.Loopback, 0);
        _listener.Start(16);
        Port = ((IPEndPoint)_listener.LocalEndpoint).Port;
        Task.Run(() => AcceptLoop());
    }

    private async Task AcceptLoop() {
        while (!_cts.IsCancellationRequested) {
            TcpClient client;
            try { client = await _listener.AcceptTcpClientAsync(); }
            catch { break; }
            var unused = Task.Run(() => ServeClient(client));
        }
    }

    private static void WriteFlvTag(Stream s, byte type, int ts, byte[] payload) {
        int len = payload.Length;
        byte[] header = new byte[11];
        header[0] = type;
        header[1] = (byte)((len >> 16) & 0xFF);
        header[2] = (byte)((len >> 8) & 0xFF);
        header[3] = (byte)(len & 0xFF);
        header[4] = (byte)((ts >> 16) & 0xFF);
        header[5] = (byte)((ts >> 8) & 0xFF);
        header[6] = (byte)(ts & 0xFF);
        header[7] = (byte)((ts >> 24) & 0xFF);
        s.Write(header, 0, 11);
        s.Write(payload, 0, len);
        int prev = 11 + len;
        byte[] trailer = {
            (byte)((prev >> 24) & 0xFF),
            (byte)((prev >> 16) & 0xFF),
            (byte)((prev >> 8) & 0xFF),
            (byte)(prev & 0xFF),
        };
        s.Write(trailer, 0, 4);
    }

    private void ServeClient(TcpClient client) {
        try {
            using (client) {
                client.NoDelay = true;
                var stream = client.GetStream();
                // Drain HTTP request header quickly
                var reader = new StreamReader(stream, Encoding.ASCII, false, 1024, true);
                string line;
                while (!string.IsNullOrEmpty(line = reader.ReadLine())) { }

                byte[] http = Encoding.ASCII.GetBytes("HTTP/1.1 200 OK\r\nContent-Type: video/x-flv\r\nConnection: close\r\n\r\n");
                stream.Write(http, 0, http.Length);
                byte[] flvHeader = { (byte)'F', (byte)'L', (byte)'V', 0x01, 0x05, 0x00, 0x00, 0x00, 0x09, 0x00, 0x00, 0x00, 0x00 };
                stream.Write(flvHeader, 0, flvHeader.Length);

                // AVC + AAC sequence headers
                WriteFlvTag(stream, 9, 0, new byte[] { 0x17, 0x00, 0x00, 0x00, 0x00, 0x01, 0x64, 0x00, 0x1F });
                WriteFlvTag(stream, 8, 0, new byte[] { 0xAF, 0x00, 0x12, 0x10 });

                int fps = 30;
                int payloadSize = Math.Max(4096, (_targetBytesPerSec / fps) - 128);
                byte[] keyPayload = new byte[payloadSize];
                keyPayload[0] = 0x17; keyPayload[1] = 0x01;
                byte[] interPayload = new byte[payloadSize];
                interPayload[0] = 0x27; interPayload[1] = 0x01;
                byte[] audioPayload = new byte[128];
                audioPayload[0] = 0xAF; audioPayload[1] = 0x01;

                var sw = System.Diagnostics.Stopwatch.StartNew();
                int frame = 0;
                while (!_cts.IsCancellationRequested) {
                    int ts = (int)(frame * 1000L / fps);
                    byte[] v = (frame % 60 == 0) ? keyPayload : interPayload;
                    WriteFlvTag(stream, 9, ts, v);
                    WriteFlvTag(stream, 8, ts, audioPayload);
                    Interlocked.Add(ref TotalBytesSent, v.Length + audioPayload.Length + 30);
                    frame++;
                    if (frame % 3 == 0) stream.Flush();
                    long targetMs = frame * 1000L / fps;
                    long waitMs = targetMs - sw.ElapsedMilliseconds;
                    if (waitMs > 1) Thread.Sleep((int)waitMs);
                }
            }
        } catch { }
    }

    public void Dispose() {
        _cts.Cancel();
        try { _listener.Stop(); } catch { }
    }
}
'@

function Run-Profile {
    param(
        [string]$Name,
        [string[]]$JvmFlags,
        [int]$DurationSec
    )

    $tmp = Join-Path ([System.IO.Path]::GetTempPath()) ("melocap_bench_" + [guid]::NewGuid().ToString("N"))
    $recRoot = Join-Path $tmp "recordings"
    [void][System.IO.Directory]::CreateDirectory($recRoot)
    $stateFile = Join-Path $tmp "daemon.json"
    $logFile = Join-Path $tmp "daemon.log"
    $token = -join ((1..64) | ForEach-Object { '{0:x}' -f (Get-Random -Max 16) })

    $server = New-Object SyntheticFlvServer($TargetBpsPerStream)
    $env:MELOCAP_DAEMON_TOKEN = $token
    $argList = $JvmFlags + @(
        "-jar", $DaemonJar,
        "--state-file", $stateFile,
        "--log-file", $logFile,
        "--recording-root", $recRoot
    )
    $proc = Start-Process -FilePath $DaemonJava -ArgumentList $argList -PassThru -WindowStyle Hidden
    $danmakuJobs = @()

    try {
        $deadline = (Get-Date).AddSeconds(10)
        while (-not (Test-Path $stateFile) -and (Get-Date) -lt $deadline) { Start-Sleep -Milliseconds 50 }
        if (-not (Test-Path $stateFile)) { throw "[$Name] daemon.json 未生成" }
        $st = Get-Content $stateFile -Raw | ConvertFrom-Json
        $base = "http://$($st.host):$($st.port)"
        $headers = @{ "X-MeloCap-Token" = $token }

        Start-Sleep -Seconds 2
        $proc.Refresh()
        $idleRssMB = [math]::Round($proc.WorkingSet64 / 1MB, 2)
        $idlePrivMB = [math]::Round($proc.PrivateMemorySize64 / 1MB, 2)

        # 启动 3 路高清 FLV 录制 + 3 路并发弹幕 JSONL 追加写入（模拟高密弹幕+复读+SC+礼物）
        $sessionDirs = @()
        $sessionIds = @()
        for ($i = 1; $i -le 3; $i++) {
            $sDir = Join-Path $recRoot ("bilibili_bench$i\session_1")
            [void][System.IO.Directory]::CreateDirectory($sDir)
            $sessionDirs += $sDir
            $sid = "bench-s$i"
            $sessionIds += $sid
            $body = @{
                sessionId = $sid
                relayKey = "bilibili:bench$i"
                platform = "bilibili"
                roomId = "bench$i"
                displayName = "压测房间$i"
                sessionDir = $sDir
                recordingRoot = $recRoot
                segmentMinutes = 0
                enableDanmakuClient = $false
                filterDuplicateDanmaku = $true
                initialStream = @{
                    url = "http://127.0.0.1:$($server.Port)/room$i.flv"
                    format = "FLV"
                }
            } | ConvertTo-Json -Depth 5
            $resp = Invoke-RestMethod -Method Post -Uri "$base/v1/sessions/start" -Headers $headers -ContentType "application/json" -Body $body
            $null = $resp

            $danmakuJobs += Start-Job -ScriptBlock {
                param($dir, $sec, $idx)
                $path = Join-Path $dir "danmaku.jsonl"
                $enc = New-Object System.Text.UTF8Encoding($false)
                $sw = [System.Diagnostics.Stopwatch]::StartNew()
                $seq = 0
                while ($sw.Elapsed.TotalSeconds -lt $sec) {
                    $lines = New-Object System.Text.StringBuilder
                    for ($k = 0; $k -lt 5; $k++) {
                        $t = [int64]$sw.ElapsedMilliseconds
                        $seq++
                        $txt = if ($seq % 4 -eq 0) { "666666" } else { "弹幕测试_$idx_$seq" }
                        [void]$lines.AppendLine("{""t"":$t,""k"":""chat"",""u"":""观众$seq"",""i"":$seq,""x"":""$txt""}")
                    }
                    if ($seq % 50 -eq 0) {
                        $t = [int64]$sw.ElapsedMilliseconds
                        [void]$lines.AppendLine("{""t"":$t,""k"":""sc"",""u"":""大佬$idx"",""i"":999,""p"":50,""h"":60000,""x"":""压测SC_$idx""}")
                    }
                    [System.IO.File]::AppendAllText($path, $lines.ToString(), $enc)
                    Start-Sleep -Milliseconds 100
                }
            } -ArgumentList $sDir, $DurationSec, $i
        }

        # 模拟 detach（挂机模式）并采样 RSS
        Invoke-RestMethod -Method Post -Uri "$base/v1/detach-all" -Headers $headers | Out-Null
        $rssSamples = @()
        $privSamples = @()
        $heapSamples = @()
        for ($s = 0; $s -lt $DurationSec; $s += 2) {
            Start-Sleep -Seconds 2
            $proc.Refresh()
            $h = Invoke-RestMethod -Uri "$base/health" -Headers $headers
            $rssSamples += [math]::Round($proc.WorkingSet64 / 1MB, 2)
            $privSamples += [math]::Round($proc.PrivateMemorySize64 / 1MB, 2)
            $heapSamples += [math]::Round($h.heapUsedBytes / 1MB, 2)
        }
        $avgRss = [math]::Round(($rssSamples | Measure-Object -Average).Average, 2)
        $peakRss = [math]::Round(($rssSamples | Measure-Object -Maximum).Maximum, 2)
        $peakPriv = [math]::Round(($privSamples | Measure-Object -Maximum).Maximum, 2)
        $avgHeap = [math]::Round(($heapSamples | Measure-Object -Average).Average, 2)

        # 校验 3 路会话均仍在运行（detach 不断线），然后停录并验产物
        $activeRaw = (Invoke-WebRequest -Uri "$base/v1/sessions" -Headers $headers -UseBasicParsing).Content
        $activeList = @($activeRaw | ConvertFrom-Json)
        if ($activeList.Count -eq 1 -and $activeList[0] -is [System.Array]) { $activeList = $activeList[0] }
        if ($activeList.Count -ne 3) {
            Write-Host "=== ACTIVE SESSIONS RAW ==="
            Write-Host $activeRaw
            Write-Host "=== DAEMON LOG TAIL ==="
            if (Test-Path $logFile) { Get-Content $logFile -Tail 40 }
            throw "[$Name] 预期 3 路仍在运行，实际=$($activeList.Count)"
        }
        $danmakuJobs | Wait-Job -Timeout 10 | Out-Null
        $danmakuJobs | Remove-Job -Force -ErrorAction SilentlyContinue

        foreach ($sid in $sessionIds) {
            Invoke-RestMethod -Method Post -Uri "$base/v1/sessions/$sid/stop" -Headers $headers | Out-Null
        }
        $stopDeadline = (Get-Date).AddSeconds(12)
        while ((Get-Date) -lt $stopDeadline) {
            $remRaw = (Invoke-WebRequest -Uri "$base/v1/sessions" -Headers $headers -UseBasicParsing).Content
            $rem = @($remRaw | ConvertFrom-Json)
            if ($rem.Count -eq 1 -and $rem[0] -is [System.Array]) { $rem = $rem[0] }
            if ($rem.Count -eq 0) { break }
            Start-Sleep -Milliseconds 150
        }

        $totalFlvMB = 0.0
        $assOk = 0
        $metaOk = 0
        foreach ($sDir in $sessionDirs) {
            $flvFiles = @(Get-ChildItem $sDir -Filter "*.flv" -File)
            foreach ($f in $flvFiles) { $totalFlvMB += $f.Length / 1MB }
            $meta = Get-Content (Join-Path $sDir "session.json") -Raw | ConvertFrom-Json
            if ($meta.segments.Count -ge 1 -and $null -ne $meta.segments[0].name -and $meta.videoDurationMillis -gt 0) { $metaOk++ }
            if (Test-Path (Join-Path $sDir "danmaku.ass")) { $assOk++ }
        }

        Invoke-RestMethod -Method Post -Uri "$base/v1/shutdown" -Headers $headers | Out-Null
        $proc.WaitForExit(8000) | Out-Null

        return [pscustomobject]@{
            Profile       = $Name
            IdleRssMB     = $idleRssMB
            IdlePrivMB    = $idlePrivMB
            LoadAvgRssMB  = $avgRss
            LoadPeakRssMB = $peakRss
            LoadPeakPrivMB = $peakPriv
            AvgHeapMB     = $avgHeap
            RecordedFlvMB = [math]::Round($totalFlvMB, 2)
            SentMB        = [math]::Round($server.TotalBytesSent / 1MB, 2)
            MetaOk        = "$metaOk/3"
            AssOk         = "$assOk/3"
        }
    } finally {
        Remove-Item Env:MELOCAP_DAEMON_TOKEN -ErrorAction SilentlyContinue
        $danmakuJobs | Remove-Job -Force -ErrorAction SilentlyContinue
        $server.Dispose()
        if (-not $proc.HasExited) { Stop-Process -Id $proc.Id -Force -ErrorAction SilentlyContinue }
        Remove-Item $tmp -Recurse -Force -ErrorAction SilentlyContinue
    }
}

$results = @()
$results += Run-Profile -Name "SerialGC-16m-128m" -DurationSec $LoadSeconds -JvmFlags @(
    "-Dfile.encoding=UTF-8", "-Djava.awt.headless=true", "-XX:+UseSerialGC",
    "-Xms16m", "-Xmx128m", "-XX:MaxMetaspaceSize=64m", "-XX:MaxDirectMemorySize=32m", "-XX:ReservedCodeCacheSize=32m"
)
$results += Run-Profile -Name "G1GC-16m-128m" -DurationSec ([math]::Min($LoadSeconds, 20)) -JvmFlags @(
    "-Dfile.encoding=UTF-8", "-Djava.awt.headless=true", "-XX:+UseG1GC",
    "-Xms16m", "-Xmx128m", "-XX:MaxMetaspaceSize=64m", "-XX:MaxDirectMemorySize=32m", "-XX:ReservedCodeCacheSize=32m"
)
$results += Run-Profile -Name "SerialGC-Tiered1-C1" -DurationSec ([math]::Min($LoadSeconds, 20)) -JvmFlags @(
    "-Dfile.encoding=UTF-8", "-Djava.awt.headless=true", "-XX:+UseSerialGC",
    "-XX:+TieredCompilation", "-XX:TieredStopAtLevel=1",
    "-Xms16m", "-Xmx128m", "-XX:MaxMetaspaceSize=64m", "-XX:MaxDirectMemorySize=32m", "-XX:ReservedCodeCacheSize=32m"
)

$results | ForEach-Object {
    Write-Host ("{0} | idle={1}MB (priv {2}MB) | loadAvg={3}MB peak={4}MB (privPeak {5}MB) | heapAvg={6}MB | flv={7}MB/{8}MB | meta={9} ass={10}" -f `
        $_.Profile, $_.IdleRssMB, $_.IdlePrivMB, $_.LoadAvgRssMB, $_.LoadPeakRssMB, $_.LoadPeakPrivMB, $_.AvgHeapMB, $_.RecordedFlvMB, $_.SentMB, $_.MetaOk, $_.AssOk)
}
