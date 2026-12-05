#include <jni.h>
#include <android/log.h>
#include <atomic>
#include <mutex>
#include <string>
#include <vector>
#include <cstring>

#include "llama.h"

#define LOG_TAG "LlamaJNI"
#define LOGI(...) __android_log_print(ANDROID_LOG_INFO, LOG_TAG, __VA_ARGS__)
#define LOGE(...) __android_log_print(ANDROID_LOG_ERROR, LOG_TAG, __VA_ARGS__)

namespace {

struct LlamaSession {
    llama_model * model = nullptr;
    llama_context * ctx = nullptr;
    int n_ctx = 2048;
    int n_threads = 4;
    std::string model_path;
};

std::mutex g_backend_mutex;
bool g_backend_initialized = false;
std::atomic<bool> g_cancel_requested{false};

void ensure_backend_init() {
    std::lock_guard<std::mutex> lock(g_backend_mutex);
    if (!g_backend_initialized) {
        llama_backend_init();
        g_backend_initialized = true;
    }
}

bool ends_with_any(const std::string & text, const std::vector<std::string> & stops, std::string & matched_stop) {
    for (const auto & stop : stops) {
        if (!stop.empty() && text.size() >= stop.size() &&
            text.compare(text.size() - stop.size(), stop.size(), stop) == 0) {
            matched_stop = stop;
            return true;
        }
    }
    return false;
}

} // namespace

extern "C" {

JNIEXPORT jlong JNICALL
Java_com_localcodeagent_inference_LlamaBridge_nativeLoadModel(
        JNIEnv * env,
        jobject /* thiz */,
        jstring model_path_j,
        jint n_ctx,
        jint n_threads,
        jint n_gpu_layers,
        jboolean use_mmap) {

    ensure_backend_init();

    const char * path_c = env->GetStringUTFChars(model_path_j, nullptr);
    if (!path_c) return 0L;
    std::string model_path(path_c);
    env->ReleaseStringUTFChars(model_path_j, path_c);

    llama_model_params model_params = llama_model_default_params();
    model_params.n_gpu_layers = n_gpu_layers;
    model_params.use_mmap = (use_mmap == JNI_TRUE);
    model_params.use_mlock = false;

    LOGI("Loading GGUF model: %s (ctx=%d, threads=%d, gpu_layers=%d)",
         model_path.c_str(), n_ctx, n_threads, n_gpu_layers);

    llama_model * model = llama_model_load_from_file(model_path.c_str(), model_params);
    if (!model) {
        LOGE("Failed to load GGUF model: %s", model_path.c_str());
        return 0L;
    }

    llama_context_params ctx_params = llama_context_default_params();
    ctx_params.n_ctx = static_cast<uint32_t>(n_ctx > 0 ? n_ctx : 2048);
    ctx_params.n_batch = 512;
    ctx_params.n_threads = n_threads > 0 ? n_threads : 4;
    ctx_params.n_threads_batch = ctx_params.n_threads;

    llama_context * ctx = llama_init_from_model(model, ctx_params);
    if (!ctx) {
        LOGE("Failed to create llama_context");
        llama_model_free(model);
        return 0L;
    }

    auto * session = new LlamaSession();
    session->model = model;
    session->ctx = ctx;
    session->n_ctx = static_cast<int>(ctx_params.n_ctx);
    session->n_threads = static_cast<int>(ctx_params.n_threads);
    session->model_path = model_path;

    return reinterpret_cast<jlong>(session);
}

JNIEXPORT void JNICALL
Java_com_localcodeagent_inference_LlamaBridge_nativeUnloadModel(
        JNIEnv * /* env */,
        jobject /* thiz */,
        jlong handle) {
    if (handle == 0L) return;
    auto * session = reinterpret_cast<LlamaSession *>(handle);
    if (session->ctx) {
        llama_free(session->ctx);
        session->ctx = nullptr;
    }
    if (session->model) {
        llama_model_free(session->model);
        session->model = nullptr;
    }
    delete session;
    LOGI("Unloaded model and freed memory");
}

JNIEXPORT void JNICALL
Java_com_localcodeagent_inference_LlamaBridge_nativeCancelGeneration(
        JNIEnv * /* env */,
        jobject /* thiz */) {
    g_cancel_requested.store(true, std::memory_order_relaxed);
}

JNIEXPORT jint JNICALL
Java_com_localcodeagent_inference_LlamaBridge_nativeGenerateStream(
        JNIEnv * env,
        jobject /* thiz */,
        jlong handle,
        jstring prompt_j,
        jint max_tokens,
        jfloat temperature,
        jfloat top_p,
        jobjectArray stop_sequences_j,
        jobject callback) {

    if (handle == 0L || !prompt_j || !callback) return -1;

    auto * session = reinterpret_cast<LlamaSession *>(handle);
    g_cancel_requested.store(false, std::memory_order_relaxed);

    const char * prompt_c = env->GetStringUTFChars(prompt_j, nullptr);
    if (!prompt_c) return -1;
    std::string prompt(prompt_c);
    env->ReleaseStringUTFChars(prompt_j, prompt_c);

    std::vector<std::string> stop_sequences;
    if (stop_sequences_j != nullptr) {
        jsize count = env->GetArrayLength(stop_sequences_j);
        for (jsize i = 0; i < count; ++i) {
            auto s_j = reinterpret_cast<jstring>(env->GetObjectArrayElement(stop_sequences_j, i));
            if (s_j) {
                const char * s_c = env->GetStringUTFChars(s_j, nullptr);
                if (s_c) {
                    stop_sequences.emplace_back(s_c);
                    env->ReleaseStringUTFChars(s_j, s_c);
                }
                env->DeleteLocalRef(s_j);
            }
        }
    }

    jclass cb_class = env->GetObjectClass(callback);
    jmethodID on_token_method = env->GetMethodID(cb_class, "onToken", "(Ljava/lang/String;)V");
    if (!on_token_method) {
        env->DeleteLocalRef(cb_class);
        return -2;
    }

    // Clear KV cache for clean turn/prompt evaluation
    llama_kv_cache_clear(session->ctx);

    const llama_vocab * vocab = llama_model_get_vocab(session->model);
    const int n_prompt_tokens = -llama_tokenize(
        vocab, prompt.c_str(), static_cast<int32_t>(prompt.size()), nullptr, 0, true, true
    );
    if (n_prompt_tokens <= 0) {
        env->DeleteLocalRef(cb_class);
        return -3;
    }

    std::vector<llama_token> prompt_tokens(static_cast<size_t>(n_prompt_tokens));
    if (llama_tokenize(
            vocab, prompt.c_str(), static_cast<int32_t>(prompt.size()),
            prompt_tokens.data(), static_cast<int32_t>(prompt_tokens.size()), true, true) < 0) {
        env->DeleteLocalRef(cb_class);
        return -4;
    }

    // Truncate prompt if it exceeds context budget (keep tail)
    const int max_prompt = session->n_ctx - 64;
    if (static_cast<int>(prompt_tokens.size()) > max_prompt && max_prompt > 0) {
        prompt_tokens.erase(prompt_tokens.begin(), prompt_tokens.end() - max_prompt);
    }

    // Process prompt in batches of n_batch (512)
    const int batch_size = 512;
    for (size_t i = 0; i < prompt_tokens.size(); i += batch_size) {
        if (g_cancel_requested.load(std::memory_order_relaxed)) {
            env->DeleteLocalRef(cb_class);
            return 1; // cancelled
        }
        size_t chunk = std::min<size_t>(batch_size, prompt_tokens.size() - i);
        llama_batch batch = llama_batch_get_one(prompt_tokens.data() + i, static_cast<int32_t>(chunk));
        if (llama_decode(session->ctx, batch) != 0) {
            LOGE("llama_decode failed on prompt chunk");
            env->DeleteLocalRef(cb_class);
            return -5;
        }
    }

    // Configure sampler chain
    llama_sampler_chain_params sparams = llama_sampler_chain_default_params();
    llama_sampler * smpl = llama_sampler_chain_init(sparams);
    if (temperature <= 0.01f) {
        llama_sampler_chain_add(smpl, llama_sampler_init_greedy());
    } else {
        llama_sampler_chain_add(smpl, llama_sampler_init_top_p(top_p, 1));
        llama_sampler_chain_add(smpl, llama_sampler_init_temp(temperature));
        llama_sampler_chain_add(smpl, llama_sampler_init_dist(LLAMA_DEFAULT_SEED));
    }

    std::string accumulated;
    int generated = 0;
    const int n_limit = std::min(max_tokens, session->n_ctx - static_cast<int>(prompt_tokens.size()));

    while (generated < n_limit) {
        if (g_cancel_requested.load(std::memory_order_relaxed)) {
            break;
        }

        llama_token new_token = llama_sampler_sample(smpl, session->ctx, -1);
        if (llama_vocab_is_eog(vocab, new_token)) {
            break;
        }

        char buf[256];
        int n_chars = llama_token_to_piece(vocab, new_token, buf, sizeof(buf), 0, true);
        if (n_chars > 0) {
            std::string piece(buf, static_cast<size_t>(n_chars));
            accumulated.append(piece);

            std::string matched_stop;
            if (!stop_sequences.empty() && ends_with_any(accumulated, stop_sequences, matched_stop)) {
                break;
            }

            jstring token_j = env->NewStringUTF(piece.c_str());
            if (token_j) {
                env->CallVoidMethod(callback, on_token_method, token_j);
                env->DeleteLocalRef(token_j);
            }
        }

        llama_batch next_batch = llama_batch_get_one(&new_token, 1);
        if (llama_decode(session->ctx, next_batch) != 0) {
            LOGE("llama_decode failed during generation");
            break;
        }
        ++generated;
    }

    llama_sampler_free(smpl);
    env->DeleteLocalRef(cb_class);
    return g_cancel_requested.load(std::memory_order_relaxed) ? 1 : 0;
}

JNIEXPORT jboolean JNICALL
Java_com_localcodeagent_inference_LlamaBridge_nativeIsGpuSupported(
        JNIEnv * /* env */,
        jobject /* thiz */) {
#ifdef GGML_USE_VULKAN
    return JNI_TRUE;
#else
    return JNI_FALSE;
#endif
}

} // extern "C"
