package net.anubis.client.easyplace.builder;

import net.anubis.client.easyplace.inventory.InventoryCalm;
import net.fabricmc.api.EnvType;
import net.fabricmc.api.Environment;
import net.minecraft.client.Minecraft;
import net.minecraft.client.player.LocalPlayer;
import net.minecraft.network.protocol.game.ServerboundContainerClosePacket;
import net.minecraft.world.entity.player.Inventory;
import net.minecraft.world.inventory.AbstractContainerMenu;
import net.minecraft.world.inventory.ClickType;
import net.minecraft.world.item.ItemStack;

@Environment(EnvType.CLIENT)
final class InventoryCompactor {
    private static final int CLICK_GAP_TICKS = 3;
    private static final int MAX_CLICKS = 40;
    private static final int SETTLE_TICKS = 40;
    private int ticks;
    private int sinceClick = CLICK_GAP_TICKS;
    private int clicks;
    private int source = -1;
    private int target = -1;
    private int step;

    static boolean worthIt(Inventory inventory) {
        return findPair(inventory) != null;
    }

    InventoryCompactor.Result tick(Minecraft mc) {
        LocalPlayer player = mc.player;
        if (player == null || mc.gameMode == null || mc.screen != null) {
            return InventoryCompactor.Result.FAILED;
        }

        this.ticks++;
        if (!InventoryCalm.settle(mc, player)) {
            return this.ticks > SETTLE_TICKS ? this.finish(player, InventoryCompactor.Result.FAILED) : InventoryCompactor.Result.RUNNING;
        }

        if (++this.sinceClick < CLICK_GAP_TICKS) {
            return InventoryCompactor.Result.RUNNING;
        }

        AbstractContainerMenu menu = player.inventoryMenu;
        if (this.clicks >= MAX_CLICKS) {
            return this.finish(player, menu.getCarried().isEmpty() ? InventoryCompactor.Result.DONE : InventoryCompactor.Result.FAILED);
        }

        Inventory inventory = player.getInventory();
        if (this.step == 0) {
            if (!menu.getCarried().isEmpty()) {
                return this.finish(player, InventoryCompactor.Result.FAILED);
            }

            int[] pair = findPair(inventory);
            if (pair == null) {
                return this.finish(player, InventoryCompactor.Result.DONE);
            }

            this.source = pair[0];
            this.target = pair[1];
            this.click(mc, player, this.source);
            this.step = 1;
        } else if (this.step == 1) {
            this.click(mc, player, this.target);
            this.step = menu.getCarried().isEmpty() ? 0 : 2;
        } else {
            this.click(mc, player, this.source);
            this.step = 0;
        }

        return InventoryCompactor.Result.RUNNING;
    }

    void release(Minecraft mc) {
        LocalPlayer player = mc.player;
        if (player != null && mc.gameMode != null && !player.inventoryMenu.getCarried().isEmpty() && this.source >= 0) {
            this.click(mc, player, this.source);
        }

        if (player != null) {
            this.finish(player, InventoryCompactor.Result.DONE);
        }
    }

    private void click(Minecraft mc, LocalPlayer player, int inventorySlot) {
        int menuSlot = inventorySlot < 9 ? 36 + inventorySlot : inventorySlot;
        mc.gameMode.handleInventoryMouseClick(player.inventoryMenu.containerId, menuSlot, 0, ClickType.PICKUP, player);
        this.clicks++;
        this.sinceClick = 0;
    }

    private InventoryCompactor.Result finish(LocalPlayer player, InventoryCompactor.Result result) {
        if (this.clicks > 0) {
            player.connection.send(new ServerboundContainerClosePacket(player.inventoryMenu.containerId));
            this.clicks = 0;
        }

        return result;
    }

    private static int[] findPair(Inventory inventory) {
        for (int a = 0; a < 36; a++) {
            ItemStack first = inventory.getItem(a);
            if (first.isEmpty() || !first.isStackable() || first.getCount() >= first.getMaxStackSize()) {
                continue;
            }

            for (int b = a + 1; b < 36; b++) {
                ItemStack second = inventory.getItem(b);
                if (!second.isEmpty() && second.getCount() < second.getMaxStackSize() && ItemStack.isSameItemSameComponents(first, second)) {
                    return first.getCount() <= second.getCount() ? new int[]{a, b} : new int[]{b, a};
                }
            }
        }

        return null;
    }

    @Environment(EnvType.CLIENT)
    static enum Result {
        RUNNING,
        DONE,
        FAILED;
    }
}
