package com.auvalys.music.feature.playlists

import com.auvalys.music.feature.social.SocialException
import com.auvalys.music.feature.social.SocialProblem
import org.junit.Assert.assertEquals
import org.junit.Test

/** How the server's refusals of playlist sharing (server 0.7.0) become what the app says. */
class PlaylistShareApiTest {
    private fun problem(p: SocialProblem, status: Int = 0, code: String? = null) = PlaylistShareApi.problemOf(SocialException(p, status, null, code))

    @Test
    fun aTitleTheFilterBlocksIsItsOwnProblem() {
        assertEquals(ShareProblem.REJECTED, problem(SocialProblem.BAD_REQUEST, 400, "rejected"))
        assertEquals("another bad request is a plain failure", ShareProblem.FAILED, problem(SocialProblem.BAD_REQUEST, 400, "bad_request"))
    }

    @Test
    fun theOtherAnswers() {
        assertEquals(ShareProblem.NOT_FOUND, problem(SocialProblem.NOT_FOUND, 404, "not_found"))
        assertEquals("50 shared playlists", ShareProblem.LIMIT, problem(SocialProblem.TOO_MANY, 409, "too_many"))
        assertEquals("a 409 without a code", ShareProblem.LIMIT, problem(SocialProblem.FULL, 409))
        assertEquals(ShareProblem.RATE, problem(SocialProblem.RATE_LIMITED, 429))
        assertEquals(ShareProblem.OFFLINE, problem(SocialProblem.OFFLINE))
        assertEquals("unreachable: try again", ShareProblem.FAILED, problem(SocialProblem.UNREACHABLE))
        assertEquals("someone else's playlist", ShareProblem.FAILED, problem(SocialProblem.FORBIDDEN, 403, "forbidden"))
        assertEquals(ShareProblem.NEED_ACCOUNT, problem(SocialProblem.NEED_ACCOUNT, 403, "need_account"))
        assertEquals(ShareProblem.IDENTITY, problem(SocialProblem.UNAUTHORIZED, 401))
        assertEquals(ShareProblem.UNKNOWN_COPY, problem(SocialProblem.UNKNOWN_COPY))
    }
}
