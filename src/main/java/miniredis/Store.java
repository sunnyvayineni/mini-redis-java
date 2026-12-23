package miniredis;

import java.io.Closeable;
import java.io.IOException;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.locks.ReentrantLock;
import java.util.function.LongSupplier;

/**
 * Thread-safe key-value store with LRU eviction, expiry and an optional write log.
 * One lock protects everything: even a read changes the LRU order, so a
 * read-write lock would not let reads run in parallel.
 */
final class Store implements Closeable {
    private final HashTable<String, Node> table = new HashTable<>();
    private final LruList lru = new LruList();
    private final ExpiryHeap expiries = new ExpiryHeap();
    private final ReentrantLock lock = new ReentrantLock();
    private final int maxKeys;
    private final LongSupplier clock;
    private final WriteLog log; // null when the store is memory-only

    /** Memory-only store. */
    Store(int maxKeys, LongSupplier clock) {
        if (maxKeys < 1) throw new IllegalArgumentException("maxKeys must be at least 1");
        this.maxKeys = maxKeys;
        this.clock = clock;
        this.log = null;
    }

    /** Store that recovers its data from the log file and keeps writing to it. */
    Store(int maxKeys, LongSupplier clock, Path logPath) throws IOException {
        if (maxKeys < 1) throw new IllegalArgumentException("maxKeys must be at least 1");
        this.maxKeys = maxKeys;
        this.clock = clock;
        this.log = new WriteLog(logPath);
        recover();
    }

    String get(String key) {
        lock.lock();
        try {
            Node node = findLive(key);
            if (node == null) return null;
            lru.moveToFront(node);
            return node.value;
        } finally {
            lock.unlock();
        }
    }

    /** Stores a value. ttlMillis <= 0 means the key never expires. */
    void set(String key, String value, long ttlMillis) {
        lock.lock();
        try {
            long expireAt = ttlMillis > 0 ? expiryTime(ttlMillis) : Node.NO_EXPIRY;
            logSet(put(key, value, expireAt));
            evictIfFull();
        } finally {
            lock.unlock();
        }
    }

    boolean delete(String key) {
        lock.lock();
        try {
            Node node = findLive(key);
            if (node == null) return false;
            unlink(node);
            logDelete(key);
            return true;
        } finally {
            lock.unlock();
        }
    }

    /** Adds delta to a number in one atomic step. A missing key counts as 0. */
    long increment(String key, long delta) {
        lock.lock();
        try {
            Node node = findLive(key);
            long result = Math.addExact(node == null ? 0 : Long.parseLong(node.value), delta);
            long expireAt = node == null ? Node.NO_EXPIRY : node.expireAt;
            logSet(put(key, Long.toString(result), expireAt));
            evictIfFull();
            return result;
        } finally {
            lock.unlock();
        }
    }

    /** Sets a time limit on an existing key. A limit of zero or less deletes it. */
    boolean expire(String key, long ttlMillis) {
        lock.lock();
        try {
            if (ttlMillis <= 0) return delete(key);
            Node node = findLive(key);
            if (node == null) return false;
            setExpiry(node, expiryTime(ttlMillis));
            logSet(node);
            return true;
        } finally {
            lock.unlock();
        }
    }

    /** Milliseconds left, -1 if the key never expires, -2 if it does not exist. */
    long ttl(String key) {
        lock.lock();
        try {
            Node node = findLive(key);
            if (node == null) return -2;
            return node.expireAt == Node.NO_EXPIRY ? -1 : node.expireAt - clock.getAsLong();
        } finally {
            lock.unlock();
        }
    }

    int size() {
        lock.lock();
        try {
            removeExpired();
            return table.size();
        } finally {
            lock.unlock();
        }
    }

    /** Deletes every key past its time limit. Called in the background, so unread keys go too. */
    int removeExpired() {
        lock.lock();
        try {
            int removed = 0;
            for (Node n = expiries.peek(); n != null && isExpired(n); n = expiries.peek()) {
                unlink(n);
                removed++;
            }
            return removed;
        } finally {
            lock.unlock();
        }
    }

    /** Runs outside the lock, so a slow disk does not block clients. */
    void sync() {
        if (log != null) log.sync();
    }

    @Override
    public void close() throws IOException {
        lock.lock();
        try {
            if (log != null) log.close();
        } finally {
            lock.unlock();
        }
    }

    // The methods below run with the lock held, or in the constructor.

    private Node findLive(String key) {
        Node node = table.get(key);
        if (node != null && isExpired(node)) {
            unlink(node);
            return null;
        }
        return node;
    }

    private boolean isExpired(Node node) {
        return node.expireAt != Node.NO_EXPIRY && node.expireAt <= clock.getAsLong();
    }

    private long expiryTime(long ttlMillis) {
        return Math.addExact(clock.getAsLong(), ttlMillis);
    }

    private Node put(String key, String value, long expireAt) {
        Node node = table.get(key);
        if (node == null) {
            node = new Node(key, value);
            table.put(key, node);
            lru.addFirst(node);
        } else {
            node.value = value;
            lru.moveToFront(node);
        }
        setExpiry(node, expireAt);
        return node;
    }

    private void setExpiry(Node node, long expireAt) {
        expiries.remove(node); // must leave the heap before its sort key changes
        node.expireAt = expireAt;
        if (expireAt != Node.NO_EXPIRY) expiries.add(node);
    }

    private void unlink(Node node) {
        table.remove(node.key);
        lru.remove(node);
        expiries.remove(node);
    }

    private void evictIfFull() {
        if (table.size() <= maxKeys) return;
        removeExpired(); // dead keys go before live ones
        while (table.size() > maxKeys) {
            Node victim = lru.last();
            unlink(victim);
            logDelete(victim.key);
        }
    }

    private void logSet(Node node) {
        if (log != null) log.appendSet(node);
    }

    private void logDelete(String key) {
        if (log != null) log.appendDelete(key);
    }

    private void recover() throws IOException {
        log.replay(new WriteLog.Visitor() {
            @Override
            public void onSet(String key, String value, long expireAt) {
                put(key, value, expireAt);
            }

            @Override
            public void onDelete(String key) {
                Node node = table.get(key);
                if (node != null) unlink(node);
            }
        });
        evictIfFull();
        removeExpired();
        List<Node> oldestFirst = new ArrayList<>(table.size());
        for (Node n = lru.last(); n != null && n.key != null; n = n.prev) oldestFirst.add(n);
        log.compact(oldestFirst);
    }
}
