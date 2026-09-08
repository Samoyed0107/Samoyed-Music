package com.wenking.samoyedmusic.feature.settings

import com.wenking.samoyedmusic.feature.account.session.AccountCapability
import com.wenking.samoyedmusic.feature.account.session.LoginOrigin
import com.wenking.samoyedmusic.feature.account.session.LoginRequest
import java.io.File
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

    @Test fun productionUi_keepsDisclosureAndHonestStatesWithoutManualStateInjectors() {
        val source = File("src/main/java/com/wenking/samoyedmusic/feature/settings/MessageCenter.kt").readText()

        assertFalse(source.contains("清空演示内容"))
        assertFalse(source.contains("恢复演示内容"))
        assertTrue(source.contains("text = \"演示内容\""))
        assertTrue(source.contains("Text(\"暂无消息\""))
        assertTrue(source.contains("Text(\"当前没有可展示的消息。\""))
        assertTrue(source.contains("MessageLoggedOut(onLogin)"))
        assertTrue(source.contains("fun MessageDetailScreen("))
        assertTrue(source.contains("state.messages.isEmpty() -> MessageEmpty()"))
    }
}
