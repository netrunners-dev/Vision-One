package dev.netrunners.visionone.phone

import android.content.Context
import android.content.pm.PackageManager
import androidx.core.content.ContextCompat
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

/** Lets work that has no screen ask for permissions. The app shows the question when it is open. */
class Permissions(private val context: Context) {
    /** Whether the app is on screen. */
    @Volatile
    var visible = false

    private val _wanted = MutableStateFlow<List<String>>(emptyList())
    val wanted: StateFlow<List<String>> = _wanted.asStateFlow()

    private val mutex = Mutex()
    private var answer = CompletableDeferred<Unit>()

    /** Returns whether all of them are allowed in the end. */
    suspend fun ask(vararg permissions: String): Boolean = mutex.withLock {
        val missing = permissions.filterNot(::granted)
        if (missing.isNotEmpty() && visible) {
            answer = CompletableDeferred()
            _wanted.value = missing
            answer.await()
        }
        permissions.all(::granted)
    }

    fun answered() {
        _wanted.value = emptyList()
        answer.complete(Unit)
    }

    private fun granted(permission: String) = ContextCompat.checkSelfPermission(context, permission) == PackageManager.PERMISSION_GRANTED
}
