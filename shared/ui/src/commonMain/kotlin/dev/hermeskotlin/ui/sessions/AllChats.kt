package dev.hermeskotlin.ui.sessions

import dev.hermeskotlin.core.bots.Bot
import dev.hermeskotlin.core.gateway.GatewayUrl
import dev.hermeskotlin.core.profiles.Profile
import dev.hermeskotlin.core.projects.Project
import dev.hermeskotlin.core.sessions.KnownProfile
import dev.hermeskotlin.core.sessions.SessionListFilter
import dev.hermeskotlin.core.sessions.SessionSummary
import dev.hermeskotlin.ui.components.localMoment
import dev.hermeskotlin.ui.resources.*
import org.jetbrains.compose.resources.StringResource

/** What the list of all profiles is grouped by, as Hermes Desktop's sidebar can be. */
enum class ChatGrouping(val label: StringResource) {
    Status(Res.string.sessions_group_by_status),
    Profile(Res.string.sessions_group_by_profile),
    Project(Res.string.sessions_group_by_project),
    Date(Res.string.sessions_group_by_date),
}

/** Whose a chat in the list of all profiles is: one of [gateway]'s profiles. */
data class ChatOwner(val gateway: GatewayUrl, val profile: KnownProfile) {
    val key: String get() = "${gateway.value}\u001f${profile.name}"
}

/**
 * A chat in the list of all profiles: whose it is and which of that profile's lists it came in ([filter]), what its row
 * says besides the title, and the project it is in.
 */
data class OwnedChat(
    val owner: ChatOwner,
    val filter: SessionListFilter,
    val session: SessionSummary,
    val status: RowStatus? = null,
    val draft: Boolean = false,
    val project: Project? = null,
    /** The activity its row is placed by, in epoch seconds; [SteadyOrder] holds it while the list is open. */
    val placedAt: Double = session.activityAt ?: 0.0,
) {
    /** The row's key. A profile imported from another's export has chats with the same ids, so an id alone could name two rows. */
    val key: String = "${owner.key}\u001f${session.id}"

    /** The group the marks in its title put it in; null when they say nothing of its status. */
    internal val marked: StatusGroup? = session.title?.let(::markedTitle)?.group

    /** What the row says of where the chat is, less what the [by] grouping says already: its profile and its project. */
    fun place(by: ChatGrouping?): String? {
        val profile = owner.profile.label.takeIf { by != ChatGrouping.Profile }
        val project = project?.label?.takeIf { by != ChatGrouping.Profile && by != ChatGrouping.Project && it != profile }
        return listOfNotNull(profile, project).joinToString(" · ").ifEmpty { null }
    }
}

/**
 * The groups of [ChatGrouping.Status], in order: what waits for the user, what there is to look at, then the rest. Only a
 * [mark][markedTitle] in its title puts a chat in [Finished], [Stopped] or [WaitingOnOthers].
 */
internal enum class StatusGroup(val label: StringResource) {
    NeedsYou(Res.string.sessions_filter_needs_you),
    Finished(Res.string.sessions_group_finished),
    NewReply(Res.string.sessions_status_new_reply),
    Stopped(Res.string.sessions_group_stopped),
    Running(Res.string.sessions_status_running),
    WaitingOnOthers(Res.string.sessions_group_waiting_on_others),
    NothingNew(Res.string.sessions_group_nothing_new),
}

/**
 * The group [chat] is in. Its marks know more than the live status does: a turn that a scheduled wake started runs, but the
 * question the chat asked before still stands. Only an open prompt is newer than they are.
 */
internal fun statusGroup(chat: OwnedChat): StatusGroup =
    chat.marked.takeIf { chat.status?.waiting == null } ?: statusGroup(chat.status)

internal fun statusGroup(status: RowStatus?): StatusGroup = when {
    status?.waiting != null -> StatusGroup.NeedsYou
    status?.running == true -> StatusGroup.Running
    status?.newReply == true -> StatusGroup.NewReply
    else -> StatusGroup.NothingNew
}

/**
 * Keeps the rows where they are while the list is open, so none moves away from under a finger: each is placed by its
 * chat as it was when it was first shown. Only a chat that changes its [StatusGroup] takes its new place. A list that
 * stays open starts over with a new one now and then ([AllChatsViewModel.reorder]).
 */
internal class SteadyOrder {
    private class Place(val chat: SessionSummary, val group: StatusGroup)

    private val places = HashMap<String, Place>()

    /** No chat has a place yet: nothing shows. */
    val isEmpty: Boolean get() = places.isEmpty()

    /**
     * [chats] in [sort]'s order. A chat keeps its place once it is [settled], which it is when its profile has been
     * read since the list opened: until then the row may be a saved one, and where it was then means nothing.
     */
    fun place(chats: List<OwnedChat>, sort: ChatSort, settled: (OwnedChat) -> Boolean = { true }): List<OwnedChat> {
        chats.forEach { chat ->
            val group = statusGroup(chat)
            if (places[chat.key]?.group != group || !settled(chat)) places[chat.key] = Place(chat.session, group)
        }
        val order = chatOrder(sort)
        return chats.map { it to places.getValue(it.key).chat }
            .sortedWith { a, b -> order.compare(a.second, b.second) }
            .map { (chat, placed) -> chat.copy(placedAt = placed.activityAt ?: 0.0) }
    }

    /** Only the [chats] that show keep their place: an old one out of sight has to come up once it goes on. */
    fun keep(chats: List<OwnedChat>) {
        places.keys.retainAll(chats.mapTo(HashSet()) { it.key })
    }
}

/** How far back the groupings other than by date go: they are for what's current. */
internal const val CURRENT_SECONDS = 7 * 86_400.0

/**
 * What the groupings other than by date show of [chats]: the last seven days and, however old, the chats that are
 * pinned, running or waiting on the user.
 */
internal fun currentChats(chats: List<OwnedChat>, nowMillis: Long): List<OwnedChat> {
    val since = nowMillis / 1000.0 - CURRENT_SECONDS
    return chats.filter { it.placedAt >= since || it.session.pinned || it.status?.running == true || it.status?.waiting != null }
}

/**
 * [chats] down to [horizon], for the grouping by date: below it, a profile whose older pages aren't read yet could slip
 * a chat in between the ones shown. The pinned ones all show, as the gateway sends them with the first page.
 */
internal fun downTo(horizon: Double?, chats: List<OwnedChat>): List<OwnedChat> =
    if (horizon == null) chats else chats.filter { it.session.pinned || it.placedAt >= horizon }

/** A group of the list, its [chats] in the list's order. */
internal data class ChatSection(
    val id: String,
    val title: Said,
    val chats: List<OwnedChat>,
    /** How many chats show before "Show more"; null shows them all. */
    val first: Int? = null,
    /** The profile it is of, whose face it wears in place of its rows. */
    val profile: KnownProfile? = null,
    /** How many it holds; null when there may be more that weren't read yet. */
    val count: Int? = chats.size,
    /** Its chats show only once it is opened. */
    val startsFolded: Boolean = false,
) {
    /** The chats that show: with [all] every one, else the first few. It never offers to show just one more. */
    fun shown(all: Boolean): List<OwnedChat> = if (all || first == null || chats.size <= first + 1) chats else chats.take(first)
}

/**
 * [chats], in order, in groups of [by]; a group without chats is left out. Of the [partlyRead] profiles there are more
 * than these, so a group those could be in doesn't say how many it holds.
 */
internal fun sectionsOf(
    chats: List<OwnedChat>,
    by: ChatGrouping,
    nowMillis: Long,
    partlyRead: Set<String> = emptySet(),
    epochDayOf: (Long) -> Long = { localMoment(it).epochDay },
): List<ChatSection> {
    val allRead = chats.none { it.owner.profile.name in partlyRead }
    return when (by) {
        ChatGrouping.Status -> {
            val groups = chats.groupBy { statusGroup(it) }
            // Marks say of every chat what became of it, so what stopped, waits on others or has none starts folded.
            val marked = chats.any { it.marked != null }
            StatusGroup.entries.mapNotNull { group ->
                // Nothing comes after the last group, so it isn't cut short.
                val first = when (group) {
                    StatusGroup.NeedsYou, StatusGroup.Finished, StatusGroup.NewReply -> 5
                    StatusGroup.Stopped, StatusGroup.Running, StatusGroup.WaitingOnOthers -> 3
                    StatusGroup.NothingNew -> if (marked) 4 else null
                }
                // The last one starts folded only with marks: a group of its own, so that opening it doesn't fold the other.
                val (id, label) = when {
                    marked && group == StatusGroup.Running -> group.name to Res.string.sessions_group_working
                    marked && group == StatusGroup.NothingNew -> "NoMark" to Res.string.sessions_group_no_mark
                    else -> group.name to group.label
                }
                // What is going on right now is among the newest, which are always read.
                val counted = allRead || group == StatusGroup.NeedsYou || group == StatusGroup.Running
                groups[group]?.let {
                    ChatSection(
                        "status:$id", said(label), it, first,
                        count = it.size.takeIf { counted }, startsFolded = marked && group in FOLDED,
                    )
                }
            }
        }
        ChatGrouping.Profile -> chats.groupBy { it.owner.key }.map { (key, own) ->
            val profile = own.first().owner.profile
            ChatSection(
                "profile:$key", Said.Verbatim(profile.label), own, first = 3, profile = profile,
                count = own.size.takeUnless { profile.name in partlyRead },
            )
        }.newestFirst()
        ChatGrouping.Project -> {
            // By folder, so that one folder's chats are together whichever profile they are of.
            val (grouped, none) = chats.partition { it.project != null }
            val projects = grouped.groupBy { it.project!!.groupKey(it.owner) }.map { (key, own) ->
                ChatSection("project:$key", Said.Verbatim(own.first().project!!.label), own, first = 4, count = own.size.takeIf { allRead })
            }.newestFirst()
            if (none.isEmpty()) {
                projects
            } else {
                projects + ChatSection("project:none", said(Res.string.sessions_no_project), none, first = 4, count = none.size.takeIf { allRead })
            }
        }
        ChatGrouping.Date -> {
            val (pinned, rest) = chats.partition { it.session.pinned }
            val byDay = rest.groupBy { dateBucketOf(it.placedAt, nowMillis, epochDayOf) }
            listOfNotNull(pinned.takeIf { it.isNotEmpty() }?.let { ChatSection("pinned", said(Res.string.sessions_section_pinned), it, first = 4) }) +
                SessionDateBucket.entries.mapNotNull { day -> byDay[day]?.let { ChatSection(sectionId(day), said(day.label), it, count = null) } }
        }
    }
}

/** The groups by status that start folded when titles have marks. */
private val FOLDED = setOf(StatusGroup.Stopped, StatusGroup.WaitingOnOthers, StatusGroup.NothingNew)

internal fun sectionId(day: SessionDateBucket): String = "date:${day.name}"

private fun List<ChatSection>.newestFirst(): List<ChatSection> = sortedByDescending { section -> section.chats.maxOf { it.placedAt } }

/** A project made without a folder is only its own profile's. */
private fun Project.groupKey(owner: ChatOwner): String =
    path?.trimEnd('/', '\\')?.takeIf { it.isNotEmpty() } ?: path ?: "${owner.key}\u001f$id"

/** The first of each list, then the second of each, and so on: every profile's best search results come first. */
internal fun <T> interleaved(lists: List<List<T>>): List<T> =
    (0 until (lists.maxOfOrNull { it.size } ?: 0)).flatMap { at -> lists.mapNotNull { it.getOrNull(at) } }

/**
 * The gateway's profiles as the list of all profiles needs them, in the order and by the names the profile menu has.
 * They come from the bots, which say in the same reply which ones are hidden: none is listed before that is known.
 */
internal fun knownProfiles(bots: List<Bot>): List<KnownProfile> =
    bots.sortedWith(compareByDescending<Bot> { it.isDefault }.thenBy { it.name })
        .map { KnownProfile(it.name, Profile(it.name, displayName = it.displayName).label, it.meta.hidden) }
