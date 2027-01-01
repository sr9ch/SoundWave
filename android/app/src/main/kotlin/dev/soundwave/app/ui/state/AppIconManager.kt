package dev.soundwave.app.ui.state

import android.content.ComponentName
import android.content.Context
import android.content.pm.PackageManager
import androidx.annotation.StringRes
import dev.soundwave.app.MainActivity
import dev.soundwave.app.R

enum class AppIcon(val aliasSuffix: String, val drawable: Int, @get:StringRes val label: Int) {
    DEFAULT("Default", R.mipmap.ic_launcher, R.string.app_name),
    VANTABLACK("Vantablack", R.mipmap.ic_launcher_vantablack, R.string.theme_vantablack),
    VANTAWHITE("Vantawhite", R.mipmap.ic_launcher_vantawhite, R.string.theme_vantawhite),
    WHITE("White", R.mipmap.ic_launcher_white, R.string.theme_white),
    GRUVBOX("Gruvbox", R.mipmap.ic_launcher_gruvbox, R.string.theme_gruvbox_dark),
    GRUVBOX_LIGHT("GruvboxLight", R.mipmap.ic_launcher_gruvbox_light, R.string.theme_gruvbox_light),
    CATPPUCCIN("Catppuccin", R.mipmap.ic_launcher_catppuccin, R.string.icon_catppuccin),
    TOKYO_NIGHT("TokyoNight", R.mipmap.ic_launcher_tokyo_night, R.string.theme_tokyo_night),
    NORD("Nord", R.mipmap.ic_launcher_nord, R.string.theme_nord),
    DRACULA("Dracula", R.mipmap.ic_launcher_dracula, R.string.theme_dracula),
    ROSE_PINE("RosePine", R.mipmap.ic_launcher_rose_pine, R.string.theme_rose_pine),
    BLUE("Blue", R.mipmap.ic_launcher_blue, R.string.blue),
    SAGE("Sage", R.mipmap.ic_launcher_sage, R.string.sage),
    ROSE("Rose", R.mipmap.ic_launcher_rose, R.string.rose),
}

internal object AppIconManager {
    // The debug application ID has a suffix, but the alias class names do not.
    fun component(context: Context, alias: AppIcon): ComponentName =
        ComponentName(context, MainActivity::class.java.name + alias.aliasSuffix)

    fun current(context: Context): AppIcon {
        val pm = context.packageManager
        for (alias in AppIcon.entries) {
            when (pm.getComponentEnabledSetting(component(context, alias))) {
                PackageManager.COMPONENT_ENABLED_STATE_ENABLED -> return alias
                PackageManager.COMPONENT_ENABLED_STATE_DEFAULT -> if (alias == AppIcon.DEFAULT) return alias
            }
        }
        return AppIcon.DEFAULT
    }

    @Synchronized
    fun apply(context: Context, icon: AppIcon) {
        val pm = context.packageManager
        switchTo(icon, isEnabled = { alias ->
            when (pm.getComponentEnabledSetting(component(context, alias))) {
                PackageManager.COMPONENT_ENABLED_STATE_DEFAULT -> alias == AppIcon.DEFAULT
                PackageManager.COMPONENT_ENABLED_STATE_ENABLED -> true
                else -> false
            }
        }) { alias, enabled ->
            pm.setComponentEnabledSetting(
                component(context, alias),
                if (enabled) PackageManager.COMPONENT_ENABLED_STATE_ENABLED else PackageManager.COMPONENT_ENABLED_STATE_DISABLED,
                PackageManager.DONT_KILL_APP,
            )
        }
    }

    internal fun switchTo(icon: AppIcon, isEnabled: (AppIcon) -> Boolean, setEnabled: (AppIcon, Boolean) -> Unit) {
        // If enabling fails, no existing launcher entry has been touched. Also clean up
        // duplicate entries if the previous switch was interrupted between the two writes.
        if (!isEnabled(icon)) {
            setEnabled(icon, true)
            check(isEnabled(icon)) { "Launcher did not enable $icon" }
        }
        for (other in AppIcon.entries) {
            if (other != icon && isEnabled(other)) setEnabled(other, false)
        }
    }
}
