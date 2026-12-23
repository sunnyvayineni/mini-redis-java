package miniredis;

import static org.junit.jupiter.api.Assertions.*;

import java.io.IOException;
import java.io.InputStream;
import java.net.InetAddress;
import java.net.Socket;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

class ServerTest {
    private Server server;
    private Store store;

    @BeforeEach
    void start() throws IOException {
        store = new Store(1_000, System::currentTimeMillis);
        server = new Server(0, store); // port 0 picks any free port
        Thread thread = new Thread(() -> {
            try {
                server.run();
            } catch (IOException e) {
                e.printStackTrace();
            }
        });
        thread.setDaemon(true);
        thread.start();
    }

    @AfterEach
    void stop() throws IOException {
        server.close();
    }

    private String send(String request, int replyBytes) throws IOException {
        try (Socket socket = new Socket(InetAddress.getLoopbackAddress(), server.port())) {
            socket.setSoTimeout(5_000);
            socket.getOutputStream().write(request.getBytes(StandardCharsets.UTF_8));
            InputStream in = socket.getInputStream();
            return new String(in.readNBytes(replyBytes), StandardCharsets.UTF_8);
        }
    }

    private void check(String request, String reply) throws IOException {
        assertEquals(reply, send(request, reply.getBytes(StandardCharsets.UTF_8).length));
    }

    @Test
    void answersPlainTextCommands() throws IOException {
        check("PING\r\n", "+PONG\r\n");
        check("SET name sunny\r\nGET name\r\n", "+OK\r\n$5\r\nsunny\r\n");
        check("GET missing\r\n", "$-1\r\n");
        check("INCRBY n 5\r\nDEL n name nothing\r\n", ":5\r\n:2\r\n");
        check("SET t v EX 100\r\nTTL t\r\n", "+OK\r\n:100\r\n");
    }

    @Test
    void acceptsRespWithSpacesAndNewLinesInValues() throws IOException {
        check("*3\r\n$3\r\nSET\r\n$1\r\nk\r\n$8\r\na b\r\nc d\r\n*2\r\n$3\r\nGET\r\n$1\r\nk\r\n",
                "+OK\r\n$8\r\na b\r\nc d\r\n");
    }

    @Test
    void reportsErrorsAndKeepsTheConnectionOpen() throws IOException {
        check("NOPE\r\nPING\r\n", "-ERR unknown command 'NOPE'\r\n+PONG\r\n");
        check("GET\r\nPING\r\n", "-ERR wrong number of arguments\r\n+PONG\r\n");
        check("SET w hello\r\nINCR w\r\nPING\r\n",
                "+OK\r\n-ERR value is not an integer or out of range\r\n+PONG\r\n");
        check("*1\r\n$99999999\r\n", "-ERR protocol error: invalid length\r\n");
    }

    @Test
    void servesFiftyClientsAtOnce() throws Exception {
        ExecutorService pool = Executors.newFixedThreadPool(50);
        List<Future<?>> tasks = new ArrayList<>();
        String request = "INCR hits\r\n".repeat(200);
        for (int c = 0; c < 50; c++) {
            tasks.add(pool.submit(() -> {
                try (Socket socket = new Socket(InetAddress.getLoopbackAddress(), server.port())) {
                    socket.setSoTimeout(10_000);
                    socket.getOutputStream().write(request.getBytes(StandardCharsets.UTF_8));
                    InputStream in = socket.getInputStream();
                    for (int lines = 0; lines < 200; ) if (in.read() == '\n') lines++;
                }
                return null;
            }));
        }
        for (Future<?> task : tasks) task.get();
        pool.shutdown();
        assertEquals("10000", store.get("hits"));
    }
}
