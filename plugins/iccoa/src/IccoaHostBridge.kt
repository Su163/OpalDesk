package io.github.lengsukq.opaldesk.extensions.iccoa

import android.os.ParcelFileDescriptor
import io.github.lengsukq.opaldesk.daemon.plugin.sdk.projection.ProjectionConnector
import java.lang.reflect.Method

/** Optional app-owned SDK methods, discovered through the loaded interface only. */
internal class IccoaHostBridge(
    private val host: ProjectionConnector.Host,
    settings: Map<String, String>,
) {
    private val dx = settings["offset_x"]?.toIntOrNull()?.coerceIn(-100,100) ?: 0
    private val dy = settings["offset_y"]?.toIntOrNull()?.coerceIn(-100,100) ?: 0
    private val configured = method("projectConfigured", Int::class.javaPrimitiveType!!,
        Int::class.javaPrimitiveType!!, Int::class.javaPrimitiveType!!, Int::class.javaPrimitiveType!!,
        String::class.java, ParcelFileDescriptor::class.java)
    private val mapper = method("mapReceiverTouch", Int::class.javaPrimitiveType!!, Int::class.javaPrimitiveType!!,
        Int::class.javaPrimitiveType!!, Int::class.javaPrimitiveType!!, Int::class.javaPrimitiveType!!)
    private val rawMapper = method("mapReceiverTouchRaw", Int::class.javaPrimitiveType!!, Int::class.javaPrimitiveType!!,
        Int::class.javaPrimitiveType!!, Int::class.javaPrimitiveType!!, Int::class.javaPrimitiveType!!,
        Int::class.javaPrimitiveType!!, Int::class.javaPrimitiveType!!)
    private val diagnostics = method("reportReceiverInputDiagnostics", String::class.java)

    private fun method(name: String, vararg parameters: Class<*>): Method? =
        try { ProjectionConnector.Host::class.java.getMethod(name, *parameters) }
        catch (_: NoSuchMethodException) { null }

    fun project(plan: IccoaDisplayPlan, calibrationKey: String, media: ParcelFileDescriptor): ParcelFileDescriptor? {
        // Only an unavailable interface means legacy. Never retry a rejected configured request.
        return if (configured == null) host.project(plan.width, plan.height, plan.fps, media)
        else configured.invoke(host, plan.width, plan.height, plan.fps, plan.dpi, calibrationKey, media) as? ParcelFileDescriptor
    }

    /** Null means intentionally do not inject. Existing host owns calibrated or legacy offset mapping. */
    fun touch(event: CarTouch, width: Int, height: Int): CarTouch? {
        val method = mapper
        if (method == null) {
            fun x(p: Int) = if (p < 0) -1 else (p + dx).coerceIn(0, width - 1)
            fun y(p: Int) = if (p < 0) -1 else (p + dy).coerceIn(0, height - 1)
            return event.copy(x=x(event.x), y=y(event.y), x2=x(event.x2), y2=y(event.y2))
        }
        val points = runCatching {
            method.invoke(host,event.action or (event.index shl 8),event.x,event.y,event.x2,event.y2) as? IntArray
        }.getOrNull() ?: return null
        return mapped(event,points,width,height)
    }

    /** A new host maps unclipped receiver pixels. Legacy ABI is the only legitimate fallback. */
    fun touchRaw(wire: CarlinkWireTouch, video: IccoaVideoConfig, plan: IccoaDisplayPlan): CarTouch? {
        val event = wire.points
        val method = rawMapper
        if (method != null) {
            val result = try {
                method.invoke(host,event.action or (event.index shl 8),event.x,event.y,event.x2,event.y2,
                    wire.sourceWidth,wire.sourceHeight)
            } catch (_: ReflectiveOperationException) { return null }
            if (result != null) return (result as? IntArray)?.let { mapped(event,it,plan.width,plan.height) }
            // A default optional method returns null to explicitly indicate an older host implementation.
        }
        return touch(plan.touch(wire.toVideo(video),video),plan.width,plan.height)
    }

    private fun mapped(event: CarTouch, points: IntArray, width: Int, height: Int): CarTouch? {
        if (points.size != 4 || points[0] !in 0 until width || points[1] !in 0 until height) return null
        val secondValid = if (event.x2 < 0) points[2] == -1 && points[3] == -1
            else points[2] in 0 until width && points[3] in 0 until height
        if (!secondValid) return null
        return event.copy(x=points[0],y=points[1],x2=points[2],y2=points[3])
    }

    fun report(summary: String) { runCatching { diagnostics?.invoke(host, summary) } }
}
