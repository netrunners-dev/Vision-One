package dev.netrunners.visionone.phone

import android.app.role.RoleManager
import android.companion.AssociationRequest
import android.companion.BluetoothDeviceFilter
import android.companion.CompanionDeviceManager
import android.content.Context
import android.content.IntentSender
import android.os.Build
import android.util.Log

/**
 * Android's own note of which device belongs to which app. With the glasses in it, the app may open others while it is not
 * on screen itself, so alarms can also be set by voice while the phone is in a pocket.
 */
class Association(context: Context) {
    /** Some tablets do not have it. */
    private val manager: CompanionDeviceManager? = context.getSystemService(CompanionDeviceManager::class.java)
    private val roles = context.getSystemService(RoleManager::class.java)
    val possible get() = manager != null

    /** Since Android 14 there is a kind of its own for glasses, and their app may also handle calls. */
    private val glasses =
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) AssociationRequest.DEVICE_PROFILE_GLASSES.takeIf(roles::isRoleAvailable) else null

    val exists: Boolean
        get() = when {
            manager == null -> false
            glasses != null -> roles.isRoleHeld(glasses)
            Build.VERSION.SDK_INT >= 33 -> manager.myAssociations.isNotEmpty()
            else -> @Suppress("DEPRECATION") manager.associations.isNotEmpty()
        }

    /** Whether [Calls] can be answered and made loud. */
    val calls get() = glasses != null && exists

    /** Android finds paired glasses by their [address]. [ask] has to show its question. */
    fun request(address: String, ask: (IntentSender) -> Unit) {
        val filter = BluetoothDeviceFilter.Builder().setAddress(address).build()
        val request = AssociationRequest.Builder().addDeviceFilter(filter).setSingleDevice(true)
        if (glasses != null) request.setDeviceProfile(glasses)
        manager?.associate(
            request.build(),
            object : CompanionDeviceManager.Callback() {
                // Newer versions of Android call this too.
                @Deprecated("Has another name since Android 13")
                override fun onDeviceFound(intentSender: IntentSender) = ask(intentSender)

                override fun onFailure(error: CharSequence?) {
                    Log.w("Association", "Not associated: $error")
                }
            },
            null,
        )
    }
}
