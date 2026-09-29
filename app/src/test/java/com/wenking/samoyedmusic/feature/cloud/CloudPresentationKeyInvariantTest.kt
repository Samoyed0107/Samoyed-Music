package com.wenking.samoyedmusic.feature.cloud

import com.wenking.samoyedmusic.feature.account.auth.AccountIdentity
import com.wenking.samoyedmusic.feature.account.auth.AccountProvider
import com.wenking.samoyedmusic.feature.cloud.provider.CloudMembershipId
import java.io.File
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class CloudPresentationKeyInvariantTest {
    @Test
    fun sameMembershipIdentityProducesSamePresentationKey() {
        val membershipId = membership("native-user", "provider-kv")

        assertEquals(
            cloudMembershipPresentationKey(membershipId),
            cloudMembershipPresentationKey(membershipId.copy()),
        )
    }

    @Test
    fun providerKvIdParticipatesInPresentationIdentity() {
        assertNotEquals(
            cloudMembershipPresentationKey(membership("native-user", "provider-kv-a")),
            cloudMembershipPresentationKey(membership("native-user", "provider-kv-b")),
        )
    }

    @Test
    fun nativeUserIdParticipatesInPresentationIdentity() {
        assertNotEquals(
            cloudMembershipPresentationKey(membership("native-user-a", "provider-kv")),
            cloudMembershipPresentationKey(membership("native-user-b", "provider-kv")),
        )
    }

    @Test
    fun currentProviderIsStructurallyEncodedInPresentationKey() {
        val membershipId = membership("native-user", "provider-kv")

        assertEquals(
            "cloud-membership:v1|5:KUGOU|11:native-user|11:provider-kv",
            cloudMembershipPresentationKey(membershipId),
        )
    }

    @Test
    fun presentationKeyIsNonEmptyAndUnambiguousForDelimiterLikeFieldValues() {
        val first = membership("native|provider-kv", "value")
        val second = membership("native", "provider-kv|value")

        assertTrue(cloudMembershipPresentationKey(first).isNotEmpty())
        assertTrue(cloudMembershipPresentationKey(second).isNotEmpty())
        assertNotEquals(
            cloudMembershipPresentationKey(first),
            cloudMembershipPresentationKey(second),
        )
    }

    @Test
    fun presentationKeyIsStableAcrossReorderAndFiltering() {
        val original = listOf(
            membership("native-a", "kv-1"),
            membership("native-a", "kv-2"),
            membership("native-b", "kv-1"),
        )
        val expected = original.associateWith(::cloudMembershipPresentationKey)
        val reorderedAndFiltered = listOf(original[2], original[0])

        reorderedAndFiltered.forEach { membershipId ->
            assertEquals(expected.getValue(membershipId), cloudMembershipPresentationKey(membershipId))
        }
    }

    @Test
    fun derivingPresentationKeyDoesNotChangeCloudMembershipDomainIdentity() {
        val membershipId = membership("native-user", "provider-kv")
        val original = membershipId.copy()

        cloudMembershipPresentationKey(membershipId)

        assertEquals(original, membershipId)
        assertEquals(AccountProvider.KUGOU, membershipId.accountIdentity.provider)
        assertEquals("native-user", membershipId.accountIdentity.nativeUserId)
        assertEquals("provider-kv", membershipId.providerKvId)
    }

    @Test
    fun cloudLazyRowsUseSharedPresentationKeyInsteadOfMembershipDomainObject() {
        val screens = File("src/main/java").walkTopDown()
            .filter { it.isFile && it.name == "CloudScreens.kt" }
            .map(File::readText)
            .single()
        val directDomainKey = Regex(
            """key\s*=\s*\{\s*_,\s*item\s*->\s*item\.membershipId\s*}""",
        )
        val sharedPresentationKey = Regex(
            """key\s*=\s*\{\s*_,\s*item\s*->\s*cloudMembershipPresentationKey\(item\.membershipId\)\s*}""",
        )

        assertFalse(directDomainKey.containsMatchIn(screens))
        assertEquals(2, sharedPresentationKey.findAll(screens).count())
        assertTrue(screens.contains("CollectionSelectionState<CloudMembershipId>()"))
        assertTrue(screens.contains("remember(item.membershipId)"))
    }

    private fun membership(nativeUserId: String, providerKvId: String): CloudMembershipId =
        CloudMembershipId(
            accountIdentity = AccountIdentity(AccountProvider.KUGOU, nativeUserId),
            providerKvId = providerKvId,
        )
}
