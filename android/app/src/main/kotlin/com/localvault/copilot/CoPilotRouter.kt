package com.localvault.copilot

import android.content.Context
import com.localvault.nativebridge.LlamaBridge
import com.localvault.nativebridge.VaultBridge
import io.flutter.plugin.common.MethodCall
import io.flutter.plugin.common.MethodChannel
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.json.JSONObject
import java.io.File
import java.util.concurrent.TimeUnit

class CoPilotRouter(private val context: Context) : MethodChannel.MethodCallHandler {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    override fun onMethodCall(call: MethodCall, result: MethodChannel.Result) {
        when (call.method) {
            "executeCommand" -> {
                val cmd = call.argument<String>("command") ?: ""
                val args = call.argument<Map<String, Any?>>("args") ?: emptyMap()
                scope.launch {
                    val response = executeCommand(cmd, args)
                    withContext(Dispatchers.Main) {
                        result.success(response)
                    }
                }
            }
            "batchIndexHalf" -> {
                val items = call.argument<List<Map<String, Any?>>>("items") ?: emptyList()
                scope.launch {
                    val count = batchIndexSlice(items)
                    withContext(Dispatchers.Main) {
                        result.success(count)
                    }
                }
            }
            else -> result.notImplemented()
        }
    }

    suspend fun executeCommand(command: String, args: Map<String, Any?>): String =
        withContext(Dispatchers.IO) {
            when (command) {
                "vault_read" -> {
                    val title = args["title"]?.toString() ?: ""
                    VaultBridge.nativeGetByTitle(title)
                }
                "vault_list" -> {
                    VaultBridge.nativeListKeys()
                }
                "vault_write" -> {
                    val title = args["title"]?.toString() ?: ""
                    val body = args["body"]?.toString() ?: ""
                    val flags = (args["flags"] as? Number)?.toInt() ?: VaultBridge.FLAG_ACTIVE
                    val dim = 128
                    val emb = LlamaBridge.nativeEncodeColbert("$title\n$body", 256, dim)
                    val tokenCount = if (emb.isNotEmpty()) emb.size / dim else 0
                    val id = VaultBridge.nativeAppend(title, body, emb, tokenCount, flags)
                    JSONObject().apply {
                        put("ok", id > 0)
                        put("id", id)
                        put("executor", "kotlin_jni")
                    }.toString()
                }
                "vault_update" -> {
                    val oldId = (args["old_id"] as? Number)?.toLong() ?: 0L
                    val title = args["title"]?.toString() ?: ""
                    val body = args["body"]?.toString() ?: ""
                    val flags = (args["flags"] as? Number)?.toInt() ?: VaultBridge.FLAG_ACTIVE
                    val dim = 128
                    val emb = LlamaBridge.nativeEncodeColbert("$title\n$body", 256, dim)
                    val tokenCount = if (emb.isNotEmpty()) emb.size / dim else 0
                    val newId = VaultBridge.nativeUpdate(oldId, title, body, emb, tokenCount, flags)
                    JSONObject().apply {
                        put("ok", newId > 0)
                        put("id", newId)
                        put("executor", "kotlin_jni")
                    }.toString()
                }
                "vault_delete" -> {
                    val entryId = (args["id"] as? Number)?.toLong() ?: 0L
                    val ok = VaultBridge.nativeDelete(entryId)
                    JSONObject().apply {
                        put("ok", ok)
                        put("executor", "kotlin_jni")
                    }.toString()
                }
                "vault_exec" -> {
                    runSandboxedExec(args["cmd"]?.toString() ?: "")
                }
                else -> JSONObject().put("error", "Unknown Kotlin command: $command").toString()
            }
        }

    private fun batchIndexSlice(items: List<Map<String, Any?>>): Int {
        var indexed = 0
        val dim = 128
        for (item in items) {
            val title = item["title"]?.toString() ?: continue
            val body = item["body"]?.toString() ?: ""
            val flags = (item["flags"] as? Number)?.toInt() ?: VaultBridge.FLAG_ACTIVE
            val emb = LlamaBridge.nativeEncodeColbert("$title\n$body", 256, dim)
            val tokenCount = if (emb.isNotEmpty()) emb.size / dim else 0
            val id = VaultBridge.nativeAppend(title, body, emb, tokenCount, flags)
            if (id > 0) indexed++
        }
        return indexed
    }

    private fun runSandboxedExec(shellCmd: String): String {
        if (shellCmd.isBlank()) {
            return JSONObject().put("exit_code", -1).put("stderr", "Empty command").toString()
        }
        return try {
            val sandboxDir = File(context.filesDir, "vault_sandbox").apply { mkdirs() }
            val process = ProcessBuilder("/system/bin/sh", "-c", shellCmd)
                .directory(sandboxDir)
                .redirectErrorStream(false)
                .start()

            val finished = process.waitFor(10, TimeUnit.SECONDS)
            if (!finished) {
                process.destroyForcibly()
                return JSONObject()
                    .put("exit_code", -2)
                    .put("stderr", "Execution timed out (10s limit)")
                    .toString()
            }

            val stdout = process.inputStream.bufferedReader().readText()
            val stderr = process.errorStream.bufferedReader().readText()
            JSONObject()
                .put("exit_code", process.exitValue())
                .put("stdout", stdout)
                .put("stderr", stderr)
                .put("executor", "kotlin_process_builder")
                .toString()
        } catch (e: Exception) {
            JSONObject()
                .put("exit_code", -1)
                .put("stderr", e.message ?: "Execution failed")
                .toString()
        }
    }
}
