package org.hagoogletv

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

// Keep just the control socket warm between remote presses. Video lifetime
// belongs to its view and must never be extended by this timer.
internal class SessionIdle(
    private val scope: CoroutineScope,
    private val graceMillis: Long = 90_000L,
    private val expire: () -> Unit
) {
    private var timer: Job? = null

    fun schedule() {
        if (timer != null) return
        timer = scope.launch {
            delay(graceMillis)
            timer = null
            expire()
        }
    }

    fun cancel() {
        timer?.cancel()
        timer = null
    }
}
