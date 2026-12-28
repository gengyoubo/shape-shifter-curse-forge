package net.onixary.shapeShifterCurseForge.integration.jei;

import mezz.jei.api.gui.ingredient.IRecipeSlotsView;
import mezz.jei.api.recipe.RecipeIngredientRole;
import mezz.jei.api.recipe.RecipeType;
import mezz.jei.api.recipe.transfer.IRecipeTransferError;
import mezz.jei.api.recipe.transfer.IRecipeTransferHandler;
import mezz.jei.api.recipe.transfer.IRecipeTransferHandlerHelper;
import net.minecraft.client.Minecraft;
import net.minecraft.client.multiplayer.MultiPlayerGameMode;
import net.minecraft.network.chat.Component;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.inventory.ClickType;
import net.minecraft.world.inventory.MenuType;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.crafting.Ingredient;
import net.onixary.shapeShifterCurseForge.other.menu.AltarMenu;
import net.onixary.shapeShifterCurseForge.registry.ModMenuTypes;

import java.util.ArrayList;
import java.util.List;
import java.util.Optional;

/** Fills the altar's grid and catalyst slot with ordinary clicks, so the server needs no JEI. */
final class AltarTransferHandler implements IRecipeTransferHandler<AltarMenu, MachineJeiRecipe> {
    private static final int CATALYST = 9;
    private static final int PLAYER_START = 12;
    private static final int PLAYER_END = 48;
    private final IRecipeTransferHandlerHelper helper;

    AltarTransferHandler(IRecipeTransferHandlerHelper helper) {
        this.helper = helper;
    }

    /** Take {@code count} items from a menu slot into an altar slot. */
    private record Move(int from, int to, int count) { }

    private record Plan(List<Move> moves, List<Integer> missing) { }

    @Override public Class<? extends AltarMenu> getContainerClass() { return AltarMenu.class; }
    @Override public Optional<MenuType<AltarMenu>> getMenuType() { return Optional.of(ModMenuTypes.ALTAR.get()); }
    @Override public RecipeType<MachineJeiRecipe> getRecipeType() { return SscJeiPlugin.ALTAR_RECIPES; }

    @Override
    public IRecipeTransferError transferRecipe(AltarMenu menu, MachineJeiRecipe recipe, IRecipeSlotsView slots,
                                               Player player, boolean maxTransfer, boolean doTransfer) {
        // Items already on the altar go back to the player first, so they count as available.
        List<Integer> missing = plan(menu, recipe, 1, true).missing;
        if (!missing.isEmpty()) {
            var views = slots.getSlotViews(RecipeIngredientRole.INPUT);
            return helper.createUserErrorForMissingSlots(
                    Component.translatable("jei.tooltip.error.recipe.transfer.missing"),
                    missing.stream().filter(slot -> slot < views.size()).map(views::get).toList());
        }
        if (!doTransfer) return null;
        MultiPlayerGameMode gameMode = Minecraft.getInstance().gameMode;
        if (gameMode == null) return helper.createInternalError();
        for (int slot = 0; slot <= CATALYST; slot++) {
            if (!menu.getSlot(slot).hasItem()) continue;
            gameMode.handleInventoryMouseClick(menu.containerId, slot, 0, ClickType.QUICK_MOVE, player);
            if (menu.getSlot(slot).hasItem()) {
                return helper.createUserErrorWithTooltip(
                        Component.translatable("jei.tooltip.error.recipe.transfer.inventory.full"));
            }
        }
        int count = 1;
        if (maxTransfer) {
            count = 64;
            while (count > 1 && !plan(menu, recipe, count, false).missing.isEmpty()) count--;
        }
        for (Move move : plan(menu, recipe, count, false).moves) {
            boolean all = move.count == menu.getSlot(move.from).getItem().getCount();
            click(gameMode, menu, player, move.from, 0);
            for (int i = 0; i < (all ? 1 : move.count); i++) click(gameMode, menu, player, move.to, all ? 0 : 1);
            if (!all) click(gameMode, menu, player, move.from, 0);
        }
        return null;
    }

    private static void click(MultiPlayerGameMode gameMode, AltarMenu menu, Player player, int slot, int button) {
        gameMode.handleInventoryMouseClick(menu.containerId, slot, button, ClickType.PICKUP, player);
    }

    /** Shares the available stacks out between the ingredients; the catalyst is never needed more than once. */
    private static Plan plan(AltarMenu menu, MachineJeiRecipe recipe, int count, boolean includeAltar) {
        int[] left = new int[PLAYER_END];
        for (int slot = 0; slot < PLAYER_END; slot++) {
            if (slot >= PLAYER_START || includeAltar && slot <= CATALYST) left[slot] = menu.getSlot(slot).getItem().getCount();
        }
        Plan plan = new Plan(new ArrayList<>(), new ArrayList<>());
        for (int target = 0; target <= CATALYST; target++) {
            Ingredient ingredient = target < CATALYST ? recipe.grid().get(target) : recipe.catalyst();
            if (ingredient == null || ingredient.isEmpty()) continue;
            if (!take(menu, left, ingredient, target, target < CATALYST ? count : 1, plan.moves)) plan.missing.add(target);
        }
        return plan;
    }

    /** One altar slot holds one kind of stack, so all its items must share item and NBT. */
    private static boolean take(AltarMenu menu, int[] left, Ingredient ingredient, int target, int count, List<Move> moves) {
        for (int first = 0; first < left.length; first++) {
            if (left[first] == 0) continue;
            ItemStack kind = menu.getSlot(first).getItem();
            if (count > kind.getMaxStackSize() || !ingredient.test(kind)) continue;
            List<Move> found = new ArrayList<>();
            int needed = count;
            for (int slot = first; slot < left.length && needed > 0; slot++) {
                if (left[slot] == 0 || !ItemStack.isSameItemSameTags(kind, menu.getSlot(slot).getItem())) continue;
                int taken = Math.min(needed, left[slot]);
                found.add(new Move(slot, target, taken));
                needed -= taken;
            }
            if (needed > 0) continue;
            found.forEach(move -> left[move.from] -= move.count);
            moves.addAll(found);
            return true;
        }
        return false;
    }
}
