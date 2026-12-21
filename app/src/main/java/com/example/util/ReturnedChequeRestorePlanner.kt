package com.example.util

import com.example.data.local.ReturnedChequeCase
import com.example.data.local.ReturnedChequeCaseEvent
import com.example.data.local.ChequeTransferRecord

internal data class ReturnedChequeEventRestoreItem(
    val sourceId: Long,
    val event: ReturnedChequeCaseEvent,
    val reversesSourceEventId: Long?
)

internal data class ReturnedChequeRestorePlan(
    val casesToInsert: List<ReturnedChequeCase>,
    val caseSourceIdsToInsert: List<Long>,
    val caseSourceToLocalId: Map<Long, Long>,
    val eventsToInsert: List<ReturnedChequeEventRestoreItem>,
    val eventSourceToLocalId: Map<Long, Long>
)

/**
 * Builds a destination-aware append-only restore plan.
 *
 * Cheque/customer IDs in case/event rows must already have been remapped by the
 * caller. Transfer IDs are resolved exclusively through the transfer ledger map.
 * Newly inserted rows use id=0; the caller must insert in the returned order and
 * pair generated IDs with the corresponding source IDs.
 */
internal fun planReturnedChequeRestore(
    incomingCases: List<ReturnedChequeCase>,
    existingCases: List<ReturnedChequeCase>,
    incomingEvents: List<ReturnedChequeCaseEvent>,
    existingEvents: List<ReturnedChequeCaseEvent>,
    transferIdMap: Map<Long, Long>
): ReturnedChequeRestorePlan {
    require(incomingCases.all { it.id > 0L } &&
        incomingCases.map { it.id }.distinct().size == incomingCases.size) {
        "شناسه پرونده چک برگشتی در فایل پشتیبان معتبر یا یکتا نیست."
    }
    require(incomingEvents.all { it.id > 0L } &&
        incomingEvents.map { it.id }.distinct().size == incomingEvents.size) {
        "شناسه رویداد چک برگشتی در فایل پشتیبان معتبر یا یکتا نیست."
    }

    fun sameCaseIdentity(a: ReturnedChequeCase, b: ReturnedChequeCase): Boolean =
        a.originalChequeId == b.originalChequeId &&
            a.customerId == b.customerId &&
            a.originalChequeNumberSnapshot == b.originalChequeNumberSnapshot &&
            a.drawerNameSnapshot == b.drawerNameSnapshot &&
            a.faceAmount == b.faceAmount &&
            a.currency == b.currency &&
            a.openedAt == b.openedAt &&
            a.openedDateShamsi == b.openedDateShamsi

    val existingCaseByCheque = existingCases.groupBy { it.originalChequeId }
    require(existingCaseByCheque.values.all { it.size == 1 }) {
        "پرونده‌های چک برگشتی مقصد برای یک چک مبهم هستند."
    }
    val incomingChequeIds = HashSet<Long>()
    val caseMap = linkedMapOf<Long, Long>()
    val casesToInsert = mutableListOf<ReturnedChequeCase>()
    val caseSourceIdsToInsert = mutableListOf<Long>()

    incomingCases.forEach { source ->
        require(incomingChequeIds.add(source.originalChequeId)) {
            "فایل پشتیبان برای یک چک بیش از یک پرونده دارد."
        }
        val destination = existingCaseByCheque[source.originalChequeId]?.singleOrNull()
        if (destination != null) {
            require(sameCaseIdentity(source, destination)) {
                "پرونده همان چک در دستگاه مقصد با مشخصات ثابت متفاوت وجود دارد."
            }
            caseMap[source.id] = destination.id
        } else {
            casesToInsert += source.copy(id = 0L)
            caseSourceIdsToInsert += source.id
        }
    }

    val existingByKey = existingEvents.groupBy { it.idempotencyKey }
    require(existingByKey.values.all { it.size == 1 }) {
        "کلید تکرارپذیری رویدادها در دستگاه مقصد یکتا نیست."
    }
    require(incomingEvents.all { it.idempotencyKey.isNotBlank() } &&
        incomingEvents.map { it.idempotencyKey }.distinct().size == incomingEvents.size) {
        "کلید تکرارپذیری رویدادهای فایل پشتیبان خالی یا تکراری است."
    }
    val sourceEventIds = incomingEvents.mapTo(HashSet()) { it.id }
    incomingEvents.forEach { event ->
        require(event.caseId in incomingCases.mapTo(HashSet()) { it.id }) {
            "رویداد به پرونده‌ای خارج از فایل پشتیبان اشاره می‌کند."
        }
        event.reversesEventId?.let { reversed ->
            require(reversed != event.id && reversed in sourceEventIds) {
                "رویداد معکوس‌شده در فایل پشتیبان موجود نیست یا به خودش اشاره می‌کند."
            }
        }
        event.sourceTransferRecordId?.let { sourceTransferId ->
            require(sourceTransferId in transferIdMap) {
                "شناسه گردش چک مرتبط با رویداد قابل نگاشت نیست."
            }
        }
    }

    fun canonical(event: ReturnedChequeCaseEvent): ReturnedChequeCaseEvent =
        event.copy(id = 0L)

    val eventMap = linkedMapOf<Long, Long>()
    val pending = incomingEvents.associateBy { it.id }.toMutableMap()
    val eventsToInsert = mutableListOf<ReturnedChequeEventRestoreItem>()
    val caseSourceToLocal = caseMap.toMutableMap()

    // A case without a local mapping is awaiting insertion. Its source ID is kept
    // in the plan; the restore executor fills the map immediately after each insert.
    // Event planning can therefore be completed only after case rows are persisted.
    return ReturnedChequeRestorePlan(
        casesToInsert = casesToInsert,
        caseSourceIdsToInsert = caseSourceIdsToInsert,
        caseSourceToLocalId = caseSourceToLocal,
        eventsToInsert = emptyList(),
        eventSourceToLocalId = emptyMap()
    ).also {
        // Event planning is intentionally deferred until generated case IDs are
        // available. The overload below performs this second phase.
    }
}

/** Plans the event phase after caseSourceToLocalId has been completed by inserts. */
internal fun planReturnedChequeEventRestore(
    incomingEvents: List<ReturnedChequeCaseEvent>,
    existingEvents: List<ReturnedChequeCaseEvent>,
    caseSourceToLocalId: Map<Long, Long>,
    transferIdMap: Map<Long, Long>
): Pair<List<ReturnedChequeEventRestoreItem>, Map<Long, Long>> {
    require(incomingEvents.all { it.id > 0L } &&
        incomingEvents.map { it.id }.distinct().size == incomingEvents.size) {
        "شناسه رویداد چک برگشتی در فایل پشتیبان معتبر یا یکتا نیست."
    }
    require(incomingEvents.all { it.idempotencyKey.isNotBlank() } &&
        incomingEvents.map { it.idempotencyKey }.distinct().size == incomingEvents.size) {
        "کلید تکرارپذیری رویدادهای فایل پشتیبان خالی یا تکراری است."
    }
    val sourceIds = incomingEvents.mapTo(HashSet()) { it.id }
    val existingByKey = existingEvents.groupBy { it.idempotencyKey }
    require(existingByKey.values.all { it.size == 1 }) {
        "کلید تکرارپذیری رویدادها در دستگاه مقصد یکتا نیست."
    }
    val pending = incomingEvents.associateBy { it.id }.toMutableMap()
    val eventMap = linkedMapOf<Long, Long>()
    val processedSourceIds = mutableSetOf<Long>()
    val insertItems = mutableListOf<ReturnedChequeEventRestoreItem>()

    incomingEvents.forEach { event ->
        require(event.caseId in caseSourceToLocalId) {
            "پرونده مقصد برای رویداد چک برگشتی پیدا نشد."
        }
        event.sourceTransferRecordId?.let {
            require(it in transferIdMap) { "شناسه گردش چک مرتبط با رویداد قابل نگاشت نیست." }
        }
        event.reversesEventId?.let { reversedId ->
            require(reversedId != event.id && reversedId in sourceIds) {
                "رویداد مرجع برای ثبت رویداد معکوس موجود نیست."
            }
            val predecessor = incomingEvents.single { it.id == reversedId }
            require(predecessor.caseId == event.caseId) {
                "رویداد معکوس و رویداد مرجع باید متعلق به یک پرونده باشند."
            }
        }
    }

    while (pending.isNotEmpty()) {
        val ready = pending.values.filter { event ->
            event.reversesEventId == null || event.reversesEventId in processedSourceIds
        }.sortedWith(compareBy<ReturnedChequeCaseEvent> { it.effectiveAt }.thenBy { it.id })
        require(ready.isNotEmpty()) {
            "زنجیره ارجاع رویدادهای چک برگشتی دارای چرخه یا ارجاع حل‌نشده است."
        }
        ready.forEach { source ->
            val mappedCaseId = caseSourceToLocalId[source.caseId]
                ?: throw IllegalArgumentException("شناسه پرونده رویداد قابل نگاشت نیست.")
            val mappedTransferId = source.sourceTransferRecordId?.let { transferIdMap[it] }
            val mappedReverseId = source.reversesEventId?.let { eventMap[it] }
            val candidate = source.copy(
                id = 0L,
                caseId = mappedCaseId,
                sourceTransferRecordId = mappedTransferId,
                reversesEventId = mappedReverseId
            )
            val existing = existingByKey[source.idempotencyKey]?.singleOrNull()
            if (existing != null) {
                require(existing.copy(id = 0L) == candidate) {
                    "کلید تکرارپذیری رویداد قبلاً با محتوای متفاوت ثبت شده است."
                }
                eventMap[source.id] = existing.id
            } else {
                insertItems += ReturnedChequeEventRestoreItem(
                    sourceId = source.id,
                    event = candidate.copy(reversesEventId = null),
                    reversesSourceEventId = source.reversesEventId
                )
            }
            processedSourceIds += source.id
            pending.remove(source.id)
        }
    }
    return insertItems to eventMap
}

/**
 * Returns a deterministic topological order for the append-only returned-cheque event
 * ledger. A reversal can only be processed after its predecessor has a destination ID;
 * the restore executor must therefore insert/resolve each returned event before moving on.
 */
internal fun orderReturnedChequeEventsForRestore(
    incomingEvents: List<ReturnedChequeCaseEvent>
): List<ReturnedChequeCaseEvent> {
    require(incomingEvents.all { it.id > 0L } &&
        incomingEvents.map { it.id }.distinct().size == incomingEvents.size) {
        "شناسه رویداد چک برگشتی در فایل پشتیبان معتبر یا یکتا نیست."
    }
    val pending = incomingEvents.associateBy { it.id }.toMutableMap()
    incomingEvents.forEach { event ->
        event.reversesEventId?.let { predecessorId ->
            require(predecessorId != event.id && predecessorId in pending) {
                "رویداد مرجع برای ثبت رویداد معکوس موجود نیست."
            }
            require(pending.getValue(predecessorId).caseId == event.caseId) {
                "رویداد معکوس و رویداد مرجع باید متعلق به یک پرونده باشند."
            }
        }
    }
    val ordered = mutableListOf<ReturnedChequeCaseEvent>()
    val processed = mutableSetOf<Long>()
    while (pending.isNotEmpty()) {
        val ready = pending.values.filter { event ->
            event.reversesEventId == null || event.reversesEventId in processed
        }.sortedWith(compareBy<ReturnedChequeCaseEvent> { it.effectiveAt }.thenBy { it.id })
        require(ready.isNotEmpty()) {
            "زنجیره ارجاع رویدادهای چک برگشتی دارای چرخه یا ارجاع حل‌نشده است."
        }
        ready.forEach { event ->
            ordered += event
            processed += event.id
            pending.remove(event.id)
        }
    }
    return ordered
}

/**
 * Existing destination cases are append-only and may be ahead of an older backup.
 * Newly inserted cases, however, must match the complete remapped source snapshot.
 */
internal fun matchesReturnedChequeCaseRestoreReadback(
    source: ReturnedChequeCase,
    persisted: ReturnedChequeCase,
    existingDestination: ReturnedChequeCase?
): Boolean = if (existingDestination == null) {
    persisted.copy(id = 0L) == source.copy(id = 0L)
} else {
    persisted == existingDestination
}
