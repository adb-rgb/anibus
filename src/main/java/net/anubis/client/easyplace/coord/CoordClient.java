package net.anubis.client.easyplace.coord;

import java.io.BufferedReader;
import java.io.IOException;
import java.io.InputStreamReader;
import java.io.OutputStreamWriter;
import java.io.PrintWriter;
import java.net.InetSocketAddress;
import java.net.Socket;
import java.nio.charset.StandardCharsets;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.TimeUnit;
import net.fabricmc.api.EnvType;
import net.fabricmc.api.Environment;

@Environment(EnvType.CLIENT)
public final class CoordClient {
    private static final int CONNECT_TIMEOUT_MS = 3000;
    private static final int READ_TIMEOUT_MS = 10000;
    private static final long HEARTBEAT_SECONDS = 5L;

    private final String host;
    private final int port;
    private final String session;
    private final String player;
    private final int tileSize;
    private final ScheduledExecutorService io = Executors.newSingleThreadScheduledExecutor(runnable -> {
        Thread thread = new Thread(runnable, "anubis-coordinator");
        thread.setDaemon(true);
        return thread;
    });
    private Socket socket;
    private BufferedReader in;
    private PrintWriter out;
    private volatile int epoch;
    private volatile String lastError;

    public CoordClient(String host, int port, String session, String player, int tileSize) {
        this.host = host;
        this.port = port;
        this.session = session;
        this.player = player;
        this.tileSize = tileSize;
        this.io.scheduleWithFixedDelay(this::heartbeat, HEARTBEAT_SECONDS, HEARTBEAT_SECONDS, TimeUnit.SECONDS);
    }

    public CompletableFuture<String> send(String line) {
        CompletableFuture<String> reply = new CompletableFuture<>();
        this.io.execute(() -> reply.complete(this.exchange(line)));
        return reply;
    }

    public int epoch() {
        return this.epoch;
    }

    public String lastError() {
        return this.lastError;
    }

    public void close() {
        this.io.execute(this::disconnect);
        this.io.shutdown();
    }

    private void heartbeat() {
        if (this.socket != null) {
            this.exchange("PING");
        }
    }

    private String exchange(String line) {
        try {
            this.connect();
            this.out.println(line);
            String reply = this.in.readLine();
            if (reply == null) {
                throw new IOException("coordinator closed the connection");
            }

            this.lastError = null;
            return reply;
        } catch (IOException e) {
            this.lastError = e.getMessage();
            this.disconnect();
            return "ERR " + e.getMessage();
        }
    }

    private void connect() throws IOException {
        if (this.socket == null) {
            Socket fresh = new Socket();
            try {
                fresh.connect(new InetSocketAddress(this.host, this.port), CONNECT_TIMEOUT_MS);
                fresh.setSoTimeout(READ_TIMEOUT_MS);
                fresh.setTcpNoDelay(true);
                BufferedReader reader = new BufferedReader(new InputStreamReader(fresh.getInputStream(), StandardCharsets.UTF_8));
                PrintWriter writer = new PrintWriter(new OutputStreamWriter(fresh.getOutputStream(), StandardCharsets.UTF_8), true);
                writer.println("HELLO " + this.session + " " + this.player + " " + this.tileSize);
                String hello = reader.readLine();
                if (hello == null || !hello.startsWith("OK")) {
                    throw new IOException(hello == null ? "no answer from coordinator" : hello);
                }

                this.socket = fresh;
                this.in = reader;
                this.out = writer;
                this.epoch++;
            } catch (IOException e) {
                fresh.close();
                throw e;
            }
        }
    }

    private void disconnect() {
        if (this.socket != null) {
            try {
                this.socket.close();
            } catch (IOException ignored) {
            }
        }

        this.socket = null;
        this.in = null;
        this.out = null;
    }
}
