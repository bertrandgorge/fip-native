package com.github.bertrandgorge.fipnative.playback

import android.content.Context
import android.content.res.AssetManager
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Typeface
import android.text.Layout
import android.text.StaticLayout
import android.text.TextPaint
import androidx.compose.ui.graphics.toArgb
import com.github.bertrandgorge.fipnative.data.Station
import com.github.bertrandgorge.fipnative.ui.colors
import java.io.ByteArrayOutputStream
import java.util.concurrent.ConcurrentHashMap

/**
 * Vignette par défaut d'une station, utilisée quand il n'y a pas de pochette. Sans elle,
 * Android Auto et le Bluetooth garderaient la pochette de la station précédente.
 *
 * Ce sont les logos du site radiofrance.fr, embarqués dans `assets/logos/<id station>.jpg|png`.
 * À défaut (station sans logo), on dessine le nom sur fond aux couleurs de la station.
 */
object StationArtwork {

    private const val LOGO_DIR = "logos"

    @Volatile
    private var assets: AssetManager? = null

    /** À appeler au démarrage (service, activité) ; sans ça, seules les vignettes dessinées servent. */
    fun init(context: Context) {
        if (assets == null) assets = context.applicationContext.assets
    }

    // Vignette dessinée volontairement petite : elle accompagne chaque station de la playlist
    // transmise aux contrôleurs (Media3 découpe la timeline, mais autant rester léger).
    private const val SIZE = 320
    private const val PADDING = 32
    private const val MAX_TEXT_SIZE = 48f
    private const val MIN_TEXT_SIZE = 24f

    private val cache = ConcurrentHashMap<String, ByteArray>()

    fun forStation(station: Station): ByteArray =
        cache.getOrPut(station.id) { loadLogo(station) ?: render(station) }

    private fun loadLogo(station: Station): ByteArray? {
        val am = assets ?: return null
        return listOf("jpg", "png").firstNotNullOfOrNull { ext ->
            runCatching { am.open("$LOGO_DIR/${station.id}.$ext").use { it.readBytes() } }.getOrNull()
        }
    }

    private fun render(station: Station): ByteArray {
        val colors = station.colors()
        val bitmap = Bitmap.createBitmap(SIZE, SIZE, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(bitmap)
        canvas.drawColor(colors.background.toArgb())

        val paint = TextPaint(Paint.ANTI_ALIAS_FLAG).apply {
            color = colors.content.toArgb()
            typeface = Typeface.DEFAULT_BOLD
        }
        val width = SIZE - 2 * PADDING
        var textSize = MAX_TEXT_SIZE
        var layout: StaticLayout
        do {
            paint.textSize = textSize
            layout = StaticLayout.Builder.obtain(station.fullName, 0, station.fullName.length, paint, width)
                .setAlignment(Layout.Alignment.ALIGN_CENTER)
                .build()
            textSize -= 2f
        } while (layout.height > width && textSize >= MIN_TEXT_SIZE)

        canvas.save()
        canvas.translate(PADDING.toFloat(), (SIZE - layout.height) / 2f)
        layout.draw(canvas)
        canvas.restore()

        val bytes = ByteArrayOutputStream().use { out ->
            bitmap.compress(Bitmap.CompressFormat.PNG, 100, out)
            out.toByteArray()
        }
        bitmap.recycle()
        return bytes
    }
}
