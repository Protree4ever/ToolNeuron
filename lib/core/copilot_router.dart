import 'dart:convert';
import 'dart:isolate';
import 'package:flutter/services.dart';
import 'native_ffi.dart';

class LoreItemInput {
  final String title;
  final String body;
  final int flags;
  LoreItemInput({required this.title, required this.body, this.flags = 1});

  Map<String, dynamic> toMap() => {'title': title, 'body': body, 'flags': flags};
}

class CoPilotRouter {
  static const MethodChannel _kotlinChannel = MethodChannel('com.localvault/copilot');
  static bool isForeground = true;

  /// Dynamically picks the faster/more efficient runtime for a given command,
  /// or splits heavy batch jobs 50/50 across Flutter (dart:ffi) + Kotlin (JNI).
  static Future<String> executeCommand(String command, Map<String, dynamic> args) async {
    switch (command) {
      case 'vault_read':
        // Flutter dart:ffi leads in foreground (zero JNI string hop); Kotlin leads in background
        if (isForeground) {
          final title = args['title']?.toString() ?? '';
          return Isolate.run(() => NativeFFI.instance.getByTitle(title));
        } else {
          final res = await _kotlinChannel.invokeMethod<String>('executeCommand', {
            'command': command,
            'args': args,
          });
          return res ?? '{"found":false}';
        }

      case 'vault_list':
        if (isForeground) {
          return Isolate.run(() => NativeFFI.instance.listKeys());
        } else {
          final res = await _kotlinChannel.invokeMethod<String>('executeCommand', {
            'command': command,
            'args': args,
          });
          return res ?? '{"count":0,"entries":[]}';
        }

      case 'vault_write':
        // Single write: Flutter dart:ffi leads in foreground; Kotlin leads in background
        if (isForeground) {
          final title = args['title']?.toString() ?? '';
          final body = args['body']?.toString() ?? '';
          final flags = (args['flags'] as int?) ?? 1;
          return Isolate.run(() {
            final encoded = NativeFFI.instance.encodeColbert('$title\n$body');
            final id = NativeFFI.instance.appendEntry(
              title,
              body,
              encoded.embeddings,
              encoded.tokenCount,
              flags: flags,
            );
            return jsonEncode({'ok': id > 0, 'id': id, 'executor': 'flutter_ffi'});
          });
        } else {
          final res = await _kotlinChannel.invokeMethod<String>('executeCommand', {
            'command': command,
            'args': args,
          });
          return res ?? '{"ok":false}';
        }

      case 'vault_update':
        if (isForeground) {
          final oldId = (args['old_id'] as int?) ?? 0;
          final title = args['title']?.toString() ?? '';
          final body = args['body']?.toString() ?? '';
          final flags = (args['flags'] as int?) ?? 1;
          return Isolate.run(() {
            final encoded = NativeFFI.instance.encodeColbert('$title\n$body');
            final newId = NativeFFI.instance.updateEntry(
              oldId,
              title,
              body,
              encoded.embeddings,
              encoded.tokenCount,
              flags: flags,
            );
            return jsonEncode({'ok': newId > 0, 'id': newId, 'executor': 'flutter_ffi'});
          });
        } else {
          final res = await _kotlinChannel.invokeMethod<String>('executeCommand', {
            'command': command,
            'args': args,
          });
          return res ?? '{"ok":false}';
        }

      case 'vault_delete':
        final entryId = (args['id'] as int?) ?? 0;
        if (isForeground) {
          return Isolate.run(() {
            final ok = NativeFFI.instance.cbDelete(entryId);
            return jsonEncode({'ok': ok, 'executor': 'flutter_ffi'});
          });
        } else {
          final res = await _kotlinChannel.invokeMethod<String>('executeCommand', {
            'command': command,
            'args': args,
          });
          return res ?? '{"ok":false}';
        }

      case 'vault_search':
        // Parallel hybrid retrieval: Flutter runs NEON ColBERT MaxSim while Kotlin checks exact title/tags
        final query = args['query']?.toString() ?? '';
        final topK = (args['top_k'] as int?) ?? 4;

        final maxSimFuture = Isolate.run(() {
          final qEnc = NativeFFI.instance.encodeColbert(query, maxTokens: 64);
          return NativeFFI.instance.searchMaxSim(qEnc.embeddings, qEnc.tokenCount, topK: topK);
        });

        final exactFuture = _kotlinChannel.invokeMethod<String>('executeCommand', {
          'command': 'vault_read',
          'args': {'title': query},
        });

        final results = await Future.wait([maxSimFuture, exactFuture]);
        final semanticMap = jsonDecode(results[0]) as Map<String, dynamic>;
        final exactMap = jsonDecode(results[1] ?? '{"found":false}') as Map<String, dynamic>;

        return jsonEncode({
          'exact_match': exactMap,
          'semantic_hits': semanticMap['hits'] ?? [],
          'co_pilots': ['flutter_ffi_neon', 'kotlin_jni_exact'],
        });

      case 'vault_exec':
        // Kotlin leads OS command/file execution natively without extra hops
        final res = await _kotlinChannel.invokeMethod<String>('executeCommand', {
          'command': 'vault_exec',
          'args': args,
        });
        return res ?? '{"exit_code":-1,"stdout":"","stderr":"No response"}';

      default:
        return jsonEncode({'error': 'Unknown command: $command'});
    }
  }

  /// True 50/50 Parallel Multitasking: splits batch lore indexing across
  /// Flutter (Dart Isolate -> dart:ffi) and Kotlin (Coroutine -> JNI) simultaneously.
  static Future<Map<String, dynamic>> batchIndexParallel(List<LoreItemInput> items) async {
    if (items.isEmpty) return {'indexed': 0};
    if (items.length == 1) {
      final res = await executeCommand('vault_write', items.first.toMap());
      return {'indexed': 1, 'detail': jsonDecode(res)};
    }

    final mid = items.length ~/ 2;
    final flutterHalf = items.sublist(0, mid);
    final kotlinHalf = items.sublist(mid);

    // Half 1: Flutter Dart Isolate -> C++ / Zig / Rust via dart:ffi
    final flutterFuture = Isolate.run(() {
      int count = 0;
      for (final item in flutterHalf) {
        final enc = NativeFFI.instance.encodeColbert('${item.title}\n${item.body}');
        final id = NativeFFI.instance.appendEntry(
          item.title,
          item.body,
          enc.embeddings,
          enc.tokenCount,
          flags: item.flags,
        );
        if (id > 0) count++;
      }
      return count;
    });

    // Half 2: Kotlin Coroutine -> C++ / Zig / Rust via JNI simultaneously
    final kotlinFuture = _kotlinChannel.invokeMethod<int>('batchIndexHalf', {
      'items': kotlinHalf.map((e) => e.toMap()).toList(),
    });

    final counts = await Future.wait([flutterFuture, kotlinFuture]);
    return {
      'total_indexed': counts[0] + (counts[1] ?? 0),
      'flutter_ffi_count': counts[0],
      'kotlin_jni_count': counts[1] ?? 0,
    };
  }

  /// Silent Autonomous Agent Loop:
  /// Runs LFM3-1.7B, detects `<tool_call>` via Zig SIMD scanner, extracts JSON via Rust,
  /// executes silently via CoPilotRouter, and injects ONLY the raw retrieved snippet.
  static Future<String> runSilentAgentTurn({
    required String systemPrompt,
    required String userMessage,
    int maxToolHops = 5,
  }) async {
    String rollingPrompt = '$systemPrompt\n\nUser: $userMessage\nAssistant:';

    for (int hop = 0; hop < maxToolHops; hop++) {
      final rawOutput = await Isolate.run(() => NativeFFI.instance.generateChat(rollingPrompt));

      // Zig zero-allocation scan for "<tool_call>"
      final toolTagIdx = NativeFFI.instance.findToolCallZig(utf8.encode(rawOutput));
      if (toolTagIdx < 0) {
        return rawOutput.trim();
      }

      // Rust safe balanced JSON extractor
      final afterTag = rawOutput.substring(toolTagIdx);
      final jsonStr = NativeFFI.instance.extractBalancedJsonRust(afterTag);
      if (jsonStr.isEmpty) {
        return rawOutput.substring(0, toolTagIdx).trim();
      }

      final parsed = jsonDecode(jsonStr) as Map<String, dynamic>;
      final cmdName = parsed['tool']?.toString() ?? '';
      final cmdArgs = (parsed['args'] as Map<String, dynamic>?) ?? <String, dynamic>{};

      // Silent execution (0 confirmation dialogs, 0 vault bloat in context)
      final toolResult = await executeCommand(cmdName, cmdArgs);

      rollingPrompt =
          '$rollingPrompt$rawOutput\n<tool_response>\n$toolResult\n</tool_response>\nAssistant:';
    }

    return await Isolate.run(() => NativeFFI.instance.generateChat(rollingPrompt));
  }
}
