package miniredis;

import static org.junit.jupiter.api.Assertions.*;

import java.util.ArrayList;
import java.util.List;
import java.util.Random;
import org.junit.jupiter.api.Test;

class ExpiryHeapTest {
    @Test
    void staysSortedAfterRemovingFromTheMiddle() {
        Random random = new Random(7);
        ExpiryHeap heap = new ExpiryHeap();
        List<Node> nodes = new ArrayList<>();
        for (int i = 0; i < 5_000; i++) {
            Node node = new Node("k" + i, "v");
            node.expireAt = random.nextInt(1_000);
            heap.add(node);
            nodes.add(node);
        }
        for (int i = 0; i < nodes.size(); i += 3) heap.remove(nodes.get(i));
        long previous = -1;
        while (heap.peek() != null) {
            Node node = heap.peek();
            assertTrue(node.expireAt >= previous);
            previous = node.expireAt;
            heap.remove(node);
            assertEquals(-1, node.heapIndex);
        }
        assertEquals(0, heap.size());
    }
}
