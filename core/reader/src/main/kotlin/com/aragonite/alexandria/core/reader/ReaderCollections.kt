package com.aragonite.alexandria.core.reader

import com.aragonite.alexandria.core.format.TextFold
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.*
import java.util.UUID

/**
 * Synced tags and stars (C2c) over the generic `content_anchor`/`content_reference` tables, so no
 * schema-hash change. Every row is namespaced `alexandria.*` to keep those tables free for future
 * backlinks, and ids are deterministic so offline devices converge:
 * - a tag is an anchor keyed by its folded name and generation (label = display name, rename =
 *   label LWW; deleted ids are never reused);
 * - "Starred" is one fixed collection anchor;
 * - each tagged/starred thing (annotation, notebook page, notebook, book) is a target anchor;
 * - membership is an immutable reference target→collection whose lifecycle row toggles it (LWW).
 * A membership counts only while its lifecycle says live and its collection anchor is present and
 * not deleted, so a late tag from another device never resurrects a deleted tag's members.
 */
class ReaderCollections internal constructor(private val s: ReaderStorage) {
    enum class Kind(val wire: String) {
        READER_ANNOTATION("reader_annotation"), NOTEBOOK_PAGE("notebook_page"), NOTEBOOK("notebook"), READER_BOOK("reader_book");
        companion object { fun of(wire: String) = entries.firstOrNull { it.wire == wire } }
    }
    data class Target(val kind: Kind, val id: String) { init { identity(id) } }
    data class Tag(val id: String, val name: String)
    data class Membership(val starred: Boolean, val tags: List<String>)
    data class TargetPage(val targets: List<Target>, val next: String?)

    companion object {
        const val MAX_NAME = 64
        const val MAX_TAGS = 512
        const val MEMBER_LABEL = "alexandria.member"
        internal const val TAG_SELECTOR = """{"version":1,"type":"alexandria.tag"}"""
        internal const val STAR_SELECTOR = """{"version":1,"type":"alexandria.collection","key":"starred"}"""
        private const val BATCH = 256
        val STARRED: String = compositeId("alexandria-collection-v1", "starred")

        /** Display form: trimmed, inner whitespace collapsed. */
        fun cleanName(name: String) = name.trim().replace(Regex("\\s+"), " ")
        fun tagId(name: String) = compositeId("alexandria-tag-v1", TextFold.fold(cleanName(name)))
        fun targetId(target: Target) = compositeId("alexandria-target-v1", target.kind.wire, target.id)
        fun membershipId(target: String, collection: String) = compositeId("alexandria-membership-v1", target, collection)
        private fun targetSelector(t: Target) = buildJsonObject {
            put("version", 1); put("type", "alexandria.target"); put("kind", t.kind.wire); put("id", t.id)
        }.toString()
        private fun validName(name: String): String = cleanName(name).also {
            require(it.isNotEmpty() && it.length <= MAX_NAME && it.none(Char::isISOControl)) { "Invalid tag name" }
        }
    }

    suspend fun listTags(): List<Tag> = withContext(s.dispatcher) { liveTags() }

    /** Same folded name → the existing tag. Otherwise the first unused generation id for that name:
     * deleted and renamed tags keep their ids forever, so re-creating a name never resurrects the
     * old tag's late-arriving members, while devices with the same history still pick the same id. */
    suspend fun createTag(command: String, name: String): String {
        val clean = validName(name)
        return s.command(command, "create_tag", listOf(clean)) {
            val key = TextFold.fold(clean)
            val live = liveTags()
            live.firstOrNull { TextFold.fold(it.name) == key }?.let { return@command it.id }
            require(live.size < MAX_TAGS) { "Too many tags" }
            val id = (0 until 64).asSequence().map { if (it == 0) tagId(clean) else compositeId("alexandria-tag-v1", key, it.toString()) }
                .firstOrNull { s.row("content_anchor", it) == null } ?: compositeId("alexandria-tag-v1", key, UUID.randomUUID().toString())
            s.put("content_anchor", id, mapOf("selector_json" to TAG_SELECTOR, "label" to clean))
            id
        }!!
    }

    suspend fun renameTag(command: String, id: String, name: String) {
        val clean = validName(name)
        s.command(command, "rename_tag", listOf(id, clean)) {
            val live = liveTags()
            require(live.any { it.id == id }) { "Tag unavailable" }
            require(live.none { it.id != id && TextFold.fold(it.name) == TextFold.fold(clean) }) { "Tag already exists" }
            s.put("content_anchor", id, mapOf("selector_json" to TAG_SELECTOR, "label" to clean)); null
        }
    }

    /** Deletes the tag, then tombstones its memberships in bounded, individually retryable commands. */
    suspend fun deleteTag(command: String, id: String) {
        s.command(command, "delete_tag", listOf(id)) {
            require(s.row("content_anchor", id)?.columns?.get("selector_json") == TAG_SELECTOR) { "Not a tag" }
            lifecycle(LifecycleTarget.ANCHOR, id, true); null
        }
        var batch = 0L
        while (true) {
            val count = s.command(compositeId(command, "members", batch.toString()), "untag_members", listOf(id, batch)) {
                val members = s.db.query("""SELECT r.id FROM content_reference r JOIN content_reference_lifecycle l ON l.id=r.id
                    WHERE r.target_anchor_id=? AND r.label=? AND l.deleted=0 ORDER BY r.id LIMIT $BATCH""",
                    listOf(id, MEMBER_LABEL)) { it.getString("id")!! }
                members.forEach { lifecycle(LifecycleTarget.REFERENCE, it, true) }
                members.size.toString()
            }!!.toInt()
            if (count < BATCH) return
            batch++
        }
    }

    suspend fun setStarred(command: String, target: Target, starred: Boolean) =
        setMember(command, target, STARRED, starred)

    suspend fun setMember(command: String, target: Target, collection: String, on: Boolean) {
        s.command(command, "set_member", listOf(target.kind.wire, target.id, collection, on)) {
            member(target, collection, on); null
        }
    }

    /** Replace [target]'s tags (not its star) with exactly [tags], in one command. */
    suspend fun setTags(command: String, target: Target, tags: Set<String>) {
        require(tags.size <= MAX_TAGS)
        s.command(command, "set_tags", listOf(target.kind.wire, target.id, tags.sorted())) {
            val current = memberships(listOf(target))[target]?.tags.orEmpty().toSet()
            (current - tags).forEach { member(target, it, false) }
            (tags - current).forEach { member(target, it, true) }
            null
        }
    }

    suspend fun membershipsFor(targets: List<Target>): Map<Target, Membership> = withContext(s.dispatcher) { memberships(targets) }

    /** Live members of one tag or [STARRED], in stable membership-id order. */
    suspend fun targets(collection: String, after: String = "", limit: Int = 64): TargetPage = withContext(s.dispatcher) {
        require(limit in 1..BATCH && after.length <= 512)
        val rows = s.db.query("""SELECT r.id, a.selector_json FROM content_reference r
            JOIN content_reference_lifecycle l ON l.id=r.id AND l.deleted=0
            JOIN content_anchor a ON a.id=r.source_anchor_id
            WHERE r.target_anchor_id=? AND r.label=? AND r.id>? AND ${liveCollection("r.target_anchor_id")}
            ORDER BY r.id LIMIT ?""", listOf(collection, MEMBER_LABEL, after, limit + 1L)) {
            it.getString("id")!! to it.getString("selector_json")!!
        }
        TargetPage(rows.take(limit).mapNotNull { parseTarget(it.second) }, rows.getOrNull(limit)?.let { rows[limit - 1].first })
    }

    /** What a membership reference points at, for search invalidation; null if not (yet) resolvable. */
    suspend fun targetOfMembership(reference: String): Target? = withContext(s.dispatcher) {
        val source = s.row("content_reference", reference)?.takeIf { it.columns["label"] == MEMBER_LABEL }
            ?.columns?.get("source_anchor_id") as? String ?: return@withContext null
        (s.row("content_anchor", source)?.columns?.get("selector_json") as? String)?.let(::parseTarget)
    }

    private fun liveCollection(column: String) = """EXISTS(SELECT 1 FROM content_anchor c WHERE c.id=$column
        AND c.selector_json IN ('$TAG_SELECTOR','$STAR_SELECTOR'))
        AND NOT EXISTS(SELECT 1 FROM content_anchor_lifecycle cl WHERE cl.id=$column AND cl.deleted=1)"""

    private fun liveTags(): List<Tag> = s.db.query("""SELECT a.id, a.label FROM content_anchor a
        LEFT JOIN content_anchor_lifecycle l ON l.id=a.id
        WHERE a.selector_json=? AND a.label IS NOT NULL AND COALESCE(l.deleted,0)=0 ORDER BY a.id LIMIT ${MAX_TAGS + 1}""",
        listOf(TAG_SELECTOR)) { Tag(it.getString("id")!!, it.getString("label")!!) }
        .also { require(it.size <= MAX_TAGS) { "Tag limit exceeded" } }
        .sortedWith(compareBy<Tag> { TextFold.fold(it.name) }.thenBy { it.id })

    private fun memberships(targets: List<Target>): Map<Target, Membership> {
        require(targets.size <= 64)
        if (targets.isEmpty()) return emptyMap()
        val byAnchor = targets.distinct().associateBy(::targetId)
        val found = s.db.query("""SELECT r.source_anchor_id AS source, r.target_anchor_id AS collection FROM content_reference r
            JOIN content_reference_lifecycle l ON l.id=r.id AND l.deleted=0
            WHERE r.label=? AND r.source_anchor_id IN (${byAnchor.keys.joinToString { "?" }}) AND ${liveCollection("r.target_anchor_id")}
            ORDER BY r.source_anchor_id, r.target_anchor_id""",
            listOf(MEMBER_LABEL) + byAnchor.keys) { it.getString("source")!! to it.getString("collection")!! }
            .groupBy({ it.first }, { it.second })
        return byAnchor.entries.associate { (anchor, target) ->
            val collections = found[anchor].orEmpty()
            target to Membership(STARRED in collections, collections.filter { it != STARRED })
        }
    }

    /** Writer-only. Turning on requires a live tag (or the star); turning off never needs one. */
    private fun member(target: Target, collection: String, on: Boolean) {
        val anchor = targetId(target)
        val reference = membershipId(anchor, collection)
        if (s.row("content_reference", reference) == null) {
            if (!on) return
            if (collection == STARRED) ensureAnchor(STARRED, STAR_SELECTOR)
            else require(s.row("content_anchor", collection)?.columns?.get("selector_json") == TAG_SELECTOR &&
                !s.deleted(LifecycleTarget.ANCHOR, collection)) { "Tag unavailable" }
            ensureAnchor(anchor, targetSelector(target))
            s.put("content_reference", reference, mapOf("source_anchor_id" to anchor, "target_anchor_id" to collection,
                "label" to MEMBER_LABEL), immutable = true)
        } else if (on && collection != STARRED) {
            require(!s.deleted(LifecycleTarget.ANCHOR, collection)) { "Tag unavailable" }
        }
        lifecycle(LifecycleTarget.REFERENCE, reference, !on)
    }

    private fun ensureAnchor(id: String, selector: String) {
        if (s.row("content_anchor", id) == null) s.put("content_anchor", id, mapOf("selector_json" to selector, "label" to null))
    }

    private fun lifecycle(target: LifecycleTarget, id: String, deleted: Boolean) {
        if (s.row(target.table, id)?.columns?.get("deleted") == (if (deleted) 1L else 0L)) return
        s.put(target.table, id, mapOf("deleted" to if (deleted) 1L else 0L, "changed_at" to s.clock()))
    }

    private fun parseTarget(selector: String): Target? = runCatching {
        val o = Json.parseToJsonElement(selector).jsonObject
        Target(Kind.of(o.getValue("kind").jsonPrimitive.content)!!, o.getValue("id").jsonPrimitive.content)
    }.getOrNull()
}
