package com.dimobox.ollama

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

    external fun nativeCancel()

    external fun nativeFree(handle: Long)
}
