# Dimobox Ollama Manager — пользовательские моды / User mods

## Русский

### Установка мода

1. Возьми ссылку на **публичный GitHub-репозиторий** мода и проверь его владельца, историю изменений и исходный код.
2. Убедись, что в корне есть `dimobox-plugin.json`, `LICENSE` и исходный PowerShell-модуль `.psm1`.
3. В менеджере открой вкладку **Моды**, вставь адрес вида `https://github.com/owner/repository` и нажми **Скачать и установить**. Можно также выбрать локальный клон репозитория.
4. Менеджер проверит публичность репозитория, SPDX-лицензию, manifest и наличие исполняемых бинарных файлов. Скопированный мод останется выключенным.
5. Нажми **Анализ ИИ** для дополнительного просмотра локальной моделью, затем вручную проверь результат и исходники.
6. Нажми **Включить / выключить** и подтверди предупреждение. Закрой и заново открой чат, чтобы загрузить мод.

Открытый код, открытая лицензия и анализ ИИ **не доказывают безопасность**. Включённый PowerShell-мод работает с правами текущего пользователя, может менять интерфейс и команды, читать/записывать доступные файлы и обращаться к сети. Устанавливай только исходники, которым доверяешь. Выключение или удаление действует для новых окон чата; уже запущенное окно нужно закрыть.

### Формат мода

`dimobox-plugin.json`:

```json
{
  "name": "Пример мода",
  "version": "1.0.0",
  "description": "Добавляет команду /hello",
  "author": "Имя автора",
  "source": "https://github.com/owner/repository",
  "license": "MIT",
  "entrypoint": "src/Example.psm1"
}
```

GitHub-репозиторий должен быть публичным; поле `license` должно совпасть с распознанной лицензией GitHub и включённым файлом `LICENSE`. Поддерживаются MIT, Apache-2.0, BSD-2/3-Clause, MPL-2.0, GPL-2.0/3.0, LGPL-3.0, ISC и Unlicense. Мод должен содержать исходный `.psm1`; пакеты с `.exe`, `.dll`, `.com`, `.scr` или `.msi` не принимаются.

Entry point экспортирует `Initialize-DimoboxPlugin($Api)`. API версии `1.0` предоставляет `Commands` (словарь slash-команд), `Prompts` (список добавлений к системной инструкции) и `UI` с объектами WinForms: `Form`, `Sidebar`, `Header`, `Transcript`, `Input`, `Bottom`, `ModelBox`, `SendButton`, `ApplyButton`. Изменения интерфейса делаются обычными WinForms-контролами. Команда регистрируется именем без `/`, заголовком и обработчиком, который возвращает строку.

Пример `src/Example.psm1`:

```powershell
function Initialize-DimoboxPlugin($Api) {
    $Api.Prompts.Add('Отвечай с короткими примерами кода.')
    $Api.Commands['hello'] = [pscustomobject]@{
        Title = 'Пример мода'
        Description = 'Проверить мод'
        Handler = { param($Text) "Привет из мода! $Text" }
    }

    $button = New-Object System.Windows.Forms.Button
    $button.Text = 'Кнопка мода'
    $button.Width = 130
    $button.Height = 32
    $button.Add_Click({ [System.Windows.Forms.MessageBox]::Show('Мод работает.') | Out-Null })
    $Api.UI.Bottom.Controls.Add($button)
}

Export-ModuleMember -Function Initialize-DimoboxPlugin
```

Перемести исходники, manifest, `LICENSE` и README в публичный GitHub-репозиторий. Не клади в репозиторий токены, пароли, личные данные, сборки и DLL.

## English

### Installing a mod

1. Get the URL of a **public GitHub repository** and inspect its owner, history, and source code.
2. Confirm that its root contains `dimobox-plugin.json`, `LICENSE`, and a PowerShell source module (`.psm1`).
3. In Manager, open **Mods**, paste a URL such as `https://github.com/owner/repository`, then select **Download and install**. You can also select a local clone.
4. The Manager checks that the repository is public, validates the SPDX license and manifest, and rejects executable binaries. The copied mod stays disabled.
5. Select **AI analysis** for an additional review by your local model, then inspect the source and findings yourself.
6. Select **Enable / disable** and confirm the warning. Restart the chat window to load the mod.

Open source, an open-source license, and AI analysis **do not prove that code is safe**. An enabled PowerShell mod runs with the current user's privileges. It can change the UI and commands, access files available to the user, and use the network. Install only code you trust. Disabling or removing a mod affects new chat windows; close already running windows.

### Mod format

`dimobox-plugin.json`:

```json
{
  "name": "Example Mod",
  "version": "1.0.0",
  "description": "Adds the /hello command",
  "author": "Plugin author",
  "source": "https://github.com/owner/repository",
  "license": "MIT",
  "entrypoint": "src/Example.psm1"
}
```

The GitHub repository must be public, the `license` value must match GitHub's recognized license, and a `LICENSE` file must be present. Supported identifiers include MIT, Apache-2.0, BSD-2/3-Clause, MPL-2.0, GPL-2.0/3.0, LGPL-3.0, ISC, and Unlicense. A mod must include a `.psm1` source module. Packages containing `.exe`, `.dll`, `.com`, `.scr`, or `.msi` files are rejected.

The entry point exports `Initialize-DimoboxPlugin($Api)`. API version `1.0` exposes `Commands` (a slash-command dictionary), `Prompts` (system-prompt additions), and `UI` with WinForms objects: `Form`, `Sidebar`, `Header`, `Transcript`, `Input`, `Bottom`, `ModelBox`, `SendButton`, and `ApplyButton`. Mods can create normal WinForms controls. Register a slash command without the leading `/`, with a title and a handler that returns text.

Example `src/Example.psm1`:

```powershell
function Initialize-DimoboxPlugin($Api) {
    $Api.Prompts.Add('Answer with short code examples.')
    $Api.Commands['hello'] = [pscustomobject]@{
        Title = 'Example mod'
        Description = 'Check the mod'
        Handler = { param($Text) "Hello from a mod! $Text" }
    }

    $button = New-Object System.Windows.Forms.Button
    $button.Text = 'Mod button'
    $button.Width = 130
    $button.Height = 32
    $button.Add_Click({ [System.Windows.Forms.MessageBox]::Show('The mod is running.') | Out-Null })
    $Api.UI.Bottom.Controls.Add($button)
}

Export-ModuleMember -Function Initialize-DimoboxPlugin
```

Publish the source, manifest, `LICENSE`, and README in a public GitHub repository. Do not include tokens, passwords, private data, compiled binaries, or DLLs.

## Языковые плагины / Language plugins

Android: включите JSON-плагин с `type: "language"` и объектом `strings`. Например:

```json
{"name":"spanish_actions","title":"Acciones en español","type":"language","strings":{"quick_actions":"Acciones","quick_action_permissions":"Permisos","new_action":"Nuevo botón","download_action":"Descargar archivo","app_language":"Idioma"}}
```

Android applies these overrides to participating interface labels. Unspecified labels fall back to the selected application language.

Windows: in the existing plugin initializer, set `$Api.Translations['Действия'] = 'Acciones'`. Keys are the original Russian labels supplied to the localization helper. The top-level menus also accept overrides from this map. Restart the chat after enabling a Windows plugin.
