#pragma once
// Structured logging. Categories: AUDIO NETWORK ROOM HOST CLIENT DISCOVERY
// BLUETOOTH AUDIO_DEVICE JNI ERROR. Real-time callbacks must NOT log here.

#include <android/log.h>
#include <cstdarg>

namespace voxlink {

enum class LogCat : int {
    AUDIO = 0, NETWORK, ROOM, HOST, CLIENT, DISCOVERY, BLUETOOTH, AUDIO_DEVICE, JNI, ERR
};

inline const char* catTag(LogCat c) {
    switch (c) {
        case LogCat::AUDIO: return "VL/AUDIO";
        case LogCat::NETWORK: return "VL/NET";
        case LogCat::ROOM: return "VL/ROOM";
        case LogCat::HOST: return "VL/HOST";
        case LogCat::CLIENT: return "VL/CLIENT";
        case LogCat::DISCOVERY: return "VL/DISC";
        case LogCat::BLUETOOTH: return "VL/BT";
        case LogCat::AUDIO_DEVICE: return "VL/ADEV";
        case LogCat::JNI: return "VL/JNI";
        default: return "VL/ERROR";
    }
}

inline void vlog(LogCat c, const char* fmt, ...) {
    va_list args;
    va_start(args, fmt);
    __android_log_vprint(ANDROID_LOG_INFO, catTag(c), fmt, args);
    va_end(args);
}

inline void vlogWarn(LogCat c, const char* fmt, ...) {
    va_list args;
    va_start(args, fmt);
    __android_log_vprint(ANDROID_LOG_WARN, catTag(c), fmt, args);
    va_end(args);
}

inline void vlogErr(LogCat c, const char* fmt, ...) {
    va_list args;
    va_start(args, fmt);
    __android_log_vprint(ANDROID_LOG_ERROR, catTag(c), fmt, args);
    va_end(args);
}

} // namespace voxlink
