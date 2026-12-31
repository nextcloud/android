/*
 * Nextcloud - Android Client
 *
 * SPDX-FileCopyrightText: 2020 Chris Narkiewicz <hello@ezaquarii.com>
 * SPDX-License-Identifier: AGPL-3.0-or-later OR GPL-2.0-only
 */
package com.nextcloud.client.device

/**
 * This class exposes battery status information
 * in platform-independent way.
 *
 * @param isPluggedIn true if the device is connected to a power source. This is not the same as charging: a plugged in
 * device stops charging when the battery is held at a charge limit, e.g. 80%, or when it drains faster than it charges.
 * @param level Battery level, from 0 to 100%
 *
 * @see [android.os.BatteryManager]
 */
data class BatteryStatus(val isPluggedIn: Boolean = false, val level: Int = 0) {

    companion object {
        const val BATTERY_FULL = 100
    }
}
