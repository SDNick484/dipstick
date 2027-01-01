package io.github.sdnick484.dipstick.android

import android.Manifest
import android.bluetooth.BluetoothDevice
import android.bluetooth.BluetoothManager
import android.content.Context
import android.content.pm.PackageManager
import io.github.sdnick484.dipstick.core.transport.Transport

/** The phone's own Bluetooth. Addresses and device objects stay in here. */
class AndroidBluetoothGateway(private val context: Context) : BluetoothGateway {
    private val adapter = context.getSystemService(BluetoothManager::class.java)?.adapter

    @Volatile
    private var listed = emptyList<BluetoothDevice>()

    override fun status(): String? = when {
        !isAllowed(context) -> "Allow Nearby devices for Dipstick in Settings"
        adapter?.isEnabled != true -> "Bluetooth is off"
        else -> null
    }

    override fun paired(): List<PairedDevice> = try {
        listed = adapter?.bondedDevices.orEmpty().toList()
        listed.mapIndexed { index, device -> PairedDevice(index, device.name ?: "Unnamed device") }
    } catch (_: SecurityException) {
        emptyList()
    }

    override fun transportFor(deviceId: Int): Transport = BluetoothSppTransport(listed[deviceId])

    companion object {
        const val PERMISSION = Manifest.permission.BLUETOOTH_CONNECT

        fun isAllowed(context: Context): Boolean =
            context.checkSelfPermission(PERMISSION) == PackageManager.PERMISSION_GRANTED
    }
}
