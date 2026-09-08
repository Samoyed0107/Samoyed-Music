package com.wenking.samoyedmusic.core.navigation

import androidx.navigation.NavHostController
import com.wenking.samoyedmusic.feature.account.session.AccountCapability
import com.wenking.samoyedmusic.feature.account.session.LoginRequest

internal fun destinationAfterLogin(request: LoginRequest): AppDestination =
    when (request.intendedCapability) {
        AccountCapability.Favorites -> AppDestination.Favorites
        AccountCapability.PrivateMusicCloud -> AppDestination.PrivateMusicCloud
        AccountCapability.ListeningRank -> AppDestination.ListeningRank
        AccountCapability.Profile -> AppDestination.Profile
        AccountCapability.MessageCenter -> AppDestination.MessageCenter
        AccountCapability.AccountSettings -> AppDestination.SettingsAccount
        AccountCapability.AccountOverview,
        AccountCapability.SyncedPlaylists,
        -> AppDestination.Library
    }

internal fun NavHostController.restoreAfterLogin(request: LoginRequest?) {
    if (request == null) {
        navigateUp()
        return
    }

    popBackStack(AppDestination.Login.route, inclusive = true)
    val destination = destinationAfterLogin(request)
    if (destination.isTopLevel) {
        navigateToTopLevel(destination)
    } else {
        navigate(destination.route) {
            launchSingleTop = true
        }
    }
}
