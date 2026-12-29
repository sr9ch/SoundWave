package dev.soundwave.app.ui.screens

import dev.soundwave.app.domain.ProfileFields
import java.text.Collator
import java.util.Locale
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class CountryPickerTest {
    @Test fun listCoversEverySupportedCountryExactlyOnceInLocalAlphabeticalOrder() {
        for (locale in listOf(Locale.forLanguageTag("ru"), Locale.ENGLISH)) {
            val options = countryOptions(locale)
            assertEquals(ProfileFields.countries.size, options.size)
            assertEquals(ProfileFields.countries, options.map { it.code }.toSet())
            val order = Collator.getInstance(locale)
            assertTrue(options.zipWithNext().all { (a, b) -> order.compare(a.name, b.name) <= 0 })
        }
    }

    @Test fun countryLabelIsLocalizedButFlagAndCodeStayTheSame() {
        val ru = countryOptions(Locale.forLanguageTag("ru")).single { it.code == "NL" }
        val en = countryOptions(Locale.ENGLISH).single { it.code == "NL" }
        assertEquals("Нидерланды", ru.name)
        assertEquals("Netherlands", en.name)
        assertEquals("🇳🇱", ru.flag)
        assertEquals(ru.flag, en.flag)
    }
}
