package org.erbeenjoyers.drinkwater

import android.content.Context
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.glance.GlanceId
import androidx.glance.GlanceModifier
import androidx.glance.action.ActionParameters
import androidx.glance.action.actionStartActivity
import androidx.glance.action.clickable
import androidx.glance.appwidget.GlanceAppWidget
import androidx.glance.appwidget.GlanceAppWidgetReceiver
import androidx.glance.appwidget.LinearProgressIndicator
import androidx.glance.appwidget.action.ActionCallback
import androidx.glance.appwidget.action.actionRunCallback
import androidx.glance.appwidget.cornerRadius
import androidx.glance.appwidget.provideContent
import androidx.glance.background
import androidx.glance.color.ColorProvider
import androidx.glance.layout.Alignment
import androidx.glance.layout.Box
import androidx.glance.layout.Column
import androidx.glance.layout.Spacer
import androidx.glance.layout.fillMaxSize
import androidx.glance.layout.fillMaxWidth
import androidx.glance.layout.height
import androidx.glance.layout.padding
import androidx.glance.text.FontWeight
import androidx.glance.text.Text
import androidx.glance.text.TextAlign
import androidx.glance.text.TextStyle
import io.ktor.http.HttpStatusCode
import java.util.Locale
import kotlin.time.Clock
import kotlinx.coroutines.CancellationException
import kotlinx.datetime.TimeZone
import kotlinx.datetime.toLocalDateTime
import kotlinx.serialization.json.Json
import org.erbeenjoyers.drinkwater.api.DEFAULT_AMOUNT_ML
import org.erbeenjoyers.drinkwater.api.DrinkDto
import org.erbeenjoyers.drinkwater.api.Language
import org.erbeenjoyers.drinkwater.client.ApiError
import org.erbeenjoyers.drinkwater.client.DrinkWaterApi
import org.erbeenjoyers.drinkwater.reminders.nextReminder

/**
 * The home screen widget: today's water against the goal, and a button that logs a glass of water without opening
 * the app. It reads the app's own session and server, so it works once someone is logged in in the app. Android
 * updates it every half hour (res/xml/drink_widget_info.xml) and [MainActivity] whenever the app goes to the background.
 * Without a connection a glass goes into the app's [PendingDrinkStore], which the widget's next update, or the app,
 * sends.
 */
class DrinkWidget : GlanceAppWidget() {
    override suspend fun provideGlance(context: Context, id: GlanceId) {
        val state = WidgetSession.from(context)?.today() ?: WidgetState.LoggedOut
        provideContent { Content(context, state) }
    }
}

class DrinkWidgetReceiver : GlanceAppWidgetReceiver() {
    override val glanceAppWidget = DrinkWidget()
}

/** What the widget shows. [pending] is how many drinks wait to be sent. */
sealed interface WidgetState {
    data class Today(val todayMl: Int, val goalMl: Int, val pending: Int) : WidgetState

    data class Offline(val pending: Int) : WidgetState

    data object LoggedOut : WidgetState
}

/** The app's session and server, as the widget uses them; null when nobody is logged in. */
private class WidgetSession(context: Context) {
    private val settings = createSecureSettings(context)
    private val reminders = AndroidReminders(context)
    private val pendingDrinks = PendingDrinkStore(settings)
    private val session = SessionStore(settings).load()
    private val api = DrinkWaterApi(
        ServerConfig.forBuild(BuildConfig.DEBUG, BuildConfig.DEV_SERVER_URL, BuildConfig.RELEASE_SERVER_URL)
            .chosenUrl(ServerUrlStore(settings)),
        language = Language.of(Locale.getDefault().language),
    ).apply { token = session?.token }

    private val zone get() = TimeZone.currentSystemDefault()

    private fun pending(): List<PendingDrink> = pendingDrinks.load().filter { it.userId == session?.user?.id }

    /** Sends what waits first, so that the day the server counts is the whole day. */
    suspend fun today(): WidgetState = attempt {
        val userId = session?.user?.id ?: return@attempt WidgetState.LoggedOut
        pendingDrinks.send(api, userId).unauthorized?.let { throw it }
        val stats = api.stats(zone.id)
        // Known from now on, for a glass logged without a connection.
        waterDrink()
        val pending = pending()
        val today = Clock.System.now().toLocalDateTime(zone).date
        WidgetState.Today(stats.todayMl + pending.totalOn(today, zone), stats.goalMl, pending.size)
    }

    /**
     * Logs a glass of the server's first drink, water, and moves the next reminder as the app does. Without a
     * connection it waits in the app's [PendingDrinkStore].
     */
    suspend fun logWater(): WidgetState {
        val user = session?.user ?: return WidgetState.LoggedOut
        // Not known yet, and no server to ask: there is nothing to log it as.
        val water = waterDrink() ?: return WidgetState.Offline(pending().size)
        val clientId = newClientId()
        val now = Clock.System.now()
        try {
            api.logDrink(water.id, DEFAULT_AMOUNT_ML, zone.id, clientId = clientId)
        } catch (e: CancellationException) {
            throw e
        } catch (e: ApiError) {
            if (e.status == HttpStatusCode.Unauthorized) return WidgetState.LoggedOut
            return today()
        } catch (e: Exception) {
            pendingDrinks.save(
                pendingDrinks.load() + PendingDrink(clientId, user.id, water.id, water.name, DEFAULT_AMOUNT_ML, now.toEpochMilliseconds(), zone.id),
            )
        }
        val state = today()
        reminders.schedule(
            nextReminder(
                ReminderStore(settings).load(),
                now = now,
                lastDrinkAt = now,
                goalReached = state is WidgetState.Today && state.todayMl >= state.goalMl,
                zone = zone,
            ),
        )
        return state
    }

    /** The drink the button logs, remembered so that it can be logged without a connection. */
    private suspend fun waterDrink(): DrinkDto? {
        settings.getStringOrNull(WATER_DRINK)
            ?.let { runCatching { Json.decodeFromString(DrinkDto.serializer(), it) }.getOrNull() }
            ?.let { return it }
        return try {
            api.drinks().first().also { settings.putString(WATER_DRINK, Json.encodeToString(DrinkDto.serializer(), it)) }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            null
        }
    }

    private suspend fun attempt(block: suspend () -> WidgetState): WidgetState =
        try {
            block()
        } catch (e: CancellationException) {
            throw e
        } catch (e: ApiError) {
            // An expired session: the app logs out on its next start, and the widget says to log in.
            if (e.status == HttpStatusCode.Unauthorized) WidgetState.LoggedOut else WidgetState.Offline(pending().size)
        } catch (e: Exception) {
            WidgetState.Offline(pending().size)
        }

    companion object {
        private const val WATER_DRINK = "widget.waterDrink"

        fun from(context: Context): WidgetSession? = WidgetSession(context).takeIf { it.session != null }
    }
}

/** The "+ 250 ml" button. */
class LogWaterAction : ActionCallback {
    override suspend fun onAction(context: Context, glanceId: GlanceId, parameters: ActionParameters) {
        WidgetSession.from(context)?.logWater()
        DrinkWidget().update(context, glanceId)
    }
}

/** Tapping the widget's text while it is offline. */
class RefreshAction : ActionCallback {
    override suspend fun onAction(context: Context, glanceId: GlanceId, parameters: ActionParameters) {
        DrinkWidget().update(context, glanceId)
    }
}

// The app's palette (Theme.kt), light and dark. Glance draws with Android views, so not through MaterialTheme.
private val Water = ColorProvider(day = Color(0xFF1A73C9), night = Color(0xFF5AB0F5))
private val Shallow = ColorProvider(day = Color(0xFFD3E7F6), night = Color(0xFF1C3A4C))
private val Sheet = ColorProvider(day = Color(0xFFFFFFFF), night = Color(0xFF132630))
private val Ink = ColorProvider(day = Color(0xFF0F2E3A), night = Color(0xFFDCEAF0))
private val Muted = ColorProvider(day = Color(0xFF5A6F78), night = Color(0xFF9DB0B8))
private val OnWater = ColorProvider(day = Color(0xFFFFFFFF), night = Color(0xFF04233A))

@Composable
private fun Content(context: Context, state: WidgetState) {
    val openApp = actionStartActivity<MainActivity>()
    Column(
        modifier = GlanceModifier.fillMaxSize().background(Sheet).cornerRadius(24.dp).padding(14.dp).clickable(openApp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalAlignment = Alignment.Start,
    ) {
        when (state) {
            is WidgetState.Today -> {
                Text("${state.todayMl} ml", style = TextStyle(color = Ink, fontSize = 26.sp, fontWeight = FontWeight.Bold))
                Text(
                    if (state.pending > 0) {
                        context.resources.getQuantityString(R.plurals.widget_pending, state.pending, state.pending)
                    } else {
                        context.getString(R.string.widget_of_goal, state.goalMl)
                    },
                    style = TextStyle(color = Muted, fontSize = 13.sp),
                )
                Spacer(GlanceModifier.height(8.dp))
                LinearProgressIndicator(
                    progress = (state.todayMl.toFloat() / state.goalMl).coerceIn(0f, 1f),
                    modifier = GlanceModifier.fillMaxWidth().height(8.dp),
                    color = Water,
                    backgroundColor = Shallow,
                )
                Spacer(GlanceModifier.height(10.dp))
                LogWaterButton(context)
            }

            is WidgetState.Offline -> {
                Text(
                    context.getString(R.string.widget_unreachable),
                    style = TextStyle(color = Ink, fontSize = 14.sp),
                    modifier = GlanceModifier.clickable(actionRunCallback<RefreshAction>()),
                )
                if (state.pending > 0) {
                    Text(
                        context.resources.getQuantityString(R.plurals.widget_pending, state.pending, state.pending),
                        style = TextStyle(color = Muted, fontSize = 13.sp),
                    )
                }
                Spacer(GlanceModifier.height(10.dp))
                // Still works: the glass waits on the phone until there is a connection.
                LogWaterButton(context)
            }

            WidgetState.LoggedOut -> Text(
                context.getString(R.string.widget_log_in),
                style = TextStyle(color = Ink, fontSize = 14.sp),
            )
        }
    }
}

@Composable
private fun LogWaterButton(context: Context) {
    Box(
        modifier = GlanceModifier.fillMaxWidth().background(Water).cornerRadius(14.dp).padding(vertical = 8.dp)
            .clickable(actionRunCallback<LogWaterAction>()),
        contentAlignment = Alignment.Center,
    ) {
        Text(
            context.getString(R.string.widget_log_water, DEFAULT_AMOUNT_ML),
            style = TextStyle(color = OnWater, fontSize = 15.sp, fontWeight = FontWeight.Bold, textAlign = TextAlign.Center),
        )
    }
}
