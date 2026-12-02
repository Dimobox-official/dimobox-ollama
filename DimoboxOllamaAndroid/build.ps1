﻿﻿﻿# Сборка Dimobox Ollama Android.
# Android Gradle Plugin не работает в путях с кириллицей, поэтому проект
# копируется в ASCII-папку, собирается там, а готовый APK кладётся сюда.
$src = $PSScriptRoot
$dst = "$env:USERPROFILE\dev-tools\DimoboxOllamaAndroidBuild"
$env:JAVA_HOME = "$env:USERPROFILE\dev-tools\jdk-17.0.21+9"

robocopy $src $dst /MIR /XD .gradle build /XF build-log.txt *.apk /NFL /NDL /NJH /NJS | Out-Null
Push-Location $dst
try {
    & .\gradlew.bat assembleRelease --offline --console=plain
    if ($LASTEXITCODE -ne 0) { throw "Сборка не удалась (код $LASTEXITCODE)" }
} finally { Pop-Location }

Copy-Item "$dst\app\build\outputs\apk\release\app-release.apk" "$src\DimoboxOllamaAndroid-1.5.apk" -Force
Write-Host "Готово: $src\DimoboxOllamaAndroid-1.5.apk"
