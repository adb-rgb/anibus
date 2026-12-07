package net.anubis.coordinator;

import java.io.BufferedReader;
import java.io.IOException;
import java.io.InputStreamReader;
import java.io.OutputStreamWriter;
import java.io.PrintWriter;
import java.net.InetAddress;
import java.net.ServerSocket;
import java.net.Socket;
import java.net.SocketTimeoutException;
import java.nio.charset.StandardCharsets;
import java.time.LocalTime;
import java.time.format.DateTimeFormatter;
import java.util.Arrays;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;

public final class CoordinatorServer {
    static final int DEFAULT_PORT = 25599;
    static final int IDLE_TIMEOUT_MS = 30000;
    private static final DateTimeFormatter CLOCK = DateTimeFormatter.ofPattern("HH:mm:ss");

    private final Map<String, Session> sessions = new ConcurrentHashMap<>();

    public static void main(String[] args) throws IOException {
        int port = args.length > 0 ? Integer.parseInt(args[0]) : DEFAULT_PORT;
        String bind = args.length > 1 ? args[1] : "0.0.0.0";
        new CoordinatorServer().serve(port, bind);
    }

    void serve(int port, String bind) throws IOException {
        try (ServerSocket server = new ServerSocket(port, 50, InetAddress.getByName(bind))) {
            log("Anubis coordinator listening on " + bind + ":" + port);
            while (true) {
                Socket socket = server.accept();
                Thread thread = new Thread(() -> this.handle(socket), "coordinator-client");
                thread.setDaemon(true);
                thread.start();
            }
        }
    }

    static void log(String message) {
        System.out.println("[" + LocalTime.now().format(CLOCK) + "] " + message);
    }

    private void handle(Socket socket) {
        Member member = null;
        try (socket;
             BufferedReader in = new BufferedReader(new InputStreamReader(socket.getInputStream(), StandardCharsets.UTF_8));
             PrintWriter out = new PrintWriter(new OutputStreamWriter(socket.getOutputStream(), StandardCharsets.UTF_8), true)) {
            socket.setSoTimeout(IDLE_TIMEOUT_MS);
            socket.setTcpNoDelay(true);
            String line;
            while ((line = in.readLine()) != null) {
                String[] parts = line.trim().split("\\s+");
                if (parts.length == 0 || parts[0].isEmpty()) {
                    continue;
                }

                String command = parts[0].toUpperCase();
                String[] args = Arrays.copyOfRange(parts, 1, parts.length);
                if (command.equals("HELLO")) {
                    if (member != null) {
                        member.leave();
                    }

                    if (args.length < 3) {
                        out.println("ERR usage: HELLO <session> <player> <tileSize>");
                        continue;
                    }

                    Session session = this.sessions.computeIfAbsent(args[0], Session::new);
                    String joined = session.join(args[1], Integer.parseInt(args[2]));
                    if (joined.startsWith("OK")) {
                        member = new Member(session, args[1]);
                    }

                    out.println(joined);
                } else if (command.equals("PING")) {
                    out.println("PONG");
                } else if (member == null) {
                    out.println("ERR say HELLO first");
                } else {
                    out.println(member.session.handle(member.player, command, args));
                }
            }
        } catch (SocketTimeoutException e) {
            log("Connection timed out" + (member != null ? " for " + member.player : ""));
        } catch (IOException | RuntimeException e) {
            log("Connection closed" + (member != null ? " for " + member.player : "") + ": " + e.getMessage());
        } finally {
            if (member != null) {
                member.leave();
            }
        }
    }

    private record Member(Session session, String player) {
        void leave() {
            this.session.leave(this.player);
        }
    }

    static final class Session {
        private final String name;
        private int tileSize;
        private final Map<String, Integer> connections = new HashMap<>();
        private final Map<String, String> claims = new HashMap<>();
        private final Set<String> done = new HashSet<>();
        private final Map<String, String> itemLocks = new HashMap<>();
        private final Map<String, Map<String, Integer>> bought = new HashMap<>();
        private final Map<String, String> chests = new LinkedHashMap<>();
        private String setupOwner;
        private boolean setupDone;

        Session(String name) {
            this.name = name;
        }

        synchronized String join(String player, int size) {
            if (this.connections.isEmpty() && this.claims.isEmpty()) {
                this.tileSize = size;
            } else if (this.tileSize != size) {
                return "ERR tile size " + size + " does not match session tile size " + this.tileSize;
            }

            this.connections.merge(player, 1, Integer::sum);
            log(this.name + ": " + player + " joined (" + this.connections.size() + " online)");
            return "OK " + this.tileSize;
        }

        synchronized void leave(String player) {
            Integer left = this.connections.computeIfPresent(player, (key, count) -> count > 1 ? count - 1 : null);
            if (left == null) {
                this.claims.values().removeIf(player::equals);
                this.itemLocks.values().removeIf(player::equals);
                if (player.equals(this.setupOwner)) {
                    this.setupOwner = null;
                }

                log(this.name + ": " + player + " left, claims released (" + this.connections.size() + " online)");
            }
        }

        synchronized String handle(String player, String command, String[] args) {
            return switch (command) {
                case "CLAIM" -> this.claim(player, args);
                case "DONE" -> this.done(player, args);
                case "RELEASE" -> this.release(player, args);
                case "LOCK" -> this.lock(player, args);
                case "UNLOCK" -> this.unlock(player, args);
                case "BOUGHT" -> this.bought(player, args);
                case "STATUS" -> this.status();
                case "SETUP" -> this.setup(player);
                case "SETUP_DONE" -> this.setupDone(player);
                case "CHEST" -> this.chest(player, args);
                case "UNCHEST" -> this.unchest(player, args);
                case "STOCK" -> this.stock(args);
                case "STORAGE" -> this.storage();
                default -> "ERR unknown command " + command;
            };
        }

        private String claim(String player, String[] tiles) {
            this.claims.values().removeIf(player::equals);
            boolean othersBusy = false;
            for (String tile : tiles) {
                String owner = this.claims.get(tile);
                if (owner != null) {
                    othersBusy = true;
                } else if (!this.done.contains(tile)) {
                    this.claims.put(tile, player);
                    log(this.name + ": " + player + " took tile " + tile);
                    return "GRANT " + tile;
                }
            }

            if (othersBusy || this.claims.values().stream().anyMatch(owner -> !owner.equals(player))) {
                return "WAIT";
            }

            return "NONE";
        }

        private String done(String player, String[] args) {
            if (args.length < 1) {
                return "ERR usage: DONE <tile>";
            }

            this.claims.remove(args[0], player);
            this.done.add(args[0]);
            log(this.name + ": " + player + " finished tile " + args[0] + " (" + this.done.size() + " done)");
            return "OK";
        }

        private String release(String player, String[] args) {
            if (args.length >= 1) {
                this.claims.remove(args[0], player);
            }

            return "OK";
        }

        private String lock(String player, String[] args) {
            if (args.length < 1) {
                return "ERR usage: LOCK <item>";
            }

            String owner = this.itemLocks.putIfAbsent(args[0], player);
            return owner == null || owner.equals(player) ? "OK" : "BUSY " + owner;
        }

        private String unlock(String player, String[] args) {
            if (args.length >= 1) {
                this.itemLocks.remove(args[0], player);
            } else {
                this.itemLocks.values().removeIf(player::equals);
            }

            return "OK";
        }

        private String bought(String player, String[] args) {
            if (args.length < 2) {
                return "ERR usage: BOUGHT <item> <count>";
            }

            int count = Integer.parseInt(args[1]);
            this.bought.computeIfAbsent(player, key -> new HashMap<>()).merge(args[0], count, Integer::sum);
            log(this.name + ": " + player + " bought " + count + "x " + args[0]);
            return "OK";
        }

        private String setup(String player) {
            if (this.setupDone && !this.chests.isEmpty()) {
                return "DONE";
            }

            this.setupDone = false;
            if (this.setupOwner == null || this.setupOwner.equals(player)) {
                this.setupOwner = player;
                log(this.name + ": " + player + " is setting up the shared storage");
                return "GRANT";
            }

            return "BUSY " + this.setupOwner;
        }

        private String setupDone(String player) {
            if (player.equals(this.setupOwner)) {
                this.setupOwner = null;
                this.setupDone = true;
                log(this.name + ": shared storage ready, " + this.chests.size() + " large chests");
            }

            return "OK";
        }

        private String chest(String player, String[] args) {
            if (args.length < 1) {
                return "ERR usage: CHEST <x,y,z>";
            }

            this.chests.putIfAbsent(args[0], "54|?");
            log(this.name + ": " + player + " registered shared chest " + args[0]);
            return "OK";
        }

        private String unchest(String player, String[] args) {
            if (args.length >= 1 && this.chests.remove(args[0]) != null) {
                log(this.name + ": " + player + " reported shared chest " + args[0] + " is gone");
            }

            return "OK";
        }

        private String stock(String[] args) {
            if (args.length < 2 || !this.chests.containsKey(args[0])) {
                return "ERR usage: STOCK <x,y,z> <freeSlots> [item=count,...]";
            }

            this.chests.put(args[0], args[1] + "|" + (args.length > 2 ? args[2] : ""));
            return "OK";
        }

        private String storage() {
            StringBuilder out = new StringBuilder("STORAGE ").append(this.setupDone ? "ready" : "none");
            for (Map.Entry<String, String> chest : this.chests.entrySet()) {
                out.append(' ').append(chest.getKey()).append('|').append(chest.getValue());
            }

            return out.toString();
        }

        private String status() {
            return "STATUS online=" + this.connections.keySet() + " claims=" + this.claims + " done=" + this.done.size() + " locks=" + this.itemLocks
                + " chests=" + this.chests;
        }
    }
}
