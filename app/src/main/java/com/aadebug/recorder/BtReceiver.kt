package com.aadebug.recorder

import android.bluetooth.BluetoothDevice
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/** Starts a recording when the phone's Bluetooth link to the chosen truck device comes up. */
class BtReceiver : BroadcastReceiver() {
    override fun onReceive(ctx: Context, intent: Intent) {
        if (intent.action != BluetoothDevice.ACTION_ACL_CONNECTED) return
        val dev = intent.getParcelableExtra(BluetoothDevice.EXTRA_DEVICE, BluetoothDevice::class.java) ?: return
        val prefs = Prefs(ctx)
        if (!dev.address.equals(prefs.truckBtAddress, ignoreCase = true)) return

        val stamp = SimpleDateFormat("MMM d h:mm:ss a", Locale.US).format(Date())
        try {
            RecorderService.start(ctx, "bt_acl")
            prefs.lastAutoStart = "$stamp: started"
        } catch (e: Exception) {
            val why = e.javaClass.simpleName
            prefs.lastAutoStart = "$stamp: BLOCKED ($why)"
            Notifs.postAutoStartFailed(ctx, why)
        }
    }
}
