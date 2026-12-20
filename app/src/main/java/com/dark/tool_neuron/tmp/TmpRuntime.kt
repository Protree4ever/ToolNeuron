package com.dark.tool_neuron.tmp

import android.content.Context
import com.dark.tn_security.TnLevel
import com.dark.tn_security.TnModule
import com.dark.tn_security.TnSecurity
import dagger.hilt.android.qualifiers.ApplicationContext
import javax.inject.Inject
import javax.inject.Singleton

/**
 * Process-wide Memory Path. The UI unlocks it; the tool loop consumes it.
 * Keeping one session means a model call and the editor see the same files.
 */
@Singleton
class TmpRuntime @Inject constructor(
    @ApplicationContext context: Context,
) {
    val session: TmpSession = TmpSession(
        root = context.filesDir.toPath().resolve("TMP"),
        deriver = Argon2idDeriver(),
        audit = TmpAudit { event ->
            TnSecurity.log(
                level = TnLevel.INFO,
                module = TnModule.TN_APP,
                message = "tmp ${event.action} ${event.path} bytes=${event.bytes}",
                tag = "TMP",
                opId = null,
                file = null,
                line = 0,
                func = null,
            )
        },
    )

    val tools: TmpTools? get() = session.toolsOrNull()

    fun promptBlock(modelId: String?, userMessage: String, budgetTokens: Int = 1200): String =
        session.promptBlock(modelId, userMessage, budgetTokens)
}
