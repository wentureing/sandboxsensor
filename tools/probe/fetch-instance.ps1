# 从设备打包提取一个 guest 实例的证据文件
#
# ⚡ 关键：用 `adb exec-out`（无 pty）而不是 `adb shell`
#   实测同一条 tar|base64 命令：
#     adb shell   （pty，逐行流控）→ 5279 ms
#     adb exec-out（无 pty）      →  92 ms      ← 快 57 倍，内容逐字节一致
#   之前"提取卡死"就是 pty 流控（41KB 输出被逐行缓冲）。
#
# 为什么打包（而不是逐文件 adb cat）：
#   逐文件：每个文件一次 adb 往返（~150ms），实例 26 个文件 ⇒ 3.9s，且随文件数线性增长
#   打包  ：一次调用（exec-out 下 ~92ms），**文件再多也不变**
#
# 为什么 tar | base64（而不是裸 tar）：
#   受限模式下 PowerShell 的文本通道会破坏二进制（实测拿到 Object[] 行数组）；
#   base64 是纯 ASCII，可以安全重定向到文件。
#
# 为什么用 .ps1 而不是 .mjs：
#   受限模式下 Node 的 child_process 默认 stdio:'pipe' 会被拒（EPERM），拿不到 adb 输出。
#
# 压缩必开：实测 441KB → 30KB（14.6:1，都是日志文本），压缩后可直接入库（git 追踪）。
#
# 用法：
#   pwsh -NoProfile -File tools/probe/fetch-instance.ps1                       # 列出实例
#   pwsh -NoProfile -File tools/probe/fetch-instance.ps1 -Instance <id>
#   pwsh -NoProfile -File tools/probe/fetch-instance.ps1 -All                  # 抓所有实例
#   pwsh -NoProfile -File tools/probe/fetch-instance.ps1 -All -Unpack          # 并解包

param(
    [string]$Instance = '',
    [string]$Serial = '10AFA8169Z0039G',
    [string]$Pkg = 'com.nextvm.app',
    # 默认输出到 evidence/（**入库**，git 追踪）；probe-reports/ 在 .gitignore 里，只放临时产物
    [string]$OutDir = 'evidence',
    [switch]$All,
    [switch]$NoCompress,
    [switch]$Unpack
)

$ErrorActionPreference = 'Stop'
$base = "files/virtual/data"

function List-Instances {
    $raw = adb -s $Serial exec-out "run-as $Pkg ls -1 $base"
    if (-not $raw) { throw "读不到实例列表（容器未安装 / run-as 不可用）" }
    return @($raw | Where-Object { $_ -and $_.Trim() -ne '' } | ForEach-Object { $_.Trim() })
}

if (-not $Instance -and -not $All) {
    Write-Host "实例列表（$Pkg）："
    List-Instances | ForEach-Object { Write-Host "  $_" }
    Write-Host "`n用 -Instance <id> 或 -All 提取。"
    exit 0
}

$targets = if ($All) { List-Instances } else { @($Instance) }
New-Item -ItemType Directory -Force -Path $OutDir | Out-Null
$outAbs = (Resolve-Path $OutDir).Path

$flag = if ($NoCompress) { '-cf' } else { '-czf' }
$ext = if ($NoCompress) { 'tar' } else { 'tgz' }
$listFlag = if ($NoCompress) { '-tf' } else { '-tzf' }

foreach ($inst in $targets) {
    $sw = [System.Diagnostics.Stopwatch]::StartNew()
    $b64Path = Join-Path $outAbs "$inst.b64"
    $arcPath = Join-Path $outAbs "$inst.$ext"

    # exec-out：无 pty，41KB 输出 ~92ms（shell 要 5s+）
    adb -s $Serial exec-out "run-as $Pkg sh -c 'cd $base && tar $flag - $inst/files 2>/dev/null | base64'" > $b64Path

    if (-not (Test-Path $b64Path) -or (Get-Item $b64Path).Length -eq 0) {
        Write-Warning "$inst ：提取为空（实例可能不存在或 tar 失败）"
        continue
    }

    $txt = Get-Content $b64Path -Raw
    try {
        [IO.File]::WriteAllBytes("$outAbs\$inst.$ext", [Convert]::FromBase64String(($txt -replace '\s', '')))
    } catch {
        Write-Warning "$inst ：base64 解码失败 —— $($_.Exception.Message)"
        continue
    }
    Remove-Item $b64Path -Force

    if ($Unpack) {
        $dst = Join-Path $outAbs $inst
        New-Item -ItemType Directory -Force -Path $dst | Out-Null
        & tar -x$(if ($NoCompress) { 'f' } else { 'zf' }) $arcPath -C $dst 2>$null
    }

    $sw.Stop()
    $size = (Get-Item $arcPath).Length
    $count = (& tar $listFlag $arcPath 2>$null | Measure-Object -Line).Lines
    Write-Host ("{0}  {1,8:N0} B  {2,3} 项  {3,5} ms  -> {4}" -f $inst, $size, $count, $sw.ElapsedMilliseconds, $arcPath)
}
