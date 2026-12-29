package dev.soundwave.app.domain

import java.util.Locale

/** Only metadata editable by the owner. Never round-trip the entire /me response. */
data class ProfileFields(
    val username: String,
    val description: String = "",
    val city: String = "",
    val countryCode: String = "",
    val firstName: String = "",
    val lastName: String = "",
) {
    val valid: Boolean get() = username.isNotBlank() && username.length <= 50 &&
        city.length <= 35 && firstName.length <= 35 && lastName.length <= 35 &&
        (countryCode.isEmpty() || countryCode in countries)

    /** Only the four visible fields can enter a patch. Never normalize untouched server values. */
    fun applyEdits(draft: ProfileFields) = copy(
        username = if (draft.username == username) username else draft.username.trim(),
        city = if (draft.city == city) city else draft.city.trim(),
        description = if (draft.description == description) description else draft.description.trim(),
        countryCode = draft.countryCode,
    )

    companion object {
        val countries: Set<String> = Locale.getISOCountries().toSet()
    }
}

data class EditableProfile(val artist: ArtistSummary, val fields: ProfileFields)

/** Photo uploads and metadata edits are two distinct, explicitly confirmed transactions. */
sealed interface ProfileChange {
    data class Metadata(val fields: ProfileFields) : ProfileChange
    class Avatar(val jpeg: ByteArray) : ProfileChange
}
