$ErrorActionPreference = 'Stop'
Add-Type -AssemblyName System.Windows.Forms
Add-Type -AssemblyName System.Drawing
Add-Type -AssemblyName System.Net.Http
[System.Windows.Forms.Application]::EnableVisualStyles()

$script:ApiRoot = 'http://127.0.0.1:11434'
$script:OllamaExe = Join-Path $env:LOCALAPPDATA 'Programs\Ollama\ollama.exe'
$script:ChatScript = Join-Path $PSScriptRoot 'Dimobox-Ollama-Chat.ps1'
$script:SettingsPath = Join-Path $env:LOCALAPPDATA 'Dimobox Ollama\settings.json'
$script:Catalog = @(
    [pscustomobject]@{Tag='qwen3.5:0.8b'; Size='1,3 ГБ'; Ram='6+'; Display='qwen3.5:0.8b  |  1,3 ГБ  |  ОЗУ 6+'},
    [pscustomobject]@{Tag='deepseek-r1:1.5b'; Size='1,1 ГБ'; Ram='6+'; Display='deepseek-r1:1.5b  |  1,1 ГБ  |  ОЗУ 6+'},
    [pscustomobject]@{Tag='qwen3.5:2b'; Size='3,1 ГБ'; Ram='8+'; Display='qwen3.5:2b  |  3,1 ГБ  |  ОЗУ 8+'},
    [pscustomobject]@{Tag='gemma4:e2b'; Size='4,6–7,5 ГБ'; Ram='12+'; Display='gemma4:e2b  |  4,6–7,5 ГБ  |  ОЗУ 12+'},
    [pscustomobject]@{Tag='qwen3.5:4b'; Size='4 ГБ'; Ram='12+'; Display='qwen3.5:4b  |  4 ГБ  |  ОЗУ 12+'},
    [pscustomobject]@{Tag='deepseek-r1:7b'; Size='4,7 ГБ'; Ram='12+'; Display='deepseek-r1:7b  |  4,7 ГБ  |  ОЗУ 12+'},
    [pscustomobject]@{Tag='deepseek-r1:8b'; Size='5,2 ГБ'; Ram='16+'; Display='deepseek-r1:8b  |  5,2 ГБ  |  ОЗУ 16+'},
    [pscustomobject]@{Tag='gemma4:e4b'; Size='6,6–9,5 ГБ'; Ram='16+'; Display='gemma4:e4b  |  6,6–9,5 ГБ  |  ОЗУ 16+'},
    [pscustomobject]@{Tag='qwen3.5:9b'; Size='7,6 ГБ'; Ram='20+'; Display='qwen3.5:9b  |  7,6 ГБ  |  ОЗУ 20+'},
    [pscustomobject]@{Tag='phi4:14b'; Size='9,1 ГБ'; Ram='20+'; Display='phi4:14b  |  9,1 ГБ  |  ОЗУ 20+'},
    [pscustomobject]@{Tag='gemma4:12b'; Size='8 ГБ'; Ram='24+'; Display='gemma4:12b  |  8 ГБ  |  ОЗУ 24+'},
    [pscustomobject]@{Tag='deepseek-r1:14b'; Size='9 ГБ'; Ram='24+'; Display='deepseek-r1:14b  |  9 ГБ  |  ОЗУ 24+'},
    [pscustomobject]@{Tag='gpt-oss:20b'; Size='14 ГБ'; Ram='32+'; Display='gpt-oss:20b  |  14 ГБ  |  ОЗУ 32+'},
    [pscustomobject]@{Tag='mistral-small3.2:24b'; Size='15 ГБ'; Ram='32+'; Display='mistral-small3.2:24b  |  15 ГБ  |  ОЗУ 32+'},
    [pscustomobject]@{Tag='qwen3-coder:30b'; Size='19 ГБ'; Ram='32+'; Display='qwen3-coder:30b  |  19 ГБ  |  ОЗУ 32+'},
    [pscustomobject]@{Tag='qwen3.5:27b'; Size='20 ГБ'; Ram='32+'; Display='qwen3.5:27b  |  20 ГБ  |  ОЗУ 32+'},
    [pscustomobject]@{Tag='gemma4:26b'; Size='16–19 ГБ'; Ram='40+'; Display='gemma4:26b  |  16–19 ГБ  |  ОЗУ 40+'},
    [pscustomobject]@{Tag='qwen3.5:35b'; Size='22 ГБ'; Ram='40+'; Display='qwen3.5:35b  |  22 ГБ  |  ОЗУ 40+'}
)

$form = New-Object System.Windows.Forms.Form
$form.Text = 'Dimobox Oolama Manager'
$form.Size = New-Object System.Drawing.Size(760, 650)
$form.MinimumSize = New-Object System.Drawing.Size(760, 650)
$form.StartPosition = 'CenterScreen'
$form.Font = New-Object System.Drawing.Font('Segoe UI', 10)
$form.BackColor = [System.Drawing.Color]::FromArgb(24, 27, 35)
$form.ForeColor = [System.Drawing.Color]::White
$iconPath = Join-Path $PSScriptRoot 'Dimobox-Ollama.ico'
if (Test-Path -LiteralPath $iconPath) { $form.Icon = [System.Drawing.Icon]::ExtractAssociatedIcon($iconPath) }

$title = New-Object System.Windows.Forms.Label
$title.Text = 'Dimobox Oolama Manager'
$title.Font = New-Object System.Drawing.Font('Segoe UI Semibold', 20)
$title.Location = New-Object System.Drawing.Point(24, 14)
$title.Size = New-Object System.Drawing.Size(680, 38)
$form.Controls.Add($title)

$tabs = New-Object System.Windows.Forms.TabControl
$tabs.Location = New-Object System.Drawing.Point(24, 60)
$tabs.Size = New-Object System.Drawing.Size(696, 480)
$tabs.Anchor = 'Top,Bottom,Left,Right'
$form.Controls.Add($tabs)

$installedPage = New-Object System.Windows.Forms.TabPage
$installedPage.Text = 'Установленные'
$tabs.TabPages.Add($installedPage)
$catalogPage = New-Object System.Windows.Forms.TabPage
$catalogPage.Text = 'Установить'
$tabs.TabPages.Add($catalogPage)
$permissionsPage = New-Object System.Windows.Forms.TabPage
$permissionsPage.Text = 'Разрешения'
$tabs.TabPages.Add($permissionsPage)

foreach ($page in @($installedPage, $catalogPage, $permissionsPage)) {
    $page.UseVisualStyleBackColor = $false
    $page.BackColor = [System.Drawing.Color]::FromArgb(24, 27, 35)
    $page.ForeColor = [System.Drawing.Color]::White
}

$installedList = New-Object System.Windows.Forms.ListBox
$installedList.Location = New-Object System.Drawing.Point(14, 14)
$installedList.Size = New-Object System.Drawing.Size(650, 330)
$installedList.Anchor = 'Top,Bottom,Left,Right'
$installedList.BackColor = [System.Drawing.Color]::FromArgb(38, 43, 54)
$installedList.ForeColor = [System.Drawing.Color]::White
$installedList.DisplayMember = 'Display'
$installedPage.Controls.Add($installedList)

$refreshButton = New-Object System.Windows.Forms.Button
$refreshButton.Text = 'Обновить список'
$refreshButton.Location = New-Object System.Drawing.Point(14, 358)
$refreshButton.Size = New-Object System.Drawing.Size(150, 36)
$installedPage.Controls.Add($refreshButton)
$openButton = New-Object System.Windows.Forms.Button
$openButton.Text = 'Открыть чат'
$openButton.Location = New-Object System.Drawing.Point(390, 358)
$openButton.Size = New-Object System.Drawing.Size(130, 36)
$installedPage.Controls.Add($openButton)
$deleteButton = New-Object System.Windows.Forms.Button
$deleteButton.Text = 'Удалить выбранное'
$deleteButton.Location = New-Object System.Drawing.Point(530, 358)
$deleteButton.Size = New-Object System.Drawing.Size(134, 36)
$installedPage.Controls.Add($deleteButton)

$catalogLabel = New-Object System.Windows.Forms.Label
$catalogLabel.Text = 'Отметьте одну или несколько моделей. Можно также ввести тег из каталога Ollama.'
$catalogLabel.Location = New-Object System.Drawing.Point(14, 12)
$catalogLabel.Size = New-Object System.Drawing.Size(650, 28)
$catalogPage.Controls.Add($catalogLabel)
$catalogList = New-Object System.Windows.Forms.CheckedListBox
$catalogList.CheckOnClick = $true
$catalogList.IntegralHeight = $false
$catalogList.HorizontalScrollbar = $true
$catalogList.Location = New-Object System.Drawing.Point(14, 43)
$catalogList.Size = New-Object System.Drawing.Size(650, 270)
$catalogList.Anchor = 'Top,Bottom,Left,Right'
$catalogList.BackColor = [System.Drawing.Color]::FromArgb(38, 43, 54)
$catalogList.ForeColor = [System.Drawing.Color]::White
foreach ($item in $script:Catalog) { [void]$catalogList.Items.Add($item.Display) }
$catalogPage.Controls.Add($catalogList)
$customLabel = New-Object System.Windows.Forms.Label
$customLabel.Text = 'Свой тег:'
$customLabel.Location = New-Object System.Drawing.Point(14, 322)
$customLabel.Size = New-Object System.Drawing.Size(85, 25)
$catalogPage.Controls.Add($customLabel)
$customTag = New-Object System.Windows.Forms.TextBox
$customTag.Location = New-Object System.Drawing.Point(100, 319)
$customTag.Size = New-Object System.Drawing.Size(360, 28)
$customTag.BackColor = [System.Drawing.Color]::FromArgb(38, 43, 54)
$customTag.ForeColor = [System.Drawing.Color]::White
$catalogPage.Controls.Add($customTag)
$installButton = New-Object System.Windows.Forms.Button
$installButton.Text = 'Скачать и подготовить'
$installButton.Location = New-Object System.Drawing.Point(470, 316)
$installButton.Size = New-Object System.Drawing.Size(194, 34)
$catalogPage.Controls.Add($installButton)
$installProgress = New-Object System.Windows.Forms.ProgressBar
$installProgress.Location = New-Object System.Drawing.Point(14, 365)
$installProgress.Size = New-Object System.Drawing.Size(650, 18)
$installProgress.Anchor = 'Bottom,Left,Right'
$installPageProgress = $installProgress
$catalogPage.Controls.Add($installProgress)
$installStatus = New-Object System.Windows.Forms.Label
$installStatus.Text = 'Модели хранятся локально. Другие модели останутся установленными.'
$installStatus.Location = New-Object System.Drawing.Point(14, 388)
$installStatus.Size = New-Object System.Drawing.Size(650, 38)
$installStatus.Anchor = 'Bottom,Left,Right'
$catalogPage.Controls.Add($installStatus)

$folderCheck = New-Object System.Windows.Forms.CheckBox
$folderCheck.Text = 'Постоянно разрешать чату читать текстовые файлы из выбранной папки'
$folderCheck.Location = New-Object System.Drawing.Point(16, 20)
$folderCheck.Size = New-Object System.Drawing.Size(630, 30)
$permissionsPage.Controls.Add($folderCheck)
$folderText = New-Object System.Windows.Forms.TextBox
$folderText.Location = New-Object System.Drawing.Point(16, 57)
$folderText.Size = New-Object System.Drawing.Size(520, 28)
$folderText.BackColor = [System.Drawing.Color]::FromArgb(38, 43, 54)
$folderText.ForeColor = [System.Drawing.Color]::White
$permissionsPage.Controls.Add($folderText)
$browseFolderButton = New-Object System.Windows.Forms.Button
$browseFolderButton.Text = 'Выбрать папку'
$browseFolderButton.Location = New-Object System.Drawing.Point(548, 54)
$browseFolderButton.Size = New-Object System.Drawing.Size(116, 34)
$permissionsPage.Controls.Add($browseFolderButton)
$internetCheck = New-Object System.Windows.Forms.CheckBox
$internetCheck.Text = 'Постоянно разрешать открывать веб-страницы по команде /url'
$internetCheck.Location = New-Object System.Drawing.Point(16, 112)
$internetCheck.Size = New-Object System.Drawing.Size(630, 30)
$permissionsPage.Controls.Add($internetCheck)
$permissionNote = New-Object System.Windows.Forms.Label
$permissionNote.Text = 'Чат читает до 12 текстовых файлов из выбранной папки (не более 100 КБ на файл; короткие фрагменты). Интернет разрешает открыть только HTTPS-ссылку, которую вы сами укажете командой /url. Разрешения сохраняются на этом компьютере.'
$permissionNote.Location = New-Object System.Drawing.Point(16, 156)
$permissionNote.Size = New-Object System.Drawing.Size(640, 90)
$permissionsPage.Controls.Add($permissionNote)
$savePermissionsButton = New-Object System.Windows.Forms.Button
$savePermissionsButton.Text = 'Сохранить разрешения'
$savePermissionsButton.Location = New-Object System.Drawing.Point(16, 265)
$savePermissionsButton.Size = New-Object System.Drawing.Size(190, 38)
$permissionsPage.Controls.Add($savePermissionsButton)
$permissionsStatus = New-Object System.Windows.Forms.Label
$permissionsStatus.Text = ''
$permissionsStatus.Location = New-Object System.Drawing.Point(16, 313)
$permissionsStatus.Size = New-Object System.Drawing.Size(640, 45)
$permissionsPage.Controls.Add($permissionsStatus)

$authorLabel = New-Object System.Windows.Forms.Label
$authorLabel.Text = 'Автор: Dimobox'
$authorLabel.Location = New-Object System.Drawing.Point(24, 550)
$authorLabel.Size = New-Object System.Drawing.Size(120, 25)
$form.Controls.Add($authorLabel)
$links = @(
    @{Text='Telegram'; Url='https://t.me/dimobox_official'},
    @{Text='YouTube'; Url='https://youtube.com/@dimabox_tests?si=kAxgWQBDacU2y_Vq'},
    @{Text='Boosty'; Url='https://boosty.to/dimobox'}
)
$linkX = 150
foreach ($link in $links) {
    $linkLabel = New-Object System.Windows.Forms.LinkLabel
    $linkLabel.Text = $link.Text
    $linkLabel.LinkColor = [System.Drawing.Color]::FromArgb(159, 146, 255)
    $linkLabel.ActiveLinkColor = [System.Drawing.Color]::White
    $linkLabel.Location = New-Object System.Drawing.Point($linkX, 550)
    $linkLabel.Size = New-Object System.Drawing.Size(90, 25)
    $linkUrl = $link.Url
    $linkLabel.Add_LinkClicked({ Start-Process $linkUrl }.GetNewClosure())
    $form.Controls.Add($linkLabel)
    $linkX += 95
}

function Set-ManagerStatus([string]$Text) {
    $installStatus.Text = $Text
    [System.Windows.Forms.Application]::DoEvents()
}

function Ensure-OllamaApi {
    try { $null = Invoke-RestMethod -Uri "$script:ApiRoot/api/tags" -TimeoutSec 2; return } catch { }
    if (-not (Test-Path -LiteralPath $script:OllamaExe)) { throw 'Ollama не найдена. Сначала установите Ollama.' }
    Start-Process -FilePath $script:OllamaExe -ArgumentList 'serve' -WindowStyle Hidden | Out-Null
    for ($i = 0; $i -lt 20; $i++) {
        [System.Windows.Forms.Application]::DoEvents()
        try { $null = Invoke-RestMethod -Uri "$script:ApiRoot/api/tags" -TimeoutSec 2; return } catch { Start-Sleep -Milliseconds 500 }
    }
    throw 'Не удалось подключиться к локальной службе Ollama.'
}

function Get-InstalledOllamaModels {
    Ensure-OllamaApi
    $tags = Invoke-RestMethod -Uri "$script:ApiRoot/api/tags" -TimeoutSec 10
    $items = New-Object System.Collections.Generic.List[object]
    foreach ($entry in $tags.models) {
        $name = [string]$entry.name
        $base = ''
        try {
            $body = ConvertTo-Json -Compress @{name=$name}
            $details = Invoke-RestMethod -Method Post -Uri "$script:ApiRoot/api/show" -ContentType 'application/json' -Body $body -TimeoutSec 10
            $base = [string]$details.details.parent_model
        } catch { }
        $display = if ($base) { "$name  |  базовая модель: $base" } else { $name }
        $items.Add([pscustomobject]@{Name=$name; Parent=$base; Display=$display})
    }
    return $items.ToArray()
}

function Refresh-InstalledList {
    $selectedName = if ($installedList.SelectedItem) { $installedList.SelectedItem.Name } else { $null }
    try {
        $installedList.BeginUpdate()
        $installedList.Items.Clear()
        foreach ($item in (Get-InstalledOllamaModels)) { [void]$installedList.Items.Add($item) }
        if ($selectedName) {
            for ($i = 0; $i -lt $installedList.Items.Count; $i++) {
                if ($installedList.Items[$i].Name -eq $selectedName) { $installedList.SelectedIndex = $i; break }
            }
        }
        $installedList.EndUpdate()
    } catch {
        $installedList.EndUpdate()
        [System.Windows.Forms.MessageBox]::Show($_.Exception.Message, 'Dimobox Oolama Manager') | Out-Null
    }
}

function Get-ChatProfileName([string]$Tag) { return ('dimobox-' + ($Tag.ToLowerInvariant() -replace '[^a-z0-9._-]', '-')) }

function Pull-Model([string]$Tag, [int]$Index, [int]$Count) {
    $client = New-Object System.Net.Http.HttpClient
    $client.Timeout = [TimeSpan]::FromHours(4)
    $request = $null
    $response = $null
    $reader = $null
    try {
        $payload = ConvertTo-Json -Compress @{model=$Tag; name=$Tag; stream=$true}
        $content = New-Object System.Net.Http.StringContent($payload, [System.Text.Encoding]::UTF8, 'application/json')
        $request = New-Object System.Net.Http.HttpRequestMessage([System.Net.Http.HttpMethod]::Post, "$script:ApiRoot/api/pull")
        $request.Content = $content
        $response = $client.SendAsync($request, [System.Net.Http.HttpCompletionOption]::ResponseHeadersRead).GetAwaiter().GetResult()
        $null = $response.EnsureSuccessStatusCode()
        $stream = $response.Content.ReadAsStreamAsync().GetAwaiter().GetResult()
        $reader = New-Object System.IO.StreamReader($stream, [System.Text.Encoding]::UTF8)
        while (-not $reader.EndOfStream) {
            [System.Windows.Forms.Application]::DoEvents()
            $line = $reader.ReadLine()
            if (-not $line) { continue }
            $item = $line | ConvertFrom-Json
            if ($item.error) { throw [string]$item.error }
            $modelProgress = 0
            if ($item.total -and $item.completed) { $modelProgress = [int](100 * ([double]$item.completed / [double]$item.total)) }
            $installProgress.Value = [math]::Max(0, [math]::Min(100, [int](100 * (($Index + ($modelProgress / 100.0)) / $Count))))
            if ($item.total -and $item.completed) {
                $doneGb = [math]::Round(([double]$item.completed / 1GB), 2)
                $totalGb = [math]::Round(([double]$item.total / 1GB), 2)
                Set-ManagerStatus "Загружаю $Tag ($($Index + 1) из $Count): $doneGb / $totalGb ГБ"
            } else { Set-ManagerStatus "Загружаю $Tag ($($Index + 1) из $Count): $($item.status)" }
        }
    } finally {
        if ($reader) { $reader.Dispose() }
        if ($response) { $response.Dispose() }
        if ($request) { $request.Dispose() }
        $client.Dispose()
    }
}

function Create-ChatProfile([string]$Tag) {
    $profileName = Get-ChatProfileName $Tag
    $modelfile = Join-Path $env:TEMP "Dimobox-$profileName.Modelfile"
    $definition = @"
FROM $Tag
SYSTEM """You are a helpful multilingual assistant. Reply in the user's language. Be direct and concise. Do not output private reasoning, long internal monologues, or emojis. For a greeting, greet briefly."""
"@
    [System.IO.File]::WriteAllText($modelfile, $definition, (New-Object System.Text.UTF8Encoding($false)))
    try {
        Set-ManagerStatus "Подготавливаю чат для $Tag..."
        $process = Start-Process -FilePath $script:OllamaExe -ArgumentList @('create', $profileName, '-f', "`"$modelfile`"") -PassThru -NoNewWindow
        while (-not $process.HasExited) { [System.Windows.Forms.Application]::DoEvents(); Start-Sleep -Milliseconds 150; $process.Refresh() }
        $body = ConvertTo-Json -Compress @{name=$profileName}
        $profile = Invoke-RestMethod -Method Post -Uri "$script:ApiRoot/api/show" -ContentType 'application/json' -Body $body -TimeoutSec 10
        if ([string]$profile.details.parent_model -ine $Tag) { throw "Не удалось подтвердить профиль $profileName." }
    } finally { Remove-Item -LiteralPath $modelfile -Force -ErrorAction SilentlyContinue }
    return $profileName
}

$refreshButton.Add_Click({ Refresh-InstalledList })
$openButton.Add_Click({
    $item = $installedList.SelectedItem
    if (-not $item) { [System.Windows.Forms.MessageBox]::Show('Выберите установленную модель.', 'Чат') | Out-Null; return }
    if (-not (Test-Path -LiteralPath $script:ChatScript)) { [System.Windows.Forms.MessageBox]::Show('Файл чата не найден. Переустановите менеджер.', 'Чат') | Out-Null; return }
    $powershell = Join-Path $env:SystemRoot 'System32\WindowsPowerShell\v1.0\powershell.exe'
    Start-Process -FilePath $powershell -ArgumentList "-NoProfile -ExecutionPolicy Bypass -File `"$script:ChatScript`" -Model $($item.Name)" | Out-Null
})
$deleteButton.Add_Click({
    $item = $installedList.SelectedItem
    if (-not $item) { [System.Windows.Forms.MessageBox]::Show('Выберите точную модель или профиль для удаления.', 'Удаление') | Out-Null; return }
    $answer = [System.Windows.Forms.MessageBox]::Show("Удалить из Ollama только '$($item.Name)'? Это может освободить место на диске.", 'Подтверждение удаления', [System.Windows.Forms.MessageBoxButtons]::YesNo, [System.Windows.Forms.MessageBoxIcon]::Warning)
    if ($answer -ne [System.Windows.Forms.DialogResult]::Yes) { return }
    try {
        $body = ConvertTo-Json -Compress @{model=$item.Name}
        $null = Invoke-RestMethod -Method Delete -Uri "$script:ApiRoot/api/delete" -ContentType 'application/json' -Body $body -TimeoutSec 30
        Refresh-InstalledList
    } catch { [System.Windows.Forms.MessageBox]::Show($_.Exception.Message, 'Ошибка удаления') | Out-Null }
})

$installButton.Add_Click({
    $tags = New-Object System.Collections.Generic.List[string]
    foreach ($index in $catalogList.CheckedIndices) { $tags.Add($script:Catalog[[int]$index].Tag) }
    $manual = $customTag.Text.Trim()
    if ($manual) { $tags.Add($manual) }
    $tags = @($tags | Select-Object -Unique)
    if ($tags.Count -eq 0) { [System.Windows.Forms.MessageBox]::Show('Отметьте модель или введите тег, например qwen3.5:4b.', 'Установка модели') | Out-Null; return }
    $installButton.Enabled = $false
    $catalogList.Enabled = $false
    $installProgress.Value = 0
    try {
        Ensure-OllamaApi
        for ($i = 0; $i -lt $tags.Count; $i++) {
            $tag = $tags[$i]
            $null = Pull-Model $tag $i $tags.Count
            $null = Create-ChatProfile $tag
        }
        $installProgress.Value = 100
        Set-ManagerStatus "Готово. Подготовлено моделей: $($tags.Count). Остальные модели сохранены."
        Refresh-InstalledList
        $tabs.SelectedTab = $installedPage
    } catch {
        Set-ManagerStatus "Ошибка: $($_.Exception.Message)"
        [System.Windows.Forms.MessageBox]::Show($_.Exception.Message, 'Ошибка установки') | Out-Null
    } finally {
        $installButton.Enabled = $true
        $catalogList.Enabled = $true
    }
})

$browseFolderButton.Add_Click({
    $dialog = New-Object System.Windows.Forms.FolderBrowserDialog
    $dialog.Description = 'Выберите папку, из которой чат сможет читать текстовые файлы.'
    $dialog.ShowNewFolderButton = $false
    if ($folderText.Text -and (Test-Path -LiteralPath $folderText.Text)) { $dialog.SelectedPath = $folderText.Text }
    if ($dialog.ShowDialog() -eq [System.Windows.Forms.DialogResult]::OK) { $folderText.Text = $dialog.SelectedPath }
    $dialog.Dispose()
})
$savePermissionsButton.Add_Click({
    if ($folderCheck.Checked -and -not (Test-Path -LiteralPath $folderText.Text -PathType Container)) {
        [System.Windows.Forms.MessageBox]::Show('Сначала выберите существующую папку.', 'Разрешение папки') | Out-Null
        return
    }
    $settings = @{
        AllowFolder = [bool]$folderCheck.Checked
        AllowedFolder = if ($folderCheck.Checked) { $folderText.Text.Trim() } else { '' }
        AllowInternet = [bool]$internetCheck.Checked
    }
    $parent = Split-Path -Parent $script:SettingsPath
    New-Item -ItemType Directory -Path $parent -Force | Out-Null
    [System.IO.File]::WriteAllText($script:SettingsPath, ($settings | ConvertTo-Json), (New-Object System.Text.UTF8Encoding($false)))
    $permissionsStatus.Text = 'Настройки сохранены на этом компьютере.'
})

if (Test-Path -LiteralPath $script:SettingsPath) {
    try {
        $settings = Get-Content -LiteralPath $script:SettingsPath -Raw | ConvertFrom-Json
        $folderCheck.Checked = [bool]$settings.AllowFolder
        $folderText.Text = [string]$settings.AllowedFolder
        $internetCheck.Checked = [bool]$settings.AllowInternet
    } catch { }
}

$form.Add_Shown({ Refresh-InstalledList })
[void]$form.ShowDialog()
