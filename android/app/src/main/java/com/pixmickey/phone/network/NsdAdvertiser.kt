package com.pixmickey.phone.network

import android.content.Context
import android.net.nsd.NsdManager
import android.net.nsd.NsdServiceInfo
import android.os.Build
import java.net.Inet4Address
import java.net.NetworkInterface

class NsdAdvertiser(
    private val context: Context,
    private val onStatus: (String) -> Unit
) {
    private val nsdManager = context.getSystemService(Context.NSD_SERVICE) as NsdManager
    private var listener: NsdManager.RegistrationListener? = null

    fun start(port: Int = 8765) {
        stop()
        val serviceName = "PixMickey-${Build.MODEL.replace(" ", "-")}"
        val info = NsdServiceInfo().apply {
            this.serviceName = serviceName
            this.serviceType = "_pixmickey._tcp."
            this.port = port
        }

        val regListener = object : NsdManager.RegistrationListener {
            override fun onServiceRegistered(serviceInfo: NsdServiceInfo) {
                onStatus("Advertising ${serviceInfo.serviceName} (_pixmickey._tcp:$port)")
            }

            override fun onRegistrationFailed(serviceInfo: NsdServiceInfo, errorCode: Int) {
                onStatus("NSD registration failed ($errorCode)")
            }

            override fun onServiceUnregistered(serviceInfo: NsdServiceInfo) {
                onStatus("NSD unregistered")
            }

            override fun onUnregistrationFailed(serviceInfo: NsdServiceInfo, errorCode: Int) {
                onStatus("NSD unregister failed ($errorCode)")
            }
        }
        listener = regListener
        try {
            nsdManager.registerService(info, NsdManager.PROTOCOL_DNS_SD, regListener)
        } catch (t: Throwable) {
            onStatus("NSD error: ${t.message}")
        }
    }

    fun stop() {
        listener?.let {
            try {
                nsdManager.unregisterService(it)
            } catch (_: Throwable) {
            }
        }
        listener = null
    }

    companion object {
        fun localIpv4Address(): String {
            return try {
                val interfaces = NetworkInterface.getNetworkInterfaces() ?: return "Unavailable"
                for (iface in interfaces) {
                    if (!iface.isUp || iface.isLoopback) continue
                    for (addr in iface.inetAddresses) {
                        if (addr is Inet4Address && !addr.isLoopbackAddress) {
                            return addr.hostAddress ?: continue
                        }
                    }
                }
                "Unavailable"
            } catch (_: Throwable) {
                "Unavailable"
            }
        }
    }
}
