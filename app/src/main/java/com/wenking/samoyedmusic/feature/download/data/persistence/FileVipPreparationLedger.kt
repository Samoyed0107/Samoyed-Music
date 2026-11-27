package com.wenking.samoyedmusic.feature.download.data.persistence

import com.wenking.samoyedmusic.feature.download.VipPreparationLedger
import com.wenking.samoyedmusic.feature.download.VipPreparationRecord
import com.wenking.samoyedmusic.feature.download.VipPreparationReservation
import com.wenking.samoyedmusic.feature.download.VipPreparationState
import java.io.DataInputStream
import java.io.DataOutputStream
import java.io.File
import java.io.FileOutputStream
import java.io.RandomAccessFile
import java.nio.file.Files
import java.nio.file.StandardCopyOption
import java.util.concurrent.ConcurrentHashMap

/** A local at-most-one dispatch reservation, NOT a server idempotency or exactly-once contract. */
class FileVipPreparationLedger(file: File) : VipPreparationLedger {
    private val file = file.canonicalFile
    private val lockFile = File(this.file.path + ".lock")

    override fun read(key: String): VipPreparationRecord? = locked { load()[key] }

    override fun reserve(key: String, sessionFence: String): VipPreparationReservation = locked {
        require(key.matches(DIGEST) && sessionFence.matches(DIGEST))
        val rows = load()
        rows[key]?.let { return@locked VipPreparationReservation(false, it) }
        check(rows.size < MAX_ROWS) { "Preparation ledger capacity reached; reconciliation required." }
        val record = VipPreparationRecord(sessionFence, VipPreparationState.Preparing)
        rows[key] = record
        save(rows)
        VipPreparationReservation(true, record)
    }

    override fun finish(key: String, sessionFence: String, state: VipPreparationState) = locked {
        require(state in TERMINAL_STATES)
        val rows = load()
        val previous = checkNotNull(rows[key])
        check(previous.sessionFence == sessionFence && previous.state == VipPreparationState.Preparing)
        rows[key] = VipPreparationRecord(sessionFence, state)
        save(rows)
    }

    override fun abandonUnattempted(key: String, sessionFence: String) = locked {
        val rows = load()
        val previous = rows[key] ?: return@locked
        check(previous.sessionFence == sessionFence && previous.state == VipPreparationState.Preparing)
        rows.remove(key)
        save(rows)
    }

    private fun <T> locked(block: () -> T): T = synchronized(locks.getOrPut(file.path) { Any() }) {
        val parent = checkNotNull(file.parentFile)
        check(parent.isDirectory || parent.mkdirs())
        RandomAccessFile(lockFile, "rw").use { lock ->
            lock.channel.lock().use { block() }
        }
    }

    private fun load(): LinkedHashMap<String, VipPreparationRecord> {
        if (!file.exists()) return linkedMapOf()
        check(file.isFile && file.length() in 1..MAX_BYTES)
        return DataInputStream(file.inputStream().buffered()).use { input ->
            check(input.readUTF() == MAGIC)
            val count = input.readInt()
            check(count in 0..MAX_ROWS)
            val rows = linkedMapOf<String, VipPreparationRecord>()
            repeat(count) {
                val key = input.readUTF()
                val fence = input.readUTF()
                val state = VipPreparationState.valueOf(input.readUTF())
                check(key.matches(DIGEST) && fence.matches(DIGEST))
                check(state == VipPreparationState.Preparing || state in TERMINAL_STATES)
                check(rows.put(key, VipPreparationRecord(fence, state)) == null)
            }
            check(input.read() == -1)
            rows
        }
    }

    private fun save(rows: Map<String, VipPreparationRecord>) {
        val temporary = File(file.path + ".tmp")
        FileOutputStream(temporary).use { stream ->
            val output = DataOutputStream(stream.buffered())
            output.writeUTF(MAGIC)
            output.writeInt(rows.size)
            rows.forEach { (key, record) ->
                output.writeUTF(key)
                output.writeUTF(record.sessionFence)
                output.writeUTF(record.state.name)
            }
            output.flush()
            stream.fd.sync()
        }
        // Unsupported atomic replacement is an error: no reservation => no dispatch.
        Files.move(temporary.toPath(), file.toPath(), StandardCopyOption.ATOMIC_MOVE,
            StandardCopyOption.REPLACE_EXISTING)
    }

    companion object {
        private const val MAGIC = "R29VIP1"
        private const val MAX_ROWS = 4096
        private const val MAX_BYTES = 1_048_576L
        private val DIGEST = Regex("[0-9a-f]{64}")
        private val TERMINAL_STATES = setOf(VipPreparationState.SuccessReported,
            VipPreparationState.Rejected, VipPreparationState.Unknown)
        private val locks = ConcurrentHashMap<String, Any>()
    }
}
