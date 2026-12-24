import 'dart:convert';
import 'dart:io';
import 'dart:isolate';
import 'package:file_picker/file_picker.dart';
import 'package:flutter/material.dart';
import 'package:path_provider/path_provider.dart';
import 'core/copilot_router.dart';
import 'core/native_ffi.dart';

void main() {
  WidgetsFlutterBinding.ensureInitialized();
  runApp(const LocalVaultApp());
}

class LocalVaultApp extends StatelessWidget {
  const LocalVaultApp({super.key});

  @override
  Widget build(BuildContext context) {
    return MaterialApp(
      title: 'CBVault AI',
      debugShowCheckedModeBanner: false,
      theme: ThemeData(
        brightness: Brightness.dark,
        colorSchemeSeed: const Color(0xFF6EE7B7),
        useMaterial3: true,
      ),
      home: const AssistantScreen(),
    );
  }
}

class ChatMessage {
  final String role;
  final String text;
  ChatMessage({required this.role, required this.text});
}

class AssistantScreen extends StatefulWidget {
  const AssistantScreen({super.key});

  @override
  State<AssistantScreen> createState() => _AssistantScreenState();
}

class _AssistantScreenState extends State<AssistantScreen> with WidgetsBindingObserver {
  final TextEditingController _inputCtrl = TextEditingController();
  final ScrollController _scrollCtrl = ScrollController();
  final List<ChatMessage> _messages = [];

  bool _vaultReady = false;
  bool _chatLoaded = false;
  bool _colbertLoaded = false;
  bool _busy = false;
  String _statusLine = 'Initializing .cbvault...';

  static const String _defaultSystemPrompt = '''
You are a direct, lossless AI assistant connected to an infinite external `.cbvault` memory bank that consumes 0 context tokens until queried.
Available silent tools (emit inside <tool_call>{"tool":"NAME","args":{...}}</tool_call>):
- vault_read: {"title": "exact title"}
- vault_write: {"title": "unique title", "body": "full uncut verbatim text", "flags": 1}
- vault_update: {"old_id": 1, "title": "title", "body": "full updated verbatim text", "flags": 1}
- vault_delete: {"id": 1}
- vault_list: {}
- vault_search: {"query": "semantic or keyword query", "top_k": 4}
- vault_exec: {"cmd": "sandboxed shell command"}
Rules:
1. Never summarize, truncate, or cut off details when writing to `.cbvault`.
2. Call `vault_search` or `vault_read` silently whenever past lore, facts, or notes may apply.
3. After receiving <tool_response>, answer the user directly and accurately.
''';

  @override
  void initState() {
    super.initState();
    WidgetsBinding.instance.addObserver(this);
    _initVault();
  }

  @override
  void dispose() {
    WidgetsBinding.instance.removeObserver(this);
    _inputCtrl.dispose();
    _scrollCtrl.dispose();
    super.dispose();
  }

  @override
  void didChangeAppLifecycleState(AppLifecycleState state) {
    // Dynamically hand Co-Pilot lead to Kotlin ForegroundService when backgrounded
    CoPilotRouter.isForeground = (state == AppLifecycleState.resumed);
  }

  Future<void> _initVault() async {
    try {
      final dir = await getApplicationDocumentsDirectory();
      final vaultPath = '${dir.path}/master_memory.cbvault';
      final ok = await Isolate.run(() => NativeFFI.instance.openVault(vaultPath, vectorDim: 128));
      setState(() {
        _vaultReady = ok;
        _statusLine = ok ? 'Vault ready (0 ctx bloat) • Load GGUF models' : 'Failed to open .cbvault';
      });
    } catch (e) {
      setState(() => _statusLine = 'Native init error: $e');
    }
  }

  Future<void> _pickAndLoadModel({required bool isColbert}) async {
    final res = await FilePicker.platform.pickFiles(type: FileType.any);
    final path = res?.files.single.path;
    if (path == null || path.isEmpty) return;

    setState(() {
      _busy = true;
      _statusLine = isColbert ? 'Mapping LFM2.5-ColBERT-350M...' : 'Mapping LFM3-1.7B (4 Gold threads, FA, Q8_0)...';
    });

    final ok = await Isolate.run(() {
      if (isColbert) {
        return NativeFFI.instance.llamaLoadColbert(path, 4);
      } else {
        return NativeFFI.instance.llamaLoadChat(path, 4096, 4);
      }
    });

    setState(() {
      _busy = false;
      if (isColbert) _colbertLoaded = ok;
      if (!isColbert) _chatLoaded = ok;
      _statusLine = 'Vault: ${_vaultReady ? "ON" : "OFF"} | Chat: ${_chatLoaded ? "ON" : "OFF"} | ColBERT: ${_colbertLoaded ? "ON" : "OFF"}';
    });
  }

  Future<void> _sendMessage() async {
    final text = _inputCtrl.text.trim();
    if (text.isEmpty || _busy) return;

    if (!_chatLoaded) {
      setState(() {
        _messages.add(ChatMessage(role: 'system', text: 'Load LFM3-1.7B GGUF first using the top bar.'));
      });
      return;
    }

    _inputCtrl.clear();
    setState(() {
      _busy = true;
      _messages.add(ChatMessage(role: 'user', text: text));
    });
    _scrollToBottom();

    try {
      final reply = await CoPilotRouter.runSilentAgentTurn(
        systemPrompt: _defaultSystemPrompt,
        userMessage: text,
      );
      setState(() {
        _messages.add(ChatMessage(role: 'assistant', text: reply));
      });
    } catch (e) {
      setState(() {
        _messages.add(ChatMessage(role: 'system', text: 'Error: $e'));
      });
    } finally {
      setState(() => _busy = false);
      _scrollToBottom();
    }
  }

  void _scrollToBottom() {
    WidgetsBinding.instance.addPostFrameCallback((_) {
      if (_scrollCtrl.hasClients) {
        _scrollCtrl.animateTo(
          _scrollCtrl.position.maxScrollExtent,
          duration: const Duration(milliseconds: 200),
          curve: Curves.easeOut,
        );
      }
    });
  }

  Future<void> _openVaultInspector() async {
    final rawKeys = await CoPilotRouter.executeCommand('vault_list', {});
    final decoded = jsonDecode(rawKeys) as Map<String, dynamic>;
    final entries = (decoded['entries'] as List<dynamic>?) ?? [];

    if (!mounted) return;
    showModalBottomSheet(
      context: context,
      isScrollControlled: true,
      builder: (ctx) {
        return DraggableScrollableSheet(
          expand: false,
          initialChildSize: 0.75,
          builder: (_, scrollController) {
            return Padding(
              padding: const EdgeInsets.all(16),
              child: Column(
                crossAxisAlignment: CrossAxisAlignment.start,
                children: [
                  Text(
                    'Lossless .cbvault Records (${entries.length})',
                    style: Theme.of(ctx).textTheme.titleMedium,
                  ),
                  const SizedBox(height: 8),
                  Expanded(
                    child: ListView.builder(
                      controller: scrollController,
                      itemCount: entries.length,
                      itemBuilder: (_, i) {
                        final item = entries[i] as Map<String, dynamic>;
                        return ListTile(
                          dense: true,
                          title: Text('#${item['id']} — ${item['title']}'),
                          subtitle: Text('Hash: ${item['hash']} | Flags: ${item['flags']}'),
                          onTap: () async {
                            final full = await CoPilotRouter.executeCommand(
                              'vault_read',
                              {'title': item['title']},
                            );
                            final rec = jsonDecode(full) as Map<String, dynamic>;
                            if (!ctx.mounted) return;
                            showDialog(
                              context: ctx,
                              builder: (dCtx) => AlertDialog(
                                title: Text(rec['title']?.toString() ?? ''),
                                content: SingleChildScrollView(
                                  child: SelectableText(rec['body']?.toString() ?? ''),
                                ),
                                actions: [
                                  TextButton(
                                    onPressed: () => Navigator.pop(dCtx),
                                    child: const Text('Close'),
                                  ),
                                ],
                              ),
                            );
                          },
                        );
                      },
                    ),
                  ),
                ],
              ),
            );
          },
        );
      },
    );
  }

  @override
  Widget build(BuildContext context) {
    return Scaffold(
      appBar: AppBar(
        title: const Text('CBVault AI'),
        actions: [
          IconButton(
            tooltip: 'Load LFM3-1.7B Chat GGUF',
            icon: Icon(Icons.chat_bubble_outline, color: _chatLoaded ? Colors.greenAccent : null),
            onPressed: _busy ? null : () => _pickAndLoadModel(isColbert: false),
          ),
          IconButton(
            tooltip: 'Load LFM2.5-ColBERT-350M GGUF',
            icon: Icon(Icons.hub_outlined, color: _colbertLoaded ? Colors.greenAccent : null),
            onPressed: _busy ? null : () => _pickAndLoadModel(isColbert: true),
          ),
          IconButton(
            tooltip: 'Inspect Lossless Vault',
            icon: const Icon(Icons.storage_outlined),
            onPressed: _openVaultInspector,
          ),
        ],
      ),
      body: Column(
        children: [
          Container(
            width: double.infinity,
            padding: const EdgeInsets.symmetric(horizontal: 12, vertical: 6),
            color: Colors.black26,
            child: Text(_statusLine, style: const TextStyle(fontSize: 12)),
          ),
          Expanded(
            child: ListView.builder(
              controller: _scrollCtrl,
              padding: const EdgeInsets.all(12),
              itemCount: _messages.length,
              itemBuilder: (_, idx) {
                final msg = _messages[idx];
                final isUser = msg.role == 'user';
                return Align(
                  alignment: isUser ? Alignment.centerRight : Alignment.centerLeft,
                  child: Container(
                    margin: const EdgeInsets.symmetric(vertical: 4),
                    padding: const EdgeInsets.all(12),
                    constraints: BoxConstraints(maxWidth: MediaQuery.of(context).size.width * 0.84),
                    decoration: BoxDecoration(
                      color: isUser ? const Color(0xFF1F3A33) : const Color(0xFF1E2229),
                      borderRadius: BorderRadius.circular(12),
                    ),
                    child: SelectableText(msg.text),
                  ),
                );
              },
            ),
          ),
          if (_busy) const LinearProgressIndicator(minHeight: 2),
          SafeArea(
            child: Padding(
              padding: const EdgeInsets.fromLTRB(10, 6, 10, 8),
              child: Row(
                children: [
                  Expanded(
                    child: TextField(
                      controller: _inputCtrl,
                      minLines: 1,
                      maxLines: 4,
                      decoration: const InputDecoration(
                        hintText: 'Message assistant...',
                        border: OutlineInputBorder(),
                        isDense: true,
                      ),
                    ),
                  ),
                  const SizedBox(width: 8),
                  IconButton.filled(
                    onPressed: _busy ? null : _sendMessage,
                    icon: const Icon(Icons.send),
                  ),
                ],
              ),
            ),
          ),
        ],
      ),
    );
  }
}
