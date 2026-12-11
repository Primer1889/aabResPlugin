package com.aabres.dependencies

import org.gradle.testfixtures.ProjectBuilder
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File

class DependenciesExtensionTest {

    @Rule
    @JvmField
    val folder = TemporaryFolder()

    @Test
    fun logResolvedDefaultsToFalse() {
        val extension = newExtension()
        assertEquals(false, extension.logResolved.get())
    }

    @Test
    fun addAndRemoveKeepOperationOrder() {
        val extension = newExtension()
        extension.add("com.android.plugin:res")
        extension.add("com.android.plugin:res:1.0.0", "com.example:legacy:2.0.0")
        extension.add(listOf("com.example:from-list:3"))
        extension.remove("com.android.plugin:res:1.0.0")
        assertEquals(
            listOf(
                "+com.android.plugin:res",
                "+com.android.plugin:res:1.0.0",
                "+com.example:legacy:2.0.0",
                "+com.example:from-list:3",
                "-com.android.plugin:res:1.0.0",
            ),
            extension.ruleOperations.get(),
        )
    }

    @Test
    fun addFileUsesTheProjectDirectory() {
        val projectDir = folder.newFolder("app")
        val project = ProjectBuilder.builder().withProjectDir(projectDir).build()
        project.plugins.apply(DependenciesPlugin::class.java)
        val extension = project.extensions.getByType(DependenciesExtension::class.java)
        val list = File(projectDir, "banned.txt")
        list.writeText("com.android.plugin:res\n")
        extension.addFile("banned.txt")
        assertEquals(listOf("@${list.canonicalPath}"), extension.ruleOperations.get())
        assertTrue(extension.ruleFiles.files.map { it.canonicalFile }.contains(list.canonicalFile))
    }

    @Test
    fun invalidNotationFailsImmediately() {
        val extension = newExtension()
        try {
            extension.add("com.android.plugin:res:1.0.0:extra")
            throw AssertionError("应该拒绝四段坐标")
        } catch (expected: IllegalArgumentException) {
            assertTrue(expected.message!!.contains("group:name:version"))
        }
    }

    private fun newExtension(): DependenciesExtension {
        val project = ProjectBuilder.builder().withProjectDir(folder.newFolder()).build()
        project.plugins.apply(DependenciesPlugin::class.java)
        return project.extensions.getByType(DependenciesExtension::class.java)
    }
}
