#pragma once
// UDP transport for protocol v1. Owns the control socket (bind to audioPort for
// host; ephemeral for client) and provides send/recv with a dispatch callback.
// All socket I/O happens on dedicated threads — never the audio callback.

#include <atomic>
#include <cstdint>
#include <functional>
#include <memory>
#include <mutex>
#include <string>
#include <thread>
#include <unordered_map>
#include <vector>

#include <sys/socket.h>
#include <netinet/in.h>
#include <arpa/inet.h>
#include <unistd.h>

#include "protocol.h"

namespace voxlink {

struct RoomMember {
    std::string userId;
    std::string name;
    bool isHost = false;
    bool isMuted = false;
    bool admin = false;
};

class NetTransport {
public:
    using RecvFn = std::function<void(const uint8_t* data, size_t len,
                                      const sockaddr_in& from)>;
    using SendFn = std::function<void(const uint8_t* data, size_t len,
                                      const std::string& userId)>;

    ~NetTransport() { stop(); }

    // host mode: bind a socket on audioPort; client mode: ephemeral socket
    bool start(bool host, int audioPort, const std::string& hostIp, RecvFn onRecv);
    void stop();
    bool running() const { return running_; }

    // Send a raw packet. Host: to all clients (except optionally sender).
    // Client: always to host.
    void broadcast(const uint8_t* data, size_t len);
    void sendToHost(const uint8_t* data, size_t len);

    // Host bookkeeping ------------------------------------------------------
    void registerClient(const std::string& userId, const std::string& name,
                        const sockaddr_in& addr);
    void removeClient(const std::string& userId);
    void touchClient(const std::string& userId);
    std::string userIdOf(const sockaddr_in& addr) const;
    bool addrOf(const std::string& userId, sockaddr_in& out) const;
    std::vector<std::string> staleClients(int64_t timeoutMs) const;
    std::vector<RoomMember> memberSnapshot() const;
    bool hasAnyClient() const;
    void clearClients();

    void sendRawTo(const sockaddr_in& addr, const uint8_t* data, size_t len);
    void broadcastExcept(const sockaddr_in& exclude, const uint8_t* data, size_t len);

    int sockFd() const { return sockFd_; }
    bool validDestination() const { return hostAddrValid_; }
    bool isHostAddr(const sockaddr_in& addr) const {
        return hostAddrValid_ &&
               addr.sin_addr.s_addr == hostAddr_.sin_addr.s_addr &&
               addr.sin_port == hostAddr_.sin_port;
    }

private:
    void recvLoop();

    int sockFd_ = -1;
    std::atomic<bool> running_{false};
    std::thread recvThread_;

    sockaddr_in hostAddr_{};
    bool hostAddrValid_ = false;
    bool isHost_ = false;

    mutable std::mutex clientsMutex_;
    struct ClientEntry {
        sockaddr_in addr;
        int64_t lastSeenMs = 0;
        std::string name;
    };
    std::unordered_map<std::string, ClientEntry> clients_;

    RecvFn onRecv_;
};

int64_t nowMs();
std::vector<uint8_t> buildHostAnnounce(uint32_t roomId, uint32_t hostId, int audioPort,
                                       int participants, int maxParticipants,
                                       int sampleRateKhz, bool roomFull,
                                       const std::string& roomName, const std::string& hostName);
std::vector<uint8_t> buildJoinRequest(uint32_t roomId, const std::string& userId,
                                      const std::string& name);
std::vector<uint8_t> buildJoinReply(PacketType type, RejectReason reason, uint32_t roomId,
                                    uint16_t sampleRate, uint16_t frameMs);
std::vector<uint8_t> buildSmallPacket(PacketType type, const std::string& userId, uint8_t reason = 0);
std::vector<uint8_t> buildHostPing();
std::vector<uint8_t> buildHostPong(const uint8_t* echoTs, size_t len);
std::vector<uint8_t> buildAudioPacket(const std::string& userId, uint32_t seq,
                                      uint32_t timestampMs, const uint8_t* opus, size_t len,
                                      uint8_t level);
std::vector<uint8_t> buildSpeakingState(const std::string& userId, bool speaking, uint8_t level);
std::vector<uint8_t> buildRoomState(uint32_t roomId, const std::vector<RoomMember>& members,
                                    const std::string& selfId);

} // namespace voxlink

