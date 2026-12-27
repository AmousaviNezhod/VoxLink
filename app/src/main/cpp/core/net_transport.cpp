#include "net_transport.h"
#include "log.h"

#include <chrono>
#include <cstring>

namespace voxlink {

int64_t nowMs() {
    using namespace std::chrono;
    return duration_cast<milliseconds>(system_clock::now().time_since_epoch()).count();
}

bool NetTransport::start(bool host, int audioPort, const std::string& hostIp, RecvFn onRecv) {
    stop();
    isHost_ = host;
    onRecv_ = std::move(onRecv);

    sockFd_ = ::socket(AF_INET, SOCK_DGRAM, IPPROTO_UDP);
    if (sockFd_ < 0) {
        vlogErr(LogCat::NETWORK, "socket() failed errno=%d", errno);
        return false;
    }

    // Aggressive socket buffering to absorb Wi-Fi jitter bursts
    int rcvBuf = 512 * 1024;
    ::setsockopt(sockFd_, SOL_SOCKET, SO_RCVBUF, &rcvBuf, sizeof(rcvBuf));
    int sndBuf = 128 * 1024;
    ::setsockopt(sockFd_, SOL_SOCKET, SO_SNDBUF, &sndBuf, sizeof(sndBuf));

    if (host) {
        sockaddr_in bindAddr{};
        bindAddr.sin_family = AF_INET;
        bindAddr.sin_addr.s_addr = INADDR_ANY;
        bindAddr.sin_port = htons(static_cast<uint16_t>(audioPort));
        if (::bind(sockFd_, reinterpret_cast<sockaddr*>(&bindAddr), sizeof(bindAddr)) < 0) {
            vlogErr(LogCat::NETWORK, "bind(audioPort=%d) failed errno=%d", audioPort, errno);
            ::close(sockFd_);
            sockFd_ = -1;
            return false;
        }
    } else if (!hostIp.empty()) {
        std::memset(&hostAddr_, 0, sizeof(hostAddr_));
        hostAddr_.sin_family = AF_INET;
        hostAddr_.sin_port = htons(static_cast<uint16_t>(audioPort));
        if (::inet_pton(AF_INET, hostIp.c_str(), &hostAddr_.sin_addr) != 1) {
            vlogErr(LogCat::NETWORK, "invalid host ip: %s", hostIp.c_str());
            ::close(sockFd_);
            sockFd_ = -1;
            return false;
        }
        hostAddrValid_ = true;
    }

    running_ = true;
    recvThread_ = std::thread(&NetTransport::recvLoop, this);
    vlog(LogCat::NETWORK, "transport started host=%d port=%d", host, audioPort);
    return true;
}

void NetTransport::stop() {
    if (running_.exchange(false)) {
        if (sockFd_ >= 0) {
            ::shutdown(sockFd_, SHUT_RDWR);
            ::close(sockFd_);
            sockFd_ = -1;
        }
        if (recvThread_.joinable()) recvThread_.join();
    }
    clearClients();
    hostAddrValid_ = false;
}

void NetTransport::recvLoop() {
    uint8_t buf[2048];
    sockaddr_in from{};
    socklen_t fromLen;
    while (running_) {
        fromLen = sizeof(from);
        ssize_t n = ::recvfrom(sockFd_, buf, sizeof(buf), 0, reinterpret_cast<sockaddr*>(&from), &fromLen);
        if (n < 0) {
            if (!running_) break;
            if (errno == EINTR || errno == EAGAIN || errno == ECONNREFUSED) continue;
            vlogWarn(LogCat::NETWORK, "recvfrom errno=%d", errno);
            std::this_thread::sleep_for(std::chrono::milliseconds(5));
            continue;
        }
        if (n >= 3 && buf[0] == PACKET_MAGIC && buf[2] == PROTOCOL_VERSION) {
            if (onRecv_) onRecv_(buf, static_cast<size_t>(n), from);
        } else {
            vlogWarn(LogCat::NETWORK, "bad envelope dropped len=%zd", n);
        }
    }
}

void NetTransport::registerClient(const std::string& userId, const std::string& name,
                                  const sockaddr_in& addr) {
    std::lock_guard<std::mutex> lock(clientsMutex_);
    auto& e = clients_[userId];
    e.addr = addr;
    e.name = name;
    e.lastSeenMs = nowMs();
}

bool NetTransport::addrOf(const std::string& userId, sockaddr_in& out) const {
    std::lock_guard<std::mutex> lock(clientsMutex_);
    auto it = clients_.find(userId);
    if (it == clients_.end()) return false;
    out = it->second.addr;
    return true;
}

void NetTransport::removeClient(const std::string& userId) {
    std::lock_guard<std::mutex> lock(clientsMutex_);
    clients_.erase(userId);
}

void NetTransport::touchClient(const std::string& userId) {
    std::lock_guard<std::mutex> lock(clientsMutex_);
    auto it = clients_.find(userId);
    if (it != clients_.end()) it->second.lastSeenMs = nowMs();
}

std::string NetTransport::userIdOf(const sockaddr_in& addr) const {
    std::lock_guard<std::mutex> lock(clientsMutex_);
    for (auto& [uid, e] : clients_) {
        if (e.addr.sin_addr.s_addr == addr.sin_addr.s_addr &&
            e.addr.sin_port == addr.sin_port) {
            return uid;
        }
    }
    return {};
}

std::vector<std::string> NetTransport::staleClients(int64_t timeoutMs) const {
    std::lock_guard<std::mutex> lock(clientsMutex_);
    std::vector<std::string> out;
    int64_t cutoff = nowMs() - timeoutMs;
    for (auto& [uid, e] : clients_) {
        if (e.lastSeenMs < cutoff) out.push_back(uid);
    }
    return out;
}

std::vector<RoomMember> NetTransport::memberSnapshot() const {
    std::lock_guard<std::mutex> lock(clientsMutex_);
    std::vector<RoomMember> out;
    out.reserve(clients_.size());
    for (auto& [uid, e] : clients_) {
        out.push_back(RoomMember{uid, e.name, false, false});
    }
    return out;
}

bool NetTransport::hasAnyClient() const {
    std::lock_guard<std::mutex> lock(clientsMutex_);
    return !clients_.empty();
}

void NetTransport::clearClients() {
    std::lock_guard<std::mutex> lock(clientsMutex_);
    clients_.clear();
}

void NetTransport::broadcastExcept(const sockaddr_in& exclude, const uint8_t* data, size_t len) {
    if (sockFd_ < 0 || !running_) return;
    std::lock_guard<std::mutex> lock(clientsMutex_);
    for (auto& [uid, e] : clients_) {
        if (e.addr.sin_addr.s_addr == exclude.sin_addr.s_addr &&
            e.addr.sin_port == exclude.sin_port) {
            continue;
        }
        ::sendto(sockFd_, data, len, 0, reinterpret_cast<const sockaddr*>(&e.addr), sizeof(e.addr));
    }
}

void NetTransport::sendRawTo(const sockaddr_in& addr, const uint8_t* data, size_t len) {
    if (sockFd_ < 0 || !running_) return;
    ::sendto(sockFd_, data, len, 0, reinterpret_cast<const sockaddr*>(&addr), sizeof(addr));
}

void NetTransport::broadcast(const uint8_t* data, size_t len) {
    if (sockFd_ < 0 || !running_) return;
    std::lock_guard<std::mutex> lock(clientsMutex_);
    for (auto& [uid, e] : clients_) {
        ::sendto(sockFd_, data, len, 0, reinterpret_cast<const sockaddr*>(&e.addr), sizeof(e.addr));
    }
}

void NetTransport::sendToHost(const uint8_t* data, size_t len) {
    if (sockFd_ < 0 || !hostAddrValid_) return;
    ::sendto(sockFd_, data, len, 0, reinterpret_cast<const sockaddr*>(&hostAddr_), sizeof(hostAddr_));
}

// ---------------------------------------------------------------------------
// Packet builders
// ---------------------------------------------------------------------------

std::vector<uint8_t> buildHostAnnounce(uint32_t roomId, uint32_t hostId, int audioPort,
                                       int participants, int maxParticipants,
                                       int sampleRateKhz, bool roomFull,
                                       const std::string& roomName, const std::string& hostName) {
    std::vector<uint8_t> b;
    b.reserve(sizeof(AnnounceHeader) + roomName.size() + hostName.size());
    AnnounceHeader h{};
    h.magic = PACKET_MAGIC;
    h.type = static_cast<uint8_t>(PacketType::HOST_ANNOUNCE);
    h.protoVersion = PROTOCOL_VERSION;
    h.roomId = roomId;
    h.hostId = hostId;
    h.audioPort = static_cast<uint16_t>(audioPort);
    h.participantCount = static_cast<uint16_t>(participants);
    h.maxParticipants = static_cast<uint16_t>(maxParticipants);
    h.sampleRateKhz = static_cast<uint8_t>(sampleRateKhz);
    h.flags = roomFull ? 1 : 0;
    h.roomNameLen = static_cast<uint16_t>(roomName.size());
    h.hostNameLen = static_cast<uint16_t>(hostName.size());
    const uint8_t* hp = reinterpret_cast<const uint8_t*>(&h);
    b.insert(b.end(), hp, hp + sizeof(h));
    putStr(b, roomName);
    putStr(b, hostName);
    return b;
}

std::vector<uint8_t> buildJoinRequest(uint32_t roomId, const std::string& userId,
                                      const std::string& name) {
    std::vector<uint8_t> b;
    b.reserve(8 + userId.size() + name.size());
    JoinRequest jr{};
    jr.magic = PACKET_MAGIC;
    jr.type = static_cast<uint8_t>(PacketType::JOIN_REQUEST);
    jr.protoVersion = PROTOCOL_VERSION;
    jr.roomId = roomId;
    jr.userIdLen = static_cast<uint8_t>(userId.size());
    const uint8_t* hp = reinterpret_cast<const uint8_t*>(&jr);
    b.insert(b.end(), hp, hp + sizeof(jr));
    putStr(b, userId);
    b.push_back(static_cast<uint8_t>(name.size()));
    putStr(b, name);
    return b;
}

std::vector<uint8_t> buildJoinReply(PacketType type, RejectReason reason, uint32_t roomId,
                                    uint16_t sampleRate, uint16_t frameMs) {
    std::vector<uint8_t> b;
    b.reserve(sizeof(JoinReply));
    JoinReply r{};
    r.magic = PACKET_MAGIC;
    r.type = static_cast<uint8_t>(type);
    r.protoVersion = PROTOCOL_VERSION;
    r.reason = static_cast<uint8_t>(reason);
    r.roomId = roomId;
    r.sampleRate = sampleRate;
    r.frameMs = frameMs;
    const uint8_t* hp = reinterpret_cast<const uint8_t*>(&r);
    b.insert(b.end(), hp, hp + sizeof(r));
    return b;
}

std::vector<uint8_t> buildSmallPacket(PacketType type, const std::string& userId, uint8_t reason) {
    std::vector<uint8_t> b;
    b.reserve(5 + userId.size());
    SmallPacket sp{};
    sp.magic = PACKET_MAGIC;
    sp.type = static_cast<uint8_t>(type);
    sp.protoVersion = PROTOCOL_VERSION;
    sp.reason = reason;
    sp.userIdLen = static_cast<uint8_t>(userId.size());
    const uint8_t* hp = reinterpret_cast<const uint8_t*>(&sp);
    b.insert(b.end(), hp, hp + sizeof(sp));
    putStr(b, userId);
    return b;
}

std::vector<uint8_t> buildHostPing() {
    std::vector<uint8_t> b(11);  // 3-byte header + 8-byte timestamp
    b[0] = PACKET_MAGIC;
    b[1] = static_cast<uint8_t>(PacketType::HOST_PING);
    b[2] = PROTOCOL_VERSION;
    int64_t ts = nowMs();
    std::memcpy(&b[3], &ts, 8);
    return b;
}

std::vector<uint8_t> buildHostPong(const uint8_t* echoTs, size_t len) {
    std::vector<uint8_t> b(3 + 8);
    b[0] = PACKET_MAGIC;
    b[1] = static_cast<uint8_t>(PacketType::HOST_PONG);
    b[2] = PROTOCOL_VERSION;
    size_t n = len < 8 ? len : 8;
    std::memcpy(&b[3], echoTs, n);
    return b;
}

std::vector<uint8_t> buildAudioPacket(const std::string& userId, uint32_t seq,
                                      uint32_t timestampMs, const uint8_t* opus, size_t len,
                                      uint8_t level) {
    std::vector<uint8_t> b;
    b.reserve(sizeof(AudioHeader) + userId.size() + len);
    AudioHeader h{};
    h.magic = PACKET_MAGIC;
    h.type = static_cast<uint8_t>(PacketType::AUDIO_PACKET);
    h.protoVersion = PROTOCOL_VERSION;
    h.userIdLen = static_cast<uint8_t>(userId.size());
    h.sequence = seq;
    h.timestampMs = timestampMs;
    h.payloadLen = static_cast<uint16_t>(len);
    h.level = level;
    const uint8_t* hp = reinterpret_cast<const uint8_t*>(&h);
    b.insert(b.end(), hp, hp + sizeof(h));
    putStr(b, userId);
    b.insert(b.end(), opus, opus + len);
    return b;
}

std::vector<uint8_t> buildSpeakingState(const std::string& userId, bool speaking, uint8_t level) {
    std::vector<uint8_t> b;
    b.reserve(7 + userId.size());
    SpeakingState ss{};
    ss.magic = PACKET_MAGIC;
    ss.type = static_cast<uint8_t>(PacketType::SPEAKING_STATE);
    ss.protoVersion = PROTOCOL_VERSION;
    ss.isSpeaking = speaking ? 1 : 0;
    ss.userIdLen = static_cast<uint8_t>(userId.size());
    ss.level = level;
    const uint8_t* hp = reinterpret_cast<const uint8_t*>(&ss);
    b.insert(b.end(), hp, hp + sizeof(ss));
    putStr(b, userId);
    return b;
}

std::vector<uint8_t> buildRoomState(uint32_t roomId, const std::vector<RoomMember>& members,
                                    const std::string& selfId) {
    std::vector<uint8_t> b;
    b.reserve(8 + members.size() * 16);
    RoomStateHeader h{};
    h.magic = PACKET_MAGIC;
    h.type = static_cast<uint8_t>(PacketType::ROOM_STATE);
    h.protoVersion = PROTOCOL_VERSION;
    h.memberCount = static_cast<uint8_t>(members.size());
    h.roomId = roomId;
    const uint8_t* hp = reinterpret_cast<const uint8_t*>(&h);
    b.insert(b.end(), hp, hp + sizeof(h));
    for (auto& m : members) {
        b.push_back(static_cast<uint8_t>(m.userId.size()));
        putStr(b, m.userId);
        b.push_back(static_cast<uint8_t>(m.name.size()));
        putStr(b, m.name);
        uint8_t flags = 0;
        if (m.isHost) flags |= MF_IS_HOST;
        if (m.admin) flags |= 8;
        if (m.isMuted) flags |= MF_IS_MUTED;
        if (m.userId == selfId) flags |= MF_IS_SELF;
        b.push_back(flags);
    }
    return b;
}

} // namespace voxlink

