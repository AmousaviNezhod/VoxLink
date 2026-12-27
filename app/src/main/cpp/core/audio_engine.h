#pragma once
// Native real-time audio engine. Owns the Oboe input and output streams, the
// Opus encoder, per-stream decoders, the jitter buffer pool, and the network
// transport. Audio callbacks are realtime-safe: no locks, no allocation, no
// logging, no network I/O.
//
// Threading model:
//   realtime: Oboe input callback  -> captureRing_ (SPSC, bounded write, no blocking)
//   realtime: Oboe output callback <- playbackRing_ <- mix worker
//   nrt:      encodePump thread    -> VAD -> Opus -> UDP send, heartbeats, reaper
//   nrt:      transport recv thread -> handlePacket (control + jitter push)
//
// Remote streams live in fixed slots published with atomics; the output
// callback reads slots lock-free. Jitter buffers and decoders are immortal
// for the session (removed streams are deactivated, not freed) so the
// realtime path can never touch freed memory.

#include <algorithm>
#include <atomic>
#include <cstdint>
#include <functional>
#include <memory>
#include <mutex>
#include <set>
#include <string>
#include <unordered_map>
#include <unordered_set>
#include <vector>

#include <oboe/Oboe.h>
#include <sys/socket.h>
#include <netinet/in.h>

#include "opus_codec.h"
#include "jitter_buffer.h"
#include "ring_buffer.h"
#include "net_transport.h"

namespace voxlink {

constexpr int MAX_REMOTE_SLOTS = 16;
// Covers several native audio bursts while keeping the realtime stack bounded.
constexpr int MAX_RENDER_FRAMES = 2048;
constexpr int64_t HEARTBEAT_INTERVAL_MS = 1500;
constexpr int64_t HOST_TIMEOUT_MS = 6000;
constexpr int64_t CLIENT_TIMEOUT_MS = 6000;
constexpr int64_t ANNOUNCE_INTERVAL_MS = 1000;
constexpr int64_t ROOM_STATE_INTERVAL_MS = 2000;
constexpr int64_t PING_INTERVAL_MS = 2000;

// One remote participant as seen by the realtime playback path.
// Pointers are published with release/acquire on `active`/`bound` — the
// realtime reader uses `bound` as the configuration publication barrier and
// sees a fully-formed slot or an inactive one, never a half-written one.
struct RemoteSlot {
    std::atomic<bool> active{false};
    std::atomic<bool> bound{false};
    std::atomic<bool> resetResidual{false};            // full config published?
    std::atomic<PerStreamJitterBuffer*> jitter{nullptr};  // immortal per session
    std::atomic<OpusDecoder*> decoder{nullptr};           // immortal per session
    std::atomic<std::atomic<float>*> gain{nullptr};       // owned by RemoteState
    std::atomic<std::atomic<bool>*> mute{nullptr};        // owned by RemoteState
    std::string userId;                        // nrt threads only (while inactive)

    // Owned exclusively by the output callback thread — no cross-thread access.
    int16_t pcm_[MAX_RENDER_FRAMES] = {};     // callback-sized per-stream mix scratch
    int16_t residual[FRAME_SAMPLES * 2] = {};  // decoded samples awaiting render
    int residualLen = 0;
};

struct RemoteState {
    std::atomic<float> gain{1.0f};
    std::atomic<bool> mute{false};
    std::atomic<float> level{0.f};   // sender-reported level 0..1
    bool slotBound = false;          // nrt threads only
    RemoteSlot* slot = nullptr;      // nrt threads only
};

struct JoinRequestInfo {
    std::string userId;
    std::string name;
    sockaddr_in addr{};
};

class AudioEngine : public oboe::AudioStreamCallback {
public:
    AudioEngine();
    ~AudioEngine() override;

    // Lifecycle ---------------------------------------------------------------
    // host=true: bind audioPort as hub. host=false: client of hostIp:audioPort.
    bool start(bool host, const std::string& hostIp, int audioPort,
               const std::string& userId, const std::string& userName);
    void stop();
    bool isRunning() const { return running_.load(std::memory_order_acquire); }

    // Client join handshake (start() sends the request; result via listener)
    void sendJoinRequest(uint32_t roomId);
    void sendLeave();

    // Transport controls ------------------------------------------------------
    void setTransmitEnabled(bool on) { transmitting_.store(on, std::memory_order_relaxed); }
    void setMuted(bool m) { muted_.store(m, std::memory_order_relaxed); }
    void setDeafened(bool d) { deafened_.store(d, std::memory_order_relaxed); }
    void setHostMuted(bool m) { hostMuted_.store(m, std::memory_order_relaxed); }
    void setVoiceActivated(bool enabled) { voiceActivated_.store(enabled, std::memory_order_relaxed); }
    void setNoiseGate(float t) { noiseGate_.store(t, std::memory_order_relaxed); }
    void setInputGain(float g) { inputGain_.store(g, std::memory_order_relaxed); }

    // Quality profile: 0 = low-latency (lean bitrate), 1 = high fidelity.
    void setQualityProfile(int profile);

    // Output device routing uses Android AudioDeviceInfo ids; negative = the
    // platform-selected communication output, zero = unchanged.
    void setOutputRoute(int route);
    void recoverStreams();
    void routePair(int input, int output);
    int inputId_ = 0, outputId_ = 0;
    std::atomic<int> captureTicks_{0}, outputTicks_{0};
    int64_t nextCheck_ = 0;
    std::atomic<int> sent_{0}, received_{0}, played_{0};
    void setInputProcessing(bool aec, bool ns);

    void setRemoteMuted(const std::string& userId, bool muted);
    void setRemoteGain(const std::string& userId, float gain);
    void clearRemotes();

    // Host administration (host side; sends packets + updates registry) -------
    void setMaxParticipants(int max) { maxParticipants_ = std::clamp(max, 2, MAX_REMOTE_SLOTS + 1); }
    void setBanList(const std::vector<std::string>& ids);
    std::vector<std::string> banList() const;
    std::string peerIp(const std::string& id) const;
    void grant(const std::string& id, bool on);
    void muteUser(const std::string& userId, bool muted);
    void kickUser(const std::string& userId);
    void banUser(const std::string& userId);
    bool isBanned(const std::string& userId) const;

    // Host announcement (discovery beacon contents) ---------------------------
    void setAnnounceInfo(uint32_t roomId, const std::string& roomName, int maxParticipants);

    // Stats -------------------------------------------------------------------
    uint64_t packetsLost() const { return jitterLossCounter_.load(std::memory_order_relaxed); }
    float inputLevel() const { return inputLevel_.load(std::memory_order_relaxed); }
    float outputLevel() const { return outputLevel_.load(std::memory_order_relaxed); }
    bool isSpeaking() const { return vadSpeaking_.load(std::memory_order_relaxed); }
    int64_t lastRttMs() const { return lastRttMs_.load(std::memory_order_relaxed); }

    // Listeners (invoked on network / pump threads) ---------------------------
    void setRoomListener(std::function<void(const std::vector<RoomMember>&)> fn) { roomListener_ = std::move(fn); }
    void setKickedListener(std::function<void(bool banned)> fn) { kickedListener_ = std::move(fn); }
    void setHostLostListener(std::function<void(bool)> fn) { hostLostListener_ = std::move(fn); }
    void setSpeakingListener(std::function<void(const std::string&, bool, float)> fn) { speakingListener_ = std::move(fn); }
    void setJoinResultListener(std::function<void(bool accepted, int reason)> fn) { joinResultListener_ = std::move(fn); }
    void setHostMuteListener(std::function<void(bool muted)> fn) { hostMuteListener_ = std::move(fn); }
    void setPingListener(std::function<void(int64_t rttMs)> fn) { pingListener_ = std::move(fn); }
    void setJoinRequestListener(std::function<void(const JoinRequestInfo&)> fn) { joinRequestListener_ = std::move(fn); }

private:
    // oboe::AudioStreamCallback
    oboe::DataCallbackResult onAudioReady(oboe::AudioStream* stream, void* audioData, int32_t numFrames) override;
    void onErrorAfterClose(oboe::AudioStream* stream, oboe::Result error) override;

    // realtime paths
    void processCapture(const int16_t* in, int numFrames);
    void renderPlayback(int16_t* out, int numFrames);

    // non-realtime paths
    void encodePump();
    void housekeeping(int64_t nowMs);

    // network-thread packet handling
    void handlePacket(const uint8_t* data, size_t len, const sockaddr_in& from);
    void handleJoinRequest(const uint8_t* data, size_t len, const sockaddr_in& from);
    void handleJoinReply(const uint8_t* data, size_t len, PacketType type);
    void handleAudioPacket(const uint8_t* data, size_t len, const sockaddr_in& from);
    void handleRoomState(const uint8_t* data, size_t len);
    void handleSpeakingState(const uint8_t* data, size_t len, const sockaddr_in& from);
    void handleSmallPacket(const uint8_t* data, size_t len, PacketType type, const sockaddr_in& from);

    // stream slot management (nrt threads only)
    RemoteSlot* acquireSlot(const std::string& userId);
    void deactivateSlot(const std::string& userId);

    void hostBroadcastRoomState();
    void encodersAndBuffersReset();
    void sendAnnounce();
    void sendSpeakingState(const std::string& userId, bool speaking, float level);
    std::vector<uint8_t> buildAnnouncePacket() const;
    void pumpRemoteSpeaking(int64_t now);
    uint32_t guessNetmask() const;

    // members ---------------------------------------------------------------
    std::shared_ptr<oboe::AudioStream> inputStream_;
    std::shared_ptr<oboe::AudioStream> outputStream_;

    std::unique_ptr<OpusEncoder> encoder_;

    // Immortal-per-session decoder + jitter pools (guarded by poolsMutex_,
    // but entries handed to realtime are raw pointers that outlive removal).
    std::mutex poolsMutex_;
    std::unordered_map<std::string, std::unique_ptr<OpusDecoder>> decoderMap_;
    std::unordered_map<std::string, std::unique_ptr<PerStreamJitterBuffer>> jitterMap_;
    std::unordered_map<std::string, std::unique_ptr<RemoteState>> remoteState_;

    RemoteSlot slots_[MAX_REMOTE_SLOTS];

    NetTransport transport_;
    std::unique_ptr<RingBuffer> captureRing_;
    int announceFd_ = -1;   // host discovery beacon socket (SO_BROADCAST)

    std::atomic<bool> running_{false};
    std::atomic<bool> transmitting_{false};
    std::atomic<bool> muted_{false};
    std::atomic<bool> deafened_{false};
    std::atomic<bool> hostMuted_{false};
    std::atomic<bool> voiceActivated_{false};
    std::atomic<bool> vadSpeaking_{false};
    std::atomic<bool> clientAccepted_{false};

    std::atomic<float> inputLevel_{0.f};
    std::atomic<float> outputLevel_{0.f};
    std::atomic<float> noiseGate_{0.15f};
    std::atomic<float> inputGain_{1.0f};
    std::atomic<int> qualityProfile_{1};
    int appliedQualityProfile_ = 1; // encode-pump thread only
    std::atomic<uint64_t> jitterLossCounter_{0};
    std::atomic<int64_t> lastRttMs_{-1};

    std::string userId_;
    std::string userName_;
    bool isHost_ = false;
    std::string hostIp_;
    int audioPort_ = 0;

    // host state (pump/recv threads; guarded where noted)
    std::atomic<int> maxParticipants_{8};
    uint32_t announceRoomId_ = 0;
    std::string announceRoomName_;
    mutable std::mutex banMutex_;
    std::set<std::string> bannedUsers_;
    std::mutex hostMuteMutex_;
    std::unordered_set<std::string> admins_;
    std::atomic<bool> processVoice_{true};
    std::unordered_set<std::string> hostMutedUsers_;

    // mixing scratch (output callback thread only)

    // pacing (pump thread)
    uint32_t outputSeq_ = 0;
    int64_t lastHeartbeatMs_ = 0;
    int64_t lastPingSentMs_ = 0;
    int64_t lastReapMs_ = 0;
    int64_t lastAnnounceSentMs_ = 0;
    int64_t lastRoomStateMs_ = 0;
    std::atomic<int64_t> pendingPingTs_{0};
    bool hostLostNotified_ = false;

    // join handshake retransmit state (set by caller thread, driven by pump)
    std::atomic<uint32_t> joinRoomId_{0};
    std::atomic<int> joinRetryCount_{0};
    std::atomic<int64_t> joinRetryAtMs_{0};
    std::atomic<bool> joinResultSeen_{false};
    std::atomic<int64_t> lastHostActivityMs_{0};

    // per-user last audio sequence (recv thread only) — loss accounting
    std::unordered_map<std::string, uint32_t> lastAudioSeq_;

    // remote speaking activity (recv thread writes, pump thread reads)
    std::mutex speakingMutex_;
    std::unordered_map<std::string, int64_t> remoteSpeakingActivity_;
    std::unordered_map<std::string, bool> remoteSpeakingEmitted_;

    std::thread pumpThread_;
    std::thread mixThread_;
    RingBuffer playbackRing_{16384};
    std::atomic<unsigned> interrupted_{0};
    std::atomic<bool> pumpRunning_{false};

    // listeners
    std::function<void(const std::vector<RoomMember>&)> roomListener_;
    std::function<void(bool)> kickedListener_;
    std::function<void(bool)> hostLostListener_;
    std::function<void(const std::string&, bool, float)> speakingListener_;
    std::function<void(bool, int)> joinResultListener_;
    std::function<void(bool)> hostMuteListener_;
    std::function<void(int64_t)> pingListener_;
    std::function<void(const JoinRequestInfo&)> joinRequestListener_;
};

} // namespace voxlink

