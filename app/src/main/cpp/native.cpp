// Connects Kotlin (Native.kt) with tinyasr. Every handle is used by one thread at a time.
#include <jni.h>
#include <sched.h>

#include <cstdio>
#include <cstring>
#include <memory>
#include <string>

#include "tinyasr.h"

namespace {

struct Model {
    tinyasr_models *models;
    explicit Model(tinyasr_models *m) : models(m) {}
    Model(const Model &) = delete;
    ~Model() { tinyasr_free(models); }
};

using ModelRef = std::shared_ptr<Model>;

// A session keeps its model alive, so another one can be chosen while it still works.
struct Session {
    ModelRef model;
    tinyasr_session *session;
    Session(ModelRef m, tinyasr_session *s) : model(std::move(m)), session(s) {}
    Session(const Session &) = delete;
    ~Session() { tinyasr_session_free(session); }
};

std::string toString(JNIEnv *env, jstring text) {
    if (text == nullptr) return {};
    const char *chars = env->GetStringUTFChars(text, nullptr);
    if (chars == nullptr) return {};
    std::string result(chars);
    env->ReleaseStringUTFChars(text, chars);
    return result;
}

// As bytes, because JNI strings are not quite UTF-8.
jbyteArray toBytes(JNIEnv *env, const char *text) {
    if (text == nullptr) return nullptr;
    const auto length = static_cast<jsize>(std::strlen(text));
    jbyteArray result = env->NewByteArray(length);
    if (result != nullptr) env->SetByteArrayRegion(result, 0, length, reinterpret_cast<const jbyte *>(text));
    return result;
}

void fail(JNIEnv *env, const char *reason) {
    jclass type = env->FindClass("java/io/IOException");
    if (type != nullptr) env->ThrowNew(type, reason);
}

}  // namespace

#define NATIVE(result, name) extern "C" JNIEXPORT result JNICALL Java_dev_notune_transcribe_engine_Native_##name

// Keeps the calling thread, and those that tinyasr starts from it, on the cores
// with at least this share of the power of the fastest one.
// Every step waits for its slowest thread. Returns how many cores that are, or 0 when the phone does not tell.
NATIVE(jint, pinToCores)(JNIEnv *, jobject, jint percent) {
    int capacity[CPU_SETSIZE], count = 0, highest = 0, fast = 0;
    for (; count < CPU_SETSIZE; count++) {
        char path[64];
        std::snprintf(path, sizeof path, "/sys/devices/system/cpu/cpu%d/cpu_capacity", count);
        FILE *file = std::fopen(path, "r");
        if (file == nullptr) break;
        if (std::fscanf(file, "%d", &capacity[count]) != 1) capacity[count] = 0;
        std::fclose(file);
        if (capacity[count] > highest) highest = capacity[count];
    }
    cpu_set_t cores;
    CPU_ZERO(&cores);
    for (int i = 0; i < count; i++) {
        if (highest > 0 && capacity[i] * 100 >= highest * percent) {
            CPU_SET(i, &cores);
            fast++;
        }
    }
    if (fast == 0 || sched_setaffinity(0, sizeof cores, &cores) != 0) return 0;
    return fast;
}

NATIVE(jlong, open)(JNIEnv *env, jobject, jstring path, jstring vad, jint threads) {
    char error[512] = "";
    tinyasr_models *models = tinyasr_load_file(toString(env, path).c_str(), toString(env, vad).c_str(), error, sizeof error);
    if (models == nullptr) {
        fail(env, error);
        return 0;
    }
    tinyasr_set_threads(models, static_cast<uint32_t>(threads));
    return reinterpret_cast<jlong>(new ModelRef(std::make_shared<Model>(models)));
}

/** The languages of the model, separated by commas. */
NATIVE(jbyteArray, languages)(JNIEnv *env, jobject, jlong handle) {
    const tinyasr_models *models = (*reinterpret_cast<ModelRef *>(handle))->models;
    std::string codes;
    for (uint32_t i = 0; i < tinyasr_lang_count(models); i++) {
        if (i > 0) codes += ',';
        codes += tinyasr_lang(models, i);
    }
    return toBytes(env, codes.c_str());
}

NATIVE(void, close)(JNIEnv *, jobject, jlong handle) { delete reinterpret_cast<ModelRef *>(handle); }

NATIVE(jlong, begin)(JNIEnv *env, jobject, jlong handle, jbyteArray language) {
    const ModelRef &model = *reinterpret_cast<ModelRef *>(handle);
    std::string code(static_cast<size_t>(env->GetArrayLength(language)), '\0');
    env->GetByteArrayRegion(language, 0, static_cast<jsize>(code.size()), reinterpret_cast<jbyte *>(&code[0]));
    char error[512] = "";
    tinyasr_session *session = tinyasr_session_new(model->models, code.c_str(), nullptr, 0, 0, error, sizeof error);
    if (session == nullptr) {
        fail(env, error);
        return 0;
    }
    return reinterpret_cast<jlong>(new Session(model, session));
}

NATIVE(jbyteArray, push)(JNIEnv *env, jobject, jlong handle, jfloatArray pcm) {
    const auto count = static_cast<size_t>(env->GetArrayLength(pcm));
    std::unique_ptr<float[]> samples(new float[count]);
    env->GetFloatArrayRegion(pcm, 0, static_cast<jsize>(count), samples.get());
    return toBytes(env, tinyasr_session_push(reinterpret_cast<Session *>(handle)->session, samples.get(), count));
}

NATIVE(jbyteArray, finish)(JNIEnv *env, jobject, jlong handle) {
    return toBytes(env, tinyasr_session_finish(reinterpret_cast<Session *>(handle)->session));
}

NATIVE(void, end)(JNIEnv *, jobject, jlong handle) { delete reinterpret_cast<Session *>(handle); }
