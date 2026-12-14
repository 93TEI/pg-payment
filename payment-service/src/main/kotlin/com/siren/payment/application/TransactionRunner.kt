package com.siren.payment.application

/**
 * Runs [action] in a single new local database transaction, so that
 * multiple writes inside it (e.g. saving a [com.siren.payment.domain.Payment]
 * and its [com.siren.payment.domain.OutboxMessage] together) commit or roll
 * back as one unit. A generic seam rather than a one-off method on a single
 * repository, so any future multi-write atomicity need can reuse it.
 */
interface TransactionRunner {
    fun <T : Any> runInNewTransaction(action: () -> T): T
}
