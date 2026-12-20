package org.hagoogletv

import androidx.compose.runtime.snapshotFlow
import androidx.compose.runtime.snapshots.Snapshot
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.emitAll
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.launch
import kotlinx.coroutines.yield

// The accessibility service can be the first window after boot or an update.
// A native View has no Compose owner to deliver pending snapshot notifications.
// Observe only while a window is collecting. Never flush inside a state write.
internal fun <T> overlayState(read: () -> T): Flow<T> = flow {
    coroutineScope {
        val writes = Channel<Unit>(Channel.CONFLATED)
        val observer = Snapshot.registerGlobalWriteObserver { writes.trySend(Unit) }
        val notifier = launch {
            for (write in writes) {
                yield()
                Snapshot.sendApplyNotifications()
            }
        }
        try {
            Snapshot.sendApplyNotifications()
            emitAll(snapshotFlow(read))
        } finally {
            observer.dispose()
            writes.close()
            notifier.cancel()
        }
    }
}
