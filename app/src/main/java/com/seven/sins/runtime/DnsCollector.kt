package com.seven.sins.runtime

import android.content.Context
import android.net.ConnectivityManager
import android.net.LinkProperties
import android.net.Network
import android.util.Log
import java.io.File
import java.net.Inet4Address
import java.net.Inet6Address

object DnsCollector {
    private const val TAG = "DnsCollector"
    @Volatile
    private var registered = false

    fun collectDnsServers(context: Context): List<String> {
        val ipv4 = mutableListOf<String>()
        val ipv6 = mutableListOf<String>()
        try {
            val cm = context.getSystemService(Context.CONNECTIVITY_SERVICE) as? ConnectivityManager
            if (cm != null) {
                cm.activeNetwork?.let { addFromLink(ipv4, ipv6, cm.getLinkProperties(it)) }
                @Suppress("DEPRECATION")
                cm.allNetworks.forEach { addFromLink(ipv4, ipv6, cm.getLinkProperties(it)) }
            }
        } catch (t: Throwable) {
            Log.w(TAG, "DNS query failed, using fallback", t)
        }
        val out = ArrayList<String>(ipv4.size + ipv6.size + 3)
        out.addAll(ipv4)
        out.addAll(ipv6)
        if (!out.contains("1.1.1.1")) out.add("1.1.1.1")
        if (!out.contains("8.8.8.8")) out.add("8.8.8.8")
        return out
    }

    private fun addFromLink(ipv4: MutableList<String>, ipv6: MutableList<String>, link: LinkProperties?) {
        if (link == null) return
        for (addr in link.dnsServers) {
            val ip = addr.hostAddress ?: continue
            if (ip.isEmpty() || ip.contains('%')) continue
            if (addr is Inet4Address) {
                if (!ipv4.contains(ip)) ipv4.add(ip)
            } else if (addr is Inet6Address) {
                if (!ipv6.contains(ip)) ipv6.add(ip)
            }
        }
    }

    fun writeNetworkConfigs(context: Context, paths: RuntimePaths) {
        val servers = collectDnsServers(context)
        val resolvContent = buildString {
            append("options timeout:2 attempts:2 rotate\n")
            for (ip in servers) {
                append("nameserver ").append(ip).append('\n')
            }
        }
        val hostsContent = "127.0.0.1 localhost\n::1 localhost\n"
        val nssContent = "hosts: files dns\n"

        for (etcDir in listOf(paths.glibcEtcDir, paths.fallbackEtcDir, File(paths.usrDir, "etc"))) {
            if (!etcDir.exists()) etcDir.mkdirs()
            atomicWrite(File(etcDir, "resolv.conf"), resolvContent)
            atomicWrite(File(etcDir, "hosts"), hostsContent)
            atomicWrite(File(etcDir, "nsswitch.conf"), nssContent)
        }
        Log.i(TAG, "Updated resolv.conf with DNS servers: ${servers.joinToString()}")
    }

    fun registerNetworkWatcher(context: Context, paths: RuntimePaths) {
        if (registered) return
        registered = true
        val appCtx = context.applicationContext
        try {
            val cm = appCtx.getSystemService(Context.CONNECTIVITY_SERVICE) as? ConnectivityManager ?: return
            cm.registerDefaultNetworkCallback(object : ConnectivityManager.NetworkCallback() {
                override fun onAvailable(network: Network) {
                    writeNetworkConfigs(appCtx, paths)
                }

                override fun onLinkPropertiesChanged(network: Network, linkProperties: LinkProperties) {
                    writeNetworkConfigs(appCtx, paths)
                }
            })
        } catch (t: Throwable) {
            Log.w(TAG, "Failed to register NetworkCallback", t)
        }
    }

    fun atomicWrite(target: File, content: String) {
        try {
            target.parentFile?.mkdirs()
            val tmp = File(target.parentFile, ".${target.name}.tmp.${System.nanoTime()}")
            tmp.writeText(content)
            if (!tmp.renameTo(target)) {
                target.writeText(content)
                tmp.delete()
            }
        } catch (t: Throwable) {
            Log.w(TAG, "atomicWrite failed for ${target.absolutePath}", t)
        }
    }
}
