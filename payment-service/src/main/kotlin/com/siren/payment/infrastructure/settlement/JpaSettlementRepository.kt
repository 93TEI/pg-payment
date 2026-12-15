package com.siren.payment.infrastructure.settlement

import com.siren.payment.application.SettlementRepository
import com.siren.payment.domain.Settlement
import org.springframework.stereotype.Repository

@Repository
class JpaSettlementRepository(
    private val jpaRepository: SettlementJpaRepository,
) : SettlementRepository {

    override fun save(settlement: Settlement) {
        jpaRepository.save(SettlementEntity.fromDomain(settlement))
    }

    override fun findByMerchantId(merchantId: String): List<Settlement> =
        jpaRepository.findByMerchantId(merchantId).map { it.toDomain() }
}
