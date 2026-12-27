#pragma once
// Lock-free single-producer/single-consumer ring buffer.
// Used on the audio callback <-> network thread boundary. The audio callback
// must never block, allocate, or lock — this buffer is the handoff point.

#include <algorithm>
#include <atomic>
#include <cstdint>
#include <cstring>
#include <vector>

namespace voxlink {

class RingBuffer {
public:
    explicit RingBuffer(size_t capacityBytes)
        : buf_(capacityBytes), mask_(capacityBytes - 1) {
        // capacity must be power of two
    }

    // SPSC policy: never let the producer move the consumer index to discard
    // old bytes. Doing so races a concurrent read and can corrupt captured PCM.
    // Accept as much of the current capture block as fits without blocking;
    // callers with fixed-size PCM frames must preserve frame alignment.
    size_t write(const uint8_t* data, size_t bytes) {
        const size_t w = writePos_.load(std::memory_order_relaxed);
        const size_t r = readPos_.load(std::memory_order_acquire);
        const size_t used = w - r;
        if (used > capacity()) return 0;
        bytes = std::min(bytes, capacity() - used);
        for (size_t i = 0; i < bytes; ++i) {
            buf_[(w + i) & mask_] = data[i];
        }
        writePos_.store(w + bytes, std::memory_order_release);
        return bytes;
    }

    size_t read(uint8_t* out, size_t bytes) {
        const size_t r = readPos_.load(std::memory_order_relaxed);
        const size_t w = writePos_.load(std::memory_order_acquire);
        const size_t used = w - r;
        const size_t available = std::min(used, capacity());
        if (bytes > available) bytes = available;
        for (size_t i = 0; i < bytes; ++i) {
            out[i] = buf_[(r + i) & mask_];
        }
        readPos_.store(r + bytes, std::memory_order_release);
        return bytes;
    }

    // Consumer-only: discard stale queued capture after a scheduling stall so
    // the encoder catches up with live speech without a producer/consumer race.
    size_t discard(size_t bytes) {
        const size_t r = readPos_.load(std::memory_order_relaxed);
        const size_t w = writePos_.load(std::memory_order_acquire);
        const size_t discarded = std::min(bytes, std::min(w - r, capacity()));
        readPos_.store(r + discarded, std::memory_order_release);
        return discarded;
    }

    size_t size() const {
        // Read the consumer position first: it can never exceed a subsequently
        // observed producer position, even if the consumer advances mid-read.
        const size_t r = readPos_.load(std::memory_order_acquire);
        const size_t w = writePos_.load(std::memory_order_acquire);
        return w - r;
    }

    size_t capacity() const { return buf_.size(); }

    void reset() {
        readPos_.store(0, std::memory_order_relaxed);
        writePos_.store(0, std::memory_order_relaxed);
    }

private:
    std::vector<uint8_t> buf_;
    size_t mask_;
    std::atomic<size_t> readPos_{0};
    std::atomic<size_t> writePos_{0};
};

} // namespace voxlink
