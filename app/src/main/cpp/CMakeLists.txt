cmake_minimum_required(VERSION 3.22.1)
project(voxlink LANGUAGES C CXX)

set(CMAKE_CXX_STANDARD 17)
set(CMAKE_CXX_STANDARD_REQUIRED ON)
set(CMAKE_C_STANDARD 11)

# ---------------------------------------------------------------------------
# Oboe (prebuilt shared libs vendored from the oboe-1.9.0 AAR prefab payload,
# under third_party/oboe_prebuilt/<abi>/liboboe.so + include/). Import per-ABI
# to avoid needing the prefab CLI at configure time.
# ---------------------------------------------------------------------------
set(OBOE_PREBUILT ${CMAKE_CURRENT_SOURCE_DIR}/third_party/oboe_prebuilt)
add_library(oboe_prebuilt SHARED IMPORTED)
set_target_properties(oboe_prebuilt PROPERTIES
    IMPORTED_LOCATION ${OBOE_PREBUILT}/${ANDROID_ABI}/liboboe.so
    INTERFACE_INCLUDE_DIRECTORIES ${OBOE_PREBUILT}/include
)

# ---------------------------------------------------------------------------
# Opus codec (vendored 1.5.2 source, floating-point build)
# ---------------------------------------------------------------------------
set(OPUS_DIR ${CMAKE_CURRENT_SOURCE_DIR}/third_party/opus)

file(GLOB OPUS_CELT_SRC ${OPUS_DIR}/celt/*.c)
list(FILTER OPUS_CELT_SRC EXCLUDE REGEX ".*_test\\.c$|.*demo.*\\.c$|opus_compare\\.c$")

file(GLOB OPUS_SILK_SRC ${OPUS_DIR}/silk/*.c)
list(FILTER OPUS_SILK_SRC EXCLUDE REGEX ".*_test\\.c$|.*demo.*\\.c$")
file(GLOB OPUS_SILK_FLOAT_SRC ${OPUS_DIR}/silk/float/*.c)
list(FILTER OPUS_SILK_FLOAT_SRC EXCLUDE REGEX ".*_test\\.c$|.*demo.*\\.c$")

set(OPUS_CODEC_SRC
    ${OPUS_DIR}/src/opus.c
    ${OPUS_DIR}/src/opus_decoder.c
    ${OPUS_DIR}/src/opus_encoder.c
    ${OPUS_DIR}/src/opus_multistream.c
    ${OPUS_DIR}/src/opus_multistream_encoder.c
    ${OPUS_DIR}/src/opus_multistream_decoder.c
    ${OPUS_DIR}/src/repacketizer.c
    ${OPUS_DIR}/src/mapping_matrix.c
    ${OPUS_DIR}/src/extensions.c
    # tonality analysis (run_analysis) is referenced by the celt encoder path
    ${OPUS_DIR}/src/analysis.c
    ${OPUS_DIR}/src/mlp.c
    ${OPUS_DIR}/src/mlp_data.c
)

add_library(opus STATIC
    ${OPUS_CELT_SRC}
    ${OPUS_SILK_SRC}
    ${OPUS_SILK_FLOAT_SRC}
    ${OPUS_CODEC_SRC}
)

target_include_directories(opus PRIVATE
    ${OPUS_DIR}/include
    ${OPUS_DIR}/celt
    ${OPUS_DIR}/silk
    ${OPUS_DIR}/silk/float
    ${OPUS_DIR}/src
    ${CMAKE_CURRENT_SOURCE_DIR}/third_party/opus_config
)
target_compile_definitions(opus PRIVATE
    OPUS_BUILD
    HAVE_LRINTF=1
    HAVE_LRINT=1
    FLOAT_APPROX=1
    USE_ALLOCA=0
    NONTHREADSAFE_PSEUDOSTACK=0
    VAR_ARRAYS=1
    ENABLE_FLOAT_API=1
    OPUS_VERSION="1.5.2-android"
    PACKAGE_VERSION="1.5.2-android"
)
# Opus is a codec; suppress its own noisy warnings, keep our engine clean.
target_compile_options(opus PRIVATE -w)

# ---------------------------------------------------------------------------
# Voxlink native engine
# ---------------------------------------------------------------------------
add_library(voxlink SHARED
    jni/voxlink_jni.cpp
    core/audio_engine.cpp
    core/net_transport.cpp
    core/log.cpp
)

target_include_directories(voxlink PRIVATE
    ${CMAKE_CURRENT_SOURCE_DIR}/core
    ${OPUS_DIR}/include
    ${CMAKE_CURRENT_SOURCE_DIR}/third_party/opus_config
)

target_link_libraries(voxlink PRIVATE
    oboe_prebuilt
    opus
    android
    log
)

target_link_options(voxlink PRIVATE -Wl,--exclude-libs,ALL)
