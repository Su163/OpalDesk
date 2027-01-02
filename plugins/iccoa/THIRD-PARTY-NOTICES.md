# ICCOA Carlink sender acknowledgements

This product includes software developed by [OneAboveAll1964](https://github.com/OneAboveAll1964).

FT, Copyright 2026 OneAboveAll1964. The adapted Kotlin files in `vendor/` and the FT-marked tests and fixtures in `test/` are based on [ft-app at b38809fde6f9a7be0183e3eb58dbd00106ca1d27](https://github.com/OneAboveAll1964/ft-app/tree/b38809fde6f9a7be0183e3eb58dbd00106ca1d27). Retain the original [NOTICE](vendor/NOTICE) and [Apache License 2.0](vendor/LICENSE) with copies.

OpalDesk changes include the package namespace, client identification, authentication for USB, encrypted input enforcement on Wi-Fi, bounded media handling, protocol dependencies and adaptation of test fixtures. The host connection service, dual plugin entry points and desktop integration belong to OpalDesk.

The AOA multiplexer was implemented from the public [OpenCarLink PC interoperability notes](https://github.com/xhcoding1998/Carlink/blob/c0fd9f603602a9d4b7852e478c0e9b90c578d90f/OpenCarLinkPC%E4%BB%8E0%E5%88%B01%E5%BC%80%E5%8F%91%E6%89%8B%E5%86%8C.md). No executable, native library, signing key or vehicle identity from that project is bundled.

Discovery compatibility in 0.2.16 was checked against [FT's phone-side session](https://github.com/OneAboveAll1964/ft-app/blob/a7bae2b49e06109e993d774c3a20204c8d44f560/app/src/main/java/app/ft/iccoa/IccoaSession.kt#L323-L348) and [bounded service re-inspection](https://github.com/OneAboveAll1964/ft-app/blob/a7bae2b49e06109e993d774c3a20204c8d44f560/app/src/main/java/app/ft/iccoa/IccoaSession.kt#L386-L416). The new OpalDesk state machine is independently implemented with public Android APIs, including the [service database change notification](https://developer.android.com/reference/android/bluetooth/BluetoothGattCallback#onServiceChanged(android.bluetooth.BluetoothGatt)); it does not invoke a non-SDK cache refresh. No new FT code or assets were imported. FT's [current licence](https://github.com/OneAboveAll1964/ft-app/blob/a7bae2b49e06109e993d774c3a20204c8d44f560/LICENSE) differs from the Apache licence on the older pinned files above.

[CarPlusPlus](https://github.com/jiuzihe36/CarPlusPlus/blob/83a121daec2c1454d4692ffd325b7b41fa3b42a9/sdk-iccoa/README.md) documents a head-unit receiver using an external SDK, not a replacement phone sender. We did not import its code or SDK.
