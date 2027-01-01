package dev.soundwave.app.ui.sheets

import androidx.compose.ui.text.font.FontWeight
import dev.soundwave.app.domain.LikedByUser
import java.io.File
import javax.xml.parsers.DocumentBuilderFactory
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class LikedByTextTest {
    @Test fun localizedLabelsStyleNamesWithoutReinterpretingThem() {
        val users = listOf("Protect", "DM 90", "Third", "Fourth").mapIndexed { i, name ->
            LikedByUser(i.toString(), name, null)
        }
        for (locale in listOf("values", "values-en")) {
            val file = File("src/main/res/$locale/strings.xml")
            val rows = DocumentBuilderFactory.newInstance().newDocumentBuilder().parse(file).getElementsByTagName("string")
            val templates = (0 until rows.length).map(rows::item).associate {
                it.attributes.getNamedItem("name").nodeValue to it.textContent
            }
            val expected = if (locale == "values") listOf("Понравилось: Protect", "Понравилось: Protect и DM 90",
                "Понравилось: Protect, DM 90 и другим") else listOf("liked by Protect", "liked by Protect and DM 90",
                "liked by Protect, DM 90 and others")
            for (count in 1..4) {
                val suffix = listOf("", "_two", "_others")[minOf(count, 3) - 1]
                val line = formatLikedBy(templates.getValue("track_liked_by$suffix"), users.take(count))
                assertEquals(expected[minOf(count, 3) - 1], line.text)
                assertTrue(line.spanStyles.all { it.item.fontWeight == FontWeight.Bold })
                assertEquals("Protect", line.spanStyles.first().let { line.text.substring(it.start, it.end) })
            }
        }
        val tricky = users.first().copy(name = "%2\$s <b>name</b>")
        assertEquals("liked by ${tricky.name}", formatLikedBy("liked by %1\$s", listOf(tricky)).text)
    }
}
