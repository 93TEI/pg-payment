package com.siren.main.client

import com.siren.main.MainServerApplication
import com.sun.net.httpserver.HttpExchange
import com.sun.net.httpserver.HttpServer
import io.github.resilience4j.circuitbreaker.CircuitBreakerRegistry
import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.AfterAll
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.boot.test.context.SpringBootTest
import org.springframework.test.context.DynamicPropertyRegistry
import org.springframework.test.context.DynamicPropertySource
import java.net.InetSocketAddress
import java.util.concurrent.CountDownLatch
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger

/**
 * Exercises the real Resilience4j-decorated Spring bean (not a manually
 * constructed instance, which would bypass the AOP proxy entirely — the
 * same mistake found and fixed in payment-service's OutboxRelay tests)
 * against a real HTTP server, so the annotations' actual runtime effect
 * is verified, not just assumed from their presence.
 */
@SpringBootTest(classes = [MainServerApplication::class], webEnvironment = SpringBootTest.WebEnvironment.NONE)
class WebClientPaymentServiceClientTest {

    @Autowired
    private lateinit var client: PaymentServiceClient

    @Autowired
    private lateinit var circuitBreakerRegistry: CircuitBreakerRegistry

    @BeforeEach
    fun resetFixtures() {
        fakeServer.hitCount.set(0)
        fakeServer.handler = { exchange -> fakeServer.respondJson(exchange, 500, """{"code":"ERROR","message":"boom"}""") }
        circuitBreakerRegistry.circuitBreaker("payment-service").reset()
    }

    @Test
    fun `authorize returns Authorized when payment-service responds 200 with an AUTHORIZED status`() {
        fakeServer.handler = { exchange -> fakeServer.respondJson(exchange, 200, """{"paymentId":"pay_1","status":"AUTHORIZED","reason":null}""") }

        val result = client.authorize(AuthorizePaymentRequest("merchant-1", 10_000, "KRW"), "merchant-key-1", "idem-1")

        assertThat(result).isEqualTo(PaymentAuthorizationResponse.Authorized("pay_1", "AUTHORIZED"))
        assertThat(fakeServer.hitCount.get()).isEqualTo(1)
    }

    @Test
    fun `authorize returns Declined when payment-service responds 200 with a DECLINED status`() {
        fakeServer.handler = { exchange -> fakeServer.respondJson(exchange, 200, """{"paymentId":"pay_1","status":"DECLINED","reason":"insufficient funds"}""") }

        val result = client.authorize(AuthorizePaymentRequest("merchant-1", 10_000, "KRW"), "merchant-key-1", "idem-1")

        assertThat(result).isEqualTo(PaymentAuthorizationResponse.Declined("pay_1", "insufficient funds"))
    }

    @Test
    fun `authorize returns DuplicateInProgress on 409 without retrying`() {
        fakeServer.handler = { exchange -> fakeServer.respondJson(exchange, 409, """{"code":"DUPLICATE_IN_PROGRESS","message":"in progress"}""") }

        val result = client.authorize(AuthorizePaymentRequest("merchant-1", 10_000, "KRW"), "merchant-key-1", "idem-1")

        assertThat(result).isEqualTo(PaymentAuthorizationResponse.DuplicateInProgress)
        assertThat(fakeServer.hitCount.get()).isEqualTo(1)
    }

    @Test
    fun `authorize returns PayloadMismatch on 422 without retrying`() {
        fakeServer.handler = { exchange -> fakeServer.respondJson(exchange, 422, """{"code":"PAYLOAD_MISMATCH","message":"different payload"}""") }

        val result = client.authorize(AuthorizePaymentRequest("merchant-1", 10_000, "KRW"), "merchant-key-1", "idem-1")

        assertThat(result).isEqualTo(PaymentAuthorizationResponse.PayloadMismatch)
        assertThat(fakeServer.hitCount.get()).isEqualTo(1)
    }

    @Test
    fun `authorize returns InvalidRequest on 400 without retrying, since it is a caller bug not a transient failure`() {
        fakeServer.handler = { exchange -> fakeServer.respondJson(exchange, 400, """{"code":"INVALID_REQUEST","message":"unknown currency XXX"}""") }

        val result = client.authorize(AuthorizePaymentRequest("merchant-1", 10_000, "XXX"), "merchant-key-1", "idem-1")

        assertThat(result).isEqualTo(PaymentAuthorizationResponse.InvalidRequest("unknown currency XXX"))
        assertThat(fakeServer.hitCount.get()).isEqualTo(1)
    }

    @Test
    fun `authorize retries on 500 then falls back to ServiceUnavailable once retries are exhausted`() {
        val result = client.authorize(AuthorizePaymentRequest("merchant-1", 10_000, "KRW"), "merchant-key-1", "idem-1")

        assertThat(result).isEqualTo(PaymentAuthorizationResponse.ServiceUnavailable)
        assertThat(fakeServer.hitCount.get()).isGreaterThan(1)
    }

    @Test
    fun `circuit opens after sustained failures and stops calling payment-service at all`() {
        repeat(4) { client.authorize(AuthorizePaymentRequest("merchant-1", 10_000, "KRW"), "merchant-key-1", "idem-$it") }
        val hitsBeforeTrippedCall = fakeServer.hitCount.get()

        val result = client.authorize(AuthorizePaymentRequest("merchant-1", 10_000, "KRW"), "merchant-key-1", "idem-after-open")

        assertThat(result).isEqualTo(PaymentAuthorizationResponse.ServiceUnavailable)
        assertThat(fakeServer.hitCount.get()).isEqualTo(hitsBeforeTrippedCall)
    }

    @Test
    fun `capture returns Success when payment-service responds 200`() {
        fakeServer.handler = { exchange -> fakeServer.respondJson(exchange, 200, """{"paymentId":"pay_1","status":"CAPTURED","reason":null}""") }

        val result = client.capture("pay_1")

        assertThat(result).isEqualTo(PaymentOperationResponse.Success("pay_1", "CAPTURED"))
    }

    @Test
    fun `capture returns NotFound when payment-service responds 404`() {
        fakeServer.handler = { exchange -> fakeServer.respondJson(exchange, 404, """{"code":"NOT_FOUND","message":"no payment found"}""") }

        val result = client.capture("missing")

        assertThat(result).isEqualTo(PaymentOperationResponse.NotFound)
        assertThat(fakeServer.hitCount.get()).isEqualTo(1)
    }

    @Test
    fun `capture returns InvalidState with the server message when payment-service responds 409`() {
        fakeServer.handler = { exchange -> fakeServer.respondJson(exchange, 409, """{"code":"INVALID_STATE","message":"cannot capture a payment in status CANCELLED"}""") }

        val result = client.capture("pay_1")

        assertThat(result).isEqualTo(PaymentOperationResponse.InvalidState("cannot capture a payment in status CANCELLED"))
    }

    @Test
    fun `cancel returns Success when payment-service responds 200`() {
        fakeServer.handler = { exchange -> fakeServer.respondJson(exchange, 200, """{"paymentId":"pay_1","status":"CANCELLED","reason":null}""") }

        val result = client.cancel("pay_1")

        assertThat(result).isEqualTo(PaymentOperationResponse.Success("pay_1", "CANCELLED"))
    }

    @Test
    fun `a call rejected by the bulkhead returns ServiceUnavailable without waiting for the in-flight call to finish`() {
        val inFlightStarted = CountDownLatch(1)
        val releaseInFlight = CountDownLatch(1)
        fakeServer.handler = { exchange ->
            inFlightStarted.countDown()
            releaseInFlight.await(5, TimeUnit.SECONDS)
            fakeServer.respondJson(exchange, 200, """{"paymentId":"pay_1","status":"AUTHORIZED","reason":null}""")
        }
        val executor = Executors.newSingleThreadExecutor()
        try {
            val inFlightCall = executor.submit<PaymentAuthorizationResponse> {
                client.authorize(AuthorizePaymentRequest("merchant-1", 10_000, "KRW"), "merchant-key-1", "idem-in-flight")
            }
            inFlightStarted.await(5, TimeUnit.SECONDS)

            val rejectedResult = client.authorize(AuthorizePaymentRequest("merchant-1", 10_000, "KRW"), "merchant-key-1", "idem-rejected")

            assertThat(rejectedResult).isEqualTo(PaymentAuthorizationResponse.ServiceUnavailable)
            releaseInFlight.countDown()
            assertThat(inFlightCall.get(5, TimeUnit.SECONDS)).isEqualTo(PaymentAuthorizationResponse.Authorized("pay_1", "AUTHORIZED"))
        } finally {
            executor.shutdown()
        }
    }

    companion object {
        private val fakeServer = FakePaymentServiceHttpServer()

        @JvmStatic
        @DynamicPropertySource
        fun registerProperties(registry: DynamicPropertyRegistry) {
            registry.add("payment-service.base-url") { "http://localhost:${fakeServer.port}" }
            registry.add("resilience4j.circuitbreaker.instances.payment-service.sliding-window-size") { "4" }
            registry.add("resilience4j.circuitbreaker.instances.payment-service.minimum-number-of-calls") { "4" }
            registry.add("resilience4j.circuitbreaker.instances.payment-service.failure-rate-threshold") { "50" }
            registry.add("resilience4j.circuitbreaker.instances.payment-service.wait-duration-in-open-state") { "5s" }
            registry.add("resilience4j.retry.instances.payment-service.max-attempts") { "3" }
            registry.add("resilience4j.retry.instances.payment-service.wait-duration") { "10ms" }
            registry.add("resilience4j.bulkhead.instances.payment-service.max-concurrent-calls") { "1" }
        }

        @JvmStatic
        @AfterAll
        fun stopFakeServer() {
            fakeServer.stop()
        }
    }
}

private class FakePaymentServiceHttpServer {
    private val server: HttpServer = HttpServer.create(InetSocketAddress(0), 0)
    val port: Int get() = server.address.port
    val hitCount = AtomicInteger(0)

    @Volatile
    var handler: (HttpExchange) -> Unit = { exchange -> respondJson(exchange, 500, """{"code":"ERROR","message":"unset handler"}""") }

    init {
        server.createContext("/") { exchange ->
            hitCount.incrementAndGet()
            handler(exchange)
        }
        server.executor = Executors.newCachedThreadPool()
        server.start()
    }

    fun stop() = server.stop(0)

    fun respondJson(exchange: HttpExchange, status: Int, body: String) {
        val bytes = body.toByteArray()
        exchange.responseHeaders.add("Content-Type", "application/json")
        exchange.sendResponseHeaders(status, bytes.size.toLong())
        exchange.responseBody.use { it.write(bytes) }
    }
}
