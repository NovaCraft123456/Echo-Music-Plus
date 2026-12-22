cmake_minimum_required(VERSION 3.22.1)

project(echo_binaural C CXX)

# ---------------------------------------------------------------------------
# Vendored libmysofa (BSD-3-Clause, see libmysofa/LICENSE): SOFA/HDF5 HRTF
# reader used by the measured-HRTF path. Built as a static library without
# tests or command-line tools.
# ---------------------------------------------------------------------------
set(MYSOFA_DIR ${CMAKE_CURRENT_SOURCE_DIR}/libmysofa)
set(MYSOFA_SOURCES
    ${MYSOFA_DIR}/hdf/superblock.c
    ${MYSOFA_DIR}/hdf/dataobject.c
    ${MYSOFA_DIR}/hdf/btree.c
    ${MYSOFA_DIR}/hdf/fractalhead.c
    ${MYSOFA_DIR}/hdf/gunzip.c
    ${MYSOFA_DIR}/hdf/gcol.c
    ${MYSOFA_DIR}/hrtf/reader.c
    ${MYSOFA_DIR}/hrtf/check.c
    ${MYSOFA_DIR}/hrtf/spherical.c
    ${MYSOFA_DIR}/hrtf/lookup.c
    ${MYSOFA_DIR}/hrtf/tools.c
    ${MYSOFA_DIR}/hrtf/kdtree.c
    ${MYSOFA_DIR}/hrtf/neighbors.c
    ${MYSOFA_DIR}/hrtf/interpolate.c
    ${MYSOFA_DIR}/hrtf/resample.c
    ${MYSOFA_DIR}/hrtf/loudness.c
    ${MYSOFA_DIR}/hrtf/minphase.c
    ${MYSOFA_DIR}/hrtf/easy.c
    ${MYSOFA_DIR}/hrtf/cache.c
    ${MYSOFA_DIR}/resampler/speex_resampler.c
)
add_library(mysofa STATIC ${MYSOFA_SOURCES})
set_target_properties(mysofa PROPERTIES C_STANDARD 99)
target_include_directories(mysofa
    PUBLIC ${MYSOFA_DIR}
    PUBLIC ${MYSOFA_DIR}/hrtf
)
# zlib ships with the NDK sysroot; -lm is part of libc on Android.
target_link_libraries(mysofa PUBLIC z m)
target_compile_options(mysofa PRIVATE -O3)

# ---------------------------------------------------------------------------
# Echo Music Plus binaural engine: native FIR convolver + SOFA loader (JNI).
# The renderer runs inside Echo's audio process: optimize hard, keep the hot
# path exception-free and allocation-free.
# ---------------------------------------------------------------------------
add_library(echo_binaural SHARED echo_binaural.cpp sofa_loader.cpp)

target_compile_options(echo_binaural PRIVATE -O3 -fno-exceptions -fno-rtti -Wall -Wextra)
target_link_libraries(echo_binaural mysofa)

find_library(log-lib log)
target_link_libraries(echo_binaural ${log-lib})
