# ============================================================================
# 拼团交易平台 v3.0 精简版 —— 一键构建 + 导出镜像
#
# 用法（在本机 PowerShell 里执行）：
#   powershell -ExecutionPolicy Bypass -File .\build-and-pack.ps1
#
# 做的事：
#   1) 把两个仓库切到 v3.0 代码（拼团 -> 拼团v3.0；小商城 -> origin/tag-v3.0）
#   2) 用 JDK 8 + IDEA 自带 Maven 编译两个工程
#   3) 构建两个 Docker 镜像
#   4) 用 docker save -o 导出 tar 到 .\dist\
#
# 前置条件：
#   - Docker Desktop 已启动
#   - 两个仓库没有未提交的改动（脚本会检查，有就停下，避免弄丢你的东西）
#   - 小商城要换成自己的支付宝沙箱密钥的话，先改
#     s-pay-mall-ddd-app/src/main/resources/application-dev.yml 再跑本脚本
# ============================================================================
[CmdletBinding()]
param(
    [string]$Jdk8   = 'D:\environments\java\jdk_1.8',
    [string]$MvnCmd = 'D:\IntelliJ IDEA 2026.2.1\plugins\maven-plugin\lib\maven3\bin\mvn.cmd',
    [string]$GbmRepo = 'D:\xfg\group-buy-market',
    [string]$PayRepo = 'D:\xfg\s-pay-mall-ddd-market',
    [switch]$AllowDirty
)

# 注意：不要设成 Stop —— Windows PowerShell 会把 Maven/Docker 写到 stderr 的
# 正常日志当成 NativeCommandError 抛出，导致构建中途被打断。
# 这里所有关键步骤都用 $LASTEXITCODE 显式判断。
$ErrorActionPreference = 'Continue'
$dist = Join-Path $PSScriptRoot 'dist'
$gbmTag = '拼团v3.0'
$payTag = 'origin/tag-v3.0'

function Step($msg) { Write-Host "`n=== $msg ===" -ForegroundColor Cyan }
function Fail($msg) { Write-Host "`n[失败] $msg" -ForegroundColor Red; exit 1 }

# ---------------------------------------------------------------- 环境自检
Step '0/5 环境自检'
if (-not (Test-Path $Jdk8))   { Fail "找不到 JDK 8: $Jdk8" }
if (-not (Test-Path $MvnCmd)) { Fail "找不到 Maven: $MvnCmd" }
$env:JAVA_HOME = $Jdk8
& $MvnCmd -v | Select-Object -First 2
docker version --format 'Docker {{.Server.Version}}'
if ($LASTEXITCODE -ne 0) { Fail 'Docker 没启动，先启动 Docker Desktop' }

# 只看已跟踪文件的改动；未跟踪文件（比如部署产物）不影响切标签
if (-not $AllowDirty) {
    foreach ($r in @($GbmRepo, $PayRepo)) {
        $dirty = git -C $r status --porcelain --untracked-files=no
        if ($dirty) { Fail "仓库有未提交改动，先处理再跑（或加 -AllowDirty）：`n$r`n$dirty" }
    }
}

New-Item -ItemType Directory -Force -Path $dist | Out-Null

# ---------------------------------------------------------------- 切代码
Step "1/5 切到 v3.0 代码"
# 远端是 git@gitcode.net，本机不一定配了对应密钥，所以 fetch 失败只警告不中断，
# 只要本地已有目标引用就继续（拼团用本地标签 拼团v3.0，小商城用 remote-tracking origin/tag-v3.0）
foreach ($item in @(@{ Repo = $GbmRepo; Ref = $gbmTag }, @{ Repo = $PayRepo; Ref = $payTag })) {
    git -C $item.Repo fetch --all --tags 2>$null
    if ($LASTEXITCODE -ne 0) {
        Write-Host "  [警告] $($item.Repo) fetch 失败（gitcode 需要密钥），改用本地已有引用" -ForegroundColor Yellow
    }
    git -C $item.Repo rev-parse --verify --quiet "$($item.Ref)^{commit}" 2>$null | Out-Null
    if ($LASTEXITCODE -ne 0) { Fail "找不到引用 $($item.Ref)（$($item.Repo)），请先手动 git fetch" }
    git -C $item.Repo checkout $item.Ref 2>$null
    if ($LASTEXITCODE -ne 0) { Fail "切换 $($item.Ref) 失败" }
}
Write-Host "拼团   : $(git -C $GbmRepo log --format='%h %s' -1)"
Write-Host "小商城 : $(git -C $PayRepo log --format='%h %s' -1)"

# ---------------------------------------------------------------- 编译
Step '2/5 编译拼团工程'
Push-Location $GbmRepo
& $MvnCmd clean install -DskipTests
if ($LASTEXITCODE -ne 0) { Pop-Location; Fail '拼团编译失败' }
Pop-Location

Step '3/5 编译小商城工程'
Push-Location $PayRepo
& $MvnCmd clean install -DskipTests
if ($LASTEXITCODE -ne 0) { Pop-Location; Fail '小商城编译失败' }
Pop-Location

# ---------------------------------------------------------------- 构建镜像
Step '4/5 构建镜像'
# 注意：不用仓库自带的 Dockerfile —— 它的 FROM 是 docker.io/openjdk:8-jre-slim，
# 而本机 Docker Desktop 配的网易加速 hub-mirror.c.163.com 已停服（502）。
# 这里改用同目录下只替换了 FROM 的 Dockerfile.market / Dockerfile.pay。
docker build --platform linux/amd64 -t fuzhengwei/group-buy-market-app:3.0 -f (Join-Path $PSScriptRoot 'Dockerfile.market') (Join-Path $GbmRepo 'group-buy-market-app')
if ($LASTEXITCODE -ne 0) { Fail '拼团镜像构建失败' }
docker build --platform linux/amd64 -t fuzhengwei/s-pay-mall-ddd-app:3.0 -f (Join-Path $PSScriptRoot 'Dockerfile.pay') (Join-Path $PayRepo 's-pay-mall-ddd-app')
if ($LASTEXITCODE -ne 0) { Fail '小商城镜像构建失败' }

# ---------------------------------------------------------------- 导出
Step '5/5 导出 tar 到 dist'
docker save -o (Join-Path $dist 'gbm30-market.tar') fuzhengwei/group-buy-market-app:3.0
if ($LASTEXITCODE -ne 0) { Fail '导出拼团镜像失败' }
docker save -o (Join-Path $dist 'gbm30-pay.tar')    fuzhengwei/s-pay-mall-ddd-app:3.0
if ($LASTEXITCODE -ne 0) { Fail '导出小商城镜像失败' }

Get-ChildItem $dist | Select-Object Name, @{n='大小MB'; e={[math]::Round($_.Length/1MB,1)}}
Write-Host "`n完成。上传命令见 部署说明.md 第四节。" -ForegroundColor Green
