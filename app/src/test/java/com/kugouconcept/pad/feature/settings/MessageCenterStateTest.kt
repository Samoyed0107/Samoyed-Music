package com.kugouconcept.pad.feature.settings

import com.kugouconcept.pad.feature.account.session.AccountCapability
import com.kugouconcept.pad.feature.account.session.LoginOrigin
import com.kugouconcept.pad.feature.account.session.LoginRequest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class MessageCenterStateTest {
    @Test fun deterministicList_detail_read_empty_andRestoreAreReachable() {
        val state = Stage1MessageCenterState()
        val first = state.messages.first()
        assertFalse(first.isRead)
        assertEquals(first, state.message(first.id))
        state.markRead(first.id)
        assertTrue(requireNotNull(state.message(first.id)).isRead)
        state.clearDemoContent()
        assertTrue(state.messages.isEmpty())
        assertNull(state.message(first.id))
        state.restoreDemoContent()
        assertTrue(state.messages.isNotEmpty())
    }

    @Test fun messageLoginRequest_isSettingsScopedAndTyped() {
        val request = LoginRequest(LoginOrigin.Settings, AccountCapability.MessageCenter)
        assertEquals(LoginOrigin.Settings, request.origin)
        assertEquals(AccountCapability.MessageCenter, request.intendedCapability)
    }
}
