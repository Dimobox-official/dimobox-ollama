# Dimobox Ollama Setup
# Официальный установщик Ollama + подбор и загрузка локальной модели.
# Автор проекта: Dimobox — https://t.me/dimobox_official

param()

$ErrorActionPreference = 'Stop'
if ([Environment]::OSVersion.Platform -ne [PlatformID]::Win32NT) {
    [System.Windows.Forms.MessageBox]::Show('Этот установщик работает только в Windows.', 'Dimobox Ollama Setup') | Out-Null
    exit 1
}

Add-Type -AssemblyName System.Windows.Forms
Add-Type -AssemblyName System.Drawing
Add-Type -AssemblyName System.Net.Http
[System.Windows.Forms.Application]::EnableVisualStyles()

$script:Models = @(
    [pscustomobject]@{ Tag='qwen3.5:0.8b';       Size='1,3 ГБ';       Ram=6;  Label='Qwen · быстрый общий чат';          Recommended=$true },
    [pscustomobject]@{ Tag='deepseek-r1:1.5b';    Size='1,1 ГБ';       Ram=6;  Label='DeepSeek · рассуждения, distill';   Recommended=$false },
    [pscustomobject]@{ Tag='qwen3.5:2b';          Size='3,1 ГБ';       Ram=8;  Label='Qwen · общий чат';                  Recommended=$true },
    [pscustomobject]@{ Tag='gemma4:e2b';          Size='4,6–7,5 ГБ';   Ram=12; Label='Gemma · лёгкая, изображения';       Recommended=$false },
    [pscustomobject]@{ Tag='qwen3.5:4b';          Size='4 ГБ';         Ram=12; Label='Qwen · общий чат и изображения';    Recommended=$true },
    [pscustomobject]@{ Tag='deepseek-r1:7b';      Size='4,7 ГБ';       Ram=12; Label='DeepSeek · рассуждения, distill';   Recommended=$false },
    [pscustomobject]@{ Tag='deepseek-r1:8b';      Size='5,2 ГБ';       Ram=16; Label='DeepSeek · рассуждения, distill';   Recommended=$false },
    [pscustomobject]@{ Tag='gemma4:e4b';          Size='6,6–9,5 ГБ';   Ram=16; Label='Gemma · текст и изображения';       Recommended=$false },
    [pscustomobject]@{ Tag='qwen3.5:9b';          Size='7,6 ГБ';       Ram=20; Label='Qwen · усиленный общий чат';        Recommended=$true },
    [pscustomobject]@{ Tag='phi4:14b';            Size='9,1 ГБ';       Ram=20; Label='Microsoft Phi · анализ';            Recommended=$false },
    [pscustomobject]@{ Tag='gemma4:12b';          Size='8 ГБ';         Ram=24; Label='Gemma · общий чат и изображения';    Recommended=$false },
    [pscustomobject]@{ Tag='deepseek-r1:14b';     Size='9 ГБ';         Ram=24; Label='DeepSeek · рассуждения, distill';   Recommended=$false },
    [pscustomobject]@{ Tag='gpt-oss:20b';         Size='14 ГБ';        Ram=32; Label='OpenAI · открытые веса, reasoning'; Recommended=$false },
    [pscustomobject]@{ Tag='mistral-small3.2:24b';Size='15 ГБ';        Ram=32; Label='Mistral · общий чат, изображения';   Recommended=$false },
    [pscustomobject]@{ Tag='qwen3-coder:30b';     Size='19 ГБ';        Ram=32; Label='Qwen · программирование';           Recommended=$false },
    [pscustomobject]@{ Tag='qwen3.5:27b';         Size='20 ГБ';        Ram=32; Label='Qwen · большой общий чат';          Recommended=$true },
    [pscustomobject]@{ Tag='gemma4:26b';          Size='16–19 ГБ';     Ram=40; Label='Gemma · большая мультимодальная';   Recommended=$false },
    [pscustomobject]@{ Tag='qwen3.5:35b';         Size='22 ГБ';        Ram=40; Label='Qwen · максимальное качество';      Recommended=$true }
)
$script:ChatModel = 'dimobox-assistant'
$script:LogPath = Join-Path $env:TEMP 'Dimobox-Ollama-Setup.log'
$script:PhysicalRamGb = [math]::Floor((Get-CimInstance Win32_ComputerSystem).TotalPhysicalMemory / 1GB)
$script:OllamaExe = $null

function Write-SetupLog([string]$Message) {
    try {
        $line = "$(Get-Date -Format 'yyyy-MM-dd HH:mm:ss')  $Message`r`n"
        [System.IO.File]::AppendAllText($script:LogPath, $line, (New-Object System.Text.UTF8Encoding($false)))
    } catch { }
}

function Find-Ollama {
    $cmd = Get-Command ollama.exe -ErrorAction SilentlyContinue
    if ($cmd) { return $cmd.Source }
    $paths = @(
        (Join-Path $env:LOCALAPPDATA 'Programs\Ollama\ollama.exe'),
        (Join-Path $env:LOCALAPPDATA 'Ollama\ollama.exe'),
        (Join-Path $env:ProgramFiles 'Ollama\ollama.exe')
    )
    foreach ($path in $paths) { if (Test-Path -LiteralPath $path) { return $path } }
    return $null
}

function New-OllamaShortcut([string]$Path, [string]$Model, [string]$Description) {
    if (-not $script:OllamaExe) { return }
    $shell = New-Object -ComObject WScript.Shell
    $shortcut = $shell.CreateShortcut($Path)
    $shortcut.TargetPath = $script:OllamaExe
    $shortcut.Arguments = "run $Model"
    $shortcut.WorkingDirectory = Split-Path -Parent $script:OllamaExe
    $shortcut.Description = $Description
    $shortcut.IconLocation = "$($script:OllamaExe),0"
    $shortcut.Save()
}

function Set-Status([string]$Text) { [void]($script:statusLabel.Text = $Text) }

$form = New-Object System.Windows.Forms.Form
$form.Text = 'Dimobox Ollama Setup'
$form.Size = New-Object System.Drawing.Size(620, 570)
$form.MinimumSize = New-Object System.Drawing.Size(620, 570)
$form.StartPosition = 'CenterScreen'
$form.Font = New-Object System.Drawing.Font('Segoe UI', 10)
$form.BackColor = [System.Drawing.Color]::FromArgb(24, 27, 35)
$form.ForeColor = [System.Drawing.Color]::White

$title = New-Object System.Windows.Forms.Label
$title.Text = 'Установка Ollama'
$title.Font = New-Object System.Drawing.Font('Segoe UI Semibold', 22)
$title.Location = New-Object System.Drawing.Point(28, 22)
$title.Size = New-Object System.Drawing.Size(540, 42)
$form.Controls.Add($title)

$subtitle = New-Object System.Windows.Forms.Label
$subtitle.Text = 'Выберите одну модель — мастер подберёт вариант по ОЗУ и загрузит его.'
$subtitle.Location = New-Object System.Drawing.Point(32, 70)
$subtitle.Size = New-Object System.Drawing.Size(545, 28)
$subtitle.ForeColor = [System.Drawing.Color]::FromArgb(190, 197, 211)
$form.Controls.Add($subtitle)

$pcInfo = New-Object System.Windows.Forms.Label
$pcInfo.Text = "Ваш компьютер: $script:PhysicalRamGb ГБ оперативной памяти, $env:NUMBER_OF_PROCESSORS логических потоков."
$pcInfo.Location = New-Object System.Drawing.Point(32, 112)
$pcInfo.Size = New-Object System.Drawing.Size(545, 28)
$form.Controls.Add($pcInfo)

$modelLabel = New-Object System.Windows.Forms.Label
$modelLabel.Text = 'Модель (совет зависит от объёма ОЗУ):'
$modelLabel.Location = New-Object System.Drawing.Point(32, 157)
$modelLabel.Size = New-Object System.Drawing.Size(540, 25)
$form.Controls.Add($modelLabel)

$modelBox = New-Object System.Windows.Forms.ComboBox
$modelBox.DropDownStyle = 'DropDownList'
$modelBox.DropDownWidth = 780
$modelBox.Location = New-Object System.Drawing.Point(32, 187)
$modelBox.Size = New-Object System.Drawing.Size(540, 32)
$modelBox.BackColor = [System.Drawing.Color]::FromArgb(38, 43, 54)
$modelBox.ForeColor = [System.Drawing.Color]::White
foreach ($model in $script:Models) {
    [void]$modelBox.Items.Add("$($model.Tag)  ·  $($model.Size)  ·  $($model.Label)  ·  ОЗУ $($model.Ram)+ ГБ")
}
$recommended = 0
for ($i = 0; $i -lt $script:Models.Count; $i++) {
    if ($script:PhysicalRamGb -ge $script:Models[$i].Ram -and $script:Models[$i].Recommended) { $recommended = $i }
}
$modelBox.SelectedIndex = $recommended
$form.Controls.Add($modelBox)

$desktopCheck = New-Object System.Windows.Forms.CheckBox
$desktopCheck.Text = 'Создать ярлык на рабочем столе'
$desktopCheck.Checked = $true
$desktopCheck.Location = New-Object System.Drawing.Point(34, 240)
$desktopCheck.Size = New-Object System.Drawing.Size(285, 28)
$form.Controls.Add($desktopCheck)

$startCheck = New-Object System.Windows.Forms.CheckBox
$startCheck.Text = 'Добавить ярлык в меню «Пуск»'
$startCheck.Checked = $true
$startCheck.Location = New-Object System.Drawing.Point(34, 273)
$startCheck.Size = New-Object System.Drawing.Size(320, 28)
$form.Controls.Add($startCheck)

$taskbarCheck = New-Object System.Windows.Forms.CheckBox
$taskbarCheck.Text = 'Открыть папку ярлыка для закрепления на панели задач'
$taskbarCheck.Checked = $false
$taskbarCheck.Location = New-Object System.Drawing.Point(34, 306)
$taskbarCheck.Size = New-Object System.Drawing.Size(510, 28)
$form.Controls.Add($taskbarCheck)

$progress = New-Object System.Windows.Forms.ProgressBar
$progress.Location = New-Object System.Drawing.Point(32, 367)
$progress.Size = New-Object System.Drawing.Size(540, 20)
$progress.Style = 'Continuous'
$progress.Minimum = 0
$progress.Maximum = 100
$form.Controls.Add($progress)
$script:progress = $progress

$script:statusLabel = New-Object System.Windows.Forms.Label
$script:statusLabel.Text = 'Готово к установке.'
$script:statusLabel.Location = New-Object System.Drawing.Point(32, 395)
$script:statusLabel.Size = New-Object System.Drawing.Size(540, 26)
$script:statusLabel.ForeColor = [System.Drawing.Color]::FromArgb(190, 197, 211)
$form.Controls.Add($script:statusLabel)

$installButton = New-Object System.Windows.Forms.Button
$installButton.Text = 'Установить'
$installButton.Location = New-Object System.Drawing.Point(415, 442)
$installButton.Size = New-Object System.Drawing.Size(157, 42)
$installButton.FlatStyle = 'Flat'
$installButton.BackColor = [System.Drawing.Color]::FromArgb(116, 87, 255)
$installButton.ForeColor = [System.Drawing.Color]::White
$form.Controls.Add($installButton)

$credits = New-Object System.Windows.Forms.LinkLabel
$credits.Text = 'Автор скрипта: Dimobox  ·  Telegram  ·  YouTube  ·  Boosty'
$credits.LinkColor = [System.Drawing.Color]::FromArgb(159, 146, 255)
$credits.ActiveLinkColor = [System.Drawing.Color]::White
$credits.Location = New-Object System.Drawing.Point(32, 501)
$credits.Size = New-Object System.Drawing.Size(545, 24)
$form.Controls.Add($credits)
$credits.Add_LinkClicked({
    Start-Process 'https://t.me/dimobox_official'
    Start-Process 'https://youtube.com/@dimabox_tests?si=kAxgWQBDacU2y_Vq'
    Start-Process 'https://boosty.to/dimobox'
})

function Update-InstallProgress([int]$Value, [string]$Text) {
    $script:progress.Value = [math]::Max($script:progress.Minimum, [math]::Min($script:progress.Maximum, $Value))
    Set-Status $Text
    [System.Windows.Forms.Application]::DoEvents()
}

function Wait-ForSetupProcess($Process, [string]$StatusText) {
    while (-not $Process.HasExited) {
        Update-InstallProgress $script:progress.Value $StatusText
        Start-Sleep -Milliseconds 200
        $Process.Refresh()
    }
    $Process.Refresh()
    return $Process.ExitCode
}

function Test-OllamaModelInstalled([string]$Name) {
    $tags = Invoke-RestMethod -Uri 'http://127.0.0.1:11434/api/tags' -TimeoutSec 5
    foreach ($entry in $tags.models) {
        $installedName = [string]$entry.name
        if ($installedName -ieq $Name -or $installedName -ieq "$Name`:latest") {
            return $true
        }
    }
    return $false
}

function Test-OllamaChatProfile([string]$Name, [string]$BaseModel) {
    try {
        $body = ConvertTo-Json -Compress @{ name = $Name }
        $profile = Invoke-RestMethod -Method Post -Uri 'http://127.0.0.1:11434/api/show' -ContentType 'application/json' -Body $body -TimeoutSec 10
        return ([string]$profile.details.parent_model -ieq $BaseModel)
    } catch { return $false }
}

function Install-SelectedModel([object]$model) {
    Write-SetupLog "Starting setup. RAM=$script:PhysicalRamGb GB; model=$($model.Tag)."
    $exe = Find-Ollama
    if (-not $exe) {
        Write-SetupLog 'Downloading official Ollama installer.'
        Update-InstallProgress 1 'Загружаю официальный установщик Ollama…'
        $setup = Join-Path $env:TEMP 'OllamaSetup-Dimobox.exe'
        $url = 'https://ollama.com/download/OllamaSetup.exe'
        $request = [System.Net.HttpWebRequest]::Create($url)
        $request.UserAgent = 'Dimobox-Ollama-Setup'
        $request.Timeout = 30000
        $request.ReadWriteTimeout = 30000
        $response = $request.GetResponse()
        try {
            $total = $response.ContentLength
            $inputStream = $response.GetResponseStream()
            $outputStream = [System.IO.File]::Open($setup, [System.IO.FileMode]::Create)
            try {
                $buffer = New-Object byte[] 65536
                $read = 0
                $received = [int64]0
                while (($read = $inputStream.Read($buffer, 0, $buffer.Length)) -gt 0) {
                    $outputStream.Write($buffer, 0, $read)
                    $received += $read
                    if ($total -gt 0) {
                        $percent = [math]::Min(25, [math]::Floor(($received / $total) * 25))
                        Update-InstallProgress ([int]$percent) "Загружаю Ollama… $([math]::Floor(($received / $total) * 100))%"
                    }
                }
            } finally { $outputStream.Dispose(); $inputStream.Dispose() }
        } finally { $response.Dispose() }
        $signature = Get-AuthenticodeSignature -FilePath $setup
        if ($signature.Status -ne 'Valid' -or $signature.SignerCertificate.Subject -notmatch 'Ollama') {
            Remove-Item -LiteralPath $setup -Force -ErrorAction SilentlyContinue
            throw 'Не удалось подтвердить подпись официального установщика Ollama. Файл удалён.'
        }
        Write-SetupLog "Ollama installer signature verified: $($signature.SignerCertificate.Subject)."
        Update-InstallProgress 26 'Запускаю официальный установщик Ollama…'
        $process = Start-Process -FilePath $setup -PassThru
        $exitCode = Wait-ForSetupProcess $process 'Устанавливаю Ollama…'
        if ($exitCode -ne 0) { throw "Установщик Ollama завершился с кодом $exitCode." }
        Write-SetupLog "Ollama installer exit code: $exitCode."
        Remove-Item -LiteralPath $setup -Force -ErrorAction SilentlyContinue
    }

    $exe = Find-Ollama
    if (-not $exe) { throw 'Не удалось найти ollama.exe после установки. Перезапустите установщик или войдите в Windows заново.' }
    $script:OllamaExe = $exe
    Update-InstallProgress 30 'Ожидаю запуск Ollama…'
    $ready = $false
    for ($attempt = 0; $attempt -lt 24; $attempt++) {
        try {
            $null = Invoke-RestMethod -Uri 'http://127.0.0.1:11434/api/tags' -TimeoutSec 2
            $ready = $true
            break
        } catch { [System.Windows.Forms.Application]::DoEvents(); Start-Sleep -Seconds 2 }
    }
    if (-not $ready) {
        Start-Process -FilePath $exe -ArgumentList 'serve' -WindowStyle Hidden
        for ($attempt = 0; $attempt -lt 20; $attempt++) {
            try { $null = Invoke-RestMethod -Uri 'http://127.0.0.1:11434/api/tags' -TimeoutSec 2; $ready = $true; break }
            catch { [System.Windows.Forms.Application]::DoEvents(); Start-Sleep -Seconds 2 }
        }
    }
    if (-not $ready) { throw 'Служба Ollama не запустилась. Проверьте, не занят ли порт 11434.' }

    if (Test-OllamaModelInstalled $model.Tag) {
        Write-SetupLog "Model already installed: $($model.Tag). Skipping download."
        Update-InstallProgress 98 "Модель $($model.Tag) уже установлена. Повторно не скачиваю."
    } else {
        Write-SetupLog "Ollama API is ready. Pulling $($model.Tag)."
        Update-InstallProgress 32 "Скачиваю модель $($model.Tag)…"
        $http = New-Object System.Net.Http.HttpClient
        $body = ConvertTo-Json -Compress @{ name = $model.Tag; stream = $true }
        $content = New-Object System.Net.Http.StringContent($body, [System.Text.Encoding]::UTF8, 'application/json')
        $pullRequest = New-Object System.Net.Http.HttpRequestMessage([System.Net.Http.HttpMethod]::Post, 'http://127.0.0.1:11434/api/pull')
        $pullRequest.Content = $content
        try {
            $response = $http.SendAsync($pullRequest, [System.Net.Http.HttpCompletionOption]::ResponseHeadersRead).GetAwaiter().GetResult()
            $null = $response.EnsureSuccessStatusCode()
            $stream = $response.Content.ReadAsStreamAsync().GetAwaiter().GetResult()
            $reader = New-Object System.IO.StreamReader($stream)
            try {
                while (-not $reader.EndOfStream) {
                    [System.Windows.Forms.Application]::DoEvents()
                    $line = $reader.ReadLine()
                    if (-not $line) { continue }
                    $item = $line | ConvertFrom-Json
                    $pct = 32
                    $detail = $item.status
                    if ($item.total -and $item.completed) {
                        $pct = 32 + [int][math]::Floor(66 * ([double]$item.completed / [double]$item.total))
                        $doneGb = [math]::Round(([double]$item.completed / 1GB), 2)
                        $totalGb = [math]::Round(([double]$item.total / 1GB), 2)
                        $detail = "Скачиваю модель $($model.Tag)… $doneGb / $totalGb ГБ"
                    }
                    Update-InstallProgress ([math]::Min(98, $pct)) $detail
                    if ($item.error) { throw $item.error }
                }
            } finally { $reader.Dispose() }
        } finally { $pullRequest.Dispose(); $http.Dispose() }
        Write-SetupLog "Model pull completed: $($model.Tag)."
    }
    Write-SetupLog "Creating chat profile $script:ChatModel from $($model.Tag)."
    Update-InstallProgress 99 'Настраиваю мультиязычный чат…'
    $modelfile = Join-Path $env:TEMP 'DimoboxAssistant.Modelfile'
    $modelDefinition = @"
FROM $($model.Tag)
SYSTEM """You are a helpful multilingual assistant. Understand the user's message and reply in the same language unless they ask for another language. Be clear, accurate, and concise. If the language is unclear, ask a short clarifying question."""
"@
    [System.IO.File]::WriteAllText($modelfile, $modelDefinition, (New-Object System.Text.UTF8Encoding($false)))
    try {
        $create = Start-Process -FilePath $exe -ArgumentList @('create', $script:ChatModel, '-f', "`"$modelfile`"") -PassThru -NoNewWindow
        $createExitCode = Wait-ForSetupProcess $create 'Настраиваю мультиязычный чат…'
        if (-not (Test-OllamaChatProfile $script:ChatModel $model.Tag)) {
            throw "Не удалось подтвердить профиль чата на модели $($model.Tag) (код процесса: $createExitCode). Проверьте свободное место и журнал установки."
        }
        Write-SetupLog "Ollama create process exit code: $createExitCode; profile and base model verified through the local API."
    } finally { Remove-Item -LiteralPath $modelfile -Force -ErrorAction SilentlyContinue }
    Write-SetupLog "Chat profile created: $script:ChatModel."
    return [pscustomobject]@{ Tag=$model.Tag; ChatModel=$script:ChatModel }
}

function Complete-Installation([object]$Result) {
    $script:progress.Value = 100
    Set-Status "Готово. Чат настроен на $($Result.ChatModel)."
    $desktop = [Environment]::GetFolderPath('Desktop')
    $programs = [Environment]::GetFolderPath('Programs')
    $shortcutName = 'Dimobox Ollama.lnk'
    if ($desktopCheck.Checked) { New-OllamaShortcut (Join-Path $desktop $shortcutName) $Result.ChatModel 'Открыть мультиязычный чат Ollama' }
    if ($startCheck.Checked) {
        $folder = Join-Path $programs 'Dimobox Ollama'
        New-Item -ItemType Directory -Path $folder -Force | Out-Null
        New-OllamaShortcut (Join-Path $folder $shortcutName) $Result.ChatModel 'Открыть мультиязычный чат Ollama'
    }
    if ($taskbarCheck.Checked) {
        $path = if ($startCheck.Checked) { Join-Path (Join-Path $programs 'Dimobox Ollama') $shortcutName } else { Join-Path $desktop $shortcutName }
        if (-not (Test-Path -LiteralPath $path)) {
            $taskbarFolder = Join-Path $programs 'Dimobox Ollama'
            New-Item -ItemType Directory -Path $taskbarFolder -Force | Out-Null
            $path = Join-Path $taskbarFolder $shortcutName
            New-OllamaShortcut $path $Result.ChatModel 'Открыть мультиязычный чат Ollama'
        }
        if (Test-Path -LiteralPath $path) {
            Start-Process explorer.exe -ArgumentList "/select,`"$path`""
            [System.Windows.Forms.MessageBox]::Show('Ярлык выделен в Проводнике. Щёлкните по нему правой кнопкой и выберите «Закрепить на панели задач» (если этот пункт доступен в вашей версии Windows).', 'Закрепление ярлыка') | Out-Null
        }
    }
    Set-Status "Готово. Открываю мультиязычный чат $($Result.ChatModel)…"
    $null = Start-Process -FilePath $script:OllamaExe -ArgumentList "run $($Result.ChatModel)"
}

$installButton.Add_Click({
    $selected = $script:Models[$modelBox.SelectedIndex]
    try { [System.IO.File]::WriteAllText($script:LogPath, "Dimobox Ollama Setup`r`n", (New-Object System.Text.UTF8Encoding($false))) } catch { }
    $installButton.Enabled = $false
    $progress.Value = 0
    Set-Status "Подготовка загрузки модели $($selected.Tag)…"
    [System.Windows.Forms.Application]::DoEvents()
    try {
        $result = Install-SelectedModel $selected
        Complete-Installation $result
        Write-SetupLog 'Setup completed successfully.'
    } catch {
        $exception = $_.Exception
        $message = [string]$exception.Message
        $details = [string]$exception.ToString()
        if ([string]::IsNullOrWhiteSpace($message)) { $message = ($details -split "`r?`n")[0] }
        Write-SetupLog "SETUP FAILED: $message"
        Write-SetupLog $details
        Set-Status "Ошибка: $message"
        $dialogText = "$message`r`n`r`nПодробный журнал: $script:LogPath"
        [System.Windows.Forms.MessageBox]::Show([string]$dialogText, 'Ошибка установки') | Out-Null
    } finally {
        $installButton.Enabled = $true
    }
})

[void]$form.ShowDialog()
