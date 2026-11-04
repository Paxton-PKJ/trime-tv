// SPDX-License-Identifier: GPL-3.0-or-later
package com.osfans.trime.ui.tv.system

import android.content.Context
import android.content.SharedPreferences
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.DataInputStream
import java.io.DataOutputStream

data class ImeRecoveryBaseline(val beforeSwitch: ImeTarget?, val snapshot: ImeSnapshot)

interface TvImeRecoveryStore {
    fun read(): ImeRecoveryBaseline?
    fun captureIfAbsent(snapshot: ImeSnapshot): ImeRecoveryBaseline
}

/** A synchronous durable write: failure must never look like a successfully captured baseline. */
interface RecoveryValues {
    fun read(key: String): String?
    fun write(key: String, value: String)
}

private class PreferenceRecoveryValues(private val preferences: SharedPreferences) : RecoveryValues {
    override fun read(key: String): String? = preferences.getString(key, null)
    override fun write(key: String, value: String) {
        check(preferences.edit().putString(key, value).commit()) { "Unable to persist IME recovery facts" }
    }
}

interface TvImeCapabilityStore {
    fun readCapabilities(): List<ImeCapabilityRecord>
    fun recordCapability(record: ImeCapabilityRecord)
}

/** Separate from TV preferences and their reset action. Unknown is a stored, immutable baseline too. */
class PersistentTvImeRecoveryStore(private val values: RecoveryValues) : TvImeRecoveryStore, TvImeCapabilityStore {
    constructor(context: Context) : this(
        PreferenceRecoveryValues(context.applicationContext.getSharedPreferences("tv_ime_recovery", Context.MODE_PRIVATE)),
    )

    override fun read(): ImeRecoveryBaseline? = synchronized(lock) {
        values.read(BASELINE)?.let { encoded -> decode(encoded) {
            val before = if (readBoolean()) readTarget() else null
            ImeRecoveryBaseline(before, readSnapshot())
        } }
    }

    override fun captureIfAbsent(snapshot: ImeSnapshot): ImeRecoveryBaseline = synchronized(lock) {
        read()?.let { return it }
        val before = snapshot.defaultId?.takeIf {
            it.isNotBlank() && snapshot.selfId.isNotBlank() && it != snapshot.selfId &&
                snapshot.installed.any { target -> target.id == snapshot.selfId }
        }?.let { id -> snapshot.installed.firstOrNull { it.id == id } }
        val baseline = ImeRecoveryBaseline(before, snapshot.copy(installed = snapshot.installed.toList(), diagnostics = snapshot.diagnostics.toList()))
        values.write(BASELINE, encode {
            writeBoolean(before != null)
            before?.let { writeTarget(it) }
            writeSnapshot(baseline.snapshot)
        })
        baseline
    }

    override fun readCapabilities(): List<ImeCapabilityRecord> = synchronized(lock) {
        values.read(CAPABILITIES)?.let { encoded -> decode(encoded) {
            List(readCount()) {
                ImeCapabilityRecord(
                    readDevice(), ImeCapability.valueOf(readUTF()), CapabilityStatus.valueOf(readUTF()),
                    CapabilitySource.valueOf(readUTF()), readLong(), readUTF(),
                )
            }
        } }.orEmpty()
    }

    override fun recordCapability(record: ImeCapabilityRecord) = synchronized(lock) {
        val records = readCapabilities().filterNot { it.device == record.device && it.capability == record.capability } + record
        values.write(CAPABILITIES, encode {
            writeInt(records.size)
            records.forEach {
                writeDevice(it.device)
                writeUTF(it.capability.name)
                writeUTF(it.status.name)
                writeUTF(it.source.name)
                writeLong(it.observedAtMillis)
                writeUTF(it.evidence)
            }
        })
    }

    companion object {
        private val lock = Any()
        private const val BASELINE = "baseline.v1"
        private const val CAPABILITIES = "capabilities.v1"
    }
}

// Versioned, lossless codec uses only Java APIs available on API 21 and in local JVM tests.
private fun encode(writer: DataOutputStream.() -> Unit): String {
    val bytes = ByteArrayOutputStream()
    DataOutputStream(bytes).use { it.writeInt(1); writer(it) }
    return bytes.toByteArray().joinToString("") { (it.toInt() and 255).toString(16).padStart(2, '0') }
}

private fun <T> decode(value: String, reader: DataInputStream.() -> T): T = try {
    require(value.length % 2 == 0 && value.length <= 2_000_000)
    val bytes = ByteArray(value.length / 2) { value.substring(it * 2, it * 2 + 2).toInt(16).toByte() }
    DataInputStream(ByteArrayInputStream(bytes)).use {
        check(it.readInt() == 1)
        val result = reader(it)
        check(it.available() == 0)
        result
    }
} catch (e: Exception) {
    throw IllegalStateException("IME recovery record is unreadable; it has been preserved", e)
}

private fun DataInputStream.readCount(): Int = readInt().also { require(it in 0..10_000) }
private fun DataOutputStream.writeTarget(target: ImeTarget) {
    writeUTF(target.id); writeUTF(target.label); writeUTF(target.packageName)
    writeBoolean(target.system); writeBoolean(target.enabled)
}
private fun DataInputStream.readTarget() = ImeTarget(readUTF(), readUTF(), readUTF(), readBoolean(), readBoolean())
private fun DataOutputStream.writeDevice(device: DeviceIdentity) {
    writeInt(device.api); writeUTF(device.brand); writeUTF(device.model)
}
private fun DataInputStream.readDevice() = DeviceIdentity(readInt(), readUTF(), readUTF())
private fun DataOutputStream.writeSnapshot(snapshot: ImeSnapshot) {
    writeUTF(snapshot.selfId)
    writeBoolean(snapshot.defaultId != null)
    snapshot.defaultId?.let { writeUTF(it) }
    writeInt(snapshot.installed.size)
    snapshot.installed.forEach { writeTarget(it) }
    writeDevice(snapshot.device)
    writeLong(snapshot.capturedAtMillis)
    writeInt(snapshot.diagnostics.size)
    snapshot.diagnostics.forEach { writeUTF(it) }
}
private fun DataInputStream.readSnapshot(): ImeSnapshot {
    val self = readUTF()
    val default = if (readBoolean()) readUTF() else null
    val targets = List(readCount()) { readTarget() }
    val device = readDevice()
    val captured = readLong()
    return ImeSnapshot(self, default, targets, device, captured, List(readCount()) { readUTF() })
}
