package dev.soundwave.app.ui.screens

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalResources
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import dev.soundwave.app.R
import dev.soundwave.app.domain.ProfileFields
import dev.soundwave.app.ui.theme.*
import java.text.Collator
import java.util.Locale
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

internal data class CountryOption(val code: String, val name: String) {
    // Two Unicode regional indicators form the flag. Never send the label or flag to SoundCloud.
    val flag = buildString { code.forEach { appendCodePoint(0x1F1E6 + (it - 'A')) } }
}

private fun countryOption(code: String, locale: Locale): CountryOption {
    val name = Locale.Builder().setRegion(code).build().getDisplayCountry(locale)
    return CountryOption(code, name.ifBlank { code })
}

internal fun countryOptions(locale: Locale): List<CountryOption> {
    val collator = Collator.getInstance(locale)
    return ProfileFields.countries.map { countryOption(it, locale) }.sortedWith(compareBy(collator) { it.name })
}

@Composable
internal fun ProfileCountryField(code: String, enabled: Boolean, onSelect: (String) -> Unit) {
    val locale = LocalResources.current.configuration.locales[0]
    val country = remember(code, locale) { code.takeIf { it in ProfileFields.countries }?.let { countryOption(it, locale) } }
    var open by remember { mutableStateOf(false) }
    ProfileLink(R.string.country, Modifier.testTag("profile_country"), enabled, { open = true }) {
        CountryName(country)
    }
    if (open) {
        CountryPicker(code, locale, onBack = { open = false }) { selected ->
            open = false
            onSelect(selected)
        }
    }
}

@Composable
private fun CountryName(country: CountryOption?) {
    Row(verticalAlignment = Alignment.CenterVertically) {
        if (country != null) {
            Text(country.flag, Modifier.widthIn(min = 27.dp).padding(end = 6.dp).clearAndSetSemantics { }, fontSize = 17.sp)
        }
        Text(country?.name ?: stringResource(R.string.country_none), color = TextPrimary,
            style = MaterialTheme.typography.titleMedium, fontSize = 16.sp)
    }
}

@Composable
private fun CountryPicker(code: String, locale: Locale, onBack: () -> Unit, onSelect: (String) -> Unit) {
    val countries by produceState<List<CountryOption>?>(null, locale) {
        value = withContext(Dispatchers.Default) { countryOptions(locale) }
    }
    ProfilePage(R.string.country, onBack) {
        val options = countries
        if (options == null) {
            LinearProgressIndicator(Modifier.fillMaxWidth())
        } else {
            val initial = remember(options, code) { options.indexOfFirst { it.code == code } + 1 }
            LazyColumn(Modifier.fillMaxSize().testTag("country_list").selectableGroup(),
                state = rememberLazyListState(initialFirstVisibleItemIndex = initial)) {
                item(key = "") { CountryRow(null, code.isEmpty()) { onSelect("") } }
                items(options, key = { it.code }) { option ->
                    CountryRow(option, code == option.code) { onSelect(option.code) }
                }
            }
        }
    }
}

@Composable
private fun CountryRow(country: CountryOption?, selected: Boolean, onClick: () -> Unit) {
    Box(
        Modifier.fillMaxWidth().selectable(selected, role = Role.RadioButton, onClick = onClick)
            .heightIn(min = 56.dp).padding(horizontal = 16.dp, vertical = 10.dp),
        contentAlignment = Alignment.CenterStart,
    ) { CountryName(country) }
}
