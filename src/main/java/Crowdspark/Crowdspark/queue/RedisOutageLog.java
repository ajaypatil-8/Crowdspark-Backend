package Crowdspark.Crowdspark.queue;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicLong;

/**
 * One shared place to report Redis failures, so an outage produces a few log
 * lines per minute instead of thousands of stack traces.
 */
public final class RedisOutageLog {

    private static final Logger log = LoggerFactory.getLogger(RedisOutageLog.class);

    private static final long LOG_EVERY_MS = 60_000L;
    private static final long MIN_BACKOFF_MS = 1_000L;
    private static final long MAX_BACKOFF_MS = 30_000L;

    private static final AtomicBoolean down = new AtomicBoolean(false);
    private static final AtomicLong lastLogged = new AtomicLong(0L);
    private static final AtomicLong suppressed = new AtomicLong(0L);

    private RedisOutageLog() {
    }

    public static void failure(String where, Throwable error) {
        long now = System.currentTimeMillis();
        boolean firstFailure = down.compareAndSet(false, true);
        long previous = lastLogged.get();

        if ((firstFailure || now - previous >= LOG_EVERY_MS) && lastLogged.compareAndSet(previous, now)) {
            log.warn("Redis problem in {} ({}: {}). {} similar errors suppressed since the last message.",
                    where, error.getClass().getSimpleName(), error.getMessage(), suppressed.getAndSet(0L));
            log.debug("Redis failure detail", error);
        } else {
            suppressed.incrementAndGet();
        }
    }

    public static void recovered() {
        if (down.compareAndSet(true, false)) {
            lastLogged.set(0L);
            log.info("Redis is reachable again ({} errors were suppressed).", suppressed.getAndSet(0L));
        }
    }

    /** 0 -> 1s -> 2s -> 4s ... capped at 30s. */
    public static long nextBackoff(long currentMs) {
        return currentMs <= 0 ? MIN_BACKOFF_MS : Math.min(currentMs * 2, MAX_BACKOFF_MS);
    }

    /** Returns false if the thread was interrupted (application shutting down). */
    public static boolean sleep(long millis) {
        try {
            Thread.sleep(millis);
            return true;
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            return false;
        }
    }
}
