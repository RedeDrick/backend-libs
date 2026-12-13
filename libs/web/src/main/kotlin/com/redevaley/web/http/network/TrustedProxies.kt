package com.redevaley.web.http.network

import java.net.InetAddress

/**
 * Peers allowed to tell a service who the client is (X-Forwarded-For/Host/Proto).
 *
 * Each entry of the service's trusted proxy list (for example `GATEWAY_TRUSTED_PROXY_HOSTS`
 * or `TRUSTED_PROXY_HOSTS`) is an IP (`172.18.0.5`), a CIDR block
 * (`173.245.48.0/20`) or a DNS name (`traefik`). Names are resolved by [refresh], which the
 * owning service calls periodically, so a recreated proxy container keeps being trusted
 * without trusting the whole Docker network. A failed lookup keeps that name's previous
 * addresses; addresses are never trusted by reverse DNS.
 */
class TrustedProxies(
    entries: Collection<String>,
    /** Name of the setting the entries came from, used in the startup error. */
    private val source: String = "trusted proxy list",
    private val lookup: (String) -> List<InetAddress> = { InetAddress.getAllByName(it).toList() },
) {
    private val staticNetworks: List<IpNetwork>
    private val hostnames: List<String>

    @Volatile
    private var resolvedByName: Map<String, List<IpNetwork>> = emptyMap()

    init {
        val networks = ArrayList<IpNetwork>()
        val names = ArrayList<String>()
        entries.map(String::trim).filter(String::isNotEmpty).forEach { entry ->
            val network = IpNetwork.parseOrNull(entry)
            when {
                network != null -> networks += network
                HOSTNAME.matches(entry) -> names += entry.lowercase()
                else -> throw IllegalArgumentException("$source has an invalid entry: '$entry'")
            }
        }
        staticNetworks = networks
        hostnames = names.distinct()
    }

    val isEmpty: Boolean get() = staticNetworks.isEmpty() && hostnames.isEmpty()

    /** True when some entries are DNS names, so [refresh] must be scheduled by the owner. */
    val needsRefresh: Boolean get() = hostnames.isNotEmpty()

    /** Names whose last lookup produced no address (never resolved, or resolved to nothing). */
    val unresolvedNames: List<String> get() = hostnames.filter { resolvedByName[it].isNullOrEmpty() }

    fun refresh() {
        if (hostnames.isEmpty()) return
        val previous = resolvedByName
        resolvedByName = hostnames.associateWith { name ->
            runCatching { lookup(name).map(IpNetwork::of) }.getOrNull() ?: previous[name].orEmpty()
        }
    }

    fun isTrusted(address: InetAddress): Boolean =
        staticNetworks.any { it.contains(address) } || resolvedByName.values.any { networks -> networks.any { it.contains(address) } }

    private companion object {
        val HOSTNAME = Regex("^(?=.{1,253}$)[A-Za-z0-9](?:[A-Za-z0-9_-]{0,62}[A-Za-z0-9])?(?:\\.[A-Za-z0-9](?:[A-Za-z0-9_-]{0,62}[A-Za-z0-9])?)*$")
    }
}
