package miniredis;

/** One stored key. It belongs to the hash table, the LRU list and, if it has a TTL, the expiry heap. */
final class Node {
    static final long NO_EXPIRY = -1;

    final String key;
    String value;
    long expireAt = NO_EXPIRY; // epoch milliseconds
    Node prev;                 // LRU list links
    Node next;
    int heapIndex = -1;        // position in the expiry heap, -1 when absent

    Node(String key, String value) {
        this.key = key;
        this.value = value;
    }
}
