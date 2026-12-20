cmake_minimum_required(VERSION 3.31)
project(atomic_shim LANGUAGES C CXX)

set(CMAKE_C_STANDARD 11)
set(CMAKE_CXX_STANDARD 17)
set(CMAKE_POSITION_INDEPENDENT_CODE ON)

set(ENGINE_DIR "${CMAKE_CURRENT_SOURCE_DIR}/atomic-engine-src")
if(NOT EXISTS "${ENGINE_DIR}/CMakeLists.txt")
    message(FATAL_ERROR
        "Atomic Engine sources are missing at ${ENGINE_DIR}.\n"
        "Run scripts/fetch-atomic-engine.sh <pinned-sha> from the repository root "
        "before building :atomic-shim.")
endif()

set(BUILD_SHARED_LIBS OFF CACHE BOOL "" FORCE)

# API 35+ requires every ELF LOAD segment to be 16 KB aligned. Applies to the
# engine targets created below as well as to the shim itself.
add_link_options(-Wl,-z,max-page-size=16384)

add_subdirectory("${ENGINE_DIR}" atomic-engine-build)

if(NOT DEFINED ATOMIC_ENGINE_COMMIT)
    set(ATOMIC_ENGINE_COMMIT "unknown")
endif()

add_library(atomic_shim SHARED atomic_jni.cpp colbert_jni.cpp)

target_link_libraries(atomic_shim PRIVATE
    llama
    ggml
    ggml-cpu
    android
    log
    dl
)

target_compile_definitions(atomic_shim PRIVATE
    ATOMIC_ENGINE_COMMIT="${ATOMIC_ENGINE_COMMIT}"
)

# The engine is linked statically; keep its symbols out of the dynamic table.
target_link_options(atomic_shim PRIVATE -Wl,--exclude-libs,ALL)

set_target_properties(atomic_shim PROPERTIES
    CXX_VISIBILITY_PRESET hidden
    C_VISIBILITY_PRESET hidden
    VISIBILITY_INLINES_HIDDEN ON
)
