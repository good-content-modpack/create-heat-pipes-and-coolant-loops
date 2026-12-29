package com.goodcontent.heatpipes.food;

import java.util.function.Supplier;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.InteractionResult;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.BlockItem;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.context.UseOnContext;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.block.state.properties.BlockStateProperties;

/** Scope Forge's placement event to its use context and publish only after cancellation is resolved. */
public final class PlacedFoodUse {
    private static final ThreadLocal<Use> CURRENT = new ThreadLocal<>();
    static boolean enabled;

    private PlacedFoodUse() {}

    public static InteractionResult around(UseOnContext context, Supplier<InteractionResult> place) {
        if (!enabled || !(context.getLevel() instanceof ServerLevel level) || context.getPlayer() == null)
            return place.get();
        ItemStack held = context.getItemInHand();
        Use parent = CURRENT.get();
        Use use = held.getItem() instanceof BlockItem ? new Use(level, context.getPlayer(), context.getHand(), held) : null;
        CURRENT.set(use);
        try {
            InteractionResult result = place.get();
            if (use != null) use.complete(result);
            return result;
        } finally {
            if (parent == null) CURRENT.remove();
            else CURRENT.set(parent);
        }
    }

    /** KC can finish rotating the dish after Forge fires EntityPlaceEvent.
     * Every other property, including bites, quality and multiblock part, must match. */
    static boolean samePlacement(BlockState captured, BlockState installed) {
        var facing = BlockStateProperties.HORIZONTAL_FACING;
        return captured == installed || (captured.is(installed.getBlock()) && captured.hasProperty(facing)
                && captured.setValue(facing, installed.getValue(facing)) == installed);
    }

    static Use current(ServerLevel level, Player player) {
        Use use = CURRENT.get();
        return use != null && use.level == level && use.player == player ? use : null;
    }

    static final class Use {
        final ServerLevel level;
        final Player player;
        final InteractionHand hand;
        final ItemStack original;
        private Runnable publish;

        Use(ServerLevel level, Player player, InteractionHand hand, ItemStack held) {
            this.level = level;
            this.player = player;
            this.hand = hand;
            this.original = held.copy();
        }

        void capture(Runnable publish) {
            if (this.publish == null) this.publish = publish;
        }

        void complete(InteractionResult result) {
            Runnable candidate = publish;
            publish = null;
            if (candidate != null && result.consumesAction()) candidate.run();
        }
    }
}
