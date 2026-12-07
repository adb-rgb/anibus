package net.anubis.client.easyplace.builder;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import net.fabricmc.api.EnvType;
import net.fabricmc.api.Environment;
import net.minecraft.client.Minecraft;
import net.minecraft.client.player.LocalPlayer;
import net.minecraft.core.BlockPos;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.entity.player.Inventory;
import net.minecraft.world.inventory.ChestMenu;
import net.minecraft.world.inventory.ClickType;
import net.minecraft.world.item.BlockItem;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.block.ChestBlock;

@Environment(EnvType.CLIENT)
final class StorageJob {
    private static final int CLICK_GAP_TICKS = 3;
    private static final int OPEN_TICKS = 40;
    private final BlockPos pos;
    private final List<Integer> put;
    private final Item take;
    private int takeLeft;
    private Aim.Shot shot;
    private int phase;
    private int phaseTicks;
    private final Map<Item, Integer> contents = new HashMap<>();
    private int free;
    private int mergeStep;
    private int mergeFrom;
    private int mergeTo;
    private int mergeClicks;
    private static final int MAX_MERGE_CLICKS = 30;

    private StorageJob(BlockPos pos, List<Integer> put, Item take, int takeLeft) {
        this.pos = pos;
        this.put = new ArrayList<>(put);
        this.take = take;
        this.takeLeft = takeLeft;
    }

    static StorageJob deposit(BlockPos pos, List<Integer> inventorySlots) {
        return new StorageJob(pos, inventorySlots, null, 0);
    }

    static StorageJob withdraw(BlockPos pos, Item item, int amount) {
        return new StorageJob(pos, List.of(), item, amount);
    }

    BlockPos pos() {
        return this.pos;
    }

    Map<Item, Integer> contents() {
        return this.contents;
    }

    int free() {
        return this.free;
    }

    StorageJob.Result tick(Minecraft mc) {
        LocalPlayer player = mc.player;
        if (player == null || mc.level == null || mc.gameMode == null) {
            return StorageJob.Result.FAILED;
        }

        this.phaseTicks++;
        switch (this.phase) {
            case 0:
                if (!(mc.level.getBlockState(this.pos).getBlock() instanceof ChestBlock)) {
                    return StorageJob.Result.GONE;
                }

                if (player.isShiftKeyDown() || player.containerMenu != player.inventoryMenu) {
                    return this.phaseTicks > OPEN_TICKS ? StorageJob.Result.FAILED : StorageJob.Result.RUNNING;
                }

                this.shot = Aim.at(mc, this.pos);
                if (this.shot == null) {
                    return StorageJob.Result.FAILED;
                }

                emptyHand(player);
                this.next(1);
                return StorageJob.Result.RUNNING;
            case 1:
                Aim.turn(mc, this.shot.yaw(), this.shot.pitch(), 22.0F);
                if (Aim.looking(player, this.shot.yaw(), this.shot.pitch()) && this.phaseTicks >= 2) {
                    if (!mc.gameMode.useItemOn(player, InteractionHand.MAIN_HAND, this.shot.hit()).consumesAction()) {
                        return StorageJob.Result.FAILED;
                    }

                    player.swing(InteractionHand.MAIN_HAND);
                    this.next(2);
                    return StorageJob.Result.RUNNING;
                }

                return this.phaseTicks > 30 ? StorageJob.Result.FAILED : StorageJob.Result.RUNNING;
            case 2:
                if (player.containerMenu instanceof ChestMenu && this.phaseTicks >= 4) {
                    this.next(3);
                } else if (this.phaseTicks > OPEN_TICKS) {
                    return StorageJob.Result.FAILED;
                }

                return StorageJob.Result.RUNNING;
            case 3:
                if (!(player.containerMenu instanceof ChestMenu menu)) {
                    return StorageJob.Result.FAILED;
                }

                if (this.phaseTicks < CLICK_GAP_TICKS) {
                    return StorageJob.Result.RUNNING;
                }

                int size = menu.getRowCount() * 9;
                Inventory inventory = player.getInventory();
                while (!this.put.isEmpty()) {
                    int slot = this.put.remove(0);
                    if (!inventory.getItem(slot).isEmpty() && hasRoomFor(menu, size, inventory.getItem(slot))) {
                        int index = slot < 9 ? size + 27 + slot : size + slot - 9;
                        mc.gameMode.handleInventoryMouseClick(menu.containerId, index, 0, ClickType.QUICK_MOVE, player);
                        this.phaseTicks = 0;
                        return StorageJob.Result.RUNNING;
                    }
                }

                if (this.take != null && this.takeLeft > 0 && hasFreeInventory(inventory, this.take)) {
                    for (int i = 0; i < size; i++) {
                        ItemStack stack = menu.getSlot(i).getItem();
                        if (stack.is(this.take)) {
                            this.takeLeft -= stack.getCount();
                            mc.gameMode.handleInventoryMouseClick(menu.containerId, i, 0, ClickType.QUICK_MOVE, player);
                            this.phaseTicks = 0;
                            return StorageJob.Result.RUNNING;
                        }
                    }
                }

                this.next(5);
                return StorageJob.Result.RUNNING;
            case 5:
                if (!(player.containerMenu instanceof ChestMenu chest)) {
                    return StorageJob.Result.FAILED;
                }

                if (this.phaseTicks < CLICK_GAP_TICKS) {
                    return StorageJob.Result.RUNNING;
                }

                int chestSize = chest.getRowCount() * 9;
                if (this.mergeStep == 0) {
                    int[] pair = this.mergeClicks < MAX_MERGE_CLICKS && chest.getCarried().isEmpty() ? chestPair(chest, chestSize) : null;
                    if (pair == null) {
                        this.next(4);
                        return StorageJob.Result.RUNNING;
                    }

                    this.mergeFrom = pair[0];
                    this.mergeTo = pair[1];
                    this.pickup(mc, player, chest, this.mergeFrom);
                    this.mergeStep = 1;
                } else if (this.mergeStep == 1) {
                    this.pickup(mc, player, chest, this.mergeTo);
                    this.mergeStep = chest.getCarried().isEmpty() ? 0 : 2;
                } else {
                    this.pickup(mc, player, chest, this.mergeFrom);
                    this.mergeStep = 0;
                }

                return StorageJob.Result.RUNNING;
            case 4:
                if (!(player.containerMenu instanceof ChestMenu menu)) {
                    return StorageJob.Result.FAILED;
                }

                if (this.phaseTicks < CLICK_GAP_TICKS) {
                    return StorageJob.Result.RUNNING;
                }

                int slots = menu.getRowCount() * 9;
                this.contents.clear();
                this.free = 0;

                for (int i = 0; i < slots; i++) {
                    ItemStack stack = menu.getSlot(i).getItem();
                    if (stack.isEmpty()) {
                        this.free++;
                    } else {
                        this.contents.merge(stack.getItem(), stack.getCount(), Integer::sum);
                    }
                }

                player.closeContainer();
                return StorageJob.Result.DONE;
            default:
                return StorageJob.Result.FAILED;
        }
    }

    void close(Minecraft mc) {
        LocalPlayer player = mc.player;
        if (player != null && player.containerMenu instanceof ChestMenu) {
            player.closeContainer();
        }
    }

    private void pickup(Minecraft mc, LocalPlayer player, ChestMenu chest, int slot) {
        mc.gameMode.handleInventoryMouseClick(chest.containerId, slot, 0, ClickType.PICKUP, player);
        this.mergeClicks++;
        this.phaseTicks = 0;
    }

    private static int[] chestPair(ChestMenu chest, int size) {
        for (int a = 0; a < size; a++) {
            ItemStack first = chest.getSlot(a).getItem();
            if (first.isEmpty() || !first.isStackable() || first.getCount() >= first.getMaxStackSize()) {
                continue;
            }

            for (int b = a + 1; b < size; b++) {
                ItemStack second = chest.getSlot(b).getItem();
                if (!second.isEmpty() && second.getCount() < second.getMaxStackSize() && ItemStack.isSameItemSameComponents(first, second)) {
                    return first.getCount() <= second.getCount() ? new int[]{a, b} : new int[]{b, a};
                }
            }
        }

        return null;
    }

    private static boolean hasRoomFor(ChestMenu menu, int size, ItemStack stack) {
        for (int i = 0; i < size; i++) {
            ItemStack held = menu.getSlot(i).getItem();
            if (held.isEmpty() || ItemStack.isSameItemSameComponents(held, stack) && held.getCount() < held.getMaxStackSize()) {
                return true;
            }
        }

        return false;
    }

    private static boolean hasFreeInventory(Inventory inventory, Item item) {
        for (int i = 0; i < 36; i++) {
            ItemStack held = inventory.getItem(i);
            if (held.isEmpty() || held.is(item) && held.getCount() < held.getMaxStackSize()) {
                return true;
            }
        }

        return false;
    }

    private static void emptyHand(LocalPlayer player) {
        Inventory inventory = player.getInventory();
        if (inventory.getItem(inventory.getSelectedSlot()).getItem() instanceof BlockItem) {
            for (int slot = 0; slot < 9; slot++) {
                ItemStack stack = inventory.getItem(slot);
                if (stack.isEmpty() || !(stack.getItem() instanceof BlockItem)) {
                    inventory.setSelectedSlot(slot);
                    return;
                }
            }
        }
    }

    private void next(int value) {
        this.phase = value;
        this.phaseTicks = 0;
    }

    @Environment(EnvType.CLIENT)
    static enum Result {
        RUNNING,
        DONE,
        FAILED,
        GONE;
    }
}
