#pragma once
// Thin RAII wrappers over libopus. One encoder (own mic), one decoder per
// remote stream. All calls are non-blocking; Opus itself is thread-safe per
// encoder/decoder instance.

#include <cstdint>
#include <memory>
#include <string>
#include <vector>
#include <unordered_map>
#include <opus.h>

namespace voxlink {

constexpr int OPUS_SAMPLE_RATE = 48000;
constexpr int OPUS_CHANNELS = 1;            // mono voice channel
constexpr int FRAME_MS = 20;                // 20ms frames => 960 samples @48k
constexpr int FRAME_SAMPLES = OPUS_SAMPLE_RATE / 1000 * FRAME_MS;  // 960
constexpr int MAX_OPUS_PAYLOAD = 400;       // opus bitrate cap keeps packets small

class OpusEncoder {
public:
    OpusEncoder() {
        int err = 0;
        enc_ = opus_encoder_create(OPUS_SAMPLE_RATE, OPUS_CHANNELS, OPUS_APPLICATION_VOIP, &err);
        ok_ = err == OPUS_OK;
        if (ok_) {
            // ~32 kbps speech: robust on congested production Wi-Fi, crisp voice
            opus_encoder_ctl(enc_, OPUS_SET_BITRATE(32000));
            opus_encoder_ctl(enc_, OPUS_SET_SIGNAL(OPUS_SIGNAL_VOICE));
            opus_encoder_ctl(enc_, OPUS_SET_INBAND_FEC(1));   // survives loss
            opus_encoder_ctl(enc_, OPUS_SET_PACKET_LOSS_PERC(8));
            opus_encoder_ctl(enc_, OPUS_SET_DTX(0));         // keep cadence steady
        }
    }
    ~OpusEncoder() { if (enc_) opus_encoder_destroy(enc_); }
    OpusEncoder(const OpusEncoder&) = delete;
    OpusEncoder& operator=(const OpusEncoder&) = delete;

    bool ok() const { return ok_; }

    // Quality profile: low-latency 16k-style lean bitrate vs full-fidelity.
    void setProfile(int profile, bool congested = false) {
        if (!ok_) return;
        // 0: 16 kbps — minimal airtime, fastest reaction on busy Wi-Fi.
        // 1: 32 kbps — full-band voice clarity.
        opus_encoder_ctl(enc_, OPUS_SET_BITRATE(congested ? (profile == 0 ? 12000 : 20000) : (profile == 0 ? 16000 : 32000)));
    }

    // pcm: FRAME_SAMPLES interleaved (mono) int16 samples. Returns encoded size.
    int encode(const int16_t* pcm, uint8_t* out, int maxOut) {
        if (!ok_) return -1;
        return opus_encode(enc_, pcm, FRAME_SAMPLES, out, maxOut);
    }

private:
    ::OpusEncoder* enc_ = nullptr;
    bool ok_ = false;
};

class OpusDecoder {
public:
    OpusDecoder() {
        int err = 0;
        dec_ = opus_decoder_create(OPUS_SAMPLE_RATE, OPUS_CHANNELS, &err);
        ok_ = err == OPUS_OK;
    }
    ~OpusDecoder() { if (dec_) opus_decoder_destroy(dec_); }
    OpusDecoder(const OpusDecoder&) = delete;
    OpusDecoder& operator=(const OpusDecoder&) = delete;

    bool ok() const { return ok_; }

    // Decode opus payload into PCM. PLC: pass payload=nullptr,len=0.
    int decode(const uint8_t* payload, int len, int16_t* pcmOut, int maxSamples, bool fec = false) {
        if (!ok_) return -1;
        return opus_decode(dec_, payload, len, pcmOut, maxSamples, fec ? 1 : 0);
    }

private:
    ::OpusDecoder* dec_ = nullptr;
    bool ok_ = false;
};

// One decoder per remote sender
class DecoderPool {
public:
    OpusDecoder& get(const std::string& userId) {
        auto it = decoders_.find(userId);
        if (it == decoders_.end()) {
            it = decoders_.emplace(userId, std::make_unique<OpusDecoder>()).first;
        }
        return *it->second;
    }
    void remove(const std::string& userId) { decoders_.erase(userId); }
    void clear() { decoders_.clear(); }

private:
    std::unordered_map<std::string, std::unique_ptr<OpusDecoder>> decoders_;
};

} // namespace voxlink
