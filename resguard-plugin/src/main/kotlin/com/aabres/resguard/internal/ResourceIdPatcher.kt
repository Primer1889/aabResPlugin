package com.aabres.resguard.internal

import java.nio.ByteBuffer
import java.nio.ByteOrder

/**
 * 在 compiled XML 字节流中替换资源 ID（小端 4 字节）。
 * 用于白名单资源迁到新 typeId 后保持 XML 引用有效。
 * dex 不能走逐字节扫描，见 [DexResourceIdPatcher]。
 */
internal object ResourceIdPatcher {

    fun patchBytes(payload: ByteArray, idRemap: Map<Int, Int>, start: Int = 0): ByteArray? {
        if (idRemap.isEmpty()) return null
        var changed = false
        val out = payload.copyOf()
        var i = start.coerceAtLeast(0)
        while (i + 4 <= out.size) {
            val value = ByteBuffer.wrap(out, i, 4).order(ByteOrder.LITTLE_ENDIAN).int
            val replacement = idRemap[value]
            if (replacement != null) {
                ByteBuffer.wrap(out, i, 4).order(ByteOrder.LITTLE_ENDIAN).putInt(replacement)
                changed = true
            }
            i++
        }
        return if (changed) out else null
    }
}
