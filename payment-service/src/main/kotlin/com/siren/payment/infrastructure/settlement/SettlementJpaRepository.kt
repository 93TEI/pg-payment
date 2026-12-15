package com.siren.payment.infrastructure.settlement

import org.springframework.data.jpa.repository.JpaRepository

interface SettlementJpaRepository : JpaRepository<SettlementEntity, String> {
    fun findByMerchantId(merchantId: String): List<SettlementEntity>
}
