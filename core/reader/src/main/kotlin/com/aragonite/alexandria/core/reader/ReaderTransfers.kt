package com.aragonite.alexandria.core.reader

import io.rhizome.core.*
import io.rhizome.sqlite.SqliteTransferQueue
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.*

/** Same non-secret scope as the scheduler. Never put a token or password in SQLite. */
fun readerTransferScope(server:String,account:String,library:String):String =
    assetDigest(JsonArray(listOf(server,account,library).map(::JsonPrimitive)).toString().toByteArray())

data class BookTransferSnapshot(val book:BookSnapshot,val transfer:TransferJob?)
data class BookTransferPage(val books:List<BookTransferSnapshot>,val next:String?,val connected:Boolean)

/** Read-only, bounded observation. In particular, viewing an unconfigured library must not
 * create scheduler tables, enroll a device, scan file bytes or schedule downloads. */
suspend fun ReaderStorage.bookTransfers(scope:String?,after:String?=null,limit:Int=20):BookTransferPage = withContext(dispatcher) {
    require(limit in 1..64)
    val rows=books.list(after,limit+1,includeDeleted=true)
    val hasQueue=scope!=null && db.query("SELECT name FROM sqlite_master WHERE type='table' AND name='rhizome_transfer_job'") {
        it.getString("name")
    }.isNotEmpty()
    val queue=if(hasQueue) SqliteTransferQueue(db,dispatcher,requireNotNull(scope)) else null
    BookTransferPage(rows.take(limit).map {BookTransferSnapshot(it,queue?.job(it.book.id))},
        if(rows.size>limit) rows[limit-1].book.id else null,scope!=null)
}
