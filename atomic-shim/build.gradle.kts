plugins {
    alias(libs.plugins.android.library)
}

android {
    namespace = "com.dark.tool_neuron.shim"
    compileSdk {
        version = release(37)
    }
    ndkVersion = "28.2.13676358"

    defaultConfig {
        minSdk = 31

        externalNativeBuild {
            cmake {
                arguments += listOf(
                    "-DANDROID_STL=c++_shared",
                    // Snapdragon 665 / SM6115 is ARMv8.0-A: NEON and FMA only.
                    // dotprod, i8mm, FP16 arithmetic and SVE must stay off.
                    "-DGGML_NATIVE=OFF",
                    "-DGGML_CPU_ARM_ARCH=armv8-a",
                    "-DGGML_CUDA=OFF",
                    "-DGGML_METAL=OFF",
                    "-DGGML_VULKAN=OFF",
                    "-DGGML_OPENMP=OFF",
                    "-DLLAMA_BUILD_SERVER=OFF",
                    "-DLLAMA_BUILD_TOOLS=OFF",
                    "-DLLAMA_BUILD_EXAMPLES=OFF",
                    "-DLLAMA_BUILD_TESTS=OFF",
                    // Static engine linked into a single libatomic_shim.so:
                    // nothing is loaded until AtomicShim.initialize() runs.
                    "-DBUILD_SHARED_LIBS=OFF",
                )
            }
        }

        ndk {
            abiFilters += listOf("arm64-v8a", "x86_64")
        }
    }

    externalNativeBuild {
        cmake {
            path = file("src/main/cpp/CMakeLists.txt")
            version = "3.31.4"
        }
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
}
