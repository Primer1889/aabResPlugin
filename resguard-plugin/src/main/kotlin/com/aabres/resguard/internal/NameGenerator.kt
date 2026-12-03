package com.aabres.resguard.internal

import java.util.Random

/**
 * 短名称生成器。
 *
 * - 不传 [random] 时按 a、b、c…z、aa、ab…顺序产生，测试和资源表内联名使用。
 * - 传入 [random] 时每次从 2～4 位名字里抽取，同一实例内不重复。资源路径用这个模式，
 *   这样同一次打包内部一致，不同一次打包映射不同。
 */
internal class NameGenerator(
    /** 保留字/非法名，命中的将自动跳过。 */
    private val reserved: Set<String> = BLACKLIST,
    private val random: Random? = null
) {
    private var index = 0L
    private val emitted = HashSet<String>()

    fun next(): String {
        val source = random
        if (source == null) {
            while (true) {
                val name = toName(index++)
                if (name !in reserved) return name
            }
        }
        while (true) {
            val name = toName(randomIndex(source))
            if (name !in reserved && emitted.add(name)) return name
        }
    }

    /** 2 位约 15%，3 位约 55%，4 位约 30%。下标区间对应 [toName] 的位数。 */
    private fun randomIndex(random: Random): Long {
        val roll = random.nextInt(100)
        val start: Long
        val count: Long
        when {
            roll < 15 -> {
                start = 26L
                count = 676L
            }
            roll < 70 -> {
                start = 702L
                count = 17_576L
            }
            else -> {
                start = 18_278L
                count = 456_976L
            }
        }
        return start + (random.nextLong().and(Long.MAX_VALUE) % count)
    }

    private fun toName(idx: Long): String {
        var n = idx
        val buf = StringBuilder()
        do {
            buf.append('a' + (n % 26).toInt())
            n = n / 26 - 1
        } while (n >= 0)
        return buf.reverse().toString()
    }

    companion object {
        /** Windows/JVM 保留字 + Java 关键字，避免作为文件名/路径。 */
        private val BLACKLIST: Set<String> = hashSetOf(
            "con", "prn", "aux", "nul",
            "com1", "com2", "com3", "com4", "com5",
            "com6", "com7", "com8", "com9",
            "lpt1", "lpt2", "lpt3", "lpt4", "lpt5",
            "lpt6", "lpt7", "lpt8", "lpt9",
            "if", "do", "is", "as", "in", "it",
            "for", "fun", "var", "val", "try",
            "new", "int"
        )

        /** 随机短名，并避开 [existing] 里已经占用的目录名、文件名。 */
        fun randomAvoiding(existing: Collection<String>): NameGenerator {
            val reserved = HashSet(BLACKLIST)
            reserved.addAll(existing.filter { it.isNotEmpty() })
            return NameGenerator(reserved = reserved, random = Random())
        }
    }
}

/**
 * 同一资源类型内分配不重复的条目名。
 * [preferred] 可用就用（文件名对齐）；已被本类型占用则继续向 [nameGen] 要新名字。
 */
internal object UniqueEntryNames {

    fun allocate(
        preferred: String?,
        oldName: String,
        occupied: MutableSet<String>,
        nameGen: NameGenerator
    ): String = allocateShared(setOf("res"), oldName, mutableMapOf("res" to occupied), preferred, nameGen)

    fun allocateShared(
        types: Set<String>,
        oldName: String,
        usedByType: MutableMap<String, MutableSet<String>>,
        preferred: String?,
        nameGen: NameGenerator
    ): String {
        if (types.isEmpty()) return oldName
        for (type in types) {
            usedByType.getOrPut(type) { HashSet() }.remove(oldName)
        }
        val chosen = if (!preferred.isNullOrEmpty() && isFree(preferred, types, usedByType)) {
            preferred
        } else {
            var name: String
            do {
                name = nameGen.next()
            } while (!isFree(name, types, usedByType))
            name
        }
        for (type in types) {
            usedByType.getOrPut(type) { HashSet() }.add(chosen)
        }
        return chosen
    }

    private fun isFree(
        name: String,
        types: Set<String>,
        usedByType: Map<String, Set<String>>
    ): Boolean = types.all { name !in usedByType[it].orEmpty() }
}
