#include <jni.h>
#include <string>
#include "whisper.h"

static whisper_context *ctx = nullptr;

extern "C" JNIEXPORT jboolean JNICALL
Java_lt_voicer_MainActivity_load(JNIEnv *env, jclass, jstring path) {
    const char *p = env->GetStringUTFChars(path, nullptr);
    if (!ctx) ctx = whisper_init_from_file_with_params(p, whisper_context_default_params());
    env->ReleaseStringUTFChars(path, p);
    return ctx != nullptr;
}

// grąžina UTF-8 baitus (null, jei nepavyko)
extern "C" JNIEXPORT jbyteArray JNICALL
Java_lt_voicer_MainActivity_run(JNIEnv *env, jclass, jfloatArray audio) {
    whisper_full_params w = whisper_full_default_params(WHISPER_SAMPLING_GREEDY);
    w.language = "lt";
    w.n_threads = 4;
    w.no_timestamps = true;
    w.print_progress = false;
    jsize n = env->GetArrayLength(audio);
    w.audio_ctx = std::min(1500, std::max(768, (int)(n / 320) + 128));
    jfloat *a = env->GetFloatArrayElements(audio, nullptr);
    int rc = whisper_full(ctx, w, a, n);
    env->ReleaseFloatArrayElements(audio, a, JNI_ABORT);
    if (rc != 0) return nullptr;
    std::string s;
    for (int i = 0; i < whisper_full_n_segments(ctx); i++) s += whisper_full_get_segment_text(ctx, i);
    jbyteArray out = env->NewByteArray((jsize) s.size());
    env->SetByteArrayRegion(out, 0, (jsize) s.size(), (const jbyte *) s.data());
    return out;
}
