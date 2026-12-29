#include <jni.h>
#include <string>
#include <vector>
#include <fstream>
#include <iterator>
#include <mutex>
#include <cstring>
#include <algorithm>
#include "tinyasr.h"
#include "tinylid.h"

static tinyasr_models* g_zh = nullptr;
static tinyasr_models* g_en = nullptr;
static TinylidModel* g_lid = nullptr;
static tinyasr_session* g_session = nullptr;
static std::vector<float> g_pending;
static std::string g_language = "pending";
static std::mutex g_lock;

static std::vector<uint8_t> readBytes(const std::string& p) {
    std::ifstream f(p, std::ios::binary);
    if (!f) return {};
    return std::vector<uint8_t>((std::istreambuf_iterator<char>(f)), std::istreambuf_iterator<char>());
}
static std::string jstr(JNIEnv* env, jstring s) {
    const char* p = env->GetStringUTFChars(s, nullptr);
    std::string out = p ? p : "";
    if (p) env->ReleaseStringUTFChars(s, p);
    return out;
}
static bool createSession(const char* lang, std::string& errOut) {
    tinyasr_models* model = std::strcmp(lang, "en") == 0 ? g_en : g_zh;
    char err[1024] = {0};
    g_session = tinyasr_session_new(model, lang, nullptr, 0, 0, err, sizeof(err));
    if (!g_session) { errOut = err[0] ? err : "创建实时识别会话失败"; return false; }
    g_language = lang;
    return true;
}
static bool chooseLanguage(std::string& errOut, bool forceFallback) {
    if (g_session) return true;
    if (g_pending.empty()) return false;
    char lang[32] = {0}; float probability = 0.0f;
    int detected = tinylid_detect(g_lid, g_pending.data(), g_pending.size(), "zh,en", lang, sizeof(lang), &probability);
    if (detected != 1 && !forceFallback) return false;
    if (detected != 1) std::strcpy(lang, "zh");
    if (!createSession(lang, errOut)) return false;
    return true;
}
static std::string wrapEvents(const char* events) {
    return std::string("{\"language\":\"") + g_language + "\",\"events\":" + (events && *events ? events : "[]") + "}";
}

extern "C" JNIEXPORT jstring JNICALL
Java_org_example_tinyasrime_NativeAsr_initialize(JNIEnv* env, jobject, jstring dir_) {
    std::lock_guard<std::mutex> guard(g_lock);
    if (g_zh && g_en && g_lid) return nullptr;
    std::string dir = jstr(env, dir_);
    std::string vad = dir + "/silero_vad.onnx";
    char err[1024] = {0};
    g_zh = tinyasr_load_file((dir + "/zh.tzf").c_str(), vad.c_str(), err, sizeof(err));
    if (!g_zh) return env->NewStringUTF((std::string("加载中文模型失败：") + err).c_str());
    std::memset(err, 0, sizeof(err));
    g_en = tinyasr_load_file((dir + "/en-ru-uk.tzf").c_str(), vad.c_str(), err, sizeof(err));
    if (!g_en) { tinyasr_free(g_zh); g_zh = nullptr; return env->NewStringUTF((std::string("加载英文模型失败：") + err).c_str()); }
    auto lidBytes = readBytes(dir + "/tinylid.bin");
    if (lidBytes.empty()) return env->NewStringUTF("找不到 tinylid.bin");
    g_lid = tinylid_load(lidBytes.data(), lidBytes.size());
    if (!g_lid) return env->NewStringUTF("TinyLID 模型格式无效");
    auto vadBytes = readBytes(vad);
    if (vadBytes.empty() || tinylid_set_vad(g_lid, vadBytes.data(), vadBytes.size()) != 0)
        return env->NewStringUTF("TinyLID 初始化 VAD 失败");
    tinyasr_set_threads(g_zh, 2);
    tinyasr_set_threads(g_en, 2);
    tinylid_set_threads(g_lid, 2);
    return nullptr;
}

extern "C" JNIEXPORT jstring JNICALL
Java_org_example_tinyasrime_NativeAsr_begin(JNIEnv* env, jobject) {
    std::lock_guard<std::mutex> guard(g_lock);
    if (!g_zh || !g_en || !g_lid) return env->NewStringUTF("模型尚未初始化");
    if (g_session) { tinyasr_session_free(g_session); g_session = nullptr; }
    g_pending.clear(); g_language = "pending";
    return nullptr;
}

extern "C" JNIEXPORT jstring JNICALL
Java_org_example_tinyasrime_NativeAsr_push(JNIEnv* env, jobject, jfloatArray input) {
    std::lock_guard<std::mutex> guard(g_lock);
    jsize n = env->GetArrayLength(input);
    if (n <= 0) return env->NewStringUTF(wrapEvents("[]").c_str());
    std::vector<float> pcm((size_t)n);
    env->GetFloatArrayRegion(input, 0, n, pcm.data());
    if (!g_session) {
        g_pending.insert(g_pending.end(), pcm.begin(), pcm.end());
        // Detect after about 3 seconds; if the clip remains silent, wait up to 8 seconds then default to Chinese.
        std::string err;
        bool ready = g_pending.size() >= 48000 && chooseLanguage(err, g_pending.size() >= 128000);
        if (!ready) return env->NewStringUTF(wrapEvents("[]").c_str());
        const char* raw = tinyasr_session_push(g_session, g_pending.data(), g_pending.size());
        std::string copy = raw ? raw : "[]";
        g_pending.clear();
        return env->NewStringUTF(wrapEvents(copy.c_str()).c_str());
    }
    const char* raw = tinyasr_session_push(g_session, pcm.data(), pcm.size());
    std::string copy = raw ? raw : "[]";
    return env->NewStringUTF(wrapEvents(copy.c_str()).c_str());
}

extern "C" JNIEXPORT jstring JNICALL
Java_org_example_tinyasrime_NativeAsr_finish(JNIEnv* env, jobject) {
    std::lock_guard<std::mutex> guard(g_lock);
    if (!g_session && !g_pending.empty()) {
        std::string err;
        if (!chooseLanguage(err, true)) return env->NewStringUTF(wrapEvents("[]").c_str());
        const char* first = tinyasr_session_push(g_session, g_pending.data(), g_pending.size());
        std::string firstCopy = first ? first : "[]";
        g_pending.clear();
        const char* last = tinyasr_session_finish(g_session);
        std::string lastCopy = last ? last : "[]";
        tinyasr_session_free(g_session); g_session = nullptr;
        // Both event arrays are kept separate so the Kotlin side can consume each event exactly once.
        return env->NewStringUTF((std::string("{\"language\":\"") + g_language + "\",\"events\":" + firstCopy.substr(0, firstCopy.size()-1) + (firstCopy.size() > 2 && lastCopy.size() > 2 ? "," : "") + lastCopy.substr(1) + "}").c_str());
    }
    if (!g_session) return env->NewStringUTF(wrapEvents("[]").c_str());
    const char* raw = tinyasr_session_finish(g_session);
    std::string copy = raw ? raw : "[]";
    tinyasr_session_free(g_session); g_session = nullptr;
    return env->NewStringUTF(wrapEvents(copy.c_str()).c_str());
}

extern "C" JNIEXPORT void JNICALL
Java_org_example_tinyasrime_NativeAsr_close(JNIEnv*, jobject) {
    std::lock_guard<std::mutex> guard(g_lock);
    if (g_session) { tinyasr_session_free(g_session); g_session = nullptr; }
    g_pending.clear();
}
