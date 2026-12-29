package com.music.bitchord.data.stats

import android.content.Context
import android.util.Log
import com.music.bitchord.data.ReChordStoreBridge
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import uniffi.rechord_core.StoreHandle
import java.io.File
import java.time.YearMonth

/**
 * The listening of this account's *other* devices, as last downloaded.
 *
 * Kept apart from [ListeningStats]' own folder on purpose, and never written
 * into it: a phone's own months are the only thing it uploads, so anything
 * folded in from another phone would go back up as this one's and be counted
 * twice by everybody. Here each device has a folder of its own, its months are
 * *replaced* whenever a newer copy comes down, and the Replay adds them in only
 * when it is read. Downloading the same month twice therefore changes nothing,
 * and the order devices sync in doesn't matter.
 */
object PeerListening {

    /** What is held for one other device. */
    @Serializable
    data class Peer(
        val deviceId: String,
        val name: String = "",
        /** When that device last synced, from its manifest. */
        val updatedAt: Long = 0L,
        /** Month → Drive's md5 of the copy held here, to skip unchanged ones. */
        val months: Map<String, String> = emptyMap(),
    )

    private const val DIRECTORY = "listening-peers"
    private const val INDEX = "index.json"
    private const val TAG = "ReChordPeers"
    private const val MAX_BUCKET_BYTES = 8L * 1024L * 1024L
    private val DEVICE_ID_REGEX = Regex("^[A-Za-z0-9_-]{1,64}$")
    private val MONTH_REGEX = Regex("^\\d{4}-(0[1-9]|1[0-2])$")

    internal fun isValidDeviceId(deviceId: String): Boolean = DEVICE_ID_REGEX.matches(deviceId)

    internal fun isValidMonth(month: String): Boolean = MONTH_REGEX.matches(month)

    private val json = Json {
        ignoreUnknownKeys = true
        encodeDefaults = true
    }

    private var legacyRoot: File? = null
    @Volatile
    private var storeHandle: StoreHandle? = null
    private val lock = Any()

    fun init(context: Context) {
        synchronized(lock) {
            legacyRoot = File(context.filesDir, DIRECTORY)
            storeHandle = ReChordStoreBridge.store(context)
        }
    }

    internal fun initForTesting(store: StoreHandle?, dir: File? = null) {
        synchronized(lock) {
            storeHandle = store
            legacyRoot = dir
        }
    }

    private val ready: Boolean get() = storeHandle != null

    private fun ensureMigratedLocked(store: StoreHandle) {
        val dir = legacyRoot ?: return
        if (!dir.isDirectory) return
        val subdirs = dir.listFiles()?.filter { it.isDirectory }.orEmpty()
        if (subdirs.isEmpty()) return
        for (devDir in subdirs) {
            val deviceId = devDir.name
            if (!isValidDeviceId(deviceId)) continue
            val indexFile = File(devDir, INDEX)
            val index = if (indexFile.isFile) {
                runCatching { json.decodeFromString(Peer.serializer(), indexFile.readText()) }.getOrNull()
            } else null
            val name = index?.name.orEmpty()
            val updatedAt = index?.updatedAt ?: devDir.lastModified()
            val filesToBackup = ArrayList<File>()
            var allMonthsOk = true
            devDir.listFiles()?.forEach { file ->
                if (!file.isFile || !file.name.endsWith(".json") || file.name == INDEX) return@forEach
                val month = file.name.removeSuffix(".json")
                if (!isValidMonth(month) || file.length() > MAX_BUCKET_BYTES) return@forEach
                val raw = runCatching { file.readText() }.getOrNull()
                if (raw == null) {
                    allMonthsOk = false
                    return@forEach
                }
                if (raw.isBlank()) return@forEach
                val md5 = index?.months?.get(month).orEmpty()
                if (runCatching { store.putPeerMonthIfAbsent(deviceId, name, updatedAt, month, raw, md5) }.isSuccess) {
                    filesToBackup += file
                } else {
                    allMonthsOk = false
                }
            }
            val indexTouched = if (allMonthsOk && indexFile.isFile) {
                runCatching { store.touchPeerDeviceIfAbsent(deviceId, name, updatedAt) }.isSuccess
            } else false
            if ((filesToBackup.isNotEmpty() || indexTouched) && runCatching { store.checkpointDurable() }.isSuccess) {
                filesToBackup.forEach { file ->
                    runCatching { file.renameTo(File(devDir, "${file.name}.bak")) }
                }
                if (indexTouched) {
                    runCatching { indexFile.renameTo(File(devDir, "$INDEX.bak")) }
                }
            }
        }
    }

    /** Every other device with anything held, as last synced. */
    fun peers(): List<Peer> = synchronized(lock) {
        val store = storeHandle ?: return emptyList()
        ensureMigratedLocked(store)
        runCatching {
            store.listPeerDevices().map { rec ->
                Peer(
                    deviceId = rec.deviceId,
                    name = rec.name,
                    updatedAt = rec.updatedAtMs,
                    months = rec.months.associate { it.month to it.md5 },
                )
            }
        }.onFailure { Log.w(TAG, "Failed to list peer devices", it) }
            .getOrDefault(emptyList())
    }

    /** Every peer device id present in the store. */
    fun deviceIds(): Set<String> = peers().mapTo(HashSet()) { it.deviceId }

    /** Every month any other device has listening in. */
    fun months(): Set<YearMonth> = synchronized(lock) {
        val store = storeHandle ?: return emptySet()
        ensureMigratedLocked(store)
        runCatching {
            store.listPeerMonths().mapNotNull { runCatching { YearMonth.parse(it) }.getOrNull() }.toSet()
        }.onFailure { Log.w(TAG, "Failed to list peer months", it) }
            .getOrDefault(emptySet())
    }

    /** Each other device's copy of [month], for adding into a Replay. */
    fun buckets(month: String): List<StoredBucket> = synchronized(lock) {
        val store = storeHandle ?: return emptyList()
        if (!isValidMonth(month)) return emptyList()
        ensureMigratedLocked(store)
        runCatching {
            store.getPeerBucketsForMonth(month).mapNotNull { raw ->
                runCatching { json.decodeFromString(StoredBucket.serializer(), raw) }
                    .onFailure { Log.w(TAG, "Discarding unreadable peer bucket for $month", it) }
                    .getOrNull()
            }
        }.onFailure { Log.w(TAG, "Failed to read peer buckets for $month", it) }
            .getOrDefault(emptyList())
    }

    /**
     * Replaces [deviceId]'s copy of [month] with [bytes] (a month as
     * [BucketMath.canonicalBytes] wrote it) and records [md5] against it.
     */
    fun putMonth(deviceId: String, name: String, updatedAt: Long, month: String, bytes: ByteArray, md5: String) {
        synchronized(lock) {
            val store = storeHandle ?: return
            require(isValidDeviceId(deviceId)) { "Not a device id: $deviceId" }
            require(isValidMonth(month)) { "Not a month: $month" }
            if (bytes.size > MAX_BUCKET_BYTES) {
                Log.w(TAG, "Skipping oversized peer month $deviceId/$month (${bytes.size} bytes)")
                return
            }
            ensureMigratedLocked(store)
            val raw = bytes.decodeToString()
            store.putPeerMonth(deviceId, name, updatedAt, month, raw, md5)
        }
    }

    /** Records [deviceId]'s name and sync time without touching its months. */
    fun touch(deviceId: String, name: String, updatedAt: Long) {
        synchronized(lock) {
            val store = storeHandle ?: return
            require(isValidDeviceId(deviceId)) { "Not a device id: $deviceId" }
            ensureMigratedLocked(store)
            store.touchPeerDevice(deviceId, name, updatedAt)
        }
    }

    /** Drops [month] of [deviceId]: it no longer has it either. */
    fun removeMonth(deviceId: String, month: String) {
        synchronized(lock) {
            val store = storeHandle ?: return
            if (!isValidDeviceId(deviceId) || !isValidMonth(month)) return
            runCatching { store.removePeerMonth(deviceId, month) }
            legacyRoot?.let { runCatching { File(File(it, deviceId), "$month.json").delete() } }
        }
    }

    /** Forgets [deviceId] entirely — removed from Drive, or now this phone. */
    fun removeDevice(deviceId: String) {
        synchronized(lock) {
            val store = storeHandle ?: return
            if (!isValidDeviceId(deviceId)) return
            runCatching { store.removePeerDevice(deviceId) }
            legacyRoot?.let { runCatching { File(it, deviceId).deleteRecursively() } }
        }
    }

    /** Forgets every other device, as disconnecting from Drive does. */
    fun clear() {
        synchronized(lock) {
            storeHandle?.let { runCatching { it.clearPeerListening() } }
            legacyRoot?.let { runCatching { it.deleteRecursively() } }
        }
    }
}
