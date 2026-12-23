#!/usr/bin/env pwsh
<#
.SYNOPSIS
  End-to-end smoke suite against the running local Psara gateway.
#>
param(
  [string]$GatewayUrl = 'http://localhost:8079',
  [string]$MailpitUrl = 'http://localhost:8025'
)

$ErrorActionPreference = 'Stop'
$base = $GatewayUrl.TrimEnd('/')
$passed = 0
$failed = 0

function Invoke-Api($method, $path, $body = $null, $token = $null, $extraHeaders = @{}, [int[]]$expectedStatus = @(200)) {
  $headers = @{ 'Accept' = 'application/json' }
  if ($token) { $headers['Authorization'] = "Bearer $token" }
  foreach ($k in $extraHeaders.Keys) { $headers[$k] = $extraHeaders[$k] }

  $params = @{
    Uri             = "$base$path"
    Method          = $method
    Headers         = $headers
    UseBasicParsing = $true
    TimeoutSec      = 10
  }
  if ($null -ne $body) {
    $params['ContentType'] = 'application/json'
    $params['Body'] = ($body | ConvertTo-Json -Depth 10 -Compress)
  }

  $status = 0
  $raw = ''
  try {
    $resp = Invoke-WebRequest @params
    $status = [int]$resp.StatusCode
    $raw = $resp.Content
  } catch [System.Net.WebException] {
    $webResp = $_.Exception.Response
    if ($webResp) {
      $status = [int]$webResp.StatusCode
      $sr = New-Object System.IO.StreamReader($webResp.GetResponseStream())
      $raw = $sr.ReadToEnd()
      $sr.Dispose()
    } else {
      throw
    }
  }

  $ok = $expectedStatus -contains $status
  if ($ok) { $script:passed++ } else { $script:failed++ }
  $mark = if ($ok) { 'PASS' } else { 'FAIL' }
  Write-Host ("[{0}] {1,-6} {2,-48} -> {3}" -f $mark, $method, $path, $status)
  if (-not $ok) {
    Write-Host ("       body: {0}" -f $raw) -ForegroundColor Red
  }
  $json = $null
  if ($raw) { try { $json = $raw | ConvertFrom-Json } catch {} }
  return [pscustomobject]@{ Status = $status; Raw = $raw; Json = $json; Ok = $ok }
}

Write-Host "=== 1. Public & Edge Checks ($base) ==="
$null = Invoke-Api 'GET' '/v3/api-docs/swagger-config'
$null = Invoke-Api 'GET' '/internal/users/018f0000-0000-7000-8000-000000000011' $null $null @{} @(404)
$null = Invoke-Api 'GET' '/api/v1/categories'
$products = Invoke-Api 'GET' '/api/v1/products'
$productId = $products.Json.items[0].id
Write-Host "       seeded products: $($products.Json.total), first id: $productId"
$stores = Invoke-Api 'GET' '/api/v1/sellers/stores'
$null = Invoke-Api 'GET' '/api/v1/sellers'
$null = Invoke-Api 'GET' '/api/v1/promotions/active'
$null = Invoke-Api 'GET' "/api/v1/products/$productId/reviews"

Write-Host "`n=== 2. Buyer Auth -> Cart -> Checkout Order -> Notifications ==="
$buyerLogin = Invoke-Api 'POST' '/api/v1/auth/login' @{ email = 'buyer@khmercraft.dev'; password = 'Buyer#12345' }
$buyerToken = $buyerLogin.Json.accessToken
$null = Invoke-Api 'GET' '/api/v1/auth/me' $null $buyerToken
$null = Invoke-Api 'POST' '/api/v1/cart/items' @{ productId = $productId; quantity = 1 } $buyerToken
$cart = Invoke-Api 'GET' '/api/v1/cart' $null $buyerToken
Write-Host "       cart items: $($cart.Json.items.Count)"

$orderReq = @{
  items         = @(@{ productId = $productId; quantity = 1 })
  paymentMethod = 'COD'
  deliveryInfo  = @{
    fullName = 'Demo Buyer'
    phone    = '+85512345678'
    province = 'Phnom Penh'
    city     = 'Phnom Penh'
    address  = 'Street 240, Daun Penh'
  }
}
$order = Invoke-Api 'POST' '/api/v1/orders' $orderReq $buyerToken @{ 'Idempotency-Key' = [guid]::NewGuid().ToString() } @(201, 200)
$null = Invoke-Api 'GET' '/api/v1/orders/my-orders' $null $buyerToken
$null = Invoke-Api 'GET' '/api/v1/notifications' $null $buyerToken

Write-Host "`n=== 3. Seller Portal & Analytics & Finance (ISS-027) ==="
$sellerLogin = Invoke-Api 'POST' '/api/v1/auth/login' @{ email = 'seller@khmercraft.dev'; password = 'Seller#12345' }
$sellerToken = $sellerLogin.Json.accessToken
$myStores = Invoke-Api 'GET' '/api/v1/sellers/my-stores' $null $sellerToken
$storeId = $myStores.Json[0].id
Write-Host "       seller store id: $storeId"
$null = Invoke-Api 'GET' "/api/v1/sellers/my-stores/$storeId/finance" $null $sellerToken
$null = Invoke-Api 'GET' "/api/v1/sellers/my-stores/$storeId/analytics" $null $sellerToken
$null = Invoke-Api 'GET' "/api/v1/sellers/my-stores/$storeId/orders" $null $sellerToken
$null = Invoke-Api 'GET' "/api/v1/sellers/my-stores/$storeId/reviews" $null $sellerToken
$null = Invoke-Api 'GET' "/api/v1/sellers/my-stores/$storeId/support-cases" $null $sellerToken
$null = Invoke-Api 'GET' "/api/v1/sellers/my-stores/$storeId/promotions" $null $sellerToken

Write-Host "`n=== 4. Admin BFF Overview (composes 6 internal services) ==="
$adminLogin = Invoke-Api 'POST' '/api/v1/auth/login' @{ email = 'admin@khmercraft.dev'; password = 'Admin#12345' }
$adminToken = $adminLogin.Json.accessToken
$null = Invoke-Api 'GET' '/api/v1/admin/overview' $null $adminToken
$null = Invoke-Api 'GET' '/api/v1/admin/users' $null $adminToken

Write-Host "`n=== 5. Outbox -> RabbitMQ -> Notification -> Mailpit Email Delivery ==="
$null = Invoke-Api 'POST' '/auth/forgot-password' @{ email = 'buyer@khmercraft.dev' }
Start-Sleep -Seconds 3
try {
  $mailResp = (Invoke-WebRequest -Uri "$MailpitUrl/api/v1/messages" -UseBasicParsing -TimeoutSec 5).Content | ConvertFrom-Json
  $msgCount = $mailResp.total
  if ($msgCount -gt 0) {
    $script:passed++
    Write-Host "[PASS] MAILPIT /api/v1/messages                        -> total=$msgCount latest='$($mailResp.messages[0].Subject)'"
  } else {
    $script:failed++
    Write-Host "[FAIL] MAILPIT /api/v1/messages                        -> total=0 (expected password reset email)" -ForegroundColor Red
  }
} catch {
  $script:failed++
  Write-Host "[FAIL] MAILPIT check error: $($_.Exception.Message)" -ForegroundColor Red
}

Write-Host "`nSummary: $passed passed, $failed failed."
if ($failed -gt 0) { exit 1 }
