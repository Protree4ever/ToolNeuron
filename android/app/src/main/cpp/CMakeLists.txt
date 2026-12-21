cmake_minimum_required(VERSION 3.22.1)
project(cbvault_native LANGUAGES C CXX)

set(CMAKE_CXX_STANDARD 17)
set(CMAKE_CXX_STANDARD_REQUIRED ON)

# Snapdragon 665 (Kryo 265 / ARMv8.2-A with dotprod & fp16) optimization flags
add_compile_options(-O3 -march=armv8.2-a+dotprod+fp16 -ffast-math)

# 1. Import prebuilt Rust & Zig arm64-v8a libraries built by GitHub Actions
set(JNILIBS_DIR "${CMAKE_SOURCE_DIR}/../jniLibs/${ANDROID_ABI}")

add_library(rust_core SHARED IMPORTED)
set_target_properties(rust_core PROPERTIES IMPORTED_LOCATION "${JNILIBS_DIR}/librust_core.so")

add_library(zig_core SHARED IMPORTED)
set_target_properties(zig_core PROPERTIES IMPORTED_LOCATION "${JNILIBS_DIR}/libzig_core.so")

# 2. Fetch Atomic Engine (llama.cpp with TurboQuant & LFM3 support)
include(FetchContent)
FetchContent_Declare(
    atomic_llama
    GIT_REPOSITORY https://github.com
    GIT_TAG        main
    GIT_SHALLOW    TRUE
)
set(LLAMA_BUILD_TESTS OFF CACHE BOOL "" FORCE)
set(LLAMA_BUILD_EXAMPLES OFF CACHE BOOL "" FORCE)
set(LLAMA_BUILD_SERVER OFF CACHE BOOL "" FORCE)
set(LLAMA_CURL OFF CACHE BOOL "" FORCE)
set(GGML_NATIVE OFF CACHE BOOL "" FORCE)
set(GGML_CPU_ARM_ARCH "armv8.2-a+dotprod+fp16" CACHE STRING "" FORCE)
FetchContent_MakeAvailable(atomic_llama)

# 3. Build .cbvault lossless engine (links C++ + Zig + Rust)
add_library(cbvault SHARED
    cbvault.cpp
    cbvault_jni.cpp
)
target_include_directories(cbvault PRIVATE ${CMAKE_SOURCE_DIR})
target_link_libraries(cbvault
    zig_core
    rust_core
    log
)

# 4. Build Atomic Engine JNI + FFI bridge for LFM3-1.7B & LFM2.5-ColBERT-350M
add_library(llama_bridge SHARED
    llama_bridge.cpp
)
target_include_directories(llama_bridge PRIVATE
    ${CMAKE_SOURCE_DIR}
    ${atomic_llama_SOURCE_DIR}/include
    ${atomic_llama_SOURCE_DIR}/ggml/include
)
target_link_libraries(llama_bridge
    llama
    ggml
    log
)
