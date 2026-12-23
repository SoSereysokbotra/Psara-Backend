#!/usr/bin/env pwsh
$ErrorActionPreference = 'SilentlyContinue'

$root = (Resolve-Path (Join-Path $PSScriptRoot '../..')).Path
$pidsFile = Join-Path $root '.local-runtime\pids.json'

if (-not (Test-Path $pidsFile)) {
  Write-Host 'No tracked local backend processes found.'
  exit 0
}

$pids = Get-Content -Raw $pidsFile | ConvertFrom-Json
foreach ($prop in $pids.PSObject.Properties) {
  $procId = [int]$prop.Value
  $proc = Get-Process -Id $procId -ErrorAction SilentlyContinue
  if ($proc) {
    Stop-Process -Id $procId -Force -ErrorAction SilentlyContinue
    Write-Host "Stopped $($prop.Name) (PID $procId)."
  }
}
Remove-Item -Path $pidsFile -Force -ErrorAction SilentlyContinue
