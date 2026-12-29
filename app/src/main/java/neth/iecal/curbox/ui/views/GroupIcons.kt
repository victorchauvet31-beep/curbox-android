package neth.iecal.curbox.ui.views

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Path
import android.graphics.drawable.BitmapDrawable
import android.graphics.drawable.Drawable
import android.net.Uri
import android.view.View
import androidx.appcompat.content.res.AppCompatResources
import com.google.android.material.color.MaterialColors
import neth.iecal.curbox.R
import neth.iecal.curbox.data.models.AppGroup
import neth.iecal.curbox.utils.SiteIcons
import java.io.File
import java.util.UUID

/**
 * The picture of a group: the emoji or image the user chose, or else the icons of its first
 * apps and websites and how many more there are, in the space of one icon.
 */
object GroupIcons {
    const val EMOJI = "emoji:"
    const val FILE = "file:"
    private const val IMAGE_SIZE = 160
    private const val FOLDER = "group_icons"

    private val LOGOS = mapOf(
        "youtube.com" to R.drawable.logo_youtube,
        "youtu.be" to R.drawable.logo_youtube,
        "music.youtube.com" to R.drawable.logo_youtubemusic,
        "netflix.com" to R.drawable.logo_netflix,
        "twitch.tv" to R.drawable.logo_twitch,
        "instagram.com" to R.drawable.logo_instagram,
        "facebook.com" to R.drawable.logo_facebook,
        "fb.com" to R.drawable.logo_facebook,
        "tiktok.com" to R.drawable.logo_tiktok,
        "x.com" to R.drawable.logo_x,
        "twitter.com" to R.drawable.logo_x,
        "reddit.com" to R.drawable.logo_reddit,
        "snapchat.com" to R.drawable.logo_snapchat,
        "discord.com" to R.drawable.logo_discord,
        "discord.gg" to R.drawable.logo_discord,
        "geforcenow.com" to R.drawable.logo_nvidia,
        "play.geforcenow.com" to R.drawable.logo_nvidia,
        "nvidia.com" to R.drawable.logo_nvidia,
        "playstation.com" to R.drawable.logo_playstation,
        "steampowered.com" to R.drawable.logo_steam,
        "steamcommunity.com" to R.drawable.logo_steam,
        "roblox.com" to R.drawable.logo_roblox,
        "epicgames.com" to R.drawable.logo_epicgames,
        "pinterest.com" to R.drawable.logo_pinterest,
        "pinterest.fr" to R.drawable.logo_pinterest,
        "whatsapp.com" to R.drawable.logo_whatsapp,
        "telegram.org" to R.drawable.logo_telegram,
        "spotify.com" to R.drawable.logo_spotify,
        "crunchyroll.com" to R.drawable.logo_crunchyroll,
        "kick.com" to R.drawable.logo_kick,
        "threads.net" to R.drawable.logo_threads,
        "threads.com" to R.drawable.logo_threads,
        "bsky.app" to R.drawable.logo_bluesky,
        "tumblr.com" to R.drawable.logo_tumblr,
        "vinted.fr" to R.drawable.logo_vinted,
        "vinted.com" to R.drawable.logo_vinted,
        "aliexpress.com" to R.drawable.logo_aliexpress,
        "ebay.fr" to R.drawable.logo_ebay,
        "ebay.com" to R.drawable.logo_ebay,
        "wikipedia.org" to R.drawable.logo_wikipedia,
        "google.com" to R.drawable.logo_google,
        "google.fr" to R.drawable.logo_google,
        "deezer.com" to R.drawable.logo_deezer,
        "dailymotion.com" to R.drawable.logo_dailymotion
    )

    /** What the user chose for the group, or null for the automatic icon or a lost image. */
    fun chosen(view: View, icon: String): Drawable? {
        val context = view.context
        return when {
            icon.startsWith(EMOJI) -> {
                val size = size(context)
                drawable(context, size) { canvas -> text(canvas, icon.removePrefix(EMOJI), size / 2f, size / 2f, size * 0.72f, 0) }
            }
            icon.startsWith(FILE) -> BitmapFactory.decodeFile(
                File(File(context.filesDir, FOLDER), File(icon.removePrefix(FILE)).name).path
            )?.let { BitmapDrawable(context.resources, it) }
            else -> null
        }
    }

    /** Null when the group has nothing to show a picture of. */
    fun of(view: View, group: AppGroup, appIcon: (String) -> Drawable?): Drawable? {
        chosen(view, group.icon)?.let { return it }
        val context = view.context
        val apps = group.selectedPackages.map(String::trim).distinct().mapNotNull(appIcon)
        val withLogo = mutableListOf<Drawable>()
        val letters = mutableListOf<String>()
        group.selectedKeywords.mapNotNull(SiteIcons::host).distinct().forEach { host ->
            val logo = SiteIcons.match(host, LOGOS)?.let { AppCompatResources.getDrawable(context, it) }
                ?: SiteIcons.match(host, SiteIcons.APPS)?.let(appIcon)
            when {
                logo != null -> withLogo += logo
                SiteIcons.match(host, SiteIcons.SHOPS.associateWith { true }) != null -> letters += "\uD83D\uDED2"
                else -> letters += host.take(1).uppercase()
            }
        }
        // Real icons come first, so letters only show when there is room left.
        val pictures = apps + withLogo
        val items: List<Any> = pictures + letters
        if (items.isEmpty()) return null
        if (items.size == 1 && pictures.size == 1) return pictures.first()
        val size = size(context)
        val cell = if (items.size == 1) size else size / 2
        val gap = cell / 12
        return drawable(context, size) { canvas ->
            items.take(3).forEachIndexed { index, item ->
                val left = index % 2 * cell
                val top = index / 2 * cell
                if (item is Drawable) {
                    // The same drawable can be on another row, so draw a copy of it.
                    val copy = item.constantState?.newDrawable()?.mutate() ?: item
                    copy.setBounds(left + gap, top + gap, left + cell - gap, top + cell - gap)
                    copy.draw(canvas)
                } else {
                    val x = left + cell / 2f
                    val y = top + cell / 2f
                    val circle = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                        color = MaterialColors.getColor(view, com.google.android.material.R.attr.colorSecondaryContainer)
                    }
                    canvas.drawCircle(x, y, cell / 2f - gap, circle)
                    text(
                        canvas, item as String, x, y, cell * 0.5f,
                        MaterialColors.getColor(view, com.google.android.material.R.attr.colorOnSecondaryContainer)
                    )
                }
            }
            if (items.size > 3) {
                text(
                    canvas, "+${items.size - 3}", cell * 1.5f, cell * 1.5f, cell * 0.55f,
                    MaterialColors.getColor(view, com.google.android.material.R.attr.colorOnSurfaceVariant)
                )
            }
        }
    }

    /** Copies a picture into Curbox, cut to a circle. Null if it can't be read. Blocking. */
    fun save(context: Context, uri: Uri): String? {
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        context.contentResolver.openInputStream(uri)?.use { BitmapFactory.decodeStream(it, null, bounds) }
        val shortSide = minOf(bounds.outWidth, bounds.outHeight)
        if (shortSide <= 0) return null
        val options = BitmapFactory.Options().apply { inSampleSize = maxOf(1, shortSide / IMAGE_SIZE) }
        val source = context.contentResolver.openInputStream(uri)
            ?.use { BitmapFactory.decodeStream(it, null, options) } ?: return null
        val side = minOf(source.width, source.height)
        val square = Bitmap.createBitmap(source, (source.width - side) / 2, (source.height - side) / 2, side, side)
        val out = Bitmap.createBitmap(IMAGE_SIZE, IMAGE_SIZE, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(out)
        canvas.clipPath(Path().apply { addCircle(IMAGE_SIZE / 2f, IMAGE_SIZE / 2f, IMAGE_SIZE / 2f, Path.Direction.CW) })
        canvas.drawBitmap(square, null, android.graphics.Rect(0, 0, IMAGE_SIZE, IMAGE_SIZE), Paint(Paint.FILTER_BITMAP_FLAG))
        val folder = File(context.filesDir, FOLDER).apply { mkdirs() }
        val file = File(folder, "${UUID.randomUUID()}.png")
        file.outputStream().use { out.compress(Bitmap.CompressFormat.PNG, 100, it) }
        return FILE + file.name
    }

    private fun size(context: Context) = (40 * context.resources.displayMetrics.density).toInt()

    private fun drawable(context: Context, size: Int, draw: (Canvas) -> Unit): Drawable {
        val bitmap = Bitmap.createBitmap(size, size, Bitmap.Config.ARGB_8888)
        draw(Canvas(bitmap))
        return BitmapDrawable(context.resources, bitmap)
    }

    private fun text(canvas: Canvas, value: String, x: Float, y: Float, textSize: Float, color: Int) {
        val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            textAlign = Paint.Align.CENTER
            this.textSize = textSize
            if (color != 0) this.color = color
        }
        canvas.drawText(value, x, y - (paint.ascent() + paint.descent()) / 2, paint)
    }
}
