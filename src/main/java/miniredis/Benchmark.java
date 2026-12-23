package miniredis;

import java.io.BufferedInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.net.InetAddress;
import java.net.Socket;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;

/** Load test: each client sends a request, waits for the reply, then repeats. 80% GET, 20% SET. */
public final class Benchmark {
    /** Usage: Benchmark [port] [clients] [requestsPerClient] */
    public static void main(String[] args) throws Exception {
        int port = args.length > 0 ? Integer.parseInt(args[0]) : 6380;
        int clients = args.length > 1 ? Integer.parseInt(args[1]) : 50;
        int requests = args.length > 2 ? Integer.parseInt(args[2]) : 20_000;
        runClients(port, clients, Math.min(requests, 5_000)); // warm up the JIT compiler

        long start = System.nanoTime();
        long[] latencies = runClients(port, clients, requests);
        double seconds = (System.nanoTime() - start) / 1e9;
        Arrays.sort(latencies);
        System.out.printf("%d clients, %d requests in %.2f s%n", clients, latencies.length, seconds);
        System.out.printf("Throughput: %.0f requests/second%n", latencies.length / seconds);
        System.out.printf("Latency: p50 %.3f ms, p99 %.3f ms%n",
                latencies[latencies.length / 2] / 1e6, latencies[(int) (latencies.length * 0.99)] / 1e6);
    }

    private static long[] runClients(int port, int clients, int requests) throws Exception {
        ExecutorService pool = Executors.newFixedThreadPool(clients);
        try {
            List<Future<long[]>> results = new ArrayList<>();
            for (int c = 0; c < clients; c++) {
                int id = c;
                results.add(pool.submit(() -> runClient(port, id, requests)));
            }
            long[] all = new long[clients * requests];
            for (int c = 0; c < clients; c++) {
                System.arraycopy(results.get(c).get(), 0, all, c * requests, requests);
            }
            return all;
        } finally {
            pool.shutdownNow();
        }
    }

    private static long[] runClient(int port, int id, int requests) throws IOException {
        long[] latencies = new long[requests];
        try (Socket socket = new Socket(InetAddress.getLoopbackAddress(), port)) {
            socket.setTcpNoDelay(true);
            InputStream in = new BufferedInputStream(socket.getInputStream());
            for (int i = 0; i < requests; i++) {
                String key = "key:" + (id * 31 + i) % 10_000;
                String command = i % 5 == 0 ? "SET " + key + " value-" + i + "\r\n" : "GET " + key + "\r\n";
                long start = System.nanoTime();
                socket.getOutputStream().write(command.getBytes(StandardCharsets.UTF_8));
                readReply(in);
                latencies[i] = System.nanoTime() - start;
            }
        }
        return latencies;
    }

    private static void readReply(InputStream in) throws IOException {
        String line = readLine(in);
        if (line.startsWith("-")) throw new IOException("Server error: " + line);
        if (line.startsWith("$") && !line.equals("$-1")) readLine(in);
    }

    private static String readLine(InputStream in) throws IOException {
        StringBuilder line = new StringBuilder();
        for (int b = in.read(); b != '\n'; b = in.read()) {
            if (b == -1) throw new IOException("Server closed the connection");
            if (b != '\r') line.append((char) b);
        }
        return line.toString();
    }
}
