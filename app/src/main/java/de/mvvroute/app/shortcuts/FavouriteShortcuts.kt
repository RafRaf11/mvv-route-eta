package de.mvvroute.app.shortcuts

import android.content.Context
import android.content.Intent
import androidx.core.content.pm.ShortcutInfoCompat
import androidx.core.content.pm.ShortcutManagerCompat
import androidx.core.graphics.drawable.IconCompat
import de.mvvroute.app.MainActivity
import de.mvvroute.app.R
import de.mvvroute.app.domain.model.PreferredRoute

/** What a shortcut for a favourite shows; kept apart from Android so the choice can be tested. */
data class ShortcutSpec(val id: String, val shortLabel: String, val longLabel: String, val routeId: Long, val rank: Int)

/**
 * Long-press the app icon: one shortcut per favourite (★), in list order, each opening that
 * route's estimate. Rebuilt whenever the routes change, so renames, pins and deletions follow.
 */
object FavouriteShortcuts {
    /** Launchers show four or five; four keeps the order predictable. */
    const val MAX = 4
    private const val SHORT_LABEL_LENGTH = 25

    /** The favourites to offer, first ones first, as the list shows them. */
    fun specs(routes: List<PreferredRoute>, max: Int = MAX): List<ShortcutSpec> =
        routes.filter { it.pinned }.take(max).mapIndexed { index, route ->
            ShortcutSpec(
                id = "route-${route.id}",
                shortLabel = route.name.take(SHORT_LABEL_LENGTH),
                longLabel = route.name,
                routeId = route.id,
                rank = index,
            )
        }

    fun update(context: Context, routes: List<PreferredRoute>) {
        val max = minOf(MAX, ShortcutManagerCompat.getMaxShortcutCountPerActivity(context).takeIf { it > 0 } ?: MAX)
        val icon = IconCompat.createWithResource(context, R.drawable.ic_shortcut_route)
        val shortcuts = specs(routes, max).map { spec ->
            ShortcutInfoCompat.Builder(context, spec.id)
                .setShortLabel(spec.shortLabel)
                .setLongLabel(spec.longLabel)
                .setIcon(icon)
                .setRank(spec.rank)
                // Shortcut intents need an action.
                .setIntent(MainActivity.openRouteIntent(context, spec.routeId).setAction(Intent.ACTION_VIEW))
                .build()
        }
        runCatching { ShortcutManagerCompat.setDynamicShortcuts(context, shortcuts) }
    }
}
