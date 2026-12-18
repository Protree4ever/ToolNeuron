package com.dark.tool_neuron.ui.tools

import com.dark.hxs_encryptor.PolicyEngine
import com.dark.tool_neuron.data.SecurityManager
import com.dark.tool_neuron.data.SessionHolder

class ToolSecurityGate(
    private val securityManager: SecurityManager,
    private val sessionHolder: SessionHolder,
) {

    enum class GateResult { ALLOWED, PIN_REQUIRED, DENIED }

    fun checkToolAccess(sessionToken: ByteArray): GateResult {
        if (PolicyEngine.isAllowed(PolicyEngine.Feature.INFERENCE, sessionToken)) {
            return GateResult.ALLOWED
        }
        return if (securityManager.isLockEnabled && !sessionHolder.active.value) {
            GateResult.PIN_REQUIRED
        } else {
            GateResult.DENIED
        }
    }

    suspend fun requestToolApproval(
        toolName: String,
        sessionToken: ByteArray,
        onPinVerified: suspend () -> Unit,
        onApprovalRequested: suspend () -> Boolean,
        onApproved: suspend () -> Unit,
        onDenied: suspend () -> Unit
    ) {
        require(toolName.isNotBlank())
        val gateResult = checkToolAccess(sessionToken)
        val accessGranted = when (gateResult) {
            GateResult.DENIED -> false
            GateResult.PIN_REQUIRED -> {
                onPinVerified()
                checkToolAccess(sessionHolder.get() ?: sessionToken) == GateResult.ALLOWED
            }
            GateResult.ALLOWED -> true
        }
        if (accessGranted && onApprovalRequested()) {
            onApproved()
        } else {
            onDenied()
        }
    }
}
