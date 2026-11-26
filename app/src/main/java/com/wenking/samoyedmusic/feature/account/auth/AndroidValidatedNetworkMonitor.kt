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
    private val includeValidatedHandoffs: Boolean = false,
) : ValidatedNetworkMonitor {
    private val observation = sharedObservation(context.applicationContext)

    override fun start(onValidatedRegain: () -> Unit) = observation.start(this, onValidatedRegain)

    override fun stop() = observation.stop(this)

    internal fun hasValidatedNetwork(): Boolean = observation.hasValidatedNetwork()

    private class DefaultNetworkObservation(
        private val connectivityManager: ConnectivityManager,
    ) {
        private val lock = Any()
        private val subscribers = linkedMapOf<AndroidValidatedNetworkMonitor, () -> Unit>()
        private var defaultNetwork: Network? = null
        private var validatedNetwork: Network? = null
        private var callback: ConnectivityManager.NetworkCallback? = null

        fun hasValidatedNetwork(): Boolean = synchronized(lock) {
            validatedNetwork != null && validatedNetwork == defaultNetwork
        }

        fun start(owner: AndroidValidatedNetworkMonitor, onValidatedRegain: () -> Unit) {
            synchronized(lock) {
                if (subscribers.putIfAbsent(owner, onValidatedRegain) != null || callback != null) return
                defaultNetwork = connectivityManager.activeNetwork
                validatedNetwork = defaultNetwork?.takeIf {
                    isValidated(connectivityManager.getNetworkCapabilities(it))
                }
                val registered = object : ConnectivityManager.NetworkCallback() {
                    override fun onAvailable(network: Network) {
                        synchronized(lock) {
                            if (callback === this) defaultNetwork = network
                        }
                    }

                    override fun onCapabilitiesChanged(network: Network, capabilities: NetworkCapabilities) {
                        val listeners = synchronized(lock) {
                            if (callback !== this || network != defaultNetwork) return
                            val previous = validatedNetwork
                            validatedNetwork = network.takeIf { isValidated(capabilities) }
                            if (validatedNetwork == null || validatedNetwork == previous) return
                            subscribers.filterKeys { previous == null || it.includeValidatedHandoffs }.values.toList()
                        }
                        listeners.forEach { it() }
                    }

                    override fun onLost(network: Network) {
                        synchronized(lock) {
                            if (callback !== this || network != defaultNetwork) return
                            defaultNetwork = null
                            validatedNetwork = null
                        }
                    }
                }
                callback = registered
                connectivityManager.registerDefaultNetworkCallback(registered)
            }
        }

        fun stop(owner: AndroidValidatedNetworkMonitor) {
            synchronized(lock) {
                subscribers.remove(owner)
                if (subscribers.isNotEmpty()) return
                val registered = callback ?: return
                callback = null
                defaultNetwork = null
                validatedNetwork = null
                connectivityManager.unregisterNetworkCallback(registered)
            }
        }
    }

    internal companion object {
        private var shared: DefaultNetworkObservation? = null

        @Synchronized
        private fun sharedObservation(context: Context): DefaultNetworkObservation =
            shared ?: DefaultNetworkObservation(context.getSystemService(ConnectivityManager::class.java))
                .also { shared = it }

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
