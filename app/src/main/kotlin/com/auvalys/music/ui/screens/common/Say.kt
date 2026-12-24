package com.auvalys.music.ui.screens.common

import android.content.Context
import android.os.Handler
import android.os.Looper
import android.widget.Toast
import androidx.annotation.StringRes
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import com.auvalys.music.R
import com.auvalys.engine.model.Unplayable
import com.auvalys.engine.net.YtException
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.launch
import java.io.IOException

/** A short message at the bottom of the screen, from any thread. */
fun Context.say(text: String, long: Boolean = false) {
    val app = applicationContext
    Handler(Looper.getMainLooper()).post {
        runCatching { Toast.makeText(app, text, if (long) Toast.LENGTH_LONG else Toast.LENGTH_SHORT).show() }
    }
}

fun Context.say(@StringRes id: Int, vararg args: Any, long: Boolean = false) = say(getString(id, *args), long)

/** What to tell the user about a failure: short, Indonesian/English, never an exception text. */
fun Context.problemText(e: Throwable): String =
    getString(
        when {
            e is YtException && e.status == 0 -> R.string.yt_error_offline
            e is YtException && (e.status == 401 || e.status == 403) -> R.string.yt_error_signin
            e is YtException && e.status == 404 -> R.string.yt_error_not_found
            e is YtException && e.status == 429 -> R.string.yt_error_busy
            e is YtException && e.status >= 500 -> R.string.yt_error_server
            e is Unplayable -> R.string.yt_error_unplayable
            e is IOException -> R.string.yt_error_offline
            else -> R.string.yt_error_generic
        },
    )

sealed interface YtLoad<out T> {
    data object Loading : YtLoad<Nothing>

    data class Ready<T>(val value: T) : YtLoad<T>

    data class Failed(val error: Throwable) : YtLoad<Nothing>
}

/** Loads a value once (kept by the screen's entry) and again on [reload]; failures keep the error for a message. */
class YtLoader<T>(private val scope: CoroutineScope, private val block: suspend () -> T) {
    var state: YtLoad<T> by mutableStateOf(YtLoad.Loading)
        private set

    init {
        reload()
    }

    fun reload(showLoading: Boolean = true) {
        if (showLoading) state = YtLoad.Loading
        scope.launch {
            state =
                try {
                    YtLoad.Ready(block())
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    android.util.Log.w("Auvalys", "load failed", e)
                    if (!showLoading && state is YtLoad.Ready) state else YtLoad.Failed(e)
                }
        }
    }

    val value: T? get() = (state as? YtLoad.Ready<T>)?.value
}
