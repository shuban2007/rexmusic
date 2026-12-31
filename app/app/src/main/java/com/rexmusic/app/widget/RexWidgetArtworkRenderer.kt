package com.rexmusic.app.widget

import android.content.Context
import android.content.res.Configuration
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.LinearGradient
import android.graphics.Matrix
import android.graphics.Paint
import android.graphics.Path
import android.graphics.PorterDuff
import android.graphics.PorterDuffColorFilter
import android.graphics.RadialGradient
import android.graphics.Rect
import android.graphics.RectF
import android.graphics.Shader
import android.graphics.SweepGradient
import android.os.Build
import android.util.LruCache
import androidx.core.content.ContextCompat
import com.rexmusic.app.R
import com.rexmusic.app.domain.model.RexThemeColorMode
import com.rexmusic.app.domain.source.MusicSourceKind
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min
import kotlin.math.pow
import kotlin.math.roundToInt

enum class RexWidgetSizeBucket {
    TINY,
    COMPACT,
    MEDIUM,
    WIDE,
    TALL,
    LARGE,
    XLARGE
}

data class RexWidgetPalette(
    val widgetStyle: RexWidgetStyle,
    val isLight: Boolean,
    val isAmoled: Boolean,
    val cardBackground: Int,
    val cardSecondary: Int,
    val searchBarBg: Int,
    val borderColor: Int,
    val textPrimary: Int,
    val textSecondary: Int,
    val modeAccent: Int,
    val modeSecondaryAccent: Int,
    val modePillText: Int,
    val playButtonBg: Int,
    val playButtonIcon: Int,
    val iconActive: Int,
    val iconInactive: Int,
    val tileBg: Int
)

/**
 * Pure Kotlin/Android Bitmap rendering engine for RexMusic v1.0.55 home screen widgets.
 *
 * - Supports both [RexWidgetStyle.MATERIAL_3] and [RexWidgetStyle.VINYL_STUDIO] across
 *   Light, Dark, and AMOLED palettes with guaranteed WCAG text & button contrast.
 * - Matches `VinylPlayerView.kt` proprietary platter, micro-grooves, center label, spindle,
 *   gimbal plinth, and brushed-chrome tonearm (`21.0°` playing / `-3.5°` paused).
 * - Keeps platter (Layer 1) and tonearm (Layer 3) strictly separate so the RenderThread AVD
 *   sheen spin (Layer 2) rotates smoothly underneath the tonearm with zero CPU wakeups.
 */
object RexWidgetArtworkRenderer {

    const val MAX_BITMAP_SIDE_PX = 512
    private const val MIN_BITMAP_SIDE_PX = 48
    private const val CACHE_MAX_BYTES = 8 * 1024 * 1024

    // Coupled turntable geometry matching VinylPlayerView.kt & widget_*_vinyl_*.xml
    internal const val TURNTABLE_CX_FRAC = 0.41f
    internal const val TURNTABLE_CY_FRAC = 0.50f
    internal const val TURNTABLE_RADIUS_FRAC = 0.39f
    internal const val LABEL_TO_PLATTER_RATIO = 0.465f
    internal const val TURNTABLE_DEG_PER_SEC = 22.0f

    // Calibrated from VinylPlayerView.kt & vinyl_tonearm.png (360x2099)
    private const val TONEARM_ASPECT = 0.1715f
    private const val TONEARM_PIVOT_X = 0.5609f
    private const val TONEARM_PIVOT_Y = 0.2377f
    internal const val TONEARM_ANGLE_PLAYING_DEG = 21.0f
    internal const val TONEARM_ANGLE_PAUSED_DEG = -3.5f

    private val labelPaint = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG)
    private val labelMatrix = Matrix()

    private val bitmapCache = object : LruCache<String, Bitmap>(CACHE_MAX_BYTES) {
        override fun sizeOf(key: String, value: Bitmap): Int = max(1, value.byteCount)
    }

    fun clearCache() {
        bitmapCache.evictAll()
    }

    fun resolveTonearmAngleDeg(isPlaying: Boolean): Float =
        if (isPlaying) TONEARM_ANGLE_PLAYING_DEG else TONEARM_ANGLE_PAUSED_DEG

    fun resolveIsLight(context: Context, themeColorMode: RexThemeColorMode): Boolean =
        when (themeColorMode) {
            RexThemeColorMode.LIGHT -> true
            RexThemeColorMode.DARK -> false
            RexThemeColorMode.SYSTEM -> {
                val mask = context.resources.configuration.uiMode and Configuration.UI_MODE_NIGHT_MASK
                mask != Configuration.UI_MODE_NIGHT_YES
            }
        }

    fun modePrimaryAccent(sourceKind: MusicSourceKind): Int = when (sourceKind) {
        MusicSourceKind.LOCAL -> Color.parseColor("#10B981")
        MusicSourceKind.YOUTUBE_MUSIC -> Color.parseColor("#FF4E45")
        MusicSourceKind.SPOTIFY -> Color.parseColor("#1DB954")
    }

    fun modeSecondaryAccent(sourceKind: MusicSourceKind): Int = when (sourceKind) {
        MusicSourceKind.LOCAL -> Color.parseColor("#38BDF8")
        MusicSourceKind.YOUTUBE_MUSIC -> Color.parseColor("#FF857D")
        MusicSourceKind.SPOTIFY -> Color.parseColor("#4EE385")
    }

    fun resolvePalette(
        context: Context? = null,
        state: RexWidgetState,
        isLight: Boolean,
        artworkBytes: ByteArray? = null
    ): RexWidgetPalette {
        val style = state.widgetStyle
        val isAmoled = !isLight && state.amoledPureBlack
        val modeAccent = modePrimaryAccent(state.sourceKind)
        val modeSecondary = modeSecondaryAccent(state.sourceKind)

        return when (style) {
            RexWidgetStyle.MATERIAL_3 -> {
                val canUseDynamic = context != null && Build.VERSION.SDK_INT >= Build.VERSION_CODES.S
                val artAccent = if (!canUseDynamic && artworkBytes != null && state.hasTrack) {
                    decodeBoundedArtwork(artworkBytes, 48)?.let { extractAccentColor(it, modeAccent) } ?: modeAccent
                } else {
                    modeAccent
                }

                val m3Surface: Int
                val m3Container: Int
                val m3SearchBg: Int
                val m3Primary: Int
                val m3OnPrimary: Int
                val m3OnSurface: Int
                val m3OnSurfaceVariant: Int
                val m3Outline: Int

                if (canUseDynamic) {
                    if (isLight) {
                        m3Surface = safeGetColor(context, R.color.widget_m3_surface_light, Color.parseColor("#F7F5F2"))
                        m3Container = safeGetColor(context, R.color.widget_m3_surface_container_light, Color.parseColor("#ECE8E1"))
                        m3SearchBg = Color.WHITE
                        m3Primary = safeGetColor(context, R.color.widget_m3_primary_light, Color.parseColor("#1A73E8"))
                        m3OnPrimary = safeGetColor(context, R.color.widget_m3_on_primary_light, Color.WHITE)
                        m3OnSurface = safeGetColor(context, R.color.widget_m3_on_surface_light, Color.parseColor("#191C20"))
                        m3OnSurfaceVariant = safeGetColor(context, R.color.widget_m3_on_surface_variant_light, Color.parseColor("#4E5661"))
                        m3Outline = safeGetColor(context, R.color.widget_m3_outline_light, Color.parseColor("#D6D0C5"))
                    } else {
                        m3Surface = if (isAmoled) Color.BLACK else {
                            safeGetColor(context, R.color.widget_m3_surface_dark, Color.parseColor("#15171C"))
                        }
                        m3Container = if (isAmoled) Color.parseColor("#14171E") else {
                            safeGetColor(context, R.color.widget_m3_surface_container_dark, Color.parseColor("#22262E"))
                        }
                        m3SearchBg = if (isAmoled) Color.parseColor("#161920") else {
                            blend(m3Container, Color.WHITE, 0.06f)
                        }
                        m3Primary = safeGetColor(context, R.color.widget_m3_primary_dark, Color.parseColor("#8AB4F8"))
                        m3OnPrimary = safeGetColor(context, R.color.widget_m3_on_primary_dark, Color.parseColor("#0B1F3A"))
                        m3OnSurface = safeGetColor(context, R.color.widget_m3_on_surface_dark, Color.parseColor("#ECEEF2"))
                        m3OnSurfaceVariant = safeGetColor(context, R.color.widget_m3_on_surface_variant_dark, Color.parseColor("#A5ACB8"))
                        m3Outline = if (isAmoled) withAlpha(Color.WHITE, 42) else {
                            safeGetColor(context, R.color.widget_m3_outline_dark, Color.parseColor("#313744"))
                        }
                    }
                } else {
                    if (isLight) {
                        m3Surface = blend(Color.parseColor("#F7F5F2"), artAccent, 0.045f)
                        m3Container = blend(Color.parseColor("#ECE8E1"), artAccent, 0.06f)
                        m3SearchBg = Color.WHITE
                        m3Primary = Color.parseColor("#1A73E8")
                        m3OnPrimary = Color.WHITE
                        m3OnSurface = Color.parseColor("#191C20")
                        m3OnSurfaceVariant = Color.parseColor("#4E5661")
                        m3Outline = blend(Color.parseColor("#D6D0C5"), artAccent, 0.08f)
                    } else {
                        m3Surface = if (isAmoled) Color.BLACK else blend(Color.parseColor("#15171C"), artAccent, 0.06f)
                        m3Container = if (isAmoled) Color.parseColor("#14171E") else blend(Color.parseColor("#21252D"), artAccent, 0.08f)
                        m3SearchBg = if (isAmoled) Color.parseColor("#161920") else blend(Color.parseColor("#262B35"), artAccent, 0.07f)
                        m3Primary = Color.parseColor("#8AB4F8")
                        m3OnPrimary = Color.parseColor("#0B1F3A")
                        m3OnSurface = Color.parseColor("#ECEEF2")
                        m3OnSurfaceVariant = Color.parseColor("#A6AEB9")
                        m3Outline = if (isAmoled) withAlpha(Color.WHITE, 40) else Color.parseColor("#303643")
                    }
                }

                val desiredPlayBg = if (state.sourceKind == MusicSourceKind.LOCAL) m3Primary else modeAccent
                val safePlayBg = ensureReadableButton(desiredPlayBg, bestForegroundOn(desiredPlayBg))
                val safePlayFg = if (desiredPlayBg == m3Primary) {
                    bestForegroundOn(safePlayBg, preferred = m3OnPrimary)
                } else {
                    bestForegroundOn(safePlayBg)
                }
                val safePrimaryText = ensureMinContrast(m3OnSurface, m3Surface, 4.5, isLight)
                val safeSecondaryText = ensureMinContrast(m3OnSurfaceVariant, m3Surface, 3.2, isLight)

                RexWidgetPalette(
                    widgetStyle = style,
                    isLight = isLight,
                    isAmoled = isAmoled,
                    cardBackground = m3Surface,
                    cardSecondary = m3Container,
                    searchBarBg = m3SearchBg,
                    borderColor = m3Outline,
                    textPrimary = safePrimaryText,
                    textSecondary = safeSecondaryText,
                    modeAccent = modeAccent,
                    modeSecondaryAccent = modeSecondary,
                    modePillText = ensureMinContrast(m3OnSurface, m3Container, 4.5, isLight),
                    playButtonBg = safePlayBg,
                    playButtonIcon = safePlayFg,
                    iconActive = if (isLight) darken(modeAccent, 0.16f) else modeAccent,
                    iconInactive = safeSecondaryText,
                    tileBg = m3Container
                )
            }

            RexWidgetStyle.VINYL_STUDIO -> {
                if (isLight) {
                    val cardBg = Color.parseColor("#F3F0EA")
                    val container = Color.parseColor("#E7E1D6")
                    val searchBg = Color.parseColor("#FAF8F4")
                    val textPrimary = Color.parseColor("#1A1B1E")
                    val textSecondary = Color.parseColor("#52555D")
                    val playBg = ensureReadableButton(modeAccent, Color.WHITE)
                    RexWidgetPalette(
                        widgetStyle = style,
                        isLight = true,
                        isAmoled = false,
                        cardBackground = cardBg,
                        cardSecondary = container,
                        searchBarBg = searchBg,
                        borderColor = Color.parseColor("#CFC8BA"),
                        textPrimary = textPrimary,
                        textSecondary = textSecondary,
                        modeAccent = modeAccent,
                        modeSecondaryAccent = modeSecondary,
                        modePillText = textPrimary,
                        playButtonBg = playBg,
                        playButtonIcon = bestForegroundOn(playBg),
                        iconActive = darken(modeAccent, 0.18f),
                        iconInactive = Color.parseColor("#3E424A"),
                        tileBg = container
                    )
                } else {
                    val cardBg = if (isAmoled) Color.parseColor("#0A0A0C") else Color.parseColor("#1C1D20")
                    val container = if (isAmoled) Color.parseColor("#16171B") else Color.parseColor("#2A2C31")
                    val searchBg = if (isAmoled) Color.parseColor("#18191E") else Color.parseColor("#282A30")
                    val border = if (isAmoled) Color.parseColor("#2B2E36") else Color.parseColor("#3B3E45")
                    val textPrimary = Color.parseColor("#F3F4F6")
                    val textSecondary = Color.parseColor("#A9B0BA")
                    val playBg = ensureReadableButton(modeAccent, bestForegroundOn(modeAccent))
                    RexWidgetPalette(
                        widgetStyle = style,
                        isLight = false,
                        isAmoled = isAmoled,
                        cardBackground = cardBg,
                        cardSecondary = container,
                        searchBarBg = searchBg,
                        borderColor = border,
                        textPrimary = textPrimary,
                        textSecondary = textSecondary,
                        modeAccent = modeAccent,
                        modeSecondaryAccent = modeSecondary,
                        modePillText = textPrimary,
                        playButtonBg = playBg,
                        playButtonIcon = bestForegroundOn(playBg),
                        iconActive = modeAccent,
                        iconInactive = Color.parseColor("#D4D8E0"),
                        tileBg = container
                    )
                }
            }
        }
    }

    /**
     * Renders ONE shared bounded artwork bitmap per widget kind so `RemoteViews(Map<SizeF, RemoteViews>)`
     * deduplicates the single object reference across every breakpoint (<= ~196 KB, never TransactionTooLargeException!).
     */
    fun renderRoundedArtwork(
        context: Context,
        kind: RexWidgetKind,
        state: RexWidgetState,
        artworkBytes: ByteArray?,
        palette: RexWidgetPalette,
        @Suppress("UNUSED_PARAMETER") bucket: RexWidgetSizeBucket
    ): Bitmap {
        val sizePx = sharedMediaBitmapSizePx(kind)
        val radiusPx = sizePx * 0.20f
        val artHash = computeArtHash(artworkBytes)
        val cacheKey = buildCacheKey("art_shared", kind, state, palette, RexWidgetSizeBucket.WIDE, artHash, sizePx)
        bitmapCache.get(cacheKey)?.let { if (!it.isRecycled) return it }

        val src = decodeBoundedArtwork(artworkBytes, sizePx * 2)
            ?: decodeBrandLogo(context, sizePx)
        val out = renderRoundedArtworkFromBitmap(src, state.hasTrack, palette, sizePx, radiusPx)
        bitmapCache.put(cacheKey, out)
        return out
    }

    fun renderMiniVinylDisc(
        context: Context,
        kind: RexWidgetKind,
        state: RexWidgetState,
        artworkBytes: ByteArray?,
        palette: RexWidgetPalette,
        bucket: RexWidgetSizeBucket
    ): Bitmap {
        val sizePx = when (bucket) {
            RexWidgetSizeBucket.TINY -> 96
            RexWidgetSizeBucket.COMPACT -> 104
            RexWidgetSizeBucket.MEDIUM -> 120
            RexWidgetSizeBucket.WIDE -> 144
            RexWidgetSizeBucket.TALL,
            RexWidgetSizeBucket.LARGE,
            RexWidgetSizeBucket.XLARGE -> 192
        }.coerceIn(MIN_BITMAP_SIDE_PX, 224)
        val artHash = computeArtHash(artworkBytes)
        val cacheKey = buildCacheKey("minivinyl", kind, state, palette, bucket, artHash, sizePx)
        bitmapCache.get(cacheKey)?.let { if (!it.isRecycled) return it }

        val labelArt = decodeBoundedArtwork(artworkBytes, sizePx)
            ?: decodeBrandLogo(context, sizePx)
        val out = renderMiniVinylDiscBitmap(labelArt, palette, sizePx)
        bitmapCache.put(cacheKey, out)
        return out
    }

    internal fun renderMiniVinylDiscBitmap(
        labelBitmap: Bitmap?,
        palette: RexWidgetPalette,
        sizePx: Int
    ): Bitmap {
        val s = sizePx.coerceIn(MIN_BITMAP_SIDE_PX, MAX_BITMAP_SIDE_PX)
        val out = Bitmap.createBitmap(s, s, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(out)
        val sf = s.toFloat()
        val cx = sf * 0.5f
        val cy = sf * 0.5f
        val r = sf * 0.46f
        val labelR = r * 0.48f

        // Pressed obsidian vinyl disc
        val discPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            shader = RadialGradient(
                cx - r * 0.14f, cy - r * 0.14f, r * 1.15f,
                intArrayOf(Color.parseColor("#24262C"), Color.parseColor("#0F1013"), Color.parseColor("#08090B")),
                floatArrayOf(0f, 0.58f, 1f),
                Shader.TileMode.CLAMP
            )
        }
        canvas.drawCircle(cx, cy, r, discPaint)

        // Outer rim bevel chamfer
        val rimPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.STROKE
            strokeWidth = max(1f, sf * 0.015f)
            color = if (palette.isLight) withAlpha(Color.BLACK, 64) else withAlpha(Color.WHITE, 64)
        }
        canvas.drawCircle(cx, cy, r - rimPaint.strokeWidth * 0.5f, rimPaint)

        // Micro-grooves
        val groovePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.STROKE
            strokeWidth = max(0.7f, sf * 0.006f)
        }
        val grooveInner = labelR * 1.12f
        val grooveOuter = r * 0.94f
        val grooveCount = 12
        for (i in 0 until grooveCount) {
            val t = i.toFloat() / max(1, grooveCount - 1)
            val gr = grooveInner + (grooveOuter - grooveInner) * t
            groovePaint.color = withAlpha(Color.WHITE, if (i % 3 == 0) 34 else 18)
            canvas.drawCircle(cx, cy, gr, groovePaint)
        }

        // Subtle twin diagonal sheen arcs
        val sheenClip = Path().apply { addCircle(cx, cy, r * 0.98f, Path.Direction.CW) }
        canvas.save()
        canvas.clipPath(sheenClip)
        val sheenPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = withAlpha(Color.WHITE, 26) }
        val sheenArc = RectF(cx - r, cy - r, cx + r, cy + r)
        canvas.drawArc(sheenArc, -56f, 30f, true, sheenPaint)
        canvas.drawArc(sheenArc, 124f, 30f, true, sheenPaint)
        canvas.restore()

        // Circular center album-art label
        drawCenterVinylLabel(canvas, cx, cy, labelR, labelBitmap, palette, sf)
        return out
    }

    internal fun renderRoundedArtworkFromBitmap(
        source: Bitmap?,
        hasTrack: Boolean,
        palette: RexWidgetPalette,
        sizePx: Int,
        cornerRadiusPx: Float
    ): Bitmap {
        val bounded = sizePx.coerceIn(MIN_BITMAP_SIDE_PX, MAX_BITMAP_SIDE_PX)
        val out = Bitmap.createBitmap(bounded, bounded, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(out)
        val rect = RectF(0f, 0f, bounded.toFloat(), bounded.toFloat())
        val clipPath = Path().apply { addRoundRect(rect, cornerRadiusPx, cornerRadiusPx, Path.Direction.CW) }

        canvas.save()
        canvas.clipPath(clipPath)
        if (source != null && !source.isRecycled) {
            drawCenterCropped(canvas, source, rect)
            if (!hasTrack) {
                canvas.drawColor(withAlpha(palette.cardBackground, 32))
            }
        } else {
            val bgPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                shader = LinearGradient(
                    0f, 0f, bounded.toFloat(), bounded.toFloat(),
                    palette.modeAccent, palette.modeSecondaryAccent,
                    Shader.TileMode.CLAMP
                )
            }
            canvas.drawRect(rect, bgPaint)
            drawFallbackMusicGlyph(canvas, bounded.toFloat(), Color.WHITE)
        }
        canvas.restore()

        val borderPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.STROKE
            strokeWidth = max(1f, bounded * 0.015f)
            color = if (palette.isLight) withAlpha(Color.BLACK, 26) else withAlpha(Color.WHITE, 42)
        }
        val inset = borderPaint.strokeWidth * 0.5f
        canvas.drawRoundRect(
            RectF(inset, inset, bounded - inset, bounded - inset),
            max(0f, cornerRadiusPx - inset),
            max(0f, cornerRadiusPx - inset),
            borderPaint
        )
        return out
    }

    /**
     * Layer 1 of the exact `VinylPlayerView.kt` turntable (used on BOTH `HERO_PLAYER` & `COMPACT_BAR`).
     * Draws ONLY the stationary pressed vinyl record, 56 micro-grooves + 3 band gaps, deadwax ring,
     * two-lobed SweepGradient lacquer sheen, gimbal plinth, and rest post.
     * The rotating circular center album-art label + chrome spindle sits on Layer 2 (`widget_vinyl_label`),
     * and the real photographic `@drawable/vinyl_tonearm` sits on Layer 3.
     */
    fun renderVinylPlatterLayer(
        @Suppress("UNUSED_PARAMETER") context: Context,
        kind: RexWidgetKind,
        state: RexWidgetState,
        @Suppress("UNUSED_PARAMETER") artworkBytes: ByteArray?,
        palette: RexWidgetPalette,
        @Suppress("UNUSED_PARAMETER") bucket: RexWidgetSizeBucket
    ): Bitmap {
        val sizePx = sharedMediaBitmapSizePx(kind)
        val cacheKey = buildString(64) {
            append("vinyl_platter_v2|")
            append(kind.name).append('|')
            append(if (palette.isLight) 'L' else 'D').append('|')
            append(if (palette.isAmoled) 'A' else 'N').append('|')
            append(sizePx)
        }
        bitmapCache.get(cacheKey)?.let { if (!it.isRecycled) return it }

        val out = renderVinylPlatterLayerBitmap(palette, sizePx)
        bitmapCache.put(cacheKey, out)
        return out
    }

    internal fun renderVinylPlatterLayerBitmap(
        palette: RexWidgetPalette,
        sizePx: Int
    ): Bitmap {
        val s = sizePx.coerceIn(MIN_BITMAP_SIDE_PX, MAX_BITMAP_SIDE_PX)
        val out = Bitmap.createBitmap(s, s, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(out)
        val sf = s.toFloat()

        val cx = sf * TURNTABLE_CX_FRAC
        val cy = sf * TURNTABLE_CY_FRAC
        val r = sf * TURNTABLE_RADIUS_FRAC
        val platterD = r * 2f

        // 1) Platter cast shadow on matte studio chassis (exact VinylPlayerView.kt math)
        val shadowOffsetX = platterD * 0.015f
        val shadowOffsetY = platterD * 0.040f
        val shadowPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            shader = RadialGradient(
                cx + shadowOffsetX, cy + shadowOffsetY, r * 1.08f,
                intArrayOf(
                    withAlpha(Color.BLACK, if (palette.isLight) 64 else 148),
                    withAlpha(Color.BLACK, if (palette.isLight) 31 else 71),
                    Color.TRANSPARENT
                ),
                floatArrayOf(0f, 0.72f, 1.0f),
                Shader.TileMode.CLAMP
            )
        }
        canvas.drawCircle(cx + shadowOffsetX, cy + shadowOffsetY, r * 1.08f, shadowPaint)

        // 2) Deep glossy pressed vinyl record base (exact VinylPlayerView.kt #090A0C)
        val discPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.parseColor("#090A0C")
        }
        canvas.drawCircle(cx, cy, r, discPaint)

        // Outer rim chamfer highlight (exact VinylPlayerView.kt linearGradient)
        val bevelPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.STROKE
            strokeWidth = max(1.0f, sf * 0.008f)
            shader = LinearGradient(
                cx - r, cy - r, cx + r, cy + r,
                intArrayOf(
                    withAlpha(Color.WHITE, if (palette.isLight) 56 else if (palette.isAmoled) 72 else 38),
                    Color.TRANSPARENT,
                    withAlpha(Color.BLACK, 158)
                ),
                floatArrayOf(0f, 0.5f, 1f),
                Shader.TileMode.CLAMP
            )
        }
        canvas.drawCircle(cx, cy, r - bevelPaint.strokeWidth * 0.5f, bevelPaint)

        // 3) Exact 56 concentric micro-grooves + 3 track band gaps (14, 31, 46) from VinylPlayerView.kt
        val groovePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.STROKE
        }
        val innerStart = 0.495f
        val outerEnd = 0.975f
        val ringCount = 56
        for (i in 0..ringCount) {
            val frac = innerStart + (outerEnd - innerStart) * (i.toFloat() / ringCount)
            val isBandGap = i == 14 || i == 31 || i == 46
            val alpha = if (isBandGap) 5 else if (i % 2 == 0) 23 else 11
            groovePaint.strokeWidth = max(0.45f, sf * (if (isBandGap) 0.007f else 0.0028f))
            groovePaint.color = withAlpha(Color.WHITE, alpha)
            canvas.drawCircle(cx, cy, r * frac, groovePaint)
        }

        // 4) Smooth inner deadwax shine ring surrounding center label (exact VinylPlayerView.kt)
        val deadwaxPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            shader = RadialGradient(
                cx, cy, r,
                intArrayOf(Color.TRANSPARENT, Color.parseColor("#17181B"), Color.parseColor("#0A0B0D")),
                floatArrayOf(0.46f, 0.50f, 0.55f),
                Shader.TileMode.CLAMP
            )
        }
        canvas.drawCircle(cx, cy, r * 0.56f, deadwaxPaint)

        // 5) Iconic stationary diagonal two-lobed studio lacquer SweepGradient sheen (exact VinylPlayerView.kt)
        val sweepPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            shader = SweepGradient(
                cx, cy,
                intArrayOf(
                    Color.TRANSPARENT,
                    withAlpha(Color.WHITE, 33),
                    withAlpha(Color.WHITE, 10),
                    Color.TRANSPARENT,
                    Color.TRANSPARENT,
                    withAlpha(Color.WHITE, 36),
                    withAlpha(Color.WHITE, 10),
                    Color.TRANSPARENT,
                    Color.TRANSPARENT
                ),
                floatArrayOf(0.00f, 0.08f, 0.18f, 0.30f, 0.52f, 0.60f, 0.70f, 0.84f, 1.00f)
            )
        }
        canvas.drawCircle(cx, cy, r * 0.985f, sweepPaint)

        // 6) Stationary recessed tonearm plinth base & arm rest stand (exact VinylPlayerView.kt palette)
        val gimbalX = cx + r * 1.13f
        val gimbalY = cy - r * 0.58f
        val bossR = r * 0.215f
        val gimbalRecessBg = when {
            palette.isLight -> Color.parseColor("#E8E4DC")
            palette.isAmoled -> Color.parseColor("#090A0D")
            else -> Color.parseColor("#212226")
        }
        val gimbalRecessStroke = when {
            palette.isLight -> Color.parseColor("#CDC7BC")
            palette.isAmoled -> Color.parseColor("#23262D")
            else -> Color.parseColor("#3A3C42")
        }
        val bossBg = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = gimbalRecessBg }
        val bossStroke = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.STROKE
            strokeWidth = max(1f, sf * 0.008f)
            color = gimbalRecessStroke
        }
        canvas.drawCircle(gimbalX, gimbalY, bossR, bossBg)
        canvas.drawCircle(gimbalX, gimbalY, bossR, bossStroke)

        val restX = min(sf * 0.94f, gimbalX + r * 0.04f)
        val restY = min(sf * 0.90f, gimbalY + r * 1.18f)
        val restR = max(2.2f, platterD * 0.020f)
        canvas.drawCircle(restX, restY, restR, bossBg)
        canvas.drawCircle(restX, restY, restR, bossStroke)

        return out
    }

    /**
     * Layer 2 of the exact `VinylPlayerView.kt` turntable: circular center album-art label,
     * gradient paper rim, dark inner border, and machined chrome spindle cap.
     * Pre-rendered unrotated once per track/mode/theme, then rotated cheaply via [renderRotatedVinylLabel].
     */
    fun renderVinylLabelBase(
        context: Context,
        kind: RexWidgetKind,
        state: RexWidgetState,
        artworkBytes: ByteArray?,
        palette: RexWidgetPalette
    ): Bitmap {
        val sizePx = sharedVinylLabelSizePx(kind)
        val artHash = computeArtHash(artworkBytes)
        val cacheKey = buildCacheKey("vinyl_label_base", kind, state, palette, RexWidgetSizeBucket.WIDE, artHash, sizePx)
        bitmapCache.get(cacheKey)?.let { if (!it.isRecycled) return it }

        val labelArt = decodeBoundedArtwork(artworkBytes, sizePx * 2)
            ?: decodeBrandLogo(context, sizePx * 2)
        val out = renderVinylLabelBaseBitmap(labelArt, palette, sizePx)
        bitmapCache.put(cacheKey, out)
        return out
    }

    internal fun renderVinylLabelBaseBitmap(
        labelBitmap: Bitmap?,
        palette: RexWidgetPalette,
        sizePx: Int
    ): Bitmap {
        val s = sizePx.coerceIn(MIN_BITMAP_SIDE_PX, MAX_BITMAP_SIDE_PX)
        val out = Bitmap.createBitmap(s, s, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(out)
        val sf = s.toFloat()
        val cx = sf * 0.5f
        val cy = sf * 0.5f
        val labelR = sf * 0.49f

        drawCenterVinylLabel(canvas, cx, cy, labelR, labelBitmap, palette, sf)
        return out
    }

    /**
     * Rotates the pre-rendered center label bitmap to [angleDeg] matching `VinylPlayerView.kt`'s
     * `graphicsLayer { rotationZ = rotationDeg }` exactly.
     */
    fun renderRotatedVinylLabel(
        base: Bitmap,
        angleDeg: Float,
        target: Bitmap? = null
    ): Bitmap {
        val size = base.width
        val out = if (target != null && !target.isRecycled && target.width == size && target.height == size) {
            target
        } else {
            Bitmap.createBitmap(size, size, Bitmap.Config.ARGB_8888)
        }
        out.eraseColor(Color.TRANSPARENT)
        val canvas = Canvas(out)
        val half = size * 0.5f
        labelMatrix.reset()
        labelMatrix.setRotate(angleDeg, half, half)
        canvas.drawBitmap(base, labelMatrix, labelPaint)
        return out
    }

    internal fun sharedVinylLabelSizePx(kind: RexWidgetKind): Int = when (kind) {
        RexWidgetKind.COMPACT_BAR -> 112
        RexWidgetKind.HERO_PLAYER -> 160
    }

    internal fun renderVinylPlatterLayerBitmap(
        @Suppress("UNUSED_PARAMETER") labelBitmap: Bitmap?,
        palette: RexWidgetPalette,
        sizePx: Int
    ): Bitmap = renderVinylPlatterLayerBitmap(palette, sizePx)

    /**
     * Layer 3 of the proprietary 3-layer Vinyl Turntable (`HERO_PLAYER` + `VINYL_STUDIO`).
     * Renders ONLY the brushed-chrome `@drawable/vinyl_tonearm` + silhouette shadow onto a
     * transparent bitmap matching Layer 1 geometry exactly.
     */
    fun renderVinylTonearmLayer(
        context: Context,
        state: RexWidgetState,
        palette: RexWidgetPalette,
        bucket: RexWidgetSizeBucket
    ): Bitmap {
        val sizePx = turntableSizePx(RexWidgetKind.HERO_PLAYER, bucket)
        val cacheKey = buildCacheKey("vinyl_arm", RexWidgetKind.HERO_PLAYER, state, palette, bucket, 0L, sizePx)
        bitmapCache.get(cacheKey)?.let { if (!it.isRecycled) return it }

        val tonearm = decodeTonearmBounded(context, (sizePx * 0.72f).roundToInt())
        val out = renderVinylTonearmLayerBitmap(tonearm, state.isPlaying, palette, sizePx)
        bitmapCache.put(cacheKey, out)
        return out
    }

    internal fun renderVinylTonearmLayerBitmap(
        tonearmBitmap: Bitmap?,
        isPlaying: Boolean,
        palette: RexWidgetPalette,
        sizePx: Int
    ): Bitmap {
        val s = sizePx.coerceIn(MIN_BITMAP_SIDE_PX, MAX_BITMAP_SIDE_PX)
        val out = Bitmap.createBitmap(s, s, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(out)
        val sf = s.toFloat()

        val cx = sf * TURNTABLE_CX_FRAC
        val cy = sf * TURNTABLE_CY_FRAC
        val r = sf * TURNTABLE_RADIUS_FRAC
        val armH = r * 2f * 0.87f
        val armW = armH * TONEARM_ASPECT
        val gimbalX = cx + r * 1.13f
        val gimbalY = cy - r * 0.58f
        val bossR = r * 0.215f

        val angleDeg = resolveTonearmAngleDeg(isPlaying)
        val pivotSrcX = armW * TONEARM_PIVOT_X
        val pivotSrcY = armH * TONEARM_PIVOT_Y

        if (tonearmBitmap != null && !tonearmBitmap.isRecycled) {
            val scaleX = armW / tonearmBitmap.width.toFloat()
            val scaleY = armH / tonearmBitmap.height.toFloat()

            // Silhouette drop shadow underneath chrome tonearm
            val armShadowMatrix = Matrix().apply {
                postScale(scaleX, scaleY)
                postRotate(angleDeg, pivotSrcX, pivotSrcY)
                postTranslate(gimbalX - pivotSrcX + sf * 0.016f, gimbalY - pivotSrcY + sf * 0.024f)
            }
            val armShadowPaint = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG).apply {
                colorFilter = PorterDuffColorFilter(
                    withAlpha(Color.BLACK, if (palette.isLight) 66 else 128),
                    PorterDuff.Mode.SRC_IN
                )
            }
            canvas.drawBitmap(tonearmBitmap, armShadowMatrix, armShadowPaint)

            // Crisp brushed chrome tonearm
            val armMatrix = Matrix().apply {
                postScale(scaleX, scaleY)
                postRotate(angleDeg, pivotSrcX, pivotSrcY)
                postTranslate(gimbalX - pivotSrcX, gimbalY - pivotSrcY)
            }
            val armPaint = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG)
            canvas.drawBitmap(tonearmBitmap, armMatrix, armPaint)
        } else {
            // Vector fallback for JVM/Robolectric tests without PNG asset
            canvas.save()
            canvas.rotate(angleDeg, gimbalX, gimbalY)
            val armPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                color = Color.parseColor("#D0D6E0")
                strokeWidth = max(2f, sf * 0.022f)
                strokeCap = Paint.Cap.ROUND
            }
            canvas.drawLine(gimbalX, gimbalY, gimbalX - sf * 0.01f, gimbalY + armH * 0.72f, armPaint)
            canvas.drawCircle(gimbalX, gimbalY, bossR * 0.54f, armPaint)
            val headPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.parseColor("#1D1F24") }
            canvas.drawRect(
                gimbalX - sf * 0.042f,
                gimbalY + armH * 0.67f,
                gimbalX + sf * 0.022f,
                gimbalY + armH * 0.77f,
                headPaint
            )
            canvas.restore()
        }

        return out
    }

    private fun drawCenterVinylLabel(
        canvas: Canvas,
        cx: Float,
        cy: Float,
        labelR: Float,
        labelBitmap: Bitmap?,
        palette: RexWidgetPalette,
        sf: Float
    ) {
        val labelRect = RectF(cx - labelR, cy - labelR, cx + labelR, cy + labelR)
        val labelPath = Path().apply { addCircle(cx, cy, labelR, Path.Direction.CW) }
        canvas.save()
        canvas.clipPath(labelPath)
        val fallbackBg = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = if (palette.isLight) Color.parseColor("#D5D1C8") else Color.parseColor("#1A1B1E")
        }
        canvas.drawOval(labelRect, fallbackBg)
        if (labelBitmap != null && !labelBitmap.isRecycled) {
            drawCenterCropped(canvas, labelBitmap, labelRect)
        } else {
            val iconColor = if (palette.isLight) Color.parseColor("#565960") else withAlpha(Color.WHITE, 166)
            drawFallbackMusicGlyph(canvas, sf, iconColor)
        }
        canvas.restore()

        // Outer 2dp-equivalent white gradient border (exact VinylPlayerView.kt)
        val outerBorder = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.STROKE
            strokeWidth = max(1.4f, sf * 0.018f)
            shader = LinearGradient(
                labelRect.left, labelRect.top, labelRect.right, labelRect.bottom,
                withAlpha(Color.WHITE, 128),
                withAlpha(Color.WHITE, 36),
                Shader.TileMode.CLAMP
            )
        }
        canvas.drawCircle(cx, cy, labelR - outerBorder.strokeWidth * 0.5f, outerBorder)

        // Inner 1dp-equivalent dark paper sheen border (exact VinylPlayerView.kt)
        val innerBorder = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.STROKE
            strokeWidth = max(0.8f, sf * 0.009f)
            color = withAlpha(Color.BLACK, 71)
        }
        canvas.drawCircle(cx, cy, labelR - outerBorder.strokeWidth, innerBorder)

        // Exact machined chrome spindle cap from VinylPlayerView.kt (#F6F7FA -> #8C9099 -> #282A2F + 0.8dp stroke)
        val pinR = max(2.2f, labelR * 0.095f)
        val pinPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            shader = RadialGradient(
                cx, cy, pinR,
                intArrayOf(Color.parseColor("#F6F7FA"), Color.parseColor("#8C9099"), Color.parseColor("#282A2F")),
                floatArrayOf(0f, 0.55f, 1f),
                Shader.TileMode.CLAMP
            )
        }
        canvas.drawCircle(cx, cy, pinR, pinPaint)
        val pinStroke = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.STROKE
            strokeWidth = max(0.7f, sf * 0.008f)
            color = withAlpha(Color.BLACK, 140)
        }
        canvas.drawCircle(cx, cy, pinR, pinStroke)
    }

    internal fun sharedMediaBitmapSizePx(kind: RexWidgetKind): Int = when (kind) {
        RexWidgetKind.COMPACT_BAR -> 144
        RexWidgetKind.HERO_PLAYER -> 224
    }

    private fun turntableSizePx(kind: RexWidgetKind, @Suppress("UNUSED_PARAMETER") bucket: RexWidgetSizeBucket): Int =
        sharedMediaBitmapSizePx(kind)

    internal fun extractAccentColor(bitmap: Bitmap?, fallback: Int): Int {
        if (bitmap == null || bitmap.isRecycled || bitmap.width == 0 || bitmap.height == 0) return fallback
        val stepX = max(1, bitmap.width / 8)
        val stepY = max(1, bitmap.height / 8)
        var bestColor = fallback
        var bestScore = 0f
        val hsv = FloatArray(3)
        var y = stepY / 2
        while (y < bitmap.height) {
            var x = stepX / 2
            while (x < bitmap.width) {
                val px = bitmap.getPixel(x, y)
                if (Color.alpha(px) > 160) {
                    Color.colorToHSV(px, hsv)
                    val score = hsv[1] * (1f - abs(hsv[2] - 0.62f))
                    if (score > bestScore && hsv[1] > 0.25f) {
                        bestScore = score
                        bestColor = px
                    }
                }
                x += stepX
            }
            y += stepY
        }
        return bestColor
    }

    internal fun computeArtHash(bytes: ByteArray?): Long {
        if (bytes == null || bytes.isEmpty()) return 0L
        var hash = -0x340d631b7bdddcdbL xor bytes.size.toLong()
        val stride = max(1, bytes.size / 64)
        var i = 0
        while (i < bytes.size) {
            hash = (hash xor (bytes[i].toLong() and 0xFFL)) * 0x100000001b3L
            i += stride
        }
        return hash
    }

    private fun buildCacheKey(
        slot: String,
        kind: RexWidgetKind,
        state: RexWidgetState,
        palette: RexWidgetPalette,
        bucket: RexWidgetSizeBucket,
        artHash: Long,
        sizePx: Int
    ): String = buildString(96) {
        append(slot).append('|')
        append(state.trackId).append('|')
        append(kind.name).append('|')
        append(state.sourceKind.name).append('|')
        append(palette.widgetStyle.name).append('|')
        append(if (palette.isLight) 'L' else 'D').append('|')
        append(if (palette.isAmoled) 'A' else 'N').append('|')
        append(if (state.isPlaying) 'P' else 'S').append('|')
        append(if (state.hasTrack) 'T' else 'E').append('|')
        append(bucket.name).append('|')
        append(artHash).append('|')
        append(sizePx)
    }

    private fun decodeBoundedArtwork(bytes: ByteArray?, maxPx: Int): Bitmap? {
        if (bytes == null || bytes.isEmpty()) return null
        return try {
            val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
            BitmapFactory.decodeByteArray(bytes, 0, bytes.size, bounds)
            if (bounds.outWidth <= 0 || bounds.outHeight <= 0) return null
            val opts = BitmapFactory.Options().apply {
                inSampleSize = computeInSampleSize(bounds.outWidth, bounds.outHeight, maxPx)
                inPreferredConfig = Bitmap.Config.ARGB_8888
            }
            BitmapFactory.decodeByteArray(bytes, 0, bytes.size, opts)
        } catch (_: Throwable) {
            null
        }
    }

    private fun decodeBrandLogo(context: Context, maxPx: Int): Bitmap? =
        decodeResourceBounded(context, R.drawable.rex_brand_logo, maxPx)

    private fun decodeTonearmBounded(context: Context, maxHeightPx: Int): Bitmap? =
        decodeResourceBounded(context, R.drawable.vinyl_tonearm, maxHeightPx)

    private fun decodeResourceBounded(context: Context, resId: Int, maxPx: Int): Bitmap? = try {
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeResource(context.resources, resId, bounds)
        if (bounds.outWidth <= 0 || bounds.outHeight <= 0) {
            null
        } else {
            val opts = BitmapFactory.Options().apply {
                inSampleSize = computeInSampleSize(bounds.outWidth, bounds.outHeight, maxPx)
                inPreferredConfig = Bitmap.Config.ARGB_8888
            }
            BitmapFactory.decodeResource(context.resources, resId, opts)
        }
    } catch (_: Throwable) {
        null
    }

    private fun computeInSampleSize(srcW: Int, srcH: Int, reqMax: Int): Int {
        var sample = 1
        val maxSide = max(srcW, srcH)
        while ((maxSide / sample) > reqMax * 2) {
            sample *= 2
        }
        return sample
    }

    private fun drawCenterCropped(canvas: Canvas, src: Bitmap, dst: RectF) {
        val srcRatio = src.width.toFloat() / max(1, src.height).toFloat()
        val dstRatio = dst.width() / max(1f, dst.height())
        val crop = if (srcRatio > dstRatio) {
            val cropW = (src.height * dstRatio).roundToInt().coerceIn(1, src.width)
            val left = (src.width - cropW) / 2
            Rect(left, 0, left + cropW, src.height)
        } else {
            val cropH = (src.width / dstRatio).roundToInt().coerceIn(1, src.height)
            val top = (src.height - cropH) / 2
            Rect(0, top, src.width, top + cropH)
        }
        val paint = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG)
        canvas.drawBitmap(src, crop, dst, paint)
    }

    private fun drawFallbackMusicGlyph(canvas: Canvas, size: Float, color: Int) {
        val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            this.color = color
            style = Paint.Style.FILL
        }
        val cx = size * 0.46f
        val cy = size * 0.64f
        canvas.drawCircle(cx, cy, size * 0.13f, paint)
        canvas.drawRect(cx + size * 0.08f, size * 0.25f, cx + size * 0.15f, cy, paint)
        canvas.drawRect(cx + size * 0.08f, size * 0.25f, cx + size * 0.28f, size * 0.34f, paint)
    }

    fun contrastRatio(fg: Int, bg: Int): Double {
        val l1 = relativeLuminance(fg)
        val l2 = relativeLuminance(bg)
        val lighter = max(l1, l2)
        val darker = min(l1, l2)
        return (lighter + 0.05) / (darker + 0.05)
    }

    private fun relativeLuminance(color: Int): Double {
        fun channel(v: Int): Double {
            val s = v / 255.0
            return if (s <= 0.03928) s / 12.92 else ((s + 0.055) / 1.055).pow(2.4)
        }
        return 0.2126 * channel(Color.red(color)) +
            0.7152 * channel(Color.green(color)) +
            0.0722 * channel(Color.blue(color))
    }

    private fun bestForegroundOn(bg: Int, preferred: Int? = null): Int {
        if (preferred != null && contrastRatio(preferred, bg) >= 4.0) return preferred
        val white = Color.WHITE
        val dark = Color.parseColor("#0B1220")
        return if (contrastRatio(white, bg) >= contrastRatio(dark, bg)) white else dark
    }

    private fun ensureReadableButton(bg: Int, fg: Int): Int =
        if (contrastRatio(fg, bg) >= 3.0) bg else darken(bg, 0.22f)

    private fun ensureMinContrast(fg: Int, bg: Int, minRatio: Double, isLightBg: Boolean): Int {
        if (contrastRatio(fg, bg) >= minRatio) return fg
        return if (isLightBg) Color.parseColor("#111318") else Color.parseColor("#F5F7FB")
    }

    private fun safeGetColor(context: Context?, resId: Int, fallback: Int): Int = try {
        if (context == null) fallback else ContextCompat.getColor(context, resId)
    } catch (_: Throwable) {
        fallback
    }

    internal fun withAlpha(color: Int, alpha: Int): Int =
        Color.argb(alpha.coerceIn(0, 255), Color.red(color), Color.green(color), Color.blue(color))

    private fun darken(color: Int, factor: Float): Int {
        val f = (1f - factor).coerceIn(0f, 1f)
        return Color.argb(
            Color.alpha(color),
            (Color.red(color) * f).roundToInt(),
            (Color.green(color) * f).roundToInt(),
            (Color.blue(color) * f).roundToInt()
        )
    }

    private fun blend(a: Int, b: Int, ratio: Float): Int {
        val t = ratio.coerceIn(0f, 1f)
        val inv = 1f - t
        return Color.argb(
            255,
            (Color.red(a) * inv + Color.red(b) * t).roundToInt(),
            (Color.green(a) * inv + Color.green(b) * t).roundToInt(),
            (Color.blue(a) * inv + Color.blue(b) * t).roundToInt()
        )
    }
}
