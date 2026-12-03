package com.aabres.rremove.internal

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class RFieldRemoverTest {

    @Test
    fun removesUnreferencedMatchingFieldAndKeepsTheRest() {
        val owner = TestDex.DRAWABLE
        val dex = TestDex.bytes(
            TestDex.type(
                owner,
                listOf(
                    TestDex.intField(owner, "vigame_button_download"),
                    TestDex.intField(owner, "vigame_splash_bg"),
                    TestDex.intField(owner, "ap_vigame_close")
                ),
                listOf(
                    TestDex.clinit(
                        owner,
                        listOf(
                            "vigame_button_download" to 0x7f0803a8,
                            "vigame_splash_bg" to 0x7f09061c,
                            "ap_vigame_close" to 0x7f080059
                        )
                    )
                )
            ),
            TestDex.type(
                TestDex.USER,
                emptyList(),
                listOf(TestDex.sget(TestDex.USER, owner, "vigame_splash_bg"))
            )
        )

        val result = RFieldRemover.process(listOf(DexInput("classes4.dex", dex)), listOf("vigame*"))

        assertEquals(listOf("com.tencent.turingfd.sdk.R.drawable.vigame_button_download"), result.removed.map { it.javaName })
        assertEquals(0x7f0803a8, result.removed.single().value)
        assertEquals("classes4.dex", result.removed.single().dexEntry)
        assertEquals(listOf("com.tencent.turingfd.sdk.R.drawable.vigame_splash_bg"), result.kept.map { it.javaName })
        assertEquals(listOf("com.example.User.use"), result.kept.single().referencedBy)

        val out = result.outputs.single()
        assertEquals(setOf("vigame_splash_bg", "ap_vigame_close"), TestDex.fieldNames(out, owner))
        assertEquals(listOf(0x7f09061c, 0x7f080059), TestDex.constLiterals(out, owner))
        assertFalse(TestDex.referencedFields(out, owner, "<clinit>").contains("vigame_button_download"))
        assertEquals(listOf("vigame_splash_bg"), TestDex.referencedFields(out, TestDex.USER, "use"))
    }

    @Test
    fun referenceInAnotherDexKeepsTheField() {
        val owner = TestDex.DRAWABLE
        val defining = TestDex.bytes(
            TestDex.type(
                owner,
                listOf(TestDex.intField(owner, "vigame_button_download")),
                listOf(TestDex.clinit(owner, listOf("vigame_button_download" to 0x7f0803a8)))
            )
        )
        val using = TestDex.bytes(
            TestDex.type(
                TestDex.USER,
                emptyList(),
                listOf(TestDex.sget(TestDex.USER, owner, "vigame_button_download"))
            )
        )

        val result = RFieldRemover.process(
            listOf(DexInput("classes.dex", defining), DexInput("classes2.dex", using)),
            listOf("vigame*")
        )

        assertTrue(result.removed.isEmpty())
        assertEquals(1, result.kept.size)
        assertTrue(result.outputs[0].contentEquals(defining))
        assertTrue(result.outputs[1].contentEquals(using))
    }

    @Test
    fun removesUnreferencedFinalFieldWithInitialValue() {
        val owner = TestDex.ID
        val dex = TestDex.bytes(
            TestDex.type(
                owner,
                listOf(
                    TestDex.intField(owner, "vigame_dead", 0x7f090001),
                    TestDex.intField(owner, "vigame_kept", 0x7f090002)
                ),
                emptyList()
            ),
            TestDex.type(
                TestDex.USER,
                emptyList(),
                listOf(TestDex.sget(TestDex.USER, owner, "vigame_kept"))
            )
        )

        val result = RFieldRemover.process(listOf(DexInput("classes.dex", dex)), listOf("regex:vigame_.*"))

        assertEquals(listOf("com.tencent.turingfd.sdk.R.id.vigame_dead"), result.removed.map { it.javaName })
        assertEquals(0x7f090001, result.removed.single().value)
        assertEquals(setOf("vigame_kept"), TestDex.fieldNames(result.outputs.single(), owner))
    }
}
