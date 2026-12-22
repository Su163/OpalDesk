package io.github.lengsukq.opalcast.ui

import android.app.Activity
import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.widget.ImageView
import android.widget.ScrollView
import android.widget.TextView
import io.github.lengsukq.opalcast.R
import io.github.lengsukq.opalcast.net.RemoteFileSession
import io.github.lengsukq.opaldesk.l10n.packString
import java.io.File
import java.io.IOException
import java.util.Locale

/** Explicit, size-bounded preview; never launch executable content or resolve a remote URI. */
internal object CastFilePreview {
    enum class Kind { TEXT, IMAGE }
    sealed class Content {
        data class Text(val value: String) : Content()
        data class Image(val value: Bitmap) : Content()
    }
    fun kind(name: String, size: Long): Kind? = when(name.substringAfterLast('.', "").lowercase(Locale.ROOT)) {
        "txt","md","csv","log","json" -> Kind.TEXT.takeIf { size in 0..98_304L }
        "jpg","jpeg","png","webp" -> Kind.IMAGE.takeIf { size in 1..4_194_304L }
        else -> null
    }
    fun read(ctx: Context, remote: RemoteFileSession, entry: RemoteFileSession.Entry, type: Kind): Content {
        require(kind(entry.name, entry.size) == type)
        val file = File.createTempFile("cast-preview-", ".tmp", ctx.cacheDir)
        try {
            remote.download(entry.path, file, entry.size) { _,_ -> }
            if (file.length() != entry.size) throw IOException(ctx.packString(R.string.cast_file_preview_failed))
            if (type == Kind.TEXT) return Content.Text(file.readText(Charsets.UTF_8))
            val opts = BitmapFactory.Options().apply { inJustDecodeBounds = true }
            BitmapFactory.decodeFile(file.path, opts)
            if (opts.outWidth !in 1..32768 || opts.outHeight !in 1..32768) throw IOException(ctx.packString(R.string.cast_file_preview_failed))
            opts.inSampleSize = 1
            while (maxOf(opts.outWidth, opts.outHeight) / opts.inSampleSize > 1024) opts.inSampleSize *= 2
            opts.inJustDecodeBounds = false
            return Content.Image(BitmapFactory.decodeFile(file.path, opts) ?: throw IOException(ctx.packString(R.string.cast_file_preview_failed)))
        } finally { file.delete() }
    }
    fun show(activity: Activity, name: String, content: Content) {
        val view = when(content) {
            is Content.Image -> ImageView(activity).apply {
                adjustViewBounds = true; scaleType = ImageView.ScaleType.FIT_CENTER
                setImageBitmap(content.value); contentDescription = name
            }
            is Content.Text -> ScrollView(activity).apply { addView(TextView(activity).apply {
                text = content.value; setTextIsSelectable(true); setTextColor(OpalCastTheme.resolve(activity).inkPrimary)
            }) }
        }
        OpalCastTheme.dialogBuilder(activity).setTitle(name).setView(view).setPositiveButton(android.R.string.ok,null).show()
    }
}
