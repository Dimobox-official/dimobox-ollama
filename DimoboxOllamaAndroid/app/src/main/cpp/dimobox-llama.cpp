// Dimobox Ollama Android — JNI-мост к llama.cpp для локального инференса на телефоне.
#include <jni.h>
#include <algorithm>
#include <atomic>
#include <ctime>
#include <string>
#include <vector>

#include "llama.h"
#include "mtmd.h"
#include "mtmd-helper.h"

static std::atomic<bool> g_cancel{false};

static void reportContextOverflow(JNIEnv * env, size_t tokens, uint32_t capacity) {
    const auto message = std::to_string(tokens) + " / " + std::to_string(capacity);
    env->ThrowNew(env->FindClass("com/dimobox/ollama/PromptTooLongException"), message.c_str());
}

struct LlmHandle {
    llama_model * model = nullptr;
    llama_context * ctx = nullptr;
    const llama_vocab * vocab = nullptr;
    mtmd_context * mtmd = nullptr;
};

// UTF-8 байты → jstring через String(byte[], Charset), чтобы не ловить
// проблемы NewStringUTF с модифицированным UTF-8.
static jstring utf8ToJstring(JNIEnv * env, const char * data, int len) {
    static jclass strCls = nullptr;
    static jmethodID strCtor = nullptr;
    if (strCls == nullptr) {
        jclass local = env->FindClass("java/lang/String");
        strCls = (jclass) env->NewGlobalRef(local);
        env->DeleteLocalRef(local);
        strCtor = env->GetMethodID(strCls, "<init>", "([BLjava/lang/String;)V");
    }
    jbyteArray bytes = env->NewByteArray(len);
    env->SetByteArrayRegion(bytes, 0, len, (const jbyte *) data);
    jstring charset = env->NewStringUTF("UTF-8");
    jstring result = (jstring) env->NewObject(strCls, strCtor, bytes, charset);
    env->DeleteLocalRef(bytes);
    env->DeleteLocalRef(charset);
    return result;
}

extern "C" JNIEXPORT jlong JNICALL
Java_com_dimobox_ollama_LlamaBridge_nativeInit(JNIEnv * env, jobject, jstring jpath, jint nThreads, jint nCtx) {
    const char * path = env->GetStringUTFChars(jpath, nullptr);
    llama_backend_init();
    auto mparams = llama_model_default_params();
    llama_model * model = llama_model_load_from_file(path, mparams);
    env->ReleaseStringUTFChars(jpath, path);
    if (model == nullptr) return 0;

    auto cparams = llama_context_default_params();
    cparams.n_ctx = (uint32_t) nCtx;
    cparams.n_batch = nCtx <= 1024 ? 128 : 512;
    cparams.n_ubatch = nCtx <= 1024 ? 128 : 256;
    cparams.abort_callback = [](void *) { return g_cancel.load(); };
    cparams.n_threads = nThreads;
    cparams.n_threads_batch = nThreads;
    llama_context * ctx = llama_init_from_model(model, cparams);
    if (ctx == nullptr) {
        llama_model_free(model);
        return 0;
    }
    auto * h = new LlmHandle();
    h->model = model;
    h->ctx = ctx;
    h->vocab = llama_model_get_vocab(model);
    return (jlong) h;
}

extern "C" JNIEXPORT jboolean JNICALL
Java_com_dimobox_ollama_LlamaBridge_nativeGenerate(JNIEnv * env, jobject, jlong jhandle, jstring jprompt, jint maxTokens, jobject callback) {
    auto * h = (LlmHandle *) jhandle;
    if (h == nullptr || h->ctx == nullptr) return JNI_FALSE;
    g_cancel = false;

    const char * prompt = env->GetStringUTFChars(jprompt, nullptr);
    std::string text(prompt);
    env->ReleaseStringUTFChars(jprompt, prompt);

    jclass cbCls = env->GetObjectClass(callback);
    jmethodID onToken = env->GetMethodID(cbCls, "onToken", "(Ljava/lang/String;)Z");
    if (onToken == nullptr) return JNI_FALSE;

    llama_memory_clear(llama_get_memory(h->ctx), true);

    int capacity = (int) text.size() + 16;
    std::vector<llama_token> tokens(capacity);
    // Let the GGUF metadata supply the model's special prompt tokens, as the vision path does.
    int n = llama_tokenize(h->vocab, text.c_str(), (int32_t) text.size(), tokens.data(), capacity, true, true);
    if (n < 0) {
        tokens.resize(-n);
        n = llama_tokenize(h->vocab, text.c_str(), (int32_t) text.size(), tokens.data(), -n, true, true);
        if (n < 0) return JNI_FALSE;
    }
    tokens.resize(n);
    if (n == 0) return JNI_FALSE;

    const int n_batch = (int) llama_n_batch(h->ctx);
    const int n_ctx = (int) llama_n_ctx(h->ctx);
    if (n >= n_ctx) {
        reportContextOverflow(env, n, n_ctx);
        return JNI_FALSE;
    }
    for (int start = 0; start < n; start += n_batch) {
        const int cnt = std::min(n_batch, n - start);
        if (llama_decode(h->ctx, llama_batch_get_one(tokens.data() + start, cnt)) != 0) return JNI_FALSE;
    }

    auto sparams = llama_sampler_chain_default_params();
    llama_sampler * smpl = llama_sampler_chain_init(sparams);
    llama_sampler_chain_add(smpl, llama_sampler_init_top_k(40));
    llama_sampler_chain_add(smpl, llama_sampler_init_top_p(0.9f, 1));
    llama_sampler_chain_add(smpl, llama_sampler_init_temp(0.7f));
    llama_sampler_chain_add(smpl, llama_sampler_init_dist((uint32_t) time(nullptr)));

    bool ok = true;
    for (int i = 0; i < maxTokens && llama_memory_seq_pos_max(llama_get_memory(h->ctx), 0) < n_ctx - 1; i++) {
        if (g_cancel) break;
        llama_token id = llama_sampler_sample(smpl, h->ctx, -1);
        if (llama_vocab_is_eog(h->vocab, id)) break;
        char piece[256];
        int len = llama_token_to_piece(h->vocab, id, piece, (int32_t) sizeof(piece), 0, true);
        if (len > 0) {
            jstring str = utf8ToJstring(env, piece, len);
            jboolean cont = env->CallBooleanMethod(callback, onToken, str);
            env->DeleteLocalRef(str);
            if (env->ExceptionCheck()) {
                env->ExceptionClear();
                ok = false;
                break;
            }
            if (!cont) break;
        }
        llama_token single = id;
        if (llama_decode(h->ctx, llama_batch_get_one(&single, 1)) != 0) {
            ok = false;
            break;
        }
    }

    llama_sampler_free(smpl);
    return ok ? JNI_TRUE : JNI_FALSE;
}

extern "C" JNIEXPORT void JNICALL
Java_com_dimobox_ollama_LlamaBridge_nativeCancel(JNIEnv *, jobject) {
    g_cancel = true;
}

// Подключает mmproj-проектор зрения к уже загруженной модели.
extern "C" JNIEXPORT jboolean JNICALL
Java_com_dimobox_ollama_LlamaBridge_nativeInitVision(JNIEnv * env, jobject, jlong jhandle, jstring jmmproj, jint nThreads) {
    auto * h = (LlmHandle *) jhandle;
    if (h == nullptr || h->model == nullptr) return JNI_FALSE;
    const char * path = env->GetStringUTFChars(jmmproj, nullptr);
    auto mparams = mtmd_context_params_default();
    mparams.use_gpu = false;
    mparams.print_timings = false;
    mparams.n_threads = nThreads;
    mparams.media_marker = mtmd_default_marker();
    mtmd_context * mtmd = mtmd_init_from_file(path, h->model, mparams);
    env->ReleaseStringUTFChars(jmmproj, path);
    if (mtmd == nullptr) return JNI_FALSE;
    if (!mtmd_support_vision(mtmd)) {
        mtmd_free(mtmd);
        return JNI_FALSE;
    }
    h->mtmd = mtmd;
    return JNI_TRUE;
}

// Генерация ответа по картинке: prompt + файл изображения.
extern "C" JNIEXPORT jboolean JNICALL
Java_com_dimobox_ollama_LlamaBridge_nativeGenerateImage(JNIEnv * env, jobject, jlong jhandle, jstring jprompt, jstring jimage, jint maxTokens, jobject callback) {
    auto * h = (LlmHandle *) jhandle;
    if (h == nullptr || h->ctx == nullptr || h->mtmd == nullptr) return JNI_FALSE;
    g_cancel = false;

    const char * prompt = env->GetStringUTFChars(jprompt, nullptr);
    std::string text(prompt);
    env->ReleaseStringUTFChars(jprompt, prompt);
    // Маркер изображения ставит Kotlin — внутрь хода пользователя, как ждёт шаблон модели.
    // Если его нет (старые промпты), ставим сами в начало.
    const std::string mediaMarker = mtmd_default_marker();
    if (text.find(mediaMarker) == std::string::npos) {
        text = mediaMarker + "\n" + text;
    }
    const char * imagePath = env->GetStringUTFChars(jimage, nullptr);

    jclass cbCls = env->GetObjectClass(callback);
    jmethodID onToken = env->GetMethodID(cbCls, "onToken", "(Ljava/lang/String;)Z");
    if (onToken == nullptr) {
        env->ReleaseStringUTFChars(jimage, imagePath);
        return JNI_FALSE;
    }

    auto opt = mtmd_helper_init_opt_default();
    auto wrapper = mtmd_helper_bitmap_init_from_file(h->mtmd, imagePath, false, opt);
    env->ReleaseStringUTFChars(jimage, imagePath);
    if (wrapper.bitmap == nullptr) return JNI_FALSE;

    llama_memory_clear(llama_get_memory(h->ctx), true);

    mtmd_input_text textInput;
    textInput.text = text.c_str();
    textInput.text_len = text.size();
    textInput.add_special = true;
    textInput.parse_special = true;

    mtmd_input_chunks * chunks = mtmd_input_chunks_init();
    const mtmd_bitmap * bitmaps[] = { wrapper.bitmap };
    bool ok = true;
    if (mtmd_tokenize(h->mtmd, chunks, &textInput, bitmaps, 1) != 0) ok = false;

    llama_pos n_past = 0;
    const auto capacity = llama_n_ctx(h->ctx);
    const size_t inputTokens = ok ? mtmd_helper_get_n_tokens(chunks) : 0;
    if (ok && inputTokens >= capacity) {
        reportContextOverflow(env, inputTokens, capacity);
        ok = false;
    }
    if (ok && mtmd_helper_eval_chunks(h->mtmd, h->ctx, chunks, 0, 0, 512, true, &n_past) != 0) ok = false;

    if (ok) {
        auto sparams = llama_sampler_chain_default_params();
        llama_sampler * smpl = llama_sampler_chain_init(sparams);
        llama_sampler_chain_add(smpl, llama_sampler_init_top_k(40));
        llama_sampler_chain_add(smpl, llama_sampler_init_top_p(0.9f, 1));
        llama_sampler_chain_add(smpl, llama_sampler_init_temp(0.7f));
        llama_sampler_chain_add(smpl, llama_sampler_init_dist((uint32_t) time(nullptr)));

        for (int i = 0; i < maxTokens && inputTokens + i < capacity; i++) {
            if (g_cancel) break;
            llama_token id = llama_sampler_sample(smpl, h->ctx, -1);
            if (llama_vocab_is_eog(h->vocab, id)) break;
            char piece[256];
            int len = llama_token_to_piece(h->vocab, id, piece, (int32_t) sizeof(piece), 0, true);
            if (len > 0) {
                jstring str = utf8ToJstring(env, piece, len);
                jboolean cont = env->CallBooleanMethod(callback, onToken, str);
                env->DeleteLocalRef(str);
                if (env->ExceptionCheck()) {
                    env->ExceptionClear();
                    ok = false;
                    break;
                }
                if (!cont) break;
            }
            llama_token single = id;
            if (llama_decode(h->ctx, llama_batch_get_one(&single, 1)) != 0) {
                ok = false;
                break;
            }
        }
        llama_sampler_free(smpl);
    }

    mtmd_input_chunks_free(chunks);
    mtmd_bitmap_free(wrapper.bitmap);
    return ok ? JNI_TRUE : JNI_FALSE;
}

extern "C" JNIEXPORT void JNICALL
Java_com_dimobox_ollama_LlamaBridge_nativeFree(JNIEnv *, jobject, jlong jhandle) {
    auto * h = (LlmHandle *) jhandle;
    if (h == nullptr) return;
    if (h->mtmd != nullptr) mtmd_free(h->mtmd);
    if (h->ctx != nullptr) llama_free(h->ctx);
    if (h->model != nullptr) llama_model_free(h->model);
    delete h;
}
