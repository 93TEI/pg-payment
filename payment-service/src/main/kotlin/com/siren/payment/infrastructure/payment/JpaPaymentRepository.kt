package com.siren.payment.infrastructure.payment

import com.siren.payment.application.PaymentRepository
import com.siren.payment.domain.Payment
import com.siren.payment.domain.PaymentId
import org.springframework.stereotype.Repository

/**
 * `save` relies on plain JPA merge semantics: the id is application-assigned
 * (not @GeneratedValue), so Hibernate inserts on the first save for a given
 * id and updates on every later one — no separate insert/update branching
 * needed, unlike the idempotency adapter's unique-constraint race.
 *
 * There is no `@Version` column, so two concurrent read-modify-write saves
 * of the same payment could lose an update at the database level. This is
 * acceptable only because [com.siren.payment.application.AuthorizePaymentUseCase]
 * never lets two concurrent calls reach the same payment in the first place
 * — the idempotency reservation upstream is what actually prevents the race,
 * not this repository. A future feature that saves the same payment from
 * two independent code paths (e.g. a cancellation racing a capture) would
 * need optimistic locking added here.
 */
@Repository
class JpaPaymentRepository(
    private val jpaRepository: PaymentJpaRepository,
) : PaymentRepository {

    override fun save(payment: Payment) {
        jpaRepository.save(PaymentEntity.fromDomain(payment))
    }

    override fun findById(id: PaymentId): Payment? =
        jpaRepository.findById(id.value).map { it.toDomain() }.orElse(null)
}
