// Voxlink JNI bridge — small stable interface between Kotlin and the native
// audio engine. One global engine instance; all entry points are cheap
// dispatches. Listener callbacks marshal onto the JVM thread the engine
// invokes them on (network thread / pump thread), attaching as needed.

#include <android/log.h>
#include <jni.h>

#include <atomic>
#include <cstring>
#include <memory>
#include <mutex>
#include <string>
#include <vector>

#include "../core/audio_engine.h"
#include "../core/log.h"

using namespace voxlink;

namespace {

std::unique_ptr<AudioEngine> g_engine;

// Cached JVM / class / method refs (set once from JavaVLCore static init)
JavaVM* g_vm = nullptr;
jclass g_cls = nullptr;
jmethodID g_midRoomState = nullptr;
jmethodID g_midSpeaking = nullptr;
jmethodID g_midKicked = nullptr;
jmethodID g_midHostLost = nullptr;
jmethodID g_midJoinResult = nullptr;
jmethodID g_midHostMute = nullptr;
jmethodID g_midPing = nullptr;

AudioEngine* engine() {
    // Singleton lives for the process lifetime (never destroyed), so the raw
    // pointer stays valid across calls. The mutex only guards the lazy init.
    static std::once_flag initOnce;
    std::call_once(initOnce, [] { g_engine = std::make_unique<AudioEngine>(); });
    return g_engine.get();
}

std::string jstr(JNIEnv* env, jstring s) {
    if (!s) return {};
    const char* c = env->GetStringUTFChars(s, nullptr);
    std::string out = c ? c : "";
    if (c) env->ReleaseStringUTFChars(s, c);
    return out;
}

// Attach the calling native thread to the JVM for a listener callback.
struct JniAttach {
    JNIEnv* env = nullptr;
    bool attached = false;
    explicit JniAttach() {
        if (!g_vm) return;
        if (g_vm->GetEnv(reinterpret_cast<void**>(&env), JNI_VERSION_1_6) == JNI_OK) return;
        if (g_vm->AttachCurrentThread(&env, nullptr) == JNI_OK) attached = true;
    }
    ~JniAttach() {
        if (attached && g_vm) g_vm->DetachCurrentThread();
    }
};

void callRoomState(const std::vector<RoomMember>& members) {
    JniAttach a;
    if (!a.env || !g_cls) return;
    // Compact marshalling: one String per member, "uid\x1Fname\x1Fhost\x1Fmuted".
    // Keeps the JNI surface minimal without a member struct class.
    jclass stringCls = a.env->FindClass("java/lang/String");
    if (!stringCls) return;
    jobjectArray arr = a.env->NewObjectArray(
        static_cast<jsize>(members.size()), stringCls, nullptr);
    if (!arr) { a.env->DeleteLocalRef(stringCls); return; }
    for (size_t i = 0; i < members.size(); ++i) {
        std::string line = members[i].userId;
        line += '\x1F';
        line += members[i].name;
        line += '\x1F';
        line += members[i].isHost ? "1" : "0";
        line += '\x1F';
        line += members[i].isMuted ? "1" : "0";
        line += '\x1F';
        line += members[i].admin ? "1" : "0";
        jstring s = a.env->NewStringUTF(line.c_str());
        a.env->SetObjectArrayElement(arr, static_cast<jsize>(i), s);
        a.env->DeleteLocalRef(s);
    }
    a.env->CallStaticVoidMethod(g_cls, g_midRoomState, arr);
    a.env->DeleteLocalRef(arr);
    a.env->DeleteLocalRef(stringCls);
}

void callSpeaking(const std::string& userId, bool speaking, float level) {
    JniAttach a;
    if (!a.env || !g_cls) return;
    jstring s = a.env->NewStringUTF(userId.c_str());
    a.env->CallStaticVoidMethod(g_cls, g_midSpeaking, s,
                                speaking ? JNI_TRUE : JNI_FALSE,
                                static_cast<jfloat>(level));
    a.env->DeleteLocalRef(s);
}

void callKicked(bool banned) {
    JniAttach a;
    if (!a.env || !g_cls) return;
    a.env->CallStaticVoidMethod(g_cls, g_midKicked, banned ? JNI_TRUE : JNI_FALSE);
}

void callHostLost(bool closed) {
    JniAttach a;
    if (!a.env || !g_cls) return;
    a.env->CallStaticVoidMethod(g_cls, g_midHostLost, closed ? JNI_TRUE : JNI_FALSE);
}

void callJoinResult(bool accepted, int reason) {
    JniAttach a;
    if (!a.env || !g_cls) return;
    a.env->CallStaticVoidMethod(g_cls, g_midJoinResult,
                                accepted ? JNI_TRUE : JNI_FALSE,
                                static_cast<jint>(reason));
}

void callHostMute(bool muted) {
    JniAttach a;
    if (!a.env || !g_cls) return;
    a.env->CallStaticVoidMethod(g_cls, g_midHostMute, muted ? JNI_TRUE : JNI_FALSE);
}

void callPing(int64_t rtt) {
    JniAttach a;
    if (!a.env || !g_cls) return;
    a.env->CallStaticVoidMethod(g_cls, g_midPing, static_cast<jlong>(rtt));
}

} // namespace

extern "C" {

// ---------------------------------------------------------------------------
// Lifecycle
// ---------------------------------------------------------------------------

JNIEXPORT void JNICALL
Java_com_example_core_VoxlinkNative_nativeInit(JNIEnv* env, jobject thiz) {
    if (!g_vm) env->GetJavaVM(&g_vm);
    if (!g_cls) {
        // Kotlin object members are instance methods, so `thiz` is the
        // singleton instance, not a java.lang.Class. Derive the class from
        // it for the GetStaticMethodID lookups — passing the instance
        // itself aborts under CheckJNI.
        jclass cls = env->GetObjectClass(thiz);
        if (!cls) return;
        g_cls = static_cast<jclass>(env->NewGlobalRef(cls));
        g_midRoomState = env->GetStaticMethodID(cls, "onNativeRoomState", "([Ljava/lang/String;)V");
        g_midSpeaking = env->GetStaticMethodID(cls, "onNativeSpeaking", "(Ljava/lang/String;ZF)V");
        g_midKicked = env->GetStaticMethodID(cls, "onNativeKicked", "(Z)V");
        g_midHostLost = env->GetStaticMethodID(cls, "onNativeHostLost", "(Z)V");
        g_midJoinResult = env->GetStaticMethodID(cls, "onNativeJoinResult", "(ZI)V");
        g_midHostMute = env->GetStaticMethodID(cls, "onNativeHostMute", "(Z)V");
        g_midPing = env->GetStaticMethodID(cls, "onNativePing", "(J)V");
        env->DeleteLocalRef(cls);
    }
    AudioEngine* e = engine();
    e->setRoomListener([](const std::vector<RoomMember>& m) { callRoomState(m); });
    e->setSpeakingListener([](const std::string& uid, bool sp, float lvl) {
        callSpeaking(uid, sp, lvl);
    });
    e->setKickedListener([](bool banned) { callKicked(banned); });
    e->setHostLostListener([](bool closed) { callHostLost(closed); });
    e->setJoinResultListener([](bool ok, int reason) { callJoinResult(ok, reason); });
    e->setHostMuteListener([](bool muted) { callHostMute(muted); });
    e->setPingListener([](int64_t rtt) { callPing(rtt); });
}

JNIEXPORT jboolean JNICALL
Java_com_example_core_VoxlinkNative_nativeStart(JNIEnv* env, jclass,
                                                jboolean host, jstring hostIp,
                                                jint audioPort, jstring userId,
                                                jstring userName) {
    AudioEngine* e = engine();
    return e->start(host == JNI_TRUE, jstr(env, hostIp), audioPort,
                    jstr(env, userId), jstr(env, userName)) ? JNI_TRUE : JNI_FALSE;
}

JNIEXPORT void JNICALL
Java_com_example_core_VoxlinkNative_nativeStop(JNIEnv*, jclass) {
    if (g_engine) g_engine->stop();
}

JNIEXPORT jboolean JNICALL
Java_com_example_core_VoxlinkNative_nativeIsRunning(JNIEnv*, jclass) {
    return (g_engine && g_engine->isRunning()) ? JNI_TRUE : JNI_FALSE;
}

JNIEXPORT void JNICALL
Java_com_example_core_VoxlinkNative_nativeSendJoinRequest(JNIEnv*, jclass, jint roomId) {
    engine()->sendJoinRequest(static_cast<uint32_t>(roomId));
}

JNIEXPORT void JNICALL
Java_com_example_core_VoxlinkNative_nativeSendLeave(JNIEnv*, jclass) {
    engine()->sendLeave();
}

// ---------------------------------------------------------------------------
// Transport controls
// ---------------------------------------------------------------------------

JNIEXPORT void JNICALL
Java_com_example_core_VoxlinkNative_nativeSetTransmitEnabled(JNIEnv*, jclass, jboolean on) {
    engine()->setTransmitEnabled(on == JNI_TRUE);
}

JNIEXPORT void JNICALL
Java_com_example_core_VoxlinkNative_nativeSetMuted(JNIEnv*, jclass, jboolean muted) {
    engine()->setMuted(muted == JNI_TRUE);
}

JNIEXPORT void JNICALL
Java_com_example_core_VoxlinkNative_nativeSetDeafened(JNIEnv*, jclass, jboolean d) {
    engine()->setDeafened(d == JNI_TRUE);
}

JNIEXPORT void JNICALL
Java_com_example_core_VoxlinkNative_nativeSetVoiceActivated(JNIEnv*, jclass, jboolean enabled) {
    engine()->setVoiceActivated(enabled == JNI_TRUE);
}

JNIEXPORT void JNICALL
Java_com_example_core_VoxlinkNative_nativeSetNoiseGate(JNIEnv*, jclass, jfloat t) {
    engine()->setNoiseGate(t);
}

JNIEXPORT void JNICALL
Java_com_example_core_VoxlinkNative_nativeSetInputGain(JNIEnv*, jclass, jfloat g) {
    engine()->setInputGain(g);
}

JNIEXPORT void JNICALL
Java_com_example_core_VoxlinkNative_nativeSetQualityProfile(JNIEnv*, jclass, jint profile) {
    engine()->setQualityProfile(static_cast<int>(profile));
}

JNIEXPORT void JNICALL
Java_com_example_core_VoxlinkNative_nativeSetOutputRoute(JNIEnv*, jclass, jint route) {
    engine()->setOutputRoute(static_cast<int>(route));
}

JNIEXPORT void JNICALL
Java_com_example_core_VoxlinkNative_nativeSetInputProcessing(JNIEnv*, jclass,
                                                             jboolean aec, jboolean ns) {
    engine()->setInputProcessing(aec == JNI_TRUE, ns == JNI_TRUE);
}

JNIEXPORT void JNICALL
Java_com_example_core_VoxlinkNative_nativeSetRemoteMuted(JNIEnv* env, jclass,
                                                         jstring userId, jboolean muted) {
    engine()->setRemoteMuted(jstr(env, userId), muted == JNI_TRUE);
}

JNIEXPORT void JNICALL
Java_com_example_core_VoxlinkNative_nativeClearRemotes(JNIEnv*, jclass) {
    engine()->clearRemotes();
}

// ---------------------------------------------------------------------------
// Host administration
// ---------------------------------------------------------------------------

JNIEXPORT void JNICALL
Java_com_example_core_VoxlinkNative_nativeSetAnnounceInfo(JNIEnv* env, jclass,
                                                          jint roomId, jstring roomName,
                                                          jint maxParticipants) {
    engine()->setAnnounceInfo(static_cast<uint32_t>(roomId), jstr(env, roomName),
                              maxParticipants);
}

JNIEXPORT void JNICALL
Java_com_example_core_VoxlinkNative_routePair(JNIEnv*, jobject, jint input, jint output) {
    engine()->routePair(input,output);
}

JNIEXPORT jintArray JNICALL
Java_com_example_core_VoxlinkNative_frameStats(JNIEnv* env, jobject) {
    auto* e=engine();
    jint values[]={e->sent_.load(),e->received_.load(),e->played_.load()};
    auto result=env->NewIntArray(3);
    env->SetIntArrayRegion(result,0,3,values);
    return result;
}

JNIEXPORT void JNICALL
Java_com_example_core_VoxlinkNative_recoverStreams(JNIEnv*, jobject) {
    engine()->recoverStreams();
}

JNIEXPORT jstring JNICALL
Java_com_example_core_VoxlinkNative_peerIp(JNIEnv* env, jobject, jstring id) {
    return env->NewStringUTF(engine()->peerIp(jstr(env,id)).c_str());
}

JNIEXPORT void JNICALL
Java_com_example_core_VoxlinkNative_grant(JNIEnv* env, jobject, jstring id, jboolean on) {
    engine()->grant(jstr(env,id), on == JNI_TRUE);
}

JNIEXPORT void JNICALL
Java_com_example_core_VoxlinkNative_nativeMuteUser(JNIEnv* env, jclass,
                                                   jstring userId, jboolean muted) {
    engine()->muteUser(jstr(env, userId), muted == JNI_TRUE);
}

JNIEXPORT void JNICALL
Java_com_example_core_VoxlinkNative_nativeKickUser(JNIEnv* env, jclass, jstring userId) {
    engine()->kickUser(jstr(env, userId));
}

JNIEXPORT void JNICALL
Java_com_example_core_VoxlinkNative_nativeBanUser(JNIEnv* env, jclass, jstring userId) {
    engine()->banUser(jstr(env, userId));
}

JNIEXPORT void JNICALL
Java_com_example_core_VoxlinkNative_nativeSetBanList(JNIEnv* env, jclass,
                                                     jobjectArray ids) {
    std::vector<std::string> vec;
    jsize n = env->GetArrayLength(ids);
    for (jsize i = 0; i < n; ++i) {
        jstring s = static_cast<jstring>(env->GetObjectArrayElement(ids, i));
        vec.push_back(jstr(env, s));
        env->DeleteLocalRef(s);
    }
    engine()->setBanList(vec);
}

// ---------------------------------------------------------------------------
// Stats
// ---------------------------------------------------------------------------

JNIEXPORT jlong JNICALL
Java_com_example_core_VoxlinkNative_nativePacketsLost(JNIEnv*, jclass) {
    return static_cast<jlong>(engine()->packetsLost());
}

JNIEXPORT jfloat JNICALL
Java_com_example_core_VoxlinkNative_nativeInputLevel(JNIEnv*, jclass) {
    return engine()->inputLevel();
}

JNIEXPORT jfloat JNICALL
Java_com_example_core_VoxlinkNative_nativeOutputLevel(JNIEnv*, jclass) {
    return engine()->outputLevel();
}

JNIEXPORT jlong JNICALL
Java_com_example_core_VoxlinkNative_nativeLastRttMs(JNIEnv*, jclass) {
    return engine()->lastRttMs();
}

} // extern "C"

