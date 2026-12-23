package miniredis;

import java.util.ArrayList;
import java.util.List;
import java.util.Objects;

/**
 * Hash map using separate chaining. get, put and remove are O(1) on average
 * and O(n) in the worst case, when every key lands in one bucket.
 * Not thread-safe: Store guards it with a lock.
 */
final class HashTable<K, V> {
    private static final int INITIAL_CAPACITY = 16; // must be a power of two
    private static final int MAX_CAPACITY = 1 << 30;
    private static final double LOAD_FACTOR = 0.75;

    private static final class Entry<K, V> {
        final K key;
        final int hash;
        V value;
        Entry<K, V> next;

        Entry(K key, int hash, V value, Entry<K, V> next) {
            this.key = key;
            this.hash = hash;
            this.value = value;
            this.next = next;
        }
    }

    private Entry<K, V>[] buckets = newBuckets(INITIAL_CAPACITY);
    private int size;

    V get(K key) {
        int hash = hash(key);
        for (Entry<K, V> e = buckets[index(hash, buckets.length)]; e != null; e = e.next) {
            if (e.hash == hash && e.key.equals(key)) return e.value;
        }
        return null;
    }

    /** Returns the previous value, or null if the key is new. */
    V put(K key, V value) {
        int hash = hash(key);
        int i = index(hash, buckets.length);
        for (Entry<K, V> e = buckets[i]; e != null; e = e.next) {
            if (e.hash == hash && e.key.equals(key)) {
                V old = e.value;
                e.value = value;
                return old;
            }
        }
        buckets[i] = new Entry<>(key, hash, value, buckets[i]);
        if (++size > buckets.length * LOAD_FACTOR && buckets.length < MAX_CAPACITY) resize();
        return null;
    }

    /** Returns the removed value, or null if the key was absent. */
    V remove(K key) {
        int hash = hash(key);
        int i = index(hash, buckets.length);
        Entry<K, V> previous = null;
        for (Entry<K, V> e = buckets[i]; e != null; previous = e, e = e.next) {
            if (e.hash == hash && e.key.equals(key)) {
                if (previous == null) buckets[i] = e.next;
                else previous.next = e.next;
                size--;
                return e.value;
            }
        }
        return null;
    }

    int size() {
        return size;
    }

    List<V> values() {
        List<V> result = new ArrayList<>(size);
        for (Entry<K, V> head : buckets) {
            for (Entry<K, V> e = head; e != null; e = e.next) result.add(e.value);
        }
        return result;
    }

    private void resize() {
        Entry<K, V>[] bigger = newBuckets(buckets.length * 2);
        for (Entry<K, V> head : buckets) {
            for (Entry<K, V> e = head; e != null; ) {
                Entry<K, V> next = e.next;
                int i = index(e.hash, bigger.length);
                e.next = bigger[i];
                bigger[i] = e;
                e = next;
            }
        }
        buckets = bigger;
    }

    /** Mixes the high bits into the low bits, because index() uses only the low bits. */
    private static int hash(Object key) {
        int h = Objects.requireNonNull(key, "key").hashCode();
        return h ^ (h >>> 16);
    }

    /** Same as hash % length when length is a power of two, and never negative. */
    private static int index(int hash, int length) {
        return hash & (length - 1);
    }

    @SuppressWarnings("unchecked")
    private static <K, V> Entry<K, V>[] newBuckets(int capacity) {
        return (Entry<K, V>[]) new Entry[capacity];
    }
}
