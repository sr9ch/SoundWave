package dev.soundwave.app.ui.state

import androidx.annotation.StringRes
import dev.soundwave.app.R
import dev.soundwave.app.data.ProfileReadDenied
import dev.soundwave.app.data.SoundCloudStatusException
import dev.soundwave.app.data.UnconfirmedProfile
import dev.soundwave.app.domain.EditableProfile
import java.io.IOException

/** Null profile with no error means the owner check is in progress. */
data class ProfileEditorState(
    val profile: EditableProfile? = null,
    val saving: Boolean = false,
    @get:StringRes val error: Int? = null,
)

@StringRes
internal fun Exception.profileError(saving: Boolean): Int = when (this) {
    is ProfileReadDenied -> R.string.profile_read_denied
    is SoundCloudStatusException -> when (status) {
        401 -> R.string.profile_auth_error
        403 -> when {
            captcha -> R.string.notice_captcha
            saving -> R.string.profile_forbidden
            else -> R.string.profile_read_denied
        }
        400, 422 -> R.string.profile_invalid
        404, 405 -> R.string.profile_unavailable
        429 -> R.string.notice_too_many
        else -> R.string.profile_unconfirmed
    }
    is UnconfirmedProfile -> R.string.profile_unconfirmed
    is UnsupportedOperationException -> R.string.profile_unavailable
    is IOException -> if (saving) R.string.notice_check_later else R.string.notice_no_network
    else -> if (saving) R.string.profile_unconfirmed else R.string.notice_profile_failed
}
