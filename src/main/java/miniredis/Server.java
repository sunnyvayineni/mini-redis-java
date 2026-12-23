package miniredis;

import java.io.BufferedInputStream;
import java.io.BufferedOutputStream;
import java.io.Closeable;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.InetAddress;
import java.net.ServerSocket;
import java.net.Socket;
import java.nio.file.Path;
import java.util.List;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.Executors;
import java.util.concurrent.RejectedExecutionException;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.SynchronousQueue;
import java.util.concurrent.ThreadPoolExecutor;
import java.util.concurrent.TimeUnit;

/** TCP server with one pooled thread per connected client. It listens on localhost only. */
public final class Server implements Closeable {
    private static final int MAX_CLIENTS = 200;

    private final ServerSocket serverSocket;
    private final Store store;
    private final CommandHandler handler;
    private final Set<Socket> clients = ConcurrentHashMap.newKeySet();
    // No waiting queue: when all threads are busy, the client is told at once.
    private final ThreadPoolExecutor workers = new ThreadPoolExecutor(
            0, MAX_CLIENTS, 30, TimeUnit.SECONDS, new SynchronousQueue<>());
    private final ScheduledExecutorService background = Executors.newScheduledThreadPool(2);

    Server(int port, Store store) throws IOException {
        this.store = store;
        this.handler = new CommandHandler(store);
        this.serverSocket = new ServerSocket(port, 128, InetAddress.getLoopbackAddress());
    }

    int port() {
        return serverSocket.getLocalPort();
    }

    /** Accepts clients until close() is called. */
    void run() throws IOException {
        repeat(store::removeExpired, 100);
        repeat(store::sync, 1000);
        while (!serverSocket.isClosed()) {
            Socket socket;
            try {
                socket = serverSocket.accept();
            } catch (IOException e) {
                if (serverSocket.isClosed()) return;
                throw e;
            }
            clients.add(socket);
            try {
                workers.execute(() -> serve(socket));
            } catch (RejectedExecutionException full) {
                reject(socket);
            }
        }
    }

    private void serve(Socket socket) {
        try (socket) {
            socket.setTcpNoDelay(true);
            InputStream in = new BufferedInputStream(socket.getInputStream());
            OutputStream out = new BufferedOutputStream(socket.getOutputStream());
            try {
                for (List<String> args = Protocol.readCommand(in); args != null; args = Protocol.readCommand(in)) {
                    if (args.isEmpty()) continue;
                    handler.handle(args, out);
                    if (in.available() == 0) out.flush(); // batch replies to pipelined commands
                }
            } catch (Protocol.ProtocolException e) {
                Protocol.writeError(out, "protocol error: " + e.getMessage());
                out.flush();
            }
        } catch (IOException disconnected) {
            // The client went away. Other clients are not affected.
        } finally {
            clients.remove(socket);
        }
    }

    private void reject(Socket socket) {
        clients.remove(socket);
        try (socket) {
            Protocol.writeError(socket.getOutputStream(), "too many clients");
        } catch (IOException ignored) {
            // The client already left.
        }
    }

    private void repeat(Runnable task, long periodMillis) {
        background.scheduleWithFixedDelay(() -> {
            try {
                task.run();
            } catch (RuntimeException e) {
                System.err.println("Background task failed: " + e); // an escaped exception would stop the schedule
            }
        }, periodMillis, periodMillis, TimeUnit.MILLISECONDS);
    }

    @Override
    public void close() throws IOException {
        serverSocket.close();
        for (Socket socket : clients) socket.close();
        workers.shutdown();
        background.shutdown();
        try {
            workers.awaitTermination(5, TimeUnit.SECONDS);
            background.awaitTermination(5, TimeUnit.SECONDS);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
        store.close();
    }

    /** Usage: Server [port] [maxKeys] [logFile] */
    public static void main(String[] args) throws IOException {
        int port = args.length > 0 ? Integer.parseInt(args[0]) : 6380;
        int maxKeys = args.length > 1 ? Integer.parseInt(args[1]) : 100_000;
        Path logFile = Path.of(args.length > 2 ? args[2] : "data.log");
        Server server = new Server(port, new Store(maxKeys, System::currentTimeMillis, logFile));
        Runtime.getRuntime().addShutdownHook(new Thread(() -> {
            try {
                server.close();
            } catch (IOException e) {
                System.err.println("Shutdown failed: " + e);
            }
        }));
        System.out.printf("Listening on localhost:%d (max %d keys, log %s)%n", server.port(), maxKeys, logFile);
        server.run();
    }
}
