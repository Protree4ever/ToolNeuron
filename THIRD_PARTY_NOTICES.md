# Third-Party Notices

ToolNeuron is distributed under the MIT License (see `LICENSE`). It bundles the
following third-party components.

## Atomic Engine — llama.cpp fork

- Source: https://github.com/AtomicBot-ai/atomic-llama-cpp-turboquant
- License: MIT
- Copyright: © 2023–2026 The ggml authors
- Used in: `libatomic_shim.so` (statically linked; `libggml-base`, `libggml-cpu`
  and `libllama` are not shipped as separate files)
- Pinned commit: recorded by `scripts/fetch-atomic-engine.sh` and reported at
  runtime by `AtomicShim.engineCommit`

```
MIT License

Copyright (c) 2023-2026 The ggml authors

Permission is hereby granted, free of charge, to any person obtaining a copy
of this software and associated documentation files (the "Software"), to deal
in the Software without restriction, including without limitation the rights
to use, copy, modify, merge, publish, distribute, sublicense, and/or sell
copies of the Software, and to permit persons to whom the Software is
furnished to do so, subject to the following conditions:

The above copyright notice and this permission notice shall be included in all
copies or substantial portions of the Software.

THE SOFTWARE IS PROVIDED "AS IS", WITHOUT WARRANTY OF ANY KIND, EXPRESS OR
IMPLIED, INCLUDING BUT NOT LIMITED TO THE WARRANTIES OF MERCHANTABILITY,
FITNESS FOR A PARTICULAR PURPOSE AND NONINFRINGEMENT. IN NO EVENT SHALL THE
AUTHORS OR COPYRIGHT HOLDERS BE LIABLE FOR ANY CLAIM, DAMAGES OR OTHER
LIABILITY, WHETHER IN AN ACTION OF CONTRACT, TORT OR OTHERWISE, ARISING FROM,
OUT OF OR IN CONNECTION WITH THE SOFTWARE OR THE USE OR OTHER DEALINGS IN THE
SOFTWARE.
```

## Prebuilt AARs bundled in `libs/`

These are shipped as binaries; their upstream projects are the license holders.

| AAR | Upstream | License |
| --- | --- | --- |
| `gguf_lib-release.aar` | Liquid AI llama.cpp fork (prebuilt by the vendor) | **Not stated** — no license file ships with the AAR; confirm redistribution terms with the vendor before publishing |
| `ai_sherpa-release.aar` | sherpa-onnx / k2-fsa, onnxruntime | Apache-2.0 / MIT |
| `ai_sd-release.aar` | stable-diffusion.cpp | MIT |
| `tn_security-release.aar` | ToolNeuron (first-party) | MIT |

`libpdfium.so` (bundled inside `gguf_lib-release.aar`) is © The PDFium Authors,
BSD-3-Clause.

## Runtime dependencies

- AndroidX, Kotlin, Kotlin Coroutines, kotlinx.serialization, Hilt/Dagger,
  OkHttp — Apache-2.0
- BoringSSL (vendored in `hxs_encryptor`) — OpenSSL/SSLeay-style license
- liboqs (vendored in `hxs_encryptor`) — MIT
- curl-impersonate (prebuilt in `networking`) — MIT / curl license
