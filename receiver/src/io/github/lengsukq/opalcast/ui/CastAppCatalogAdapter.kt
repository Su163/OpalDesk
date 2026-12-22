package io.github.lengsukq.opalcast.ui

import android.app.Activity
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Typeface
import android.util.Base64
import android.util.LruCache
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.text.TextUtils
import android.widget.*
import io.github.lengsukq.opalcast.R
import io.github.lengsukq.opalcast.net.OpalCastClient
import io.github.lengsukq.opaldesk.l10n.packString
import java.util.concurrent.ArrayBlockingQueue
import java.util.concurrent.ThreadPoolExecutor
import java.util.concurrent.TimeUnit

internal data class CastCatalogRow(val entry: OpalCastClient.RemoteAppEntry, val favorite: Boolean, val rank: Int,
                                  val profile: String, val showPackage: Boolean) {
    val id: String get() = entry.appKey + "/" + entry.cls
}

/** Visible rows are recycled by ListView. Bind clicks to the current model, not a stale catalog response. */
internal class CastAppCatalogAdapter(private val activity: Activity,
    private val launch: (OpalCastClient.RemoteAppEntry) -> Unit,
    private val toggle: (OpalCastClient.RemoteAppEntry) -> Unit) : BaseAdapter() {
    private val pal = OpalCastTheme.resolve(activity)
    private val icons = CastCatalogIcons()
    private var rows = emptyList<CastCatalogRow>()
    private val ids = mutableMapOf<String, Long>()
    private var nextId = 0L

    fun submit(value: List<CastCatalogRow>): Boolean {
        val changed = rows != value
        rows = value
        if (changed) notifyDataSetChanged()
        return changed
    }
    fun rowAt(index: Int) = rows.getOrNull(index)
    fun close() = icons.close()
    override fun getCount() = rows.size
    override fun getItem(position: Int) = rows[position]
    override fun getItemId(position: Int) = ids.getOrPut(rows[position].id) { ++nextId }
    override fun hasStableIds() = true
    private fun dp(n: Int) = OpalCastTheme.dp(activity, n)

    private inner class Cell {
        var item: CastCatalogRow? = null
        val row = LinearLayout(activity).apply {
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(9),dp(4),dp(6),dp(4))
            isFocusable = true
            setOnClickListener { item?.let { model -> launch(latest(model)) } }
        }
        val glyph = TextView(activity).apply {
            gravity=Gravity.CENTER; setTextColor(pal.accent); textSize=13f
            background=OpalCastTheme.roundedDrawable(activity,pal.accentSoft,9,pal.accentBorder,0.7f)
        }
        val image = ImageView(activity).apply { scaleType = ImageView.ScaleType.FIT_CENTER }
        val title = text(pal.inkPrimary,15f).apply { setTypeface(typeface,Typeface.BOLD) }
        val detail = text(pal.inkMuted,12f)
        val star = OpalCastTheme.buildPillButton(activity,"☆",pal.chipBg,pal.accent) {
            item?.let { toggle(latest(it)) }
        }
        val group = FrameLayout(activity).apply { addView(glyph,FrameLayout.LayoutParams(-1,-1)); addView(image,FrameLayout.LayoutParams(-1,-1)) }
        init {
            row.addView(group,LinearLayout.LayoutParams(dp(34),dp(34)).apply { marginEnd=dp(10) })
            row.addView(LinearLayout(activity).apply { orientation=LinearLayout.VERTICAL; addView(title);addView(detail) },
                LinearLayout.LayoutParams(0,-2,1f))
            row.addView(star)
        }
        private fun text(color:Int, size:Float)=TextView(activity).apply {
            setTextColor(color);textSize=size; maxLines=1; ellipsize=TextUtils.TruncateAt.END
        }
        fun bind(value: CastCatalogRow) {
            if (item == value) { item=value; return }
            item=value
            row.tag="launch:"+value.id
            star.tag="favorite:"+value.id
            title.text=value.entry.label
            detail.text=listOfNotNull(value.profile.takeIf{it.isNotEmpty()},value.entry.pkg.takeIf{value.showPackage}).joinToString(" · ")
            detail.visibility=if(detail.text.isEmpty()) View.GONE else View.VISIBLE
            star.text=if(value.favorite) "★" else "☆"
            star.isSelected=value.favorite
            star.contentDescription=activity.packString(if(value.favorite) R.string.workspace_unfavorite else R.string.workspace_favorite)+" · "+value.entry.label
            glyph.text=value.entry.label.take(2)
            icons.bind(value.entry.iconPng,image,glyph)
        }
    }
    // Identical catalog rows can arrive as new instances. Fullscreen activation requires the newest instance.
    private fun latest(row: CastCatalogRow) = rows.firstOrNull { it.id==row.id }?.entry ?: row.entry
    override fun getView(position:Int, convert:View?, parent:ViewGroup):View {
        val cell = (convert as? FrameLayout)?.tag as? Cell ?: Cell()
        cell.bind(rows[position])
        return (convert as? FrameLayout) ?: FrameLayout(activity).apply { tag=cell; addView(cell.row) }
    }
}

/** Remote PNGs are optional. Check bounds off the UI thread; recycled rows only receive their own icon. */
private class CastCatalogIcons {
    private val cache = object : LruCache<String,Bitmap>(2*1024*1024) {
        override fun sizeOf(key:String,value:Bitmap) = key.length*2 + value.byteCount
    }
    private val worker = ThreadPoolExecutor(1,1,5,TimeUnit.SECONDS,ArrayBlockingQueue(64),ThreadPoolExecutor.DiscardPolicy())
    @Volatile private var closed=false
    fun close() { closed=true; worker.shutdownNow(); cache.evictAll() }
    fun bind(data:String, image:ImageView,glyph:TextView) {
        image.tag=data; image.setImageDrawable(null);glyph.visibility=View.VISIBLE
        if(data.isEmpty() || closed) return
        fun apply(icon:Bitmap) { if(!closed && image.tag==data) { image.setImageBitmap(icon); glyph.visibility=View.INVISIBLE } }
        cache.get(data)?.let { apply(it);return }
        worker.execute {
            if(closed) return@execute
            val icon = runCatching {
                val raw=Base64.decode(data,Base64.DEFAULT)
                if(raw.size < 24 || !raw.take(8).toByteArray().contentEquals(byteArrayOf(-119,80,78,71,13,10,26,10))) return@runCatching null
                val options=BitmapFactory.Options().apply { inJustDecodeBounds=true }
                BitmapFactory.decodeByteArray(raw,0,raw.size,options)
                if(options.outWidth !in 1..512 || options.outHeight !in 1..512) return@runCatching null
                options.inSampleSize=1
                while(maxOf(options.outWidth,options.outHeight)/options.inSampleSize>96) options.inSampleSize*=2
                options.inJustDecodeBounds=false
                BitmapFactory.decodeByteArray(raw,0,raw.size,options)
            }.getOrNull() ?: return@execute
            if (!closed) { cache.put(data,icon); image.post { apply(icon) } }
        }
    }
}
