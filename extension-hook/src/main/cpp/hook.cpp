#include <dobby.h>
#include <jni.h>
#include <sys/mman.h>
#include <unistd.h>

#include <iterator>
#include <memory>
#include <string>
#include <string_view>

#include "call_index.h"
#include "lsplant.hpp"
#include "xdl_prefix.h"

namespace {

bool ready = false;

/** LSPlant patches a few of ART's functions; their pages are read-only until asked. */
void *HookNative(void *target, void *replacement) {
    auto page = static_cast<uintptr_t>(sysconf(_SC_PAGESIZE));
    auto start = reinterpret_cast<uintptr_t>(target) & ~(page - 1);
    mprotect(reinterpret_cast<void *>(start), page * 2, PROT_READ | PROT_WRITE | PROT_EXEC);
    void *original = nullptr;
    return DobbyHook(target, replacement, &original) == 0 ? original : nullptr;
}

bool UnhookNative(void *target) { return DobbyDestroy(target) == 0; }

std::string Text(JNIEnv *env, jstring value) {
    const char *chars = env->GetStringUTFChars(value, nullptr);
    if (chars == nullptr) return {};
    std::string out(chars);
    env->ReleaseStringUTFChars(value, chars);
    return out;
}

std::string Describe(const MethodCode &code) {
    return std::to_string(code.units) + (code.always_throws ? "!" : "");
}

/**
 * Called as the library is loaded and at no other time: LSPlant looks up parts
 * of ART that Android only lets a caller see from there.
 */
bool Init(JNIEnv *env) {
    std::unique_ptr<void, decltype(&xdl_close)> art{xdl_open("libart.so", XDL_DEFAULT), xdl_close};
    if (!art) return false;
    lsplant::InitInfo info{
        .inline_hooker = HookNative,
        .inline_unhooker = UnhookNative,
        .art_symbol_resolver = [&](std::string_view name) {
            void *found = xdl_sym(art.get(), name.data(), nullptr);
            return found != nullptr ? found : xdl_dsym(art.get(), name.data(), nullptr);
        },
        .art_symbol_prefix_resolver = [&](std::string_view name) {
            void *found = xdl_sym(art.get(), name.data(), nullptr);
            return found != nullptr ? found : xdl_dsym_prefix(art.get(), name.data(), nullptr);
        }};
    bool done = lsplant::Init(env, info);
    if (env->ExceptionCheck()) env->ExceptionClear();
    return done;
}

jboolean IsReady(JNIEnv *, jclass) { return ready; }

jobject Hook(JNIEnv *env, jclass, jobject target, jobject owner, jobject callback) {
    return ready ? lsplant::Hook(env, target, owner, callback) : nullptr;
}

jboolean Deoptimize(JNIEnv *env, jclass, jobject method) {
    return ready && lsplant::Deoptimize(env, method);
}

jlong OpenIndex(JNIEnv *, jclass) { return reinterpret_cast<jlong>(new CallIndex()); }

void CloseIndex(JNIEnv *, jclass, jlong index) { delete reinterpret_cast<CallIndex *>(index); }

jboolean AddDex(JNIEnv *env, jclass, jlong index, jbyteArray dex) {
    std::vector<uint8_t> bytes(env->GetArrayLength(dex));
    env->GetByteArrayRegion(dex, 0, static_cast<jsize>(bytes.size()), reinterpret_cast<jbyte *>(bytes.data()));
    return reinterpret_cast<CallIndex *>(index)->Add(std::move(bytes));
}

jstring FindCode(JNIEnv *env, jclass, jlong index, jstring cls, jstring name, jstring signature) {
    MethodCode code{};
    if (!reinterpret_cast<CallIndex *>(index)->Find(Text(env, cls), Text(env, name), Text(env, signature), code)) {
        return nullptr;
    }
    return env->NewStringUTF(Describe(code).c_str());
}

jobjectArray CallersOf(JNIEnv *env, jclass, jlong index, jstring name, jstring signature) {
    auto callers = reinterpret_cast<CallIndex *>(index)->CallersOf(Text(env, name), Text(env, signature));
    jclass string = env->FindClass("java/lang/String");
    jobjectArray out = env->NewObjectArray(static_cast<jsize>(callers.size()), string, nullptr);
    if (out == nullptr) return nullptr;
    for (size_t i = 0; i < callers.size(); i++) {
        const Caller &c = callers[i];
        std::string row = c.referenced_class + '\t' + c.class_name + '\t' + c.name + '\t' + c.signature + '\t' + Describe(c.code);
        jstring text = env->NewStringUTF(row.c_str());
        if (text == nullptr) return nullptr;
        env->SetObjectArrayElement(out, static_cast<jsize>(i), text);
        env->DeleteLocalRef(text);
    }
    return out;
}

}  // namespace

extern "C" JNIEXPORT jint JNICALL JNI_OnLoad(JavaVM *vm, void *) {
    JNIEnv *env = nullptr;
    if (vm->GetEnv(reinterpret_cast<void **>(&env), JNI_VERSION_1_6) != JNI_OK) return JNI_ERR;
    jclass owner = env->FindClass("com/music/bitchord/extension/hook/NativeHooks");
    if (owner == nullptr) return JNI_ERR;
    const JNINativeMethod methods[] = {
        {"isReady", "()Z", reinterpret_cast<void *>(IsReady)},
        {"hook", "(Ljava/lang/reflect/Member;Ljava/lang/Object;Ljava/lang/reflect/Method;)Ljava/lang/reflect/Method;",
         reinterpret_cast<void *>(Hook)},
        {"deoptimize", "(Ljava/lang/reflect/Member;)Z", reinterpret_cast<void *>(Deoptimize)},
        {"openIndex", "()J", reinterpret_cast<void *>(OpenIndex)},
        {"closeIndex", "(J)V", reinterpret_cast<void *>(CloseIndex)},
        {"addDex", "(J[B)Z", reinterpret_cast<void *>(AddDex)},
        {"findCode", "(JLjava/lang/String;Ljava/lang/String;Ljava/lang/String;)Ljava/lang/String;",
         reinterpret_cast<void *>(FindCode)},
        {"callersOf", "(JLjava/lang/String;Ljava/lang/String;)[Ljava/lang/String;",
         reinterpret_cast<void *>(CallersOf)},
    };
    if (env->RegisterNatives(owner, methods, std::size(methods)) != JNI_OK) return JNI_ERR;
    ready = Init(env);
    return JNI_VERSION_1_6;
}
