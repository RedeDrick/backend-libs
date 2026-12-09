package com.redevaley.core.metadata

import java.util.jar.Manifest

data class BuildMetadata(
    val version: String,
    val commit: String,
    val channel: String,
    val buildTime: String,
    val dirty: Boolean,
) {
    companion object {
        val current: BuildMetadata by lazy(LazyThreadSafetyMode.PUBLICATION) {
            val attributes = BuildMetadata::class.java.getResourceAsStream("/META-INF/MANIFEST.MF")?.use(::Manifest)?.mainAttributes
            BuildMetadata(
                attributes?.getValue("Implementation-Version") ?: "unknown",
                attributes?.getValue("Redevaley-Git-Commit") ?: "unknown",
                attributes?.getValue("Redevaley-Build-Channel") ?: "development",
                attributes?.getValue("Redevaley-Build-Time") ?: "unknown",
                attributes?.getValue("Redevaley-Source-Dirty")?.toBooleanStrictOrNull()
                    ?: attributes?.getValue("Implementation-Version")?.contains(".dirty")
                    ?: false,
            )
        }

        fun current(): BuildMetadata = current
    }
}
