# ============================================================================
# Tomcat 线程数 A/B/C 实验
#
# 变量：Tomcat max-connections / threads.max / accept-count
#   A 组：20 / 20 / 10   （课程给 1核2G 的配置，也是现状）
#   B 组：8192 / 100 / 100
#   C 组：8192 / 200 / 100
# 负载：JMeter 150 并发 × 60 秒，每组重复 3 轮
#
# 为什么选 150 并发：如果并发 ≤ threads.max，请求永远有线程可用，测不出线程数的差异；
# 150 > 100 且 < 200，正好能放大 B/C 两组的差别。
#
# 为什么不做资源采样：上一轮每 2 秒跑一次 `docker stats`，本身会干扰被测容器，
# 可能正是 54 秒尖刺的成因之一。这轮只记录压测前后的水位。
# ============================================================================
[CmdletBinding()]
param(
    [string]$Key      = 'D:\xfg\group-buy-market\deploy\v3.0-lite\.ssh\gbm_deploy',
    [string]$Jmeter   = 'D:\Software\jmeter\apache-jmeter-5.6.3\bin\jmeter.bat',
    [string]$Plan     = 'D:\xfg\group-buy-market\deploy\v3.0-lite\perf\gbm-loadtest.jmx',
    [string]$PerfDir  = 'D:\xfg\group-buy-market\deploy\v3.0-lite\perf',
    [string]$SshHost  = 'ubuntu@123.207.243.175',
    [int]$Concurrency = 150,
    [int]$Duration    = 60,
    [int]$Repeats     = 3
)

$ErrorActionPreference = 'Continue'
$env:JAVA_HOME = 'D:\environments\java\jdk_1.8'
$sshOpts = @('-i', $Key, '-o', 'BatchMode=yes', '-o', 'ConnectTimeout=15')

$groups = @(
    [pscustomobject]@{ Name = 'A-现状20';        MC = '20';   TH = '20';  AC = '10'  },
    [pscustomobject]@{ Name = 'B-100线程';       MC = '8192'; TH = '100'; AC = '100' },
    [pscustomobject]@{ Name = 'C-200线程';       MC = '8192'; TH = '200'; AC = '100' }
)

function Write-Step($msg) { Write-Host "`n=== $msg ===" -ForegroundColor Cyan }

# 把 override 写到服务器，重建容器，并读回 actuator 确认生效
function Set-TomcatConfig($g) {
    $yaml = @"
services:
  group-buy-market-01:
    environment:
      - SERVER_TOMCAT_MAX_CONNECTIONS=$($g.MC)
      - SERVER_TOMCAT_THREADS_MAX=$($g.TH)
      - SERVER_TOMCAT_ACCEPT_COUNT=$($g.AC)
"@
    $tmp = Join-Path $env:TEMP 'tomcat-override.yml'
    [System.IO.File]::WriteAllText($tmp, $yaml, (New-Object System.Text.UTF8Encoding($false)))
    & scp @sshOpts $tmp "${SshHost}:/data/gbm-v3.0/tomcat-test.override.yml" 2>&1 | Out-Null

    $remote = @'
cd /data/gbm-v3.0
docker compose -f docker-compose-app-only.yml -f tomcat-test.override.yml up -d --force-recreate group-buy-market-01 >/dev/null 2>&1
sleep 26
cfg=$(curl -s http://127.0.0.1:18091/actuator/metrics/tomcat.threads.config.max 2>/dev/null | python3 -c "import sys,json;print(int(json.load(sys.stdin)['measurements'][0]['value']))" 2>/dev/null)
cur=$(curl -s http://127.0.0.1:18091/actuator/metrics/tomcat.threads.current 2>/dev/null | python3 -c "import sys,json;print(int(json.load(sys.stdin)['measurements'][0]['value']))" 2>/dev/null)
echo "actuator_threads_max=${cfg:-ERR}  current=${cur:-ERR}"
'@
    $b64 = [Convert]::ToBase64String([Text.Encoding]::UTF8.GetBytes($remote))
    $out = & ssh @sshOpts $SshHost "echo $b64 | base64 -d | bash" 2>&1
    return ($out -join ' ').Trim()
}

# 跑一轮 JMeter，返回 jtl 路径
function Invoke-Load($tag) {
    $jtl = Join-Path $PerfDir "exp-$tag.jtl"
    Remove-Item $jtl -Force -ErrorAction SilentlyContinue
    & $Jmeter -n -t $Plan -l $jtl "-JTHREADS=$Concurrency" "-JDURATION=$Duration" 2>&1 |
        Select-String -Pattern 'summary =' | Select-Object -Last 1 | Out-Null
    return $jtl
}

# 从 jtl 算指标
function Get-Metrics($jtl) {
    if (-not (Test-Path $jtl)) { return $null }
    $rows = Import-Csv $jtl
    if (-not $rows) { return $null }
    $el = @($rows | ForEach-Object { [int]$_.elapsed } | Sort-Object)
    $n = $el.Count
    function P($q) { $idx = [Math]::Min([int]($n * $q / 100), $n - 1); return $el[$idx] }
    [pscustomobject]@{
        Count = $n
        Qps   = [math]::Round($n / $Duration, 1)
        Avg   = [int](($el | Measure-Object -Average).Average)
        P50   = (P 50); P90 = (P 90); P95 = (P 95); P99 = (P 99)
        Max   = $el[$n - 1]
        Err   = @($rows | Where-Object { $_.success -ne 'true' }).Count
    }
}

# ------------------------------------------------------------------ 主流程
$all = @()
foreach ($g in $groups) {
    Write-Step "[$($g.Name)] 应用配置：max-connections=$($g.MC) threads.max=$($g.TH) accept-count=$($g.AC)"
    $verify = Set-TomcatConfig $g
    Write-Host "  重建后 actuator: $verify"

    for ($i = 1; $i -le $Repeats; $i++) {
        Write-Host "  第 $i/$Repeats 轮：$Concurrency 并发 x $Duration 秒 ..." -NoNewline
        $jtl = Invoke-Load "$($g.Name)-r$i"
        $m = Get-Metrics $jtl
        if ($m) {
            Write-Host (" QPS={0}  p95={1}ms  p99={2}ms  max={3}ms  err={4}" -f $m.Qps, $m.P95, $m.P99, $m.Max, $m.Err)
            # 注意：PowerShell 不支持 PSObject + PSObject，必须一次性构造完整对象
            $all += [pscustomobject]@{
                Group = $g.Name; Run = $i; MC = $g.MC; TH = $g.TH; AC = $g.AC; Verify = $verify
                N = $m.Count; Qps = $m.Qps; Avg = $m.Avg
                P50 = $m.P50; P90 = $m.P90; P95 = $m.P95; P99 = $m.P99; Max = $m.Max; Err = $m.Err
            }
        } else { Write-Host " 失败" }
        Start-Sleep -Seconds 5
    }
}

# ------------------------------------------------------------------ 汇总
Write-Step '汇总'
$all | Format-Table Group, Run, Qps, Avg, P50, P90, P95, P99, Max, Err -AutoSize | Out-String -Width 200 | Write-Host

Write-Step '每组 3 轮的中位数（抗单次异常）'
$summary = $all | Group-Object Group | ForEach-Object {
    $r = $_.Group
    function Med($prop) {
        $vals = @($r | ForEach-Object { $_.$prop } | Sort-Object)
        $n = $vals.Count
        if ($n % 2 -eq 1) { return $vals[[int](($n - 1) / 2)] }
        return [int](($vals[$n / 2 - 1] + $vals[$n / 2]) / 2)
    }
    [pscustomobject]@{
        Group = $_.Name
        QPS中位 = Med 'Qps'
        p95中位 = Med 'P95'
        p99中位 = Med 'P99'
        max最大 = ($r | Measure-Object Max -Maximum).Maximum
        错误合计 = ($r | Measure-Object Err -Sum).Sum
    }
}
$summary | Format-Table -AutoSize | Out-String -Width 200 | Write-Host

$csv = Join-Path $PerfDir 'tomcat-experiment.csv'
$all | Export-Csv -Path $csv -NoTypeInformation -Encoding UTF8
$md = Join-Path $PerfDir 'tomcat-experiment-summary.txt'
($summary | Format-Table -AutoSize | Out-String -Width 200) | Set-Content $md -Encoding UTF8
Write-Host "`n明细: $csv"
Write-Host "汇总: $md"
