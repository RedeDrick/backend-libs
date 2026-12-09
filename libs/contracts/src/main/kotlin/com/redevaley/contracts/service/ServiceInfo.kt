package com.redevaley.contracts.service

import kotlinx.serialization.Serializable

@Serializable
data class ServiceInfo(
    val service: String,
    val status: String,
    val version: String,
    val commit: String,
    val channel: String,
    val buildTime: String,
    val dirty: Boolean,
    val environment: String,
    val runtimeInstance: String,
    val timestamp: String,
)
