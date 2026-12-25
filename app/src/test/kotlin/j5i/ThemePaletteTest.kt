package j5i.spatial8d.ui

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertContentEquals
import kotlin.test.assertNotEquals
import kotlin.test.assertSame
import kotlin.test.assertTrue
import kotlin.math.pow

class ThemePaletteTest {
    @Test fun themePickerKeepsBalancedColumnsAndExistingPreferenceIndexes() {
        assertEquals(18, ThemeUi.themeCount())
        assertEquals((0..8).toList(), ThemeUi.solidThemeIndices)
        assertEquals((9..17).toList(), ThemeUi.mixedThemeIndices)
        assertEquals(ThemeUi.solidThemeIndices.size, ThemeUi.mixedThemeIndices.size)
        assertEquals(listOf("theme.blue", "theme.orange", "theme.neutral", "theme.rose", "theme.violet",
            "theme.vibrant", "theme.glass", "theme.frosted", "theme.aurora",
            "theme.christmas", "theme.new_year", "theme.festival"), ThemeUi.themeTitleKeys.take(12))
        assertEquals("theme.gourd", ThemeUi.themeTitleKeys[12])
        assertEquals(ThemeUi.themeCount(), ThemeUi.themeTitleKeys.distinct().size)
        for (language in listOf(AppLanguage.SIMPLIFIED, AppLanguage.TRADITIONAL, AppLanguage.ENGLISH)) {
            for (key in ThemeUi.themeTitleKeys + listOf("theme.solid", "theme.mixed")) {
                assertNotEquals(key, AppLanguage.textForLanguage(language, key))
            }
        }
        val rows = ThemeUi.themePickerOrder().chunked(2)
        assertEquals(ThemeUi.solidThemeIndices, rows.map { it[0] })
        assertEquals(ThemeUi.mixedThemeIndices, rows.map { it[1] })
        assertEquals((0 until ThemeUi.themeCount()).toList(), ThemeUi.themePickerOrder().sorted())
        for (dark in listOf(true, false)) {
            val accents = ThemeUi.mixedThemeIndices.map { index ->
                val palette = ThemeUi.palette(dark, index)
                assertNotEquals(palette.accent, palette.accentAlt)
                palette.accent to palette.accentAlt
            }
            assertEquals(ThemeUi.mixedThemeIndices.size, accents.distinct().size)
        }
    }

    @Test fun colorThemesHaveDistinctDarkAndLightSurfaces() {
        val previous = ThemeUi.colorTheme
        try {
            ThemeUi.colorTheme = 0
            val dark = ThemeUi.palette(true)
            val light = ThemeUi.palette(false)
            assertNotEquals(dark.background, light.background)
            val palettes = (0 until ThemeUi.themeCount()).map { theme ->
                ThemeUi.colorTheme = theme
                ThemeUi.palette(true) to ThemeUi.palette(false)
            }
            assertEquals(ThemeUi.themeCount(), palettes.map { it.first.background }.distinct().size)
            assertEquals(ThemeUi.themeCount(), palettes.map { it.second.background }.distinct().size)
            palettes.flatMap { listOf(it.first, it.second) }.forEach { p ->
                assertTrue(contrast(p.text, p.surface) >= 4.5)
                assertTrue(contrast(p.sub, p.surface) >= 4.5)
                assertTrue(contrast(p.faint, p.surface) >= 4.5)
                assertTrue(contrast(p.controlText, p.control) >= 4.5)
                assertTrue(contrast(p.darkInk, p.accent) >= 4.5)
                assertTrue(contrast(p.darkInk, p.accentAlt) >= 4.5)
            }
        } finally {
            ThemeUi.colorTheme = previous
        }
    }

    @Test fun texturedThemesExposeTheirFinish() {
        val previous = ThemeUi.colorTheme
        try {
            ThemeUi.colorTheme = 0
            assertEquals(ThemeUi.Finish.SOFT, ThemeUi.palette(true).finish)
            ThemeUi.colorTheme = 5
            assertEquals(ThemeUi.Finish.VIBRANT, ThemeUi.palette(false).finish)
            ThemeUi.colorTheme = 6
            assertEquals(ThemeUi.Finish.GLASS, ThemeUi.palette(false).finish)
            ThemeUi.colorTheme = 7
            assertEquals(ThemeUi.Finish.FROSTED, ThemeUi.palette(false).finish)
            ThemeUi.colorTheme = 8
            assertEquals(ThemeUi.Finish.AURORA, ThemeUi.palette(false).finish)
        } finally {
            ThemeUi.colorTheme = previous
        }
    }

    @Test fun legacyThemeIndexesMigrateToCurrentList() {
        assertEquals(0, ThemeUi.migrateLegacyTheme(0))
        assertEquals(8, ThemeUi.migrateLegacyTheme(1))
        assertEquals(1, ThemeUi.migrateLegacyTheme(2))
        assertEquals(2, ThemeUi.migrateLegacyTheme(3))
        assertEquals(3, ThemeUi.migrateLegacyTheme(4))
        assertEquals(4, ThemeUi.migrateLegacyTheme(5))
        assertEquals(6, ThemeUi.migrateLegacyTheme(6))
        assertEquals(5, ThemeUi.migrateLegacyTheme(7))
        assertEquals(6, ThemeUi.migrateLegacyTheme(8))
        assertEquals(7, ThemeUi.migrateLegacyTheme(9))
        assertEquals(8, ThemeUi.migrateLegacyTheme(10))
        assertEquals(0, ThemeUi.migrateLegacyTheme(99))
    }

    @Test fun classicBlueControlsStandOutFromBackground() {
        val previous = ThemeUi.colorTheme
        try {
            ThemeUi.colorTheme = 0
            listOf(true, false).map(ThemeUi::palette).forEach { p ->
                assertTrue(contrast(p.control, p.background) >= 1.15)
                assertTrue(contrast(p.controlText, p.control) >= 4.5)
            }
        } finally {
            ThemeUi.colorTheme = previous
        }
    }

    @Test fun themeFillsKeepTheirPaletteAndTextContrast() {
        val previous = ThemeUi.colorTheme
        try {
            val palettes = (0 until ThemeUi.themeCount()).flatMap { theme ->
                ThemeUi.colorTheme = theme
                listOf(true, false).map { dark -> ThemeUi.palette(dark).also { assertEquals(theme, it.themeIndex) } }
            }
            ThemeUi.colorTheme = 0
            palettes.forEach { palette ->
                val surfaces = ThemeUi.fillColors(palette, palette.surface)
                assertTrue(surfaces.distinct().size > 1, "Theme ${palette.themeIndex} card gradient")
                val roles = listOf(
                    surfaces to listOf(palette.text, palette.sub, palette.faint),
                    ThemeUi.fillColors(palette, palette.surfaceAlt) to listOf(palette.text, palette.controlText),
                    ThemeUi.fillColors(palette, palette.control) to listOf(palette.controlText),
                    ThemeUi.fillColors(palette, palette.accent) to listOf(palette.darkInk)
                )
                roles.forEach { (colors, foregrounds) ->
                    colors.forEach { background ->
                        foregrounds.forEach { text ->
                            assertTrue(contrast(text, background) >= 4.5,
                                "Theme ${palette.themeIndex}: ${text.toUInt().toString(16)} on ${background.toUInt().toString(16)}")
                        }
                    }
                }
            }
        } finally {
            ThemeUi.colorTheme = previous
        }
    }

    @Test fun decorationOptionsAreIndependentAndPreserveThemeColors() {
        val previousElements = ThemeUi.themeElementsEnabled
        val previousBorders = ThemeUi.homeModuleBordersEnabled
        try {
            for (theme in 0 until ThemeUi.themeCount()) {
                for (dark in listOf(true, false)) {
                    ThemeUi.themeElementsEnabled = true
                    ThemeUi.homeModuleBordersEnabled = true
                    val original = ThemeUi.palette(dark, theme)
                    for (elements in listOf(true, false)) {
                        for (borders in listOf(true, false)) {
                            ThemeUi.themeElementsEnabled = elements
                            ThemeUi.homeModuleBordersEnabled = borders
                            val palette = ThemeUi.palette(dark, theme)
                            assertEquals(elements, palette.themeElementsEnabled)
                            assertEquals(borders, palette.homeModuleBordersEnabled)
                            assertEquals(original.copy(themeElementsEnabled = elements,
                                homeModuleBordersEnabled = borders), palette)
                            assertContentEquals(ThemeUi.backgroundColors(original), ThemeUi.backgroundColors(palette))
                            assertContentEquals(ThemeUi.fillColors(original, original.surface),
                                ThemeUi.fillColors(palette, palette.surface))
                            assertSame(palette, ThemeUi.palette(dark, theme))
                        }
                    }
                    ThemeUi.themeElementsEnabled = true
                    ThemeUi.homeModuleBordersEnabled = true
                    assertSame(original, ThemeUi.palette(dark, theme))
                }
            }
        } finally {
            ThemeUi.themeElementsEnabled = previousElements
            ThemeUi.homeModuleBordersEnabled = previousBorders
        }
    }

    private fun contrast(a: Int, b: Int): Double {
        fun luminance(color: Int): Double {
            fun channel(shift: Int): Double {
                val value = ((color ushr shift) and 255) / 255.0
                return if (value <= 0.04045) value / 12.92 else ((value + 0.055) / 1.055).pow(2.4)
            }
            return 0.2126 * channel(16) + 0.7152 * channel(8) + 0.0722 * channel(0)
        }
        val x = luminance(a)
        val y = luminance(b)
        return (maxOf(x, y) + 0.05) / (minOf(x, y) + 0.05)
    }
}
