package j5i.spatial8d.ui

import java.io.File
import javax.xml.parsers.DocumentBuilderFactory
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class IconResourcesTest {
    private val resources = File("src/main/res").takeIf { it.isDirectory } ?: File("app/src/main/res")

    private fun root(path: String) = DocumentBuilderFactory.newInstance().newDocumentBuilder()
        .parse(File(resources, path)).documentElement

    @Test fun interfaceIconsHaveNoRasterVariants() {
        val rasterIcons = resources.walkTopDown().filter {
            it.isFile && it.name.startsWith("ic_") && it.extension in listOf("png", "webp", "jpg")
        }.toList()
        assertTrue(resources.isDirectory)
        assertTrue(rasterIcons.isEmpty(), rasterIcons.joinToString())
        for (name in listOf("ic_app_round", "ic_play", "ic_pause", "ic_prev", "ic_next", "ic_list", "ic_note")) {
            assertEquals("vector", root("drawable/$name.xml").tagName)
        }
        val aliases = root("values/icons.xml").getElementsByTagName("item")
        assertEquals(3, aliases.length)
        for (index in 0 until aliases.length) {
            val target = aliases.item(index).textContent.trim().removePrefix("@drawable/")
            assertEquals("vector", root("drawable/$target.xml").tagName)
        }
    }

    @Test fun launcherAndBothSplashPathsUseVectorArtwork() {
        assertEquals("layer-list", root("mipmap-anydpi/ic_launcher.xml").tagName)
        assertEquals("adaptive-icon", root("mipmap-anydpi-v26/ic_launcher.xml").tagName)
        for (path in listOf("mipmap-anydpi/ic_launcher.xml", "mipmap-anydpi-v26/ic_launcher.xml",
            "drawable/launch_icon.xml", "drawable/launch_background.xml")) {
            val source = File(resources, path).readText()
            assertTrue(source.contains("@drawable/ic_app_round"), path)
            assertFalse(source.contains("xxxhdpi"), path)
        }
    }

    @Test fun miniPlayBackgroundIsInsetAndCircular() {
        val background = root("drawable/mini_player_play_background.xml")
        assertEquals("inset", background.tagName)
        assertEquals("4dp", background.getAttribute("android:inset"))
        val shape = background.getElementsByTagName("shape").item(0) as org.w3c.dom.Element
        assertEquals("oval", shape.getAttribute("android:shape"))
    }
}
