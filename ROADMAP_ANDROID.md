# Android local inference plan / План Android-порта с локальным ИИ

Status / Статус: **planning only / только планирование**. This note does not add an Android build to the Windows MSI.

## Short answer / Короткий ответ

**EN:** Running the model locally on an Android phone is possible, but it would not be a direct port of this PowerShell/WinForms app or of the current Ollama runtime. The realistic approach is a native Android app using an Android-capable inference engine such as `llama.cpp`, built through the Android NDK, and GGUF models. The official `llama.cpp` project documents importing its Android example into Android Studio and building for `arm64-v8a`. Ollama's own repository lists Android options under community/mobile projects, rather than documenting an official Android Ollama runtime.

**RU:** Запуск модели локально на Android-телефоне возможен, но это будет не прямой перенос нынешней PowerShell/WinForms-программы и не текущего Ollama runtime. Реальный вариант — отдельное Android-приложение на Kotlin/Jetpack Compose и движок, поддерживающий Android, например `llama.cpp`, собранный через Android NDK; модели — в формате GGUF. В официальной документации `llama.cpp` описаны Android-пример для Android Studio и сборка для `arm64-v8a`. В репозитории Ollama Android-решения перечислены как мобильные/сообщественные проекты; официального Android runtime в нём не документировано.

## Recommended approach / Рекомендуемый вариант

1. **Keep the Windows app independent. / Не связывать порт с Windows-клиентом.** Share product design, model catalog metadata, session JSON format, plugin concepts, and API-level behavior. Rewrite the Android UI and storage using Android-native components.
2. **Use a native inference backend. / Использовать Android-движок.** Build or integrate `llama.cpp` with Android NDK for `arm64-v8a`; start with CPU inference and benchmark Vulkan/Qualcomm acceleration separately. Do not promise that every phone GPU/backend works.
3. **Download only compatible local models. / Загружать модели под телефон.** Start with small quantized GGUF models (for example 1B–3B Q4 variants), check available storage before download, keep model files in app-managed storage, and offer a user-controlled model folder where Android permits it.
4. **Protect memory and heat. / Ограничить память и нагрев.** Use a conservative context size by default, show estimated model/RAM/disk needs, allow stopping generation, and test sustained use for thermal throttling and Android process termination. The upstream Android guide specifically warns that a large context can cause memory use to spike.
5. **Keep phone inference private by default. / Локальная работа по умолчанию.** The app should send prompts to the on-device runtime only. Optional PC/server connection, if added, must be a separate explicit connection mode and clearly show where inference runs.
6. **Bring over core features in stages. / Переносить функции поэтапно.** First: chat, sessions, themes, model download/delete, text-file attachments, and export. Next: project-folder indexing and reviewed patch application. Later: GitHub/`gh` workflow and a phone-safe plugin format.
7. **Redesign plugins for Android. / Отдельно спроектировать моды.** Windows PowerShell `.psm1` mods cannot run on Android. Define a separate sandboxed Android plugin API (or declarative UI/command manifests). Do not execute arbitrary third-party scripts with unrestricted app permissions.
8. **Set a supported-device matrix. / Составить список поддерживаемых устройств.** Minimum Android version, ABI, free storage, RAM guidance, tested chipsets, context/model combinations, and whether acceleration is available should be published before release.

## Suggested milestones / Этапы

- **A — technical spike / технический прототип:** Android Studio project, NDK/`llama.cpp` binding, one bundled test GGUF, token streaming, memory and temperature measurements on at least two phones.
- **B — private alpha / закрытая альфа:** chat screen, sessions, model import/download with size checks, cancellation, crash-safe session storage, and offline behavior.
- **C — coding features / функции программирования:** Storage Access Framework folder/file selection; bounded source indexing; diff preview; explicit permission and confirmation before writing project files.
- **D — public release / публичный релиз:** signed APK/AAB, privacy and model licensing notes, checksums, supported-device matrix, source/build guide, and a clean uninstall/data-deletion path.

## Decision gates / Условия продолжения

- Continue only if the Android prototype runs a small model fully offline and does not repeatedly terminate under memory pressure on the target devices.
- Keep phone-local inference as a separate backend. Do not describe it as “Ollama for Android” unless Ollama publishes an official Android runtime.
- Keep the Windows MSI as the supported product until the Android app has its own successful device test and release pipeline.

## Upstream references / Ссылки на первичные источники

- [`llama.cpp` Android build and Android Studio guide](https://github.com/ggml-org/llama.cpp/blob/master/docs/android.md)
- [`llama.cpp` build options, including Android/Vulkan notes](https://github.com/ggml-org/llama.cpp/blob/master/docs/build.md)
- [Ollama repository mobile integrations list](https://github.com/ollama/ollama#mobile)
