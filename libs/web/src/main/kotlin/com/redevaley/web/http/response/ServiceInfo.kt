package com.redevaley.web.http.response

import com.redevaley.contracts.service.ServiceInfo
import com.redevaley.core.metadata.BuildMetadata
import java.time.Instant

fun serviceInfo(service: String, environment: String, status: String = "running"): ServiceInfo {
    val build = BuildMetadata.current()
    return ServiceInfo(
        service = service,
        status = status,
        version = build.version,
        commit = build.commit,
        channel = build.channel,
        buildTime = build.buildTime,
        dirty = build.dirty,
        environment = environment.lowercase(),
        runtimeInstance = System.getenv("POD_NAME")
            ?: System.getenv("HOSTNAME")
            ?: "local",
        timestamp = Instant.now().toString(),
    )
}
