package com.dimobox.ollama

/** The tokenized input and its media leave no space for an answer. */
class PromptTooLongException(message: String) : Exception(message)

/** JNI-мост к llama.cpp: локальный инференс GGUF-модели на процессоре телефона. */
object LlamaBridge {

    init {
        System.loadLibrary("dimobox_llama")
    }

    /** Возвращает false из onToken, чтобы остановить генерацию. */
    interface TokenCallback {
        fun onToken(piece: String): Boolean
    }

    /** Загружает модель; возвращает handle или 0 при ошибке. */
    external fun nativeInit(path: String, threads: Int, nCtx: Int): Long

    /** Генерирует ответ на готовый промпт (ChatML), отдавая куски в callback. */
    external fun nativeGenerate(handle: Long, prompt: String, maxTokens: Int, callback: TokenCallback): Boolean

    /** Подключает mmproj-проектор зрения к загруженной модели. */
    external fun nativeInitVision(handle: Long, mmprojPath: String, threads: Int): Boolean

    /** Генерация по картинке: промпт + путь к файлу изображения. */
    external fun nativeGenerateImage(handle: Long, prompt: String, imagePath: String, maxTokens: Int, callback: TokenCallback): Boolean

    external fun nativeCancel()

    external fun nativeFree(handle: Long)
}
