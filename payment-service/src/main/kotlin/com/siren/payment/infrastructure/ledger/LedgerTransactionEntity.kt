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
 * Entries are stored as a single JSON column, not a child table: settlement
 * only ever needs "every unsettled transaction for merchant X", not to query
 * individual entries across transactions by account — that query is answered
 * in application code via [com.siren.payment.domain.LedgerTransaction.netMerchantPayable]
 * over the (small, per-merchant, per-period) rows this entity's own columns
 * already select. A relational entries table remains easy to add later if a
 * finer-grained query ever needs it.
 */
@Entity
@Table(name = "ledger_transactions")
class LedgerTransactionEntity(
    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    val id: Long? = null,

    @Column(name = "payment_id", nullable = false)
    val paymentId: String,

    @Column(name = "merchant_id", nullable = false)
    val merchantId: String,

    @Enumerated(EnumType.STRING)
    @Column(nullable = false)
    val type: LedgerTransactionType,

    @Column(nullable = false)
    val entries: String,

    @Column(name = "recorded_at", nullable = false)
    val recordedAt: Instant,

    @Column(name = "settled_at")
    val settledAt: Instant? = null,
)
