package com.procureflow.security;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneId;
import java.time.ZoneOffset;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;

import org.junit.jupiter.api.Test;
import org.springframework.mock.web.MockHttpServletRequest;

class LoginRateLimiterTests {

    private static final Duration WINDOW = Duration.ofMinutes(15);

    /** A clock the test moves by hand. */
    private static final class TestClock extends Clock {
        private Instant now = Instant.parse("2026-01-01T00:00:00Z");

        @Override
        public Instant instant() {
            return now;
        }

        @Override
        public ZoneId getZone() {
            return ZoneOffset.UTC;
        }

        @Override
        public Clock withZone(ZoneId zone) {
            return this;
        }
    }

    private final TestClock clock = new TestClock();

    private LoginRateLimiter limiter(int perAccount, int perClient, int maxTracked) {
        return new LoginRateLimiter(perAccount, perClient, WINDOW, maxTracked, clock);
    }

    @Test
    void refusesAfterTheAccountLimitAndAllowsAgainWhenTheWindowEnds() {
        LoginRateLimiter limiter = limiter(3, 100, 100);
        for (int i = 0; i < 3; i++) {
            assertThat(limiter.tryAcquire("1.1.1.1", "a@x.test")).isZero();
        }

        assertThat(limiter.tryAcquire("1.1.1.1", "a@x.test")).isEqualTo(WINDOW);
        clock.now = clock.now.plus(Duration.ofMinutes(10));
        // Refused attempts do not push the end of the window further away.
        assertThat(limiter.tryAcquire("1.1.1.1", "a@x.test")).isEqualTo(Duration.ofMinutes(5));
        clock.now = clock.now.plus(Duration.ofMinutes(5));
        assertThat(limiter.tryAcquire("1.1.1.1", "a@x.test")).isZero();
    }

    @Test
    void anotherClientCanStillSignInToTheSameAccount() {
        LoginRateLimiter limiter = limiter(2, 100, 100);
        limiter.tryAcquire("1.1.1.1", "victim@x.test");
        limiter.tryAcquire("1.1.1.1", "victim@x.test");

        assertThat(limiter.tryAcquire("1.1.1.1", "victim@x.test")).isPositive();
        assertThat(limiter.tryAcquire("2.2.2.2", "victim@x.test")).isZero();
    }

    @Test
    void oneClientTryingManyAccountsIsStopped() {
        LoginRateLimiter limiter = limiter(5, 4, 100);
        for (int i = 0; i < 4; i++) {
            assertThat(limiter.tryAcquire("1.1.1.1", "user" + i + "@x.test")).isZero();
        }

        assertThat(limiter.tryAcquire("1.1.1.1", "user9@x.test")).isPositive();
    }

    @Test
    void successfulSignInsAreNotCounted() {
        LoginRateLimiter limiter = limiter(2, 3, 100);
        for (int i = 0; i < 20; i++) {
            assertThat(limiter.tryAcquire("1.1.1.1", "a@x.test")).isZero();
            limiter.recordSuccess("1.1.1.1", "a@x.test");
        }
        assertThat(limiter.size()).isZero();
    }

    @Test
    void memoryIsBoundedAndExpiredCountersAreRemoved() {
        LoginRateLimiter limiter = limiter(5, 1000, 10);
        for (int i = 0; i < 200; i++) {
            limiter.tryAcquire("10.0.0." + i, "a@x.test");
        }
        assertThat(limiter.size()).isEqualTo(10);

        clock.now = clock.now.plus(WINDOW);
        limiter.tryAcquire("1.1.1.1", "a@x.test");
        assertThat(limiter.size()).isEqualTo(2);
    }

    @Test
    void parallelAttemptsCannotPassTheLimit() throws Exception {
        LoginRateLimiter limiter = limiter(5, 1000, 100);
        AtomicInteger allowed = new AtomicInteger();
        CountDownLatch start = new CountDownLatch(1);
        try (var pool = Executors.newFixedThreadPool(16)) {
            for (int i = 0; i < 200; i++) {
                pool.submit(() -> {
                    start.await();
                    if (limiter.tryAcquire("1.1.1.1", "a@x.test").isZero()) {
                        allowed.incrementAndGet();
                    }
                    return null;
                });
            }
            start.countDown();
            pool.shutdown();
            assertThat(pool.awaitTermination(10, TimeUnit.SECONDS)).isTrue();
        }
        assertThat(allowed.get()).isEqualTo(5);
    }

    @Test
    void limitsMustBePositive() {
        assertThatThrownBy(() -> limiter(0, 1, 10)).isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    void ipv6AddressesAreGroupedByTheirFirst64Bits() {
        assertThat(clientOf("2001:db8:1:2:aaaa::1")).isEqualTo(clientOf("2001:db8:1:2:bbbb::2"))
                .isEqualTo("20010db800010002/64");
        assertThat(clientOf("2001:db8:1:3::1")).isNotEqualTo("20010db800010002/64");
        assertThat(clientOf("203.0.113.7")).isEqualTo("203.0.113.7");
    }

    private static String clientOf(String address) {
        MockHttpServletRequest request = new MockHttpServletRequest();
        request.setRemoteAddr(address);
        return LoginRateLimitFilter.client(request);
    }
}
