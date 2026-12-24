package com.auvalys.music.feature.account.auvalys

import android.app.Activity
import android.app.Application
import android.content.Context
import android.os.Bundle
import com.auvalys.music.AppGraph
import com.auvalys.music.MainActivity
import com.auvalys.music.R
import com.auvalys.music.core.feature.Feature
import com.auvalys.music.core.feature.SettingsGroup
import com.auvalys.music.core.feature.SettingsPage
import com.auvalys.music.core.feature.settingsEntries
import com.auvalys.music.feature.social.SocialIdentity
import com.auvalys.music.ui.icons.AuIcons
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

/**
 * Akun Auvalys (FEATURES.md section 42, contract docs/spec/AKUN-AUVALYS.md section 3): "Masuk dengan Google" links
 * the phone's server identity (feature/social) to a Google account, and the library, history and settings are backed
 * up to the app's server automatically and can be restored after a reinstall or on a new phone. Not the YouTube Music
 * account (feature/account). Without signing in everything works as before.
 */
object AuvalysAccountFeature : Feature {
    override val id: String = "auvalys_account"

    /** Settings page id: the account group (what the settings search opens). */
    const val PAGE = "auvalys_account"

    /** Settings page id: "Profil" (DENGAR-BERSAMA-2.md 1.8), opened from the profile row of the account group. */
    const val PROFILE_PAGE = "auvalys_profile"

    override fun onAppStart(context: Context, graph: AppGraph) {
        // the identity was wiped (signed out, deleted, unknown to the server): the account on this phone goes with it
        SocialIdentity.onWipe { ctx -> AccountActions.onIdentityGone(ctx) }
        graph.scope.launch {
            AccountActions.verify(graph.app)
            CloudBackup.start(graph)
            // the profile's shared stats (DENGAR-BERSAMA-2.md 3.1), at most every 6 hours while signed in
            com.auvalys.music.feature.profile.ProfileStats.start(graph)
            // a choice about the account's backup still open (offline at the sign-in): looked at again a little later
            delay(15_000)
            CloudRestoreFlow.startCheck(graph)
        }
        (context.applicationContext as? Application)?.registerActivityLifecycleCallbacks(
            object : Application.ActivityLifecycleCallbacks {
                private var started = 0

                override fun onActivityStarted(activity: Activity) {
                    if (started++ == 0) CloudBackup.onForeground(graph)
                }

                override fun onActivityStopped(activity: Activity) {
                    started = (started - 1).coerceAtLeast(0)
                    if (started == 0) {
                        // the browser of the sign-in opened over the app, or the user left it: a due backup runs now
                        AuvalysLogin.onAppLeft()
                        CloudBackup.onBackground(graph)
                    }
                }

                override fun onActivityResumed(activity: Activity) {
                    if (activity is MainActivity) AuvalysLogin.onAppBack(graph)
                }

                override fun onActivityCreated(activity: Activity, savedInstanceState: Bundle?) {}

                override fun onActivityPaused(activity: Activity) {
                    // the sign-in sheet over the main screen pauses it without stopping it
                    if (activity is MainActivity) AuvalysLogin.onAppLeft()
                }

                override fun onActivitySaveInstanceState(activity: Activity, outState: Bundle) {}

                override fun onActivityDestroyed(activity: Activity) {}
            },
        )
    }

    override fun settingsPages(): List<SettingsPage> =
        buildList {
            // found by the settings search only in builds that can sign in
            if (AuvalysLogin.enabled) {
                add(
                    SettingsPage(
                        id = PAGE,
                        group = SettingsGroup.ACCOUNT,
                        title = R.string.account_auvalys_title,
                        icon = AuIcons.Cloud,
                        order = 10,
                        entries =
                            settingsEntries {
                                group(R.string.account_auvalys_title) {
                                    row(R.string.account_auvalys_sign_in)
                                    row(R.string.account_auvalys_backup_now)
                                    row(R.string.account_auvalys_restore)
                                }
                            },
                    ) { s -> AuvalysAccountPage(s.screen) },
                )
                add(
                    SettingsPage(
                        id = PROFILE_PAGE,
                        group = SettingsGroup.ACCOUNT,
                        title = R.string.profile_title,
                        icon = AuIcons.User,
                        order = 11,
                        entries =
                            settingsEntries {
                                group(R.string.profile_title) {
                                    row(R.string.profile_change_photo)
                                    row(R.string.account_auvalys_rename)
                                    row(R.string.account_username_change)
                                    row(R.string.profile_share_stats)
                                    row(R.string.profile_view_public)
                                    row(R.string.account_auvalys_sign_out)
                                    row(R.string.account_auvalys_delete)
                                }
                            },
                    ) { s -> AuvalysProfilePage(s.screen) },
                )
            }
        }
}
