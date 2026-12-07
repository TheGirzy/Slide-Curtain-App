package nl.slide.local


import android.net.nsd.NsdManager
import android.net.nsd.NsdServiceInfo
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.*
import androidx.compose.ui.platform.LocalContext
import android.os.Handler
import android.os.Looper
import java.net.Inet4Address

@Composable
fun Discovery(pick: (String) -> Unit) {
    val context = LocalContext.current
    val candidates = remember { mutableStateMapOf<String,String>() }
    DisposableEffect(context) {
        val nsd = context.getSystemService(NsdManager::class.java) ?: return@DisposableEffect onDispose {}
        val main = Handler(Looper.getMainLooper())
        var active = true
        val queue = ArrayDeque<NsdServiceInfo>()
        var resolving = false
        fun resolveNext() {
            if (!active || resolving || queue.isEmpty()) return
            resolving = true
            val service = queue.removeFirst()
            val listener = object : NsdManager.ResolveListener {
                override fun onResolveFailed(info: NsdServiceInfo, error: Int) {
                    main.post { resolving = false; resolveNext() }
                }
                override fun onServiceResolved(info: NsdServiceInfo) {
                    main.post {
                        if (active && info.host is Inet4Address)
                            info.host?.hostAddress?.let { candidates[it] = info.serviceName }
                        resolving = false
                        resolveNext()
                    }
                }
            }
            try { nsd.resolveService(service, listener) }
            catch (_: IllegalArgumentException) { resolving = false; resolveNext() }
        }
        val listeners = listOf("_http._tcp.","_hap._tcp.").map { type ->
            val listener = object : NsdManager.DiscoveryListener {
                override fun onServiceFound(info: NsdServiceInfo) {
                    if (info.serviceName.contains("slide",true)) main.post {
                        queue.addLast(info); resolveNext()
                    }
                }
                override fun onServiceLost(info: NsdServiceInfo) { main.post {
                    candidates.entries.removeAll { it.value == info.serviceName }
                } }
                override fun onDiscoveryStarted(type: String) {}
                override fun onDiscoveryStopped(type: String) {}
                override fun onStartDiscoveryFailed(type: String, error: Int) {}
                override fun onStopDiscoveryFailed(type: String, error: Int) {}
            }
            nsd.discoverServices(type,NsdManager.PROTOCOL_DNS_SD,listener)
            listener
        }
        onDispose {
            active = false
            listeners.forEach { runCatching { nsd.stopServiceDiscovery(it) } }
        }
    }
    candidates.forEach { (ip,label) ->
        TextButton(onClick = { pick(ip) }) { Text("$label · $ip") }
    }
}

