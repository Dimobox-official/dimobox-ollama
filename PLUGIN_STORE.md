# Магазин модов / Plug-in store

## Русский

Магазин в менеджере читает каталог `plugins/index.json` из публичного GitHub-
репозитория Dimobox. В нём показываются только версии, для которых владелец
указал ИИ-проверку, отчёт, дату, модель, одобрение и точный commit исходников.
Владелец должен сам прочитать исходники и проверить выводы ИИ, прежде чем
добавлять запись и сливать изменение в защищённую ветку `main`.

Загрузка закреплена за одним commit и сверяет SHA-256 ZIP-архива, manifest,
лицензию, типы и размер файлов. Установленный мод выключен. Перед включением
показывается предупреждение. Открытый исходный код, лицензия и проверка ИИ
снижают некоторые риски, но не гарантируют безопасность: PowerShell-модуль
после включения может выполнять код с правами текущего пользователя.

Предложение из программы создаёт GitHub issue. Оно **не означает одобрение** и
не добавляет мод в каталог автоматически. Не устанавливай неподтверждённые
сборки и не вводи пароли или токены в моды.

Пошаговая процедура владельца и схема каталога находятся в [plugins/README.md](plugins/README.md).

## English

The Manager's store reads `plugins/index.json` from Dimobox's public GitHub
repository. It lists only versions with an AI review record, report, date, model,
owner approval, and an exact source commit. The owner must read the source and
check the AI findings before adding an entry and merging it into the protected
`main` branch.

Downloads are pinned to one commit and verify the ZIP SHA-256, manifest, license,
file types, and size. Installed plug-ins stay disabled. Enabling one shows a
warning. Open source, a license, and AI review reduce some risks but cannot prove
safety: an enabled PowerShell module can run code with the current user's rights.

Submitting from the app creates a GitHub issue. It does **not** mean approval or
automatically add a plug-in to the catalog. Avoid unreviewed builds and never
enter passwords or tokens into plug-ins.

See [plugins/README.md](plugins/README.md) for the owner's review procedure and
catalog schema.
