package cumulo.ui

import androidx.annotation.DrawableRes
import app.cumulo.mobile.R

enum class Destination(
    val label: String,
    @DrawableRes val icon: Int,
) {
    SCHEDULE("日程", R.drawable.ic_nav_schedule),
    HABIT("习惯", R.drawable.ic_nav_habit),
    PLAN("计划", R.drawable.ic_nav_plan),
    SETTINGS("设置", R.drawable.ic_nav_settings),
    ;

    companion object {
        val DEFAULT: Destination = SCHEDULE
    }
}
