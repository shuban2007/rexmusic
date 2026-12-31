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
import android.graphics.PorterDuffXfermode
import android.graphics.RadialGradient
import android.graphics.Rect
import android.graphics.RectF
import android.graphics.Shader
import android.os.Build
import android.util.LruCache
import androidx.core.content.ContextCompat
import com.rexmusic.app.R
import com.rexmusic.app.domain.model.RexAppThemeStyle
import com.rexmusic.app.domain.model.RexThemeColorMode
import com.rexmusic.app.domain.source.MusicSourceKind
import kotlin.math.max
import kotlin.math.min
import kotlin.math.pow
import kotlin.math.roundToInt

enum class RexWidgetSizeBucket {
    COMPACT,
    MEDIUM,
    WIDE
}

data class RexWidgetPalette(
    val effectiveTheme: RexAppThemeStyle,
    val isLight: Boolean,
    val isAmoled: Boolean,
    val useNativeM3SystemBg: Boolean,
    val cardBackground: Int,
    val cardSecondary: Int,
    val borderColor: Int,
    val textPrimary: Int,
    val textSecondary: Int,
    val modeAccent: Int,
    val modeSecondaryAccent: Int,
    val modePillBg: Int,
    val modePillText: Int,
    val playButtonBg: Int,
    val playButtonIcon: Int,
    val iconActive: Int,
    val iconInactive: Int,
    val tileBg: Int,
    val glassWash: Int,
    val glassRimTop: Int,
    val glassRimBottom: Int
)

/**
 * Clean-room pure Kotlin/Android Bitmap rendering engine for RexMusic home screen widgets.
 *
 * - Zero GPU/RenderEffect dependency: works identically across API 26–37.
 * - Bounded bitmaps (<= 512px max side) sized proportionally per responsive bucket to keep
 *   Binder IPC payloads comfortably below the 1 MB RemoteViews transaction cap.
 * - LRU-cached in memory without premature recycle() so in-flight RemoteViews parcels never crash.
 */
object RexWidgetArtworkRenderer {

    const val MAX_BITMAP_SIDE_PX = 512
    private const val MIN_BITMAP_SIDE_PX = 48
    private const val CACHE_MAX_BYTES = 8 * 1024 * 1024

    // Calibrated from VinylPlayerView.kt & vinyl_tonearm.png (360x2099)
    private const val TONEARM_ASPECT = 0.1715f
    private const val TONEARM_PIVOT_X = 0.5609f
    private const val TONEARM_PIVOT_Y = 0.2377f
    internal const val TONEARM_ANGLE_PLAYING_DEG = 21.0f
    internal const val TONEARM_ANGLE_PAUSED_DEG = -3.5f

    private val bitmapCache = object : LruCache<String, Bitmap>(CACHE_MAX_BYTES) {
        override fun sizeOf(key: String, value: Bitmap): Int = max(1, value.byteCount)
    }

    fun clearCache() {
        bitmapCache.evictAll()
    }

    fun resolveIsLight(context: Context, themeColorMode: RexThemeColorMode): Boolean =
        when (themeColorMode) {
            RexThemeColorMode.LIGHT -> true
            RexThemeColorMode.DARK -> false
            RexThemeColorMode.SYSTEM -> {
                val mask = context.resources.configuration.uiMode and Configuration.UI_MODE_NIGHT_MASK
                mask != Configuration.UI_MODE_NIGHT_YES
            }
        }

    fun resolveEffectiveTheme(kind: RexWidgetKind, state: RexWidgetState): RexAppThemeStyle =
        when (kind) {
            RexWidgetKind.VINYL_TURNTABLE -> RexAppThemeStyle.VINYL_STUDIO
            RexWidgetKind.LIQUID_GLASS -> RexAppThemeStyle.LIQUID_GLASS
            RexWidgetKind.MATERIAL_3 -> RexAppThemeStyle.MATERIAL_3
            RexWidgetKind.COMPACT_BAR, RexWidgetKind.QUICK_HUB -> state.appThemeStyle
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
        kind: RexWidgetKind,
        state: RexWidgetState,
        isLight: Boolean
    ): RexWidgetPalette {
        val effectiveTheme = resolveEffectiveTheme(kind, state)
        val isAmoled = !isLight && state.amoledPureBlack
        val modeAccent = modePrimaryAccent(state.sourceKind)
        val modeSecondary = modeSecondaryAccent(state.sourceKind)

        return when (effectiveTheme) {
            RexAppThemeStyle.LIQUID_GLASS -> {
                if (isLight) {
                    val cardBg = Color.parseColor("#EDF2FA")
                    val textPrimary = Color.parseColor("#0F172A")
                    val textSecondary = Color.parseColor("#334155")
                    val playBg = ensureReadableButton(modeAccent, Color.WHITE)
                    RexWidgetPalette(
                        effectiveTheme = effectiveTheme,
                        isLight = true,
                        isAmoled = false,
                        useNativeM3SystemBg = false,
                        cardBackground = cardBg,
                        cardSecondary = Color.parseColor("#DCE6F5"),
                        borderColor = withAlpha(Color.WHITE, 210),
                        textPrimary = textPrimary,
                        textSecondary = textSecondary,
                        modeAccent = modeAccent,
                        modeSecondaryAccent = modeSecondary,
                        modePillBg = withAlpha(Color.WHITE, 185),
                        modePillText = textPrimary,
                        playButtonBg = playBg,
                        playButtonIcon = bestForegroundOn(playBg),
                        iconActive = darken(modeAccent, 0.18f),
                        iconInactive = Color.parseColor("#334155"),
                        tileBg = withAlpha(Color.WHITE, 165),
                        glassWash = withAlpha(Color.parseColor("#EEF4FF"), 198),
                        glassRimTop = withAlpha(Color.WHITE, 235),
                        glassRimBottom = withAlpha(modeSecondary, 90)
                    )
                } else {
                    val cardBg = if (isAmoled) Color.parseColor("#03050B") else Color.parseColor("#0C1424")
                    val wash = if (isAmoled) {
                        withAlpha(Color.parseColor("#04060C"), 216)
                    } else {
                        withAlpha(Color.parseColor("#0B1324"), 184)
                    }
                    val playBg = Color.parseColor("#F5F8FF")
                    RexWidgetPalette(
                        effectiveTheme = effectiveTheme,
                        isLight = false,
                        isAmoled = isAmoled,
                        useNativeM3SystemBg = false,
                        cardBackground = cardBg,
                        cardSecondary = if (isAmoled) Color.parseColor("#0D1220") else Color.parseColor("#162238"),
                        borderColor = withAlpha(Color.WHITE, 90),
                        textPrimary = Color.parseColor("#F6F9FF"),
                        textSecondary = Color.parseColor("#C6D4EA"),
                        modeAccent = modeAccent,
                        modeSecondaryAccent = modeSecondary,
                        modePillBg = withAlpha(Color.WHITE, 38),
                        modePillText = Color.parseColor("#F6F9FF"),
                        playButtonBg = playBg,
                        playButtonIcon = Color.parseColor("#0A1020"),
                        iconActive = modeAccent,
                        iconInactive = Color.parseColor("#DCE6F8"),
                        tileBg = withAlpha(Color.WHITE, 32),
                        glassWash = wash,
                        glassRimTop = withAlpha(Color.WHITE, 185),
                        glassRimBottom = withAlpha(modeSecondary, 82)
                    )
                }
            }

            RexAppThemeStyle.MATERIAL_3 -> {
                val canUseDynamic = context != null && Build.VERSION.SDK_INT >= Build.VERSION_CODES.S
                val useSystemBg = canUseDynamic && state.themeColorMode == RexThemeColorMode.SYSTEM && !isAmoled

                val m3Surface: Int
                val m3Container: Int
                val m3Primary: Int
                val m3OnPrimary: Int
                val m3OnSurface: Int
                val m3OnSurfaceVariant: Int
                val m3Outline: Int

                if (canUseDynamic) {
                    if (isLight) {
                        m3Surface = safeGetColor(context, R.color.widget_m3_surface_light, Color.parseColor("#F7F9FC"))
                        m3Container = safeGetColor(context, R.color.widget_m3_surface_container_light, Color.parseColor("#E9EFF8"))
                        m3Primary = safeGetColor(context, R.color.widget_m3_primary_light, Color.parseColor("#1A73E8"))
                        m3OnPrimary = safeGetColor(context, R.color.widget_m3_on_primary_light, Color.WHITE)
                        m3OnSurface = safeGetColor(context, R.color.widget_m3_on_surface_light, Color.parseColor("#191C20"))
                        m3OnSurfaceVariant = safeGetColor(context, R.color.widget_m3_on_surface_variant_light, Color.parseColor("#4B5360"))
                        m3Outline = safeGetColor(context, R.color.widget_m3_outline_light, Color.parseColor("#D2D9E3"))
                    } else {
                        m3Surface = if (isAmoled) Color.BLACK else {
                            safeGetColor(context, R.color.widget_m3_surface_dark, Color.parseColor("#14161B"))
                        }
                        m3Container = if (isAmoled) Color.parseColor("#14171E") else {
                            safeGetColor(context, R.color.widget_m3_surface_container_dark, Color.parseColor("#20242C"))
                        }
                        m3Primary = safeGetColor(context, R.color.widget_m3_primary_dark, Color.parseColor("#8AB4F8"))
                        m3OnPrimary = safeGetColor(context, R.color.widget_m3_on_primary_dark, Color.parseColor("#0B1F3A"))
                        m3OnSurface = safeGetColor(context, R.color.widget_m3_on_surface_dark, Color.parseColor("#E6E8EC"))
                        m3OnSurfaceVariant = safeGetColor(context, R.color.widget_m3_on_surface_variant_dark, Color.parseColor("#A3ABB7"))
                        m3Outline = if (isAmoled) withAlpha(Color.WHITE, 40) else {
                            safeGetColor(context, R.color.widget_m3_outline_dark, Color.parseColor("#313744"))
                        }
                    }
                } else {
                    if (isLight) {
                        m3Surface = Color.parseColor("#F7F9FC")
                        m3Container = Color.parseColor("#E8EEF6")
                        m3Primary = Color.parseColor("#1A73E8")
                        m3OnPrimary = Color.WHITE
                        m3OnSurface = Color.parseColor("#191C20")
                        m3OnSurfaceVariant = Color.parseColor("#4B5360")
                        m3Outline = Color.parseColor("#D2D9E3")
                    } else {
                        m3Surface = if (isAmoled) Color.BLACK else Color.parseColor("#121316")
                        m3Container = if (isAmoled) Color.parseColor("#13161C") else Color.parseColor("#20242C")
                        m3Primary = Color.parseColor("#8AB4F8")
                        m3OnPrimary = Color.parseColor("#0B1F3A")
                        m3OnSurface = Color.parseColor("#E6E8EC")
                        m3OnSurfaceVariant = Color.parseColor("#A5ADB9")
                        m3Outline = if (isAmoled) withAlpha(Color.WHITE, 38) else Color.parseColor("#2F3542")
                    }
                }

                // Honor active mode accent subtly on non-system or non-default modes while preserving M3 contrast
                val playBg = if (state.sourceKind == MusicSourceKind.LOCAL) m3Primary else modeAccent
                val safePlayBg = ensureReadableButton(playBg, bestForegroundOn(playBg))
                RexWidgetPalette(
                    effectiveTheme = effectiveTheme,
                    isLight = isLight,
                    isAmoled = isAmoled,
                    useNativeM3SystemBg = useSystemBg,
                    cardBackground = m3Surface,
                    cardSecondary = m3Container,
                    borderColor = m3Outline,
                    textPrimary = ensureMinContrast(m3OnSurface, m3Surface, 4.5, isLight),
                    textSecondary = ensureMinContrast(m3OnSurfaceVariant, m3Surface, 3.2, isLight),
                    modeAccent = modeAccent,
                    modeSecondaryAccent = modeSecondary,
                    modePillBg = m3Container,
                    modePillText = ensureMinContrast(m3OnSurface, m3Container, 4.5, isLight),
                    playButtonBg = safePlayBg,
                    playButtonIcon = if (playBg == m3Primary) bestForegroundOn(safePlayBg, preferred = m3OnPrimary) else bestForegroundOn(safePlayBg),
                    iconActive = if (isLight) darken(modeAccent, 0.14f) else modeAccent,
                    iconInactive = ensureMinContrast(m3OnSurfaceVariant, m3Surface, 3.2, isLight),
                    tileBg = m3Container,
                    glassWash = m3Surface,
                    glassRimTop = m3Outline,
                    glassRimBottom = m3Outline
                )
            }

            RexAppThemeStyle.VINYL_STUDIO -> {
                if (isLight) {
                    val cardBg = Color.parseColor("#F3F0EA")
                    val container = Color.parseColor("#E6E0D6")
                    val textPrimary = Color.parseColor("#1A1B1E")
                    val textSecondary = Color.parseColor("#54575F")
                    val playBg = ensureReadableButton(modeAccent, Color.WHITE)
                    RexWidgetPalette(
                        effectiveTheme = effectiveTheme,
                        isLight = true,
                        isAmoled = false,
                        useNativeM3SystemBg = false,
                        cardBackground = cardBg,
                        cardSecondary = container,
                        borderColor = Color.parseColor("#CFC8BC"),
                        textPrimary = textPrimary,
                        textSecondary = textSecondary,
                        modeAccent = modeAccent,
                        modeSecondaryAccent = modeSecondary,
                        modePillBg = container,
                        modePillText = textPrimary,
                        playButtonBg = playBg,
                        playButtonIcon = bestForegroundOn(playBg),
                        iconActive = darken(modeAccent, 0.16f),
                        iconInactive = Color.parseColor("#3D4047"),
                        tileBg = container,
                        glassWash = cardBg,
                        glassRimTop = Color.parseColor("#CFC8BC"),
                        glassRimBottom = Color.parseColor("#CFC8BC")
                    )
                } else {
                    val cardBg = if (isAmoled) Color.BLACK else Color.parseColor("#232426")
                    val container = if (isAmoled) Color.parseColor("#121316") else Color.parseColor("#303237")
                    val textPrimary = Color.parseColor("#F2F3F5")
                    val textSecondary = Color.parseColor("#A7ACB5")
                    val playBg = ensureReadableButton(modeAccent, bestForegroundOn(modeAccent))
                    RexWidgetPalette(
                        effectiveTheme = effectiveTheme,
                        isLight = false,
                        isAmoled = isAmoled,
                        useNativeM3SystemBg = false,
                        cardBackground = cardBg,
                        cardSecondary = container,
                        borderColor = if (isAmoled) withAlpha(Color.WHITE, 42) else withAlpha(Color.WHITE, 48),
                        textPrimary = textPrimary,
                        textSecondary = textSecondary,
                        modeAccent = modeAccent,
                        modeSecondaryAccent = modeSecondary,
                        modePillBg = container,
                        modePillText = textPrimary,
                        playButtonBg = playBg,
                        playButtonIcon = bestForegroundOn(playBg),
                        iconActive = modeAccent,
                        iconInactive = Color.parseColor("#D4D8E0"),
                        tileBg = container,
                        glassWash = cardBg,
                        glassRimTop = withAlpha(Color.WHITE, 46),
                        glassRimBottom = withAlpha(Color.WHITE, 20)
                    )
                }
            }
        }
    }

    fun renderRoundedArtwork(
        context: Context,
        kind: RexWidgetKind,
        state: RexWidgetState,
        artworkBytes: ByteArray?,
        palette: RexWidgetPalette,
        bucket: RexWidgetSizeBucket
    ): Bitmap {
        val sizePx = when (bucket) {
            RexWidgetSizeBucket.COMPACT -> 72
            RexWidgetSizeBucket.MEDIUM -> 88
            RexWidgetSizeBucket.WIDE -> 104
        }.coerceIn(MIN_BITMAP_SIDE_PX, 256)
        val radiusPx = sizePx * 0.19f
        val artHash = computeArtHash(artworkBytes)
        val cacheKey = buildCacheKey("art", kind, state, palette, bucket, artHash, sizePx, sizePx)
        bitmapCache.get(cacheKey)?.let { if (!it.isRecycled) return it }

        val src = decodeBoundedArtwork(artworkBytes, sizePx * 2)
            ?: decodeBrandLogo(context, sizePx)
        val out = renderRoundedArtworkFromBitmap(src, state.hasTrack, palette, sizePx, radiusPx)
        bitmapCache.put(cacheKey, out)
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
                canvas.drawColor(withAlpha(palette.cardBackground, 36))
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
            color = if (palette.isLight) withAlpha(Color.BLACK, 28) else withAlpha(Color.WHITE, 46)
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

    fun renderVinylTurntableScene(
        context: Context,
        state: RexWidgetState,
        artworkBytes: ByteArray?,
        palette: RexWidgetPalette,
        bucket: RexWidgetSizeBucket
    ): Bitmap {
        val sizePx = when (bucket) {
            RexWidgetSizeBucket.COMPACT -> 160
            RexWidgetSizeBucket.MEDIUM -> 200
            RexWidgetSizeBucket.WIDE -> 256
        }.coerceIn(MIN_BITMAP_SIDE_PX, MAX_BITMAP_SIDE_PX)
        val artHash = computeArtHash(artworkBytes)
        val cacheKey = buildCacheKey("vinyl", RexWidgetKind.VINYL_TURNTABLE, state, palette, bucket, artHash, sizePx, sizePx)
        bitmapCache.get(cacheKey)?.let { if (!it.isRecycled) return it }

        val labelArt = decodeBoundedArtwork(artworkBytes, (sizePx * 0.65f).roundToInt())
            ?: decodeBrandLogo(context, (sizePx * 0.65f).roundToInt())
        val tonearm = decodeTonearmBounded(context, (sizePx * 0.72f).roundToInt())

        val out = renderVinylTurntableBitmap(
            labelBitmap = labelArt,
            tonearmBitmap = tonearm,
            isPlaying = state.isPlaying,
            palette = palette,
            sizePx = sizePx
        )
        bitmapCache.put(cacheKey, out)
        return out
    }

    internal fun renderVinylTurntableBitmap(
        labelBitmap: Bitmap?,
        tonearmBitmap: Bitmap?,
        isPlaying: Boolean,
        palette: RexWidgetPalette,
        sizePx: Int
    ): Bitmap {
        val s = sizePx.coerceIn(MIN_BITMAP_SIDE_PX, MAX_BITMAP_SIDE_PX)
        val out = Bitmap.createBitmap(s, s, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(out)
        val sf = s.toFloat()

        // Coupled platter + tonearm geometry calibrated so both rest (-3.5°) and playing (+21°) stay inside bounds
        val cx = sf * 0.42f
        val cy = sf * 0.51f
        val r = sf * 0.40f
        val labelR = r * 0.465f

        // 1) Soft ambient platter shadow
        val shadowPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            shader = RadialGradient(
                cx + sf * 0.01f, cy + sf * 0.025f, r * 1.07f,
                intArrayOf(
                    withAlpha(Color.BLACK, if (palette.isLight) 72 else 148),
                    withAlpha(Color.BLACK, if (palette.isLight) 24 else 58),
                    Color.TRANSPARENT
                ),
                floatArrayOf(0.75f, 0.90f, 1.0f),
                Shader.TileMode.CLAMP
            )
        }
        canvas.drawCircle(cx + sf * 0.01f, cy + sf * 0.025f, r * 1.07f, shadowPaint)

        // 2) Pressed vinyl disc base + outer rim bevel
        val discPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            shader = RadialGradient(
                cx - r * 0.16f, cy - r * 0.16f, r * 1.15f,
                intArrayOf(Color.parseColor("#24262B"), Color.parseColor("#111215"), Color.parseColor("#08090B")),
                floatArrayOf(0f, 0.55f, 1f),
                Shader.TileMode.CLAMP
            )
        }
        canvas.drawCircle(cx, cy, r, discPaint)

        val bevelPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.STROKE
            strokeWidth = max(1f, sf * 0.008f)
            color = withAlpha(Color.WHITE, 56)
        }
        canvas.drawCircle(cx, cy, r - bevelPaint.strokeWidth * 0.5f, bevelPaint)

        // 3) Concentric micro-grooves
        val groovePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.STROKE
            strokeWidth = max(0.6f, sf * 0.0032f)
        }
        val grooveCount = 22
        val grooveInner = labelR * 1.12f
        val grooveOuter = r * 0.965f
        for (i in 0 until grooveCount) {
            val t = i.toFloat() / max(1, grooveCount - 1)
            val gr = grooveInner + (grooveOuter - grooveInner) * t
            val alpha = if (i % 6 == 0) 34 else if (i % 2 == 0) 18 else 10
            groovePaint.color = withAlpha(Color.WHITE, alpha)
            canvas.drawCircle(cx, cy, gr, groovePaint)
        }

        // 4) Diagonal twin specular light sheen wedges (classic vinyl reflection)
        val sheenClip = Path().apply { addCircle(cx, cy, r * 0.985f, Path.Direction.CW) }
        canvas.save()
        canvas.clipPath(sheenClip)
        val sheenPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = withAlpha(Color.WHITE, 26)
        }
        val sheenArc = RectF(cx - r, cy - r, cx + r, cy + r)
        canvas.drawArc(sheenArc, -58f, 34f, true, sheenPaint)
        canvas.drawArc(sheenArc, 122f, 34f, true, sheenPaint)
        sheenPaint.color = withAlpha(palette.modeAccent, 18)
        canvas.drawArc(sheenArc, -24f, 16f, true, sheenPaint)
        canvas.drawArc(sheenArc, 156f, 16f, true, sheenPaint)
        canvas.restore()

        // 5) Circular album-art center label + subtle collar ring
        val labelRect = RectF(cx - labelR, cy - labelR, cx + labelR, cy + labelR)
        val labelPath = Path().apply { addCircle(cx, cy, labelR, Path.Direction.CW) }
        canvas.save()
        canvas.clipPath(labelPath)
        if (labelBitmap != null && !labelBitmap.isRecycled) {
            drawCenterCropped(canvas, labelBitmap, labelRect)
        } else {
            val labelGrad = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                shader = LinearGradient(
                    labelRect.left, labelRect.top, labelRect.right, labelRect.bottom,
                    palette.modeAccent, palette.modeSecondaryAccent,
                    Shader.TileMode.CLAMP
                )
            }
            canvas.drawOval(labelRect, labelGrad)
        }
        canvas.restore()

        val labelRingPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.STROKE
            strokeWidth = max(1f, sf * 0.01f)
            color = withAlpha(palette.modeAccent, 150)
        }
        canvas.drawCircle(cx, cy, labelR, labelRingPaint)

        // 6) Metallic spindle collar & center pin
        val collarR = max(3f, r * 0.088f)
        val collarPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.parseColor("#1B1D22")
        }
        canvas.drawCircle(cx, cy, collarR, collarPaint)
        val pinR = max(1.8f, r * 0.044f)
        val pinPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            shader = LinearGradient(
                cx - pinR, cy - pinR, cx + pinR, cy + pinR,
                Color.parseColor("#F5F7FA"), Color.parseColor("#7D838E"),
                Shader.TileMode.CLAMP
            )
        }
        canvas.drawCircle(cx, cy, pinR, pinPaint)

        // 7) Recessed gimbal mount boss + arm rest post
        val armH = r * 2f * 0.87f
        val armW = armH * TONEARM_ASPECT
        val gimbalX = cx + r * 1.13f
        val gimbalY = cy - r * 0.58f
        val bossR = r * 0.215f
        val bossBg = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = if (palette.isLight) Color.parseColor("#D8D1C6") else Color.parseColor("#141518")
        }
        val bossStroke = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.STROKE
            strokeWidth = max(1f, sf * 0.008f)
            color = if (palette.isLight) withAlpha(Color.BLACK, 45) else withAlpha(Color.WHITE, 55)
        }
        canvas.drawCircle(gimbalX, gimbalY, bossR, bossBg)
        canvas.drawCircle(gimbalX, gimbalY, bossR, bossStroke)

        val restX = min(sf * 0.94f, gimbalX + r * 0.04f)
        val restY = min(sf * 0.90f, gimbalY + r * 1.18f)
        val restR = max(2.5f, sf * 0.022f)
        canvas.drawCircle(restX, restY, restR, bossBg)
        canvas.drawCircle(restX, restY, restR, bossStroke)

        // 8) Rotated chrome S-tonearm (photographic drawable if available, clean fallback arm otherwise)
        val angleDeg = if (isPlaying) TONEARM_ANGLE_PLAYING_DEG else TONEARM_ANGLE_PAUSED_DEG
        val pivotSrcX = armW * TONEARM_PIVOT_X
        val pivotSrcY = armH * TONEARM_PIVOT_Y

        if (tonearmBitmap != null && !tonearmBitmap.isRecycled) {
            val scaleX = armW / tonearmBitmap.width.toFloat()
            val scaleY = armH / tonearmBitmap.height.toFloat()

            // Silhouette drop shadow
            val armShadowMatrix = Matrix().apply {
                postScale(scaleX, scaleY)
                postRotate(angleDeg, pivotSrcX, pivotSrcY)
                postTranslate(gimbalX - pivotSrcX + sf * 0.018f, gimbalY - pivotSrcY + sf * 0.026f)
            }
            val armShadowPaint = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG).apply {
                colorFilter = PorterDuffColorFilter(
                    withAlpha(Color.BLACK, if (palette.isLight) 68 else 120),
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
            // Vector fallback (keeps tests & missing-asset states clean)
            canvas.save()
            canvas.rotate(angleDeg, gimbalX, gimbalY)
            val fallbackArmPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                color = Color.parseColor("#CBD2DC")
                strokeWidth = max(2f, sf * 0.02f)
                strokeCap = Paint.Cap.ROUND
            }
            canvas.drawLine(gimbalX, gimbalY, gimbalX - sf * 0.01f, gimbalY + armH * 0.72f, fallbackArmPaint)
            canvas.drawCircle(gimbalX, gimbalY, bossR * 0.52f, fallbackArmPaint)
            val headPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.parseColor("#1D1F24") }
            canvas.drawRect(
                gimbalX - sf * 0.04f,
                gimbalY + armH * 0.68f,
                gimbalX + sf * 0.02f,
                gimbalY + armH * 0.77f,
                headPaint
            )
            canvas.restore()
        }

        return out
    }

    fun renderLiquidGlassBackdrop(
        context: Context,
        kind: RexWidgetKind,
        state: RexWidgetState,
        artworkBytes: ByteArray?,
        palette: RexWidgetPalette,
        bucket: RexWidgetSizeBucket
    ): Bitmap {
        val (widthPx, heightPx, radiusDpRatio) = when {
            kind == RexWidgetKind.COMPACT_BAR -> when (bucket) {
                RexWidgetSizeBucket.COMPACT -> Triple(200, 56, 0.34f)
                RexWidgetSizeBucket.MEDIUM -> Triple(256, 64, 0.32f)
                RexWidgetSizeBucket.WIDE -> Triple(320, 64, 0.32f)
            }
            kind == RexWidgetKind.QUICK_HUB -> when (bucket) {
                RexWidgetSizeBucket.COMPACT -> Triple(160, 160, 0.16f)
                RexWidgetSizeBucket.MEDIUM -> Triple(256, 144, 0.16f)
                RexWidgetSizeBucket.WIDE -> Triple(320, 144, 0.16f)
            }
            else -> when (bucket) {
                RexWidgetSizeBucket.COMPACT -> Triple(200, 120, 0.18f)
                RexWidgetSizeBucket.MEDIUM -> Triple(256, 128, 0.18f)
                RexWidgetSizeBucket.WIDE -> Triple(320, 144, 0.17f)
            }
        }
        val artHash = computeArtHash(artworkBytes)
        val cacheKey = buildCacheKey("glass", kind, state, palette, bucket, artHash, widthPx, heightPx)
        bitmapCache.get(cacheKey)?.let { if (!it.isRecycled) return it }

        val src = decodeBoundedArtwork(artworkBytes, 128)
        val out = renderLiquidGlassCardBitmap(
            artworkBitmap = src,
            palette = palette,
            widthPx = widthPx,
            heightPx = heightPx,
            cornerRadiusPx = min(widthPx, heightPx) * radiusDpRatio
        )
        bitmapCache.put(cacheKey, out)
        return out
    }

    internal fun renderLiquidGlassCardBitmap(
        artworkBitmap: Bitmap?,
        palette: RexWidgetPalette,
        widthPx: Int,
        heightPx: Int,
        cornerRadiusPx: Float
    ): Bitmap {
        val w = widthPx.coerceIn(MIN_BITMAP_SIDE_PX, MAX_BITMAP_SIDE_PX)
        val h = heightPx.coerceIn(MIN_BITMAP_SIDE_PX, MAX_BITMAP_SIDE_PX)
        val out = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(out)
        val rect = RectF(0f, 0f, w.toFloat(), h.toFloat())
        val clipPath = Path().apply { addRoundRect(rect, cornerRadiusPx, cornerRadiusPx, Path.Direction.CW) }

        canvas.save()
        canvas.clipPath(clipPath)

        // 1) Downsampled blurred artwork (or atmospheric mode gradient when idle)
        val smallW = max(16, min(72, w / 4))
        val smallH = max(16, min(72, h / 4))
        val tinyBase = Bitmap.createBitmap(smallW, smallH, Bitmap.Config.ARGB_8888)
        val tinyCanvas = Canvas(tinyBase)
        val tinyRect = RectF(0f, 0f, smallW.toFloat(), smallH.toFloat())
        if (artworkBitmap != null && !artworkBitmap.isRecycled) {
            drawCenterCropped(tinyCanvas, artworkBitmap, tinyRect)
        } else {
            val baseGrad = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                shader = LinearGradient(
                    0f, 0f, smallW.toFloat(), smallH.toFloat(),
                    intArrayOf(
                        blend(palette.cardBackground, palette.modeAccent, if (palette.isLight) 0.34f else 0.56f),
                        palette.cardSecondary,
                        blend(palette.cardBackground, palette.modeSecondaryAccent, if (palette.isLight) 0.32f else 0.52f)
                    ),
                    floatArrayOf(0f, 0.52f, 1f),
                    Shader.TileMode.CLAMP
                )
            }
            tinyCanvas.drawRect(tinyRect, baseGrad)
        }

        val blurred = stackBlur(tinyBase, radius = 5)
        val drawPaint = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG)
        canvas.drawBitmap(blurred, Rect(0, 0, blurred.width, blurred.height), rect, drawPaint)

        // 2) Subtle chromatic mode/art radial glow in opposing corners
        val accentTint = extractAccentColor(artworkBitmap, palette.modeAccent)
        val glowTop = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            shader = RadialGradient(
                w * 0.16f, h * 0.18f, max(w, h) * 0.62f,
                withAlpha(accentTint, if (palette.isLight) 62 else 96),
                Color.TRANSPARENT,
                Shader.TileMode.CLAMP
            )
        }
        canvas.drawRect(rect, glowTop)

        val glowBottom = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            shader = RadialGradient(
                w * 0.88f, h * 0.90f, max(w, h) * 0.58f,
                withAlpha(palette.modeSecondaryAccent, if (palette.isLight) 48 else 78),
                Color.TRANSPARENT,
                Shader.TileMode.CLAMP
            )
        }
        canvas.drawRect(rect, glowBottom)

        // 3) Translucent frosted glass wash (calibrated so text contrast holds on any art)
        canvas.drawColor(palette.glassWash)

        // 4) Soft diagonal optical sheen ribbon across top-left glass pane
        val sheenPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            shader = LinearGradient(
                0f, 0f, w * 0.72f, h * 0.85f,
                intArrayOf(
                    withAlpha(Color.WHITE, if (palette.isLight) 115 else 54),
                    withAlpha(Color.WHITE, if (palette.isLight) 38 else 14),
                    Color.TRANSPARENT
                ),
                floatArrayOf(0f, 0.34f, 0.72f),
                Shader.TileMode.CLAMP
            )
        }
        canvas.drawRect(rect, sheenPaint)

        canvas.restore()

        // 5) Crisp top/diagonal specular rim highlight
        val strokeW = max(1.4f, min(w, h) * 0.015f)
        val half = strokeW * 0.5f
        val rimRect = RectF(half, half, w - half, h - half)
        val rimRadius = max(0f, cornerRadiusPx - half)
        val rimPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.STROKE
            strokeWidth = strokeW
            shader = LinearGradient(
                0f, 0f, w.toFloat(), h.toFloat(),
                intArrayOf(
                    palette.glassRimTop,
                    withAlpha(Color.WHITE, if (palette.isLight) 120 else 48),
                    palette.glassRimBottom
                ),
                floatArrayOf(0f, 0.48f, 1f),
                Shader.TileMode.CLAMP
            )
        }
        canvas.drawRoundRect(rimRect, rimRadius, rimRadius, rimPaint)

        return out
    }

    /**
     * Pure Kotlin 2-pass separable sliding-window box blur (Gaussian approximation).
     * Runs identically on API 26–37 and JVM/Robolectric unit tests with zero native deps.
     */
    fun stackBlur(src: Bitmap, radius: Int): Bitmap {
        val w = src.width
        val h = src.height
        if (w <= 1 || h <= 1 || radius <= 0) {
            return src.copy(Bitmap.Config.ARGB_8888, false)
        }
        val r = radius.coerceIn(1, 24)
        val pixels = IntArray(w * h)
        val scratch = IntArray(w * h)
        src.getPixels(pixels, 0, w, 0, 0, w, h)

        repeat(2) {
            boxBlurHorizontal(pixels, scratch, w, h, r)
            boxBlurVertical(scratch, pixels, w, h, r)
        }

        val out = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
        out.setPixels(pixels, 0, w, 0, 0, w, h)
        return out
    }

    private fun boxBlurHorizontal(src: IntArray, dst: IntArray, w: Int, h: Int, radius: Int) {
        val window = radius * 2 + 1
        for (y in 0 until h) {
            val rowOffset = y * w
            var aSum = 0
            var rSum = 0
            var gSum = 0
            var bSum = 0
            for (k in -radius..radius) {
                val c = src[rowOffset + k.coerceIn(0, w - 1)]
                aSum += Color.alpha(c)
                rSum += Color.red(c)
                gSum += Color.green(c)
                bSum += Color.blue(c)
            }
            for (x in 0 until w) {
                dst[rowOffset + x] = Color.argb(aSum / window, rSum / window, gSum / window, bSum / window)
                val outC = src[rowOffset + (x - radius).coerceIn(0, w - 1)]
                val inC = src[rowOffset + (x + radius + 1).coerceIn(0, w - 1)]
                aSum += Color.alpha(inC) - Color.alpha(outC)
                rSum += Color.red(inC) - Color.red(outC)
                gSum += Color.green(inC) - Color.green(outC)
                bSum += Color.blue(inC) - Color.blue(outC)
            }
        }
    }

    private fun boxBlurVertical(src: IntArray, dst: IntArray, w: Int, h: Int, radius: Int) {
        val window = radius * 2 + 1
        for (x in 0 until w) {
            var aSum = 0
            var rSum = 0
            var gSum = 0
            var bSum = 0
            for (k in -radius..radius) {
                val c = src[k.coerceIn(0, h - 1) * w + x]
                aSum += Color.alpha(c)
                rSum += Color.red(c)
                gSum += Color.green(c)
                bSum += Color.blue(c)
            }
            for (y in 0 until h) {
                dst[y * w + x] = Color.argb(aSum / window, rSum / window, gSum / window, bSum / window)
                val outC = src[(y - radius).coerceIn(0, h - 1) * w + x]
                val inC = src[(y + radius + 1).coerceIn(0, h - 1) * w + x]
                aSum += Color.alpha(inC) - Color.alpha(outC)
                rSum += Color.red(inC) - Color.red(outC)
                gSum += Color.green(inC) - Color.green(outC)
                bSum += Color.blue(inC) - Color.blue(outC)
            }
        }
    }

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
                    val score = hsv[1] * (1f - kotlin.math.abs(hsv[2] - 0.62f))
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
        widthPx: Int,
        heightPx: Int
    ): String = buildString(96) {
        append(slot).append('|')
        append(state.trackId).append('|')
        append(kind.name).append('|')
        append(state.sourceKind.name).append('|')
        append(palette.effectiveTheme.name).append('|')
        append(if (palette.isLight) 'L' else 'D').append('|')
        append(if (palette.isAmoled) 'A' else 'N').append('|')
        append(if (state.isPlaying) 'P' else 'S').append('|')
        append(if (state.hasTrack) 'T' else 'E').append('|')
        append(bucket.name).append('|')
        append(artHash).append('|')
        append(widthPx).append('x').append(heightPx)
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
