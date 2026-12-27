/* Minimal configuration for building Opus 1.5.2 on Android with CMake. */
#define OPUS_BUILD 1
#define VAR_ARRAYS 1
#define HAVE_LRINT 1
#define HAVE_LRINTF 1
#define HAVE_FLOAT_API 1
/* Floating-point build: full quality voice. */
/* #define FIXED_POINT 1 */
#define USE_ALLOCA 0
#define NONTHREADSAFE_PSEUDOSTACK 0
#define CUSTOM_MODES 0
#define ENABLE_RESISTANT_DECODER 0
