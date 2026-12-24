package com.auvalys.music.feature.update

import com.auvalys.music.core.seal.SealTestVault
import okhttp3.Interceptor
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Protocol
import okhttp3.Request
import okhttp3.Response
import okhttp3.ResponseBody.Companion.toResponseBody
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import java.io.IOException

/** The check against a faked server: the request it sends and what it makes of each answer. */
class UpdateApiTest {
    @get:Rule val vault = SealTestVault.rule()

    private val seen = mutableListOf<Request>()

    private fun client(answer: (Request) -> Response): OkHttpClient =
        OkHttpClient.Builder().addInterceptor(Interceptor { chain -> chain.request().also { seen.add(it) }.let(answer) }).build()

    private fun reply(r: Request, code: Int, body: String = "", etag: String? = null): Response =
        Response.Builder().request(r).protocol(Protocol.HTTP_1_1).code(code).message("x")
            .apply { if (etag != null) header("ETag", etag) }
            .body(body.toResponseBody("application/json".toMediaType())).build()

    private fun api(c: OkHttpClient, pkg: String = PKG) = UpdateApi(c, BASE, pkg, "Auvalys/5.0.0 Android")

    @Test
    fun aTwoHundredIsReadAsAManifest() {
        val result = api(client { reply(it, 200, manifestJson(), etag = "\"v1\"") }).check()
        result as CheckResult.Available
        assertEquals(549L, result.manifest.code)
        assertEquals("\"v1\"", result.etag)
    }

    @Test
    fun theRequestCarriesOnlyThePackage() {
        api(client { reply(it, 200, manifestJson()) }).check()
        val r = seen.single()
        assertEquals("GET", r.method)
        assertEquals("$BASE/v1/update/latest?pkg=$PKG", r.url.toString())
        assertEquals("Auvalys/5.0.0 Android", r.header("User-Agent"))
        assertNull("no cookie", r.header("Cookie"))
        assertNull("no token", r.header("Authorization"))
        assertNull("no etag unless asked", r.header("If-None-Match"))
    }

    @Test
    fun anEtagIsSentBack() {
        api(client { reply(it, 304) }).check(etag = "\"v1\"")
        assertEquals("\"v1\"", seen.single().header("If-None-Match"))
    }

    @Test
    fun noContentMeansNothingIsPublished() {
        assertEquals(CheckResult.None, api(client { reply(it, 204) }).check())
    }

    @Test
    fun notModifiedIsItsOwnAnswer() {
        assertEquals(CheckResult.NotModified, api(client { reply(it, 304) }).check("\"v1\""))
    }

    @Test
    fun everythingElseFailsQuietly() {
        for (code in listOf(400, 404, 429, 500, 503)) assertEquals("status $code", CheckResult.Failed, api(client { reply(it, code, "{}") }).check())
        assertEquals("not a manifest", CheckResult.Failed, api(client { reply(it, 200, "<html>hi</html>") }).check())
        assertEquals("missing hash", CheckResult.Failed, api(client { reply(it, 200, manifestJson(sha256 = "\"\"")) }).check())
    }

    @Test
    fun aNetworkErrorFailsQuietly() {
        assertEquals(CheckResult.Failed, api(client { throw IOException("no route") }).check())
    }

    @Test
    fun anAnswerAboveTheLimitIsRefused() {
        val big = manifestJson(notes = "\"" + "x".repeat(70_000) + "\"")
        assertEquals(CheckResult.Failed, api(client { reply(it, 200, big) }).check())
    }

    @Test
    fun anUncheckedPackageNeverReachesTheNetwork() {
        val r = api(client { reply(it, 200, manifestJson()) }, pkg = "com.x/../etc").check()
        assertEquals(CheckResult.Failed, r)
        assertTrue("no request was made", seen.isEmpty())
        assertNull(api(client { reply(it, 200) }, pkg = "bad pkg").latestUrl())
    }
}
