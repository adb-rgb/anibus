package net.anubis.client.easyplace.coord;

import fi.dy.masa.litematica.world.WorldSchematic;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CompletableFuture;
import net.anubis.client.easyplace.schematic.SchematicManager;
import net.anubis.client.easyplace.schematic.TargetStatus;
import net.anubis.client.easyplace.util.BlockStateUtil;
import net.fabricmc.api.EnvType;
import net.fabricmc.api.Environment;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.core.BlockPos.MutableBlockPos;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.world.item.Item;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.phys.Vec3;

@Environment(EnvType.CLIENT)
public final class TileCoordinator {
    private static final long CLAIM_RETRY_TICKS = 40L;
    private static final long LOCK_RETRY_TICKS = 40L;
    private static final int MAX_CANDIDATES = 64;

    public enum Lock {
        GRANTED,
        PENDING,
        BUSY
    }

    private CoordClient client;
    private int tileSize = 8;
    private int knownEpoch;
    private String tile;
    private CompletableFuture<String> claim;
    private long nextClaimTick;
    private boolean allDone;
    private String status = "";
    private String lockedItem;
    private String lockWanted;
    private CompletableFuture<String> lockReply;
    private long nextLockTick;
    private String lockOwner;

    public void start(String address, String session, String player, int tileSize) {
        this.stop();
        String host = address.trim();
        int port = 25599;
        int colon = host.lastIndexOf(':');
        if (colon > 0) {
            port = Integer.parseInt(host.substring(colon + 1).trim());
            host = host.substring(0, colon).trim();
        }

        this.tileSize = Math.max(2, tileSize);
        this.client = new CoordClient(host, port, session.isBlank() ? "build" : session.trim().replace(' ', '_'), player, this.tileSize);
        this.status = "Connecting to the coordinator at " + host + ":" + port;
    }

    public void stop() {
        if (this.client != null) {
            if (this.tile != null) {
                this.client.send("RELEASE " + this.tile);
            }

            this.client.send("UNLOCK");
            this.client.close();
        }

        this.client = null;
        this.tile = null;
        this.claim = null;
        this.nextClaimTick = 0L;
        this.allDone = false;
        this.lockedItem = null;
        this.lockWanted = null;
        this.lockReply = null;
        this.knownEpoch = 0;
        this.status = "";
    }

    public boolean active() {
        return this.client != null;
    }

    public boolean allDone() {
        return this.allDone;
    }

    public String status() {
        return this.status;
    }

    public String tile() {
        return this.tile;
    }

    public void tick(long tick, boolean purchasing) {
        if (this.client != null) {
            int epoch = this.client.epoch();
            if (epoch != this.knownEpoch) {
                if (this.knownEpoch != 0) {
                    this.tile = null;
                    this.lockedItem = null;
                    this.status = "Reconnected to the coordinator, claiming a tile again";
                }

                this.knownEpoch = epoch;
            }

            if (!purchasing && this.lockedItem != null) {
                this.client.send("UNLOCK " + this.lockedItem);
                this.lockedItem = null;
            }
        }
    }

    public List<SchematicManager.ActiveBox> restrict(
        ClientLevel level, WorldSchematic schematic, List<SchematicManager.ActiveBox> boxes, Vec3 player, long tick
    ) {
        if (this.tile != null) {
            return this.clip(boxes, this.tile);
        }

        if (this.claim != null) {
            if (!this.claim.isDone()) {
                return null;
            }

            String reply = this.claim.join();
            this.claim = null;
            if (reply.startsWith("GRANT ")) {
                this.tile = reply.substring(6).trim();
                this.status = "Working on tile " + this.tile;
                return this.clip(boxes, this.tile);
            } else if (reply.equals("NONE")) {
                this.allDone = true;
                this.status = "Every tile of the shared build is done";
                return null;
            } else if (reply.equals("WAIT")) {
                this.status = "Every remaining tile is taken by another instance, waiting";
            } else {
                this.status = "Coordinator unreachable: " + (this.client.lastError() != null ? this.client.lastError() : reply);
            }

            this.nextClaimTick = tick + CLAIM_RETRY_TICKS;
            return null;
        }

        if (tick >= this.nextClaimTick) {
            List<String> candidates = this.candidates(level, schematic, boxes, player);
            this.claim = this.client.send(candidates.isEmpty() ? "CLAIM" : "CLAIM " + String.join(" ", candidates));
        }

        return null;
    }

    public void finishTile() {
        if (this.client != null && this.tile != null) {
            this.client.send("DONE " + this.tile);
            this.status = "Tile " + this.tile + " done, taking the next one";
            this.tile = null;
            this.nextClaimTick = 0L;
        }
    }

    public Lock lockItem(Item item, long tick) {
        if (this.client == null) {
            return Lock.GRANTED;
        }

        String key = BuiltInRegistries.ITEM.getKey(item).toString();
        if (key.equals(this.lockedItem)) {
            return Lock.GRANTED;
        }

        if (this.lockReply != null && key.equals(this.lockWanted)) {
            if (!this.lockReply.isDone()) {
                return Lock.PENDING;
            }

            String reply = this.lockReply.join();
            this.lockReply = null;
            if (reply.equals("OK")) {
                this.lockedItem = key;
                return Lock.GRANTED;
            }

            this.lockOwner = reply.startsWith("BUSY ") ? reply.substring(5).trim() : null;
            this.nextLockTick = tick + LOCK_RETRY_TICKS;
            return this.lockOwner != null ? Lock.BUSY : Lock.PENDING;
        }

        if (this.lockReply != null && !this.lockReply.isDone()) {
            return Lock.PENDING;
        }

        if (tick < this.nextLockTick && key.equals(this.lockWanted)) {
            return this.lockOwner != null ? Lock.BUSY : Lock.PENDING;
        }

        if (this.lockedItem != null) {
            this.client.send("UNLOCK " + this.lockedItem);
            this.lockedItem = null;
        }

        this.lockWanted = key;
        this.lockOwner = null;
        this.lockReply = this.client.send("LOCK " + key);
        return Lock.PENDING;
    }

    public String lockOwner() {
        return this.lockOwner;
    }

    public void reportBought(Item item, int count) {
        if (this.client != null && item != null && count > 0) {
            this.client.send("BOUGHT " + BuiltInRegistries.ITEM.getKey(item) + " " + count);
        }
    }

    private List<SchematicManager.ActiveBox> clip(List<SchematicManager.ActiveBox> boxes, String key) {
        String[] parts = key.split(",");
        int minX = Integer.parseInt(parts[0]) * this.tileSize;
        int minZ = Integer.parseInt(parts[1]) * this.tileSize;
        int maxX = minX + this.tileSize - 1;
        int maxZ = minZ + this.tileSize - 1;
        List<SchematicManager.ActiveBox> clipped = new ArrayList<>();

        for (SchematicManager.ActiveBox box : boxes) {
            int x0 = Math.max(box.minX(), minX);
            int x1 = Math.min(box.maxX(), maxX);
            int z0 = Math.max(box.minZ(), minZ);
            int z1 = Math.min(box.maxZ(), maxZ);
            if (x0 <= x1 && z0 <= z1) {
                clipped.add(new SchematicManager.ActiveBox(x0, box.minY(), z0, x1, box.maxY(), z1));
            }
        }

        return clipped;
    }

    private List<String> candidates(ClientLevel level, WorldSchematic schematic, List<SchematicManager.ActiveBox> boxes, Vec3 player) {
        Map<String, Double> distance = new HashMap<>();
        MutableBlockPos cursor = new MutableBlockPos();

        for (SchematicManager.ActiveBox box : boxes) {
            for (int tx = Math.floorDiv(box.minX(), this.tileSize); tx <= Math.floorDiv(box.maxX(), this.tileSize); tx++) {
                for (int tz = Math.floorDiv(box.minZ(), this.tileSize); tz <= Math.floorDiv(box.maxZ(), this.tileSize); tz++) {
                    String key = tx + "," + tz;
                    if (!distance.containsKey(key) && this.hasWork(level, schematic, box, tx, tz, cursor)) {
                        double cx = tx * this.tileSize + this.tileSize / 2.0;
                        double cz = tz * this.tileSize + this.tileSize / 2.0;
                        distance.put(key, (cx - player.x) * (cx - player.x) + (cz - player.z) * (cz - player.z));
                    }
                }
            }
        }

        List<String> keys = new ArrayList<>(distance.keySet());
        keys.sort(Comparator.comparingDouble(distance::get));
        return keys.size() > MAX_CANDIDATES ? keys.subList(0, MAX_CANDIDATES) : keys;
    }

    private boolean hasWork(ClientLevel level, WorldSchematic schematic, SchematicManager.ActiveBox box, int tx, int tz, MutableBlockPos cursor) {
        int x0 = Math.max(box.minX(), tx * this.tileSize);
        int x1 = Math.min(box.maxX(), tx * this.tileSize + this.tileSize - 1);
        int z0 = Math.max(box.minZ(), tz * this.tileSize);
        int z1 = Math.min(box.maxZ(), tz * this.tileSize + this.tileSize - 1);

        for (int y = box.minY(); y <= box.maxY(); y++) {
            for (int x = x0; x <= x1; x++) {
                for (int z = z0; z <= z1; z++) {
                    cursor.set(x, y, z);
                    BlockState expected = schematic.getBlockState(cursor);
                    if (!expected.isAir()
                        && BlockStateUtil.isPrimaryPlacementState(expected)
                        && BlockStateUtil.classify(expected, level.getBlockState(cursor)) == TargetStatus.MISSING) {
                        return true;
                    }
                }
            }
        }

        return false;
    }
}
