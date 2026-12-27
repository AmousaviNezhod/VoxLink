#pragma once
// Voxlink Protocol v1 — binary wire format over UDP.
//
// Every packet starts with a 1-byte magic 'V' and a 1-byte version+type nibble
// layout. Control packets are JSON-free: fixed binary fields keep parsing
// allocation-free on the receive thread. Audio packets carry Opus frames.
//
// All multi-byte integers are little-endian.

#include <cstdint>
#include <cstring>
#include <string>
#include <vector>

namespace voxlink {

constexpr uint16_t PROTOCOL_VERSION = 1;
constexpr uint16_t DISCOVERY_PORT = 42888;
constexpr uint8_t  PACKET_MAGIC = 0x56;  // 'V'

// Packet type byte (offset 1)
enum class PacketType : uint8_t {
    // Discovery (sent on DISCOVERY_PORT, broadcast)
    HOST_ANNOUNCE      = 0x01,

    // Session
    JOIN_REQUEST       = 0x10,
    JOIN_ACCEPT        = 0x11,
    JOIN_REJECT        = 0x12,
    LEAVE              = 0x13,
    HEARTBEAT          = 0x14,
    HOST_PING          = 0x15,  // client -> host RTT probe
    HOST_PONG          = 0x16,  // host -> client, echoes 8-byte timestamp

    // Administration (host authoritative; sent host -> client)
    ADMIN_MUTE         = 0x20,
    ADMIN_UNMUTE       = 0x21,
    ADMIN_KICK         = 0x22,
    ADMIN_BAN          = 0x23,

    // Room state
    ROOM_STATE         = 0x30,  // full member list snapshot
    SPEAKING_STATE     = 0x31,  // { userId, isSpeaking, level }

    // Audio
    AUDIO_PACKET       = 0x40,  // host<->clients, Opus payload

    // Client-local notifications
    NOTIF_KICKED       = 0x50,  // host tells client it was removed
    NOTIF_BANNED       = 0x51,
};

#pragma pack(push, 1)

// ---- HOST_ANNOUNCE (discovery beacon, ~every 1s) ----
struct AnnounceHeader {
    uint8_t  magic;
    uint8_t  type;          // HOST_ANNOUNCE
    uint8_t  protoVersion;
    uint8_t  reserved;
    uint32_t roomId;
    uint32_t hostId;
    uint16_t audioPort;
    uint16_t participantCount;
    uint16_t maxParticipants;
    uint8_t  sampleRateKhz; // 48 => 48kHz
    uint8_t  flags;         // bit0: roomFull
    uint16_t roomNameLen;
    uint16_t hostNameLen;
    // roomName (utf8, roomNameLen) + hostName (utf8, hostNameLen) follow
};

// ---- JOIN_REQUEST ----
struct JoinRequest {
    uint8_t  magic;
    uint8_t  type;          // JOIN_REQUEST
    uint8_t  protoVersion;
    uint8_t  reserved;
    uint32_t roomId;
    uint8_t  userIdLen;     // identity, NOT ip-derived
    // userId (utf8) + nameLen (1 byte) + name (utf8) follow
};

// ---- JOIN_ACCEPT / JOIN_REJECT ----
struct JoinReply {
    uint8_t  magic;
    uint8_t  type;          // JOIN_ACCEPT / JOIN_REJECT
    uint8_t  protoVersion;
    uint8_t  reason;        // 0=ok, 1=roomFull, 2=banned, 3=kicked, 4=versionMismatch, 5=other
    uint32_t roomId;
    uint16_t sampleRate;    // negotiated room sample rate
    uint16_t frameMs;       // opus frame duration
};

// ---- LEAVE / HEARTBEAT / ADMIN_* / NOTIF_* share a minimal layout ----
struct SmallPacket {
    uint8_t  magic;
    uint8_t  type;
    uint8_t  protoVersion;
    uint8_t  reason;
    uint8_t  userIdLen;
    // userId (utf8) follows
};

// ---- ROOM_STATE: member snapshot ----
struct RoomStateHeader {
    uint8_t  magic;
    uint8_t  type;          // ROOM_STATE
    uint8_t  protoVersion;
    uint8_t  memberCount;
    uint32_t roomId;
    // per member: userIdLen(1) + userId + nameLen(1) + name + flags(1)
    // flags bit0=isHost bit1=isMuted bit2=isSelf
};

// ---- SPEAKING_STATE ----
struct SpeakingState {
    uint8_t  magic;
    uint8_t  type;          // SPEAKING_STATE
    uint8_t  protoVersion;
    uint8_t  isSpeaking;    // 0/1
    uint8_t  userIdLen;
    uint8_t  level;         // 0..255 mapped audio level
    // userId (utf8) follows
};

// ---- AUDIO_PACKET ----
struct AudioHeader {
    uint8_t  magic;
    uint8_t  type;          // AUDIO_PACKET
    uint8_t  protoVersion;
    uint8_t  userIdLen;
    uint32_t sequence;      // per-sender, detects loss/reorder
    uint32_t timestampMs;   // capture timestamp (host clock domain irrelevant)
    uint16_t payloadLen;
    uint8_t  level;         // sender's audio level 0..255 for UI
    // userId (utf8) + opus payload (payloadLen) follow
};

#pragma pack(pop)

// Reject reason codes (JoinReply.reason)
enum class RejectReason : uint8_t {
    OK              = 0,
    ROOM_FULL       = 1,
    BANNED          = 2,
    KICKED          = 3,
    VERSION_MISMATCH= 4,
    OTHER           = 5,
};

// Member flags for ROOM_STATE
enum MemberFlags : uint8_t {
    MF_IS_HOST  = 1 << 0,
    MF_IS_MUTED = 1 << 1,
    MF_IS_SELF  = 1 << 2,
};

// ---------------------------------------------------------------------------
// Serialization helpers (bounds-checked writers)
// ---------------------------------------------------------------------------

inline void putU16(std::vector<uint8_t>& b, uint16_t v) {
    b.push_back(v & 0xFF);
    b.push_back((v >> 8) & 0xFF);
}
inline void putU32(std::vector<uint8_t>& b, uint32_t v) {
    b.push_back(v & 0xFF);
    b.push_back((v >> 8) & 0xFF);
    b.push_back((v >> 16) & 0xFF);
    b.push_back((v >> 24) & 0xFF);
}
inline void putStr(std::vector<uint8_t>& b, const std::string& s) {
    b.insert(b.end(), s.begin(), s.end());
}

struct Reader {
    const uint8_t* data;
    size_t len;
    size_t pos = 0;
    bool ok = true;

    Reader(const uint8_t* d, size_t l) : data(d), len(l) {}

    bool canRead(size_t n) {
        if (pos + n > len) { ok = false; return false; }
        return true;
    }
    uint8_t u8()  { if (!canRead(1)) return 0; return data[pos++]; }
    uint16_t u16(){ if (!canRead(2)) return 0; uint16_t v = data[pos] | (data[pos+1] << 8); pos += 2; return v; }
    uint32_t u32(){ if (!canRead(4)) return 0; uint32_t v = data[pos] | (data[pos+1]<<8) | (data[pos+2]<<16) | (data[pos+3]<<24); pos += 4; return v; }
    std::string str(size_t n) {
        if (!canRead(n)) return {};
        std::string s(reinterpret_cast<const char*>(data + pos), n);
        pos += n;
        return s;
    }
};

// Validate a bare packet envelope: magic + sane version.
inline bool validEnvelope(const uint8_t* data, size_t len) {
    return len >= 3 && data[0] == PACKET_MAGIC;
}

} // namespace voxlink
