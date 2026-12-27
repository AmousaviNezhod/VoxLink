#include "audio_engine.h"
#include "log.h"
#include "mixer.h"

#include <algorithm>
#include <chrono>
#include <cmath>
#include <cstring>
#include <thread>
#include <sys/resource.h>

#include <arpa/inet.h>
#include <net/if.h>
#include <sys/ioctl.h>

namespace voxlink {

AudioEngine::AudioEngine() = default;

AudioEngine::~AudioEngine() { stop(); }

// ---------------------------------------------------------------------------
// Lifecycle
// ---------------------------------------------------------------------------

bool AudioEngine::start(bool host, const std::string& hostIp, int audioPort,
                        const std::string& userId, const std::string& userName) {
    stop();
    isHost_ = host;
    inputId_ = outputId_ = 0;
    sent_=0; received_=0; played_=0;
    nextCheck_=nowMs()+2500;
    admins_.clear();
    hostMutedUsers_.clear();
    processVoice_ = true;
    hostMuted_ = false;
    muted_ = false;
    deafened_ = false;
    transmitting_ = false;
    hostIp_ = hostIp;
    audioPort_ = audioPort;
    userId_ = userId;
    userName_ = userName;

    // Network first: no point opening hardware if the socket fails
    if (!transport_.start(host, audioPort, hostIp,
                          [this](const uint8_t* d, size_t n, const sockaddr_in& from) {
                              handlePacket(d, n, from);
                          })) {
        vlogErr(LogCat::ERR, "transport start failed");
        return false;
    }

    encoder_ = std::make_unique<OpusEncoder>();
    if (!encoder_->ok()) {
        vlogErr(LogCat::AUDIO, "opus encoder create failed");
        stop();
        return false;
    }

    captureRing_ = std::make_unique<RingBuffer>(8192);  // ~85ms @48k mono s16

    pendingPingTs_ = 0;
    lastHostActivityMs_ = nowMs();
    clientAccepted_ = false;
    hostLostNotified_ = false;
    joinResultSeen_ = false;
    joinRetryCount_ = 0;
    lastAudioSeq_.clear();
    remoteSpeakingEmitted_.clear();

    oboe::AudioStreamBuilder inBuilder;
    inBuilder.setDirection(oboe::Direction::Input)
        ->setPerformanceMode(oboe::PerformanceMode::LowLatency)
        // Shared duplex is more reliable across handsets which can't grant
        // simultaneous exclusive input and output streams.
        ->setSharingMode(oboe::SharingMode::Shared)
        ->setSampleRate(OPUS_SAMPLE_RATE)
        ->setChannelCount(oboe::ChannelCount::Mono)
        ->setFormat(oboe::AudioFormat::I16)
        ->setInputPreset(oboe::InputPreset::VoiceCommunication)
        ->setUsage(oboe::Usage::VoiceCommunication)
        ->setSampleRateConversionQuality(oboe::SampleRateConversionQuality::Medium)
        ->setFormatConversionAllowed(true)
        ->setChannelConversionAllowed(true)
        ->setErrorCallback(this)
        ->setDataCallback(this);

    oboe::Result r = inBuilder.openStream(inputStream_);
    if (r != oboe::Result::OK || !inputStream_) {
        // Some devices reject VOICE_COMMS input; retry with default preset.
        vlogWarn(LogCat::AUDIO, "input VOICE_COMMS failed (%s), retrying default",
                 oboe::convertToText(r));
        inBuilder.setInputPreset(oboe::InputPreset::Generic);
        r = inBuilder.openStream(inputStream_);
        if (r != oboe::Result::OK || !inputStream_) {
            vlogErr(LogCat::AUDIO, "openStream(input) failed: %s", oboe::convertToText(r));
            stop();
            return false;
        }
    }

    oboe::AudioStreamBuilder outBuilder;
    outBuilder.setDirection(oboe::Direction::Output)
        ->setPerformanceMode(oboe::PerformanceMode::LowLatency)
        ->setSharingMode(oboe::SharingMode::Shared)
        ->setSampleRate(OPUS_SAMPLE_RATE)
        ->setChannelCount(oboe::ChannelCount::Mono)
        ->setFormat(oboe::AudioFormat::I16)
        ->setUsage(oboe::Usage::VoiceCommunication)
        ->setContentType(oboe::ContentType::Speech)
        ->setSampleRateConversionQuality(oboe::SampleRateConversionQuality::Medium)
        ->setFormatConversionAllowed(true)
        ->setChannelConversionAllowed(true)
        ->setErrorCallback(this)
        ->setDataCallback(this);

    r = outBuilder.openStream(outputStream_);
    if (r != oboe::Result::OK || !outputStream_) {
        vlogErr(LogCat::AUDIO, "openStream(output) failed: %s", oboe::convertToText(r));
        stop();
        return false;
    }

    r = inputStream_->requestStart();
    if (r != oboe::Result::OK) {
        vlogErr(LogCat::AUDIO, "input requestStart failed: %s", oboe::convertToText(r));
        stop();
        return false;
    }
    r = outputStream_->requestStart();
    if (r != oboe::Result::OK) {
        vlogErr(LogCat::AUDIO, "output requestStart failed: %s", oboe::convertToText(r));
        stop();
        return false;
    }

    appliedQualityProfile_ = qualityProfile_.load(std::memory_order_relaxed);
    encoder_->setProfile(appliedQualityProfile_);
    running_ = true;
    pumpRunning_ = true;
    pumpThread_ = std::thread(&AudioEngine::encodePump, this);
    mixThread_ = std::thread([this] {
        setpriority(PRIO_PROCESS, 0, -10);
        int16_t pcm[FRAME_SAMPLES]{};
        while (running_) {
            // Queue no more than two 20 ms blocks. Device consumption sets the pace.
            if (playbackRing_.size() < sizeof(pcm)) {
                renderPlayback(pcm, FRAME_SAMPLES);
                playbackRing_.write(reinterpret_cast<uint8_t*>(pcm), sizeof(pcm));
            } else {
                std::this_thread::sleep_for(std::chrono::milliseconds(2));
            }
        }
    });

    vlog(LogCat::AUDIO, "engine started host=%d port=%d user=%s",
         host, audioPort, userId.c_str());
    return true;
}

void AudioEngine::stop() {
    running_ = false;
    if (mixThread_.joinable()) mixThread_.join();
    if (pumpRunning_.exchange(false)) {
        if (pumpThread_.joinable()) pumpThread_.join();
    }
    if (inputStream_) {
        inputStream_->stop();
        inputStream_->close();
        inputStream_.reset();
    }
    if (outputStream_) {
        outputStream_->stop();
        outputStream_->close();
        outputStream_.reset();
    }
    if (announceFd_ >= 0) {
        ::close(announceFd_);
        announceFd_ = -1;
    }
    playbackRing_.reset();
    interrupted_ = 0;
    transport_.stop();
    encodersAndBuffersReset();
    vlog(LogCat::AUDIO, "engine stopped");
}

void AudioEngine::encodersAndBuffersReset() {
    {
        std::lock_guard<std::mutex> poolsLock(poolsMutex_);
        decoderMap_.clear();
        jitterMap_.clear();
        remoteState_.clear();
        lastAudioSeq_.clear();
        remoteSpeakingActivity_.clear();
        remoteSpeakingEmitted_.clear();
    }
    for (auto& slot : slots_) {
        // Streams have been stopped and callbacks joined before session reset;
        // safely clear callback-owned spill state before this slot is reused.
        slot.residualLen = 0;
        slot.bound.store(false, std::memory_order_relaxed);
        slot.active.store(false, std::memory_order_release);
        slot.resetResidual.store(false, std::memory_order_relaxed);
        slot.jitter.store(nullptr, std::memory_order_relaxed);
        slot.decoder.store(nullptr, std::memory_order_relaxed);
        slot.gain.store(nullptr, std::memory_order_relaxed);
        slot.mute.store(nullptr, std::memory_order_relaxed);
        slot.userId.clear();
    }
    if (captureRing_) captureRing_->reset();
    outputSeq_ = 0;
    jitterLossCounter_ = 0;
    lastRttMs_ = -1;
    vadSpeaking_ = false;
}

// ---------------------------------------------------------------------------
// Client join/leave
// ---------------------------------------------------------------------------

void AudioEngine::sendJoinRequest(uint32_t roomId) {
    joinRoomId_ = roomId;
    joinRetryCount_ = 12;
    joinRetryAtMs_ = 0;  // send immediately on next housekeeping tick
    vlog(LogCat::CLIENT, "join request armed room=%u", roomId);
}

void AudioEngine::sendLeave() {
    auto pkt = buildSmallPacket(PacketType::LEAVE, userId_);
    if (isHost_) transport_.broadcast(pkt.data(), pkt.size());
    else transport_.sendToHost(pkt.data(), pkt.size());
}

// ---------------------------------------------------------------------------
// Transport controls
// ---------------------------------------------------------------------------

void AudioEngine::setRemoteMuted(const std::string& userId, bool muted) {
    std::lock_guard<std::mutex> lock(poolsMutex_);
    auto it = remoteState_.find(userId);
    if (it != remoteState_.end()) it->second->mute.store(muted, std::memory_order_relaxed);
}

void AudioEngine::setRemoteGain(const std::string& userId, float gain) {
    std::lock_guard<std::mutex> lock(poolsMutex_);
    auto it = remoteState_.find(userId);
    if (it != remoteState_.end()) it->second->gain.store(gain, std::memory_order_relaxed);
}

void AudioEngine::setQualityProfile(int profile) {
    const int normalized = profile == 0 ? 0 : 1;
    qualityProfile_.store(normalized, std::memory_order_relaxed);
    vlog(LogCat::AUDIO, "quality profile -> %d", normalized);
}

void AudioEngine::setOutputRoute(int route) {
    // Negative route follows the platform's communication output; zero means
    // unchanged; positive values are AudioDeviceInfo ids supplied by Kotlin.
    if (route == 0) return;
    if (!outputStream_ && !running_) return;
    vlog(LogCat::AUDIO_DEVICE, "output route -> device %d", route);
    // Rebuild the output stream pinned to the requested sink. Cheaper than a
    // full engine restart and keeps input capture running.
    const bool restartOutput = running_.load(std::memory_order_acquire);
    if (outputStream_) {
        outputStream_->stop();
        outputStream_->close();
        outputStream_.reset();
    }

    oboe::AudioStreamBuilder outBuilder;
    outBuilder.setDirection(oboe::Direction::Output)
        ->setPerformanceMode(oboe::PerformanceMode::LowLatency)
        ->setSharingMode(oboe::SharingMode::Shared)
        ->setSampleRate(OPUS_SAMPLE_RATE)
        ->setChannelCount(oboe::ChannelCount::Mono)
        ->setFormat(oboe::AudioFormat::I16)
        ->setUsage(oboe::Usage::VoiceCommunication)
        ->setContentType(oboe::ContentType::Speech)
        ->setSampleRateConversionQuality(oboe::SampleRateConversionQuality::Medium)
        ->setFormatConversionAllowed(true)
        ->setChannelConversionAllowed(true)
        ->setErrorCallback(this)
        ->setDataCallback(this);
    if (route > 0) outBuilder.setDeviceId(route);
    oboe::Result r = outBuilder.openStream(outputStream_);
    if (r != oboe::Result::OK || !outputStream_) {
        vlogErr(LogCat::AUDIO, "route change openStream failed: %s", oboe::convertToText(r));
        if (!restartOutput) return;
        // The previous stream is already closed; preserve session playback
        // with the platform's default communication route.
        oboe::AudioStreamBuilder fallbackBuilder;
        fallbackBuilder.setDirection(oboe::Direction::Output)
            ->setPerformanceMode(oboe::PerformanceMode::LowLatency)
            ->setSharingMode(oboe::SharingMode::Shared)
            ->setSampleRate(OPUS_SAMPLE_RATE)
            ->setChannelCount(oboe::ChannelCount::Mono)
            ->setFormat(oboe::AudioFormat::I16)
            ->setUsage(oboe::Usage::VoiceCommunication)
            ->setContentType(oboe::ContentType::Speech)
            ->setSampleRateConversionQuality(oboe::SampleRateConversionQuality::Medium)
        ->setFormatConversionAllowed(true)
        ->setChannelConversionAllowed(true)
        ->setErrorCallback(this)
        ->setDataCallback(this);
        r = fallbackBuilder.openStream(outputStream_);
        if (r != oboe::Result::OK || !outputStream_) {
            vlogErr(LogCat::AUDIO, "default output fallback failed: %s", oboe::convertToText(r));
            return;
        }
    }
    if (restartOutput) {
        r = outputStream_->requestStart();
        if (r != oboe::Result::OK) {
            vlogErr(LogCat::AUDIO, "route change requestStart failed: %s", oboe::convertToText(r));
        }
    }
}

void AudioEngine::setInputProcessing(bool aec, bool ns) {
    processVoice_ = aec || ns;
    if (!running_) return;
    vlog(LogCat::AUDIO, "input processing aec=%d ns=%d", aec, ns);

    oboe::AudioStreamBuilder inBuilder;
    inBuilder.setDirection(oboe::Direction::Input)
        ->setPerformanceMode(oboe::PerformanceMode::LowLatency)
        ->setSharingMode(oboe::SharingMode::Shared)
        ->setSampleRate(OPUS_SAMPLE_RATE)
        ->setChannelCount(oboe::ChannelCount::Mono)
        ->setFormat(oboe::AudioFormat::I16)
        ->setUsage(oboe::Usage::VoiceCommunication)
        ->setSampleRateConversionQuality(oboe::SampleRateConversionQuality::Medium)
        ->setFormatConversionAllowed(true)
        ->setChannelConversionAllowed(true)
        ->setErrorCallback(this)
        ->setDataCallback(this);
    // Android exposes a combined communication preset, not separate AEC/NS
    // controls. Build a replacement before touching the active capture stream.
    inBuilder.setInputPreset(aec || ns ? oboe::InputPreset::VoiceCommunication
                                       : oboe::InputPreset::Generic);
    if (inputStream_) {
        inputStream_->stop();
        inputStream_->close();
        inputStream_.reset();
    }
    for (int attempt=0; attempt<3; ++attempt) {
        inBuilder.setDeviceId(attempt==0 ? inputId_ : 0);
        if (attempt==2) inBuilder.setInputPreset(oboe::InputPreset::Generic);
        if (inBuilder.openStream(inputStream_) == oboe::Result::OK && inputStream_) {
            if (inputStream_->requestStart() == oboe::Result::OK) return;
            inputStream_->close();
            inputStream_.reset();
        }
    }
    inputLevel_=0;
    vlogErr(LogCat::AUDIO,"No recording route available");
}

void AudioEngine::clearRemotes() {
    std::lock_guard<std::mutex> lock(poolsMutex_);
    for (auto& [uid, st] : remoteState_) {
        st->mute.store(false, std::memory_order_relaxed);
        st->gain.store(1.0f, std::memory_order_relaxed);
    }
    for (auto& [uid, buf] : jitterMap_) {
        buf->clear();
    }
    // The output callback clears each residual using resetResidual, avoiding
    // a race on its callback-owned scratch state.
}

// ---------------------------------------------------------------------------
// Host administration
// ---------------------------------------------------------------------------

void AudioEngine::setBanList(const std::vector<std::string>& ids) {
    std::lock_guard<std::mutex> lock(banMutex_);
    bannedUsers_.clear();
    bannedUsers_.insert(ids.begin(), ids.end());
}

std::vector<std::string> AudioEngine::banList() const {
    std::lock_guard<std::mutex> lock(banMutex_);
    return {bannedUsers_.begin(), bannedUsers_.end()};
}

bool AudioEngine::isBanned(const std::string& userId) const {
    std::lock_guard<std::mutex> lock(banMutex_);
    return bannedUsers_.count(userId) > 0;
}

std::string AudioEngine::peerIp(const std::string& id) const {
    sockaddr_in addr{};
    char ip[INET_ADDRSTRLEN]{};
    if (isHost_ && transport_.addrOf(id, addr) &&
        inet_ntop(AF_INET, &addr.sin_addr, ip, sizeof(ip))) return ip;
    return "";
}

void AudioEngine::grant(const std::string& id, bool on) {
    if (!isHost_) return;
    {
        std::lock_guard<std::mutex> guard(hostMuteMutex_);
        if (on) admins_.insert(id); else admins_.erase(id);
    }
    hostBroadcastRoomState();
}

void AudioEngine::muteUser(const std::string& userId, bool muted) {
    PacketType t = muted ? PacketType::ADMIN_MUTE : PacketType::ADMIN_UNMUTE;
    auto pkt = buildSmallPacket(t, userId);
    if (!isHost_) { transport_.sendToHost(pkt.data(), pkt.size()); return; }
    transport_.broadcast(pkt.data(), pkt.size());
    {
        std::lock_guard<std::mutex> lock(hostMuteMutex_);
        if (muted) hostMutedUsers_.insert(userId);
        else hostMutedUsers_.erase(userId);
    }
    hostBroadcastRoomState();
    vlog(LogCat::HOST, "mute %s => %d", userId.c_str(), muted);
}

void AudioEngine::kickUser(const std::string& userId) {
    if (!isHost_) {
        auto pkt = buildSmallPacket(PacketType::ADMIN_KICK, userId);
        transport_.sendToHost(pkt.data(), pkt.size());
        return;
    }
    grant(userId, false);
    sockaddr_in addr{};
    if (transport_.addrOf(userId, addr)) {
        auto notif = buildSmallPacket(PacketType::NOTIF_KICKED, userId);
        transport_.sendRawTo(addr, notif.data(), notif.size());
    }
    auto kick = buildSmallPacket(PacketType::ADMIN_KICK, userId);
    transport_.broadcast(kick.data(), kick.size());
    transport_.removeClient(userId);
    deactivateSlot(userId);
    hostBroadcastRoomState();
    vlog(LogCat::HOST, "kicked user=%s", userId.c_str());
}

void AudioEngine::banUser(const std::string& userId) {
    grant(userId, false);
    sockaddr_in addr{};
    if (transport_.addrOf(userId, addr)) {
        auto notif = buildSmallPacket(PacketType::NOTIF_BANNED, userId);
        transport_.sendRawTo(addr, notif.data(), notif.size());
    }
    auto banPkt = buildSmallPacket(PacketType::ADMIN_BAN, userId);
    transport_.broadcast(banPkt.data(), banPkt.size());
    {
        std::lock_guard<std::mutex> lock(banMutex_);
        bannedUsers_.insert(userId);
    }
    transport_.removeClient(userId);
    deactivateSlot(userId);
    hostBroadcastRoomState();
    vlog(LogCat::HOST, "banned user=%s", userId.c_str());
}

// ---------------------------------------------------------------------------
// Discovery beacon (host)
// ---------------------------------------------------------------------------

void AudioEngine::setAnnounceInfo(uint32_t roomId, const std::string& roomName,
                                  int maxParticipants) {
    announceRoomId_ = roomId;
    announceRoomName_ = roomName;
    setMaxParticipants(maxParticipants);
}

std::vector<uint8_t> AudioEngine::buildAnnouncePacket() const {
    int participants = static_cast<int>(transport_.memberSnapshot().size()) + 1;  // + host
    int maxP = maxParticipants_.load(std::memory_order_relaxed);
    bool full = participants >= maxP;
    return buildHostAnnounce(announceRoomId_, 0, audioPort_, participants, maxP,
                             OPUS_SAMPLE_RATE / 1000, full,
                             announceRoomName_, userName_);
}

void AudioEngine::sendAnnounce() {
    if (announceFd_ < 0) {
        announceFd_ = ::socket(AF_INET, SOCK_DGRAM, IPPROTO_UDP);
        if (announceFd_ < 0) return;
        int on = 1;
        ::setsockopt(announceFd_, SOL_SOCKET, SO_BROADCAST, &on, sizeof(on));
        // Bind to the host's LAN address so the beacon leaves via Wi-Fi, not
        // the mobile-data interface (255.255.255.255 default-routes otherwise).
        if (!hostIp_.empty()) {
            sockaddr_in local{};
            local.sin_family = AF_INET;
            local.sin_port = 0;
            if (::inet_pton(AF_INET, hostIp_.c_str(), &local.sin_addr) == 1) {
                ::bind(announceFd_, reinterpret_cast<const sockaddr*>(&local), sizeof(local));
            }
        }
    }
    auto pkt = buildAnnouncePacket();

    // Directed subnet broadcast: derive the real mask from the interface
    // (fall back to /24). Directed broadcasts survive AP isolation better
    // than 255.255.255.255 and never escape the LAN segment.
    uint32_t ip = 0;
    ::inet_pton(AF_INET, hostIp_.c_str(), &ip);
    uint32_t mask = guessNetmask();
    uint32_t subnetBc = ip | ~mask;

    sockaddr_in bc{};
    bc.sin_family = AF_INET;
    bc.sin_port = htons(DISCOVERY_PORT);
    bc.sin_addr.s_addr = subnetBc;
    ::sendto(announceFd_, pkt.data(), pkt.size(), 0,
             reinterpret_cast<const sockaddr*>(&bc), sizeof(bc));
    // Also global broadcast for unusual masks.
    bc.sin_addr.s_addr = INADDR_BROADCAST;
    ::sendto(announceFd_, pkt.data(), pkt.size(), 0,
             reinterpret_cast<const sockaddr*>(&bc), sizeof(bc));
}

uint32_t AudioEngine::guessNetmask() const {
    // Best effort: read the Wi-Fi interface's netmask via ioctl.
    ifreq ifr{};
    int fd = ::socket(AF_INET, SOCK_DGRAM, 0);
    if (fd < 0) return htonl(0xFFFFFF00);  // /24 default
    sockaddr_in* sin = reinterpret_cast<sockaddr_in*>(&ifr.ifr_addr);
    ifr.ifr_addr.sa_family = AF_INET;
    // wlan0 is the overwhelmingly common name; try a small set.
    static const char* candidates[] = {"wlan0", "eth0", "wlan1"};
    uint32_t mask = 0;
    for (const char* name : candidates) {
        std::strncpy(ifr.ifr_name, name, IFNAMSIZ - 1);
        ifr.ifr_name[IFNAMSIZ - 1] = '\0';
        if (::ioctl(fd, SIOCGIFNETMASK, &ifr) == 0 && sin->sin_addr.s_addr != 0) {
            mask = sin->sin_addr.s_addr;
            break;
        }
    }
    ::close(fd);
    return mask != 0 ? mask : htonl(0xFFFFFF00);
}

// ---------------------------------------------------------------------------
// Oboe callbacks (realtime)
// ---------------------------------------------------------------------------

oboe::DataCallbackResult AudioEngine::onAudioReady(oboe::AudioStream* stream,
                                                   void* audioData, int32_t numFrames) {
    if (stream->getDirection() == oboe::Direction::Input) {
        ++captureTicks_;
        processCapture(static_cast<int16_t*>(audioData), numFrames);
        return oboe::DataCallbackResult::Continue;
    }
    ++outputTicks_;
    int16_t* out = static_cast<int16_t*>(audioData);
    // Keep decoding/draining remote streams while deafened so unmuting does not
    // replay stale buffered speech. Suppress only the samples sent to hardware.
    const bool deafened = deafened_.load(std::memory_order_relaxed);
    const auto bytes = static_cast<size_t>(numFrames) * sizeof(int16_t);
    auto* dst = reinterpret_cast<uint8_t*>(out);
    auto count = playbackRing_.read(dst, bytes);
    if (count < bytes) std::memset(dst + count, 0, bytes - count);
    if (deafened) {
        std::memset(out, 0, static_cast<size_t>(numFrames) * sizeof(int16_t));
        outputLevel_.store(0.f, std::memory_order_relaxed);
    }
    return oboe::DataCallbackResult::Continue;
}

void AudioEngine::onErrorAfterClose(oboe::AudioStream* stream, oboe::Result error) {
    if (running_) interrupted_.fetch_or(stream->getDirection() == oboe::Direction::Input ? 1u : 2u);
    vlogErr(LogCat::AUDIO, "oboe error: %s", oboe::convertToText(error));
}

void AudioEngine::routePair(int input, int output) {
    if (!running_) return;
    inputId_ = input;
    outputId_ = output;
    interrupted_.exchange(0);
    setOutputRoute(output > 0 ? output : -1);
    setInputProcessing(processVoice_, processVoice_);
}

void AudioEngine::recoverStreams() {
    if (!running_) return;
    unsigned mask = interrupted_.exchange(0);
    // Some vendor Bluetooth stacks stop delivering callbacks without reporting an error.
    if (nowMs() >= nextCheck_) {
        nextCheck_ = nowMs() + 2500;
        if (captureTicks_.exchange(0) == 0) mask |= 1;
        if (outputTicks_.exchange(0) == 0) mask |= 2;
    }
    if (mask & 1) setInputProcessing(processVoice_, processVoice_);
    if (mask & 2) setOutputRoute(outputId_ > 0 ? outputId_ : -1);
}

void AudioEngine::processCapture(const int16_t* in, int numFrames) {
    if (!captureRing_ || numFrames <= 0) return;
    const size_t bytes = static_cast<size_t>(numFrames) * sizeof(int16_t);
    // Ring capacity and callback sizes are sample-aligned; frame-aligned
    // backlog trimming on the consumer preserves the fixed Opus frame input.
    captureRing_->write(reinterpret_cast<const uint8_t*>(in), bytes);
}

// ---------------------------------------------------------------------------
// Playback render (realtime)
// ---------------------------------------------------------------------------

void AudioEngine::renderPlayback(int16_t* out, int numFrames) {
    if (numFrames <= 0) return;
    float totalSumSq = 0.f;

    // Some Android devices issue callbacks larger than one Opus frame. Process
    // the whole callback in bounded chunks rather than truncating its tail.
    for (int offset = 0; offset < numFrames; ) {
        const int chunkFrames = std::min(MAX_RENDER_FRAMES, numFrames - offset);
        int32_t acc[MAX_RENDER_FRAMES] = {};

        for (auto& slot : slots_) {
            if (!slot.active.load(std::memory_order_acquire) ||
                !slot.bound.load(std::memory_order_acquire)) continue;
            if (slot.resetResidual.exchange(false, std::memory_order_acquire)) {
                slot.residualLen = 0;
            }
            auto* mute = slot.mute.load(std::memory_order_acquire);
            auto* gainPtr = slot.gain.load(std::memory_order_acquire);
            const bool muted = mute && mute->load(std::memory_order_relaxed);
            const float gain = gainPtr ? gainPtr->load(std::memory_order_relaxed) : 1.0f;

            int produced = 0;
            const int residualCopy = std::min(slot.residualLen, chunkFrames);
            if (residualCopy > 0) {
                std::memcpy(slot.pcm_, slot.residual,
                            static_cast<size_t>(residualCopy) * sizeof(int16_t));
                slot.residualLen -= residualCopy;
                if (slot.residualLen > 0) {
                    std::memmove(slot.residual, slot.residual + residualCopy,
                                 static_cast<size_t>(slot.residualLen) * sizeof(int16_t));
                }
                produced = residualCopy;
            }

            auto* jitter = slot.jitter.load(std::memory_order_acquire);
            auto* decoder = slot.decoder.load(std::memory_order_acquire);
            int16_t decoded[FRAME_SAMPLES];
            while (produced < chunkFrames && jitter && decoder) {
                JitterFrame jf;
                bool plc = false;
                const bool got = jitter->pop(jf, plc);
                int decodedFrames = 0;
                if (got && jf.payloadSize > 0) {
                    decodedFrames = decoder->decode(jf.payload.data(),
                        static_cast<int>(jf.payloadSize), decoded, FRAME_SAMPLES);
                } else if (plc) {
                    decodedFrames = jf.payloadSize
                        ? decoder->decode(jf.payload.data(), jf.payloadSize, decoded, FRAME_SAMPLES, true)
                        : decoder->decode(nullptr, 0, decoded, FRAME_SAMPLES);
                    if (decodedFrames < 0) decodedFrames = decoder->decode(nullptr, 0, decoded, FRAME_SAMPLES);
                } else {
                    break;
                }
                if (decodedFrames <= 0) break;
                if (got) ++played_;

                const int copied = std::min(decodedFrames, chunkFrames - produced);
                std::memcpy(slot.pcm_ + produced, decoded,
                            static_cast<size_t>(copied) * sizeof(int16_t));
                produced += copied;
                if (copied < decodedFrames) {
                    slot.residualLen = std::min(decodedFrames - copied,
                                                FRAME_SAMPLES * 2);
                    std::memcpy(slot.residual, decoded + copied,
                                static_cast<size_t>(slot.residualLen) * sizeof(int16_t));
                    break;
                }
                if (!got) break;  // PLC is one frame; resume on the next callback.
            }

            // A muted stream still needs to advance its decoder and jitter
            // clock. Skipping it here lets old speech queue up and play after
            // unmute; only omit its samples from the mix.
            if (!muted) {
                for (int i = 0; i < produced; ++i) {
                    acc[i] += static_cast<int32_t>(static_cast<float>(slot.pcm_[i]) * gain);
                }
            }
        }

        for (int i = 0; i < chunkFrames; ++i) {
            int32_t sample = acc[i];
            if (sample > 32767) sample = 32767;
            else if (sample < -32768) sample = -32768;
            out[offset + i] = static_cast<int16_t>(sample);
            totalSumSq += static_cast<float>(sample) * static_cast<float>(sample);
        }
        offset += chunkFrames;
    }
    outputLevel_.store(std::min(1.f,
        std::sqrt(totalSumSq / static_cast<float>(numFrames)) / 32768.f * 4.f),
        std::memory_order_relaxed);
}

// ---------------------------------------------------------------------------
// Encode pump (non-realtime thread)
// ---------------------------------------------------------------------------

void AudioEngine::encodePump() {
    std::vector<int16_t> pcm(FRAME_SAMPLES);
    std::vector<uint8_t> opusBuf(MAX_OPUS_PAYLOAD);
    int vadOpenFrames = 0;
    int vadHangover = 0;
    float lastIn = 0, lastOut = 0, gain = 1;
    bool constrained = false;
    uint64_t priorLoss = 0;
    int64_t sampleAt = 0, lowerUntil = 0;

    while (pumpRunning_) {
        const size_t want = FRAME_SAMPLES * sizeof(int16_t);
        size_t filled = 0;
        while (filled < want && pumpRunning_) {
            const size_t got = captureRing_ ? captureRing_->read(
                reinterpret_cast<uint8_t*>(pcm.data()) + filled, want - filled) : 0;
            filled += got;
            if (filled < want) {
                std::this_thread::sleep_for(std::chrono::milliseconds(1));
                housekeeping(nowMs());
            }
        }
        if (!pumpRunning_) break;

        // Keep the encode queue close to live. A delayed pump must not replay
        // stale speech from any scheduling stall; discard excess oldest
        // captured bytes on this sole consumer thread.
        constexpr size_t MAX_CAPTURE_BACKLOG = FRAME_SAMPLES * sizeof(int16_t) * 4;
        const size_t backlog = captureRing_ ? captureRing_->size() : 0;
        if (backlog > MAX_CAPTURE_BACKLOG) {
            const size_t staleBytes = backlog - MAX_CAPTURE_BACKLOG;
            const size_t alignedBytes = staleBytes - (staleBytes % sizeof(int16_t));
            if (alignedBytes > 0) captureRing_->discard(alignedBytes);
            // Refill from the newly aligned live queue; don't encode stale
            // samples accumulated before the oversized backlog was trimmed.
            filled = captureRing_->read(
                reinterpret_cast<uint8_t*>(pcm.data()), want);
            if (filled < want) continue;
        }
        int64_t now = nowMs();
        const int requestedProfile = qualityProfile_.load(std::memory_order_relaxed);
        if (now >= sampleAt) {
            auto loss = packetsLost();
            if (loss >= priorLoss + 3 || lastRttMs_.load() > 180) lowerUntil = now + 6000;
            priorLoss = loss;
            sampleAt = now + 1000;
        }
        if (requestedProfile != appliedQualityProfile_ || constrained != (now < lowerUntil)) {
            constrained = now < lowerUntil;
            encoder_->setProfile(requestedProfile, constrained);
            appliedQualityProfile_ = requestedProfile;
        }

        // Apply the configured gain to transmitted PCM as well as the meter;
        // previously it changed VAD sensitivity but not the audible signal.
        const float inputGain = inputGain_.load(std::memory_order_relaxed);
        float sumSq = 0.f;
        const bool clean = processVoice_.load();
        for (int i = 0; i < FRAME_SAMPLES; ++i) {
            // 90 Hz high-pass at 48 kHz for wind and handling rumble.
            float x = pcm[i];
            lastOut = x - lastIn + .9883f * lastOut;
            lastIn = x;
            const int amplified = static_cast<int>((clean ? lastOut : x) * inputGain);
            pcm[i] = static_cast<int16_t>(std::clamp(amplified, -32768, 32767));
            const float s = static_cast<float>(pcm[i]);
            sumSq += s * s;
        }
        float level = std::min(1.f, std::sqrt(sumSq / FRAME_SAMPLES) / 32768.f * 4.f);
        // Smooth gain for quiet voices. Leave the detector on the original level.
        if (clean) {
            float target = level < .045f ? 1.f : std::clamp(.42f / level, .55f, 2.f);
            float delta = (target - gain) * (target < gain ? .35f : .04f) / FRAME_SAMPLES;
            for (auto& sample : pcm) {
                gain += delta;
                sample = static_cast<int16_t>(std::clamp(sample * gain, -32767.f, 32767.f));
            }
        }
        inputLevel_.store(level, std::memory_order_relaxed);

        bool above = level >= noiseGate_.load(std::memory_order_relaxed);
        if (above) { vadOpenFrames++; vadHangover = 15; }
        else { vadOpenFrames = 0; if (vadHangover > 0) vadHangover--; }
        bool speaking = vadOpenFrames >= 2 || (vadHangover > 0 && vadOpenFrames == 0);
        
        

        // transmit gate — host mute is authoritative and checked first
        bool allow;
        if (muted_.load(std::memory_order_relaxed) ||
            hostMuted_.load(std::memory_order_relaxed)) {
            allow = false;
        } else {
            // PTT and the continuous-mic button both drive transmitting_. VAD
            // opens the gate only when that explicit mode is selected.
            allow = transmitting_.load(std::memory_order_relaxed) ||
                    (voiceActivated_.load(std::memory_order_relaxed) && speaking);
        }

        bool audible = allow && speaking;
        if (!audible && vadSpeaking_.exchange(false)) sendSpeakingState(userId_, false, 0);
        if (allow && (isHost_ || clientAccepted_.load(std::memory_order_acquire))) {
            int encoded = encoder_->encode(pcm.data(), opusBuf.data(), MAX_OPUS_PAYLOAD);
            if (encoded > 0) {
                ++sent_;
                if (audible && !vadSpeaking_.exchange(true)) sendSpeakingState(userId_, true, level);
                uint8_t lvl8 = static_cast<uint8_t>(std::min(255.f, level * 255.f));
                auto pkt = buildAudioPacket(userId_, ++outputSeq_,
                                            static_cast<uint32_t>(now & 0xFFFFFFFF),
                                            opusBuf.data(), static_cast<size_t>(encoded),
                                            lvl8);
                if (isHost_) {
                    transport_.broadcast(pkt.data(), pkt.size());
                } else {
                    transport_.sendToHost(pkt.data(), pkt.size());
                }
            }
        }

        housekeeping(now);
    }
}

void AudioEngine::housekeeping(int64_t now) {
    // Client: heartbeat + host-loss watchdog + RTT ping
    if (!isHost_) {
        // JOIN_REQUEST retransmit (moved off the calling thread — callers
        // used to block up to 2s here, freezing the UI).
        if (joinRetryCount_ > 0 &&
            (clientAccepted_.load(std::memory_order_acquire) ||
             (joinResultSeen_ && !clientAccepted_.load(std::memory_order_acquire)))) {
            joinRetryCount_ = 0;  // answered — stop retrying
        } else if (joinRetryCount_ > 0 && now >= joinRetryAtMs_) {
            auto pkt = buildJoinRequest(joinRoomId_, userId_, userName_);
            transport_.sendToHost(pkt.data(), pkt.size());
            --joinRetryCount_;
            joinRetryAtMs_ = now + 400;
        }
        if (now - lastHeartbeatMs_ > HEARTBEAT_INTERVAL_MS) {
            auto hb = buildSmallPacket(PacketType::HEARTBEAT, userId_);
            transport_.sendToHost(hb.data(), hb.size());
            lastHeartbeatMs_ = now;
        }
        if (now - lastPingSentMs_ > PING_INTERVAL_MS) {
            auto ping = buildHostPing();
            transport_.sendToHost(ping.data(), ping.size());
            pendingPingTs_ = now;
            lastPingSentMs_ = now;
        }
        int64_t lastAct = lastHostActivityMs_.load(std::memory_order_relaxed);
        if (clientAccepted_.load(std::memory_order_acquire) &&
            now - lastAct > HOST_TIMEOUT_MS && !hostLostNotified_) {
            hostLostNotified_ = true;
            vlogWarn(LogCat::CLIENT, "host lost (no activity %lldms)",
                     static_cast<long long>(now - lastAct));
            if (hostLostListener_) hostLostListener_(false);
        }
        if (now - lastAct <= HOST_TIMEOUT_MS) hostLostNotified_ = false;
        pumpRemoteSpeaking(now);
        return;
    }

    // Host: beacon + stale-client reaper + keepalive room-state broadcast
    if (now - lastAnnounceSentMs_ > ANNOUNCE_INTERVAL_MS) {
        sendAnnounce();
        lastAnnounceSentMs_ = now;
    }
    // Silent room still owes clients a periodic packet so their host-loss
    // watchdog (6s) doesn't fire during quiet stretches.
    if (now - lastRoomStateMs_ > ROOM_STATE_INTERVAL_MS) {
        lastRoomStateMs_ = now;
        if (transport_.hasAnyClient()) hostBroadcastRoomState();
    }
    if (now - lastReapMs_ > 2000) {
        lastReapMs_ = now;
        for (auto& uid : transport_.staleClients(CLIENT_TIMEOUT_MS)) {
            vlogWarn(LogCat::HOST, "client timeout: %s", uid.c_str());
            transport_.removeClient(uid);
            deactivateSlot(uid);
            hostBroadcastRoomState();
        }
    }
    pumpRemoteSpeaking(now);
}

// Speaking indicator with hysteresis: audio activity refreshes the timestamp;
// the pump converts it to speaking/silent transitions for the UI.
void AudioEngine::pumpRemoteSpeaking(int64_t now) {
    std::vector<std::pair<std::string, bool>> transitions;
    {
        std::lock_guard<std::mutex> lock(speakingMutex_);
        for (auto& [uid, lastMs] : remoteSpeakingActivity_) {
            bool active = now - lastMs < 250;
            bool& emitted = remoteSpeakingEmitted_[uid];
            if (active != emitted) {
                emitted = active;
                transitions.emplace_back(uid, active);
            }
        }
    }
    if (transitions.empty() || !speakingListener_) return;
    for (auto& [uid, active] : transitions) {
        float lvl = 0.f;
        if (active) {
            std::lock_guard<std::mutex> pl(poolsMutex_);
            auto it = remoteState_.find(uid);
            if (it != remoteState_.end()) {
                lvl = it->second->level.load(std::memory_order_relaxed);
            }
        }
        speakingListener_(uid, active, lvl);
    }
}

// ---------------------------------------------------------------------------
// Packet handling (network thread)
// ---------------------------------------------------------------------------

void AudioEngine::handlePacket(const uint8_t* data, size_t len, const sockaddr_in& from) {
    if (len < 3 || data[0] != PACKET_MAGIC || data[2] != PROTOCOL_VERSION) return;
    auto type = static_cast<PacketType>(data[1]);

    if (!isHost_ && !transport_.isHostAddr(from)) return;
    // Any packet from the host proves it's alive — refresh the watchdog.
    if (!isHost_ && transport_.isHostAddr(from)) {
        lastHostActivityMs_ = nowMs();
    }

    switch (type) {
        case PacketType::AUDIO_PACKET:    handleAudioPacket(data, len, from); break;
        case PacketType::JOIN_REQUEST:    handleJoinRequest(data, len, from); break;
        case PacketType::JOIN_ACCEPT:
        case PacketType::JOIN_REJECT:     handleJoinReply(data, len, type); break;
        case PacketType::ROOM_STATE:      handleRoomState(data, len); break;
        case PacketType::SPEAKING_STATE:  handleSpeakingState(data, len, from); break;
        case PacketType::HEARTBEAT:
        case PacketType::LEAVE:
        case PacketType::ADMIN_MUTE:
        case PacketType::ADMIN_UNMUTE:
        case PacketType::ADMIN_KICK:
        case PacketType::ADMIN_BAN:
        case PacketType::NOTIF_KICKED:
        case PacketType::NOTIF_BANNED:
        case PacketType::HOST_PING:
        case PacketType::HOST_PONG:
            handleSmallPacket(data, len, type, from);
            break;
        default:
            break;  // unknown type: ignore
    }
}

void AudioEngine::handleJoinRequest(const uint8_t* data, size_t len, const sockaddr_in& from) {
    if (!isHost_) return;
    Reader r(data, len);
    r.pos = 4;  // magic(1) type(1) proto(1) reserved(1) | roomId u32 at offset 4
    uint32_t roomId = r.u32();
    uint8_t uidLen = r.u8();
    if (!r.ok) return;
    std::string userId = r.str(uidLen);
    uint8_t nameLen = r.u8();
    std::string name = r.str(nameLen);
    if (!r.ok || userId.empty() || userId.size() > 64) return;

    // Room id zero is the explicit direct-IP join path, where no beacon was
    // available to learn the room code. Discovery joins must match the host.
    bool duplicate = name.empty() || name == userName_ || userId == userId_;
    for (const auto& m : transport_.memberSnapshot())
        if (m.userId != userId && m.name == name) duplicate = true;
    if (duplicate || (roomId != 0 && roomId != announceRoomId_)) {
        auto pkt = buildJoinReply(PacketType::JOIN_REJECT, RejectReason::OTHER,
                                  roomId, OPUS_SAMPLE_RATE, FRAME_MS);
        transport_.sendRawTo(from, pkt.data(), pkt.size());
        return;
    }
    if (isBanned(userId)) {
        auto pkt = buildJoinReply(PacketType::JOIN_REJECT, RejectReason::BANNED,
                                  roomId, OPUS_SAMPLE_RATE, FRAME_MS);
        transport_.sendRawTo(from, pkt.data(), pkt.size());
        auto notif = buildSmallPacket(PacketType::NOTIF_BANNED, userId);
        transport_.sendRawTo(from, notif.data(), notif.size());
        return;
    }
    const int maxP = std::clamp(maxParticipants_.load(std::memory_order_relaxed),
                                 2, MAX_REMOTE_SLOTS + 1);
    sockaddr_in previousAddress{};
    const bool alreadyJoined = transport_.addrOf(userId, previousAddress);
    const int current = static_cast<int>(transport_.memberSnapshot().size()) + 1;
    // Duplicate JOIN_REQUEST retries are expected on UDP. Refresh their
    // endpoint below, but don't reject them just because the room is now full.
    if (!alreadyJoined && current >= maxP) {
        auto pkt = buildJoinReply(PacketType::JOIN_REJECT, RejectReason::ROOM_FULL,
                                  roomId, OPUS_SAMPLE_RATE, FRAME_MS);
        transport_.sendRawTo(from, pkt.data(), pkt.size());
        return;
    }

    transport_.registerClient(userId, name, from);
    {
        std::lock_guard<std::mutex> lock(hostMuteMutex_);
        bool hm = hostMutedUsers_.count(userId) > 0;
        // re-assert authoritative mute state toward rejoining client
        if (hm) {
            auto pkt = buildSmallPacket(PacketType::ADMIN_MUTE, userId);
            transport_.sendRawTo(from, pkt.data(), pkt.size());
        }
    }
    auto acc = buildJoinReply(PacketType::JOIN_ACCEPT, RejectReason::OK,
                              roomId, OPUS_SAMPLE_RATE, FRAME_MS);
    transport_.sendRawTo(from, acc.data(), acc.size());
    hostBroadcastRoomState();
    vlog(LogCat::HOST, "join accepted: %s (%s)", userId.c_str(), name.c_str());
}

void AudioEngine::handleJoinReply(const uint8_t* data, size_t len, PacketType type) {
    if (isHost_) return;
    Reader r(data, len);
    r.pos = 3;
    uint8_t reason = r.u8();
    uint32_t roomId = r.u32();
    if (!r.ok || roomId != joinRoomId_.load()) return;
    joinResultSeen_ = true;
    if (type == PacketType::JOIN_ACCEPT) {
        clientAccepted_ = true;
        lastHostActivityMs_ = nowMs();
        vlog(LogCat::CLIENT, "join accepted");
    } else {
        vlogWarn(LogCat::CLIENT, "join rejected reason=%d", reason);
    }
    if (joinResultListener_) joinResultListener_(type == PacketType::JOIN_ACCEPT, reason);
}

void AudioEngine::handleAudioPacket(const uint8_t* data, size_t len, const sockaddr_in& from) {
    if (isHost_ && !transport_.isHostAddr(from) && transport_.userIdOf(from).empty()) {
        // Only clients that completed the join handshake may inject traffic
        // for the hub to relay to the room.
        return;
    }
    Reader r(data, len);
    r.pos = 3;
    uint8_t uidLen = r.u8();
    if (!r.ok || uidLen == 0 || uidLen > 64) return;
    uint32_t seq = r.u32();
    uint32_t tsMs = r.u32();
    uint16_t payloadLen = r.u16();
    uint8_t level = r.u8();
    std::string userId = r.str(uidLen);
    if (!r.ok) return;
    if (isHost_) {
        if (transport_.userIdOf(from) != userId) return;
        std::lock_guard<std::mutex> guard(hostMuteMutex_);
        if (hostMutedUsers_.count(userId)) return;
    }
    if (payloadLen > MAX_OPUS_PAYLOAD || payloadLen == 0) return;
    if (len < r.pos + payloadLen) return;

    std::lock_guard<std::mutex> pl(poolsMutex_);
    // acquire or create per-stream state
    auto stIt = remoteState_.find(userId);
    if (stIt == remoteState_.end()) {
        stIt = remoteState_.emplace(userId, std::make_unique<RemoteState>()).first;
    }
    RemoteState* st = stIt->second.get();

    auto jIt = jitterMap_.find(userId);
    if (jIt == jitterMap_.end()) {
        jIt = jitterMap_.emplace(userId,
                                 std::make_unique<PerStreamJitterBuffer>(FRAME_MS)).first;
    }
    auto dIt = decoderMap_.find(userId);
    if (dIt == decoderMap_.end()) {
        dIt = decoderMap_.emplace(userId, std::make_unique<OpusDecoder>()).first;
    }

    // bind a realtime slot on first packet
    if (!st->slotBound) {
        RemoteSlot* slot = acquireSlot(userId);
        if (!slot) return;  // room full of streams
        slot->jitter.store(jIt->second.get(), std::memory_order_relaxed);
        slot->decoder.store(dIt->second.get(), std::memory_order_relaxed);
        slot->gain.store(&st->gain, std::memory_order_relaxed);
        slot->mute.store(&st->mute, std::memory_order_relaxed);
        // Publish the fully-formed config; the output callback reads `bound`
        // with acquire and either sees every field or none.
        slot->bound.store(true, std::memory_order_release);
        st->slotBound = true;
        st->slot = slot;
    }

    // loss accounting
    auto lsIt = lastAudioSeq_.find(userId);
    if (lsIt == lastAudioSeq_.end()) {
        lastAudioSeq_.emplace(userId, seq);
    } else {
        uint32_t last = lsIt->second;
        uint32_t expect = last + 1;
        if (seq == expect) {
            lsIt->second = seq;
        } else if (seq - expect < 0x80000000u) {
            // forward gap (wrap-safe): count missing frames
            jitterLossCounter_ += seq - expect;
            lsIt->second = seq;
        } else {
            // Reordered or duplicate packet: do not move the high-water mark
            // backwards, or later valid packets will be counted as lost twice.
        }
    }

    // speaking activity for UI hysteresis
    {
        std::lock_guard<std::mutex> sl(speakingMutex_);
        if (level >= 10) remoteSpeakingActivity_[userId] = nowMs();
    }
    st->level.store(static_cast<float>(level) / 255.f, std::memory_order_relaxed);

    // push payload into jitter buffer
    ++received_;
    jIt->second->push(seq, tsMs, data + r.pos, payloadLen);

    // host relays audio from one client to all others (mesh via hub)
    if (isHost_ && !transport_.isHostAddr(from)) {
        transport_.broadcastExcept(from, data, len);
    }
}

void AudioEngine::handleRoomState(const uint8_t* data, size_t len) {
    if (isHost_) return;
    Reader r(data, len);
    r.pos = 3;
    uint8_t count = r.u8();
    uint32_t roomId = r.u32();
    (void)roomId;
    if (!r.ok) return;
    std::vector<RoomMember> members;
    members.reserve(count);
    for (int i = 0; i < count; ++i) {
        if (!r.ok) return;
        uint8_t uidLen = r.u8();
        std::string uid = r.str(uidLen);
        uint8_t nameLen = r.u8();
        std::string name = r.str(nameLen);
        uint8_t flags = r.u8();
        if (!r.ok) return;
        members.push_back(RoomMember{uid, name,
                                     (flags & MF_IS_HOST) != 0,
                                     (flags & MF_IS_MUTED) != 0, (flags & 8) != 0});
    }
    if (!isHost_) {
        for (const auto& m : members) {
            if (m.userId == userId_ && hostMuted_.exchange(m.isMuted) != m.isMuted && hostMuteListener_)
                hostMuteListener_(m.isMuted);
        }
    }
    // Release departed speakers even after many cycles of members joining and leaving.
    std::vector<std::string> gone;
    {
        std::lock_guard<std::mutex> guard(poolsMutex_);
        for (const auto& slot : slots_) {
            if (slot.active && std::none_of(members.begin(), members.end(),
                [&](const RoomMember& m) { return m.userId == slot.userId; })) gone.push_back(slot.userId);
        }
    }
    for (auto& id : gone) deactivateSlot(id);
    if (roomListener_) roomListener_(members);
}

void AudioEngine::handleSpeakingState(const uint8_t* data, size_t len, const sockaddr_in& from) {
    if (isHost_ && !transport_.isHostAddr(from) && transport_.userIdOf(from).empty()) return;
    Reader r(data, len);
    r.pos = 3;
    uint8_t speaking = r.u8();
    uint8_t uidLen = r.u8();
    uint8_t level = r.u8();
    if (!r.ok) return;
    std::string userId = r.str(uidLen);
    if (!r.ok || userId.empty()) return;
    if (isHost_) {
        if (transport_.userIdOf(from) != userId) return;
        std::lock_guard<std::mutex> guard(hostMuteMutex_);
        if (hostMutedUsers_.count(userId)) return;
    }
    if (isHost_ && !transport_.isHostAddr(from)) {
        transport_.broadcastExcept(from, data, len);
    }
    if (speakingListener_) {
        speakingListener_(userId, speaking != 0, static_cast<float>(level) / 255.f);
    }
}

void AudioEngine::handleSmallPacket(const uint8_t* data, size_t len, PacketType type,
                                    const sockaddr_in& from) {
    if (isHost_ && !transport_.isHostAddr(from) &&
        type != PacketType::JOIN_REQUEST && transport_.userIdOf(from).empty()) return;
    if (type == PacketType::HOST_PING || type == PacketType::HOST_PONG) {
        if (len != 11) return;
    }
    Reader r(data, len);
    r.pos = 3;
    (void)r.u8();
    uint8_t uidLen = (type == PacketType::HOST_PING || type == PacketType::HOST_PONG) ? 0 : r.u8();
    if (!r.ok) return;
    std::string userId = r.str(uidLen);
    if (!r.ok) return;

    if (isHost_) {
        auto actor = transport_.userIdOf(from);
        if (type == PacketType::ADMIN_MUTE || type == PacketType::ADMIN_UNMUTE || type == PacketType::ADMIN_KICK) {
            {
                std::lock_guard<std::mutex> guard(hostMuteMutex_);
                if (!admins_.count(actor) || admins_.count(userId) || userId == userId_) return;
            }
            if (type == PacketType::ADMIN_KICK) kickUser(userId);
            else muteUser(userId, type == PacketType::ADMIN_MUTE);
            return;
        }
        if ((type == PacketType::LEAVE || type == PacketType::HEARTBEAT) && actor != userId) return;
    }
    switch (type) {
        case PacketType::HEARTBEAT:
            if (isHost_) {
                transport_.touchClient(userId);
            }
            break;

        case PacketType::LEAVE:
            if (!isHost_) {
                if (clientAccepted_.exchange(false) && hostLostListener_) hostLostListener_(true);
            } else {
                grant(userId, false);
                transport_.removeClient(userId);
                deactivateSlot(userId);
                hostBroadcastRoomState();
                vlog(LogCat::HOST, "left: %s", userId.c_str());
            }
            break;

        case PacketType::HOST_PING:
            // Echo the 8-byte timestamp (bytes 3..10) back as a pong.
            if (len >= 11) {
                auto pong = buildHostPong(data + 3, 8);
                transport_.sendRawTo(from, pong.data(), pong.size());
            }
            break;

        case PacketType::HOST_PONG:
            if (!isHost_ && pendingPingTs_ > 0) {
                int64_t rtt = nowMs() - pendingPingTs_;
                lastRttMs_ = rtt;
                pendingPingTs_ = 0;
                if (pingListener_) pingListener_(rtt);
            }
            break;

        case PacketType::ADMIN_MUTE:
            if (!isHost_ && userId == userId_) {
                transmitting_.store(false, std::memory_order_relaxed);
                hostMuted_.store(true, std::memory_order_relaxed);
                if (hostMuteListener_) hostMuteListener_(true);
                vlog(LogCat::CLIENT, "host muted us");
            }
            break;

        case PacketType::ADMIN_UNMUTE:
            if (!isHost_ && userId == userId_) {
                hostMuted_.store(false, std::memory_order_relaxed);
                if (hostMuteListener_) hostMuteListener_(false);
                vlog(LogCat::CLIENT, "host unmuted us");
            }
            break;

        case PacketType::NOTIF_KICKED:
            if (!isHost_ && userId == userId_) {
                clientAccepted_ = false;
                if (kickedListener_) kickedListener_(false);
            }
            break;

        case PacketType::NOTIF_BANNED:
            if (!isHost_ && userId == userId_) {
                clientAccepted_ = false;
                if (kickedListener_) kickedListener_(true);
            }
            break;

        case PacketType::ADMIN_KICK:
        case PacketType::ADMIN_BAN:
            // informational copies sent to other clients; no local action
            break;

        default:
            break;
    }
}

// ---------------------------------------------------------------------------
// Slot management (nrt threads)
// ---------------------------------------------------------------------------

RemoteSlot* AudioEngine::acquireSlot(const std::string& userId) {
    // Rejoin case: reuse the slot already held by this userId.
    for (auto& slot : slots_) {
        if (slot.active.load(std::memory_order_acquire) && slot.userId == userId) {
            return &slot;
        }
    }
    for (auto& slot : slots_) {
        bool expected = false;
        if (slot.active.compare_exchange_strong(expected, true)) {
            slot.bound.store(false, std::memory_order_relaxed);
            slot.resetResidual.store(true, std::memory_order_release);
            slot.userId = userId;
            return &slot;
        }
    }
    return nullptr;
}

void AudioEngine::deactivateSlot(const std::string& userId) {
    std::lock_guard<std::mutex> guard(poolsMutex_);
    // Order matters: unbind + deactivate first, then clear pool state. The
    // output callback checks bound/active (acquire) before touching pointers,
    // so it never sees freed config; jitter/decoder objects are immortal for
    // the session so any in-flight drain is still safe.
    for (auto& slot : slots_) {
        if (slot.active.load(std::memory_order_acquire) && slot.userId == userId) {
            slot.bound.store(false, std::memory_order_relaxed);
            slot.active.store(false, std::memory_order_release);
            slot.resetResidual.store(true, std::memory_order_release);
            slot.jitter.store(nullptr, std::memory_order_relaxed);
            slot.decoder.store(nullptr, std::memory_order_relaxed);
            slot.gain.store(nullptr, std::memory_order_relaxed);
            slot.mute.store(nullptr, std::memory_order_relaxed);
            slot.userId.clear();
        }
    }
    lastAudioSeq_.erase(userId);
    auto stIt = remoteState_.find(userId);
    if (stIt != remoteState_.end()) {
        stIt->second->slotBound = false;
        stIt->second->slot = nullptr;
    }
}

void AudioEngine::hostBroadcastRoomState() {
    if (!isHost_) return;
    std::vector<RoomMember> members = transport_.memberSnapshot();
    std::unordered_set<std::string> mutedNow;
    {
        std::lock_guard<std::mutex> lock(hostMuteMutex_);
        mutedNow = hostMutedUsers_;
        for (auto& m : members) m.admin = admins_.count(m.userId) != 0;
    }
    // host itself first
    RoomMember self{userId_, userName_, true, mutedNow.count(userId_) > 0};
    members.insert(members.begin(), self);
    for (auto& uid : mutedNow) {
        for (auto& m : members) {
            if (m.userId == uid) m.isMuted = true;
        }
    }
    auto pkt = buildRoomState(announceRoomId_, members, userId_);
    transport_.broadcast(pkt.data(), pkt.size());
    // The host is not a network recipient of its own snapshot, so publish it
    // locally too (otherwise the host UI never sees or administers joiners).
    if (roomListener_) roomListener_(members);
}

void AudioEngine::sendSpeakingState(const std::string& userId, bool speaking, float level) {
    auto pkt = buildSpeakingState(userId, speaking,
                                  static_cast<uint8_t>(std::min(255.f, level * 255.f)));
    if (isHost_) transport_.broadcast(pkt.data(), pkt.size());
    else transport_.sendToHost(pkt.data(), pkt.size());
}

} // namespace voxlink


