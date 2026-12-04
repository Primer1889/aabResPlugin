package com.aabres.dependencies.internal

import org.gradle.api.artifacts.Configuration
import java.util.concurrent.ConcurrentHashMap

internal data class RuntimeStrip(
    val modules: List<ResolvedModule>,
    val removals: List<Violation>,
)

/**
 * 在运行时配置被正式解析前，先看完整依赖树，再把命中的库排除掉。
 * 排除发生在解析之前，这些库不会进入 APK / AAB。
 */
class RuntimeDependencyStripper {
    private val done = ConcurrentHashMap.newKeySet<String>()
    private val scanning = ThreadLocal.withInitial { false }
    private val results = ConcurrentHashMap<String, RuntimeStrip>()

    internal fun prepare(
        projectPath: String,
        configuration: Configuration,
        rules: List<BanRule>,
    ): RuntimeStrip? {
        if (scanning.get()) return null
        val id = "$projectPath:${configuration.name}"
        if (done.contains(id)) return null
        scanning.set(true)
        try {
            val modules = resolveModules(configuration)
            val removals = DependencyChecker.violations(rules, emptyList(), modules)
            val excluded = HashSet<Pair<String, String>>()
            removals.forEach { removal ->
                val coordinate = ModuleCoordinate.parse(removal.coordinate)
                if (excluded.add(coordinate.group to coordinate.name)) {
                    configuration.exclude(
                        mapOf(
                            "group" to coordinate.group,
                            "module" to coordinate.name,
                        )
                    )
                }
            }
            val strip = RuntimeStrip(modules, removals)
            results[id] = strip
            done.add(id)
            return strip
        } finally {
            scanning.set(false)
        }
    }

    internal fun lastStrip(projectPath: String, configuration: Configuration): RuntimeStrip? {
        return results["$projectPath:${configuration.name}"]
    }

    internal fun resolveReal(configuration: Configuration): List<ResolvedModule> {
        val root = configuration.incoming.resolutionResult.rootComponent.get()
        return DependencyGraph.flatten(ResolutionNode(root))
    }

    internal fun resolveModules(configuration: Configuration): List<ResolvedModule> {
        val alreadyScanning = scanning.get()
        if (!alreadyScanning) scanning.set(true)
        try {
            val copy = configuration.copyRecursive()
            val root = copy.incoming.resolutionResult.rootComponent.get()
            return DependencyGraph.flatten(ResolutionNode(root))
        } finally {
            if (!alreadyScanning) scanning.set(false)
        }
    }
}
