package dev.soundwave.app.ui

import android.content.res.Resources
import androidx.compose.runtime.Composable
import androidx.compose.ui.platform.LocalResources
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import dev.soundwave.app.R
import dev.soundwave.app.domain.Playlist
import dev.soundwave.app.domain.TimedComment
import dev.soundwave.app.domain.Track
import dev.soundwave.app.domain.TrackRestriction
import dev.soundwave.app.domain.formatCompactCount
import java.time.Duration
import java.time.Instant

internal val Track.placeholderTitle: Int
    get() = if (restriction == TrackRestriction.MISSING) R.string.missing_track else R.string.untitled_track

@Composable
internal fun Track.displayTitle(): String = title.ifBlank { stringResource(placeholderTitle) }

@Composable
internal fun Track.displayArtist(): String = artist.ifBlank { stringResource(R.string.unknown_artist) }

@Composable
internal fun Playlist.displayTitle(): String = title.ifBlank { stringResource(R.string.untitled_playlist) }

internal fun Resources.speedLabel(speed: Float) = "%.2f×".format(configuration.locales[0], speed)
internal fun Resources.gainLabel(db: Float) = "%+.1f".format(configuration.locales[0], db)

// The catalog stores compact counts in a locale-independent format, e.g. 1.5K.
@Composable
internal fun String.displayCount(): String =
    if (LocalResources.current.configuration.locales[0].language == "ru") replace('.', ',') else this

@Composable
internal fun displayCount(count: Long): String = formatCompactCount(count).displayCount()

@Composable
internal fun Playlist.displaySubtitle(): String {
    val count = reportedTrackCount ?: return subtitle
    return pluralStringResource(R.plurals.tracks, count, count)
}

@Composable
internal fun TimedComment.displayAuthor(): String = author.ifEmpty { stringResource(R.string.you) }

internal fun Resources.timeAgo(created: Instant?, now: Instant = Instant.now()): String {
    if (created == null) return getString(R.string.age_recent)
    val age = Duration.between(created, now)
    val days = age.toDays()
    return when {
        days >= 365 -> getString(R.string.age_years, days / 365)
        days >= 30 -> getString(R.string.age_months, days / 30)
        days >= 7 -> getString(R.string.age_weeks, days / 7)
        days >= 1 -> getString(R.string.age_days, days)
        age.toHours() >= 1 -> getString(R.string.age_hours, age.toHours())
        age.toMinutes() >= 1 -> getString(R.string.age_minutes, age.toMinutes())
        else -> getString(R.string.age_now)
    }
}
