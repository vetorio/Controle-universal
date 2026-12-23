package br.controle.ir

import android.annotation.SuppressLint
import android.bluetooth.BluetoothDevice
import android.bluetooth.BluetoothManager
import android.bluetooth.le.ScanCallback
import android.bluetooth.le.ScanResult
import android.content.*
import android.net.ConnectivityManager
import android.os.Handler
import android.os.Looper
import java.net.*
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit

@SuppressLint("MissingPermission")
class Scanner(private val ctx: Context, private val found: (String, String) -> Unit) {
    private val ui = Handler(Looper.getMainLooper())
    private fun post(k: String, v: String) { ui.post { found(k, v) } }
    private val adapter = ctx.getSystemService(BluetoothManager::class.java).adapter

    private val ble = object : ScanCallback() {
        override fun onScanResult(t: Int, r: ScanResult) {
            val n = r.scanRecord?.deviceName ?: r.device.name ?: "sem nome"
            post(r.device.address, "BLE  $n\n${r.device.address}  sinal ${r.rssi} dBm")
        }
    }
    private val classic = object : BroadcastReceiver() {
        override fun onReceive(c: Context, i: Intent) {
            val d = i.getParcelableExtra<BluetoothDevice>(BluetoothDevice.EXTRA_DEVICE) ?: return
            post(d.address, "Bluetooth  ${d.name ?: "sem nome"}\n${d.address}")
        }
    }

    fun start() {
        stop()
        if (adapter?.isEnabled == true) {
            ctx.registerReceiver(classic, IntentFilter(BluetoothDevice.ACTION_FOUND), Context.RECEIVER_EXPORTED)
            registered = true
            adapter.startDiscovery()
            adapter.bluetoothLeScanner?.startScan(ble)
            ui.postDelayed({ stop() }, 15000)
        } else post("bt", "Bluetooth desligado: ligue e busque de novo")
        Thread { lan() }.start()
        Thread { ssdp() }.start()
    }
    private var registered = false
    fun stop() {
        ui.removeCallbacksAndMessages(null)
        if (adapter?.isEnabled == true) { adapter.cancelDiscovery(); adapter.bluetoothLeScanner?.stopScan(ble) }
        if (registered) { ctx.unregisterReceiver(classic); registered = false }
    }

    private fun lan() {
        val cm = ctx.getSystemService(ConnectivityManager::class.java)
        val me = cm.getLinkProperties(cm.activeNetwork)?.linkAddresses
            ?.map { it.address }?.firstOrNull { it is Inet4Address && it.isSiteLocalAddress }
        if (me == null) { post("wifi", "Conecte-se a uma rede Wi-Fi"); return }
        val base = me.hostAddress!!.substringBeforeLast('.')
        val pool = Executors.newFixedThreadPool(48)
        for (n in 1..254) pool.execute {
            val ip = "$base.$n"
            val open = mutableListOf<Int>()
            var alive = runCatching { InetAddress.getByName(ip).isReachable(600) }.getOrDefault(false)
            for (port in listOf(80, 443, 554, 8008, 8009, 8060, 9100, 62078)) {
                try {
                    Socket().use { it.connect(InetSocketAddress(ip, port), 250) }
                    open += port; alive = true
                } catch (e: ConnectException) {
                    if (e.message?.contains("ECONNREFUSED") == true) alive = true
                } catch (_: Exception) {}
            }
            if (alive) post(ip, "Wi-Fi  $ip" + (if (ip == me.hostAddress) " (este celular)" else "") +
                if (open.isEmpty()) "" else "\nportas abertas: ${open.joinToString()}")
        }
        pool.shutdown(); pool.awaitTermination(2, TimeUnit.MINUTES)
        post("fim", "Varredura Wi-Fi concluída")
    }
    private fun ssdp() {
        runCatching {
            DatagramSocket().use { s ->
                s.soTimeout = 3000
                val q = "M-SEARCH * HTTP/1.1\r\nHOST: 239.255.255.250:1900\r\nMAN: \"ssdp:discover\"\r\nMX: 2\r\nST: ssdp:all\r\n\r\n".toByteArray()
                s.send(DatagramPacket(q, q.size, InetAddress.getByName("239.255.255.250"), 1900))
                while (true) {
                    val p = DatagramPacket(ByteArray(1500), 1500)
                    s.receive(p)
                    val server = String(p.data, 0, p.length).lines()
                        .firstOrNull { it.startsWith("SERVER:", true) }?.substringAfter(':')?.trim() ?: continue
                    val ip = p.address.hostAddress!!
                    post("upnp$ip", "Aparelho de mídia/rede  $ip\n$server")
                }
            }
        }
    }
}
