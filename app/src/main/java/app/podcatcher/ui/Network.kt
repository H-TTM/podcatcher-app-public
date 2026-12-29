package app.podcatcher.ui

import android.content.Context
import android.net.ConnectivityManager
import android.net.Network
import android.net.NetworkCapabilities
import androidx.compose.runtime.Composable
import androidx.compose.runtime.State
import androidx.compose.runtime.produceState
import androidx.compose.ui.platform.LocalContext

/** The phone's connection as "Only on Wi-Fi" sees it: metered means mobile data, or Wi-Fi marked as metered. */
enum class NetworkKind { NONE, METERED, UNMETERED }

private fun kindOf(caps: NetworkCapabilities?) = when {
    caps == null || !caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET) -> NetworkKind.NONE
    caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_NOT_METERED) -> NetworkKind.UNMETERED
    else -> NetworkKind.METERED
}

/** The current connection, kept up to date while on screen. */
@Composable
fun rememberNetworkKind(): State<NetworkKind> {
    val context = LocalContext.current
    val cm = context.getSystemService(Context.CONNECTIVITY_SERVICE) as ConnectivityManager
    return produceState(kindOf(cm.getNetworkCapabilities(cm.activeNetwork)), cm) {
        val callback = object : ConnectivityManager.NetworkCallback() {
            override fun onCapabilitiesChanged(network: Network, caps: NetworkCapabilities) { value = kindOf(caps) }
            override fun onLost(network: Network) { value = NetworkKind.NONE }
        }
        val registered = runCatching { cm.registerDefaultNetworkCallback(callback) }.isSuccess
        awaitDispose { if (registered) cm.unregisterNetworkCallback(callback) }
    }
}
