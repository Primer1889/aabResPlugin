package com.aabres.dependencies.internal

import org.gradle.api.artifacts.component.ModuleComponentIdentifier
import org.gradle.api.artifacts.result.ResolvedComponentResult
import org.gradle.api.artifacts.result.ResolvedDependencyResult

internal data class ModuleCoordinate(
    val group: String,
    val name: String,
    val version: String,
) {
    val notation: String = "$group:$name:$version"

    companion object {
        fun parse(notation: String): ModuleCoordinate {
            val parts = notation.split(':')
            if (parts.size != 3 || parts.any { it.isEmpty() }) {
                throw IllegalArgumentException(
                    "解析后的模块坐标必须是 group:name:version，实际是 $notation"
                )
            }
            return ModuleCoordinate(parts[0], parts[1], parts[2])
        }
    }
}

internal data class ResolvedModule(
    val coordinate: ModuleCoordinate,
    val path: List<String>,
) {
    fun encode(): String = path.joinToString("|")

    companion object {
        fun decode(encoded: String): ResolvedModule {
            val path = encoded.split('|')
            if (path.isEmpty() || path.any { it.isEmpty() }) {
                throw IllegalArgumentException("无法还原依赖路径：$encoded")
            }
            return ResolvedModule(ModuleCoordinate.parse(path.last()), path)
        }
    }
}

internal interface DependencyNode {
    val visitKey: String
    val coordinate: ModuleCoordinate?
    val dependencies: Iterable<DependencyNode>
}

internal class ResolutionNode(
    private val component: ResolvedComponentResult,
) : DependencyNode {
    override val visitKey: String = component.id.displayName

    override val coordinate: ModuleCoordinate? =
        (component.id as? ModuleComponentIdentifier)?.let { id ->
            ModuleCoordinate(id.group, id.module, id.version)
        }

    override val dependencies: Iterable<DependencyNode>
        get() = component.dependencies.mapNotNull { dependency ->
            (dependency as? ResolvedDependencyResult)?.let { selected ->
                ResolutionNode(selected.selected)
            }
        }
}

internal object DependencyGraph {
    fun flatten(root: DependencyNode): List<ResolvedModule> {
        val modules = LinkedHashMap<String, ResolvedModule>()
        val visited = HashSet<String>()

        fun walk(node: DependencyNode, path: List<String>) {
            if (!visited.add(node.visitKey)) return
            val coordinate = node.coordinate
            val nextPath = if (coordinate == null) path else path + coordinate.notation
            if (coordinate != null && !modules.containsKey(coordinate.notation)) {
                modules[coordinate.notation] = ResolvedModule(coordinate, nextPath)
            }
            node.dependencies.forEach { child -> walk(child, nextPath) }
        }

        walk(root, emptyList())
        return modules.values.toList()
    }
}
