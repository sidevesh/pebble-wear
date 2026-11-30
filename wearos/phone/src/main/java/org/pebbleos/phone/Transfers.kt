package org.pebbleos.phone

import android.content.Context
import androidx.work.*
import com.google.android.gms.wearable.*
import kotlinx.coroutines.*
import kotlinx.coroutines.tasks.await
import org.pebbleos.bridge.Wire
import java.io.*
import java.util.UUID
import java.util.concurrent.Executors
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException

/** Staged files for transfers queued before the installer moved to Pebble. */
private object Transfers {
    private fun directory(context: Context) = File(context.filesDir,"outbox").apply { mkdirs() }
    fun file(context: Context, id: String): File {
        UUID.fromString(id)
        return File(directory(context),"$id.pbw")
    }
}

private val transferIo = Executors.newFixedThreadPool(2)

class TransferWorker(context: Context, parameters: WorkerParameters) : CoroutineWorker(context,parameters) {
    override suspend fun doWork(): Result {
        val job = inputData.getString("job") ?: return Result.failure()
        val sha = inputData.getString("sha") ?: return Result.failure()
        val archive = Transfers.file(applicationContext,job)
        if (!archive.isFile || archive.length() !in 4..8*1024*1024) {
            archive.delete()
            return Result.failure(workDataOf("error" to "PBW file unavailable"))
        }
        val client = Wearable.getChannelClient(applicationContext)
        var channel: ChannelClient.Channel? = null
        return try {
            withTimeout(Wire.STARTUP_WAIT_MS + 165_000L) {
                val caps = Wearable.getCapabilityClient(applicationContext).getCapability("pebble_firmware",CapabilityClient.FILTER_REACHABLE).await()
                val selected = inputData.getString("watch")
                val node = if (selected.isNullOrEmpty()) caps.nodes.singleOrNull() else caps.nodes.find { it.id == selected }
                checkNotNull(node) { "Choose a reachable bridge watch" }
                setProgress(workDataOf("status" to "Sending to ${node.displayName}"))
                channel = client.openChannel(node.id,Wire.INSTALL_PATH).await()
                val input = client.getInputStream(channel!!).await()
                val output = client.getOutputStream(channel!!).await()
                suspendCancellableCoroutine<Unit> { continuation ->
                    val task = transferIo.submit {
                    try {
                    DataInputStream(input).use { incoming ->
                        DataOutputStream(output).use { outgoing ->
                            outgoing.writeUTF(job); outgoing.writeUTF(sha); outgoing.writeLong(archive.length()); outgoing.flush()
                            val offset=incoming.readLong()
                            check(offset in -1..archive.length()) { "Invalid watch resume offset" }
                            if (offset >= 0) archive.inputStream().use { source ->
                                var skip=offset
                                while (skip>0) { val count=source.skip(skip); if (count<=0) throw EOFException("PBW resume failed"); skip-=count }
                                val bytes = ByteArray(16384)
                                while (true) {
                                    if (!continuation.isActive) throw IOException("Transfer cancelled")
                                    val count = source.read(bytes); if (count == -1) break
                                    outgoing.write(bytes,0,count)
                                }
                                outgoing.flush()
                            }
                            val success = incoming.readBoolean(); val message = incoming.readUTF()
                            if (!success) throw IOException(message)
                        }
                    }
                    if (continuation.isActive) continuation.resume(Unit)
                    } catch (error: Exception) { if (continuation.isActive) continuation.resumeWithException(error) }
                    }
                    continuation.invokeOnCancellation {
                        channel?.let { client.close(it) }
                        try { input.close() } catch (_: IOException) {}
                        try { output.close() } catch (_: IOException) {}
                        task.cancel(true)
                    }
                }
                archive.delete(); Result.success(workDataOf("status" to "Installed"))
            }
        } catch (timeout: TimeoutCancellationException) {
            setProgress(workDataOf("status" to "Transfer timed out; waiting to retry"))
            if (runAttemptCount >= 20) { archive.delete(); Result.failure(workDataOf("error" to "Transfer timed out; select the PBW again to retry")) }
            else Result.retry()
        } catch (cancelled: CancellationException) { throw cancelled }
        catch (error: Exception) {
            setProgress(workDataOf("status" to (error.message ?: "Waiting for watch")))
            if (runAttemptCount >= 20) { archive.delete(); Result.failure(workDataOf("error" to "Could not deliver PBW; select it again to retry")) }
            else Result.retry()
        } finally { channel?.let { client.close(it) } }
    }
}
