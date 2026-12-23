#!/usr/bin/env pwsh
<#
.SYNOPSIS
  Boots the Psara local backend stack against docker-compose.dev.yml infrastructure.
.PARAMETER CoreOnly
  Start gateway + auth, catalog, store, cart, order, payment, media, notification only.
.PARAMETER SkipDocker
  Skip starting Docker Compose infrastructure containers.
#>
param(
  [switch]$CoreOnly,
  [switch]$SkipDocker,
  [int]$GatewayPort = 8080
)

$ErrorActionPreference = 'Stop'

$root = (Resolve-Path (Join-Path $PSScriptRoot '../..')).Path
$javaHome = if ($env:JAVA_HOME) { $env:JAVA_HOME } else { 'C:\Program Files\Eclipse Adoptium\jdk-21.0.13.10002-hotspot' }
$javaExe = Join-Path $javaHome 'bin\java.exe'
if (-not (Test-Path $javaExe)) {
  Write-Error "JDK 21 java.exe not found at $javaExe. Set JAVA_HOME."
  exit 1
}

$envFile = Join-Path $root 'deploy\compose\.env'
if (-not (Test-Path $envFile)) {
  Write-Error "Missing $envFile. Copy deploy\compose\.env.example to deploy\compose\.env first."
  exit 1
}

if (-not $SkipDocker) {
  Write-Host 'Ensuring local Docker infrastructure (Postgres, Redis, RabbitMQ, Mailpit, MinIO) is running...'
  docker compose -f (Join-Path $root 'deploy\compose\docker-compose.dev.yml') up -d --wait
  if ($LASTEXITCODE -ne 0) { exit $LASTEXITCODE }
}

# Load infrastructure passwords from deploy/compose/.env into script variables (never printed).
$composeVars = @{}
Get-Content $envFile | ForEach-Object {
  $line = $_.Trim()
  if ($line -and -not $line.StartsWith('#') -and $line -match '^([A-Za-z0-9_]+)\s*=\s*(.*)$') {
    $composeVars[$Matches[1]] = $Matches[2]
  }
}

$runtimeDir = Join-Path $root '.local-runtime'
$logsDir = Join-Path $runtimeDir 'logs'
New-Item -ItemType Directory -Force -Path $logsDir | Out-Null

# Persist ephemeral local dev signing key & internal secrets inside .local-runtime (gitignored).
$secretsFile = Join-Path $runtimeDir 'dev-secrets.json'
if (-not (Test-Path $secretsFile)) {
  $keyGenFile = Join-Path $runtimeDir 'DevKeyGen.java'
  @'
import java.security.KeyPairGenerator;
import java.util.Base64;
public class DevKeyGen {
  public static void main(String[] args) throws Exception {
    var kpg = KeyPairGenerator.getInstance("RSA");
    kpg.initialize(2048);
    byte[] pkcs8 = kpg.generateKeyPair().getPrivate().getEncoded();
    System.out.println("-----BEGIN PRIVATE KEY-----");
    System.out.println(Base64.getMimeEncoder(64, new byte[]{'\n'}).encodeToString(pkcs8));
    System.out.println("-----END PRIVATE KEY-----");
  }
}
'@ | Set-Content -Path $keyGenFile -Encoding ASCII
  $pem = (& $javaExe $keyGenFile) -join "`n"
  Remove-Item -Path $keyGenFile -Force -ErrorAction SilentlyContinue
  $rng = [System.Security.Cryptography.RandomNumberGenerator]::Create()
  $buf1 = New-Object byte[] 32
  $buf2 = New-Object byte[] 32
  $rng.GetBytes($buf1)
  $rng.GetBytes($buf2)
  $rng.Dispose()
  $devSecrets = @{
    jwtPrivateKeyPem   = $pem
    serviceTokenSecret = [Convert]::ToBase64String($buf1)
    reportUrlSecret    = [Convert]::ToBase64String($buf2)
  }
  $devSecrets | ConvertTo-Json | Set-Content -Path $secretsFile -Encoding UTF8
}
$secrets = Get-Content -Raw $secretsFile | ConvertFrom-Json

function Get-ComposeVar([string]$name, [string]$fallback = '') {
  if ($composeVars.ContainsKey($name) -and $composeVars[$name]) { return $composeVars[$name] }
  return $fallback
}

# Common local dev environment variables for every service.
$commonEnv = @{
  'SPRING_PROFILES_ACTIVE'       = 'dev'
  'JWT_ISSUER'                   = "http://localhost:$GatewayPort"
  'JWT_AUDIENCE'                 = 'khmercraft-api'
  'JWT_JWK_SET_URI'              = 'http://localhost:8082/.well-known/jwks.json'
  'JWT_SECRET'                   = $secrets.jwtPrivateKeyPem
  'SERVICE_TOKEN_SECRET'         = $secrets.serviceTokenSecret
  'REPORT_URL_SECRET'            = $secrets.reportUrlSecret
  'REDIS_HOST'                   = 'localhost'
  'REDIS_PORT'                   = '6379'
  'REDIS_PASSWORD'               = (Get-ComposeVar 'REDIS_PASSWORD')
  'RABBITMQ_HOST'                = 'localhost'
  'RABBITMQ_PORT'                = '5672'
  'RABBITMQ_USER'                = (Get-ComposeVar 'RABBITMQ_DEFAULT_USER' 'khmercraft')
  'RABBITMQ_PASSWORD'            = (Get-ComposeVar 'RABBITMQ_DEFAULT_PASS')
  'SMTP_HOST'                    = 'localhost'
  'SMTP_PORT'                    = '1025'
  'SMTP_USERNAME'                = 'dev'
  'SMTP_PASSWORD'                = 'dev'
  'S3_ENDPOINT'                  = 'http://localhost:9000'
  'S3_BUCKET'                    = 'khmercraft-media'
  'S3_ACCESS_KEY'                = (Get-ComposeVar 'MINIO_ROOT_USER' 'khmercraft')
  'S3_SECRET_KEY'                = (Get-ComposeVar 'MINIO_ROOT_PASSWORD')
  'MEDIA_CDN_BASE_URL'           = 'http://localhost:9000/khmercraft-media'
  'WEB_URL'                      = 'http://localhost:3000'
  'API_PUBLIC_URL'               = "http://localhost:$GatewayPort"
  'CORS_ALLOWED_ORIGINS'         = 'http://localhost:3000,http://localhost:4200'
  'PAYWAY_ENABLED'               = (Get-ComposeVar 'PAYWAY_ENABLED' 'false')
  'PAYWAY_BASE_URL'              = (Get-ComposeVar 'PAYWAY_BASE_URL' 'https://checkout-sandbox.payway.com.kh')
  'PAYWAY_MERCHANT_ID'           = (Get-ComposeVar 'PAYWAY_MERCHANT_ID' 'dev-merchant')
  'PAYWAY_API_KEY'               = (Get-ComposeVar 'PAYWAY_API_KEY' 'dev-api-key')
  'PAYWAY_CALLBACK_URL'          = (Get-ComposeVar 'PAYWAY_CALLBACK_URL' "http://localhost:$GatewayPort/api/payments/aba-payway/callback")
  'ORDER_PAYMENT_SERVICE_ENABLED' = (Get-ComposeVar 'PAYWAY_ENABLED' 'false')
  'OTEL_EXPORTER_OTLP_ENDPOINT'  = 'http://localhost:4318/v1/traces'
}

$services = @(
  @{ Name = 'auth-service';         Path = 'services\auth-service';         Port = 8082; Schema = 'auth';         Role = 'svc_auth';         PwKey = 'DB_AUTH_PASSWORD';         UrlKey = 'DB_AUTH_URL';         UserKey = 'DB_AUTH_USER' },
  @{ Name = 'notification-service'; Path = 'services\notification-service'; Port = 8083; Schema = 'notification'; Role = 'svc_notification'; PwKey = 'DB_NOTIFICATION_PASSWORD'; UrlKey = 'DB_NOTIFICATION_URL'; UserKey = 'DB_NOTIFICATION_USER' },
  @{ Name = 'catalog-service';      Path = 'services\catalog-service';      Port = 8084; Schema = 'catalog';      Role = 'svc_catalog';      PwKey = 'DB_CATALOG_PASSWORD';      UrlKey = 'DB_CATALOG_URL';      UserKey = 'DB_CATALOG_USER' },
  @{ Name = 'store-service';        Path = 'services\store-service';        Port = 8085; Schema = 'store';        Role = 'svc_store';        PwKey = 'DB_STORE_PASSWORD';        UrlKey = 'DB_STORE_URL';        UserKey = 'DB_STORE_USER' },
  @{ Name = 'cart-service';         Path = 'services\cart-service';         Port = 8086; Schema = 'cart';         Role = 'svc_cart';         PwKey = 'DB_CART_PASSWORD';         UrlKey = 'DB_CART_URL';         UserKey = 'DB_CART_USER' },
  @{ Name = 'order-service';        Path = 'services\order-service';        Port = 8087; Schema = 'order';        Role = 'svc_order';        PwKey = 'DB_ORDER_PASSWORD';        UrlKey = 'DB_ORDER_URL';        UserKey = 'DB_ORDER_USER' },
  @{ Name = 'payment-service';      Path = 'services\payment-service';      Port = 8088; Schema = 'payment';      Role = 'svc_payment';      PwKey = 'DB_PAYMENT_PASSWORD';      UrlKey = 'DB_PAYMENT_URL';      UserKey = 'DB_PAYMENT_USER' },
  @{ Name = 'media-service';        Path = 'services\media-service';        Port = 8089; Schema = 'media';        Role = 'svc_media';        PwKey = 'DB_MEDIA_PASSWORD';        UrlKey = 'DB_MEDIA_URL';        UserKey = 'DB_MEDIA_USER' },
  @{ Name = 'payout-service';       Path = 'services\payout-service';       Port = 8090; Schema = 'payout';       Role = 'svc_payout';       PwKey = 'DB_PAYOUT_PASSWORD';       UrlKey = 'DB_PAYOUT_URL';       UserKey = 'DB_PAYOUT_USER' },
  @{ Name = 'promotion-service';    Path = 'services\promotion-service';    Port = 8091; Schema = 'promotion';    Role = 'svc_promotion';    PwKey = 'DB_PROMOTION_PASSWORD';    UrlKey = 'DB_PROMOTION_URL';    UserKey = 'DB_PROMOTION_USER' },
  @{ Name = 'pos-service';          Path = 'services\pos-service';          Port = 8092; Schema = 'pos';          Role = 'svc_pos';          PwKey = 'DB_POS_PASSWORD';          UrlKey = 'DB_POS_URL';          UserKey = 'DB_POS_USER' },
  @{ Name = 'support-service';      Path = 'services\support-service';      Port = 8093; Schema = 'support';      Role = 'svc_support';      PwKey = 'DB_SUPPORT_PASSWORD';      UrlKey = 'DB_SUPPORT_URL';      UserKey = 'DB_SUPPORT_USER' },
  @{ Name = 'analytics-service';    Path = 'services\analytics-service';    Port = 8094; Schema = 'analytics';    Role = 'svc_analytics';    PwKey = 'DB_ANALYTICS_PASSWORD';    UrlKey = 'DB_ANALYTICS_URL';    UserKey = 'DB_ANALYTICS_USER' },
  @{ Name = 'share-service';        Path = 'services\share-service';        Port = 8095; Schema = $null;           Role = $null;              PwKey = $null;                      UrlKey = $null;                 UserKey = $null },
  @{ Name = 'admin-service';        Path = 'services\admin-service';        Port = 8096; Schema = 'admin';        Role = 'svc_admin';        PwKey = 'DB_ADMIN_PASSWORD';        UrlKey = 'DB_ADMIN_URL';        UserKey = 'DB_ADMIN_USER' },
  @{ Name = 'review-service';       Path = 'services\review-service';       Port = 8097; Schema = 'review';       Role = 'svc_review';       PwKey = 'DB_REVIEW_PASSWORD';       UrlKey = 'DB_REVIEW_URL';       UserKey = 'DB_REVIEW_USER' },
  @{ Name = 'gateway';              Path = 'platform-services\gateway';     Port = $GatewayPort; Schema = $null;           Role = $null;              PwKey = $null;                      UrlKey = $null;                 UserKey = $null }
)

if ($CoreOnly) {
  $coreNames = @('auth-service','notification-service','catalog-service','store-service','cart-service','order-service','payment-service','media-service','gateway')
  $services = $services | Where-Object { $coreNames -contains $_.Name }
}

# Stop any previously tracked local processes before starting.
$stopScript = Join-Path $PSScriptRoot 'stop-local.ps1'
if (Test-Path $stopScript) { & $stopScript | Out-Null }

# Fail fast if any target port is already held by another application.
$conflicts = @()
foreach ($svc in $services) {
  $inUse = Get-NetTCPConnection -State Listen -LocalPort $svc.Port -ErrorAction SilentlyContinue | Select-Object -First 1
  if ($inUse) {
    $owner = Get-Process -Id $inUse.OwningProcess -ErrorAction SilentlyContinue
    $conflicts += "$($svc.Name) (port $($svc.Port) used by $($owner.ProcessName) PID $($inUse.OwningProcess))"
  }
}
if ($conflicts.Count -gt 0) {
  Write-Error ("Cannot start local stack; port conflict(s):`n - " + ($conflicts -join "`n - "))
  exit 1
}

function Start-ServiceProcess($svc) {
  $jar = Get-ChildItem -Path (Join-Path $root "$($svc.Path)\target\*.jar") -ErrorAction SilentlyContinue |
    Where-Object { $_.Name -notmatch '\.original$|-sources|-javadoc' } |
    Select-Object -First 1
  if (-not $jar) {
    throw "No runnable JAR found for $($svc.Name). Run: .\mvnw.cmd -B -DskipTests package"
  }

  $envVars = @{}
  foreach ($kv in $commonEnv.GetEnumerator()) {
    $envVars[$kv.Key] = $kv.Value
  }
  $envVars['PORT'] = [string]$svc.Port

  if ($svc.Schema) {
    $envVars[$svc.UrlKey] = "jdbc:postgresql://localhost:5432/khmercraft?currentSchema=$($svc.Schema)"
    $envVars[$svc.UserKey] = $svc.Role
    $envVars[$svc.PwKey] = (Get-ComposeVar $svc.PwKey)
  }

  if ($svc.Name -eq 'gateway') {
    foreach ($switch in @(
      'GATEWAY_ADMIN_ROUTE_ENABLED', 'GATEWAY_ANALYTICS_ROUTE_ENABLED', 'GATEWAY_AUTH_ROUTE_ENABLED',
      'GATEWAY_CART_ROUTE_ENABLED', 'GATEWAY_CATALOG_ROUTE_ENABLED', 'GATEWAY_MEDIA_ROUTE_ENABLED',
      'GATEWAY_NOTIFICATION_ROUTE_ENABLED', 'GATEWAY_ORDER_ROUTE_ENABLED', 'GATEWAY_PAYMENT_ROUTE_ENABLED',
      'GATEWAY_PAYOUT_ROUTE_ENABLED', 'GATEWAY_POS_ROUTE_ENABLED', 'GATEWAY_PROMOTION_ROUTE_ENABLED',
      'GATEWAY_REVIEW_ROUTE_ENABLED', 'GATEWAY_SHARE_ROUTE_ENABLED', 'GATEWAY_STORE_ROUTE_ENABLED',
      'GATEWAY_SUPPORT_ROUTE_ENABLED', 'GATEWAY_API_DOCS_ENABLED'
    )) {
      $envVars[$switch] = 'true'
    }
  }

  $outLog = Join-Path $logsDir "$($svc.Name).out.log"
  $errLog = Join-Path $logsDir "$($svc.Name).err.log"

  $saved = @{}
  foreach ($key in $envVars.Keys) {
    $saved[$key] = [Environment]::GetEnvironmentVariable($key, 'Process')
    [Environment]::SetEnvironmentVariable($key, $envVars[$key], 'Process')
  }
  try {
    $started = Start-Process -FilePath $javaExe -ArgumentList @('-Xms96m', '-Xmx256m', '-jar', $jar.FullName) `
      -WorkingDirectory $root -WindowStyle Hidden `
      -RedirectStandardOutput $outLog -RedirectStandardError $errLog -PassThru
    return $started.Id
  } finally {
    foreach ($kv in $saved.GetEnumerator()) {
      [Environment]::SetEnvironmentVariable($kv.Key, $kv.Value, 'Process')
    }
  }
}

function Wait-Healthy($name, $url, [int]$timeoutSec = 90) {
  $deadline = (Get-Date).AddSeconds($timeoutSec)
  while ((Get-Date) -lt $deadline) {
    try {
      $resp = Invoke-WebRequest -Uri $url -UseBasicParsing -TimeoutSec 2
      if ($resp.StatusCode -eq 200) { return $true }
    } catch {}
    Start-Sleep -Seconds 1
  }
  return $false
}

$pids = @{}

# 1. Start auth-service first so JWKS is ready before resource servers fetch keys.
$auth = $services | Where-Object { $_.Name -eq 'auth-service' }
Write-Host "Starting $($auth.Name) on :$($auth.Port)..."
$pids[$auth.Name] = Start-ServiceProcess $auth
if (-not (Wait-Healthy $auth.Name "http://localhost:$($auth.Port)/.well-known/jwks.json" 90)) {
  Write-Error "auth-service failed to become ready. Check $logsDir\auth-service.out.log"
  exit 1
}
Write-Host "auth-service ready (JWKS live)."

# 2. Start remaining services + gateway.
foreach ($svc in ($services | Where-Object { $_.Name -ne 'auth-service' })) {
  Write-Host "Starting $($svc.Name) on :$($svc.Port)..."
  $pids[$svc.Name] = Start-ServiceProcess $svc
}

$pidsFile = Join-Path $runtimeDir 'pids.json'
$pids | ConvertTo-Json | Set-Content -Path $pidsFile -Encoding UTF8

Write-Host "`nWaiting for readiness probes..."
$allOk = $true
$results = foreach ($svc in $services) {
  $ok = Wait-Healthy $svc.Name "http://localhost:$($svc.Port)/actuator/health/readiness" 150
  if (-not $ok) { $allOk = $false }
  [pscustomobject]@{
    Service = $svc.Name
    Port    = $svc.Port
    PID     = $pids[$svc.Name]
    Ready   = $ok
  }
}

$results | Format-Table -AutoSize
if (-not $allOk) {
  Write-Warning "One or more services did not report ready within timeout. Logs are in $logsDir"
  exit 1
}
Write-Host "All services UP. Gateway: http://localhost:$GatewayPort · Mailpit UI: http://localhost:8025 · Swagger index: http://localhost:$GatewayPort/v3/api-docs/swagger-config"
exit 0
