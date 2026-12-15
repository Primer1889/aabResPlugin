package com.aabres.resguard.internal

import org.gradle.api.Project
import java.lang.reflect.Field
import java.lang.reflect.InvocationTargetException
import java.util.LinkedHashMap

/**
 * 在 AGP 创建 `optimize*Resources` 之前，把 `android.enableResourceOptimizations` 写成 false。
 *
 * AGP 通过 `ProviderFactory.gradleProperty` 读这个值。`apply` 里遍历全部选项时会把结果缓存住，
 * 所以写完属性表后还要清掉 [com.android.build.gradle.options.ProjectOptions] 里对应的缓存。
 * extra property 进不了这条查找路径。
 */
internal object AgpResourceOptimizations {

    const val PROPERTY = "android.enableResourceOptimizations"
    const val DISABLED = "false"
    const val CONFIGURED_LOG = "[ResGuard] 配置了 android.enableResourceOptimizations=false"

    fun disable(project: Project): Boolean {
        return try {
            val roots = lookupPropertyRoots(project)
            if (roots.isEmpty()) return false
            val changed = roots.any { root ->
                try {
                    overrideProperty(root, PROPERTY, DISABLED)
                } catch (failure: Throwable) {
                    project.logger.debug("[ResGuard] 写入 $PROPERTY 失败", failure)
                    false
                }
            }
            if (!changed && project.providers.gradleProperty(PROPERTY).orNull != DISABLED) {
                return false
            }
            // AGP apply 时已经把「未设置」缓存成默认 true，清掉后 afterEvaluate 才会读到 false。
            val cacheCleared = invalidateCachedRead(project)
            if (project.providers.gradleProperty(PROPERTY).orNull != DISABLED) return false
            return cacheCleared || !project.plugins.hasPlugin("com.android.application")
        } catch (failure: Throwable) {
            project.logger.debug("[ResGuard] 写入 $PROPERTY 失败", failure)
            false
        }
    }

    /**
     * 把 [name] 写进 Gradle 属性对象。优先走 Gradle 8 的 `updateOverrideProperties`，
     * 没有这个方法时改属性表字段（Gradle 7 的不可变快照、Gradle 9 的 ImmutableMap）。
     */
    internal fun overrideProperty(root: Any, name: String, value: String): Boolean {
        val target = unwrap(root)
        if (invokeUpdateOverride(target, name, value) && find(root, name) == value) {
            return true
        }
        if (replacePropertyMap(target, name, value) && find(root, name) == value) {
            return true
        }
        return find(root, name) == value
    }

    private fun lookupPropertyRoots(project: Project): List<Any> {
        val owners = listOf(project, project.gradle)
        val seen = LinkedHashSet<Int>()
        val roots = ArrayList<Any>(2)
        for (owner in owners) {
            val services = serviceRegistry(owner) ?: continue
            val properties = gradleProperties(services) ?: continue
            if (seen.add(System.identityHashCode(properties))) {
                roots.add(properties)
            }
        }
        return roots
    }

    private fun serviceRegistry(owner: Any): Any? {
        val getter = owner.javaClass.methods.firstOrNull { method ->
            method.name == "getServices" && method.parameterCount == 0
        } ?: return null
        return getter.invoke(owner)
    }

    private fun gradleProperties(services: Any): Any? {
        return try {
            val type = Class.forName(
                "org.gradle.api.internal.properties.GradleProperties",
                false,
                services.javaClass.classLoader
            )
            val getter = services.javaClass.methods.firstOrNull { method ->
                method.name == "get" &&
                    method.parameterCount == 1 &&
                    method.parameterTypes[0] == Class::class.java
            } ?: return null
            getter.invoke(services, type)
        } catch (failure: Throwable) {
            val cause = (failure as? InvocationTargetException)?.cause ?: failure
            if (cause.javaClass.name.endsWith("UnknownServiceException")) {
                null
            } else {
                throw failure
            }
        }
    }

    private fun unwrap(start: Any): Any {
        var current = start
        repeat(4) {
            val method = current.javaClass.declaredMethods.firstOrNull { candidate ->
                candidate.name == "gradleProperties" && candidate.parameterCount == 0
            } ?: return current
            method.isAccessible = true
            val next = method.invoke(current) ?: return current
            if (next === current) return current
            current = next
        }
        return current
    }

    private fun invokeUpdateOverride(target: Any, name: String, value: String): Boolean {
        val method = target.javaClass.methods.firstOrNull { candidate ->
            candidate.name == "updateOverrideProperties" && candidate.parameterCount == 1
        } ?: return false
        method.isAccessible = true
        method.invoke(target, mapOf(name to value))
        return true
    }

    private fun replacePropertyMap(target: Any, name: String, value: String): Boolean {
        val liveField = target.javaClass.declaredFields.firstOrNull { field ->
            field.name == "properties" || field.name == "gradleProperties"
        } ?: return false
        liveField.isAccessible = true
        val merged = LinkedHashMap<String, Any?>()
        absorb(liveField, target, merged)
        val overrideField = target.javaClass.declaredFields.firstOrNull { it.name == "overrideProperties" }
        if (overrideField != null) {
            overrideField.isAccessible = true
            val overrideMap = overrideField.get(target)
            if (overrideMap is MutableMap<*, *>) {
                @Suppress("UNCHECKED_CAST")
                (overrideMap as MutableMap<Any, Any>)[name] = value
            }
        }
        merged[name] = value
        liveField.set(target, copyLike(liveField, liveField.get(target), merged))
        return true
    }

    private fun absorb(field: Field, target: Any, into: MutableMap<String, Any?>) {
        val map = field.get(target) as? Map<*, *> ?: return
        map.forEach { (key, entry) ->
            if (key is String && entry != null) into[key] = entry
        }
    }

    private fun copyLike(field: Field, current: Any?, merged: Map<String, Any?>): Any {
        val typeName = field.type.name + (current?.javaClass?.name ?: "")
        if (!typeName.contains("ImmutableMap")) {
            return LinkedHashMap(merged)
        }
        val loader = current?.javaClass?.classLoader ?: field.javaClass.classLoader
        val copyOf = Class.forName("com.google.common.collect.ImmutableMap", false, loader)
            .getMethod("copyOf", Map::class.java)
        return copyOf.invoke(null, merged)
    }

    private fun find(target: Any, name: String): Any? {
        val method = target.javaClass.methods.firstOrNull { candidate ->
            candidate.name == "find" &&
                candidate.parameterCount == 1 &&
                candidate.parameterTypes[0] == String::class.java
        } ?: target.javaClass.declaredMethods.firstOrNull { candidate ->
            candidate.name == "find" &&
                candidate.parameterCount == 1 &&
                candidate.parameterTypes[0] == String::class.java
        } ?: return null
        // SharedGradleProperties 是包内可见类，跨包调用它的 public 方法也要先打开访问。
        method.isAccessible = true
        return method.invoke(target, name)
    }

    /**
     * AGP 在 `configureProject` 里调用 `projectOptions.allOptions`，每个选项的 Provider 会被记住。
     * 这里把目标项的缓存清掉，下一次 `get` 会重新读属性表。
     */
    private fun invalidateCachedRead(project: Project): Boolean {
        var cleared = false
        for (plugin in project.plugins) {
            try {
                val servicesMethod = findDeclaredMethod(plugin.javaClass, "getProjectServices") ?: continue
                servicesMethod.isAccessible = true
                val services = servicesMethod.invoke(plugin) ?: continue
                val optionsMethod = findDeclaredMethod(services.javaClass, "getProjectOptions") ?: continue
                optionsMethod.isAccessible = true
                val projectOptions = optionsMethod.invoke(services) ?: continue
                if (clearBooleanOptionCache(projectOptions, PROPERTY)) cleared = true
            } catch (failure: Throwable) {
                project.logger.debug("[ResGuard] 清理 AGP 选项缓存失败", failure)
            }
        }
        return cleared
    }

    private fun clearBooleanOptionCache(projectOptions: Any, propertyName: String): Boolean {
        val mapField = projectOptions.javaClass.getDeclaredField("booleanOptionValues")
        mapField.isAccessible = true
        val map = mapField.get(projectOptions) as? Map<*, *> ?: return false
        var cleared = false
        for ((key, entry) in map) {
            if (entry == null || propertyNameOf(key) != propertyName) continue
            val valueField = entry.javaClass.getDeclaredField("value")
            valueField.isAccessible = true
            valueField.set(entry, null)
            cleared = true
        }
        return cleared
    }

    private fun propertyNameOf(option: Any?): String? {
        if (option == null) return null
        val method = option.javaClass.methods.firstOrNull { candidate ->
            candidate.name == "getPropertyName" && candidate.parameterCount == 0
        } ?: return null
        method.isAccessible = true
        return method.invoke(option) as? String
    }

    private fun findDeclaredMethod(start: Class<*>, name: String): java.lang.reflect.Method? {
        var type: Class<*>? = start
        while (type != null && type != Any::class.java) {
            val method = type.declaredMethods.firstOrNull { candidate ->
                candidate.name == name && candidate.parameterCount == 0
            }
            if (method != null) return method
            type = type.superclass
        }
        return null
    }
}
