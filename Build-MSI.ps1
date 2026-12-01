param(
    [string]$WixBin = (Join-Path $PSScriptRoot '.tools\wix')
)

$ErrorActionPreference = 'Stop'
$candle = Join-Path $WixBin 'candle.exe'
$light = Join-Path $WixBin 'light.exe'
if (-not (Test-Path -LiteralPath $candle) -or -not (Test-Path -LiteralPath $light)) {
    New-Item -ItemType Directory -Path $WixBin -Force | Out-Null
    $archive = Join-Path $env:TEMP 'wix314-binaries.zip'
    $uri = 'https://github.com/wixtoolset/wix3/releases/download/wix3141rtm/wix314-binaries.zip'
    Invoke-WebRequest -Uri $uri -OutFile $archive
    $actualHash = (Get-FileHash -LiteralPath $archive -Algorithm SHA256).Hash.ToLowerInvariant()
    $expectedHash = '6ac824e1642d6f7277d0ed7ea09411a508f6116ba6fae0aa5f2c7daa2ff43d31'
    if ($actualHash -ne $expectedHash) { throw 'WiX Toolset archive checksum mismatch.' }
    Expand-Archive -LiteralPath $archive -DestinationPath $WixBin -Force
    if (-not (Test-Path -LiteralPath $candle) -or -not (Test-Path -LiteralPath $light)) {
        throw "WiX Toolset 3.14 could not be extracted to '$WixBin'."
    }
}

$root = Split-Path -Parent $MyInvocation.MyCommand.Path
$dist = Join-Path $root 'dist'
New-Item -ItemType Directory -Path $dist -Force | Out-Null
$obj = Join-Path $dist 'Dimobox-Ollama-Setup.wixobj'
$msi = Join-Path $dist 'Dimobox-Ollama-Setup-1.0.10-x64.msi'

Push-Location $root
try {
    & $candle -nologo -arch x64 -out $obj 'Dimobox-Ollama-Setup.wxs'
    if ($LASTEXITCODE -ne 0) { throw "WiX candle завершился с кодом $LASTEXITCODE." }
    & $light -nologo -ext WixUIExtension -ext WixUtilExtension -cultures:ru-ru -b $root -out $msi $obj
    if ($LASTEXITCODE -ne 0) { throw "WiX light завершился с кодом $LASTEXITCODE." }
} finally { Pop-Location }

Write-Output "MSI собран: $msi"
