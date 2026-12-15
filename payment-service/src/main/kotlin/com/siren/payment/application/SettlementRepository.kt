package com.siren.payment.application

import com.siren.payment.domain.Settlement

interface SettlementRepository {
    fun save(settlement: Settlement)

    /** Every settlement ever recorded for [merchantId], for audit/reconciliation lookup. */
    fun findByMerchantId(merchantId: String): List<Settlement>
}
