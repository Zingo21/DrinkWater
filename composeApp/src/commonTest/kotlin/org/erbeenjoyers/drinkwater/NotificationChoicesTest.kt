package org.erbeenjoyers.drinkwater

import com.russhwolf.settings.MapSettings
import org.erbeenjoyers.drinkwater.api.DrinkDto
import org.erbeenjoyers.drinkwater.api.FriendRequestDto
import org.erbeenjoyers.drinkwater.api.NotificationChoices
import org.erbeenjoyers.drinkwater.api.Notification
import org.erbeenjoyers.drinkwater.api.UserDto
import org.erbeenjoyers.drinkwater.api.kind
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotEquals

class NotificationChoicesTest {
    private val anna = UserDto(1, "anna")
    private val me = UserDto(2, "me")

    @Test
    fun `everything comes until turned off, and the choices are kept`() {
        val settings = MapSettings()
        assertEquals(NotificationChoices(), ReminderStore(settings).loadNotificationChoices())
        val choices = NotificationChoices(friendDrinks = false, nudges = false)
        ReminderStore(settings).saveNotificationChoices(choices)
        assertEquals(choices, ReminderStore(settings).loadNotificationChoices())
    }

    @Test
    fun `each notification falls under its switch, and friend requests under none`() {
        val quiet = NotificationChoices(friendDrinks = false, friendGoals = false, nudges = false, weeklySummary = false)
        val all = listOf(
            Notification.FriendReachedGoal(anna, 2000),
            Notification.FriendStreak(anna, 7),
            Notification.Nudge(anna),
            Notification.Cheers(anna, DrinkDto(1, "Vatten"), 250),
            Notification.FriendRequestReceived(FriendRequestDto(1, anna, me, 0)),
            Notification.FriendRequestAccepted(anna),
            Notification.InviteAccepted(anna),
        )
        assertEquals(
            listOf(false, false, false, false, true, true, true),
            all.map { quiet.wants(it.kind) },
        )
        assertNotEquals(quiet.wants(Notification.Nudge(anna).kind), NotificationChoices().wants(Notification.Nudge(anna).kind))
    }
}
