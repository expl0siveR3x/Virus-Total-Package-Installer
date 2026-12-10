package com.vtinstaller.app.install

import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.asSharedFlow

data class InstallEvent(val ok: Boolean, val message: String)

object InstallEvents {
    private val _events = MutableSharedFlow<InstallEvent>(extraBufferCapacity = 4)
    val events = _events.asSharedFlow()

    val hasSubscribers: Boolean
        get() = _events.subscriptionCount.value > 0

    fun emit(event: InstallEvent) {
        _events.tryEmit(event)
    }
}
