# ============================================================================
#  拼团 v3.0 —— 部署状态一键检查
#
#  用途：确认服务器上的部署是否正常（容器、接口、数据库对象、配置）
#  用法：
#      powershell -ExecutionPolicy Bypass -File .\check-deploy.ps1
#      powershell -ExecutionPolicy Bypass -File .\check-deploy.ps1 -Server "ubuntu@1.2.3.4"
#
#  退出码：0 = 全部通过；1 = 有失败项
# ============================================================================
[CmdletBinding()]
param(
    [string]$Key,
    [string]$Server = 'ubuntu@123.207.243.175',
    [string]$AppPort = '18091',
    [string]$SiteHost = '123.207.243.175'
)

# 注意：$PSScriptRoot 在 param 默认值里可能为空（PowerShell 5.1 的坑），放到脚本体里解析
if (-not $PSScriptRoot) {
    $PSScriptRoot = Split-Path -Parent $MyInvocation.MyCommand.Definition
}
if (-not $Key) {
    $Key = Join-Path $PSScriptRoot '.ssh\gbm_deploy'
}

$ErrorActionPreference = 'Continue'
$script:fail = 0
$script:pass = 0

function Section($t) { Write-Host "`n=== $t ===" -ForegroundColor Cyan }
function Ok($m)   { Write-Host "  [OK]   $m" -ForegroundColor Green; $script:pass++ }
function Bad($m)  { Write-Host "  [FAIL] $m" -ForegroundColor Red;   $script:fail++ }
function Info($m) { Write-Host "  ·      $m" }

# ---------------------------------------------------------------- 0. 本地准备
Section '0. 本地检查'
if (Test-Path $Key) { Ok "SSH 私钥存在: $Key" } else { Bad "SSH 私钥不存在: $Key"; exit 1 }

$sshOpts = @('-i', $Key, '-o', 'BatchMode=yes', '-o', 'ConnectTimeout=15')
$probe = & ssh @sshOpts $Server 'echo SSH_OK' 2>&1
if ($probe -match 'SSH_OK') { Ok "SSH 连接成功: $Server" } else { Bad "SSH 连接失败: $($probe -join ' ')"; exit 1 }

# ---------------------------------------------------------------- 远端检查
# 所有检查在服务器上执行，返回 KEY=VALUE 行，由本地解析判断
$remote = @'
MP=$(docker inspect mysql --format '{{range .Config.Env}}{{println .}}{{end}}' 2>/dev/null | grep '^MYSQL_ROOT_PASSWORD=' | cut -d= -f2-)
q(){ docker exec mysql mysql -uroot -p"$MP" -N -B -e "$1" 2>/dev/null; }
A=http://127.0.0.1:18091

echo "CONTAINER_STATUS=$(docker inspect gbm-group-buy-market --format '{{.State.Status}}' 2>/dev/null)"
echo "CONTAINER_RESTARTS=$(docker inspect gbm-group-buy-market --format '{{.RestartCount}}' 2>/dev/null)"
echo "CONTAINER_OOM=$(docker inspect gbm-group-buy-market --format '{{.State.OOMKilled}}' 2>/dev/null)"
echo "CONTAINER_IMAGE=$(docker inspect gbm-group-buy-market --format '{{.Config.Image}}' 2>/dev/null)"
echo "CONTAINER_STARTED=$(docker inspect gbm-group-buy-market --format '{{.State.StartedAt}}' 2>/dev/null)"
echo "SIDECAR_PAY=$(docker inspect gbm-s-pay-mall --format '{{.State.Status}}' 2>/dev/null)"

# 接口检查
echo "API_COUPON_QUERY=$(curl -s "$A/api/v1/gbm/coupon/query?couponNo=__NOPE__" | head -c 40)"
echo "API_COUPON_REDEEM=$(curl -s -X POST -H 'Content-Type: application/json' -d '{}' $A/api/v1/gbm/coupon/redeem | head -c 40)"
echo "API_NOTIFY_POOL=$(curl -s $A/api/v1/gbm/notify/pool | head -c 200)"
echo "API_TRIAL=$(curl -s -X POST -H 'Content-Type: application/json' -d '{"userId":"chk","source":"s01","channel":"c01","goodsId":"9890002"}' $A/api/v1/gbm/index/query_group_buy_market_config | head -c 30)"
echo "API_STATS=$(curl -s "$A/api/v1/gbm/coupon/stats" | head -c 30)"
echo "SITE_HOME=$(curl -s -o /dev/null -w '%{http_code}' -H 'Host: 123.207.243.175' http://127.0.0.1/)"

# 配置检查
echo "LOG_LEVEL=$(curl -s $A/actuator/loggers/cn.bugstack)"
echo "TOMCAT_THREADS=$(curl -s $A/actuator/metrics/tomcat.threads.config.max | python3 -c "import sys,json;print(int(json.load(sys.stdin)['measurements'][0]['value']))" 2>/dev/null)"
echo "POOL_CORE=$(curl -s $A/api/v1/gbm/notify/pool | python3 -c "import sys,json;print(json.load(sys.stdin)['data']['corePoolSize'])" 2>/dev/null)"

# 数据库检查
echo "TABLE_COUPON=$(q "select count(*) from information_schema.tables where table_schema='group_buy_market' and table_name='user_coupon'")"
echo "TABLE_REDEEM_LOG=$(q "select count(*) from information_schema.tables where table_schema='group_buy_market' and table_name='coupon_redeem_log'")"
echo "IDX_COUNT=$(q "select count(distinct concat(table_name,index_name)) from information_schema.statistics where table_schema='group_buy_market' and index_name in ('idx_user_outtrade','idx_activity_status','idx_team_id','idx_status_time','idx_status_update')")"
echo "SLOW_LOG=$(q "select variable_value from performance_schema.global_variables where variable_name='slow_query_log'")"
echo "FLUSH_LOG=$(q "select variable_value from performance_schema.global_variables where variable_name='innodb_flush_log_at_trx_commit'")"
echo "SYNC_BINLOG=$(q "select variable_value from performance_schema.global_variables where variable_name='sync_binlog'")"
echo "DATA_ORDER=$(q "select count(*) from group_buy_market.group_buy_order")"
echo "DATA_COUPON=$(q "select count(*) from group_buy_market.user_coupon")"

# 资源
echo "MEM_AVAIL=$(free -m | awk 'NR==2{print $7}')"
echo "LOAD=$(cut -d' ' -f1 /proc/loadavg)"
echo "ES_STATUS=$(docker inspect elasticsearch --format '{{.State.Status}}' 2>/dev/null || echo missing)"
echo "WALISSH=$(systemctl is-active walissh 2>/dev/null)"
'@

$b64 = [Convert]::ToBase64String([Text.Encoding]::UTF8.GetBytes($remote))
$raw = & ssh @sshOpts $Server "echo $b64 | base64 -d | bash" 2>&1
$kv = @{}
foreach ($line in $raw) {
    if ($line -match '^([A-Z_]+)=(.*)$') { $kv[$matches[1]] = $matches[2].Trim() }
}

function Get-Kv($k) { if ($kv.ContainsKey($k)) { $kv[$k] } else { '' } }

# ---------------------------------------------------------------- 逐项判定
Section '1. 容器'
if ((Get-Kv 'CONTAINER_STATUS') -eq 'running') { Ok "拼团容器 running" } else { Bad "拼团容器状态=$(Get-Kv 'CONTAINER_STATUS')" }
if ((Get-Kv 'CONTAINER_RESTARTS') -eq '0') { Ok "重启次数 0" } else { Bad "重启次数=$(Get-Kv 'CONTAINER_RESTARTS')（异常）" }
if ((Get-Kv 'CONTAINER_OOM') -eq 'false') { Ok "未发生 OOM" } else { Bad "发生过 OOM Kill" }
Info "镜像=$(Get-Kv 'CONTAINER_IMAGE')"
Info "启动于=$(Get-Kv 'CONTAINER_STARTED')"
if ((Get-Kv 'SIDECAR_PAY') -eq 'running') { Ok "小商城容器 running" } else { Bad "小商城容器=$(Get-Kv 'SIDECAR_PAY')" }

Section '2. 接口'
if ((Get-Kv 'API_COUPON_QUERY') -match 'E0202') { Ok "券查询（查不存在的券返回 E0202，符合预期）" } else { Bad "券查询异常: $(Get-Kv 'API_COUPON_QUERY')" }
if ((Get-Kv 'API_COUPON_REDEEM') -match '0002') { Ok "核销（缺参返回 0002 非法参数，符合预期）" } else { Bad "核销接口异常: $(Get-Kv 'API_COUPON_REDEEM')" }
if ((Get-Kv 'API_NOTIFY_POOL') -match 'corePoolSize') { Ok "线程池快照接口正常" } else { Bad "线程池接口异常: $(Get-Kv 'API_NOTIFY_POOL')" }
if ((Get-Kv 'API_TRIAL') -match '0000') { Ok "营销试算（老接口）正常" } else { Bad "试算接口异常: $(Get-Kv 'API_TRIAL')" }
if ((Get-Kv 'API_STATS') -match '0000') { Ok "门店核销统计接口正常" } else { Bad "统计接口异常: $(Get-Kv 'API_STATS')" }
if ((Get-Kv 'SITE_HOME') -eq '200') { Ok "nginx 首页 HTTP 200（http://$SiteHost）" } else { Bad "首页 HTTP $(Get-Kv 'SITE_HOME')" }

Section '3. 运行时配置'
if ((Get-Kv 'LOG_LEVEL') -match 'WARN') { Ok "日志级别 WARN（压测优化项）" } else { Info "日志级别: $(Get-Kv 'LOG_LEVEL')" }
if ((Get-Kv 'TOMCAT_THREADS') -eq '100') { Ok "Tomcat 线程数 100（优化项）" } else { Bad "Tomcat 线程数=$(Get-Kv 'TOMCAT_THREADS')，期望 100" }
Info "通知线程池 core=$(Get-Kv 'POOL_CORE')"

Section '4. 数据库'
if ((Get-Kv 'TABLE_COUPON') -eq '1') { Ok "user_coupon 表存在" } else { Bad "user_coupon 表缺失" }
if ((Get-Kv 'TABLE_REDEEM_LOG') -eq '1') { Ok "coupon_redeem_log 表存在" } else { Bad "coupon_redeem_log 表缺失" }
if ((Get-Kv 'IDX_COUNT') -eq '5') { Ok "5 个新增索引齐全" } else { Bad "新增索引数量=$(Get-Kv 'IDX_COUNT')，期望 5" }
if ((Get-Kv 'SLOW_LOG') -eq 'ON') { Ok "慢查询日志已开启" } else { Bad "慢查询日志未开启" }
if ((Get-Kv 'FLUSH_LOG') -eq '2') { Ok "innodb_flush_log_at_trx_commit=2（压测优化项）" } else { Info "flush_log=$(Get-Kv 'FLUSH_LOG')" }
if ((Get-Kv 'SYNC_BINLOG') -eq '0') { Ok "sync_binlog=0（压测优化项）" } else { Info "sync_binlog=$(Get-Kv 'SYNC_BINLOG')" }
Info "当前业务数据: 团=$(Get-Kv 'DATA_ORDER') 券=$(Get-Kv 'DATA_COUPON')"

Section '5. 资源与其它服务'
Info "可用内存 $(Get-Kv 'MEM_AVAIL') MB，负载 $(Get-Kv 'LOAD')"
Info "Elasticsearch 状态=$(Get-Kv 'ES_STATUS')（已按计划保持停止）"
Info "WaLiSSH 状态=$(Get-Kv 'WALISSH')（已停，如需恢复：sudo systemctl start walissh）"

# ---------------------------------------------------------------- 汇总
Write-Host "`n============================================" -ForegroundColor Cyan
Write-Host ("  通过 {0} 项，失败 {1} 项" -f $script:pass, $script:fail) -ForegroundColor $(if ($script:fail -eq 0) { 'Green' } else { 'Red' })
Write-Host "============================================" -ForegroundColor Cyan
if ($script:fail -eq 0) {
    Write-Host "`n部署状态正常。浏览器验证：http://$SiteHost" -ForegroundColor Green
    exit 0
} else {
    Write-Host "`n存在失败项，请查看上面的 [FAIL]。" -ForegroundColor Red
    exit 1
}
