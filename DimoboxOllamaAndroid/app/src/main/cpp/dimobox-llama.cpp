// Dimobox Ollama Android — JNI-мост к llama.cpp для локального инференса на телефоне.
#include <jni.h>
#include <atomic>
#include <ctime>
#include <string>
#include <vector>

#include "llama.h"

static std::atomic<bool> g_cancel{false};

struct LlmHandle {
    llama_model * model = nullptr;
    llama_context * ctx = nullptr;
    const llama_vocab * vocab = nullptr;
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
    cparams.n_batch = 512;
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
    int n = llama_tokenize(h->vocab, text.c_str(), (int32_t) text.size(), tokens.data(), capacity, false, true);
    if (n < 0) {
        tokens.resize(-n);
        n = llama_tokenize(h->vocab, text.c_str(), (int32_t) text.size(), tokens.data(), -n, false, true);
        if (n < 0) return JNI_FALSE;
    }
    tokens.resize(n);
    if (n == 0) return JNI_FALSE;

    if (llama_decode(h->ctx, llama_batch_get_one(tokens.data(), n)) != 0) return JNI_FALSE;

    auto sparams = llama_sampler_chain_default_params();
    llama_sampler * smpl = llama_sampler_chain_init(sparams);
    llama_sampler_chain_add(smpl, llama_sampler_init_top_k(40));
    llama_sampler_chain_add(smpl, llama_sampler_init_top_p(0.9f, 1));
    llama_sampler_chain_add(smpl, llama_sampler_init_temp(0.7f));
    llama_sampler_chain_add(smpl, llama_sampler_init_dist((uint32_t) time(nullptr)));

    bool ok = true;
    for (int i = 0; i < maxTokens; i++) {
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

extern "C" JNIEXPORT void JNICALL
Java_com_dimobox_ollama_LlamaBridge_nativeFree(JNIEnv *, jobject, jlong jhandle) {
    auto * h = (LlmHandle *) jhandle;
    if (h == nullptr) return;
    if (h->ctx != nullptr) llama_free(h->ctx);
    if (h->model != nullptr) llama_model_free(h->model);
    delete h;
}
