package com.redevaley.contract.openapi

import io.ktor.server.application.Application
import io.ktor.server.application.pluginOrNull
import io.ktor.server.routing.HttpMethodRouteSelector
import io.ktor.server.routing.PathSegmentConstantRouteSelector
import io.ktor.server.routing.PathSegmentOptionalParameterRouteSelector
import io.ktor.server.routing.PathSegmentParameterRouteSelector
import io.ktor.server.routing.PathSegmentTailcardRouteSelector
import io.ktor.server.routing.PathSegmentWildcardRouteSelector
import io.ktor.server.routing.RoutingNode
import io.ktor.server.routing.RoutingRoot

/** One HTTP operation: upper-case method and an OpenAPI-style path template (`/v1/users/{id}`). */
data class RouteOperation(val method: String, val path: String) : Comparable<RouteOperation> {
    override fun compareTo(other: RouteOperation): Int =
        compareValuesBy(this, other, RouteOperation::path, RouteOperation::method)

    override fun toString(): String = "$method $path"
}

/**
 * Lists the operations that the real Ktor routing tree of [application] answers.
 *
 * Path segments become OpenAPI templates: `{id}` stays `{id}`, an optional `{id?}` yields the
 * route with and without the segment, a tailcard `{path...}` becomes `{path}` and `*` becomes
 * `{wildcard}`. Selectors that do not change the path (authentication, headers, content type)
 * are transparent. Only nodes that have a handler are reported.
 */
object RouteInventory {
    fun of(application: Application): Set<RouteOperation> {
        val root = application.pluginOrNull(RoutingRoot)
            ?: error("Routing is not installed in this application")
        val operations = sortedSetOf<RouteOperation>()
        collect(root, listOf(emptyList()), operations)
        return operations
    }

    private fun collect(node: RoutingNode, prefixes: List<List<String>>, out: MutableSet<RouteOperation>) {
        val selector = node.selector
        val paths: List<List<String>> = when (selector) {
            is PathSegmentConstantRouteSelector -> prefixes.map { it + selector.value }
            is PathSegmentParameterRouteSelector -> prefixes.map { it + "{${selector.name}}" }
            is PathSegmentOptionalParameterRouteSelector -> prefixes + prefixes.map { it + "{${selector.name}}" }
            is PathSegmentTailcardRouteSelector -> prefixes.map { prefix ->
                if (selector.name.isEmpty()) prefix + "{tail}" else prefix + "{${selector.name}}"
            }
            is PathSegmentWildcardRouteSelector -> prefixes.map { it + "{wildcard}" }
            else -> prefixes
        }
        if (selector is HttpMethodRouteSelector && node.hasHandler()) {
            paths.forEach { segments ->
                out += RouteOperation(selector.method.value.uppercase(), "/" + segments.joinToString("/"))
            }
        }
        node.children.forEach { collect(it, paths, out) }
    }
}
