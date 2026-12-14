package com.siren.payment.infrastructure.ledger

import com.siren.payment.domain.LedgerTransactionType
import jakarta.persistence.Column
import jakarta.persistence.Entity
import jakarta.persistence.EnumType
import jakarta.persistence.Enumerated
import jakarta.persistence.GeneratedValue
import jakarta.persistence.GenerationType
import jakarta.persistence.Id
import jakarta.persistence.Table
import java.time.Instant

/**
 * Entries are stored as a single JSON column, not a child table: nothing in
 * this codebase yet needs to query individual entries across transactions
 * (e.g. "sum all PLATFORM_REVENUE credits") — only "the entries for payment
 * X's capture/refund". A relational entries table is easy to add later if
 * settlement reporting needs it; adding it speculatively now is not.
 */
@Entity
@Table(name = "ledger_transactions")
class LedgerTransactionEntity(
    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    val id: Long? = null,

    @Column(name = "payment_id", nullable = false)
    val paymentId: String,

    @Enumerated(EnumType.STRING)
    @Column(nullable = false)
    val type: LedgerTransactionType,

    @Column(nullable = false)
    val entries: String,

    @Column(name = "recorded_at", nullable = false)
    val recordedAt: Instant,
)
