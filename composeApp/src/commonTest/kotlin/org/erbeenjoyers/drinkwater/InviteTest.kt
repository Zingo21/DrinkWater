package org.erbeenjoyers.drinkwater

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

class InviteTest {
    @Test
    fun `an invite link carries the code in the fragment of the invite path`() {
        assertEquals("https://drinkwater.example.com/invite#abc", inviteLink("https://drinkwater.example.com", "abc"))
        assertEquals("https://drinkwater.example.com/invite#abc", inviteLink("https://drinkwater.example.com/", "abc"))
    }

    @Test
    fun `the apps find the code in the link they were opened with`() {
        assertEquals("abc", inviteCodeFromLink("/invite", "#abc"))
        assertEquals("abc", inviteCodeFromLink("/invite", "abc"))
        assertEquals("abc", inviteCodeFromLink("/invite/", "abc"))
        assertNull(inviteCodeFromLink("/invite", ""))
        assertNull(inviteCodeFromLink("/invite", null))
        assertNull(inviteCodeFromLink("/", ""))
        assertNull(inviteCodeFromLink("/", "#something-else"))
        assertNull(inviteCodeFromLink("/stats", "#abc"))
    }

    @Test
    fun `links shared before the invite path still work`() {
        assertEquals("abc", inviteCodeFromLink("/", "#invite=abc"))
        assertEquals("abc", inviteCodeFromLink("/", "invite=abc"))
        assertNull(inviteCodeFromLink("/", "#invite="))
    }
}
