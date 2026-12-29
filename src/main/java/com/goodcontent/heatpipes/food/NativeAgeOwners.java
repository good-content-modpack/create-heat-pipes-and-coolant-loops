package com.goodcontent.heatpipes.food;

import com.goodcontent.heatpipes.api.CookingAgeApi;
import com.goodcontent.watercollection.api.NativeDrinkProducedEvent;
import com.goodcontent.spicesandseasoning.api.event.NativePlacedAgeEvent;
import com.goodcontent.spicesandseasoning.seasoning.KaleidoscopePlacedFood;
import net.minecraft.core.BlockPos;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.ListTag;
import net.minecraft.nbt.Tag;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.TickTask;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.chunk.LevelChunk;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.BlockItem;
import net.minecraftforge.event.level.BlockEvent;
import net.minecraftforge.event.level.ChunkEvent;
import net.minecraft.world.item.ItemStack;
import net.minecraftforge.common.MinecraftForge;
import net.minecraftforge.eventbus.api.SubscribeEvent;
import net.minecraftforge.fml.ModList;
import net.minecraftforge.registries.ForgeRegistries;
import java.util.ArrayList;
import java.util.List;
import java.util.Set;

/** Existing Heat age transfer; only actual paid native sources, not catalogue representatives. */
public final class NativeAgeOwners {
    private static final String CHILDREN = "heat_pipes:native_cup_children";
    private static final Set<String> CUPS = Set.of("kaleidoscope_cookery:clay_pot_milk_tea", "kaleidoscope_cookery:barley_tea", "kaleidoscope_cookery:tieguanyin", "kaleidoscope_cookery:biluochun", "kaleidoscope_cookery:oolong", "kaleidoscope_cookery:sakura_fubuki", "kaleidoscope_cookery:butter_tea", "kaleidoscope_cookery:flower_tea", "kaleidoscope_cookery:mystery_tea");
    private NativeAgeOwners() {}
    public static void register() {
        CookingAgeApi.registerCarrier(new ResourceLocation("heat_pipes", "native_drink_cups"), new CookingAgeApi.Carrier() {
            public boolean handles(ItemStack stack) {
                var id = ForgeRegistries.ITEMS.getKey(stack.getItem());
                return id != null && CUPS.contains(id.toString());
            }
            public List<ItemStack> read(ItemStack stack) {
                if (!stack.hasTag() || !stack.getTag().contains(CHILDREN)) return List.of();
                if (!(stack.getTag().get(CHILDREN) instanceof ListTag saved)
                        || (!saved.isEmpty() && saved.getElementType() != Tag.TAG_COMPOUND))
                    throw new IllegalArgumentException("Corrupt native cup age children");
                if (saved.size() > 10) throw new IllegalArgumentException("Native cup age children exceed paid inputs");
                List<ItemStack> result = new ArrayList<>();
                for (Tag row : saved) {
                    ItemStack child = ItemStack.of((CompoundTag) row);
                    if (child.isEmpty()) throw new IllegalArgumentException("Empty paid age child");
                    result.add(child);
                }
                return List.copyOf(result);
            }
            public void write(ItemStack stack, List<ItemStack> children) {
                if (children.size() > 10) throw new IllegalArgumentException("Native cup paid age children exceeded");
                ListTag saved = new ListTag();
                for (ItemStack child : children) {
                    if (child.isEmpty()) throw new IllegalArgumentException("Empty paid age child");
                    saved.add(child.save(new CompoundTag()));
                }
                stack.getOrCreateTag().put(CHILDREN, saved);
            }
        });
        if (ModList.get().isLoaded("water_collection")) MinecraftForge.EVENT_BUS.register(NativeAgeOwners.class);
        if (ModList.get().isLoaded("spices_and_seasoning") && ModList.get().isLoaded("kaleidoscope_cookery")) {
            MinecraftForge.EVENT_BUS.register(Placed.class);
            PlacedFoodUse.enabled = true;
        }
    }
    public static void blockChanged(ServerLevel level, BlockPos pos, BlockState before, BlockState after) {
        if (PlacedFoodUse.enabled && level.getServer().isSameThread()) Placed.changed(level, pos, before, after);
    }

    private static final class Placed {
        @SubscribeEvent public static void placed(BlockEvent.EntityPlaceEvent event) {
            if (!(event.getLevel() instanceof ServerLevel level) || !(event.getEntity() instanceof Player player)) return;
            var use = PlacedFoodUse.current(level, player);
            if (use == null) return;
            if (event instanceof BlockEvent.EntityMultiPlaceEvent multi) {
                for (var snapshot : multi.getReplacedBlockSnapshots())
                    capture(level, use, snapshot.getPos(), snapshot.getCurrentBlock());
            } else capture(level, use, event.getPos(), event.getPlacedBlock());
        }

        private static void capture(ServerLevel level, PlacedFoodUse.Use use, BlockPos pos, BlockState state) {
            if (!use.original.is(state.getBlock().asItem())) return;
            int remaining = KaleidoscopePlacedFood.remaining(state);
            if (remaining < 1 || !KaleidoscopePlacedFood.anchor(pos, state).equals(pos)) return;
            var anchor = pos.immutable();
            use.capture(() -> {
                BlockState installed = level.getBlockState(anchor);
                if (!PlacedFoodUse.samePlacement(state, installed)
                        || !KaleidoscopePlacedFood.anchor(anchor, installed).equals(anchor)) return;
                try { NativePlacedAgeData.get(level).placedAt(anchor, installed, remaining, use.original, level.getGameTime()); }
                catch (RuntimeException unsupported) {
                    com.mojang.logging.LogUtils.getLogger().warn("Native placed food age original not preserved at {} from {}; KC placement remains native", anchor, use.hand, unsupported);
                }
            });
        }
        @SubscribeEvent public static void paidBite(NativePlacedAgeEvent event) {
            ItemStack portion = event.bite();
            if (!(portion.getItem() instanceof BlockItem block)) return;
            NativePlacedAgeData.get(event.level()).debit(event.anchor(), block.getBlock().defaultBlockState(), event.before())
                .ifPresent(original -> CookingAgeApi.transfer(List.of(new CookingAgeApi.Input(original,
                        FoodThermalService.Storage.AMBIENT)), portion, event.level().getGameTime()));
        }
        static void changed(ServerLevel level, BlockPos pos, BlockState before, BlockState after) {
            if (KaleidoscopePlacedFood.remaining(before) < 1) return;
            var anchor = KaleidoscopePlacedFood.anchor(pos, before);
            if (before.is(after.getBlock()) && (!anchor.equals(pos)
                    || KaleidoscopePlacedFood.remaining(after) <= KaleidoscopePlacedFood.remaining(before))) return;
            // A paid final bite publishes immediately after its block debit. Clear only
            // the pre-change row afterward, never a replacement or that paid bite.
            Runnable retire = NativePlacedAgeData.get(level).retireExisting(anchor);
            if (retire != null) level.getServer().tell(new TickTask(level.getServer().getTickCount(), retire));
        }

        @SubscribeEvent public static void loaded(ChunkEvent.Load event) {
            if (!(event.getLevel() instanceof ServerLevel level) || !(event.getChunk() instanceof LevelChunk chunk)) return;
            level.getServer().tell(new TickTask(level.getServer().getTickCount(), () -> {
                if (level.getChunkSource().getChunkNow(chunk.getPos().x, chunk.getPos().z) != chunk) return;
                NativePlacedAgeData.get(level).reconcileChunk(chunk.getPos(), chunk::getBlockState, KaleidoscopePlacedFood::remaining);
            }));
        }
    }
    @SubscribeEvent public static void nativeDrink(NativeDrinkProducedEvent event) {
        CookingAgeApi.transfer(event.paid().stream().map(stack ->
                new CookingAgeApi.Input(stack, FoodThermalService.Storage.AMBIENT)).toList(),
                event.result(), event.level().getGameTime());
    }
}
