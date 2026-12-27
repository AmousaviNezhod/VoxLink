// Host-buildable unit tests for header-only core modules.
// Compiled with clang++ on the build host by scripts/run_core_tests.sh.
// Covers: protocol serialization round-trips, jitter buffer ordering /
// loss / PLC accounting, SPSC ring buffer overrun, mixer gain/clipping.

#include "core/protocol.h"
#include "core/jitter_buffer.h"
#include "core/ring_buffer.h"
#include "core/mixer.h"
#include "core/net_transport.h"

#include <cassert>
#include <chrono>
#include <thread>
#include <cstdio>
#include <cstring>
#include <string>
#include <vector>

using namespace voxlink;

static int g_failures = 0;

#define CHECK(cond) do { \
    if (!(cond)) { \
        std::printf("FAIL %s:%d: %s\n", __FILE__, __LINE__, #cond); \
        ++g_failures; \
    } \
} while (0)

// ---------------------------------------------------------------------------
// Protocol
// ---------------------------------------------------------------------------

static void testAnnounceRoundTrip() {
    auto pkt = buildHostAnnounce(0x12345678, 0xAABBCCDD, 42889, 3, 2, 48,
                                 /*roomFull=*/false, "Game Night", "PlayerOne");
    CHECK(pkt.size() > 20);
    CHECK(pkt[0] == PACKET_MAGIC);
    CHECK(pkt[1] == (uint8_t)PacketType::HOST_ANNOUNCE);
    CHECK(pkt[2] == PROTOCOL_VERSION);

    Reader r(pkt.data(), pkt.size());
    CHECK(r.u8() == PACKET_MAGIC);
    CHECK(r.u8() == (uint8_t)PacketType::HOST_ANNOUNCE);
    CHECK(r.u8() == 1);            // proto version
    r.u8();                        // reserved
    CHECK(r.u32() == 0x12345678);  // roomId
    CHECK(r.u32() == 0xAABBCCDD);  // hostId
    CHECK(r.u16() == 42889);       // audioPort
    CHECK(r.u16() == 3);           // participants
    CHECK(r.u16() == 2);           // max — NOTE: source order is participants,max
    CHECK(r.u8() == 48);           // sampleRateKhz
    CHECK(r.u8() == 0);            // flags: not full
    uint16_t roomLen = r.u16();
    uint16_t hostLen = r.u16();
    std::string roomName = r.str(roomLen);
    std::string hostName = r.str(hostLen);
    CHECK(r.ok);
    CHECK(roomName == "Game Night");
    CHECK(hostName == "PlayerOne");
}

static void testJoinRequestRoundTrip() {
    auto pkt = buildJoinRequest(777, "user-abc123", "amir");
    Reader r(pkt.data(), pkt.size());
    CHECK(r.u8() == PACKET_MAGIC);
    CHECK(r.u8() == (uint8_t)PacketType::JOIN_REQUEST);
    CHECK(r.u8() == 1);
    r.u8();
    CHECK(r.u32() == 777);
    uint8_t uidLen = r.u8();
    std::string uid = r.str(uidLen);
    uint8_t nameLen = r.u8();
    std::string name = r.str(nameLen);
    CHECK(r.ok);
    CHECK(uid == "user-abc123");
    CHECK(name == "amir");
}

static void testJoinReply() {
    auto pkt = buildJoinReply(PacketType::JOIN_REJECT, RejectReason::ROOM_FULL,
                              42, 48000, 20);
    Reader r(pkt.data(), pkt.size());
    CHECK(r.u8() == PACKET_MAGIC);
    CHECK(r.u8() == (uint8_t)PacketType::JOIN_REJECT);
    CHECK(r.u8() == 1);
    CHECK(r.u8() == (uint8_t)RejectReason::ROOM_FULL);
    CHECK(r.u32() == 42);
    CHECK(r.u16() == 48000);
    CHECK(r.u16() == 20);
    CHECK(r.ok);
}

static void testSmallPacketRoundTrip() {
    auto pkt = buildSmallPacket(PacketType::ADMIN_MUTE, "target-user");
    Reader r(pkt.data(), pkt.size());
    CHECK(r.u8() == PACKET_MAGIC);
    CHECK(r.u8() == (uint8_t)PacketType::ADMIN_MUTE);
    CHECK(r.u8() == 1);
    CHECK(r.u8() == 0);  // reason
    uint8_t uidLen = r.u8();
    std::string uid = r.str(uidLen);
    CHECK(r.ok);
    CHECK(uid == "target-user");
    CHECK(pkt.size() == 5 + uid.size());
}

static void testPingPongEcho() {
    auto ping = buildHostPing();
    CHECK(ping.size() == 11);
    CHECK(ping[0] == PACKET_MAGIC);
    CHECK(ping[1] == (uint8_t)PacketType::HOST_PING);

    auto pong = buildHostPong(ping.data() + 3, 8);
    CHECK(pong.size() == 11);
    CHECK(pong[1] == (uint8_t)PacketType::HOST_PONG);
    CHECK(std::memcmp(pong.data() + 3, ping.data() + 3, 8) == 0);
}

static void testAudioPacketRoundTrip() {
    uint8_t opus[] = {0xFC, 0xFF, 0xFE, 0x01, 0x02, 0x03};
    auto pkt = buildAudioPacket("speaker-1", 987654321u, 123456789u, opus, sizeof(opus), 200);
    Reader r(pkt.data(), pkt.size());
    CHECK(r.u8() == PACKET_MAGIC);
    CHECK(r.u8() == (uint8_t)PacketType::AUDIO_PACKET);
    CHECK(r.u8() == 1);
    uint8_t uidLen = r.u8();
    CHECK(r.u32() == 987654321u);
    CHECK(r.u32() == 123456789u);
    uint16_t payloadLen = r.u16();
    CHECK(r.u8() == 200);
    std::string uid = r.str(uidLen);
    CHECK(uid == "speaker-1");
    CHECK(payloadLen == sizeof(opus));
    std::string payload = r.str(payloadLen);
    CHECK(std::memcmp(payload.data(), opus, sizeof(opus)) == 0);
    CHECK(r.ok);
}

static void testTruncatedPacketRejected() {
    auto pkt = buildJoinRequest(1, "user", "name");
    // Every truncation of a valid packet must be detectable / non-crashing.
    for (size_t cut = 0; cut < pkt.size(); ++cut) {
        Reader r(pkt.data(), cut);
        r.u8(); r.u8(); r.u8(); r.u8();
        r.u32();
        uint8_t uidLen = r.u8();
        r.str(uidLen);
        uint8_t nameLen = r.u8();
        r.str(nameLen);
        if (cut < pkt.size()) CHECK(!r.ok);
    }
    CHECK(validEnvelope(pkt.data(), pkt.size()));
    CHECK(!validEnvelope(pkt.data(), 2));       // too short
    CHECK(!validEnvelope(pkt.data() + 1, 10));  // bad magic
}

// ---------------------------------------------------------------------------
// Jitter buffer
// ---------------------------------------------------------------------------

static void testJitterOrderedAndDedup() {
    PerStreamJitterBuffer jb(20);
    uint8_t payloadA[4] = {1, 2, 3, 4};
    uint8_t payloadB[4] = {5, 6, 7, 8};

    jb.push(1, 0, payloadA, 4);
    jb.push(3, 0, payloadB, 4);
    jb.push(2, 0, payloadB, 4);  // fills gap between 1 and 3
    jb.push(2, 0, payloadB, 4);  // duplicate — depth now 3 = target

    JitterFrame f;
    bool plc = false;
    // Warm-up: target depth 2
    CHECK(jb.pop(f, plc));
    CHECK(f.sequence == 1);
    CHECK(jb.pop(f, plc));
    CHECK(f.sequence == 2);
    CHECK(jb.pop(f, plc));
    CHECK(f.sequence == 3);
    CHECK(!jb.pop(f, plc));
    CHECK(jb.lostCount() == 0);
}

static void testJitterLossAccounting() {
    PerStreamJitterBuffer jb(20);
    uint8_t payload[4] = {9, 9, 9, 9};
    jb.push(1, 0, payload, 4);
    jb.push(4, 0, payload, 4);   // gap of 2 (seq 2,3 lost)
    jb.push(5, 0, payload, 4);   // reach warm-up depth (target = 3)
    JitterFrame f;
    bool plc = false;
    jb.pop(f, plc);
    jb.pop(f, plc);
    CHECK(jb.lostCount() == 2);  // counted at pop: seq 4 advanced past 2,3
}

static void testJitterReorderingDuringWarmup() {
    PerStreamJitterBuffer jb(20);
    uint8_t payload[4] = {7, 8, 9, 10};

    // The first packet arrives, but playout must wait for its pre-roll. A
    // modestly reordered sequence arriving before warmup is sorted before
    // selecting the initial playout sequence.
    jb.push(100, 0, payload, 4);
    JitterFrame f;
    bool plc = false;
    CHECK(!jb.pop(f, plc));
    CHECK(plc);
    jb.push(102, 40, payload, 4);
    jb.push(101, 20, payload, 4);
    jb.push(103, 60, payload, 4);

    CHECK(jb.pop(f, plc));
    CHECK(f.sequence == 100);
    CHECK(jb.pop(f, plc));
    CHECK(f.sequence == 101);
    CHECK(jb.pop(f, plc));
    CHECK(f.sequence == 102);
    CHECK(jb.pop(f, plc));
    CHECK(f.sequence == 103);
}

static void testJitterWarmupRecoversFromSequenceDiscontinuity() {
    PerStreamJitterBuffer jb(20);
    uint8_t payload[4] = {4, 3, 2, 1};
    jb.push(10, 0, payload, 4);
    JitterFrame f;
    bool plc = false;
    CHECK(!jb.pop(f, plc));
    jb.push(1000, 20, payload, 4);  // sender sequence restarted before warmup
    jb.push(1001, 40, payload, 4);
    jb.push(1002, 60, payload, 4);  // satisfy the adaptive three-frame pre-roll
    CHECK(jb.pop(f, plc));
    CHECK(f.sequence == 1000);
    CHECK(jb.pop(f, plc));
    CHECK(f.sequence == 1001);
    CHECK(jb.pop(f, plc));
    CHECK(f.sequence == 1002);

    // The sender restarts its sequence while this remote slot remains active.
    jb.push(1, 80, payload, 4);
    jb.push(2, 100, payload, 4);
    jb.push(3, 120, payload, 4);
    CHECK(jb.pop(f, plc));
    CHECK(f.sequence == 1);
}

static void testJitterWraparoundOrdering() {
    PerStreamJitterBuffer jb(20);
    uint8_t payload[4] = {3, 2, 1, 0};
    jb.push(0xFFFFFFFEu, 0, payload, 4);
    jb.push(0u, 40, payload, 4);
    jb.push(0xFFFFFFFFu, 20, payload, 4);
    JitterFrame f;
    bool plc = false;
    CHECK(jb.pop(f, plc));
    CHECK(f.sequence == 0xFFFFFFFEu);
    CHECK(jb.pop(f, plc));
    CHECK(f.sequence == 0xFFFFFFFFu);
    CHECK(jb.pop(f, plc));
    CHECK(f.sequence == 0u);
}

static void testJitterWarmupBehavior() {
    PerStreamJitterBuffer jb(20);
    uint8_t payload[4] = {1, 2, 3, 4};

    // Initial EWMA equals one frame duration, so warm-up target depth is 3.
    jb.push(1, 0, payload, 4);
    JitterFrame f;
    bool plc = false;
    CHECK(!jb.pop(f, plc));
    CHECK(plc);

    // Still below target after a second frame.
    jb.push(2, 0, payload, 4);
    plc = false;
    CHECK(!jb.pop(f, plc));
    CHECK(plc);

    // Third frame reaches target: first frame plays.
    jb.push(3, 0, payload, 4);
    plc = false;
    CHECK(jb.pop(f, plc));
    CHECK(f.sequence == 1);
}

static void testJitterSilencePlcWindows() {
    PerStreamJitterBuffer jb(20);
    uint8_t payload[4] = {1, 2, 3, 4};

    // Never-started stream: no PLC, just silence.
    JitterFrame f;
    bool plc = true;
    CHECK(!jb.pop(f, plc));
    CHECK(!plc);

    // Drained stream while still active (<500ms since last pop): PLC.
    jb.push(1, 0, payload, 4);
    jb.push(2, 0, payload, 4);
    jb.push(3, 0, payload, 4);  // reach warm-up depth
    plc = false;
    CHECK(jb.pop(f, plc));
    CHECK(jb.pop(f, plc));
    CHECK(jb.pop(f, plc));
    CHECK(!jb.pop(f, plc));
    CHECK(plc);

    // Quiet past the 500ms activity window: back to plain silence.
    std::this_thread::sleep_for(std::chrono::milliseconds(550));
    plc = true;
    CHECK(!jb.pop(f, plc));
    CHECK(!plc);
}

// ---------------------------------------------------------------------------
// Ring buffer (SPSC; drops incoming capture blocks when full)
// ---------------------------------------------------------------------------

static void testRingBufferBasic() {
    RingBuffer rb(16);
    uint8_t in[10] = {0, 1, 2, 3, 4, 5, 6, 7, 8, 9};
    CHECK(rb.write(in, 10) == 10);
    CHECK(rb.size() == 10);
    uint8_t out[10] = {};
    CHECK(rb.read(out, 10) == 10);
    CHECK(std::memcmp(in, out, 10) == 0);
    CHECK(rb.size() == 0);
}

static void testRingBufferTruncatesOverrunWithoutCorruption() {
    RingBuffer rb(16);
    uint8_t first[12];
    uint8_t overflow[8];
    uint8_t tail[4];
    for (int i = 0; i < 12; ++i) first[i] = (uint8_t)i;
    for (int i = 0; i < 8; ++i) overflow[i] = (uint8_t)(20 + i);
    for (int i = 0; i < 4; ++i) tail[i] = (uint8_t)(40 + i);
    CHECK(rb.write(first, sizeof(first)) == sizeof(first));
    CHECK(rb.write(overflow, sizeof(overflow)) == 4);
    CHECK(rb.size() == 16);
    uint8_t out[16] = {};
    CHECK(rb.read(out, sizeof(out)) == sizeof(out));
    CHECK(std::memcmp(first, out, sizeof(first)) == 0);
    CHECK(std::memcmp(out + sizeof(first), overflow, 4) == 0);

    // Consumer can then resume without a producer-side index mutation.
    CHECK(rb.write(tail, sizeof(tail)) == sizeof(tail));
    CHECK(rb.discard(2) == 2);
    uint8_t remaining[2] = {};
    CHECK(rb.read(remaining, sizeof(remaining)) == sizeof(remaining));
    CHECK(remaining[0] == 42 && remaining[1] == 43);
}

static void testRingBufferWraparound() {
    RingBuffer rb(8);
    for (int round = 0; round < 5; ++round) {
        uint8_t in[5] = {(uint8_t)round, 1, 2, 3, 4};
        CHECK(rb.write(in, 5) == 5);
        uint8_t out[5] = {};
        CHECK(rb.read(out, 5) == 5);
        CHECK(out[0] == (uint8_t)round);
    }
}

// ---------------------------------------------------------------------------
// Mixer
// ---------------------------------------------------------------------------

static void testMixerSumAndClip() {
    int16_t a[4] = {1000, 20000, 30000, -30000};
    int16_t b[4] = {500, 20000, 30000, -30000};
    const int16_t* srcs[2] = {a, b};
    float gains[2] = {1.0f, 1.0f};
    bool muted[2] = {false, false};
    int16_t dst[4];
    mixStreams(dst, srcs, gains, muted, 2, 4);
    CHECK(dst[0] == 1500);
    CHECK(dst[1] == 32767);   // clipped
    CHECK(dst[2] == 32767);   // clipped
    CHECK(dst[3] == -32768);  // clipped low

    bool mutedAll[2] = {true, true};
    mixStreams(dst, srcs, gains, mutedAll, 2, 4);
    CHECK(dst[0] == 0 && dst[3] == 0);

    float half[2] = {0.5f, 0.5f};
    mixStreams(dst, srcs, half, muted, 2, 4);
    CHECK(dst[0] == 750);
    CHECK(dst[1] == 20000);
}

int main() {
    testAnnounceRoundTrip();
    testJoinRequestRoundTrip();
    testJoinReply();
    testSmallPacketRoundTrip();
    testPingPongEcho();
    testAudioPacketRoundTrip();
    testTruncatedPacketRejected();

    testJitterOrderedAndDedup();
    testJitterLossAccounting();
    testJitterReorderingDuringWarmup();
    testJitterWarmupRecoversFromSequenceDiscontinuity();
    testJitterWraparoundOrdering();
    testJitterWarmupBehavior();
    testJitterSilencePlcWindows();

    testRingBufferBasic();
    testRingBufferTruncatesOverrunWithoutCorruption();
    testRingBufferWraparound();

    testMixerSumAndClip();

    if (g_failures == 0) {
        std::printf("ALL CORE TESTS PASSED\n");
        return 0;
    }
    std::printf("%d CHECK(S) FAILED\n", g_failures);
    return 1;
}
