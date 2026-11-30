package org.pebbleos.phone

import android.content.ComponentName
import android.content.ServiceConnection
import android.os.IBinder
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout
import rikka.shizuku.Shizuku

internal object ShizukuRegistration {
    const val MANAGER_PACKAGE = "moe.shizuku.privileged.api"
    const val MIN_VERSION = 13

    suspend fun addWatch(): Boolean {
        val args = Shizuku.UserServiceArgs(ComponentName(BuildConfig.APPLICATION_ID, PebbleRegistrationService::class.java.name))
            .processNameSuffix("pebble_setup")
            .tag("pebble-setup")
            .version(1)
            .daemon(false)
        val remote = CompletableDeferred<IPebbleRegistration>()
        val connection = object : ServiceConnection {
            override fun onServiceConnected(name: ComponentName, binder: IBinder) {
                if (binder.pingBinder()) remote.complete(IPebbleRegistration.Stub.asInterface(binder))
                else remote.completeExceptionally(IllegalStateException("Shizuku service exited"))
            }

            override fun onServiceDisconnected(name: ComponentName) {
                remote.completeExceptionally(IllegalStateException("Shizuku service disconnected"))
            }
        }
        try {
            Shizuku.bindUserService(args, connection)
            val service = withTimeout(12_000) { remote.await() }
            return withContext(Dispatchers.IO) { service.addWatch() }
        } finally {
            // The app only needs shell access for this registration.
            runCatching { Shizuku.unbindUserService(args, connection, true) }
        }
    }
}
