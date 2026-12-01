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

# PdfPig and its .NET Framework 4.7.1 dependencies are pinned and checksum-verified.
$pdfRoot = Join-Path $PSScriptRoot '.tools\pdfpig'
New-Item -ItemType Directory -Path $pdfRoot -Force | Out-Null
$pdfPackages = @(
    @{ Id='pdfpig'; Version='0.1.16'; Hash='D67171846EA8C28F50359137065FEC4514266D7A32B23EAE6C5F2EBED8FFCFC4'; Framework='net471'; Files=@('UglyToad.PdfPig.dll','UglyToad.PdfPig.Core.dll','UglyToad.PdfPig.DocumentLayoutAnalysis.dll','UglyToad.PdfPig.Fonts.dll','UglyToad.PdfPig.Package.dll','UglyToad.PdfPig.Tokenization.dll','UglyToad.PdfPig.Tokens.dll') },
    @{ Id='microsoft.bcl.hashcode'; Version='6.0.0'; Hash='F3B9B2BAB0BF8CC717D5FDF6D7AEE3EC54E36D9E85BD41347ACAE161319CBD6B'; Framework='net462'; Files=@('Microsoft.Bcl.HashCode.dll') },
    @{ Id='system.memory'; Version='4.6.0'; Hash='3A10042B350CE9E11A1FDF4370668CCF6A452C6FEAFCDE0A556AAA881614385A'; Framework='net462'; Files=@('System.Memory.dll') },
    @{ Id='system.buffers'; Version='4.6.0'; Hash='736425805075E8895F066B3960BB1308543F41E2A84BAA61D5AF6675192AFC97'; Framework='net462'; Files=@('System.Buffers.dll') },
    @{ Id='system.numerics.vectors'; Version='4.6.0'; Hash='7CA4B7B964361E647AF6F3610C7A8F2D834EB77AA98E25903976431EF444D475'; Framework='net462'; Files=@('System.Numerics.Vectors.dll') },
    @{ Id='system.runtime.compilerservices.unsafe'; Version='6.1.0'; Hash='372AAAA51707BA6CD2C69B2044382E0F9486C1D50D1C16E8D0E39DCCB4C8CC25'; Framework='net462'; Files=@('System.Runtime.CompilerServices.Unsafe.dll') }
)
foreach ($package in $pdfPackages) {
    $packageDir = Join-Path $pdfRoot ("$($package.Id)-$($package.Version)")
    $missing = @($package.Files | Where-Object { -not (Test-Path -LiteralPath (Join-Path $pdfRoot $_)) })
    if ($missing.Count -gt 0) {
        New-Item -ItemType Directory -Path $packageDir -Force | Out-Null
        # NuGet packages are ZIP archives; PowerShell Expand-Archive checks the .zip extension.
        $archive = Join-Path $env:TEMP ("Dimobox-$($package.Id)-$($package.Version).zip")
        $uri = "https://api.nuget.org/v3-flatcontainer/$($package.Id)/$($package.Version)/$($package.Id).$($package.Version).nupkg"
        Invoke-WebRequest -Uri $uri -OutFile $archive
        $hash = (Get-FileHash -LiteralPath $archive -Algorithm SHA256).Hash.ToUpperInvariant()
        if ($hash -ne $package.Hash) { throw "NuGet checksum mismatch: $($package.Id) $($package.Version)." }
        Expand-Archive -LiteralPath $archive -DestinationPath $packageDir -Force
        foreach ($fileName in $package.Files) {
            $source = Join-Path (Join-Path (Join-Path $packageDir 'lib') $package.Framework) $fileName
            if (-not (Test-Path -LiteralPath $source)) { throw "Missing expected .NET assembly: $source" }
            Copy-Item -LiteralPath $source -Destination (Join-Path $pdfRoot $fileName) -Force
        }
    }
}

$root = Split-Path -Parent $MyInvocation.MyCommand.Path
$dist = Join-Path $root 'dist'
New-Item -ItemType Directory -Path $dist -Force | Out-Null
$obj = Join-Path $dist 'Dimobox-Ollama-Setup.wixobj'
$msi = Join-Path $dist 'Dimobox-Ollama-Setup-1.0.17-x64.msi'

Push-Location $root
try {
    & $candle -nologo -arch x64 -out $obj 'Dimobox-Ollama-Setup.wxs'
    if ($LASTEXITCODE -ne 0) { throw "WiX candle завершился с кодом $LASTEXITCODE." }
    & $light -nologo -ext WixUIExtension -ext WixUtilExtension -cultures:ru-ru -b $root -out $msi $obj
    if ($LASTEXITCODE -ne 0) { throw "WiX light завершился с кодом $LASTEXITCODE." }
} finally { Pop-Location }

Write-Output "MSI собран: $msi"
