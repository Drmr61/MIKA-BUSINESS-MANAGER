package com.example.data.local

import androidx.room.Entity
import androidx.room.ForeignKey
import androidx.room.Index
import androidx.room.PrimaryKey

object ReturnedChequeCaseState {
    const val OPEN_UNRESOLVED = "OPEN_UNRESOLVED"
    const val PARTIALLY_SETTLED = "PARTIALLY_SETTLED"
    const val AWAITING_EXCESS_DISPOSITION = "AWAITING_EXCESS_DISPOSITION"
    const val FINANCIALLY_SETTLED_INSTRUMENT_PENDING = "FINANCIALLY_SETTLED_INSTRUMENT_PENDING"
    const val CLOSED = "CLOSED"
}

/** Immutable identity/snapshot plus a rebuildable lifecycle projection for one endorsed cheque. */
@Entity(
    tableName = "returned_cheque_cases",
    foreignKeys = [
        ForeignKey(
            entity = Cheque::class, parentColumns = ["id"], childColumns = ["originalChequeId"],
            onDelete = ForeignKey.RESTRICT, onUpdate = ForeignKey.NO_ACTION
        ),
        ForeignKey(
            entity = Customer::class, parentColumns = ["id"], childColumns = ["customerId"],
            onDelete = ForeignKey.RESTRICT, onUpdate = ForeignKey.NO_ACTION
        )
    ],
    indices = [
        Index(value = ["originalChequeId"], unique = true),
        Index(value = ["customerId"]),
        Index(value = ["state"]),
        Index(value = ["updatedAt"])
    ]
)
data class ReturnedChequeCase(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val originalChequeId: Long,
    val customerId: Long,
    val originalChequeNumberSnapshot: String,
    val drawerNameSnapshot: String,
    val faceAmount: Long,
    val currency: String,
    val openedAt: Long,
    val openedDateShamsi: String,
    val state: String = ReturnedChequeCaseState.OPEN_UNRESOLVED,
    val updatedAt: Long = openedAt
)

object ReturnedChequeCaseEventType {
    const val RETURNED_BY_ENDORSER_TO_BUSINESS = "RETURNED_BY_ENDORSER_TO_BUSINESS"
    const val CUSTOMER_RECEIPT = "CUSTOMER_RECEIPT"
    const val SUPPLIER_SETTLEMENT = "SUPPLIER_SETTLEMENT"
    const val REPLACEMENT_CHEQUE_RECEIVED = "REPLACEMENT_CHEQUE_RECEIVED"
    const val REPLACEMENT_CHEQUE_CLEARED = "REPLACEMENT_CHEQUE_CLEARED"
    const val REPLACEMENT_CHEQUE_BANK_RETURNED = "REPLACEMENT_CHEQUE_BANK_RETURNED"
    const val ORIGINAL_CHEQUE_CLEARED = "ORIGINAL_CHEQUE_CLEARED"
    const val ORIGINAL_CHEQUE_BANK_RETURNED = "ORIGINAL_CHEQUE_BANK_RETURNED"
    const val EXCESS_CREDITED_TO_CUSTOMER = "EXCESS_CREDITED_TO_CUSTOMER"
    const val EXCESS_REFUNDED_TO_CUSTOMER = "EXCESS_REFUNDED_TO_CUSTOMER"
    const val ORIGINAL_CHEQUE_RETURNED_TO_CUSTOMER = "ORIGINAL_CHEQUE_RETURNED_TO_CUSTOMER"
}

/** Append-only facts. Monetary effects are derived from eventType, never from free-form notes. */
@Entity(
    tableName = "returned_cheque_case_events",
    foreignKeys = [
        ForeignKey(
            entity = ReturnedChequeCase::class, parentColumns = ["id"], childColumns = ["caseId"],
            onDelete = ForeignKey.RESTRICT, onUpdate = ForeignKey.NO_ACTION
        ),
        ForeignKey(
            entity = Cheque::class, parentColumns = ["id"], childColumns = ["originalChequeId"],
            onDelete = ForeignKey.RESTRICT, onUpdate = ForeignKey.NO_ACTION
        ),
        ForeignKey(
            entity = Cheque::class, parentColumns = ["id"], childColumns = ["replacementChequeId"],
            onDelete = ForeignKey.RESTRICT, onUpdate = ForeignKey.NO_ACTION
        ),
        ForeignKey(
            entity = ChequeTransferRecord::class, parentColumns = ["id"], childColumns = ["sourceTransferRecordId"],
            onDelete = ForeignKey.RESTRICT, onUpdate = ForeignKey.NO_ACTION
        ),
        ForeignKey(
            entity = ReturnedChequeCaseEvent::class, parentColumns = ["id"], childColumns = ["reversesEventId"],
            onDelete = ForeignKey.RESTRICT, onUpdate = ForeignKey.NO_ACTION
        )
    ],
    indices = [
        Index(value = ["caseId", "effectiveAt", "id"]),
        Index(value = ["idempotencyKey"], unique = true),
        Index(value = ["replacementChequeId"], unique = true),
        Index(value = ["reversesEventId"], unique = true),
        Index(value = ["eventType"]),
        Index(value = ["originalChequeId"]),
        Index(value = ["sourceTransferRecordId"])
    ]
)
data class ReturnedChequeCaseEvent(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val caseId: Long,
    val eventType: String,
    val amount: Long? = null,
    val effectiveAt: Long,
    val effectiveDateShamsi: String,
    val createdAt: Long,
    val idempotencyKey: String,
    val originalChequeId: Long? = null,
    // Set only on the unique receipt event; later events point back through reversesEventId.
    val replacementChequeId: Long? = null,
    val sourceTransferRecordId: Long? = null,
    val reversesEventId: Long? = null,
    val actor: String = "",
    val source: String = "",
    val note: String = ""
)