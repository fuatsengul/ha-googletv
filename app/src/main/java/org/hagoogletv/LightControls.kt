package org.hagoogletv

import androidx.compose.runtime.mutableStateMapOf
import kotlinx.coroutines.*
import org.json.JSONObject

// The "before" value includes earlier remote presses, even while HA is still
// reporting the old state. Build an absolute command from that value exactly once.
internal class LightRequest(val before: Thing, val percent: Int?) {
    val on = percent != null || !before.on
    val payload = command(before,percent)

    fun display(actual: Thing): Thing {
        if (!actual.available) return actual
        return actual.copy(state = if (on) "on" else "off",
            brightness = if (on) percent ?: before.brightness else before.brightness)
    }

    fun matches(actual: Thing) = actual.on == on && (percent == null ||
        actual.brightness?.let { kotlin.math.abs(it - percent) <= 1 } == true)
}

// One worker per light. Collapse intermediate key repeats into the latest target.
// No commands are retained across disconnects or changes of account.
internal class LightControls(
    private val scope: CoroutineScope,
    private val read: (String) -> Thing?,
    private val failed: () -> Unit,
    private val idle: () -> Unit,
) {
    private val desired = mutableStateMapOf<String,LightRequest>()
    private val workers = mutableMapOf<String,Job>()
    val busy get() = workers.isNotEmpty()

    fun display(actual: List<Thing>): List<Thing> = if (desired.isEmpty()) actual
        else actual.map { desired[it.id]?.display(it) ?: it }

    fun reset() {
        val old = workers.values.toList()
        workers.clear()
        desired.clear()
        old.forEach { it.cancel() }
    }

    fun submit(light: Thing, percent: Int?, send: suspend (JSONObject) -> Unit) {
        val id = light.id
        desired[id] = LightRequest(light,percent)
        if (id in workers) return
        val job = scope.launch(start = CoroutineStart.LAZY) {
            try {
                while (isActive) {
                    val target = desired[id] ?: break
                    val device = read(id) ?: break
                    if (!device.available || (target.percent != null && !device.dimmable)) break
                    val started = System.nanoTime()
                    send(target.payload)
                    // Pace brightness commands even when the server responds immediately.
                    if (target.percent != null) delay(150 - (System.nanoTime() - started)/1_000_000)
                    if (target !== desired[id]) continue
                    // Service completion and state_changed often arrive out of order.
                    // Give the hardware a short window to report its actual level.
                    val deadline = System.nanoTime() + 2_500_000_000L
                    while (target === desired[id] && System.nanoTime() < deadline) {
                        val actual = read(id) ?: break
                        if (!actual.available || target.matches(actual)) break
                        delay(40)
                    }
                    if (target === desired[id]) break
                }
            } catch (_: TimeoutCancellationException) { failed() }
            catch (e: CancellationException) { throw e }
            catch (_: Exception) { failed() }
            finally {
                if (workers[id] === coroutineContext.job) {
                    workers.remove(id)
                    desired.remove(id)
                    if (!busy) idle()
                }
            }
        }
        workers[id] = job
        job.start()
    }
}
