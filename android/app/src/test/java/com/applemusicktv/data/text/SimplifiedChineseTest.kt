package com.applemusicktv.data.text

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class SimplifiedChineseTest {

    @Test fun rewritesTraditionalCharacters() {
        assertEquals("我们的家", SimplifiedChinese.convert("我們的家"))
        assertEquals("时间都去哪儿了", SimplifiedChinese.convert("時間都去哪兒了"))
        assertEquals("东风破", SimplifiedChinese.convert("東風破"))
    }

    /** 著 is both 简体 and 繁体; only the particle becomes 着. */
    @Test fun keepsTheZhuReadingsThatAreAlreadySimplified() {
        assertEquals("等着你回来", SimplifiedChinese.convert("等著你回來"))
        assertEquals("著名作家", SimplifiedChinese.convert("著名作家"))
        assertEquals("著作权", SimplifiedChinese.convert("著作權"))
    }

    @Test fun leavesSimplifiedTextAlone() {
        assertEquals("我们的歌", SimplifiedChinese.convert("我们的歌"))
        assertEquals("晴天", SimplifiedChinese.convert("晴天"))
        assertEquals("", SimplifiedChinese.convert(""))
        assertEquals("Take Me To Your Heart", SimplifiedChinese.convert("Take Me To Your Heart"))
    }

    @Test fun conversionIsIdempotent() {
        val once = SimplifiedChinese.convert("我們的生活")
        assertEquals(once, SimplifiedChinese.convert(once))
        assertEquals("我们的生活", once)
    }

    @Test fun detectsWhetherThereIsAnythingToRewrite() {
        assertTrue(SimplifiedChinese.hasTraditional("我們"))
        assertFalse(SimplifiedChinese.hasTraditional("我们"))
        assertFalse(SimplifiedChinese.hasTraditional("english only"))
    }
}
