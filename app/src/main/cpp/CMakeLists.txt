cmake_minimum_required(VERSION 3.22.1)

project(echo_binaural CXX)

add_library(echo_binaural SHARED echo_binaural.cpp)

# The renderer runs inside Echo's audio process: optimize hard, keep the
# hot path exception-free and allocation-free.
target_compile_options(echo_binaural PRIVATE -O3 -fno-exceptions -fno-rtti -Wall -Wextra)

find_library(log-lib log)
target_link_libraries(echo_binaural ${log-lib})
