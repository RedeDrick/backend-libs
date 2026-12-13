package com.redevaley.web.http.network

import io.ktor.http.HttpHeaders
import io.ktor.server.application.ApplicationCall

/**
 * Resolves the client of this call from the TCP connection and, only when the peer is a trusted
 * proxy, from `X-Forwarded-For` read right to left.
 *
 * `request.local.remoteAddress` is the literal peer IP. Do not use `request.origin.remoteHost`
 * or `request.local.remoteHost`: on Netty they perform a reverse DNS lookup on every request, and
 * the reverse name (for example `<container>.<network>` in Docker) never matches a trusted entry.
 */
fun ApplicationCall.resolveClientAddress(resolver: ClientAddressResolver): ClientAddressResolver.Resolution =
    resolver.resolve(
        peer = request.local.remoteAddress,
        forwardedFor = request.headers.getAll(HttpHeaders.XForwardedFor).orEmpty(),
    )

/**
 * Parses an address stated explicitly by an authenticated caller (such as a game server's
 * `X-Player-IP`). Returns the canonical IP, or null when the value is absent or not an IP literal.
 * The caller decides whether the sender may state it; this only refuses malformed values.
 */
fun explicitClientAddress(value: String?): String? =
    value?.let(IpAddresses::parse)?.let(IpAddresses::canonical)
