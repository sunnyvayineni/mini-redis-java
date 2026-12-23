package miniredis;

/**
 * Doubly linked list ordered from most to least recently used.
 * Sentinel nodes at both ends remove the null checks. Every operation is O(1).
 */
final class LruList {
    private final Node head = new Node(null, null);
    private final Node tail = new Node(null, null);

    LruList() {
        head.next = tail;
        tail.prev = head;
    }

    void addFirst(Node node) {
        node.prev = head;
        node.next = head.next;
        head.next.prev = node;
        head.next = node;
    }

    void remove(Node node) {
        node.prev.next = node.next;
        node.next.prev = node.prev;
        node.prev = null;
        node.next = null;
    }

    void moveToFront(Node node) {
        remove(node);
        addFirst(node);
    }

    /** The least recently used node, or null when the list is empty. */
    Node last() {
        return tail.prev == head ? null : tail.prev;
    }
}
