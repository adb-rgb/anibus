package net.anubis.client.easyplace.builder;

import net.fabricmc.api.EnvType;
import net.fabricmc.api.Environment;
import net.minecraft.client.Minecraft;
import net.minecraft.client.player.LocalPlayer;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.ChestBlock;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.block.state.properties.ChestType;

@Environment(EnvType.CLIENT)
final class ChestPlacer {
    private static final int HOLD_TICKS = 40;
    private static final int SNEAK_TICKS = 3;
    private final BlockPos target;
    private final BlockPos against;
    private final Direction face;
    private final boolean join;
    private Aim.Shot shot;
    private int phase;
    private int phaseTicks;

    private ChestPlacer(BlockPos target, BlockPos against, Direction face, boolean join) {
        this.target = target;
        this.against = against;
        this.face = face;
        this.join = join;
    }

    static ChestPlacer ground(BlockPos target) {
        return new ChestPlacer(target, target.below(), Direction.UP, false);
    }

    static ChestPlacer partner(BlockPos first, BlockState firstState, Level level) {
        Direction side = partnerSide(first, firstState, level);
        return new ChestPlacer(first.relative(side), first, side, true);
    }

    static BlockPos partnerSpot(BlockPos first, BlockState firstState, Level level) {
        return first.relative(partnerSide(first, firstState, level));
    }

    private static Direction partnerSide(BlockPos first, BlockState firstState, Level level) {
        Direction facing = firstState.getValue(ChestBlock.FACING);
        Direction preferred = facing.getClockWise();
        Direction other = preferred.getOpposite();
        return level.getBlockState(first.relative(preferred)).canBeReplaced() || !level.getBlockState(first.relative(other)).canBeReplaced()
            ? preferred
            : other;
    }

    BlockPos target() {
        return this.target;
    }

    ChestPlacer.Result tick(Minecraft mc) {
        LocalPlayer player = mc.player;
        if (player == null || mc.level == null || mc.gameMode == null) {
            return ChestPlacer.Result.FAILED;
        }

        this.phaseTicks++;
        if (this.placed(mc.level.getBlockState(this.target))) {
            return ChestPlacer.Result.DONE;
        }

        switch (this.phase) {
            case 0:
                if (player.containerMenu != player.inventoryMenu) {
                    return this.phaseTicks > HOLD_TICKS ? ChestPlacer.Result.FAILED : ChestPlacer.Result.RUNNING;
                }

                if (!Hands.hold(mc, player, stack -> stack.is(Items.CHEST))) {
                    return this.phaseTicks > HOLD_TICKS ? ChestPlacer.Result.FAILED : ChestPlacer.Result.RUNNING;
                }

                this.shot = Aim.side(mc, this.against, this.face);
                if (this.shot == null) {
                    return ChestPlacer.Result.FAILED;
                }

                this.next(1);
                return ChestPlacer.Result.RUNNING;
            case 1:
                mc.options.keyShift.setDown(this.join);
                Aim.turn(mc, this.shot.yaw(), this.shot.pitch(), 22.0F);
                boolean sneakReady = !this.join || player.isShiftKeyDown() && this.phaseTicks >= SNEAK_TICKS;
                if (sneakReady && Aim.looking(player, this.shot.yaw(), this.shot.pitch()) && this.phaseTicks >= 2) {
                    mc.gameMode.useItemOn(player, InteractionHand.MAIN_HAND, this.shot.hit());
                    player.swing(InteractionHand.MAIN_HAND);
                    this.next(2);
                    return ChestPlacer.Result.RUNNING;
                }

                return this.phaseTicks > 30 ? ChestPlacer.Result.FAILED : ChestPlacer.Result.RUNNING;
            case 2:
                if (this.phaseTicks > 20) {
                    return ChestPlacer.Result.FAILED;
                }

                return ChestPlacer.Result.RUNNING;
            default:
                return ChestPlacer.Result.FAILED;
        }
    }

    void release(Minecraft mc) {
        if (this.join) {
            mc.options.keyShift.setDown(false);
        }
    }

    private boolean placed(BlockState state) {
        if (!(state.getBlock() instanceof ChestBlock)) {
            return false;
        }

        return !this.join || state.getValue(ChestBlock.TYPE) != ChestType.SINGLE;
    }

    private void next(int value) {
        this.phase = value;
        this.phaseTicks = 0;
    }

    @Environment(EnvType.CLIENT)
    static enum Result {
        RUNNING,
        DONE,
        FAILED;
    }
}
