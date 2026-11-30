package j5i.spatial8d.ui

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotEquals

class UiMetricsTest {
    @Test fun defaultMetricsPreserveSystemSizing() {
        assertEquals(1f, UiMetrics().fontScale)
        assertEquals(1f, UiMetrics().spacingScale)
    }

    @Test fun invalidStoredMetricsAreBounded() {
        assertEquals(UiMetrics(85, 80), UiMetrics(-1, Int.MIN_VALUE).normalized())
        assertEquals(UiMetrics(130, 130), UiMetrics(Int.MAX_VALUE, 500).normalized())
        assertEquals(0.85f, UiMetrics(0).fontScale)
        assertEquals(1.3f, UiMetrics(spacingPercent = 500).spacingScale)
    }

    @Test fun fontAndSpacingCanBeAdjustedIndependently() {
        assertEquals(1.2f, UiMetrics(120, 90).fontScale)
        assertEquals(0.9f, UiMetrics(120, 90).spacingScale)
    }

    @Test fun displayLabelsExistInAllLanguages() {
        val keys = listOf("settings.display", "settings.display.hint", "settings.display.font",
            "settings.display.spacing", "settings.display.reset", "settings.display.sample.title",
            "settings.display.sample.body", "settings.display.sample.caption")
        for (language in listOf(AppLanguage.SIMPLIFIED, AppLanguage.TRADITIONAL, AppLanguage.ENGLISH)) {
            for (key in keys) assertNotEquals(key, AppLanguage.textForLanguage(language, key))
            val value = AppLanguage.textForLanguage(language, "settings.display.value").format(120, 90)
            kotlin.test.assertTrue(value.contains("120%") && value.contains("90%"))
        }
    }
}
