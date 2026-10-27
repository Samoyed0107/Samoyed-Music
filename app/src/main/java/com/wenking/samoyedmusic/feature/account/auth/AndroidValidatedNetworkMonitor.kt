package com.wenking.samoyedmusic.feature.account.auth

import android.content.Context
import android.net.ConnectivityManager
import android.net.Network
import android.net.NetworkCapabilities
import com.wenking.samoyedmusic.core.remote.KugouBackend
import java.util.concurrent.atomic.AtomicBoolean

interface ValidatedNetworkMonitor {
    fun start(onValidatedRegain: () -> Unit)
    fun stop()
}

class AndroidValidatedNetworkMonitor(
    context: Context,
) : ValidatedNetworkMonitor {
    private val connectivityManager = context.getSystemService(ConnectivityManager::class.java)
    private val lock = Any()
    private val validatedNetworks = linkedSetOf<Network>()
    private var callback: ConnectivityManager.NetworkCallback? = null

    override fun start(onValidatedRegain: () -> Unit) {
        val networkCallback = synchronized(lock) {
            if (callback != null) return
            connectivityManager.activeNetwork?.let { active ->
                if (isValidated(connectivityManager.getNetworkCapabilities(active))) {
                    validatedNetworks += active
                }
            }
            object : ConnectivityManager.NetworkCallback() {
                override fun onAvailable(network: Network) {
                    updateNetwork(network, connectivityManager.getNetworkCapabilities(network), onValidatedRegain)
                }

                override fun onCapabilitiesChanged(network: Network, capabilities: NetworkCapabilities) {
                    updateNetwork(network, capabilities, onValidatedRegain)
                }

                override fun onLost(network: Network) {
                    synchronized(lock) { validatedNetworks.remove(network) }
                }
            }.also { callback = it }
        }
        connectivityManager.registerDefaultNetworkCallback(networkCallback)
    }

    override fun stop() {
        val registered = synchronized(lock) {
            callback?.also {
                callback = null
                validatedNetworks.clear()
            }
        } ?: return
        connectivityManager.unregisterNetworkCallback(registered)
    }

    private fun updateNetwork(
        network: Network,
        capabilities: NetworkCapabilities?,
        onValidatedRegain: () -> Unit,
    ) {
        val regained = synchronized(lock) {
            val hadValidatedNetwork = validatedNetworks.isNotEmpty()
            if (isValidated(capabilities)) {
                validatedNetworks += network
            } else {
                validatedNetworks -= network
            }
            !hadValidatedNetwork && validatedNetworks.isNotEmpty()
        }
        if (regained) onValidatedRegain()
    }

    internal companion object {
        fun isValidated(capabilities: NetworkCapabilities?): Boolean =
            capabilities?.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET) == true &&
                capabilities.hasCapability(NetworkCapabilities.NET_CAPABILITY_VALIDATED)
    }
}

/**
 * ViewModel-owned trigger router. It contains no credential or session state; each namespace
 * runtime remains the single-flight/backoff and authenticated-context authority.
 */
internal class AuthRecoveryTriggerOwner(
    private val networkMonitor: ValidatedNetworkMonitor,
    private val standardRuntime: ProductionAuthRuntime,
    private val liteRuntime: ProductionAuthRuntime,
) {
    private val started = AtomicBoolean(false)

    fun start() {
        if (!started.compareAndSet(false, true)) return
        networkMonitor.start {
            standardRuntime.requestRevalidation(AuthRevalidationTrigger.NetworkRegained)
            liteRuntime.requestRevalidation(AuthRevalidationTrigger.NetworkRegained)
        }
    }

    fun onAppForeground() {
        standardRuntime.requestRevalidation(AuthRevalidationTrigger.AppForeground)
        liteRuntime.requestRevalidation(AuthRevalidationTrigger.AppForeground)
    }

    fun retry(backend: KugouBackend) {
        when (backend) {
            KugouBackend.STANDARD -> standardRuntime
            KugouBackend.LITE -> liteRuntime
        }.requestRevalidation(AuthRevalidationTrigger.ExplicitMyRetry)
    }

    fun stop() {
        if (!started.compareAndSet(true, false)) return
        networkMonitor.stop()
    }
}
