package miniredis;

import java.util.Arrays;

/**
 * Binary min-heap ordered by expiry time. Each node remembers its own index,
 * so removing any node is O(log n) with no search.
 */
final class ExpiryHeap {
    private Node[] heap = new Node[16];
    private int size;

    /** The node that expires first, or null when the heap is empty. */
    Node peek() {
        return size == 0 ? null : heap[0];
    }

    void add(Node node) {
        if (size == heap.length) heap = Arrays.copyOf(heap, size * 2);
        place(node, size++);
        siftUp(node.heapIndex);
    }

    /** Does nothing if the node is not in the heap. */
    void remove(Node node) {
        int i = node.heapIndex;
        if (i < 0) return;
        Node last = heap[--size];
        heap[size] = null;
        node.heapIndex = -1;
        if (last == node) return;
        place(last, i);
        siftUp(i);
        siftDown(last.heapIndex);
    }

    int size() {
        return size;
    }

    private void siftUp(int i) {
        while (i > 0) {
            int parent = (i - 1) / 2;
            if (heap[parent].expireAt <= heap[i].expireAt) return;
            swap(i, parent);
            i = parent;
        }
    }

    private void siftDown(int i) {
        while (true) {
            int child = 2 * i + 1;
            if (child >= size) return;
            if (child + 1 < size && heap[child + 1].expireAt < heap[child].expireAt) child++;
            if (heap[i].expireAt <= heap[child].expireAt) return;
            swap(i, child);
            i = child;
        }
    }

    private void swap(int a, int b) {
        Node node = heap[a];
        place(heap[b], a);
        place(node, b);
    }

    private void place(Node node, int i) {
        heap[i] = node;
        node.heapIndex = i;
    }
}
