package org.pebbleos.phone

import android.content.Context
import android.net.Uri
import androidx.work.*
import com.google.android.gms.wearable.*
import kotlinx.coroutines.*
import kotlinx.coroutines.tasks.await
import org.pebbleos.bridge.Wire
import java.io.*
import java.security.MessageDigest
import java.util.UUID
import java.util.concurrent.TimeUnit
import java.util.concurrent.Executors
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException

/** Files survive process death; protocol frames themselves are never replayed across sessions. */
object Transfers {
    private fun directory(context: Context) = File(context.filesDir,"outbox").apply { mkdirs() }
    fun file(context: Context, id: String): File {
        UUID.fromString(id)
        return File(directory(context),"$id.pbw")
    }
    suspend fun queue(context: Context, uri: Uri): UUID = withContext(Dispatchers.IO) {
        check((directory(context).listFiles()?.size ?: 0) < 8) { "Queue full; finish or cancel queued transfers first" }
        val watch = context.getSharedPreferences("bridge",0).getString("watch","")
        check(!watch.isNullOrEmpty()) { "Choose a watch before queuing a PBW" }
        val id = UUID.randomUUID()
        val target = file(context,id.toString())
        val digest = MessageDigest.getInstance("SHA-256")
        var size = 0L
        try {
            context.contentResolver.openInputStream(uri).use { input ->
                checkNotNull(input) { "Cannot open PBW" }
                FileOutputStream(target).use { output ->
                    val buffer = ByteArray(16384)
                    while (true) {
                        currentCoroutineContext().ensureActive()
                        val count = input.read(buffer); if (count == -1) break
                        size += count; check(size <= 8*1024*1024) { "PBW exceeds 8 MB" }
                        digest.update(buffer,0,count); output.write(buffer,0,count)
                    }
                    output.fd.sync()
                }
            }
            check(size >= 4) { "Empty or invalid PBW" }
            val issue=org.pebbleos.bridge.PbwSupport.directInstallIssue(target)
            check(issue==null) { issue ?: "Unsupported PBW" }
            val sha = digest.digest().joinToString("") { "%02x".format(it.toInt() and 255) }
            val request = OneTimeWorkRequestBuilder<TransferWorker>().setId(id).addTag("pbw-transfer")
                .setInputData(workDataOf("job" to id.toString(),"sha" to sha,"watch" to watch))
                .setBackoffCriteria(BackoffPolicy.EXPONENTIAL,10,TimeUnit.SECONDS)
                .setConstraints(Constraints.Builder().setRequiresBatteryNotLow(true).build()).build()
            WorkManager.getInstance(context).enqueueUniqueWork("pbw-transfer",ExistingWorkPolicy.APPEND_OR_REPLACE,request).await()
            id
        } catch (error: Throwable) { target.delete(); throw error }
    }
    fun cancel(context: Context) { WorkManager.getInstance(context).cancelAllWorkByTag("pbw-transfer") }
    fun clean(context: Context, work: List<WorkInfo>) {
        val known = work.map { it.id.toString()+".pbw" }.toSet()
        directory(context).listFiles()?.filter { it.name !in known && System.currentTimeMillis()-it.lastModified() > 86400000 }?.forEach { it.delete() }
        for (info in work) if (info.state.isFinished) file(context,info.id.toString()).delete()
    }
}

private val transferIo = Executors.newFixedThreadPool(2)

class TransferWorker(context: Context, parameters: WorkerParameters) : CoroutineWorker(context,parameters) {
    override suspend fun doWork(): Result {
        val job = inputData.getString("job") ?: return Result.failure()
        val sha = inputData.getString("sha") ?: return Result.failure()
        val archive = Transfers.file(applicationContext,job)
        if (!archive.isFile || archive.length() !in 4..8*1024*1024) return Result.failure(workDataOf("error" to "PBW file unavailable"))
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
