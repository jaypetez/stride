package org.stride.core.designsystem.icon

import androidx.annotation.DrawableRes
import androidx.compose.foundation.Image
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.vectorResource
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import org.stride.core.designsystem.R

/**
 * Stride's icon set: Phosphor (MIT) vector drawables generated from the brand kit by
 * `scripts/brand-android.mjs`. Prefer these over Material icons, which remain only as a
 * fallback for glyphs the kit does not have. An enum, not composables, so non-UI code
 * (e.g. the navigation destinations) can name an icon.
 */
enum class StrideIcon(@DrawableRes val res: Int) {
    Bed(R.drawable.ph_bed),
    Calendar(R.drawable.ph_calendar),
    CalendarFill(R.drawable.ph_calendar_fill),
    ChartLineUp(R.drawable.ph_chart_line_up),
    Fire(R.drawable.ph_fire),
    FlagCheckered(R.drawable.ph_flag_checkered),
    FlagPennant(R.drawable.ph_flag_pennant),
    Gauge(R.drawable.ph_gauge),
    Heartbeat(R.drawable.ph_heartbeat),
    HeartbeatFill(R.drawable.ph_heartbeat_fill),
    HourglassMedium(R.drawable.ph_hourglass_medium),
    Lightning(R.drawable.ph_lightning),
    Medal(R.drawable.ph_medal),
    Moon(R.drawable.ph_moon),
    Mountains(R.drawable.ph_mountains),
    Path(R.drawable.ph_path),
    Pulse(R.drawable.ph_pulse),
    Repeat(R.drawable.ph_repeat),
    RoadHorizon(R.drawable.ph_road_horizon),
    Ruler(R.drawable.ph_ruler),
    Run(R.drawable.ph_person_simple_run),
    RunFill(R.drawable.ph_person_simple_run_fill),
    Sneaker(R.drawable.ph_sneaker),
    SneakerMove(R.drawable.ph_sneaker_move),
    Steps(R.drawable.ph_steps),
    Sun(R.drawable.ph_sun),
    SunFill(R.drawable.ph_sun_fill),
    Target(R.drawable.ph_target),
    Thermometer(R.drawable.ph_thermometer),
    Timer(R.drawable.ph_timer),
    Trophy(R.drawable.ph_trophy),
    User(R.drawable.ph_user),
    UserFill(R.drawable.ph_user_fill),
    Watch(R.drawable.ph_watch),
    WaveSine(R.drawable.ph_wave_sine)
}

/** The icon as an [ImageVector], for `Icon(imageVector = …)` and buttons that take one. */
val StrideIcon.vector: ImageVector
    @Composable get() = ImageVector.vectorResource(res)

/**
 * Full-colour Fluent Emoji (MIT) illustrations for empty and onboarding states, rendered to
 * PNG from the brand kit by `scripts/brand-android.mjs`.
 */
enum class StrideArt(@DrawableRes val res: Int) {
    PersonRunning(R.drawable.art_person_running),
    RunningShoe(R.drawable.art_running_shoe),
    Trophy(R.drawable.art_trophy),
    Fire(R.drawable.art_fire),
    SportsMedal(R.drawable.art_sports_medal)
}

/** A decorative illustration: hidden from TalkBack, since the text beside it says the same. */
@Composable
fun StrideArtImage(art: StrideArt, modifier: Modifier = Modifier, size: Dp = 96.dp) {
    Image(painter = painterResource(art.res), contentDescription = null, modifier = modifier.size(size))
}
