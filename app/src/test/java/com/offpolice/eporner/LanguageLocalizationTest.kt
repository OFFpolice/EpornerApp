package com.offpolice.eporner

import android.view.View
import android.widget.TextView
import org.junit.Assert.assertEquals
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class LanguageLocalizationTest {

    @Test
    fun `switching to ja ko zh-CN zh-TW resolves localized strings`() {
        val controller = Robolectric.buildActivity(MainActivity::class.java).setup()
        val activity = controller.get()

        val tvTabHome = activity.findViewById<TextView>(R.id.tvTabHome)
        val settingsCurrentLang = activity.findViewById<TextView>(R.id.settingsCurrentLanguageText)

        activity.findViewById<View>(R.id.sepLangItemJapanese).performClick()
        assertEquals("ホーム", tvTabHome.text.toString())
        assertEquals("日本語", settingsCurrentLang.text.toString())

        activity.findViewById<View>(R.id.sepLangItemKorean).performClick()
        assertEquals("홈", tvTabHome.text.toString())
        assertEquals("한국어", settingsCurrentLang.text.toString())

        activity.findViewById<View>(R.id.sepLangItemChineseSimplified).performClick()
        assertEquals("首页", tvTabHome.text.toString())
        assertEquals("简体中文", settingsCurrentLang.text.toString())

        activity.findViewById<View>(R.id.sepLangItemChineseTraditional).performClick()
        assertEquals("首頁", tvTabHome.text.toString())
        assertEquals("繁體中文", settingsCurrentLang.text.toString())
    }
}
