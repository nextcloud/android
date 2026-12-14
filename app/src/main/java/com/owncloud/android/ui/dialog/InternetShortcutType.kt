/*
 * Nextcloud - Android Client
 *
 * SPDX-FileCopyrightText: 2026 Alper Ozturk <alper.ozturk@nextcloud.com>
 * SPDX-License-Identifier: AGPL-3.0-or-later OR GPL-2.0-only
 */
package com.owncloud.android.ui.dialog

enum class InternetShortcutType(val extension: String) {
    URL(".url") {
        override fun content(url: String, name: String): String = "[InternetShortcut]\r\nURL=$url\r\n"
    },

    WEBLOC(".webloc") {
        override fun content(url: String, name: String): String =
            "<?xml version=\"1.0\" encoding=\"UTF-8\"?>\n" +
                "<!DOCTYPE plist PUBLIC \"-//Apple Computer//DTD PLIST 1.0//EN\" " +
                "\"http://www.apple.com/DTDs/PropertyList-1.0.dtd\">\n" +
                "<plist version=\"1.0\">\n" +
                "<dict>\n" +
                "<key>URL</key>\n" +
                "<string>$url</string>\n" +
                "</dict>\n" +
                "</plist>\n"
    },

    DESKTOP(".desktop") {
        override fun content(url: String, name: String): String =
            "[Desktop Entry]\n" +
                "Encoding=UTF-8\n" +
                "Name=$name\n" +
                "Type=Link\n" +
                "URL=$url\n" +
                "Icon=text-html"
    };

    abstract fun content(url: String, name: String): String
}
