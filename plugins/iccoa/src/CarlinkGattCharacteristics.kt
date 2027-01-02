package io.github.lengsukq.opaldesk.extensions.iccoa

import android.bluetooth.BluetoothGattCharacteristic

internal const val CLIENT_WRITE_PROPERTIES = BluetoothGattCharacteristic.PROPERTY_WRITE or
    BluetoothGattCharacteristic.PROPERTY_WRITE_NO_RESPONSE
internal const val SERVER_UPDATE_PROPERTIES = BluetoothGattCharacteristic.PROPERTY_NOTIFY or
    BluetoothGattCharacteristic.PROPERTY_INDICATE

/** OEM callbacks may parcel a new wrapper. Match the selected service and characteristic instance. */
internal fun BluetoothGattCharacteristic.matches(expected: BluetoothGattCharacteristic?): Boolean =
    expected != null && (this === expected || (uuid == expected.uuid && instanceId == expected.instanceId &&
        service?.uuid == CARLINK_SERVICE && service.instanceId == expected.service?.instanceId))
