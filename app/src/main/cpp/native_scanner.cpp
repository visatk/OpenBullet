#include <jni.h>
#include <algorithm>
#include <cctype>
#include <cstdint>
#include <string>
#include <string_view>
#include <vector>

namespace {

bool containsCaseInsensitive(std::string_view haystack, std::string_view needle) {
    if (needle.empty()) return false;
    auto it = std::search(
        haystack.begin(), haystack.end(),
        needle.begin(), needle.end(),
        [](unsigned char a, unsigned char b) {
            return std::tolower(a) == std::tolower(b);
        }
    );
    return it != haystack.end();
}

uint64_t fnv1a64(std::string_view data) {
    uint64_t hash = 14695981039346656037ULL;
    for (unsigned char c : data) {
        hash ^= static_cast<uint64_t>(c);
        hash *= 1099511628211ULL;
    }
    return hash;
}

std::vector<std::string> toStringVector(JNIEnv* env, jobjectArray array) {
    std::vector<std::string> out;
    if (!array) return out;
    jsize len = env->GetArrayLength(array);
    out.reserve(static_cast<size_t>(len));
    for (jsize i = 0; i < len; ++i) {
        auto jstr = static_cast<jstring>(env->GetObjectArrayElement(array, i));
        if (jstr) {
            const jsize utfLen = env->GetStringUTFLength(jstr);
            const char* chars = env->GetStringUTFChars(jstr, nullptr);
            if (chars) {
                out.emplace_back(chars, static_cast<size_t>(utfLen));
                env->ReleaseStringUTFChars(jstr, chars);
            } else {
                out.emplace_back();
            }
            env->DeleteLocalRef(jstr);
        } else {
            out.emplace_back();
        }
    }
    return out;
}

jint classifyResponsePackedInternal(
    JNIEnv* env,
    jstring jBody,
    jobjectArray jSuccessKeys,
    jobjectArray jCustomKeys,
    jobjectArray jFailureKeys
) {
    if (!jBody) return 0;
    const jsize bodyLen = env->GetStringUTFLength(jBody);
    const char* bodyChars = env->GetStringUTFChars(jBody, nullptr);
    if (!bodyChars) return 0;
    std::string_view body(bodyChars, static_cast<size_t>(bodyLen));

    auto failureKeys = toStringVector(env, jFailureKeys);
    for (size_t i = 0; i < failureKeys.size(); ++i) {
        if (containsCaseInsensitive(body, failureKeys[i])) {
            env->ReleaseStringUTFChars(jBody, bodyChars);
            return static_cast<jint>((3u << 24) | (static_cast<uint32_t>(i) & 0x00FFFFFFu));
        }
    }

    auto successKeys = toStringVector(env, jSuccessKeys);
    for (size_t i = 0; i < successKeys.size(); ++i) {
        if (containsCaseInsensitive(body, successKeys[i])) {
            env->ReleaseStringUTFChars(jBody, bodyChars);
            return static_cast<jint>((1u << 24) | (static_cast<uint32_t>(i) & 0x00FFFFFFu));
        }
    }

    auto customKeys = toStringVector(env, jCustomKeys);
    for (size_t i = 0; i < customKeys.size(); ++i) {
        if (containsCaseInsensitive(body, customKeys[i])) {
            env->ReleaseStringUTFChars(jBody, bodyChars);
            return static_cast<jint>((2u << 24) | (static_cast<uint32_t>(i) & 0x00FFFFFFu));
        }
    }

    env->ReleaseStringUTFChars(jBody, bodyChars);
    return 0;
}

}  // namespace

extern "C" {

// Returns: (outcome << 24) | (matchedIndex & 0xFFFFFF), where outcome is 1=HIT, 2=CUSTOM, 3=FAIL, 0=NONE
JNIEXPORT jint JNICALL
Java_com_drkingbd_openbullet_nativeengine_NativeScannerBridge_nativeClassifyResponsePacked(
    JNIEnv* env,
    jobject /* thiz */,
    jstring jBody,
    jobjectArray jSuccessKeys,
    jobjectArray jCustomKeys,
    jobjectArray jFailureKeys
) {
    return classifyResponsePackedInternal(env, jBody, jSuccessKeys, jCustomKeys, jFailureKeys);
}

// Returns: 1 = HIT (success), 2 = CUSTOM, 3 = FAIL, 0 = NONE/TO_CHECK
JNIEXPORT jint JNICALL
Java_com_drkingbd_openbullet_nativeengine_NativeScannerBridge_nativeClassifyResponse(
    JNIEnv* env,
    jobject /* thiz */,
    jstring jBody,
    jobjectArray jSuccessKeys,
    jobjectArray jCustomKeys,
    jobjectArray jFailureKeys
) {
    jint packed = classifyResponsePackedInternal(env, jBody, jSuccessKeys, jCustomKeys, jFailureKeys);
    return static_cast<jint>((static_cast<uint32_t>(packed) >> 24) & 0xFFu);
}

// Fast 64-bit FNV-1a hash + structural pair check
JNIEXPORT jlong JNICALL
Java_com_drkingbd_openbullet_nativeengine_NativeScannerBridge_nativeFastHashLine(
    JNIEnv* env,
    jobject /* thiz */,
    jstring jLine
) {
    if (!jLine) return 0L;
    const jsize lineLen = env->GetStringUTFLength(jLine);
    const char* chars = env->GetStringUTFChars(jLine, nullptr);
    if (!chars) return 0L;
    uint64_t hash = fnv1a64(std::string_view(chars, static_cast<size_t>(lineLen)));
    env->ReleaseStringUTFChars(jLine, chars);
    return static_cast<jlong>(hash);
}

JNIEXPORT jstring JNICALL
Java_com_drkingbd_openbullet_nativeengine_NativeScannerBridge_nativeGetEngineInfo(
    JNIEnv* env,
    jobject /* thiz */
) {
    return env->NewStringUTF("NDK C++17 Fast Scanner Active");
}

}  // extern "C"
