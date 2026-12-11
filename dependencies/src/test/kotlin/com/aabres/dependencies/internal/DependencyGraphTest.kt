package com.aabres.dependencies.internal

import org.junit.Assert.assertEquals
import org.junit.Test

class DependencyGraphTest {

    @Test
    fun walksTransitiveModulesAndSkipsProjectNodes() {
        val root = node("root", null)
        val included = node("project :included", null)
        val direct = module("com.foo:direct:1")
        val inner = module("com.foo:inner:2")
        root.children += direct
        root.children += included
        included.children += inner
        direct.children += inner

        val flat = DependencyGraph.flatten(root)

        assertEquals(listOf("com.foo:direct:1", "com.foo:inner:2"), flat.map { it.coordinate.notation })
        assertEquals(listOf("com.foo:direct:1", "com.foo:inner:2"), flat[1].path)
    }

    @Test
    fun cycleKeepsTheFirstPath() {
        val root = node("root", null)
        val banned = module("com.banned:lib:1")
        val mid = module("com.foo:mid:1")
        root.children += banned
        root.children += mid
        mid.children += banned
        banned.children += mid

        val flat = DependencyGraph.flatten(root)
        val hit = flat.first { it.coordinate.notation == "com.banned:lib:1" }

        assertEquals(listOf("com.banned:lib:1"), hit.path)
        assertEquals(2, flat.size)
    }

    @Test
    fun encodeRoundTripKeepsThePath() {
        val module = ResolvedModule(
            ModuleCoordinate.parse("com.android.plugin:res:1.0.0"),
            listOf("com.foo:bar:1", "com.android.plugin:res:1.0.0"),
        )
        assertEquals(module, ResolvedModule.decode(module.encode()))
    }

    private fun module(notation: String): TestNode {
        return node(notation, ModuleCoordinate.parse(notation))
    }

    private fun node(visitKey: String, coordinate: ModuleCoordinate?): TestNode {
        return TestNode(visitKey, coordinate)
    }

    private class TestNode(
        override val visitKey: String,
        override val coordinate: ModuleCoordinate?,
    ) : DependencyNode {
        val children = mutableListOf<DependencyNode>()
        override val dependencies: Iterable<DependencyNode>
            get() = children
    }
}
