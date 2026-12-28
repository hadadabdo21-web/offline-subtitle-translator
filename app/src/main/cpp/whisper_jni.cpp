#include <jni.h>
#include <android/log.h>
#include <atomic>
#include <cstring>
#include <string>
#include <algorithm>
#include "whisper.h"

#define LOG_TAG "WhisperJNI"
#define LOGI(...) __android_log_print(ANDROID_LOG_INFO, LOG_TAG, __VA_ARGS__)
#define LOGE(...) __android_log_print(ANDROID_LOG_ERROR, LOG_TAG, __VA_ARGS__)

namespace {

std::atomic<bool> g_abort_requested(false);

struct CallbackBridge {
    JNIEnv *env = nullptr;
    jobject listener = nullptr;
    jmethodID on_progress_method = nullptr;
    jmethodID on_segment_method = nullptr;
    int last_progress = -1;
};

bool abort_callback_impl(void * /*user_data*/) {
    return g_abort_requested.load(std::memory_order_relaxed);
}

void progress_callback_impl(
        struct whisper_context * /*ctx*/,
        struct whisper_state * /*state*/,
        int progress,
        void *user_data
) {
    auto *bridge = static_cast<CallbackBridge *>(user_data);
    if (!bridge || !bridge->env || !bridge->listener || !bridge->on_progress_method) {
        return;
    }
    if (g_abort_requested.load(std::memory_order_relaxed)) {
        return;
    }
    int clamped = std::max(0, std::min(100, progress));
    if (clamped == bridge->last_progress) {
        return;
    }
    bridge->last_progress = clamped;
    bridge->env->CallVoidMethod(bridge->listener, bridge->on_progress_method, static_cast<jint>(clamped));
    if (bridge->env->ExceptionCheck()) {
        bridge->env->ExceptionClear();
    }
}

std::string safe_jstring_to_std(JNIEnv *env, jstring jstr) {
    if (!jstr) return "";
    const char *chars = env->GetStringUTFChars(jstr, nullptr);
    if (!chars) return "";
    std::string out(chars);
    env->ReleaseStringUTFChars(jstr, chars);
    return out;
}

jbyteArray raw_cstr_to_byte_array(JNIEnv *env, const char *text) {
    if (!text) {
        return env->NewByteArray(0);
    }
    size_t len = std::strlen(text);
    jbyteArray arr = env->NewByteArray(static_cast<jsize>(len));
    if (!arr) return nullptr;
    if (len > 0) {
        env->SetByteArrayRegion(arr, 0, static_cast<jsize>(len), reinterpret_cast<const jbyte *>(text));
    }
    return arr;
}

} // namespace

extern "C" JNIEXPORT jlong JNICALL
Java_com_offline_subtitletranslator_srt_WhisperNative_initContext(
        JNIEnv *env,
        jobject /*thiz*/,
        jstring model_path_jstr
) {
    std::string model_path = safe_jstring_to_std(env, model_path_jstr);
    if (model_path.empty()) {
        LOGE("initContext called with empty model path");
        return 0L;
    }

    whisper_context_params cparams = whisper_context_default_params();
    cparams.use_gpu = false;
    cparams.flash_attn = false;

    whisper_context *ctx = whisper_init_from_file_with_params(model_path.c_str(), cparams);
    if (!ctx) {
        LOGE("Failed to initialize whisper context from model file");
        return 0L;
    }
    LOGI("Whisper context initialized successfully");
    return reinterpret_cast<jlong>(ctx);
}

extern "C" JNIEXPORT void JNICALL
Java_com_offline_subtitletranslator_srt_WhisperNative_freeContext(
        JNIEnv * /*env*/,
        jobject /*thiz*/,
        jlong context_ptr
) {
    if (context_ptr == 0L) return;
    auto *ctx = reinterpret_cast<whisper_context *>(context_ptr);
    whisper_free(ctx);
}

extern "C" JNIEXPORT void JNICALL
Java_com_offline_subtitletranslator_srt_WhisperNative_requestAbort(
        JNIEnv * /*env*/,
        jobject /*thiz*/
) {
    g_abort_requested.store(true, std::memory_order_relaxed);
}

extern "C" JNIEXPORT void JNICALL
Java_com_offline_subtitletranslator_srt_WhisperNative_resetAbort(
        JNIEnv * /*env*/,
        jobject /*thiz*/
) {
    g_abort_requested.store(false, std::memory_order_relaxed);
}

extern "C" JNIEXPORT jint JNICALL
Java_com_offline_subtitletranslator_srt_WhisperNative_transcribePcmFloat(
        JNIEnv *env,
        jobject /*thiz*/,
        jlong context_ptr,
        jfloatArray samples_jarr,
        jstring language_jstr,
        jboolean translate_to_english,
        jint num_threads,
        jobject listener
) {
    if (context_ptr == 0L || !samples_jarr) {
        return -1;
    }
    auto *ctx = reinterpret_cast<whisper_context *>(context_ptr);
    jsize n_samples = env->GetArrayLength(samples_jarr);
    if (n_samples <= 0) {
        return 0;
    }

    jfloat *samples = env->GetFloatArrayElements(samples_jarr, nullptr);
    if (!samples) {
        return -2;
    }

    std::string lang = safe_jstring_to_std(env, language_jstr);
    bool use_auto = lang.empty() || lang == "auto";

    whisper_full_params params = whisper_full_default_params(WHISPER_SAMPLING_GREEDY);
    params.n_threads = std::max(1, std::min(8, static_cast<int>(num_threads)));
    params.print_realtime = false;
    params.print_progress = false;
    params.print_timestamps = false;
    params.print_special = false;
    params.single_segment = false;
    params.no_context = true;
    params.no_timestamps = false;
    params.translate = (translate_to_english == JNI_TRUE);
    params.language = use_auto ? "auto" : lang.c_str();
    params.detect_language = false;
    params.suppress_blank = true;
    params.suppress_nst = true;
    params.max_len = 0;

    CallbackBridge bridge;
    bridge.env = env;
    bridge.listener = listener;
    if (listener) {
        jclass listener_cls = env->GetObjectClass(listener);
        if (listener_cls) {
            bridge.on_progress_method = env->GetMethodID(listener_cls, "onProgress", "(I)V");
            bridge.on_segment_method = env->GetMethodID(listener_cls, "onSegment", "(JJ[B)V");
            env->DeleteLocalRef(listener_cls);
        }
    }

    params.abort_callback = abort_callback_impl;
    params.abort_callback_user_data = nullptr;
    params.progress_callback = progress_callback_impl;
    params.progress_callback_user_data = &bridge;

    int rc = whisper_full(ctx, params, samples, static_cast<int>(n_samples));
    env->ReleaseFloatArrayElements(samples_jarr, samples, JNI_ABORT);

    if (g_abort_requested.load(std::memory_order_relaxed)) {
        return -99; // Cancelled by user
    }
    if (rc != 0) {
        LOGE("whisper_full failed with code %d", rc);
        return rc;
    }

    if (listener && bridge.on_segment_method) {
        int n_segments = whisper_full_n_segments(ctx);
        for (int i = 0; i < n_segments; ++i) {
            if (g_abort_requested.load(std::memory_order_relaxed)) {
                return -99;
            }
            // Whisper timestamps are in centiseconds (10ms units)
            int64_t t0_ms = std::max<int64_t>(0, whisper_full_get_segment_t0(ctx, i) * 10LL);
            int64_t t1_ms = std::max<int64_t>(t0_ms + 200LL, whisper_full_get_segment_t1(ctx, i) * 10LL);
            const char *raw_text = whisper_full_get_segment_text(ctx, i);
            // Return raw bytes (NEVER NewStringUTF) to avoid Modified UTF-8 JNI aborts
            jbyteArray utf8_bytes = raw_cstr_to_byte_array(env, raw_text);
            if (utf8_bytes) {
                env->CallVoidMethod(
                        listener,
                        bridge.on_segment_method,
                        static_cast<jlong>(t0_ms),
                        static_cast<jlong>(t1_ms),
                        utf8_bytes
                );
                env->DeleteLocalRef(utf8_bytes);
                if (env->ExceptionCheck()) {
                    env->ExceptionClear();
                }
            }
        }
    }

    return 0;
}
