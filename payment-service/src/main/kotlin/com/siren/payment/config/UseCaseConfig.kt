package com.siren.payment.config

import com.siren.payment.application.AcquirerGateway
import com.siren.payment.application.AuthorizePaymentUseCase
import com.siren.payment.application.CancelPaymentUseCase
import com.siren.payment.application.CapturePaymentUseCase
import com.siren.payment.application.DistributedLock
import com.siren.payment.application.IdempotencyGuard
import com.siren.payment.application.IdempotencyRecordRepository
import com.siren.payment.application.IdempotencyService
import com.siren.payment.application.LedgerRepository
import com.siren.payment.application.OutboxRepository
import com.siren.payment.application.PaymentAuthorizationOutcomeCodec
import com.siren.payment.application.PaymentRepository
import com.siren.payment.application.PayoutGateway
import com.siren.payment.application.RunSettlementBatchUseCase
import com.siren.payment.application.SettleMerchantUseCase
import com.siren.payment.application.SettlementRepository
import com.siren.payment.application.TransactionRunner
import com.siren.payment.domain.Money
import com.siren.payment.domain.PaymentId
import com.siren.payment.domain.SettlementId
import org.springframework.beans.factory.annotation.Value
import org.springframework.context.annotation.Bean
import org.springframework.context.annotation.Configuration
import java.util.UUID

/**
 * Wires the application layer's plain, framework-free classes into Spring
 * beans, injecting the infrastructure adapters Spring already manages.
 *
 * [capturePlatformFeeRateBps] defaults to 0 (no fee): the actual fee policy
 * is a business decision not yet made, deliberately deferred — see
 * [CapturePaymentUseCase]'s `platformFeeCalculator` parameter.
 */
@Configuration
class UseCaseConfig {

    @Bean
    fun idempotencyService(repository: IdempotencyRecordRepository): IdempotencyService =
        IdempotencyService(repository, IdempotencyGuard())

    @Bean
    fun authorizePaymentUseCase(
        idempotencyService: IdempotencyService,
        paymentRepository: PaymentRepository,
        outboxRepository: OutboxRepository,
        transactionRunner: TransactionRunner,
        acquirerGateway: AcquirerGateway,
        outcomeCodec: PaymentAuthorizationOutcomeCodec,
    ): AuthorizePaymentUseCase = AuthorizePaymentUseCase(
        idempotencyService,
        paymentRepository,
        outboxRepository,
        transactionRunner,
        acquirerGateway,
        { PaymentId("pay_${UUID.randomUUID()}") },
        outcomeCodec,
    )

    @Bean
    fun capturePaymentUseCase(
        paymentRepository: PaymentRepository,
        ledgerRepository: LedgerRepository,
        transactionRunner: TransactionRunner,
        distributedLock: DistributedLock,
        @Value("\${payment.capture.platform-fee-rate-bps:0}") capturePlatformFeeRateBps: Long,
    ): CapturePaymentUseCase = CapturePaymentUseCase(
        paymentRepository,
        ledgerRepository,
        transactionRunner,
        distributedLock,
        { amount -> Money(amount.minorUnits * capturePlatformFeeRateBps / 10_000, amount.currency) },
    )

    @Bean
    fun cancelPaymentUseCase(
        paymentRepository: PaymentRepository,
        ledgerRepository: LedgerRepository,
        transactionRunner: TransactionRunner,
        distributedLock: DistributedLock,
    ): CancelPaymentUseCase = CancelPaymentUseCase(paymentRepository, ledgerRepository, transactionRunner, distributedLock)

    @Bean
    fun settleMerchantUseCase(
        ledgerRepository: LedgerRepository,
        settlementRepository: SettlementRepository,
        outboxRepository: OutboxRepository,
        transactionRunner: TransactionRunner,
        payoutGateway: PayoutGateway,
    ): SettleMerchantUseCase = SettleMerchantUseCase(
        ledgerRepository,
        settlementRepository,
        outboxRepository,
        transactionRunner,
        payoutGateway,
        { SettlementId("settle_${UUID.randomUUID()}") },
    )

    @Bean
    fun runSettlementBatchUseCase(
        ledgerRepository: LedgerRepository,
        settleMerchantUseCase: SettleMerchantUseCase,
    ): RunSettlementBatchUseCase = RunSettlementBatchUseCase(ledgerRepository, settleMerchantUseCase)
}
