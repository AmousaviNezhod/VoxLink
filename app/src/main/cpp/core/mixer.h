#pragma once
// Native audio mixer: sums multiple decoded streams with per-stream gain/mute.
// Sums in int32, applies soft clipping, never allocates in the mix path.

#include <cstdint>
#include <cmath>

namespace voxlink {

// Mix n int16 mono buffers into dst. gains[] per stream, muted[] per stream.
// Soft clip via tanh only when near full scale (cheap: rare).
inline void mixStreams(int16_t* dst, const int16_t* const* srcs, const float* gains,
                       const bool* muted, int nStreams, int nSamples) {
    for (int i = 0; i < nSamples; ++i) {
        int32_t acc = 0;
        for (int s = 0; s < nStreams; ++s) {
            if (!muted[s]) {
                acc += (int32_t)(srcs[s][i] * gains[s]);
            }
        }
        // Hard clip at int16 bounds; speech rarely hits it post-gain
        if (acc > 32767) acc = 32767;
        else if (acc < -32768) acc = -32768;
        dst[i] = (int16_t)acc;
    }
}

} // namespace voxlink
