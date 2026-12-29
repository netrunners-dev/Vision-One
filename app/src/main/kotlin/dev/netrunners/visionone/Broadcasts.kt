package dev.netrunners.visionone

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import androidx.core.content.ContextCompat
import kotlinx.coroutines.channels.awaitClose
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.callbackFlow

/** System broadcasts as a flow. The receiver is registered while the flow is collected. */
fun Context.broadcasts(filter: IntentFilter): Flow<Intent> = callbackFlow {
    val receiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context, intent: Intent) {
            trySend(intent)
        }
    }
    ContextCompat.registerReceiver(this@broadcasts, receiver, filter, ContextCompat.RECEIVER_EXPORTED)
    awaitClose { unregisterReceiver(receiver) }
}
