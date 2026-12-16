package com.procureflow.security;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.Iterator;
import java.util.LinkedHashMap;

/**
 * Counts recent sign-in attempts in memory to slow down password guessing.
 *
 * <p>Two counters are kept: one per client address and email together, and one per client address.
 * There is deliberately no counter per email alone, so nobody can lock another person out by typing
 * their address. A counter starts with the first attempt and disappears after the window; refused
 * attempts do not extend it. An attempt is counted before the password is checked, so parallel
 * requests cannot get past the limit; a successful sign-in gives its attempt back.
 *
 * <p>Limits: one application instance only, forgotten on restart, and it does not stop an attacker
 * who uses very many addresses.
 */
public class LoginRateLimiter {

    private static final class Counter {
        private final Instant expires;
        private int attempts;

        private Counter(Instant expires) {
            this.expires = expires;
        }
    }

    private final int maxPerAccount;
    private final int maxPerClient;
    private final Duration window;
    private final int maxTracked;
    private final Clock clock;

    // Insertion order is also expiry order, because every counter lives equally long.
    private final LinkedHashMap<String, Counter> counters = new LinkedHashMap<>();

    public LoginRateLimiter(int maxPerAccount, int maxPerClient, Duration window, int maxTracked) {
        this(maxPerAccount, maxPerClient, window, maxTracked, Clock.systemUTC());
    }

    LoginRateLimiter(int maxPerAccount, int maxPerClient, Duration window, int maxTracked, Clock clock) {
        if (maxPerAccount < 1 || maxPerClient < 1 || maxTracked < 2 || window.isNegative() || window.isZero()) {
            throw new IllegalArgumentException("Login rate limits must be positive");
        }
        this.maxPerAccount = maxPerAccount;
        this.maxPerClient = maxPerClient;
        this.window = window;
        this.maxTracked = maxTracked;
        this.clock = clock;
    }

    /** Counts one attempt. Returns zero when it may proceed, otherwise how long to wait. */
    public synchronized Duration tryAcquire(String client, String email) {
        Instant now = clock.instant();
        removeExpired(now);

        Counter byClient = counters.get(clientKey(client));
        if (byClient != null && byClient.attempts >= maxPerClient) {
            return Duration.between(now, byClient.expires);
        }
        Counter byAccount = counters.get(accountKey(client, email));
        if (byAccount != null && byAccount.attempts >= maxPerAccount) {
            return Duration.between(now, byAccount.expires);
        }
        count(clientKey(client), now);
        count(accountKey(client, email), now);
        return Duration.ZERO;
    }

    /** A correct password: forget this account's attempts and give back the client's one. */
    public synchronized void recordSuccess(String client, String email) {
        counters.remove(accountKey(client, email));
        Counter byClient = counters.get(clientKey(client));
        if (byClient != null && --byClient.attempts <= 0) {
            counters.remove(clientKey(client));
        }
    }

    public synchronized void clear() {
        counters.clear();
    }

    synchronized int size() {
        return counters.size();
    }

    private void count(String key, Instant now) {
        Counter counter = counters.get(key);
        if (counter == null) {
            if (counters.size() >= maxTracked) {
                Iterator<String> oldest = counters.keySet().iterator();
                oldest.next();
                oldest.remove();
            }
            counter = new Counter(now.plus(window));
            counters.put(key, counter);
        }
        counter.attempts++;
    }

    private void removeExpired(Instant now) {
        Iterator<Counter> oldestFirst = counters.values().iterator();
        while (oldestFirst.hasNext() && !oldestFirst.next().expires.isAfter(now)) {
            oldestFirst.remove();
        }
    }

    private static String clientKey(String client) {
        return "client " + client;
    }

    private static String accountKey(String client, String email) {
        return "account " + client + " " + email;
    }
}
