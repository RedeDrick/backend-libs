// Quality gate shared by every Kotlin module: static analysis (detekt) and
// coverage (Kover). Both run as part of `check`, so `gradle build` is the CI gate.
plugins {
    id("dev.detekt")
    id("org.jetbrains.kotlinx.kover")
}

detekt {
    buildUponDefaultConfig = true
    parallel = true
    // Shared rules live in the repository root; each module keeps its own baseline,
    // so existing findings are tracked and only new findings fail the build.
    val sharedConfig = rootProject.layout.projectDirectory.file("config/detekt/detekt.yml")
    if (sharedConfig.asFile.exists()) config.setFrom(sharedConfig)
    baseline = layout.projectDirectory.file("detekt-baseline.xml")
}

kover {
    reports {
        total {
            xml { onCheck = true }
            html { onCheck = false }
        }
    }
}

// Coverage ratchet: each project pins its current line coverage in its own
// gradle.properties (redevaley.coverage.minLine). Raise it as tests are added;
// lowering it needs a reviewed change, so coverage cannot silently regress.
val minimumLineCoverage = (findProperty("redevaley.coverage.minLine") as String?)?.toInt() ?: 0
kover {
    reports {
        verify {
            rule("line coverage floor") {
                minBound(minimumLineCoverage)
            }
        }
    }
}
