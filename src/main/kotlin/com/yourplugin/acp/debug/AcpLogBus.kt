package com.yourplugin.acp.debug

import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.asSharedFlow

object AcpLogBus {
    private val _events = MutableSharedFlow<String>(extraBufferCapacity = 512)
    val events: SharedFlow<String> = _events.asSharedFlow()

    fun emit(message: String) {
        _events.tryEmit(message)
    }
}
