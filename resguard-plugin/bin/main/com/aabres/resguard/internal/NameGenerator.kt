package com.aabres.resguard.internal

/**
 * 短名称生成器：按 a、b、c…z、aa、ab…规则产生，用于资源文件混淆。
 *
 * 同一 [NameGenerator] 实例保证生成的名字互不重复。
 */
internal class NameGenerator(
    /** 保留字/非法名，命中的将自动跳过。 */
    private val reserved: Set<String> = BLACKLIST
) {
    private var index = 0L

    fun next(): String {
        while (true) {
            val name = toName(index++)
            if (name !in reserved) return name
        }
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
    }
}
