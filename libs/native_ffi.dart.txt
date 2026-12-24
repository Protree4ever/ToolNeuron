import 'dart:ffi';
import 'dart:io';
import 'dart:typed_data';
import 'package:ffi/ffi.dart';

// --- C-ABI Signatures ---
typedef _CbOpenNative = Bool Function(Pointer<Utf8> path, Uint16 vectorDim);
typedef _CbOpenDart = bool Function(Pointer<Utf8> path, int vectorDim);

typedef _CbCloseNative = Void Function();
typedef _CbCloseDart = void Function();

typedef _CbAppendNative = Uint64 Function(
    Pointer<Utf8> title, Pointer<Utf8> body, Pointer<Float> emb, Uint32 tokenCount, Uint32 flags);
typedef _CbAppendDart = int Function(
    Pointer<Utf8> title, Pointer<Utf8> body, Pointer<Float> emb, int tokenCount, int flags);

typedef _CbUpdateNative = Uint64 Function(
    Uint64 oldId, Pointer<Utf8> title, Pointer<Utf8> body, Pointer<Float> emb, Uint32 tokenCount, Uint32 flags);
typedef _CbUpdateDart = int Function(
    int oldId, Pointer<Utf8> title, Pointer<Utf8> body, Pointer<Float> emb, int tokenCount, int flags);

typedef _CbDeleteNative = Bool Function(Uint64 entryId);
typedef _CbDeleteDart = bool Function(int entryId);

typedef _CbGetByTitleNative = Pointer<Utf8> Function(Pointer<Utf8> title);
typedef _CbGetByTitleDart = Pointer<Utf8> Function(Pointer<Utf8> title);

typedef _CbListKeysNative = Pointer<Utf8> Function();
typedef _CbListKeysDart = Pointer<Utf8> Function();

typedef _CbSearchMaxSimNative = Pointer<Utf8> Function(
    Pointer<Float> queryEmb, Uint32 queryTokens, Uint32 topK);
typedef _CbSearchMaxSimDart = Pointer<Utf8> Function(
    Pointer<Float> queryEmb, int queryTokens, int topK);

typedef _CbFreeStrNative = Void Function(Pointer<Utf8> ptr);
typedef _CbFreeStrDart = void Function(Pointer<Utf8> ptr);

// Rust C-ABI
typedef _RustExtractJsonNative = Pointer<Utf8> Function(Pointer<Utf8> raw);
typedef _RustExtractJsonDart = Pointer<Utf8> Function(Pointer<Utf8> raw);
typedef _RustFreeStrNative = Void Function(Pointer<Utf8> ptr);
typedef _RustFreeStrDart = void Function(Pointer<Utf8> ptr);

// Zig C-ABI
typedef _ZigFindToolCallNative = Int32 Function(Pointer<Uint8> buf, Size len);
typedef _ZigFindToolCallDart = int Function(Pointer<Uint8> buf, int len);

// Atomic Engine (llama.cpp) C-ABI
typedef _LlamaLoadChatNative = Bool Function(Pointer<Utf8> modelPath, Int32 nCtx, Int32 nThreads);
typedef _LlamaLoadChatDart = bool Function(Pointer<Utf8> modelPath, int nCtx, int nThreads);

typedef _LlamaLoadColbertNative = Bool Function(Pointer<Utf8> modelPath, Int32 nThreads);
typedef _LlamaLoadColbertDart = bool Function(Pointer<Utf8> modelPath, int nThreads);

typedef _LlamaGenerateNative = Pointer<Utf8> Function(
    Pointer<Utf8> prompt, Int32 maxTokens, Float temp);
typedef _LlamaGenerateDart = Pointer<Utf8> Function(
    Pointer<Utf8> prompt, int maxTokens, double temp);

typedef _LlamaEncodeColbertNative = Int32 Function(
    Pointer<Utf8> text, Pointer<Float> outBuf, Int32 maxTokens, Int32 dim);
typedef _LlamaEncodeColbertDart = int Function(
    Pointer<Utf8> text, Pointer<Float> outBuf, int maxTokens, int dim);

typedef _LlamaFreeStrNative = Void Function(Pointer<Utf8> ptr);
typedef _LlamaFreeStrDart = void Function(Pointer<Utf8> ptr);

class NativeFFI {
  static final NativeFFI instance = NativeFFI._internal();

  late final DynamicLibrary _rustLib;
  late final DynamicLibrary _zigLib;
  late final DynamicLibrary _vaultLib;
  late final DynamicLibrary _llamaLib;

  late final _CbOpenDart cbOpen;
  late final _CbCloseDart cbClose;
  late final _CbAppendDart cbAppend;
  late final _CbUpdateDart cbUpdate;
  late final _CbDeleteDart cbDelete;
  late final _CbGetByTitleDart _cbGetByTitle;
  late final _CbListKeysDart _cbListKeys;
  late final _CbSearchMaxSimDart _cbSearchMaxSim;
  late final _CbFreeStrDart _cbFreeStr;

  late final _RustExtractJsonDart _rustExtractJson;
  late final _RustFreeStrDart _rustFreeStr;
  late final _ZigFindToolCallDart _zigFindToolCall;

  late final _LlamaLoadChatDart llamaLoadChat;
  late final _LlamaLoadColbertDart llamaLoadColbert;
  late final _LlamaGenerateDart _llamaGenerate;
  late final _LlamaEncodeColbertDart _llamaEncodeColbert;
  late final _LlamaFreeStrDart _llamaFreeStr;

  NativeFFI._internal() {
    if (!Platform.isAndroid) {
      throw UnsupportedError('NativeFFI is built for Android arm64-v8a');
    }
    _rustLib = DynamicLibrary.open('librust_core.so');
    _zigLib = DynamicLibrary.open('libzig_core.so');
    _vaultLib = DynamicLibrary.open('libcbvault.so');
    _llamaLib = DynamicLibrary.open('libllama_bridge.so');

    cbOpen = _vaultLib.lookupFunction<_CbOpenNative, _CbOpenDart>('cbvault_open');
    cbClose = _vaultLib.lookupFunction<_CbCloseNative, _CbCloseDart>('cbvault_close');
    cbAppend = _vaultLib.lookupFunction<_CbAppendNative, _CbAppendDart>('cbvault_append');
    cbUpdate = _vaultLib.lookupFunction<_CbUpdateNative, _CbUpdateDart>('cbvault_update');
    cbDelete = _vaultLib.lookupFunction<_CbDeleteNative, _CbDeleteDart>('cbvault_delete');
    _cbGetByTitle = _vaultLib.lookupFunction<_CbGetByTitleNative, _CbGetByTitleDart>('cbvault_get_by_title');
    _cbListKeys = _vaultLib.lookupFunction<_CbListKeysNative, _CbListKeysDart>('cbvault_list_keys');
    _cbSearchMaxSim = _vaultLib.lookupFunction<_CbSearchMaxSimNative, _CbSearchMaxSimDart>('cbvault_search_maxsim');
    _cbFreeStr = _vaultLib.lookupFunction<_CbFreeStrNative, _CbFreeStrDart>('cbvault_free_string');

    _rustExtractJson = _rustLib.lookupFunction<_RustExtractJsonNative, _RustExtractJsonDart>('rust_extract_balanced_json');
    _rustFreeStr = _rustLib.lookupFunction<_RustFreeStrNative, _RustFreeStrDart>('rust_free_string');
    _zigFindToolCall = _zigLib.lookupFunction<_ZigFindToolCallNative, _ZigFindToolCallDart>('zig_find_tool_call');

    llamaLoadChat = _llamaLib.lookupFunction<_LlamaLoadChatNative, _LlamaLoadChatDart>('llama_bridge_load_chat');
    llamaLoadColbert = _llamaLib.lookupFunction<_LlamaLoadColbertNative, _LlamaLoadColbertDart>('llama_bridge_load_colbert');
    _llamaGenerate = _llamaLib.lookupFunction<_LlamaGenerateNative, _LlamaGenerateDart>('llama_bridge_generate');
    _llamaEncodeColbert = _llamaLib.lookupFunction<_LlamaEncodeColbertNative, _LlamaEncodeColbertDart>('llama_bridge_encode_colbert');
    _llamaFreeStr = _llamaLib.lookupFunction<_LlamaFreeStrNative, _LlamaFreeStrDart>('llama_bridge_free_string');
  }

  bool openVault(String path, {int vectorDim = 128}) {
    final p = path.toNativeUtf8();
    try {
      return cbOpen(p, vectorDim);
    } finally {
      malloc.free(p);
    }
  }

  int appendEntry(String title, String body, Float32List? embeddings, int tokenCount, {int flags = 1}) {
    final tPtr = title.toNativeUtf8();
    final bPtr = body.toNativeUtf8();
    Pointer<Float> ePtr = nullptr;
    try {
      if (embeddings != null && embeddings.isNotEmpty) {
        ePtr = malloc<Float>(embeddings.length);
        ePtr.asTypedList(embeddings.length).setAll(0, embeddings);
      }
      return cbAppend(tPtr, bPtr, ePtr, tokenCount, flags);
    } finally {
      malloc.free(tPtr);
      malloc.free(bPtr);
      if (ePtr != nullptr) malloc.free(ePtr);
    }
  }

  int updateEntry(int oldId, String title, String body, Float32List? embeddings, int tokenCount, {int flags = 1}) {
    final tPtr = title.toNativeUtf8();
    final bPtr = body.toNativeUtf8();
    Pointer<Float> ePtr = nullptr;
    try {
      if (embeddings != null && embeddings.isNotEmpty) {
        ePtr = malloc<Float>(embeddings.length);
        ePtr.asTypedList(embeddings.length).setAll(0, embeddings);
      }
      return cbUpdate(oldId, tPtr, bPtr, ePtr, tokenCount, flags);
    } finally {
      malloc.free(tPtr);
      malloc.free(bPtr);
      if (ePtr != nullptr) malloc.free(ePtr);
    }
  }

  String getByTitle(String title) {
    final tPtr = title.toNativeUtf8();
    try {
      final resPtr = _cbGetByTitle(tPtr);
      if (resPtr == nullptr) return '{"found":false}';
      final str = resPtr.toDartString();
      _cbFreeStr(resPtr);
      return str;
    } finally {
      malloc.free(tPtr);
    }
  }

  String listKeys() {
    final resPtr = _cbListKeys();
    if (resPtr == nullptr) return '{"count":0,"entries":[]}';
    final str = resPtr.toDartString();
    _cbFreeStr(resPtr);
    return str;
  }

  String searchMaxSim(Float32List queryEmb, int queryTokens, {int topK = 5}) {
    if (queryEmb.isEmpty || queryTokens <= 0) return '{"hits":[]}';
    final qPtr = malloc<Float>(queryEmb.length);
    try {
      qPtr.asTypedList(queryEmb.length).setAll(0, queryEmb);
      final resPtr = _cbSearchMaxSim(qPtr, queryTokens, topK);
      if (resPtr == nullptr) return '{"hits":[]}';
      final str = resPtr.toDartString();
      _cbFreeStr(resPtr);
      return str;
    } finally {
      malloc.free(qPtr);
    }
  }

  String extractBalancedJsonRust(String raw) {
    final rPtr = raw.toNativeUtf8();
    try {
      final outPtr = _rustExtractJson(rPtr);
      if (outPtr == nullptr) return '';
      final str = outPtr.toDartString();
      _rustFreeStr(outPtr);
      return str;
    } finally {
      malloc.free(rPtr);
    }
  }

  int findToolCallZig(Uint8List utf8Bytes) {
    if (utf8Bytes.isEmpty) return -1;
    final ptr = malloc<Uint8>(utf8Bytes.length);
    try {
      ptr.asTypedList(utf8Bytes.length).setAll(0, utf8Bytes);
      return _zigFindToolCall(ptr, utf8Bytes.length);
    } finally {
      malloc.free(ptr);
    }
  }

  ({Float32List embeddings, int tokenCount}) encodeColbert(String text, {int maxTokens = 256, int dim = 128}) {
    final tPtr = text.toNativeUtf8();
    final outPtr = malloc<Float>(maxTokens * dim);
    try {
      final tokens = _llamaEncodeColbert(tPtr, outPtr, maxTokens, dim);
      if (tokens <= 0) {
        return (embeddings: Float32List(0), tokenCount: 0);
      }
      final copy = Float32List.fromList(outPtr.asTypedList(tokens * dim));
      return (embeddings: copy, tokenCount: tokens);
    } finally {
      malloc.free(tPtr);
      malloc.free(outPtr);
    }
  }

  String generateChat(String prompt, {int maxTokens = 1024, double temp = 0.7}) {
    final pPtr = prompt.toNativeUtf8();
    try {
      final outPtr = _llamaGenerate(pPtr, maxTokens, temp);
      if (outPtr == nullptr) return '';
      final str = outPtr.toDartString();
      _llamaFreeStr(outPtr);
      return str;
    } finally {
      malloc.free(pPtr);
    }
  }
}
