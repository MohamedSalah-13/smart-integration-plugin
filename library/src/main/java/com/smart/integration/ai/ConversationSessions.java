package com.smart.integration.ai;

import java.time.Duration;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.concurrent.locks.ReentrantLock;
import java.util.function.LongSupplier;

/** Per-client storage. Registry operations never hold the registry lock during network I/O. */
final class ConversationSessions {
    private final Map<String, Session> active = new HashMap<>();
    // Inserted on last release, so the oldest idle session is always first.
    private final LinkedHashMap<String, Session> idle = new LinkedHashMap<>();
    private final int capacity;
    private final long idleNanos;
    private final LongSupplier nanoTime;

    ConversationSessions() {
        this(1000, Duration.ofMinutes(30), System::nanoTime);
    }

    ConversationSessions(int capacity, Duration idleTimeout, LongSupplier nanoTime) {
        if (capacity < 1 || !idleTimeout.isPositive()) {
            throw new IllegalArgumentException("Session capacity and idle timeout must be positive");
        }
        this.capacity = capacity;
        this.idleNanos = idleTimeout.toNanos();
        this.nanoTime = nanoTime;
    }

    synchronized Session acquire(String id) throws AIServiceException {
        Objects.requireNonNull(id, "sessionId");
        long now = nanoTime.getAsLong();
        while (!idle.isEmpty() && now - idle.firstEntry().getValue().idleSince >= idleNanos) {
            idle.pollFirstEntry();
        }
        Session session = active.get(id);
        if (session == null) {
            session = idle.remove(id);
            if (session == null) {
                if (active.size() == capacity) {
                    throw new AIServiceException("All AI session slots are busy. Try again later.",
                            AIServiceException.NO_STATUS, true, null);
                }
                if (active.size() + idle.size() == capacity) {
                    idle.pollFirstEntry();
                }
                session = new Session();
            }
            active.put(id, session);
        }
        session.users++;
        return session;
    }

    synchronized void release(String id, Session session) {
        if (--session.users == 0) {
            active.remove(id);
            if (!session.history.isEmpty()) {
                session.idleSince = nanoTime.getAsLong();
                idle.put(id, session);
            }
        }
    }

    void clear(String id) {
        Objects.requireNonNull(id, "sessionId");
        Session session;
        synchronized (this) {
            idle.remove(id);
            session = active.get(id);
            if (session == null) return;
            session.users++; // Keep the same lock alive while waiting for an in-flight send.
        }
        try {
            session.lock.lock();
            try {
                session.history.clear();
            } finally {
                session.lock.unlock();
            }
        } finally {
            release(id, session);
        }
    }

    static final class Session {
        final List<ChatMessage> history = new ArrayList<>();
        /**
         * Held while a message waits for its reply. A lock, not a monitor: on Java 21 a virtual thread that waits
         * on the network while holding a monitor stays pinned to its carrier thread.
         */
        final ReentrantLock lock = new ReentrantLock();
        private int users;
        private long idleSince;
    }
}
