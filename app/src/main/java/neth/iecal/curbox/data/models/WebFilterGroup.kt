package neth.iecal.curbox.data.models

// Sent to the extension as JSON. They stay in this package so R8 keeps their field names.

/** The website rules as the extension in extension/ reads them. */
data class WebFilterGroup(
    val id: String = "",
    val name: String = "",
    val mode: String = "block",
    val content: String = "page",
    val entries: List<String> = emptyList(),
    val categories: List<String> = emptyList(),
    val exceptions: List<String> = emptyList(),
    val schedule: WebFilterSchedule? = null,
    /** Until when an unlock keeps it open, on the phone's clock. */
    val openUntil: Long = 0L,
    /** When it stops by itself, or 0. */
    val until: Long = 0L,
    /** Can't be asked open from the blocked page, such as a focus session. */
    val fixed: Boolean = false,
    /** Keeps blocking what an unlock of another group would open. */
    val isPriority: Boolean = false,
    /** Until when its unlock also opens its websites in other groups, on the phone's clock. */
    val sharedUntil: Long = 0L
)

/** Intervals in minutes of the day, one list per day from Sunday, or one for every day. */
data class WebFilterSchedule(val everyday: Boolean = true, val days: List<List<List<Int>>> = emptyList())
