package net.tfassbender.todo.auth;

import jakarta.enterprise.context.ApplicationScoped;

import java.time.Duration;
import java.time.Instant;
import java.util.ArrayDeque;
import java.util.Deque;
import java.util.HashMap;
import java.util.Iterator;
import java.util.Map;

/**
 * In-memory sliding-window rate limiter for login, registration, password reset and user lookup.
 * Counts are lost on restart, which is fine for slowing down guessing.
 */
@ApplicationScoped
public class RateLimiter {

  private final Map<String, Deque<Instant>> attempts = new HashMap<>();

  /**
   * Records an attempt for the key.
   *
   * @return false if the key already had maxAttempts within the window (the attempt is then not recorded)
   */
  public synchronized boolean tryAcquire(String key, int maxAttempts, Duration window) {
    Instant now = Instant.now();
    Instant windowStart = now.minus(window);

    Deque<Instant> times = attempts.computeIfAbsent(key, k -> new ArrayDeque<>());
    while (!times.isEmpty() && times.peekFirst().isBefore(windowStart)) {
      times.pollFirst();
    }
    if (times.size() >= maxAttempts) {
      return false;
    }
    times.addLast(now);

    if (attempts.size() > 10_000) {
      removeExpired(windowStart);
    }
    return true;
  }

  /**
   * For limits that only count failures (login): check with this before the attempt, and call
   * {@link #recordFailure(String)} when it failed.
   */
  public synchronized boolean isBlocked(String key, int maxFailures, Duration window) {
    Deque<Instant> times = attempts.get(key);
    if (times == null) {
      return false;
    }
    Instant windowStart = Instant.now().minus(window);
    while (!times.isEmpty() && times.peekFirst().isBefore(windowStart)) {
      times.pollFirst();
    }
    return times.size() >= maxFailures;
  }

  public synchronized void recordFailure(String key) {
    attempts.computeIfAbsent(key, k -> new ArrayDeque<>()).addLast(Instant.now());
    if (attempts.size() > 10_000) {
      removeExpired(Instant.now().minus(Duration.ofHours(1)));
    }
  }

  public synchronized void reset() {
    attempts.clear();
  }

  private void removeExpired(Instant windowStart) {
    Iterator<Deque<Instant>> it = attempts.values().iterator();
    while (it.hasNext()) {
      Deque<Instant> times = it.next();
      if (times.isEmpty() || times.peekLast().isBefore(windowStart)) {
        it.remove();
      }
    }
  }
}
