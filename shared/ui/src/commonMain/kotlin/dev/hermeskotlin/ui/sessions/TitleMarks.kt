package dev.hermeskotlin.ui.sessions

/** A title taken apart: the group its marks put the chat in, null without a status, and the [rest], what the chat is called. */
internal class MarkedTitle(val group: StatusGroup?, val rest: String)

/**
 * Reads the emoji that the hermes-thread-mark plugin keeps in front of a chat's title, as in "⏱️✅ Contract review":
 * first the marks set with `/mark`, then what the chat's last turn came to. ⏱️ says that the chat waits on somebody else,
 * which counts once the agent is done: until then it needs the user or works on.
 */
internal fun markedTitle(title: String): MarkedTitle {
    var rest = title.trimStart()
    var waits = false
    while (true) {
        val mark = MARKS.firstOrNull { rest.startsWith(it) } ?: break
        if (mark == WAITS) waits = true
        rest = rest.withoutFirst(mark)
    }
    val status = STATUSES.entries.firstOrNull { rest.startsWith(it.key) }
    val group = if (waits && (status == null || status.value == StatusGroup.Finished)) StatusGroup.WaitingOnOthers else status?.value
    return MarkedTitle(group, (status?.let { rest.withoutFirst(it.key) } ?: rest).trimEnd())
}

/** Some emoji are followed by a character that asks for their color form; a title can have them without it. */
private fun String.withoutFirst(emoji: String): String = drop(emoji.length).removePrefix("\uFE0F").trimStart()

private const val WAITS = "\u23F1"
private val MARKS = listOf("🔺", "🐌", WAITS, "🔁", "💻")
private val STATUSES = mapOf(
    "✋" to StatusGroup.NeedsYou,
    "⏳" to StatusGroup.Running,
    "✅" to StatusGroup.Finished,
    "\u26A0" to StatusGroup.Stopped,
)
