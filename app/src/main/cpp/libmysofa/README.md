# Vendored libmysofa

SOFA (HDF5) HRTF reader used by the measured-HRTF render path.

- Upstream: https://github.com/hoene/libmysofa
- Commit: `648eed03472e6720a1ea45d1a1f86c4efb569ff9` (cloned 2026-12-23)
- License: BSD-3-Clause, see [LICENSE](LICENSE) (the only license file applies to the code
  copied here and to the test dataset shipped as `app/src/main/resources/hrtf/testfile.sofa`).

## What was copied

Only the library sources needed by the reader, in their original layout:

- `hrtf/*.c`, `hrtf/*.h` (reader, check, spherical, lookup, kdtree, neighbors, interpolate,
  resample, loudness, minphase, easy, cache, tools, portable_endian)
- `hdf/*.c`, `hdf/reader.h`
- `resampler/*.c`, `resampler/*.h`

Tests, command-line tools, CMake packaging and the `share/` datasets were not copied.

## Local additions (not upstream)

- `config.h` - replaces the CMake-generated header (only `reader.c` includes it).
- `mysofa_export.h` - empty export macros; the library is always built statically here.

The build is defined in `app/src/main/cpp/CMakeLists.txt` (`mysofa` static target, zlib from
the NDK sysroot). No upstream source file was modified.
