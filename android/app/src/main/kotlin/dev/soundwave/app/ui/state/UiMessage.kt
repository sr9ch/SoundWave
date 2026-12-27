package dev.soundwave.app.ui.state

import android.content.res.Resources
import androidx.annotation.StringRes

/** Keep transient errors and their details translatable until they are actually displayed. */
data class UiMessage(@get:StringRes val id: Int, val args: List<Any> = emptyList()) {
    constructor(@StringRes id: Int, arg: Any, vararg other: Any) : this(id, listOf(arg, *other))

    fun resolve(resources: Resources): String {
        if (args.isEmpty()) return resources.getString(id)
        val values = args.map { if (it is UiMessage) it.resolve(resources) else it }
        return resources.getString(id, *values.toTypedArray())
    }
}
