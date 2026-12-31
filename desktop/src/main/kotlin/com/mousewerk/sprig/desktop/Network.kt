package com.mousewerk.sprig.desktop

import com.mousewerk.sprig.sync.DeviceSync
import java.net.DatagramSocket
import java.net.Inet4Address
import java.net.InetAddress
import java.net.NetworkInterface

/** This computer's addresses in the home network, for the sync code. */
object Network {
  data class Address(val ip: String, val label: String)

  /** Adapters that only exist inside this computer, or lead somewhere else than the phone's Wi-Fi. */
  private val virtual = Regex("virtual|hyper-v|vethernet|wsl|docker|vmware|vmnet|vbox|virtualbox|bridge|vpn|\\btap\\b|\\btun\\b|utun|wireguard|tailscale|zerotier|loopback|bluetooth|awdl|llw", RegexOption.IGNORE_CASE)
  fun isVirtual(name: String, label: String) = virtual.containsMatchIn(name) || virtual.containsMatchIn(label)

  /** The likely one first: a real adapter before a virtual one, then the one the internet is reached by. */
  fun addresses(): List<Address> {
    val main = mainAddress()
    class Found(val a: Address, val virtual: Boolean)
    val all = runCatching {
      NetworkInterface.getNetworkInterfaces().asSequence().filter { runCatching { it.isUp && !it.isLoopback }.getOrDefault(false) }.flatMap { n ->
        n.inetAddresses.asSequence().filterIsInstance<Inet4Address>().map { it.hostAddress }
          .filter { DeviceSync.Invitation.isLocal(it) && !it.startsWith("127.") && !it.startsWith("169.254.") }
          .map { Found(Address(it, n.displayName ?: n.name), isVirtual(n.name, n.displayName.orEmpty())) }
      }.toList()
    }.getOrDefault(emptyList())
    return all.sortedWith(compareBy({ it.virtual }, { it.a.ip != main })).map { it.a }.distinctBy { it.ip }
  }

  /** The address the system would use to go online. Nothing is sent: a UDP socket only looks up the way. */
  private fun mainAddress(): String? = runCatching {
    DatagramSocket().use { it.connect(InetAddress.getByAddress(byteArrayOf(192.toByte(), 0, 2, 1)), 9); it.localAddress.hostAddress }
  }.getOrNull()

  /** The name the other device shows for this one. */
  fun deviceName(): String {
    if (isMac) runCatching {
      val p = ProcessBuilder("scutil", "--get", "ComputerName").start()
      p.inputStream.bufferedReader().use { it.readText() }.trim().takeIf { it.isNotEmpty() }?.let { return it }
    }
    return System.getenv("COMPUTERNAME")?.takeIf { it.isNotBlank() } ?: runCatching { InetAddress.getLocalHost().hostName.substringBefore('.') }.getOrNull()?.takeIf { it.isNotBlank() } ?: (if (isMac) "Mac" else "PC")
  }
}
