package com.aabres.rremove.internal

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class FieldNameMatcherTest {

    private val drawable = "Lcom/tencent/turingfd/sdk/R\$drawable;"

    @Test
    fun wildcardMatchesFieldPrefix() {
        val matcher = FieldNameMatcher(listOf("vigame*"))
        assertTrue(matcher.matches(drawable, "vigame_button_download"))
        assertFalse(matcher.matches(drawable, "ap_vigame_close"))
    }

    @Test
    fun starMatchesMiddleOfName() {
        val matcher = FieldNameMatcher(listOf("*vigame*"))
        assertTrue(matcher.matches(drawable, "ap_vigame_close"))
    }

    @Test
    fun typeQualifiedPattern() {
        val matcher = FieldNameMatcher(listOf("drawable.vigame*"))
        assertTrue(matcher.matches(drawable, "vigame_button_download"))
        assertFalse(matcher.matches("Lcom/tencent/turingfd/sdk/R\$id;", "vigame_splash_bg"))
    }

    @Test
    fun fullJavaNamePattern() {
        val matcher = FieldNameMatcher(
            listOf("com.tencent.turingfd.sdk.R.drawable.vigame_button_download")
        )
        assertTrue(matcher.matches(drawable, "vigame_button_download"))
        assertFalse(matcher.matches(drawable, "vigame_splash_check_immediately"))
    }

    @Test
    fun questionMarkMatchesOneChar() {
        val matcher = FieldNameMatcher(listOf("vigame_button_downloa?"))
        assertTrue(matcher.matches(drawable, "vigame_button_download"))
        assertFalse(matcher.matches(drawable, "vigame_button_downlo"))
    }

    @Test
    fun regexPrefix() {
        val matcher = FieldNameMatcher(listOf("regex:vigame_button_.*"))
        assertTrue(matcher.matches(drawable, "vigame_button_download"))
        assertFalse(matcher.matches(drawable, "vigame_splash_bg"))
    }

    @Test
    fun emptyRulesMatchNothing() {
        assertFalse(FieldNameMatcher(emptyList()).matches(drawable, "vigame_button_download"))
    }

    @Test(expected = IllegalArgumentException::class)
    fun invalidRegexFails() {
        FieldNameMatcher(listOf("regex:(")).matches(drawable, "vigame_button_download")
    }
}
