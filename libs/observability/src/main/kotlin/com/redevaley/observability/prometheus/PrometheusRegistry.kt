package com.redevaley.observability.prometheus

import io.micrometer.prometheusmetrics.PrometheusConfig
import io.micrometer.prometheusmetrics.PrometheusMeterRegistry

/** A single low-cardinality registry per service; callers must never tag user data. */
fun prometheusRegistry(): PrometheusMeterRegistry = PrometheusMeterRegistry(
    PrometheusConfig.DEFAULT,
)
