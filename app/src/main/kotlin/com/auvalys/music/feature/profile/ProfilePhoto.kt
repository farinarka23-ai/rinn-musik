package com.auvalys.music.feature.profile

import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import com.auvalys.music.AppGraph
import com.auvalys.music.R
import com.auvalys.music.feature.social.SocialErrors
import com.auvalys.music.feature.social.SocialException
import com.auvalys.music.feature.social.SocialProblem
import com.auvalys.music.ui.components.Toasts
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * Changing the profile photo (DENGAR-BERSAMA-2.md 3.1): the Android Photo Picker (images only, no permission; phones
 * without it get the system's file picker), then "Atur foto" ([AvatarEditor]) to move and scale the picture under the
 * circle; its "Pilih" hands the square to [upload]: [AvatarPhoto] makes the 512 px JPEG and [ProfileApi] uploads it.
 * The upload runs in the app's scope, so leaving the page does not stop it; [busy] shows the progress. Errors are
 * short toasts.
 */
internal object ProfilePhoto {
    private val _busy = MutableStateFlow(false)

    /** A photo is being prepared, uploaded or removed. */
    val busy: StateFlow<Boolean> = _busy

    /** The square [crop] of [picture] (from "Atur foto") becomes the photo; the picture is held until it is encoded. */
    fun upload(graph: AppGraph, picture: AvatarPicture, crop: CropSquare) {
        if (_busy.value || !picture.hold()) return
        _busy.value = true
        graph.scope.launch(Dispatchers.Main) {
            try {
                val jpeg =
                    try {
                        withContext(Dispatchers.Default) { AvatarPhoto.encode(picture.bitmap, crop) }
                    } finally {
                        picture.release()
                    }
                if (jpeg == null) say(graph, R.string.profile_photo_unreadable) else ProfileApi.uploadAvatar(graph, jpeg)
            } catch (e: CancellationException) {
                throw e
            } catch (e: SocialException) {
                say(graph, message(e.problem))
            } finally {
                _busy.value = false
            }
        }
    }

    /** "Hapus foto". */
    fun remove(graph: AppGraph) {
        if (_busy.value) return
        _busy.value = true
        graph.scope.launch(Dispatchers.Main) {
            try {
                ProfileApi.deleteAvatar(graph)
            } catch (e: CancellationException) {
                throw e
            } catch (e: SocialException) {
                say(graph, message(e.problem))
            } finally {
                _busy.value = false
            }
        }
    }

    private fun say(graph: AppGraph, res: Int) = Toasts.show(graph.app.getString(res))

    /** The short message of a failed photo call. */
    fun message(p: SocialProblem): Int =
        when (p) {
            SocialProblem.BAD_REQUEST, SocialProblem.TOO_LARGE -> R.string.profile_photo_refused
            SocialProblem.RATE_LIMITED -> R.string.profile_photo_too_often
            SocialProblem.NOT_FOUND -> R.string.profile_photo_unavailable
            else -> SocialErrors.message(p)
        }

    /** Opens the Photo Picker for one image; the picked picture opens "Atur foto" (hosted here), whose "Pilih" uploads it. */
    @Composable
    fun rememberPicker(graph: AppGraph): () -> Unit {
        var picked by remember { mutableStateOf<Uri?>(null) }
        val launcher = rememberLauncherForActivityResult(ActivityResultContracts.PickVisualMedia()) { uri -> if (uri != null) picked = uri }
        picked?.let { uri -> key(uri) { AvatarEditor(graph, uri, onClose = { picked = null }) } }
        return { runCatching { launcher.launch(PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly)) } }
    }
}
