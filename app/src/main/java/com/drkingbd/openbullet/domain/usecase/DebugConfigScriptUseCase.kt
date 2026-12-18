package com.drkingbd.openbullet.domain.usecase

import com.drkingbd.openbullet.di.DispatcherProvider
import com.drkingbd.openbullet.model.ConfigDebugResult
import com.drkingbd.openbullet.model.ProxyItem
import com.drkingbd.openbullet.network.HttpExecutionEngine
import com.drkingbd.openbullet.viewmodel.RunnerPacketHelper
import kotlinx.coroutines.withContext

/**
 * Domain UseCase that executes a single LoliScript debugging pipeline with optional proxy selection
 * and returns a structured [ConfigDebugResult] with trace logs, variables, and captures.
 */
class DebugConfigScriptUseCase(
    private val dispatchers: DispatcherProvider
) {
    suspend operator fun invoke(
        rawTestInput: String,
        scriptText: String,
        timeoutSec: Int,
        useProxy: Boolean,
        availableProxies: List<ProxyItem>,
        customUserAgent: String = ""
    ): ConfigDebugResult = withContext(dispatchers.io) {
        val chosenProxy = if (useProxy) {
            RunnerPacketHelper.chooseDebugProxy(availableProxies)
        } else {
            null
        }
        HttpExecutionEngine.executeDebugSuspend(
            rawLine = rawTestInput.ifBlank { DEFAULT_TEST_COMBO },
            scriptText = scriptText,
            timeoutSec = timeoutSec,
            proxyItem = chosenProxy,
            customUserAgent = customUserAgent
        )
    }

    companion object {
        const val DEFAULT_TEST_COMBO = "test@example.com:password123"
    }
}
