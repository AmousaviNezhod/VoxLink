#pragma once
// Adaptive jitter buffer for Opus frames, keyed per remote stream (userId).
// - Network thread pushes (seq, ts, opus payload).
// - Decode thread pops frames at real-time pace (one tick = one 20ms frame).
// - Packet loss concealment via Opus PLC when a stream goes briefly quiet.
// - Adaptive depth: EWMA of inter-arrival jitter sets warmup target.

#include <algorithm>
#include <array>
#include <chrono>
#include <cstdint>
#include <cstring>
#include <deque>
#include <memory>
#include <mutex>
#include <unordered_map>
#include <vector>

namespace voxlink {

inline int64_t steadyMs() {
    using namespace std::chrono;
    return duration_cast<milliseconds>(steady_clock::now().time_since_epoch()).count();
}

constexpr size_t MAX_JITTER_PAYLOAD = 400;

struct JitterFrame {
    uint32_t sequence = 0;
    uint32_t timestampMs = 0;
    uint16_t payloadSize = 0;       // zero => PLC request
    std::array<uint8_t, MAX_JITTER_PAYLOAD> payload{};
};

class PerStreamJitterBuffer {
public:
    explicit PerStreamJitterBuffer(int frameMs)
        : frameMs_(frameMs), targetDepth_(2), jitterEwma_(frameMs) {}

    // Network thread side. Orders by sequence; drops duplicates.
    void push(uint32_t seq, uint32_t tsMs, const uint8_t* data, size_t len) {
        if (!data || len == 0 || len > MAX_JITTER_PAYLOAD) return;
        std::lock_guard<std::mutex> lock(mutex_);
        int64_t now = steadyMs();

        if (started_ && now - lastArrivalMs_ > 350) {
            queue_.clear();
            started_ = warmed_ = false;
            targetDepth_ = 2;
            jitterEwma_ = frameMs_;
        }
        if (!started_) {
            started_ = true;
            nextPlaySeq_ = seq;
            lastArrivalMs_ = now;
        }

        // Before first playout, retain modest reordering on either side of the
        // first sequence. Reject ancient/outlier packets and rebase on a large
        // forward discontinuity so the buffer cannot stall in warmup.
        if (!warmed_ && seq != nextPlaySeq_) {
            const uint32_t forward = seq - nextPlaySeq_;
            if (forward >= 0x80000000u) {
                const uint32_t backward = nextPlaySeq_ - seq;
                if (backward > 128u) return;
            } else if (forward > 128u) {
                // A distant packet after a long silence is a new playout epoch,
                // not a reason to emit hundreds of PLC frames before audio.
                nextPlaySeq_ = seq;
                queue_.clear();
                jitterEwma_ = frameMs_;
                targetDepth_ = 2;
            }
        }
        if (warmed_ && seq != nextPlaySeq_) {
            const uint32_t behind = nextPlaySeq_ - seq;
            if (behind < 0x80000000u) return;  // already played/late
            const uint32_t forward = seq - nextPlaySeq_;
            if (forward > 128u) {
                // Reset on a large sender sequence discontinuity while still
                // dropping small reordering/duplicates as late packets.
                queue_.clear();
                nextPlaySeq_ = seq;
                warmed_ = false;
                jitterEwma_ = frameMs_;
                targetDepth_ = 2;
            }
        }
        for (auto& f : queue_) if (f.sequence == seq) return;

        int64_t delta = now - lastArrivalMs_;
        lastArrivalMs_ = now;
        if (delta > 0) jitterEwma_ = (jitterEwma_ * 7 + delta) / 8;

        // Insert ordered by sequence (tolerates modest reordering + wrap).
        // Modular distance: a frame is "after" another if seq - it->sequence
        // is a small forward delta (< 2^31), which stays correct across the
        // uint32 wraparound.
        auto it = queue_.begin();
        while (it != queue_.end() && seq - it->sequence < 0x80000000u &&
               it->sequence != seq) ++it;
        JitterFrame frame;
        frame.sequence = seq;
        frame.timestampMs = tsMs;
        frame.payloadSize = static_cast<uint16_t>(len);
        std::memcpy(frame.payload.data(), data, len);
        queue_.insert(it, std::move(frame));

        // Adaptive target: 2 + ceil(ewma/frame), clamp [2..6]
        int d = 2 + (int)((jitterEwma_ + frameMs_ - 1) / frameMs_);
        targetDepth_ = d < 2 ? 2 : (d > 6 ? 6 : d);

        // Hard latency bound: drop oldest past 3x target
        while (queue_.size() > (size_t)targetDepth_ * 3) queue_.pop_front();
    }

    // Decode thread side. True if a frame is due; false => caller sends PLC/silence.
    bool pop(JitterFrame& out, bool& plcNeeded) {
        // Audio callback must never wait for packet parsing/allocation on the
        // network thread. A brief collision is concealed by Opus PLC instead.
        std::unique_lock<std::mutex> lock(mutex_, std::try_to_lock);
        if (!lock.owns_lock()) {
            plcNeeded = true;
            return false;
        }
        plcNeeded = false;
        if (!started_ || queue_.empty()) {
            // Stream silent since start, or drained: conceal if it was active recently
            if (started_ && steadyMs() - lastPopMs_ < 500) plcNeeded = true;
            return false;
        }
        if (!warmed_) {
            if (static_cast<int>(queue_.size()) < targetDepth_ && steadyMs() - lastArrivalMs_ < 60) {
                // Wait for a complete pre-roll without advancing sequence/time;
                // otherwise startup gaps can move the playout sequence past
                // reordered packets before the stream's initial order settles.
                plcNeeded = true;
                return false;
            }
            // Sequence order may have changed during pre-roll. Start the
            // playback clock from the earliest buffered packet only once the
            // target depth is reached, before looking for gaps.
            nextPlaySeq_ = queue_.front().sequence;
            warmed_ = true;
        }
        const uint32_t ahead = queue_.front().sequence - nextPlaySeq_;
        if (ahead != 0 && ahead < 0x80000000u) {
            // A bounded initial gap is more likely packet loss than a useful
            // starting point. Don't emit hundreds of PLC frames for it: reset
            // playout to the earliest packet currently in the pre-roll.
            if (ahead > 6) {
                nextPlaySeq_ = queue_.front().sequence;
            } else {
                // Preserve a short missing 20ms slot with Opus PLC instead of
                // decoding the next packet early and making speech sound choppy.
                if (ahead == 1) out = queue_.front(); // peek, retain for normal playout
                ++lostCount_;
                ++nextPlaySeq_;
                lastPopMs_ = steadyMs();
                plcNeeded = true;
                return false;
            }
        }
        out = std::move(queue_.front());
        queue_.pop_front();
        lastPopMs_ = steadyMs();
        // Loss accounting on the playback side: anything we advance past that
        // never arrived is definitively lost (late packets may still fill the
        // gap before pop, so counting here avoids false positives).
        // Wrap-safe: only count a forward modular gap.
        nextPlaySeq_ = out.sequence + 1;
        // Once pre-roll has started, keep the playout clock running through
        // brief gaps. Re-arming warmup on every drained queue inserts up to
        // 60ms of silence after every isolated packet and sounds staccato.
        return true;
    }

    uint64_t lostCount() const { return lostCount_; }

    // Keep the buffer object stable while the audio callback holds its pointer.
    void clear() {
        std::lock_guard<std::mutex> lock(mutex_);
        queue_.clear();
        started_ = false;
        warmed_ = false;
        lastArrivalMs_ = 0;
        lastPopMs_ = 0;
        nextPlaySeq_ = 0;
        lostCount_ = 0;
        jitterEwma_ = frameMs_;
        targetDepth_ = 2;
    }

private:
    mutable std::mutex mutex_;
    std::deque<JitterFrame> queue_;
    int frameMs_;
    int targetDepth_;
    int64_t jitterEwma_;
    int64_t lastArrivalMs_ = 0;
    int64_t lastPopMs_ = 0;
    uint32_t nextPlaySeq_ = 0;
    uint64_t lostCount_ = 0;
    bool started_ = false;
    bool warmed_ = false;
};

// Owner for all remote streams. Streams are shared_ptrs so the decode thread
// can hold a snapshot without racing removal from the network thread.
class JitterBufferPool {
public:
    explicit JitterBufferPool(int frameMs) : frameMs_(frameMs) {}

    std::shared_ptr<PerStreamJitterBuffer> get(const std::string& userId) {
        std::lock_guard<std::mutex> lock(mutex_);
        auto it = streams_.find(userId);
        if (it == streams_.end()) {
            it = streams_.emplace(userId, std::make_shared<PerStreamJitterBuffer>(frameMs_)).first;
        }
        return it->second;
    }

    std::vector<std::pair<std::string, std::shared_ptr<PerStreamJitterBuffer>>> snapshot() {
        std::lock_guard<std::mutex> lock(mutex_);
        std::vector<std::pair<std::string, std::shared_ptr<PerStreamJitterBuffer>>> out;
        out.reserve(streams_.size());
        for (auto& [uid, s] : streams_) out.emplace_back(uid, s);
        return out;
    }

    void remove(const std::string& userId) {
        std::lock_guard<std::mutex> lock(mutex_);
        streams_.erase(userId);
    }

    void clear() {
        std::lock_guard<std::mutex> lock(mutex_);
        streams_.clear();
    }

    int frameMs() const { return frameMs_; }

private:
    std::mutex mutex_;
    std::unordered_map<std::string, std::shared_ptr<PerStreamJitterBuffer>> streams_;
    int frameMs_;
};

} // namespace voxlink
