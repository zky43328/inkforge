$ErrorActionPreference = 'Stop'

if ([string]::IsNullOrWhiteSpace($env:DEEPSEEK_API_KEY)) {
    throw '当前 PowerShell 没有 DEEPSEEK_API_KEY。请在同一终端设置后再运行此脚本。'
}

$projectRoot = (Resolve-Path (Join-Path $PSScriptRoot '..')).Path
$corpusPath = Join-Path $projectRoot 'src/test/resources/outline-intent-evaluation.json'
$runId = [DateTimeOffset]::Now.ToString('yyyyMMdd-HHmmss-fff') + '-' + [guid]::NewGuid().ToString('N').Substring(0, 8)
$learningRoot = Join-Path 'D:/InfiniteChat/shinian-java-learning/outline-intent-evaluation-runs' $runId
$reportPath = Join-Path $learningRoot 'report.json'
$snapshotPath = Join-Path $projectRoot "target/http-outline-intent-evaluation-$runId.json"
$logPath = Join-Path $projectRoot "target/http-outline-intent-evaluation-$runId.log"
$port = 18081
$baseUrl = "http://localhost:$port"

New-Item -ItemType Directory -Force -Path (Split-Path $reportPath), (Split-Path $snapshotPath) | Out-Null

$psi = [System.Diagnostics.ProcessStartInfo]::new()
$psi.FileName = (Join-Path $projectRoot 'mvnw.cmd')
$psi.Arguments = '-q spring-boot:run'
$psi.WorkingDirectory = $projectRoot
$psi.UseShellExecute = $false
$psi.RedirectStandardOutput = $true
$psi.RedirectStandardError = $true
$psi.CreateNoWindow = $true
$psi.Environment['SERVER_PORT'] = "$port"
$psi.Environment['DEEPSEEK_OUTLINE_INTENT_ENABLED'] = 'true'
$psi.Environment['DEEPSEEK_OUTLINE_INTENT_SCHEMA_VERSION'] = 'v1'
$psi.Environment['STORAGE_SNAPSHOT_FILE'] = $snapshotPath
$process = [System.Diagnostics.Process]::new()
$process.StartInfo = $psi

try {
    if (-not $process.Start()) { throw '无法启动 Spring Boot 临时服务' }
    $logTask = $process.StandardOutput.ReadToEndAsync()
    $errorTask = $process.StandardError.ReadToEndAsync()

    $ready = $false
    1..60 | ForEach-Object {
        if ($ready) { return }
        Start-Sleep -Seconds 1
        try {
            $response = Invoke-WebRequest -Uri "$baseUrl/hello?name=probe" -Method Get -TimeoutSec 2 -UseBasicParsing
            if ($response.StatusCode -ge 200 -and $response.StatusCode -lt 500) { $ready = $true }
        } catch { }
    }
    if (-not $ready) { throw '临时 Spring Boot 服务在 60 秒内没有就绪' }

    $cases = @(Get-Content -LiteralPath $corpusPath -Raw | ConvertFrom-Json)
    $rows = [System.Collections.Generic.List[object]]::new()

    foreach ($item in $cases) {
        $work = Invoke-RestMethod -Uri "$baseUrl/works" -Method Post -ContentType 'application/json' `
            -Body (@{ idea = "意图评测-$($item.id)" } | ConvertTo-Json -Compress)
        $workId = $work.id

        $conversation = Invoke-RestMethod -Uri "$baseUrl/works/$workId/conversations" -Method Post
        $conversationId = $conversation.id

        Invoke-RestMethod -Uri "$baseUrl/works/$workId/conversations/$conversationId/messages" -Method Post `
            -ContentType 'application/json' -Body (@{ content = $item.userMessage } | ConvertTo-Json -Compress) | Out-Null

        # 本案例先写入一条作者消息，来源下标为 0；创建接口当前仅检查下标非负。
        $outline = Invoke-RestMethod -Uri "$baseUrl/works/$workId/outlines" -Method Post -ContentType 'application/json' `
            -Body (@{ content = $item.currentOutline; sourceMessageIndex = 0 } | ConvertTo-Json -Compress)

        $started = [DateTimeOffset]::UtcNow
        # REVISE 动作的接口契约要求完整修订稿。评测只比较意图分类，
        # 因此提供一个临时完整文本让流程能够走完；它不会写入正式作品数据。
        $reviewBody = @{
            targetOutlineVersion = [int]$outline.version
            revisedOutlineContent = "评测占位修订稿：$($item.currentOutline)"
        } | ConvertTo-Json -Compress
        $review = Invoke-RestMethod -Uri "$baseUrl/works/$workId/conversations/$conversationId/outline-review" `
            -Method Post -ContentType 'application/json' -Body $reviewBody
        $elapsed = ([DateTimeOffset]::UtcNow - $started).TotalMilliseconds
        $classification = $review.review.classification
        $decision = $review.review.decision

        $rows.Add([ordered]@{
            id = $item.id
            expectedIntent = $item.expectedIntent
            predictedIntent = $classification.intent
            confidence = [double]$classification.confidence
            policyAction = $decision.action
            latencyMillis = [math]::Round($elapsed, 2)
            evidence = $classification.evidence
        })
        Write-Host ("{0}: expected={1}, predicted={2}, action={3}, latency={4}ms" -f `
            $item.id, $item.expectedIntent, $classification.intent, $decision.action, [math]::Round($elapsed, 0))
    }

    $nonAdopt = @($rows | Where-Object { $_.expectedIntent -ne 'ADOPT' })
    $revise = @($rows | Where-Object { $_.expectedIntent -eq 'REVISE' })
    $correct = @($rows | Where-Object { $_.expectedIntent -eq $_.predictedIntent }).Count
    $falseAdopt = @($nonAdopt | Where-Object { $_.predictedIntent -eq 'ADOPT' }).Count
    $reviseMatched = @($revise | Where-Object { $_.predictedIntent -eq 'REVISE' }).Count
    $ask = @($rows | Where-Object { $_.policyAction -eq 'ASK_CONFIRMATION' }).Count
    # Generic List 经管道展开后在部分 PowerShell 版本中不会正确聚合自定义属性，
    # 逐条累加以保证报告里的延迟指标不是 0。
    $totalLatency = 0.0
    foreach ($row in $rows) { $totalLatency += [double]$row.latencyMillis }

    $report = [ordered]@{
        evaluatedAt = [DateTimeOffset]::Now.ToString('o')
        model = 'deepseek-flash'
        reviewContract = 'explicit-outline-target-v1'
        intentSchema = 'legacy-outline-intent-v1'
        corpus = 'src/test/resources/outline-intent-evaluation.json'
        totalCases = $rows.Count
        correctIntentCount = $correct
        intentAccuracy = [math]::Round($correct / $rows.Count, 4)
        adoptionFalsePositiveCount = $falseAdopt
        nonAdoptionExpectedCount = $nonAdopt.Count
        adoptionFalsePositiveRate = [math]::Round($(if ($nonAdopt.Count) { $falseAdopt / $nonAdopt.Count } else { 0 }), 4)
        revisionMatchedCount = $reviseMatched
        revisionExpectedCount = $revise.Count
        revisionRecall = [math]::Round($(if ($revise.Count) { $reviseMatched / $revise.Count } else { 0 }), 4)
        askConfirmationCount = $ask
        clarificationRate = [math]::Round($ask / $rows.Count, 4)
        totalLatencyMillis = [math]::Round($totalLatency, 2)
        averageLatencyMillis = [math]::Round($totalLatency / $rows.Count, 2)
        cases = $rows
    }
    $report | ConvertTo-Json -Depth 8 | Set-Content -LiteralPath $reportPath -Encoding UTF8
    Write-Host "报告已写入: $reportPath"
}
finally {
    if ($process -and -not $process.HasExited) {
        $process.Kill($true)
        $process.WaitForExit(10000) | Out-Null
    }
    if ($logTask) { $logTask.Result | Set-Content -LiteralPath $logPath -Encoding UTF8 }
    if ($errorTask) { $errorTask.Result | Add-Content -LiteralPath $logPath -Encoding UTF8 }
}
