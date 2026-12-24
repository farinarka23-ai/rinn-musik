package com.auvalys.music.feature.poster.enhance

import android.content.Context
import android.opengl.GLES20
import android.util.Log
import androidx.annotation.OptIn
import androidx.media3.common.Effect
import androidx.media3.common.PlaybackException
import androidx.media3.common.Player
import androidx.media3.common.VideoFrameProcessingException
import androidx.media3.common.util.GlProgram
import androidx.media3.common.util.GlUtil
import androidx.media3.common.util.Size
import androidx.media3.common.util.UnstableApi
import androidx.media3.effect.BaseGlShaderProgram
import androidx.media3.effect.GlEffect
import androidx.media3.effect.GlShaderProgram
import androidx.media3.exoplayer.ExoPlayer
import com.auvalys.music.feature.poster.PosterDoc
import kotlin.math.max
import kotlin.math.roundToInt

/**
 * The enhance of a video on the phone's graphics chip (FEATURES.md 22.13), as a Media3 video effect: the same four
 * steps as [EnhanceFilter] (which makes the still on the CPU), so a frame looks like the still:
 * 1. Lee's edge-keeping smoothing of the brightness over 5 x 5 at the video's size;
 * 2. the wide brightness map for local contrast (an eighth of the size, two 5-wide boxes each way);
 * 3. the Catmull-Rom upscale to the size the poster shows the video (only in the export; the preview's view scales);
 * 4. the halo-free sharpening (5 x 5 binomial unsharp held in the 3 x 3 range, faded out where flat) and the local
 *    contrast, into the effect's output.
 * In the export it sits in the Transformer's chain just before the frames are read back, so the CPU does no extra work
 * per frame (the CPU version cost about 0.9 s a frame on the emulator); in the editor it is the playing video's effect.
 * A phone whose graphics chip refuses the shaders gets the frames unchanged (logged).
 */
@OptIn(UnstableApi::class)
object EnhanceGl {
    private const val TAG = "AuvalysPoster"

    /** The effects for the editor's playing video at [level] (the video's own size; empty for Mati). */
    fun effects(level: EnhanceLevel): List<Effect> {
        val p = FilterParams.of(level) ?: return emptyList()
        return listOf(Enhance(p) { w, h -> Size(w, h) })
    }

    /**
     * The export's effect for a video poster [doc] drawn [outScale] output pixels per poster pixel, or null for Mati:
     * frames come out upscaled to the size the poster shows them ([EnhanceGeometry.upscale]).
     */
    fun forExport(doc: PosterDoc, outScale: Float): Effect? {
        val p = FilterParams.of(doc.photo.enhance) ?: return null
        val v = doc.video ?: return null
        return Enhance(p) { w, h -> exportSize(doc, v.width, v.height, w, h, outScale) }
    }

    /** The size a [w] x [h] frame of a [fullW] x [fullH] video comes out of the export's effect. */
    fun exportSize(doc: PosterDoc, fullW: Int, fullH: Int, w: Int, h: Int, outScale: Float): Size {
        val k = EnhanceGeometry.upscale(EnhanceGeometry.displayScale(doc, fullW, fullH, w, outScale), w, h)
        return Size(max(2, (w * k).roundToInt()), max(2, (h * k).roundToInt()))
    }

    /**
     * Gives [player] (not prepared yet) the effects of [level]. When the effect cannot run on this phone the player
     * reports an error: then it plays again without them (the preview shows the plain video; exports are not affected).
     */
    fun attach(player: ExoPlayer, level: EnhanceLevel) {
        val list = effects(level)
        if (list.isEmpty()) return
        if (runCatching { player.setVideoEffects(list) }.isFailure) return
        player.addListener(
            object : Player.Listener {
                private var dropped = false

                override fun onPlayerError(error: PlaybackException) {
                    if (dropped) return
                    dropped = true
                    Log.w(TAG, "enhance preview effect failed, playing plain", error)
                    runCatching {
                        player.stop()
                        player.setVideoEffects(emptyList())
                        player.prepare()
                        player.play()
                    }
                }
            },
        )
    }

    private class Enhance(private val p: FilterParams, private val sizer: (Int, Int) -> Size) : GlEffect {
        override fun toGlShaderProgram(context: Context, useHdr: Boolean): GlShaderProgram = Program(p, useHdr, sizer)
    }

    /** A texture with its framebuffer. */
    private class Target(val w: Int, val h: Int, hdr: Boolean) {
        val tex = GlUtil.createTexture(w, h, hdr)
        val fbo = GlUtil.createFboForTexture(tex)

        fun focus() = GlUtil.focusFramebufferUsingCurrentContext(fbo, w, h)

        fun delete() {
            runCatching { GlUtil.deleteFbo(fbo) }
            runCatching { GlUtil.deleteTexture(tex) }
        }
    }

    private class Program(private val p: FilterParams, private val hdr: Boolean, private val sizer: (Int, Int) -> Size) : BaseGlShaderProgram(hdr, 1) {
        private var denoise: GlProgram? = null
        private var reduce: GlProgram? = null
        private var blur: GlProgram? = null
        private var upscale: GlProgram? = null
        private var finish: GlProgram? = null
        private var copy: GlProgram? = null
        private var inW = 1
        private var inH = 1
        private var outW = 1
        private var outH = 1
        private var smooth: Target? = null
        private var big: Target? = null
        private var wideA: Target? = null
        private var wideB: Target? = null

        init {
            try {
                denoise = program(DENOISE)
                reduce = program(REDUCE)
                blur = program(BLUR)
                upscale = program(UPSCALE)
                finish = program(FINISH)
            } catch (e: Exception) {
                // a graphics chip that refuses a shader: the frames pass unchanged
                Log.w(TAG, "enhance shaders refused, frames stay plain", e)
                listOf(denoise, reduce, blur, upscale, finish).forEach { runCatching { it?.delete() } }
                denoise = null
                copy = try {
                    program(COPY)
                } catch (e2: GlUtil.GlException) {
                    throw VideoFrameProcessingException(e2)
                }
            }
        }

        private fun program(fragment: String): GlProgram =
            GlProgram(VERTEX, fragment).apply { setBufferAttribute("aFramePosition", GlUtil.getNormalizedCoordinateBounds(), GlUtil.HOMOGENEOUS_COORDINATE_VECTOR_SIZE) }

        override fun configure(inputWidth: Int, inputHeight: Int): Size {
            inW = inputWidth
            inH = inputHeight
            val out = if (denoise == null) Size(inputWidth, inputHeight) else sizer(inputWidth, inputHeight)
            outW = out.width
            outH = out.height
            return out
        }

        private fun target(old: Target?, w: Int, h: Int): Target = old?.takeIf { it.w == w && it.h == h } ?: Target(w, h, hdr).also { old?.delete() }

        override fun drawFrame(inputTexId: Int, presentationTimeUs: Long) {
            try {
                val out = IntArray(1)
                GLES20.glGetIntegerv(GLES20.GL_FRAMEBUFFER_BINDING, out, 0)
                val dn = denoise
                if (dn == null) {
                    val c = copy!!
                    c.use()
                    c.setSamplerTexIdUniform("uTex", inputTexId, 0)
                    c.bindAttributesAndUniforms()
                    GLES20.glDrawArrays(GLES20.GL_TRIANGLE_STRIP, 0, 4)
                    return
                }
                // 1. smoothing at the video's size
                val s = target(smooth, inW, inH).also { smooth = it }
                s.focus()
                dn.use()
                dn.setSamplerTexIdUniform("uTex", inputTexId, 0)
                dn.setFloatsUniform("uTexel", floatArrayOf(1f / inW, 1f / inH))
                val n = p.noise / 255f
                dn.setFloatUniform("uNoise2", n * n)
                draw(dn)
                // 2. the wide brightness map: an eighth of the size, then blurred across and down
                val cw = max(1, (inW + 7) / 8)
                val ch = max(1, (inH + 7) / 8)
                val a = target(wideA, cw, ch).also { wideA = it }
                val b = target(wideB, cw, ch).also { wideB = it }
                if (p.clarity > 0f) {
                    a.focus()
                    reduce!!.let { r ->
                        r.use()
                        r.setSamplerTexIdUniform("uTex", inputTexId, 0)
                        r.setFloatsUniform("uSrcSize", floatArrayOf(inW.toFloat(), inH.toFloat()))
                        r.setFloatsUniform("uDstSize", floatArrayOf(cw.toFloat(), ch.toFloat()))
                        draw(r)
                    }
                    blur!!.let { bl ->
                        b.focus()
                        bl.use()
                        bl.setSamplerTexIdUniform("uTex", a.tex, 0)
                        bl.setFloatsUniform("uStep", floatArrayOf(1f / cw, 0f))
                        draw(bl)
                        a.focus()
                        bl.use()
                        bl.setSamplerTexIdUniform("uTex", b.tex, 0)
                        bl.setFloatsUniform("uStep", floatArrayOf(0f, 1f / ch))
                        draw(bl)
                    }
                }
                // 3. the cubic upscale, when the output is larger
                var src = s.tex
                if (outW != inW || outH != inH) {
                    val g = target(big, outW, outH).also { big = it }
                    g.focus()
                    upscale!!.let { u ->
                        u.use()
                        u.setSamplerTexIdUniform("uTex", s.tex, 0)
                        u.setFloatsUniform("uSrcSize", floatArrayOf(inW.toFloat(), inH.toFloat()))
                        draw(u)
                    }
                    src = g.tex
                }
                // 4. sharpening and local contrast into the effect's own output
                GlUtil.focusFramebufferUsingCurrentContext(out[0], outW, outH)
                val f = finish!!
                f.use()
                f.setSamplerTexIdUniform("uTex", src, 0)
                f.setSamplerTexIdUniform("uWide", a.tex, 1)
                f.setFloatsUniform("uTexel", floatArrayOf(1f / outW, 1f / outH))
                f.setFloatUniform("uAmount", p.sharpen)
                f.setFloatUniform("uOver", p.overshoot)
                f.setFloatUniform("uClarity", p.clarity)
                f.setFloatUniform("uFlatLow", FilterParams.FLAT_LOW / 255f)
                f.setFloatUniform("uFlatHigh", FilterParams.FLAT_HIGH / 255f)
                draw(f)
            } catch (e: GlUtil.GlException) {
                throw VideoFrameProcessingException.from(e, presentationTimeUs)
            }
        }

        private fun draw(g: GlProgram) {
            g.bindAttributesAndUniforms()
            GLES20.glDrawArrays(GLES20.GL_TRIANGLE_STRIP, 0, 4)
        }

        override fun release() {
            super.release()
            listOf(smooth, big, wideA, wideB).forEach { it?.delete() }
            listOf(denoise, reduce, blur, upscale, finish, copy).forEach { runCatching { it?.delete() } }
        }
    }

    private const val VERTEX =
        """
attribute vec4 aFramePosition;
varying vec2 vTexSamplingCoord;
void main() {
  gl_Position = aFramePosition;
  vTexSamplingCoord = vec2(aFramePosition.x * 0.5 + 0.5, aFramePosition.y * 0.5 + 0.5);
}
"""

    private const val COPY =
        """
precision mediump float;
uniform sampler2D uTex;
varying vec2 vTexSamplingCoord;
void main() { gl_FragColor = texture2D(uTex, vTexSamplingCoord); }
"""

    /** Lee's filter: the 5 x 5 mean where the variance is under the noise level, the pixel where it is well over. */
    private const val DENOISE =
        """
precision highp float;
uniform sampler2D uTex;
uniform vec2 uTexel;
uniform float uNoise2;
varying vec2 vTexSamplingCoord;
const vec3 W = vec3(0.299, 0.587, 0.114);
void main() {
  vec4 c = texture2D(uTex, vTexSamplingCoord);
  float y = dot(c.rgb, W);
  float s = 0.0;
  float s2 = 0.0;
  for (int j = -2; j <= 2; j++) {
    for (int i = -2; i <= 2; i++) {
      float l = dot(texture2D(uTex, vTexSamplingCoord + vec2(float(i), float(j)) * uTexel).rgb, W);
      s += l;
      s2 += l * l;
    }
  }
  float m = s / 25.0;
  float v = max(s2 / 25.0 - m * m, 0.0);
  float q = m + v / (v + uNoise2) * (y - m);
  gl_FragColor = vec4(clamp(c.rgb + (q - y), 0.0, 1.0), 1.0);
}
"""

    /** The mean brightness of each 8 x 8 block (16 bilinear reads between texels, 4 texels each). */
    private const val REDUCE =
        """
precision highp float;
uniform sampler2D uTex;
uniform vec2 uSrcSize;
uniform vec2 uDstSize;
varying vec2 vTexSamplingCoord;
const vec3 W = vec3(0.299, 0.587, 0.114);
void main() {
  vec2 block = floor(vTexSamplingCoord * uDstSize);
  float s = 0.0;
  for (int j = 0; j < 4; j++) {
    for (int i = 0; i < 4; i++) {
      vec2 p = block * 8.0 + vec2(float(i) * 2.0 + 1.0, float(j) * 2.0 + 1.0);
      s += dot(texture2D(uTex, p / uSrcSize).rgb, W);
    }
  }
  gl_FragColor = vec4(s / 16.0, 0.0, 0.0, 1.0);
}
"""

    /** Two 5-wide boxes in one direction (a 9-wide tent). */
    private const val BLUR =
        """
precision highp float;
uniform sampler2D uTex;
uniform vec2 uStep;
varying vec2 vTexSamplingCoord;
void main() {
  float s = 0.0;
  for (int k = -4; k <= 4; k++) {
    s += (5.0 - abs(float(k))) * texture2D(uTex, vTexSamplingCoord + float(k) * uStep).r;
  }
  gl_FragColor = vec4(s / 25.0, 0.0, 0.0, 1.0);
}
"""

    /** Catmull-Rom from the smoothed picture (16 texel-centre reads). */
    private const val UPSCALE =
        """
precision highp float;
uniform sampler2D uTex;
uniform vec2 uSrcSize;
varying vec2 vTexSamplingCoord;
vec4 cr(float t) {
  float t2 = t * t;
  float t3 = t2 * t;
  return vec4((-t3 + 2.0 * t2 - t) * 0.5, (3.0 * t3 - 5.0 * t2 + 2.0) * 0.5, (-3.0 * t3 + 4.0 * t2 + t) * 0.5, (t3 - t2) * 0.5);
}
vec3 row(float y, float x0, vec4 wx) {
  return wx.x * texture2D(uTex, vec2(x0 - 0.5, y) / uSrcSize).rgb
       + wx.y * texture2D(uTex, vec2(x0 + 0.5, y) / uSrcSize).rgb
       + wx.z * texture2D(uTex, vec2(x0 + 1.5, y) / uSrcSize).rgb
       + wx.w * texture2D(uTex, vec2(x0 + 2.5, y) / uSrcSize).rgb;
}
void main() {
  vec2 p = vTexSamplingCoord * uSrcSize - 0.5;
  vec2 i = floor(p);
  vec2 t = p - i;
  vec4 wx = cr(t.x);
  vec4 wy = cr(t.y);
  vec3 c = wy.x * row(i.y - 0.5, i.x, wx)
         + wy.y * row(i.y + 0.5, i.x, wx)
         + wy.z * row(i.y + 1.5, i.x, wx)
         + wy.w * row(i.y + 2.5, i.x, wx);
  gl_FragColor = vec4(clamp(c, 0.0, 1.0), 1.0);
}
"""

    /** The halo-free sharpening and the local contrast. */
    private const val FINISH =
        """
precision highp float;
uniform sampler2D uTex;
uniform sampler2D uWide;
uniform vec2 uTexel;
uniform float uAmount;
uniform float uOver;
uniform float uClarity;
uniform float uFlatLow;
uniform float uFlatHigh;
varying vec2 vTexSamplingCoord;
const vec3 W = vec3(0.299, 0.587, 0.114);
float bw(int k) {
  float a = abs(float(k));
  return a < 0.5 ? 6.0 : (a < 1.5 ? 4.0 : 1.0);
}
void main() {
  vec4 c = texture2D(uTex, vTexSamplingCoord);
  float y = dot(c.rgb, W);
  float blur = 0.0;
  float mn = 1.0;
  float mx = 0.0;
  for (int j = -2; j <= 2; j++) {
    for (int i = -2; i <= 2; i++) {
      float l = dot(texture2D(uTex, vTexSamplingCoord + vec2(float(i), float(j)) * uTexel).rgb, W);
      blur += bw(i) * bw(j) * l;
      if (i >= -1 && i <= 1 && j >= -1 && j <= 1) {
        mn = min(mn, l);
        mx = max(mx, l);
      }
    }
  }
  blur /= 256.0;
  float range = mx - mn;
  float g = smoothstep(uFlatLow, uFlatHigh, range) * uAmount;
  float s = clamp(y + g * (y - blur), mn - uOver * range, mx + uOver * range);
  float t = y * 2.0 - 1.0;
  s += uClarity * (y - texture2D(uWide, vTexSamplingCoord).r) * (1.0 - t * t);
  gl_FragColor = vec4(clamp(c.rgb + (s - y), 0.0, 1.0), 1.0);
}
"""
}
