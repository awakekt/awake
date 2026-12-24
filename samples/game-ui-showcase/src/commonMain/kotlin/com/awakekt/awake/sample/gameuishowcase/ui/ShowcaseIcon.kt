/*
 * SPDX-FileCopyrightText: 2023-2026 Ron June Valdoz
 *
 * SPDX-License-Identifier: Apache-2.0
 */
package com.awakekt.awake.sample.gameuishowcase.ui

import com.awakekt.awake.compose.ui.graphics.ImageBitmap

/** Original pixel sprites. Expand once so each item keeps the same bitmap when moved. */
internal enum class ShowcaseIcon(light: Int, shadow: Int, vararg rows: String) {
    Blade(
        0xFFBD42, 0xA9531E,
        ".........WW",
        "........WWA",
        ".......WWAA",
        "......WWAA.",
        ".....WWAA..",
        "..A.WWAA...",
        "..AAWAA....",
        "...AAA.....",
        "..BBAAA....",
        ".AB...A....",
        "AA.........",
    ),
    Elixir(
        0xFF5476, 0xA71A56,
        "...AAAAA...",
        "....BBB....",
        "...WWWWW...",
        "...W...W...",
        "..W.....W..",
        ".W..AAAAAW.",
        ".WAWAAAABW.",
        ".WAWAAABBW.",
        ".WAAAABBBW.",
        "..WBBBBBW..",
        "...WWWWW...",
    ),
    Ward(
        0x48CDFA, 0x2053AA,
        ".....W.....",
        "..WWWAAAW..",
        "WWAAAAAAAWW",
        "WABBBABBBBA",
        "WABBAWABBBA",
        "WABWWWWWBAA",
        ".WBBAWABBA.",
        ".WABBAABBA.",
        "..WABBBBA..",
        "...WABAA...",
        "....WAA....",
    ),
    Dash(
        0x72FFDA, 0x198B9C,
        ".......WWA.",
        "......WWA..",
        ".....WWA...",
        "..A.WWAB...",
        "...WWWWWWAA",
        "..AAAAAWAB.",
        ".....WWAB..",
        "....WWAB...",
        "...WAB.....",
        "..AB.......",
        ".A.........",
    ),
    Seal(
        0xFF924B, 0xCA3641,
        ".....A.....",
        "....AWA....",
        "....WWA..A.",
        ".A.AWWAA.A.",
        ".AAAWBAAAA.",
        ".AAABBBBAA.",
        ".BABBAABAB.",
        ".BBAAWWABB.",
        "..BAAWWAB..",
        "...BAAAB...",
        "....BBB....",
    ),
    ;

    val bitmap: ImageBitmap

    init {
        val side = rows.size * 3
        val bytes = ByteArray(side * side * 4)
        for (y in 0 until side) {
            for (x in 0 until side) {
                val color = when (rows[y / 3][x / 3]) {
                    'W' -> 0xFFFFFF
                    'A' -> light
                    'B' -> shadow
                    else -> continue
                }
                val offset = (y * side + x) * 4
                bytes[offset] = (color shr 16).toByte()
                bytes[offset + 1] = (color shr 8).toByte()
                bytes[offset + 2] = color.toByte()
                bytes[offset + 3] = -1
            }
        }
        bitmap = ImageBitmap(side, side, bytes)
    }
}
