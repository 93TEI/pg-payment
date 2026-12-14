package com.siren.payment.infrastructure.transaction

import com.siren.payment.application.TransactionRunner
import org.springframework.stereotype.Component
import org.springframework.transaction.PlatformTransactionManager
import org.springframework.transaction.support.TransactionTemplate

/**
 * Uses PROPAGATION_REQUIRES_NEW (not the default REQUIRED) so this always
 * starts a genuinely new, independently-committed transaction regardless of
 * whether a caller happens to be running inside an ambient one — the same
 * choice already made for the idempotency repository's writes, for the same
 * reason (self-invocation / nested-transaction surprises are easy to get
 * wrong with REQUIRED, and this type's whole purpose is a guaranteed atomic
 * unit of work).
 */
@Component
class SpringTransactionRunner(
    transactionManager: PlatformTransactionManager,
) : TransactionRunner {

    private val transactionTemplate = TransactionTemplate(transactionManager).apply {
        propagationBehavior = org.springframework.transaction.TransactionDefinition.PROPAGATION_REQUIRES_NEW
    }

    override fun <T : Any> runInNewTransaction(action: () -> T): T =
        requireNotNull(transactionTemplate.execute { action() }) {
            "TransactionTemplate.execute returned null, which runInNewTransaction's non-null action must not produce"
        }
}
