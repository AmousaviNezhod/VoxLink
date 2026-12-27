#include "log.h"

// Header-only: all logging is inline wrappers over __android_log_*.
// Kept as a translation unit target so CMake links a real object.
namespace voxlink {} // anchor
