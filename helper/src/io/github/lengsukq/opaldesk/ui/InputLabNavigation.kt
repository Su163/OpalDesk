package io.github.lengsukq.opaldesk.ui

import io.github.lengsukq.opaldesk.input.InputBindingAction
import io.github.lengsukq.opaldesk.input.InputLabFeature
import io.github.lengsukq.opaldesk.input.InputLabStatus
import io.github.lengsukq.opaldesk.input.isAdvancedInputAction

internal enum class InputLabPage(val feature: InputLabFeature? = null) {
    PACK,
    PHYSICAL(InputLabFeature.PHYSICAL_GAMEPAD),
    APP_TOUCH(InputLabFeature.PHYSICAL_GAMEPAD),
    VIRTUAL(InputLabFeature.VIRTUAL_GAMEPAD),
    ADVANCED(InputLabFeature.ADVANCED_MAPPING),
    REMOTE(InputLabFeature.BLUETOOTH_REMOTE);

    fun back(): InputLabPage? = when (this) { PACK -> null; APP_TOUCH -> PHYSICAL; else -> PACK }
}

internal enum class InputLabCatalogState {
    ABSENT, INCOMPATIBLE, CHANNEL_OFF, INSTALLED_OFF, INSTALLED;

    companion object {
        fun resolve(hasPackage: Boolean, verified: Boolean, betaSelected: Boolean, active: Boolean): InputLabCatalogState =
            when {
                !hasPackage -> ABSENT
                !verified -> INCOMPATIBLE
                !betaSelected -> CHANNEL_OFF
                !active -> INSTALLED_OFF
                else -> INSTALLED
            }
    }
}

internal fun InputLabStatus.canConfigure(feature: InputLabFeature): Boolean =
    installed && betaSelected && feature in supported

internal fun InputBindingAction.isAdvancedInputLabAction(): Boolean =
    isAdvancedInputAction(actionId)
