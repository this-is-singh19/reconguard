# G5.10a demo (PowerShell twin of demo.sh): signed matched pair -> MATCHED; lone leg -> failure window ->
# resolution_suggestions row. Needs the compose stack plus ingestion, engine and ai-diagnostic-worker running.
#   $env:RECONGUARD_WEBHOOK_SECRET='...'; ./scripts/demo.ps1 [-Tenant demo-tenant]
param(
    [string]$Tenant = 'demo-tenant',
    [string]$IngestionUrl = $(if ($env:INGESTION_URL) { $env:INGESTION_URL } else { 'http://localhost:8081' }),
    [string]$PgContainer = $(if ($env:PG_CONTAINER) { $env:PG_CONTAINER } else { 'reconguard-postgres' }),
    [string]$DbUser = 'reconguard_admin',
    [string]$DbName = 'reconguard_db',
    [int]$WaitSeconds = 420
)
$ErrorActionPreference = 'Stop'
$secret = $env:RECONGUARD_WEBHOOK_SECRET
if (-not $secret) { Write-Error 'set RECONGUARD_WEBHOOK_SECRET'; exit 2 }
$run = [DateTimeOffset]::UtcNow.ToUnixTimeSeconds()

function Invoke-Psql([string]$sql) {
    (docker exec -i $PgContainer psql -U $DbUser -d $DbName -At -c $sql) -join "`n"
}

function Get-Signature([string]$body) {
    $h = New-Object System.Security.Cryptography.HMACSHA256 (, [Text.Encoding]::UTF8.GetBytes($secret))
    -join ($h.ComputeHash([Text.Encoding]::UTF8.GetBytes($body)) | ForEach-Object { $_.ToString('x2') })
}

function Send-Leg([string]$id, [string]$orderId, [string]$type, [string]$amount) {
    $now = [DateTime]::UtcNow.ToString("yyyy-MM-ddTHH:mm:ssZ")
    $body = '{"transactionId":"' + $id + '","tenantId":"' + $Tenant + '","orderId":"' + $orderId +
        '","monetaryAmount":{"value":' + $amount + ',"currency":"USD"},"type":"' + $type + '","timestamp":"' + $now + '"}'
    $headers = @{ 'X-Tenant-Id' = $Tenant; 'X-Idempotency-Key' = $id; 'X-Signature' = (Get-Signature $body) }
    $r = Invoke-WebRequest -Uri "$IngestionUrl/api/v1/webhooks/transactions" -Method Post -Headers $headers `
        -ContentType 'application/json' -Body ([Text.Encoding]::UTF8.GetBytes($body)) -UseBasicParsing
    Write-Host "  $type $id -> HTTP $($r.StatusCode)"
}

Write-Host "== 1. matched pair (tenant=$Tenant)"
$o1 = "demo-ok-$run"
Send-Leg "$o1-o" $o1 'ORDER' '100.00'
Send-Leg "$o1-p" $o1 'PAYMENT' '100.00'
$m = ''
for ($i = 0; $i -lt 30; $i++) {
    $m = Invoke-Psql "SELECT count(*) FROM transactions WHERE tenant_id='$Tenant' AND order_id='$o1' AND status='MATCHED'"
    if ($m -eq '2') { break }
    Start-Sleep -Seconds 2
}
Write-Host "  MATCHED legs for ${o1}: $m (expected 2)"

Write-Host "== 2. lone leg, waiting for the failure window (up to ${WaitSeconds}s)"
$o2 = "demo-lone-$run"
Send-Leg "$o2-o" $o2 'ORDER' '250.00'
$elapsed = 0
$row = ''
while ($elapsed -lt $WaitSeconds) {
    $st = Invoke-Psql "SELECT status FROM transactions WHERE tenant_id='$Tenant' AND transaction_id='$o2-o'"
    $row = Invoke-Psql "SELECT suggestion_id, status, confidence_score, matched_issue_id, suggested_action FROM resolution_suggestions WHERE tenant_id='$Tenant' AND transaction_id='$o2-o'"
    if ($row) { break }
    Write-Host "  t+${elapsed}s leg status=$st, no suggestion yet"
    Start-Sleep -Seconds 15
    $elapsed += 15
}
if ($row) {
    Write-Host '== resolution_suggestions row (suggestion_id | status | confidence | issue | action)'
    Write-Host "  $row"
} else {
    Write-Error "no suggestion within ${WaitSeconds}s; check engine sweeper and ai-diagnostic-worker logs"
    exit 1
}
