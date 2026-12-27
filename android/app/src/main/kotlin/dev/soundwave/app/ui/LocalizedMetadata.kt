package dev.soundwave.app.ui

import android.content.res.Resources
import androidx.compose.runtime.Composable
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import dev.soundwave.app.R
import dev.soundwave.app.domain.Playlist
import dev.soundwave.app.domain.TimedComment
import java.time.Duration
import java.time.Instant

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
