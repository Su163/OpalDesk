package io.github.lengsukq.opaldesk.plugins

import android.content.Context

/** Only hashes supplied after verified pairing are accepted; transient peers never touch disk. */
internal interface CarTouchStore { fun read(key:String):CarTouchFit?; fun write(key:String,fit:CarTouchFit?) }
private val identity = Regex("[0-9a-f]{64}")
internal fun carTouchStorageKey(token:String,g:CarGeometry) =
    token.takeIf(identity::matches)?.let { "$it:${g.width}x${g.height}" }

internal class CarTouchPreferences(context:Context) : CarTouchStore {
    private val prefs = context.applicationContext.getSharedPreferences("verified-car-touch-v1",Context.MODE_PRIVATE)
    private companion object { const val MAX_ENTRIES = 32 }

    override fun read(key:String):CarTouchFit? = CarTouchFit.deserialize(prefs.getString(key,null)?.substringAfter('|'))

    override fun write(key:String, fit:CarTouchFit?) {
        val editor = prefs.edit()
        if (fit == null) editor.remove(key) else {
            val previous = prefs.all.filterKeys { it != key }
            previous.entries.sortedBy { (it.value as? String)?.substringBefore('|')?.toLongOrNull() ?: 0L }
                .take((previous.size - MAX_ENTRIES + 1).coerceAtLeast(0)).forEach { editor.remove(it.key) }
            editor.putString(key,"${System.currentTimeMillis()}|${fit.serialize()}")
        }
        editor.apply()
    }
}
