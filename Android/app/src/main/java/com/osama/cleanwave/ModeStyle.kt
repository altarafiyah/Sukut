package com.osama.cleanwave

/** Each audio mode has its own colour (0.5.10); buffering keeps its four accents. */
internal object ModeStyle {
    fun audio(mode: Int, dark: Boolean): Int = when (mode) {
        // The blue of Sukut's default icon (white-and-blue mark, #4878B0), lighter on dark so text stays readable (5:1).
        CleanerPrefs.SOURCE_MUSIC_FILTER -> if (dark) 0xFF6497D2.toInt() else 0xFF3F6FA8.toInt()
        // Amber, the same as Optimized's Background slider.
        CleanerPrefs.SOURCE_OPTIMIZED -> if (dark) 0xFFE7C48E.toInt() else 0xFF8A5F17.toInt()
        // Violet: speech only.
        CleanerPrefs.SOURCE_STRICT -> if (dark) 0xFFB7A2E8.toInt() else 0xFF5F4B9E.toInt()
        else -> if (dark) 0xFF6497D2.toInt() else 0xFF3F6FA8.toInt()
    }
    fun buffer(mode: Int, dark: Boolean): Int = when (mode) {
        0 -> if (dark) 0xFF80C5A7.toInt() else 0xFF246B52.toInt()
        1 -> if (dark) 0xFFE7C48E.toInt() else 0xFF795315.toInt()
        2 -> if (dark) 0xFFB7A2E8.toInt() else 0xFF5F4B9E.toInt()
        else -> if (dark) 0xFFF2A7AB.toInt() else 0xFFA02C3B.toInt()
    }
    fun bufferIcon(mode: Int) = when (mode) { 0 -> R.drawable.ic_fast_output; 1 -> R.drawable.ic_buffer; else -> R.drawable.ic_delay }
}
