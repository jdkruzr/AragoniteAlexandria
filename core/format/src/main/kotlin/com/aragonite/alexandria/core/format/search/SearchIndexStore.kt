package com.aragonite.alexandria.core.format.search

import com.aragonite.alexandria.core.format.LikeEscape
import com.aragonite.alexandria.core.format.TextFold
import io.rhizome.sqlite.SqliteHandle

/** What a search document is about. Annotation docs also carry [SearchDoc.subkind]. */
enum class SearchDocKind(val wire: String) {
    FOLDER("folder"), NOTEBOOK("notebook"), PAGE("page"), BOOK("book"), ANNOTATION("annotation");
    companion object { fun of(wire: String) = entries.first { it.wire == wire } }
}

/**
 * One indexed thing. [key] is `<kind>:<id>`. [title]/[quote]/[body]/[ink] are display text (folded
 * only inside the index): [body] is typed or recognized-and-corrected text, [ink] is machine
 * handwriting recognition kept apart so a search can be limited to typed text or handwriting.
 * [folderId] is the notebook folder an item sits directly in (folders: their parent).
 * [orderKey] sorts within a container (page order, reading order); [signature] fingerprints it.
 */
data class SearchDoc(
    val kind: SearchDocKind,
    val itemId: String,
    val containerId: String?,
    val containerTitle: String,
    val locationLabel: String,
    val orderKey: String,
    val createdAt: Long,
    val signature: String,
    val title: String = "",
    val body: String = "",
    val quote: String = "",
    val subkind: String = "",
    val starred: Boolean = false,
    val tags: Set<String> = emptySet(),
    val folderId: String? = null,
    val ink: String = "",
) {
    val key get() = key(kind, itemId)
    companion object { fun key(kind: SearchDocKind, id: String) = "${kind.wire}:$id" }
}

/** Empty [text] lists by recency; [kinds] empty means all; [subkinds] narrows annotations. */
data class SearchQuery(
    val text: String = "",
    val kinds: Set<SearchDocKind> = emptySet(),
    val subkinds: Set<String> = emptySet(),
    val tag: String? = null,
    val starredOnly: Boolean = false,
    val containerId: String? = null,
    /** Only documents without any tag (the Annotations view's Untagged group). */
    val untagged: Boolean = false,
    /** Only items inside this notebook folder ("" = the root): directly, or with [subfolders] anywhere below. */
    val folderId: String? = null,
    val subfolders: Boolean = false,
    /** Which text a match may come from; titles always count except for HANDWRITING. */
    val source: Source = Source.ALL,
) {
    enum class Source { ALL, TYPED, HANDWRITING }
}

data class SearchResult(val doc: SearchDoc, val score: Int)
/** [next] is an opaque cursor for the following page. [truncated]: more matches than ranked. */
data class SearchPage(val results: List<SearchResult>, val next: String?, val truncated: Boolean)

/**
 * Local-only, rebuildable full-text index over notebooks, pages, books and book annotations
 * (C2c). Lives in its own database file, never synced or backed up; deleting it loses nothing.
 *
 * FTS4 is probed at open (Android's framework SQLite has FTS3/4; FTS5 is not guaranteed):
 * `unicode61`, else the `simple` tokenizer, else plain LIKE scans. Every mode indexes
 * [TextFold]-folded text and folds queries the same way, so accents and case never matter.
 * Ranking: title hits beat quote hits beat body hits, ties go to the newest.
 *
 * Thread-confined like every [SqliteHandle] user: call from one thread.
 */
class SearchIndexStore private constructor(private val db: SqliteHandle, val mode: Mode) {
    enum class Mode { FTS4_UNICODE61, FTS4_SIMPLE, LIKE }

    companion object {
        const val SCHEMA_VERSION = 3
        const val MAX_RANKED = 5000
        private const val WEIGHT_TITLE = 4
        private const val WEIGHT_QUOTE = 2
        private const val WEIGHT_BODY = 1

        /** Creates or opens the index. A schema version change drops everything for a rebuild. */
        fun open(db: SqliteHandle, allowFts: Boolean = true): SearchIndexStore = db.transaction {
            db.execute("CREATE TABLE IF NOT EXISTS meta(name TEXT PRIMARY KEY, value TEXT NOT NULL)")
            val version = db.query("SELECT value FROM meta WHERE name='schema'", emptyList()) { it.getString("value") }.singleOrNull()
            if (version != SCHEMA_VERSION.toString()) {
                for (table in listOf("doc_fts", "doc_tag", "doc", "outline")) db.execute("DROP TABLE IF EXISTS $table")
                db.execute("DELETE FROM meta")
            }
            db.execute("""CREATE TABLE IF NOT EXISTS doc(rowid INTEGER PRIMARY KEY, key TEXT NOT NULL UNIQUE, kind TEXT NOT NULL,
                subkind TEXT NOT NULL, item_id TEXT NOT NULL, container_id TEXT, container_title TEXT NOT NULL,
                location_label TEXT NOT NULL, order_key TEXT NOT NULL, created_at INTEGER NOT NULL, signature TEXT NOT NULL,
                title TEXT NOT NULL, body TEXT NOT NULL, quote TEXT NOT NULL, ink TEXT NOT NULL, folder_id TEXT,
                folded TEXT NOT NULL, starred INTEGER NOT NULL)""")
            db.execute("CREATE INDEX IF NOT EXISTS doc_folder ON doc(folder_id)")
            db.execute("CREATE INDEX IF NOT EXISTS doc_recent ON doc(created_at DESC, key)")
            db.execute("CREATE INDEX IF NOT EXISTS doc_container ON doc(container_id, order_key)")
            db.execute("CREATE TABLE IF NOT EXISTS doc_tag(doc INTEGER NOT NULL, tag TEXT NOT NULL, PRIMARY KEY(doc, tag)) WITHOUT ROWID")
            db.execute("CREATE INDEX IF NOT EXISTS doc_tag_by_tag ON doc_tag(tag, doc)")
            // Chapter titles per book section, reported by the reader when a book opens (local only).
            db.execute("CREATE TABLE IF NOT EXISTS outline(book TEXT PRIMARY KEY, sections TEXT NOT NULL)")
            val stored = db.query("SELECT value FROM meta WHERE name='mode'", emptyList()) { it.getString("value") }.singleOrNull()
            val mode = stored?.let(Mode::valueOf) ?: probe(db, allowFts)
            db.execute("INSERT OR REPLACE INTO meta(name,value) VALUES('schema',?)", listOf(SCHEMA_VERSION.toString()))
            db.execute("INSERT OR REPLACE INTO meta(name,value) VALUES('mode',?)", listOf(mode.name))
            SearchIndexStore(db, mode)
        }

        private fun probe(db: SqliteHandle, allowFts: Boolean): Mode {
            if (!allowFts) return Mode.LIKE
            for ((mode, tokenizer) in listOf(Mode.FTS4_UNICODE61 to "unicode61", Mode.FTS4_SIMPLE to "simple")) {
                val created = runCatching {
                    db.execute("CREATE VIRTUAL TABLE doc_fts USING fts4(title, quote, body, ink, tokenize=$tokenizer, prefix=\"2,3\")")
                    db.execute("INSERT INTO doc_fts(rowid,title,quote,body,ink) VALUES(1,'probe','','','')")
                    check(db.query("SELECT rowid FROM doc_fts WHERE doc_fts MATCH ?", listOf("\"pro*\"")) { it.getLong("rowid") } == listOf(1L))
                    db.execute("DELETE FROM doc_fts")
                }.isSuccess
                if (created) return mode
                runCatching { db.execute("DROP TABLE IF EXISTS doc_fts") }
            }
            return Mode.LIKE
        }

        /** Each folded term becomes a quoted prefix phrase; FTS operators in user text stay literal. */
        internal fun ftsMatch(terms: List<String>) = terms.joinToString(" ") { "\"${it.replace("\"", " ").trim()}*\"" }
    }

    private val fts get() = mode != Mode.LIKE

    fun meta(name: String): String? =
        db.query("SELECT value FROM meta WHERE name=?", listOf(name)) { it.getString("value") }.singleOrNull()
    fun setMeta(name: String, value: String?) {
        if (value == null) db.execute("DELETE FROM meta WHERE name=?", listOf(name))
        else db.execute("INSERT OR REPLACE INTO meta(name,value) VALUES(?,?)", listOf(name, value))
    }

    /** Replaces a book's chapter starts ((section, title), any order). True when they changed. */
    fun setOutline(book: String, sections: List<Pair<Int, String>>): Boolean = db.transaction {
        val encoded = sections.sortedBy { it.first }.joinToString("\n") { "${it.first}\t${it.second.replace('\n', ' ').replace('\t', ' ')}" }
        val old = db.query("SELECT sections FROM outline WHERE book=?", listOf(book)) { it.getString("sections") }.singleOrNull()
        if (old == encoded) return@transaction false
        db.execute("INSERT OR REPLACE INTO outline(book, sections) VALUES(?,?)", listOf(book, encoded))
        true
    }

    /** The title of the chapter containing [section]: the last chapter start at or before it. */
    fun chapter(book: String, section: Int): String? =
        db.query("SELECT sections FROM outline WHERE book=?", listOf(book)) { it.getString("sections") }.singleOrNull()
            ?.split('\n')?.mapNotNull { line -> line.split('\t', limit = 2).takeIf { it.size == 2 }?.let { it[0].toIntOrNull()?.to(it[1]) } }
            ?.lastOrNull { it.first <= section }?.second?.takeIf { it.isNotBlank() }

    fun upsert(docs: List<SearchDoc>) = db.transaction {
        for (d in docs) {
            delete(d.key)
            val folded = listOf(d.title, d.quote, d.body, d.ink).joinToString("\n", transform = TextFold::fold)
            db.execute("""INSERT INTO doc(key,kind,subkind,item_id,container_id,container_title,location_label,order_key,created_at,
                signature,title,body,quote,ink,folder_id,folded,starred) VALUES(?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?)""",
                listOf(d.key, d.kind.wire, d.subkind, d.itemId, d.containerId, d.containerTitle, d.locationLabel, d.orderKey,
                    d.createdAt, d.signature, d.title, d.body, d.quote, d.ink, d.folderId, folded, if (d.starred) 1L else 0L))
            val row = rowid(d.key)!!
            for (tag in d.tags) db.execute("INSERT INTO doc_tag(doc,tag) VALUES(?,?)", listOf(row, tag))
            if (fts) db.execute("INSERT INTO doc_fts(rowid,title,quote,body,ink) VALUES(?,?,?,?,?)",
                listOf(row, TextFold.fold(d.title), TextFold.fold(d.quote), TextFold.fold(d.body), TextFold.fold(d.ink)))
        }
    }

    fun delete(keys: Collection<String>) = db.transaction { keys.forEach(::delete) }

    private fun delete(key: String) {
        val row = rowid(key) ?: return
        if (fts) db.execute("DELETE FROM doc_fts WHERE rowid=?", listOf(row))
        db.execute("DELETE FROM doc_tag WHERE doc=?", listOf(row))
        db.execute("DELETE FROM doc WHERE rowid=?", listOf(row))
    }

    fun clear() = db.transaction {
        if (fts) db.execute("DELETE FROM doc_fts")
        db.execute("DELETE FROM doc_tag"); db.execute("DELETE FROM doc")
    }

    private fun rowid(key: String) = db.query("SELECT rowid FROM doc WHERE key=?", listOf(key)) { it.getLong("rowid") }.singleOrNull()

    /** Stored signatures for a reconcile batch; missing keys are absent. */
    fun signatures(keys: Collection<String>): Map<String, String> = keys.chunked(256).flatMap { chunk ->
        db.query("SELECT key,signature FROM doc WHERE key IN (${chunk.joinToString { "?" }})", chunk) {
            it.getString("key")!! to it.getString("signature")!!
        }
    }.toMap()

    /** Indexed keys of one kind in key order, for sweeping out docs whose source is gone. */
    fun keys(kind: SearchDocKind, after: String = "", limit: Int = 256): List<String> =
        db.query("SELECT key FROM doc WHERE kind=? AND key>? ORDER BY key LIMIT ?", listOf(kind.wire, after, limit.toLong())) {
            it.getString("key")!!
        }

    /** Indexed keys inside one notebook or book, to drop documents whose source rows are gone. */
    fun keysIn(containerId: String): List<String> =
        db.query("SELECT key FROM doc WHERE container_id=? ORDER BY key", listOf(containerId)) { it.getString("key")!! }

    fun get(key: String): SearchDoc? = db.query("SELECT * FROM doc WHERE key=?", listOf(key), ::readDoc).singleOrNull()

    fun count(): Long = db.query("SELECT count(*) AS n FROM doc", emptyList()) { it.getLong("n")!! }.single()

    fun search(query: SearchQuery, cursor: String? = null, limit: Int = 20): SearchPage {
        require(limit in 1..100)
        val terms = TextFold.terms(query.text)
        val where = mutableListOf<String>(); val args = mutableListOf<Any?>()
        if (query.kinds.isNotEmpty()) { where += "d.kind IN (${query.kinds.joinToString { "?" }})"; args.addAll(query.kinds.map { it.wire }) }
        if (query.subkinds.isNotEmpty()) {
            where += "(d.kind<>'annotation' OR d.subkind IN (${query.subkinds.joinToString { "?" }}))"; args.addAll(query.subkinds)
        }
        if (query.tag != null) { where += "EXISTS(SELECT 1 FROM doc_tag t WHERE t.doc=d.rowid AND t.tag=?)"; args += query.tag }
        if (query.starredOnly) where += "d.starred=1"
        if (query.containerId != null) { where += "d.container_id=?"; args += query.containerId }
        if (query.untagged) where += "NOT EXISTS(SELECT 1 FROM doc_tag t WHERE t.doc=d.rowid)"
        if (query.folderId != null) { where += folderClause(query); args += query.folderId }
        if (terms.isEmpty()) return recent(where, args, cursor, limit)

        val rows: List<Pair<SearchDoc, Int>> = if (fts) {
            val sql = "SELECT d.*, matchinfo(doc_fts,'pcx') AS info FROM doc_fts JOIN doc d ON d.rowid=doc_fts.rowid " +
                "WHERE doc_fts MATCH ?${where.joinToString("") { " AND $it" }} LIMIT ${MAX_RANKED + 1}"
            db.query(sql, listOf<Any?>(ftsMatch(terms)) + args) { readDoc(it) to ftsScore(it.getBlob("info")!!, query.source) }
                .filter { it.second > 0 }
        } else {
            val likes = terms.map { "d.folded LIKE ? ESCAPE '\\'" }
            val sql = "SELECT d.* FROM doc d WHERE ${(likes + where).joinToString(" AND ")} LIMIT ${MAX_RANKED + 1}"
            db.query(sql, terms.map(LikeEscape::containsPattern) + args) { readDoc(it) }.map { it to likeScore(it, terms, query.source) }
                .filter { it.second > 0 }
        }
        val truncated = rows.size > MAX_RANKED
        val ranked = rows.take(MAX_RANKED).sortedWith(compareByDescending<Pair<SearchDoc, Int>> { it.second }
            .thenByDescending { it.first.createdAt }.thenBy { it.first.key })
        val start = cursor?.let { c -> ranked.indexOfFirst { rankCursor(it) == c } + 1 } ?: 0
        val page = ranked.drop(start).take(limit + 1)
        return SearchPage(page.take(limit).map { SearchResult(it.first, it.second) },
            if (page.size > limit) rankCursor(page[limit - 1]) else null, truncated)
    }

    /** Folder scope. With subfolders, walk the folder documents' parent links (the index mirrors the tree). */
    private fun folderClause(q: SearchQuery) = if (!q.subfolders) "COALESCE(d.folder_id,'')=?" else
        """COALESCE(d.folder_id,'') IN (WITH RECURSIVE tree(id) AS (SELECT ? UNION
            SELECT f.item_id FROM doc f JOIN tree ON COALESCE(f.folder_id,'')=tree.id WHERE f.kind='folder') SELECT id FROM tree)"""

    enum class Order { BY_CONTAINER, RECENT }

    /** Filtered listing without text ranking: by container title then reading order, or newest
     * first. [cursor] is an opaque offset; the Annotations view refreshes rather than reflows. */
    fun list(query: SearchQuery, order: Order, cursor: String? = null, limit: Int = 30): SearchPage {
        require(limit in 1..200 && query.text.isBlank())
        val where = mutableListOf<String>(); val args = mutableListOf<Any?>()
        if (query.kinds.isNotEmpty()) { where += "d.kind IN (${query.kinds.joinToString { "?" }})"; args.addAll(query.kinds.map { it.wire }) }
        if (query.subkinds.isNotEmpty()) { where += "d.subkind IN (${query.subkinds.joinToString { "?" }})"; args.addAll(query.subkinds) }
        if (query.tag != null) { where += "EXISTS(SELECT 1 FROM doc_tag t WHERE t.doc=d.rowid AND t.tag=?)"; args += query.tag }
        if (query.untagged) where += "NOT EXISTS(SELECT 1 FROM doc_tag t WHERE t.doc=d.rowid)"
        if (query.starredOnly) where += "d.starred=1"
        if (query.containerId != null) { where += "d.container_id=?"; args += query.containerId }
        if (query.folderId != null) { where += folderClause(query); args += query.folderId }
        val offset = cursor?.toLongOrNull()?.coerceAtLeast(0) ?: 0
        val sort = when (order) {
            Order.BY_CONTAINER -> "d.container_title COLLATE NOCASE, d.container_id, d.order_key, d.key"
            Order.RECENT -> "d.created_at DESC, d.key"
        }
        val docs = db.query("SELECT d.* FROM doc d${if (where.isEmpty()) "" else " WHERE " + where.joinToString(" AND ")} " +
            "ORDER BY $sort LIMIT ? OFFSET ?", args + (limit + 1L) + offset, ::readDoc)
        return SearchPage(docs.take(limit).map { SearchResult(it, 0) }, if (docs.size > limit) (offset + limit).toString() else null, false)
    }

    private fun recent(where: List<String>, args: List<Any?>, cursor: String?, limit: Int): SearchPage {
        val keyset = cursor?.split('|', limit = 2)?.takeIf { it.size == 2 }
        val clauses = where + listOfNotNull(keyset?.let { "(d.created_at<? OR (d.created_at=? AND d.key>?))" })
        val sql = "SELECT d.* FROM doc d${if (clauses.isEmpty()) "" else " WHERE " + clauses.joinToString(" AND ")} " +
            "ORDER BY d.created_at DESC, d.key LIMIT ?"
        val extra = keyset?.let { listOf(it[0].toLong(), it[0].toLong(), it[1]) }.orEmpty()
        val docs = db.query(sql, args + extra + (limit + 1L), ::readDoc)
        return SearchPage(docs.take(limit).map { SearchResult(it, 0) },
            if (docs.size > limit) docs[limit - 1].let { "${it.createdAt}|${it.key}" } else null, false)
    }

    private fun rankCursor(r: Pair<SearchDoc, Int>) = "${r.second}|${r.first.createdAt}|${r.first.key}"

    /** matchinfo 'pcx': phrase count, column count, then per phrase/column 3 ints (hits here,
     * hits everywhere, docs with hits). Every phrase must already match; weight where it hit. */
    private fun ftsScore(info: ByteArray, source: SearchQuery.Source): Int {
        val ints = IntArray(info.size / 4) { i ->
            (info[i * 4].toInt() and 0xff) or ((info[i * 4 + 1].toInt() and 0xff) shl 8) or
                ((info[i * 4 + 2].toInt() and 0xff) shl 16) or ((info[i * 4 + 3].toInt() and 0xff) shl 24)
        }
        val phrases = ints[0]; val columns = ints[1]
        val weights = intArrayOf(WEIGHT_TITLE, WEIGHT_QUOTE, WEIGHT_BODY, WEIGHT_BODY)
        val allowed = allowedColumns(source)
        var score = 0
        for (p in 0 until phrases) {
            var phraseScore = 0
            for (c in 0 until columns) {
                val hits = ints[2 + 3 * (p * columns + c)]
                if (hits > 0 && c in allowed) phraseScore += weights.getOrElse(c) { 1 } * minOf(hits, 3)
            }
            if (phraseScore == 0) return 0 // every term must match inside the chosen source
            score += phraseScore
        }
        return score
    }

    /** Column indexes (title, quote, body, ink) a match may use for [source]. */
    private fun allowedColumns(source: SearchQuery.Source) = when (source) {
        SearchQuery.Source.ALL -> setOf(0, 1, 2, 3)
        SearchQuery.Source.TYPED -> setOf(0, 1, 2)
        SearchQuery.Source.HANDWRITING -> setOf(3)
    }

    private fun likeScore(d: SearchDoc, terms: List<String>, source: SearchQuery.Source): Int {
        val fields = listOf(d.title, d.quote, d.body, d.ink).map(TextFold::fold)
        val weights = intArrayOf(WEIGHT_TITLE, WEIGHT_QUOTE, WEIGHT_BODY, WEIGHT_BODY)
        val allowed = allowedColumns(source)
        var score = 0
        for (t in terms) {
            val s = fields.indices.filter { it in allowed && fields[it].contains(t) }.sumOf { weights[it] }
            if (s == 0) return 0
            score += s
        }
        return score
    }

    private fun readDoc(r: io.rhizome.sqlite.SqliteRow): SearchDoc {
        val key = r.getString("key")!!
        return SearchDoc(SearchDocKind.of(r.getString("kind")!!), r.getString("item_id")!!, r.getString("container_id"),
            r.getString("container_title")!!, r.getString("location_label")!!, r.getString("order_key")!!,
            r.getLong("created_at")!!, r.getString("signature")!!, r.getString("title")!!, r.getString("body")!!,
            r.getString("quote")!!, r.getString("subkind")!!, r.getLong("starred") == 1L, tags(key),
            r.getString("folder_id"), r.getString("ink")!!)
    }

    private fun tags(key: String): Set<String> =
        db.query("SELECT t.tag FROM doc_tag t JOIN doc d ON d.rowid=t.doc WHERE d.key=?", listOf(key)) { it.getString("tag")!! }.toSet()
}
