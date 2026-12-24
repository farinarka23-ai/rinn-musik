package com.auvalys.music.core.seal

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow

/**
 * The one notice per process that tells the user this copy of the app is not recognised (the vault of
 * `docs/spec/SEAL.md` is closed, so the account, the social features, the cloud backup, the update check and the crash
 * reports are off). [Sealed] raises it the first time a sealed string cannot be opened; the alert of
 * [com.auvalys.music.feature.seal.SealFeature] shows it, and a tap on "OK" ends it for the rest of the process. It carries
 * no state beyond that, and nothing here touches the network.
 */
internal object SealNotice {
    private val _visible = MutableStateFlow(false)

    /** The alert is up (raised, not yet answered). */
    val visible: StateFlow<Boolean> = _visible

    @Volatile private var answered = false

    /** Something needed a sealed string and the vault was closed. Shows the alert once; never again after "OK". */
    fun raise() {
        if (!answered) _visible.value = true
    }

    /** The user pressed "OK" (or dismissed the alert): it does not come back in this process. */
    fun answer() {
        answered = true
        _visible.value = false
    }

    internal fun resetForTest() {
        answered = false
        _visible.value = false
    }
}
