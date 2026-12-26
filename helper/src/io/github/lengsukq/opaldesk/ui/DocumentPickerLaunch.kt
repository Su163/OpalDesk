package io.github.lengsukq.opaldesk.ui

import android.content.ActivityNotFoundException
import android.content.Context
import android.widget.Toast
import androidx.annotation.StringRes
import io.github.lengsukq.opaldesk.R
import io.github.lengsukq.opaldesk.diagnostics.OpalLogStore
import io.github.lengsukq.opaldesk.l10n.packString

internal enum class DocumentPickerFailure(@StringRes private val messageRes: Int) {
    NO_HANDLER(R.string.document_picker_missing),
    SYSTEM_RESTRICTED(R.string.document_picker_restricted),
    LAUNCH_FAILED(R.string.document_picker_launch_failed);

    fun message(context: Context): String = context.packString(messageRes)
    fun show(context: Context) = Toast.makeText(context, message(context), Toast.LENGTH_LONG).show()
}

/** Resolve at launch: package visibility is not proof that the system picker cannot open. */
internal fun launchDocumentPicker(onFailure: (DocumentPickerFailure) -> Unit, launch: () -> Unit) {
    val error = try {
        launch()
        return
    } catch (failure: RuntimeException) {
        failure
    }
    val failure = when (error) {
        is ActivityNotFoundException -> DocumentPickerFailure.NO_HANDLER
        is SecurityException -> DocumentPickerFailure.SYSTEM_RESTRICTED
        else -> DocumentPickerFailure.LAUNCH_FAILED
    }
    OpalLogStore.w("DocumentPicker", "Launch failed: ${failure.name} (${error.javaClass.simpleName})")
    onFailure(failure)
}
