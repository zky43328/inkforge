param(
    [ValidateSet('POLICY_FIXTURE', 'LIVE_MODEL')][string]$Mode = 'POLICY_FIXTURE',
    [ValidateSet('DEV', 'HOLDOUT')][string]$Split = 'DEV',
    [string]$Model = '',
    [ValidateRange(1, 3)][int]$Repetitions = 1,
    [ValidateRange(0, 180)][int]$MaxCalls = 0,
    [ValidateRange(1000, 60000)][int]$TimeoutMillis = 15000,
    [string]$OutputRoot = '',
    [switch]$AllowPaid
)
$ErrorActionPreference = 'Stop'
$projectRoot = (Resolve-Path (Join-Path $PSScriptRoot '..')).Path
$datasetPath = Join-Path $projectRoot ('evaluation/outline-routing-v2/' + $Split.ToLowerInvariant() + '.json')
$dataset = Get-Content -LiteralPath $datasetPath -Raw -Encoding UTF8 | ConvertFrom-Json
if ($Mode -eq 'LIVE_MODEL') {
    if (-not $AllowPaid) { throw '真实执行需要显式 -AllowPaid，可能产生费用。' }
    if ([string]::IsNullOrWhiteSpace($Model)) { throw '请通过 -Model 指定本次固定模型名。' }
    if ([string]::IsNullOrWhiteSpace($env:DEEPSEEK_API_KEY)) { throw '请在当前终端配置 DEEPSEEK_API_KEY；不要发送密钥。' }
    if ($Split -eq 'HOLDOUT' -and $dataset.review.status -ne 'HUMAN_REVIEWED') { throw '保留候选集尚未人工复核，不能正式验收。' }
    if ($dataset.cases.Count * $Repetitions -gt $MaxCalls) { throw 'MaxCalls 不足；不会自动截取最好看的部分案例。' }
} elseif ($Repetitions -ne 1) { throw '策略 fixture 只运行一次，不制造重复模型样本。' }
$runId = [DateTimeOffset]::Now.ToString('yyyyMMdd-HHmmss-fff') + '-' + [guid]::NewGuid().ToString('N').Substring(0, 8)
if ([string]::IsNullOrWhiteSpace($OutputRoot)) { $OutputRoot = Join-Path (Split-Path $projectRoot -Parent) 'shinian-java-evaluation-runs' }
$outputPath = Join-Path $OutputRoot $runId
$classpathFile = Join-Path $projectRoot 'target/outline-routing-evaluation-classpath.txt'
Push-Location -LiteralPath $projectRoot
try {
    & .\mvnw.cmd -B -q compile dependency:build-classpath '-Dmdep.outputFile=target/outline-routing-evaluation-classpath.txt'
    if ($LASTEXITCODE -ne 0) { throw '评测工具编译失败，未开始模型调用。' }
    $classpath = (Join-Path $projectRoot 'target/classes') + [IO.Path]::PathSeparator + (Get-Content -LiteralPath $classpathFile -Raw).Trim()
    $arguments = @('-cp', $classpath, 'com.shinianjava.evaluation.outline.benchmark.OutlineRoutingBenchmarkMain',
        '--dataset', $datasetPath, '--output', $outputPath, '--mode', $Mode,
        '--repetitions', "$Repetitions", '--max-calls', "$MaxCalls", '--timeout-ms', "$TimeoutMillis")
    if ($Mode -eq 'LIVE_MODEL') { $arguments += @('--model', $Model, '--allow-paid', 'true') }
    & java @arguments
    if ($LASTEXITCODE -ne 0) { throw "评测未全量匹配或发生技术错误。证据目录：$outputPath" }
} finally { Pop-Location }
