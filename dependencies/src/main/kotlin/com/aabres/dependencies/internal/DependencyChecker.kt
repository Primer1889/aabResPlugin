package com.aabres.dependencies.internal

internal data class ClasspathHit(
    val classpath: String,
    val path: List<String>,
)

internal data class Violation(
    val coordinate: String,
    val rule: String,
    val classpaths: List<ClasspathHit>,
)

internal object DependencyChecker {
    fun violations(
        rules: List<BanRule>,
        compile: List<ResolvedModule>,
        runtime: List<ResolvedModule>,
    ): List<Violation> {
        val found = LinkedHashMap<String, MutableViolation>()

        fun collect(modules: List<ResolvedModule>, classpath: String) {
            for (module in modules) {
                val rule = BanRule.strictestMatch(rules, module.coordinate) ?: continue
                val current = found.getOrPut(module.coordinate.notation) {
                    MutableViolation(module.coordinate.notation, rule.notation)
                }
                val path = module.path.ifEmpty { listOf(module.coordinate.notation) }
                current.hits += ClasspathHit(classpath, path)
            }
        }

        collect(compile, "compileClasspath")
        collect(runtime, "runtimeClasspath")
        return found.values.map { it.toViolation() }
    }

    fun formatConsole(
        variant: String,
        compile: List<ResolvedModule>,
        runtime: List<ResolvedModule>,
        violations: List<Violation>,
        logResolved: Boolean,
    ): String {
        return buildString {
            appendScan(variant, "compileClasspath", compile, logResolved)
            appendScan(variant, "runtimeClasspath", runtime, logResolved)
            appendLine("[dependencies] $variant 排除 ${violations.size} 个，已从打包依赖中移除")
            violations.forEach { violation ->
                appendLine("[dependencies]   ${violation.coordinate}  命中 ${violation.rule}")
                violation.classpaths.forEach { hit ->
                    appendLine(
                        "[dependencies]     ${hit.classpath}: ${hit.path.joinToString(" -> ")}"
                    )
                }
            }
        }.trimEnd()
    }

    fun formatFailure(variant: String, violations: List<Violation>): String {
        val header = "dependencies 拦截到 ${violations.size} 个禁止使用的依赖（变体 $variant）。"
        val hint =
            "命中的是解析后进入依赖树的版本。从工程里移除该库，或用 remove / 列表文件中的 -坐标 删掉对应规则。"
        val body = violations.joinToString("\n\n") { violation ->
            val paths = violation.classpaths.joinToString("\n") { hit ->
                "  ${hit.classpath}: ${hit.path.joinToString(" -> ")}"
            }
            "- ${violation.coordinate}  命中 ${violation.rule}\n$paths"
        }
        return "$header\n$hint\n\n$body"
    }

    private fun StringBuilder.appendScan(
        variant: String,
        classpath: String,
        modules: List<ResolvedModule>,
        logResolved: Boolean,
    ) {
        appendLine("[dependencies] $variant $classpath 扫描 ${modules.size} 个")
        if (!logResolved) return
        modules.map { it.coordinate.notation }.sorted().forEach { notation ->
            appendLine("[dependencies]   $notation")
        }
    }

    private class MutableViolation(
        val coordinate: String,
        val rule: String,
    ) {
        val hits = mutableListOf<ClasspathHit>()

        fun toViolation() = Violation(coordinate, rule, hits.toList())
    }
}
