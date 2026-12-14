package si.tianze.dotvoice

import java.io.File
import javax.xml.parsers.DocumentBuilderFactory
import org.junit.Assert.assertEquals
import org.junit.Before
import org.junit.Test

// Local JVM tests have R IDs but no Android Resources implementation.
abstract class LocalizedTest {
    protected fun strings(folder: String): Map<Int, String> {
        val xml = DocumentBuilderFactory.newInstance().newDocumentBuilder()
            .parse(File("src/main/res/$folder/strings.xml"))
        val nodes = xml.getElementsByTagName("string")
        return (0 until nodes.length).associate {
            val node = nodes.item(it)
            val key = node.attributes.getNamedItem("name").nodeValue
            R.string::class.java.getField(key).getInt(null) to node.textContent
        }
    }

    @Before
    fun loadChinese() {
        stringLookup = strings("values-zh")::getValue
    }
}

class AppLanguageTest : LocalizedTest() {
    @Test
    fun systemUsesChineseOnlyForChineseLocales() {
        assertEquals(AppLanguage.CHINESE, AppLanguage.SYSTEM.resolve("zh"))
        assertEquals(AppLanguage.ENGLISH, AppLanguage.SYSTEM.resolve("en"))
        assertEquals(AppLanguage.ENGLISH, AppLanguage.SYSTEM.resolve("fr"))
        assertEquals(AppLanguage.ENGLISH, AppLanguage.ENGLISH.resolve("zh"))
        assertEquals(AppLanguage.CHINESE, AppLanguage.CHINESE.resolve("en"))
    }

    @Test
    fun translationsCoverTheSameStringsAndFormatArguments() {
        val en = strings("values")
        val zh = strings("values-zh")
        assertEquals(zh.keys, en.keys)
        val placeholder = Regex("""%\d+\$[sd]""")
        fun formats(value: String) = placeholder.findAll(value).map { it.value }.sorted().toList()
        en.forEach { (id, value) -> assertEquals(value, formats(zh.getValue(id)), formats(value)) }
    }

    @Test
    fun existingCallAndOptionsUseNewLanguage() {
        val state = CallUiState(CallPhase.LISTENING)
        assertEquals("可以说话了", state.statusTitle)
        assertEquals("自动", IslandSize.AUTO.title)
        stringLookup = strings("values")::getValue
        assertEquals("Go ahead and speak", state.statusTitle)
        assertEquals("Auto", IslandSize.AUTO.title)
        assertEquals("Authorization failed (HTTP 403).", appText(R.string.auth_http, 403))
    }
}
