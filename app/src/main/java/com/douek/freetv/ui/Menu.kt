package com.douek.freetv.ui

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.graphics.Color

class MenuItem(
    val label: String,
    val value: String = "",
    val checked: Boolean = false,
    /** Left and right change the value in place. */
    val adjust: ((Int) -> Unit)? = null,
    /** A dot of this color before the label. */
    val swatch: Color? = null,
    val action: () -> Unit,
)

/** A list of actions. [items] is asked again whenever something it read changes. */
class Menu(val title: String, cursor: Int = 0, val items: () -> List<MenuItem>) {
    var cursor by mutableIntStateOf(cursor)
}
