package ru.school.schedulewidget

import androidx.annotation.ColorRes
import androidx.annotation.DrawableRes
import androidx.annotation.StringRes

/**
 * Ready-made colour themes for the home-screen widget.
 *
 * RemoteViews cannot tint arbitrary drawables, so every theme ships its own
 * small set of shape drawables. Colours are resolved from resources.
 */
enum class WidgetTheme(
    val key: String,
    @StringRes val titleRes: Int,
    @DrawableRes val rootBackground: Int,
    @DrawableRes val rowBackground: Int,
    @DrawableRes val currentRowBackground: Int,
    @DrawableRes val iconBackground: Int,
    @DrawableRes val refreshIcon: Int,
    @ColorRes val textColor: Int,
    @ColorRes val mutedColor: Int,
    @ColorRes val accentColor: Int,
    @ColorRes val currentTextColor: Int,
    @ColorRes val remainingColor: Int,
    @ColorRes val countdownColor: Int
) {
    DARK(
        key = "dark",
        titleRes = R.string.theme_dark,
        rootBackground = R.drawable.widget_bg_dark,
        rowBackground = R.drawable.widget_row_dark,
        currentRowBackground = R.drawable.widget_row_current_dark,
        iconBackground = R.drawable.widget_icon_bg_dark,
        refreshIcon = R.drawable.ic_refresh_light,
        textColor = R.color.theme_dark_text,
        mutedColor = R.color.theme_dark_muted,
        accentColor = R.color.theme_dark_accent,
        currentTextColor = R.color.theme_dark_current_text,
        remainingColor = R.color.theme_dark_remaining,
        countdownColor = R.color.theme_dark_countdown
    ),
    LIGHT(
        key = "light",
        titleRes = R.string.theme_light,
        rootBackground = R.drawable.widget_bg_light,
        rowBackground = R.drawable.widget_row_light,
        currentRowBackground = R.drawable.widget_row_current_light,
        iconBackground = R.drawable.widget_icon_bg_light,
        refreshIcon = R.drawable.ic_refresh_dark,
        textColor = R.color.theme_light_text,
        mutedColor = R.color.theme_light_muted,
        accentColor = R.color.theme_light_accent,
        currentTextColor = R.color.theme_light_current_text,
        remainingColor = R.color.theme_light_remaining,
        countdownColor = R.color.theme_light_countdown
    ),
    BLUE(
        key = "blue",
        titleRes = R.string.theme_blue,
        rootBackground = R.drawable.widget_bg_blue,
        rowBackground = R.drawable.widget_row_blue,
        currentRowBackground = R.drawable.widget_row_current_blue,
        iconBackground = R.drawable.widget_icon_bg_blue,
        refreshIcon = R.drawable.ic_refresh_light,
        textColor = R.color.theme_blue_text,
        mutedColor = R.color.theme_blue_muted,
        accentColor = R.color.theme_blue_accent,
        currentTextColor = R.color.theme_blue_current_text,
        remainingColor = R.color.theme_blue_remaining,
        countdownColor = R.color.theme_blue_countdown
    ),
    GREEN(
        key = "green",
        titleRes = R.string.theme_green,
        rootBackground = R.drawable.widget_bg_green,
        rowBackground = R.drawable.widget_row_green,
        currentRowBackground = R.drawable.widget_row_current_green,
        iconBackground = R.drawable.widget_icon_bg_green,
        refreshIcon = R.drawable.ic_refresh_light,
        textColor = R.color.theme_green_text,
        mutedColor = R.color.theme_green_muted,
        accentColor = R.color.theme_green_accent,
        currentTextColor = R.color.theme_green_current_text,
        remainingColor = R.color.theme_green_remaining,
        countdownColor = R.color.theme_green_countdown
    ),
    PURPLE(
        key = "purple",
        titleRes = R.string.theme_purple,
        rootBackground = R.drawable.widget_bg_purple,
        rowBackground = R.drawable.widget_row_purple,
        currentRowBackground = R.drawable.widget_row_current_purple,
        iconBackground = R.drawable.widget_icon_bg_purple,
        refreshIcon = R.drawable.ic_refresh_light,
        textColor = R.color.theme_purple_text,
        mutedColor = R.color.theme_purple_muted,
        accentColor = R.color.theme_purple_accent,
        currentTextColor = R.color.theme_purple_current_text,
        remainingColor = R.color.theme_purple_remaining,
        countdownColor = R.color.theme_purple_countdown
    ),
    ORANGE(
        key = "orange",
        titleRes = R.string.theme_orange,
        rootBackground = R.drawable.widget_bg_orange,
        rowBackground = R.drawable.widget_row_orange,
        currentRowBackground = R.drawable.widget_row_current_orange,
        iconBackground = R.drawable.widget_icon_bg_orange,
        refreshIcon = R.drawable.ic_refresh_light,
        textColor = R.color.theme_orange_text,
        mutedColor = R.color.theme_orange_muted,
        accentColor = R.color.theme_orange_accent,
        currentTextColor = R.color.theme_orange_current_text,
        remainingColor = R.color.theme_orange_remaining,
        countdownColor = R.color.theme_orange_countdown
    ),
    GLASS(
        key = "glass",
        titleRes = R.string.theme_glass,
        rootBackground = R.drawable.widget_bg_glass,
        rowBackground = R.drawable.widget_row_glass,
        currentRowBackground = R.drawable.widget_row_current_glass,
        iconBackground = R.drawable.widget_icon_bg_glass,
        refreshIcon = R.drawable.ic_refresh_light,
        textColor = R.color.theme_glass_text,
        mutedColor = R.color.theme_glass_muted,
        accentColor = R.color.theme_glass_accent,
        currentTextColor = R.color.theme_glass_current_text,
        remainingColor = R.color.theme_glass_remaining,
        countdownColor = R.color.theme_glass_countdown
    );

    companion object {
        fun fromKey(key: String?): WidgetTheme =
            entries.firstOrNull { it.key == key } ?: DARK
    }
}
